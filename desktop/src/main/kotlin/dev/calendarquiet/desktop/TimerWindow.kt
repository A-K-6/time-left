package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import dev.calendarquiet.core.FocusProgress
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.formatCountdown
import dev.calendarquiet.core.nextCountdownUpdate
import java.awt.*
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.swing.*
import javax.swing.border.MatteBorder

internal class TimerWindow(private val model: DesktopModel) : JFrame("Time Left") {
    constructor(store: StateStore, initial: DesktopState) : this(DesktopModel(store, initial))

    private var state = model.initial
    private var saving = false
    private var closed = false
    private val notice = label("", 13, muted).apply { isVisible = false }
    private val pendingHint = Timer(120) { showNotice("Saving timer…") }.apply { isRepeats = false }
    private var mode = state.timers.active?.kind?.takeIf { state.canPause } ?: state.timers.nextSessionKind
    private var switching = false
    private var preset: Int? = null
    private var compact = false
    private var screen: FocusScreen? = null
    private var fullBounds = Rectangle()
    private var day: LocalDate? = null
    private val dial = Dial()
    private val week = Week()
    private val date = label("", 13, muted)
    private val total = label("", 36, strong = true)
    private val sessions = label("focus sessions", 14, muted)
    private val weekTotal = label("", 13, green, true)
    private val modes = mapOf(TimerKind.FOCUS to "Focus", TimerKind.BREAK to "Break", TimerKind.LONG_BREAK to "Long break").mapValues { (kind, name) ->
        button(name) {
            val active = state.timers.active
            if (switching && mode == kind) return@button
            if (active?.kind == kind) {
                cancelSwitch()
            } else {
                switching = active != null
                mode = kind
                preset = null
                if (state.timers.completed != null) change { s, _ -> s.reset() } else render()
            }
        }
    }
    private val lengths = List(3) {
        button("") {
            preset = it.actionCommand.toInt()
            render()
        }
    }
    private val otherLength = button("Custom") {
        val duration = number(preset ?: state.minutes(mode), 1, 180)
        val fields = panel("insets 8, gap 12").apply {
            add(label("Minutes (1–180)"))
            add(duration, "w 92!")
        }
        if (confirm("This session only", fields, duration)) {
            preset = duration.value as Int
            render()
        }
    }
    private val choices = panel("insets 0, gap 6, fill", "[grow,fill,sg][grow,fill,sg][grow,fill,sg][grow,fill,sg]").apply {
        lengths.forEach { add(it.choice(), "wmin 0") }
        add(otherLength.choice(), "wmin 0")
    }
    private val reset = button("Reset") {
        val active = state.timers.active
        if (active?.kind == TimerKind.FOCUS && active.durationMillis - state.remaining(System.currentTimeMillis()) >= MINUTE) {
            val answer = JOptionPane.showOptionDialog(this, "This focus won’t count as completed.", "End focus?",
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, arrayOf("Keep going", "End focus"), "Keep going")
            if (answer != 1 || state.timers.active != active) return@button
        }
        change { s, _ -> s.reset() }
    }
    private val extend = button("+1 min") { change { s, _ -> s.extend() } }
    private val controls = panel("insets 0, gap 10, center").apply {
        add(reset, "w 150!, hidemode 3")
        add(extend, "w 150!, hidemode 3")
    }
    private val start = button("") { primaryAction() }.primary()
    private val cancel = button("Cancel") { cancelSwitch() }
    private val custom = button("Count down to a time…") { chooseTime() }
    private val smallTime = label("", 30, strong = true)
    private val smallTitle = label("", 12, muted, true)
    private val smallAction = button("") { primaryAction() }.primary()
    private val schedule = model.schedule
    private var calendarVisible = false
    // Load the schedule immediately for Today. Build the editor and its grid on first use.
    private val editor = lazy(LazyThreadSafetyMode.NONE) {
        CalendarPanel(schedule, { switchCalendar(false) }, { state.timers.active == null }) { event ->
            startUntil(TimerKind.EVENT, event.title, event.end)
            switchCalendar(false)
        }
    }
    private val calendar by editor
    private val agenda = Agenda(schedule, { state }, { switchCalendar(true) }, { calendar.connections.show(this) },
        ::startUntil, { minutes -> change { s, now ->
            if (s.timers.active == null)
                s.start(TimerKind.FOCUS, now, minutes) else s
        } })
    private val settingsButton = button("Settings") { settings() }
    private val updates = model.updates
    private val nearby = model.nearby
    private val devices = button("Devices") { showDevices(this, nearby) }.quiet().apply {
        toolTipText = "Nearby devices · up to date / trusted"
    }
    private val full = fullView()
    private val mini = miniView()
    private val ticker = Timer(1000) { tick() }.apply { isRepeats = false }
    private var lastVisible = System.currentTimeMillis()
    private val freshness = Timer(15_000) { refreshVisible() }
    private val tray = createTray(::showWindow, ::quit)

    init {
        defaultCloseOperation = DO_NOTHING_ON_CLOSE
        addWindowListener(object : WindowAdapter() {
            override fun windowActivated(e: WindowEvent) = refreshVisible(activated = true)
            override fun windowClosing(e: WindowEvent) {
                if (state.timers.active != null && tray != null) isVisible = false else quit()
            }
        })
        iconImage = logo(128)
        contentPane = full
        val mod = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
        full.registerKeyboardAction({ switchCalendar(true) }, KeyStroke.getKeyStroke(KeyEvent.VK_2, mod),
            JComponent.WHEN_IN_FOCUSED_WINDOW)
        for (panel in listOf(full, mini)) {
            panel.registerKeyboardAction({ setCompact(!compact) },
                KeyStroke.getKeyStroke(KeyEvent.VK_M, mod or InputEvent.SHIFT_DOWN_MASK), JComponent.WHEN_IN_FOCUSED_WINDOW)
            panel.registerKeyboardAction({ fullScreen() }, KeyStroke.getKeyStroke(KeyEvent.VK_F11, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW)
        }
        minimumSize = Dimension(790, 620)
        setSize(964, 716)
        setLocationRelativeTo(null)
        model.onCommit = ::committed
        model.onUpdate = ::updateBadge
        model.onDevices = { devices.text = it }
        schedule.onChange = {
            agenda.invalidate()
            if (editor.isInitialized()) calendar.update()
            render()
        }
        updateBadge()
        schedule.start()
        freshness.start()
        if (nearby.enabled) kotlin.concurrent.thread(isDaemon = true) { runCatching { nearby.start() } }
        tick()
    }

    private fun refreshVisible(activated: Boolean = false) {
        if (!isShowing || extendedState and ICONIFIED != 0) return
        val now = System.currentTimeMillis()
        // Swing timers may resume late after suspend, even without a window activation.
        val returning = activated || now - lastVisible !in 0..30_000
        lastVisible = now
        if (returning) tick()
        if (!compact) schedule.refreshVisible(now, returning)
        updates.refresh(now)
    }

    private fun fullView(): JPanel {
        val header = panel("insets 12 26 12 24, fillx, gap 8", "[][grow][][][][][]").apply {
            add(JLabel(ImageIcon(logo(34))))
            add(label("Time Left", 20, strong = true))
            add(devices)
            add(button("History") { showHistory(this@TimerWindow) { state.timers.focusFinishedAt } }.quiet())
            add(button("Mini timer") { setCompact(true) }.quiet().apply {
                toolTipText = if (mac) "Mini timer (⌘⇧M)" else "Mini timer (Ctrl+Shift+M)"
            })
            add(button("Full screen") { fullScreen() }.quiet().apply { toolTipText = "Full screen (F11)" })
            add(settingsButton.quiet())
            border = MatteBorder(0, 0, 1, 0, line)
        }
        val timer = panel("insets 28 24 30 24, wrap 1, fill, gapy 14",
            "[center]", "[] [grow,fill] [42!,fill] [54!,fill]").apply {
            background = paper
            isOpaque = true
            add(panel("insets 4, gap 2, fill", "[grow,fill,sg][grow,fill,sg][grow,fill,sg]").apply {
                background = strip
                isOpaque = true
                putClientProperty(FlatClientProperties.STYLE, "arc: 24")
                modes.values.forEach { add(it.choice(), "h 38!") }
            }, "w 368!")
            add(dial, "grow, wmin 300, hmin 270")
            add(choices, "w 368!, hidemode 3")
            add(controls, "w 310!, hidemode 3")
            add(JPanel(BorderLayout(8, 0)).apply {
                isOpaque = false
                add(cancel, BorderLayout.WEST)
                add(start, BorderLayout.CENTER)
            }, "w 368!")
        }
        val sidebar = panel("insets 24 28 28 28, wrap 1, fill, gapy 12", "[grow,fill]",
            "[][][][grow,fill][][][76!,fill][40!,fill]").apply {
            border = MatteBorder(0, 1, 0, 0, line)
            add(label("Today", 21, strong = true), "split 2, growx")
            add(date)
            add(total, "split 2, w pref!")
            add(sessions, "aligny bottom, gapbottom 4, growx")
            add(JSeparator(), "gaptop 4")
            add(agenda.view, "wmin 0, hmin 140")
            add(JSeparator())
            add(label("Last 7 days", 13, muted), "split 2, growx")
            add(weekTotal)
            add(week, "grow")
            add(custom)
        }
        return JPanel(BorderLayout()).apply {
            background = surface
            add(header, BorderLayout.NORTH)
            add(timer, BorderLayout.CENTER)
            sidebar.preferredSize = Dimension(364, 520)
            add(sidebar, BorderLayout.EAST)
            add(notice, BorderLayout.SOUTH)
        }
    }

    private fun miniView() = panel("insets 8 16 8 12, fill, gapx 10", "[grow,fill][][]").apply {
        background = paper
        isOpaque = true
        add(panel("insets 0, wrap 1, gapy 0").apply {
            add(smallTitle, "wmax 148")
            add(smallTime)
        })
        add(smallAction, "w 105!, h 42!")
        add(button("Expand") { setCompact(false) }, "h 42!")
    }

    private fun switchCalendar(show: Boolean) {
        if (show == calendarVisible) return
        calendarVisible = show
        if (show && switching) cancelSwitch()
        if (show) fullBounds = bounds
        contentPane = if (show) calendar else full
        if (show) {
            val area = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            setSize(maxOf(width, minOf(1180, area.width)), maxOf(height, minOf(780, area.height)))
            setLocationRelativeTo(null)
            calendar.open()
            schedule.refreshVisible(System.currentTimeMillis(), returning = true)
        } else bounds = fullBounds
        render()
        revalidate()
        repaint()
    }

    private fun setCompact(value: Boolean) {
        if (switching) cancelSwitch()
        compact = value
        if (!value) schedule.refreshVisible(System.currentTimeMillis(), returning = true)
        if (value) fullBounds = bounds
        extendedState = NORMAL
        contentPane = if (value) mini else full
        minimumSize = if (value) Dimension(405, 116) else Dimension(790, 620)
        if (value) setSize(405, 116) else bounds = fullBounds
        if (isAlwaysOnTopSupported) isAlwaysOnTop = value
        rootPane.defaultButton = if (value) smallAction else start
        revalidate()
        repaint()
    }

    private fun fullScreen() {
        if (screen != null || closed) return
        if (switching) cancelSwitch()
        val view = FocusScreen(this, ::primaryAction) { change { s, _ -> s.extend() } }
        screen = view
        render()
        try { view.isVisible = true } finally {
            screen = null
            view.dispose()
            if (!closed) {
                render()
                requestFocus()
                rootPane.defaultButton?.requestFocusInWindow()
            }
        }
    }

    fun showWindow() {
        isVisible = true
        extendedState = extendedState and ICONIFIED.inv()
        toFront()
    }

    private fun quit() {
        if (schedule.working || saving || updates.saving) {
            JOptionPane.showMessageDialog(this, "Wait for the change to finish saving before quitting.")
            return
        }
        if (state.timers.active != null) {
            showWindow()
            val answer = JOptionPane.showConfirmDialog(this,
                "The timer will be saved. You won’t get an alert while Time Left is closed.",
                "Quit Time Left?", JOptionPane.OK_CANCEL_OPTION)
            if (answer != JOptionPane.OK_OPTION) return
        }
        dispose()
    }

    override fun dispose() {
        if (closed) return
        closed = true
        pendingHint.stop()
        ticker.stop()
        freshness.stop()
        model.close()
        tray?.let { SystemTray.getSystemTray().remove(it) }
        super.dispose()
    }

    private fun cancelSwitch() {
        switching = false
        mode = state.timers.active?.kind?.takeIf { state.canPause } ?: TimerKind.FOCUS
        preset = null
        render()
    }

    private fun primaryAction() {
        val chosen = mode
        val length = preset ?: state.minutes(chosen)
        val replace = switching
        change { s, now ->
            when {
                replace -> s.reset().start(chosen, now, length)
                s.canPause -> s.togglePause(now)
                s.timers.active != null -> s.reset()
                else -> s.start(chosen, now, length)
            }
        }
    }

    private fun startUntil(kind: TimerKind, title: String, end: Long) = change { s, now ->
        if (s.timers.active == null && end > now) s.until(kind, title, end, now) else s
    }

    private fun tick() {
        if (needsSettlement()) {
            if (!saving) change { s, _ -> s }
        } else render()
    }

    private fun needsSettlement() = state.timers.activeAlreadyCredited ||
        state.timers.active != null && state.remaining(System.currentTimeMillis()) <= 0

    private fun showNotice(message: String) {
        notice.text = message
        notice.isVisible = message.isNotEmpty()
        notice.border = BorderFactory.createEmptyBorder(8, 24, 8, 24)
        if (compact && message.isNotEmpty()) smallTitle.text = message
        if (screen != null) render()
    }

    // Only the timer that was visible when the user acted can be changed.
    // The writer settles a deadline before applying the command or a peer's state.
    private fun change(targeted: Boolean = true, action: (DesktopState, Long) -> DesktopState) {
        if (closed || saving) return
        val shown = state.timers
        saving = true
        showNotice("")
        pendingHint.restart()
        enableActions(false)
        model.session.change { current, now ->
            if (targeted && (shown.active != current.timers.active ||
                    shown.completed?.id != current.timers.completed?.id)) current else action(current, now)
        }.whenComplete { _, error ->
            SwingUtilities.invokeLater {
                if (closed) return@invokeLater
                saving = false
                pendingHint.stop()
                enableActions(true)
                render()
                if (error == null) showNotice("") else {
                    showNotice("Timer not saved. Check storage and file permissions, then try again.")
                    if (needsSettlement()) {
                        ticker.initialDelay = 30_000
                        ticker.restart()
                    }
                }
            }
        }
    }

    private fun enableActions(enabled: Boolean) {
        start.isEnabled = enabled
        smallAction.isEnabled = enabled
        reset.isEnabled = enabled
        extend.isEnabled = enabled && state.canExtend
        settingsButton.isEnabled = enabled && !updates.saving
        modes.values.forEach { it.isEnabled = enabled }
        lengths.forEach { it.isEnabled = enabled }
        otherLength.isEnabled = enabled
        cancel.isEnabled = enabled
    }

    private fun committed(before: DesktopState, next: DesktopState, justFinished: Boolean) {
        if (closed) return
        val finished = next.timers.completed
        if (finished != null && before.timers.completed != finished) {
            mode = next.timers.nextSessionKind
            if (justFinished && (!nearby.enabled || !before.timers.mirrored) &&
                System.currentTimeMillis() - finished.endsAt < MINUTE) notifyFinished(finished.kind, next.sound)
        }
        if (before.timers.active != next.timers.active) {
            switching = false
            preset = null
        }
        state = next
        if (before.dark != next.dark) {
            if (editor.isInitialized()) {
                installAppearance(next.dark, this, mini, calendar)
                calendar.updateAppearance()
            } else installAppearance(next.dark, this, mini)
            agenda.invalidate()
        }
        updateBadge()
        day = null
        if (!saving) render()
    }

    private fun render() {
        val now = System.currentTimeMillis()
        val timers = state.timers
        val active = timers.active
        val finished = timers.completed
        val idle = active == null && finished == null
        val paused = state.pausedMillis != null
        val minutes = preset ?: state.minutes(mode)
        val left = if (idle || switching) minutes * MINUTE else state.remaining(now).coerceAtLeast(0)
        val heading = when {
            switching -> modeName(mode)
            finished != null -> "Complete"
            paused -> "Paused"
            active?.kind == TimerKind.EVENT -> "Event"
            active != null -> active.title
            else -> modeName(mode)
        }
        val hint = when {
            switching -> {
                val current = when (active?.kind) {
                    TimerKind.BREAK -> "Break"
                    TimerKind.LONG_BREAK -> "Long break"
                    TimerKind.FOCUS -> "Focus"
                    else -> "Timer"
                }
                current + (if (paused) " paused · " else " · ") + formatCountdown(state.remaining(now)) + " left"
            }
            finished != null -> finished.title
            paused -> "Resume when ready"
            active?.kind == TimerKind.EVENT -> active.title
            active == null -> "Finish by " + time(now + left)
            else -> "Ends at " + time(active.endsAt)
        }
        val digits = formatCountdown(left)
        val fraction = if (active == null || switching) 1.0 else left.toDouble() / (active.endsAt - active.startedAt)
        val kind = if (switching) mode else active?.kind ?: mode
        val onBreak = kind == TimerKind.BREAK || kind == TimerKind.LONG_BREAK
        dial.display(heading.uppercase(), digits, hint, fraction, onBreak)
        val windowTitle = if (switching) formatCountdown(state.remaining(now)) + " — Time Left" else if (active != null) "$digits · $heading — Time Left" else "$heading — Time Left"
        if (title != windowTitle) {
            title = windowTitle
            tray?.toolTip = windowTitle
        }
        smallTitle.text = heading
        smallTime.text = digits
        val action = when {
            switching -> "Switch to " + modeName(mode).lowercase(java.util.Locale.ROOT)
            paused -> "Resume"
            state.canPause -> "Pause"
            active != null -> "Dismiss"
            else -> "Start " + modeName(mode).lowercase(java.util.Locale.ROOT)
        }
        start.text = action
        smallAction.text = if (active == null) "Start" else action
        screen?.display(heading, digits, hint, if (finished != null) 0.0 else fraction, onBreak, action,
            !saving, state.canPause, state.canExtend, notice.text.ifEmpty {
                if (!nearby.enabled || active == null) ""
                else if (timers.mirrored) "Completion alert on the device that started this timer"
                else "Completion alert on this device"
            })
        modes.forEach { (kind, button) ->
            button.selectedStyle((if (switching) mode else active?.kind ?: mode) == kind)
        }
        val presets = when (mode) {
            TimerKind.FOCUS -> listOf(15, 25, 50)
            TimerKind.LONG_BREAK -> listOf(15, 20, 30)
            else -> listOf(5, 10, 15)
        }
        val options = (listOf(state.minutes(mode)) + presets).distinct().take(3).sorted()
        lengths.zip(options).forEach { (button, value) ->
            button.text = "$value min"
            button.actionCommand = value.toString()
            button.selectedStyle(minutes == value)
        }
        otherLength.selectedStyle(minutes !in options)
        choices.isVisible = idle || switching
        cancel.isVisible = switching
        controls.isVisible = !idle && !switching
        reset.text = if (finished != null) "Done" else "Reset"
        reset.isVisible = state.canPause || finished != null
        extend.isVisible = state.canPause
        extend.isEnabled = !saving && state.canExtend
        custom.isEnabled = !saving && active == null
        val today = local(now).toLocalDate()
        if (day != today) {
            day = today
            date.text = today.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
            val count = timers.completedToday(now)
            total.text = count.toString()
            val goal = timers.progress?.dailyGoal ?: 4
            sessions.text = "of $goal focus sessions" + if (count >= goal) "  ·  Goal met" else ""
            val recent = week.update(timers, today)
            weekTotal.text = if (recent == 1) "1 session" else "$recent sessions"
        }
        agenda.update(now)
        if (calendarVisible) calendar.tick(now, active?.let { formatCountdown(state.remaining(now)) })
        rootPane.defaultButton = when {
            calendarVisible -> null
            compact -> smallAction
            else -> start
        }
        ticker.initialDelay = if (active != null && !paused) nextCountdownUpdate(state.remaining(now)).coerceAtLeast(1).toInt()
            else minOf(MINUTE - now.mod(MINUTE), agenda.delayUntilChange(now)).coerceAtLeast(1).toInt()
        ticker.restart()
    }

    private fun modeName(kind: TimerKind) = modes.getValue(kind).text

    private fun JButton.selectedStyle(selected: Boolean) {
        background = if (selected) green else if (this in modes.values) strip else surface
        foreground = if (selected) surface else muted
        isSelected = selected
    }

    private fun updateBadge() {
        settingsButton.text = if (state.timers.active == null && updates.offer != null) "Settings • Update" else "Settings"
    }

    private fun settings() {
        val initialFocus = state.timers.focusMinutes
        val initialRest = state.timers.breakMinutes
        val focus = number(state.timers.focusMinutes, 1, 180)
        val rest = number(state.timers.breakMinutes, 1, 180)
        val initialLong = state.timers.longBreakMinutes
        val initialInterval = state.timers.longBreakEvery
        val initialGoal = state.timers.progress?.dailyGoal ?: 4
        val longBreak = number(initialLong, 1, 180)
        val interval = number(initialInterval, 1, 12)
        val goal = number(initialGoal, 1, 12)
        val sound = JCheckBox("Play a sound at completion", state.sound)
        val appearance = JCheckBox("Dark appearance", state.dark)
        val automatic = JCheckBox("Check GitHub daily while open", updates.checks.enabled)
        val fields = panel("insets 8, wrap 2, gap 16 10", "[grow,fill,270:300:][90!,fill]").apply {
            add(label("Session lengths (1–180 minutes)", 13, muted), "span 2")
            add(label("Focus minutes"))
            add(focus)
            add(label("Break minutes"))
            add(rest)
            add(label("Long break minutes"))
            add(longBreak)
            add(label("Long break after (sessions)"))
            add(interval)
            add(label("Daily focus goal (sessions)"))
            add(goal)
            add(sound, "span 2")
            add(appearance, "span 2")
            add(button("Nearby devices…") { showDevices(this@TimerWindow, nearby) }, "span 2")
            add(JSeparator(), "span 2, growx")
            add(label("Time Left " + updates.version, strong = true), "span 2")
            add(automatic, "span 2")
            add(label("GitHub sees your IP address. Timer data stays private.", 13, muted), "span 2")
            add(label("You choose when to download and install.", 13, muted), "span 2")
            val checks = updates.checks
            if (checks.failed) add(label("Couldn’t check GitHub. We’ll retry later.", 13, muted), "span 2")
            val offer = updates.offer
            if (offer != null) {
                add(externalButton("View " + offer.version + " on GitHub", offer.page) {
                    openBrowser(java.net.URI(offer.page))
                }, "span 2")
            } else if (checks.enabled && !checks.failed) {
                add(label(if (checks.latest == null) "Checking…" else "Up to date", 13, muted), "span 2")
            }
        }
        if (!confirm("Settings", fields, focus, rest, longBreak, interval, goal)) return
        updates.setEnabled(automatic.isSelected).whenComplete { _, failure ->
            if (!closed) {
                settingsButton.isEnabled = !saving
                if (failure == null) updates.refresh(System.currentTimeMillis())
                else JOptionPane.showMessageDialog(this, "Could not save your update preference. Check file permissions.")
            }
        }
        preset = null
        val selectedFocus = (focus.value as Int).takeUnless { it == initialFocus }
        val selectedRest = (rest.value as Int).takeUnless { it == initialRest }
        val selectedLong = (longBreak.value as Int).takeUnless { it == initialLong }
        val selectedInterval = (interval.value as Int).takeUnless { it == initialInterval }
        val selectedGoal = (goal.value as Int).takeUnless { it == initialGoal }
        val soundEnabled = sound.isSelected
        val dark = appearance.isSelected
        change(targeted = false) { s, now ->
            val timers = s.timers.withDurations(selectedFocus, selectedRest, selectedLong, selectedInterval)
            val progress = if (selectedGoal == null) timers.progress else
                (timers.progress ?: FocusProgress.importHistory(timers.focusFinishedAt, now, java.time.ZoneId.systemDefault()))
                    .copy(dailyGoal = selectedGoal)
            s.copy(timers = timers.copy(progress = progress), sound = soundEnabled, dark = dark)
        }
    }

    private fun chooseTime() {
        val target = local(System.currentTimeMillis() + 30 * MINUTE)
        val hours = number(target.hour, 0, 23)
        val minutes = number(target.minute, 0, 59)
        val fields = panel("insets 8, wrap 2, gap 14 8", "[100!,fill][100!,fill]").apply {
            add(label("Hour (0–23)"))
            add(label("Minute"))
            add(hours)
            add(minutes)
            add(label("Past times count down to tomorrow.", 13, muted), "span 2")
        }
        if (!confirm("Count down to a time", fields, hours, minutes)) return
        startUntil(TimerKind.FREE_TIME, "Free time", nextTime(System.currentTimeMillis(),
            hours.value as Int, minutes.value as Int))
    }

    private fun number(value: Int, min: Int, max: Int) = JSpinner(SpinnerNumberModel(value, min, max, 1)).apply {
        (editor as JSpinner.NumberEditor).textField.focusLostBehavior = JFormattedTextField.PERSIST
    }

    private fun confirm(title: String, fields: JPanel, vararg inputs: JSpinner): Boolean {
        while (JOptionPane.showConfirmDialog(this, fields, title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                inputs.forEach { it.commitEdit() }
                return true
            } catch (_: java.text.ParseException) {
                JOptionPane.showMessageDialog(this, "Enter a whole number in the allowed range.")
            }
        }
        return false
    }
}
