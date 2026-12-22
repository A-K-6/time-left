package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import dev.calendarquiet.core.FocusProgress
import dev.calendarquiet.core.activePlan
import dev.calendarquiet.core.durationChoices
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.formatCountdown
import dev.calendarquiet.core.nextCountdownUpdate
import dev.calendarquiet.core.previewBreak
import dev.calendarquiet.core.previewFocus
import dev.calendarquiet.core.restChoices
import java.awt.*
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.swing.*
import javax.swing.border.MatteBorder

internal class TimerWindow @JvmOverloads constructor(
    private val model: DesktopModel, enablePanel: Boolean = false, background: Boolean = false,
    systemReminder: ((Boolean) -> Unit)? = null,
) : JFrame("Time Left") {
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
    private var calendarBounds: Rectangle? = null
    private var day: LocalDate? = null
    private val clock = SessionClock()
    private var plannedRest: Int? = null
    private val restChoices = List(3) { index ->
        button("") {
            plannedRest = if (index == 0) null else it.actionCommand.toInt()
            render()
        }.choice(Tone.PAPER).apply { font = face(13, true) }
    }
    private val afterFocus = panel("insets 0, gap 4, fillx", "[][grow,fill][grow,fill][grow,fill]").apply {
        add(label("After focus", 13, muted), "gapright 5")
        restChoices.forEach { add(it, "wmin 0, h 38!") }
    }
    private val week = Week()
    private val date = label("", 13, muted)
    private val total = label("", 24, strong = true)
    private val sessions = label("focus sessions", 14, muted)
    private val weekTotal = label("", 13, muted, true)
    private val modes = mapOf(TimerKind.FOCUS to "Focus", TimerKind.BREAK to "Break", TimerKind.LONG_BREAK to "Long break").mapValues { (kind, name) ->
        button(name) {
            val active = state.timers.active
            if ((switching || state.timers.completed != null) && mode == kind) return@button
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
    private val lengths = List(4) {
        button("") {
            preset = it.actionCommand.toInt()
            render()
        }
    }
    private val otherLength = button("Custom") {
        val duration = number(selectedMinutes(), 1, 180)
        val fields = panel("insets 8, gap 12").apply {
            add(label("Minutes (1–180)").apply { labelFor = duration })
            add(duration, "w 110!, h 44!")
        }
        if (confirm("This session only", fields, duration)) {
            preset = duration.value as Int
            render()
        }
    }
    private val choices = panel("insets 0, gap 3, fill", "[grow,fill,sg]".repeat(4) + "[grow,fill]").apply {
        for (choice in lengths + otherLength) {
            choice.choice()
            choice.font = face(13, true)
            add(choice, if (choice == otherLength) "wmin pref" else "wmin 0")
        }
    }
    private val reset = button("Reset") {
        val active = state.timers.active
        if (active?.kind == TimerKind.FOCUS && active.durationMillis - state.remaining(System.currentTimeMillis()) >= MINUTE) {
            val answer = JOptionPane.showOptionDialog(this, "This focus won’t count as completed.", "End focus?",
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, arrayOf("Keep going", "End focus"), "Keep going")
            if (answer != 1 || state.timers.active != active) return@button
        }
        if (state.timers.completed != null) {
            mode = TimerKind.FOCUS
            preset = null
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
    private val smallRail = SessionRail()
    private val panelHint = label("Panel unavailable · close again to quit", 12, muted).apply { isVisible = false }
    private val smallNotice = label("", 12, muted).apply { isVisible = false }
    private val smallSecondary = button("+1 min") { secondaryAction() }
    private val smallTitle = label("", 12, muted, true)
    private val smallAction = button("") { primaryAction() }.primary().apply { font = face(14, true) }
    private val schedule = model.schedule
    private val reminderPopup by lazy { EventReminderPopup(this, ::doneReminder, ::openReminder, systemReminder) }
    private val reminders = DesktopReminders(schedule, model.initial, ::saveReminderReceipts) { items, inApp, sound ->
        reminderPopup.update(items, inApp, showTitles = inApp, sound = sound)
    }
    private var calendarVisible = false
    private var startingFromEventDialog = false
    private var refreshAfterEvent = false
    // Load the schedule immediately for Today. Build the editor and its grid on first use.
    private val editor = lazy(LazyThreadSafetyMode.NONE) {
        CalendarPanel(schedule, { switchCalendar(false) }, { state.timers.active == null }, { event ->
            startEvent(event)
            switchCalendar(false)
        }, ::startSelectedFocus)
    }
    private val calendar by editor
    private val agenda = Agenda(schedule, { state }, { switchCalendar(true) }, { calendar.connections.show(this) },
        ::startEvent, ::startUntil, { minutes -> change { s, now ->
            if (s.timers.active == null)
                s.start(TimerKind.FOCUS, now, minutes) else s
        } }, { switchCalendar(true); calendar.newEventToday() })
    private val settingsButton = button("Settings") { settings() }
    private val updates = model.updates
    private val nearby = model.nearby
    private val devices = button("Devices") { showDevices(this, nearby, model.startup) }.quiet().apply {
        toolTipText = "Nearby devices · up to date / trusted"
    }
    private val full = fullView()
    private val mini = miniView()
    private val ticker = Timer(1000) { tick() }.apply { isRepeats = false }
    private var lastVisible = System.currentTimeMillis()
    private val freshness = Timer(15_000) { refreshVisible() }
    private val statusPanel = if (enablePanel) TimerPanel(::panelAction) {
        if (!closed && !model.background && !isVisible) showTimer(mini = true)
    } else null

    init {
        defaultCloseOperation = DO_NOTHING_ON_CLOSE
        addWindowFocusListener(object : WindowAdapter() {
            override fun windowGainedFocus(e: WindowEvent) = updateReminders(System.currentTimeMillis())
            override fun windowLostFocus(e: WindowEvent) = updateReminders(System.currentTimeMillis())
        })
        addWindowListener(object : WindowAdapter() {
            override fun windowActivated(e: WindowEvent) = refreshVisible(activated = true)
            override fun windowClosing(e: WindowEvent) {
                when {
                    statusPanel?.available == true -> isVisible = false
                    state.timers.active != null && state.panelMode != PanelMode.OFF && !compact -> {
                        if (calendarVisible) switchCalendar(false)
                        setCompact(true)
                        panelHint.isVisible = !smallNotice.isVisible
                    }
                    state.timers.active == null && (state.eventReminders.enabled ||
                        model.foreground.log.monitoring || model.foreground.log.sitesEnabled) -> {
                        val activity = when {
                            !state.eventReminders.enabled -> "recording screen time"
                            !model.foreground.log.monitoring && !model.foreground.log.sitesEnabled -> "receiving event reminders"
                            else -> "recording screen time and receiving event reminders"
                        }
                        val choice = JOptionPane.showOptionDialog(this@TimerWindow,
                            "Minimize to keep $activity.\nQuitting stops this until you reopen Time Left.",
                            "Keep Time Left running?", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE,
                            null, arrayOf("Minimize", "Quit", "Cancel"), "Minimize")
                        when (choice) {
                            0 -> extendedState = extendedState or ICONIFIED
                            1 -> quit()
                        }
                    }
                    else -> quit()
                }
            }
        })
        iconImage = logo(128)
        contentPane = full
        val mod = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
        if (!mac || background) rootPane.registerKeyboardAction({ quit() }, KeyStroke.getKeyStroke(KeyEvent.VK_Q, mod),
            JComponent.WHEN_IN_FOCUSED_WINDOW)
        full.registerKeyboardAction({ switchCalendar(true) }, KeyStroke.getKeyStroke(KeyEvent.VK_2, mod),
            JComponent.WHEN_IN_FOCUSED_WINDOW)
        full.registerKeyboardAction({ if (switching) cancelSwitch() }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW)
        for (panel in listOf(full, mini)) {
            panel.registerKeyboardAction({ setCompact(!compact) },
                KeyStroke.getKeyStroke(KeyEvent.VK_M, mod or InputEvent.SHIFT_DOWN_MASK), JComponent.WHEN_IN_FOCUSED_WINDOW)
            panel.registerKeyboardAction({ fullScreen() }, KeyStroke.getKeyStroke(KeyEvent.VK_F11, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW)
        }
        fit(1024, 740, 480, 480)
        setLocationRelativeTo(null)
        model.onCommit = ::committed
        model.onUpdate = ::updateBadge
        model.onDevices = { devices.text = it }
        schedule.onChange = {
            reminders.invalidate()
            agenda.invalidate()
            if (editor.isInitialized()) calendar.update()
            render()
        }
        updateBadge()
        model.background = background
        if (!background || state.eventReminders.enabled) startCalendar()
        // Order startup before close and release of the single-instance lock.
        if (nearby.enabled) model.session.storage.execute { runCatching { nearby.start() } }
        tick()
    }

    private fun startCalendar() {
        schedule.start()
        freshness.start()
    }

    private fun refreshVisible(activated: Boolean = false) {
        val visible = isShowing && extendedState and ICONIFIED == 0
        if (!visible && !state.eventReminders.enabled) return
        val now = System.currentTimeMillis()
        // Swing timers may resume late after suspend, even without a window activation.
        val returning = activated || now - lastVisible !in 0..30_000
        lastVisible = now
        if (!compact || state.eventReminders.enabled) {
            // Closing the event dialog activates this window. Don't invalidate the
            // user's own queued countdown with that read. Other changes still apply.
            if (activated && startingFromEventDialog && !refreshAfterEvent) refreshAfterEvent = true
            else schedule.refreshVisible(now, returning)
        }
        if (returning) {
            reminders.invalidate()
            tick()
        }
        if (visible) updates.refresh(now)
    }

    private fun updateReminders(now: Long) {
        if (closed) return
        val inApp = isShowing && isFocused && extendedState and ICONIFIED == 0 && !compact && screen == null
        reminders.update(state.eventReminders, now, inApp)
    }

    private fun saveReminderReceipts(receipts: Map<String, Long>) {
        model.session.change { current, _ -> current.copy(reminderReceipts = receipts) }.whenComplete { _, error ->
            if (error != null) SwingUtilities.invokeLater {
                if (!closed) showNotice("Couldn’t save reminder history. An alert may repeat after restart.")
            }
        }
    }

    private fun doneReminder(key: String) {
        if (!closed && reminders.dismiss(key) != null) render()
    }

    private fun openReminder(key: String) {
        if (closed) return
        val item = reminders.dismiss(key) ?: return
        render()
        if (item.end <= System.currentTimeMillis() || item !in schedule.events) return
        screen?.dispose()
        if (compact) setCompact(false)
        showWindow()
        switchCalendar(true)
        calendar.reveal(item)
    }

    private fun fullView(): JPanel {
        val history = button("History") {
            showHistory(this@TimerWindow, recorder = model.foreground) { state.timers.focusFinishedAt }
        }.quiet().withSymbol(Symbol.HISTORY)
        val header = TimerHeader(history, devices.withSymbol(Symbol.DEVICES), settingsButton.quiet().withSymbol(Symbol.SETTINGS))
        val timer = panel("insets 18 12 10 12, wrap 1, fill, gapy 10",
            "[grow,center]", "[] [172:320:410,grow,fill] [] [90!,fill] []").apply {
            background = paper
            isOpaque = true
            add(panel("insets 4, gap 2, fill", "[grow,fill,sg]".repeat(3)).apply {
                background = strip
                isOpaque = true
                putClientProperty(FlatClientProperties.STYLE, "arc: 30")
                modes.values.forEach { add(it.choice(Tone.SURFACE), "h 36!") }
            }, "w 400!")
            add(clock, "w 400!")
            add(JPanel(BorderLayout(8, 0)).apply {
                isOpaque = false
                add(cancel, BorderLayout.WEST)
                add(start, BorderLayout.CENTER)
            }, "w 344!, h 54!")
            add(panel("insets 0, wrap, gapy 8, fillx, hidemode 3", "[grow,fill]").apply {
                add(choices, "h 42!")
                add(afterFocus, "h 40!")
                add(controls, "h 42!")
            }, "w 400!, gaptop 6")
            add(ActionRow("insets 8 0 0 0, gapx 4, center").apply {
                border = MatteBorder(1, 0, 0, 0, line)
                add(button("Mini timer") { setCompact(true) }.quiet(3).withSymbol(Symbol.MINI).apply {
                    toolTipText = if (mac) "Mini timer (⌘⇧M)" else "Mini timer (Ctrl+Shift+M)"
                })
                add(button("Full screen") { fullScreen() }.quiet(3).withSymbol(Symbol.EXPAND).apply {
                    toolTipText = "Full screen (F11)"
                })
                add(custom.quiet(3, Tone.PAPER))
                components.filterIsInstance<JButton>().forEach { it.background = paper; it.foreground = muted }
            }, "wmin 0, growx, wmax 490")
        }
        val today = panel("insets 22 24, wrap 1, fill, gapy 12", "[grow,fill]",
            "[][grow,fill][][][][86!,fill]").apply {
            background = surface
            isOpaque = true
            border = MatteBorder(0, 1, 0, 0, line)
            add(label("Today", 24, strong = true), "split 2, growx")
            add(date, "w pref!")
            add(agenda.view, "wmin 0, hmin 196")
            add(JSeparator())
            add(label("Focus goal", 16, strong = true), "split 3, growx")
            add(total, "w pref!")
            add(sessions, "aligny bottom, gapbottom 3")
            add(label("Last 7 days", 13, muted), "split 2, growx")
            add(weekTotal, "w pref!")
            add(week, "grow")
        }
        return JPanel(BorderLayout()).apply {
            background = surface
            add(header, BorderLayout.NORTH)
            add(verticalScroll(Workspace(timer, today), paper), BorderLayout.CENTER)
            add(notice, BorderLayout.SOUTH)
        }
    }

    private fun miniView() = panel("insets 8 14 8 12, fill, gap 6 4, hidemode 3, wrap 4", "[grow,fill][][][]",
        "[grow,center][][]").apply {
        background = paper
        isOpaque = true
        add(panel("insets 0, wrap 1, gapy 0").apply {
            add(smallTitle, "wmax 148")
            add(smallTime)
        })
        add(smallAction, "w 98!, h 42!")
        add(smallSecondary, "w 82!, h 42!")
        add(button("Expand") { setCompact(false) }.quiet().withSymbol(Symbol.EXPAND), "h 42!, wrap")
        add(smallRail, "span, growx, h 5!")
        add(smallNotice, "span, growx, wmin 0")
        add(panelHint, "span, growx")
    }

    private fun switchCalendar(show: Boolean) {
        if (show == calendarVisible) return
        calendarVisible = show
        if (show && switching) cancelSwitch()
        if (show) fullBounds = bounds else calendarBounds = bounds
        contentPane = if (show) calendar else full
        if (show) {
            // Growing the viewport on return would shift the last hours of the day up the grid.
            val saved = calendarBounds
            if (saved != null) restoreBounds(saved, 790, 560) else {
                fit(1180, 780, 790, 560, keepSize = true)
                setLocationRelativeTo(null)
            }
            calendar.open()
            schedule.refreshVisible(System.currentTimeMillis(), returning = true)
        } else restoreBounds(fullBounds, 480, 480)
        render()
        if (!show) start.requestFocusInWindow()
        revalidate()
        repaint()
    }

    private fun restoreBounds(saved: Rectangle, minWidth: Int, minHeight: Int) {
        // The user may have moved the calendar or mini timer to a smaller monitor.
        val area = usableBounds()
        minimumSize = Dimension(minOf(ui(minWidth), area.width), minOf(ui(minHeight), area.height))
        val w = saved.width.coerceIn(minimumSize.width, area.width)
        val h = saved.height.coerceIn(minimumSize.height, area.height)
        setBounds(saved.x.coerceIn(area.x, area.x + area.width - w),
            saved.y.coerceIn(area.y, area.y + area.height - h), w, h)
    }

    private fun setCompact(value: Boolean) {
        if (switching) cancelSwitch()
        compact = value
        panelHint.isVisible = false
        smallNotice.isVisible = value && notice.isVisible
        if (!value) schedule.refreshVisible(System.currentTimeMillis(), returning = true)
        if (value) fullBounds = bounds
        extendedState = NORMAL
        contentPane = if (value) mini else full
        if (value) fit(460, 116, 460, 116) else restoreBounds(fullBounds, 480, 480)
        if (isAlwaysOnTopSupported) isAlwaysOnTop = value
        rootPane.defaultButton = if (value) smallAction else start
        rootPane.defaultButton.requestFocusInWindow()
        updateReminders(System.currentTimeMillis())
        revalidate()
        repaint()
    }

    private fun fullScreen() {
        if (screen != null || closed) return
        if (switching) cancelSwitch()
        val view = FocusScreen(this, ::primaryAction, ::secondaryAction)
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
        if (model.background) {
            model.background = false
            if (mac && Desktop.isDesktopSupported()) {
                val desktop = Desktop.getDesktop()
                if (desktop.isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) desktop.requestForeground(true)
            }
            if (!freshness.isRunning) startCalendar()
        }
        extendedState = extendedState and ICONIFIED.inv()
        toFront()
        rootPane.defaultButton?.requestFocusInWindow()
    }

    // Replace hidden calendar content before mapping the window, even for a confirmation.
    private fun showTimer(mini: Boolean) {
        screen?.dispose()
        if (calendarVisible) switchCalendar(false)
        if (compact != mini) setCompact(mini)
        showWindow()
    }

    private fun showForConfirmation() {
        if (isVisible) showWindow() else showTimer(mini = true)
    }

    fun quit(): Boolean {
        if (closed) return true
        if (schedule.working || saving || updates.saving || model.foreground.savingSettings) {
            JOptionPane.showMessageDialog(this, "Wait for the change to finish saving before quitting.")
            return false
        }
        if (state.timers.active != null) {
            showForConfirmation()
            val answer = JOptionPane.showConfirmDialog(this,
                "The timer will be saved. You won’t get an alert while Time Left is closed.",
                "Quit Time Left?", JOptionPane.OK_CANCEL_OPTION)
            if (answer != JOptionPane.OK_OPTION) return false
        }
        dispose()
        return true
    }

    override fun dispose() {
        if (closed) return
        closed = true
        pendingHint.stop()
        ticker.stop()
        freshness.stop()
        reminders.update(ReminderSettings(), System.currentTimeMillis(), false)
        model.close()
        statusPanel?.close()
        super.dispose()
    }

    private fun cancelSwitch() {
        switching = false
        mode = state.timers.active?.kind?.takeIf { state.canPause } ?: TimerKind.FOCUS
        preset = null
        render()
        if (!calendarVisible && !compact) start.requestFocusInWindow()
    }

    private fun selectedMinutes() = preset ?: if (state.timers.completed != null && mode == state.timers.nextSessionKind)
        state.timers.nextSessionMinutes else state.minutes(mode)

    private fun primaryAction() {
        val chosen = mode
        val length = selectedMinutes()
        val rest = plannedRest.takeIf { chosen == TimerKind.FOCUS }
        val replace = switching
        change { s, now ->
            when {
                replace -> s.reset().start(chosen, now, length, rest)
                s.canPause -> s.togglePause(now)
                s.timers.active != null -> s.reset()
                else -> s.start(chosen, now, length, rest)
            }
        }
    }

    private fun secondaryAction() {
        if (state.timers.completed != null) reset.doClick(0) else change { s, _ -> s.extend() }
    }

    fun panelAction(command: PanelAction) {
        if (closed) return
        when (command) {
            PanelAction.SHOW, PanelAction.MINI -> showTimer(mini = command == PanelAction.MINI)
            PanelAction.QUIT -> quit()
            PanelAction.DONE -> if (state.timers.completed != null) reset.doClick(0)
            PanelAction.REMINDER_DONE -> statusPanel?.reminderKey?.takeIf { it == reminders.singleKey }?.let(::doneReminder)
            PanelAction.OFF -> {
                if (!isVisible) showTimer(mini = true)
                change(targeted = false) { s, _ -> s.copy(panelMode = PanelMode.OFF) }
            }
            PanelAction.STOP -> {
                if (state.timers.active == null) return
                screen?.dispose()
                showForConfirmation()
                if (switching) cancelSwitch()
                reset.doClick(0)
            }
            else -> {
                val shown = state.timers
                change { current, now ->
                    if (current.timers == shown) current.applyPanelAction(command, now) else current
                }
            }
        }
    }

    private fun startUntil(end: Long) = change { s, now ->
        if (s.timers.active == null && end > now) s.until(TimerKind.FREE_TIME, "Free time", end, now) else s
    }

    private fun startEvent(item: Appointment) {
        if (closed || saving) return
        startingFromEventDialog = !isActive
        change(after = { started, error ->
            startingFromEventDialog = false
            if (refreshAfterEvent) {
                refreshAfterEvent = false
                schedule.refreshVisible(System.currentTimeMillis(), returning = true)
            }
            if (!started && error == null) showNotice("Calendar or timer changed. Check the event.")
        }) { s, now ->
            if (s.timers.active == null && schedule.canTimeEvent(item, now))
                s.until(TimerKind.EVENT, item.title, item.end, now) else s
        }
    }

    private fun startSelectedFocus(request: CalendarFocus) {
        if (closed || saving || !calendarVisible) return calendar.focusFinished("Check the timer and try again.")
        change(after = { started, error ->
            calendar.focusFinished(when {
                error != null -> "Timer not saved. Check storage and try again."
                !started -> "Calendar or timer changed. Check the selection."
                else -> null
            })
            if (started && calendarVisible) switchCalendar(false)
        }, action = request::start)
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
        if (message.isNotEmpty()) panelHint.isVisible = false
        smallNotice.text = message
        smallNotice.isVisible = compact && message.isNotEmpty()
        smallNotice.toolTipText = message
        if (screen != null) render()
    }

    // Only the timer that was visible when the user acted can be changed.
    // The writer settles a deadline before applying the command or a peer's state.
    private fun change(targeted: Boolean = true, after: ((Boolean, Throwable?) -> Unit)? = null,
                       action: (DesktopState, Long) -> DesktopState) {
        if (closed || saving) return
        val shown = state.timers
        saving = true
        showNotice("")
        pendingHint.restart()
        // Disabling a focused button otherwise tabs to the next tool and scrolls the clock away.
        val focusedAction = rootPane.defaultButton?.takeIf { it.hasFocus() }
        focusedAction?.parent?.requestFocusInWindow()
        enableActions(false)
        var changed = false
        model.session.change { current, now ->
            if (targeted && (shown.active != current.timers.active ||
                    shown.completed?.id != current.timers.completed?.id)) current
            else action(current, now).also { changed = it != current }
        }.whenComplete { _, error ->
            SwingUtilities.invokeLater {
                if (closed) return@invokeLater
                saving = false
                pendingHint.stop()
                enableActions(true)
                render()
                if (focusedAction?.parent?.isFocusOwner == true) focusedAction.requestFocusInWindow()
                if (error == null) showNotice("") else {
                    showNotice("Timer not saved. Check storage and file permissions, then try again.")
                    if (needsSettlement()) {
                        ticker.initialDelay = 30_000
                        ticker.restart()
                    }
                }
                after?.invoke(changed && error == null, error)
            }
        }
    }

    private fun enableActions(enabled: Boolean) {
        start.isEnabled = enabled
        smallAction.isEnabled = enabled
        reset.isEnabled = enabled
        extend.isEnabled = enabled && state.canExtend
        smallSecondary.isEnabled = enabled && (state.canExtend || state.timers.completed != null)
        restChoices.forEach { it.isEnabled = enabled }
        settingsButton.isEnabled = enabled && !updates.saving
        modes.values.forEach { it.isEnabled = enabled }
        lengths.forEach { it.isEnabled = enabled }
        otherLength.isEnabled = enabled
        cancel.isEnabled = enabled
    }

    private fun committed(before: DesktopState, next: DesktopState, justFinished: Boolean) {
        if (closed) return
        val finished = next.timers.completed
        if (finished != null) {
            val newCompletion = before.timers.completed != finished
            if (newCompletion || before.timers.nextSessionKind != next.timers.nextSessionKind) {
                mode = next.timers.nextSessionKind
                preset = null
            }
            if (newCompletion && justFinished && (!nearby.enabled || !before.timers.mirrored) &&
                System.currentTimeMillis() - finished.endsAt < MINUTE) notifyFinished(finished.kind, next.sound)
        }
        if (before.timers.active != next.timers.active) {
            if (before.timers.active?.id != next.timers.active?.id) plannedRest = null
            switching = false
            preset = null
        }
        state = next
        if (plannedRest != null && plannedRest !in next.timers.restChoices()) plannedRest = null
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
        updateReminders(now)
        val timers = state.timers
        val active = timers.active
        val finished = timers.completed
        val idle = active == null && finished == null
        val paused = state.pausedMillis != null
        val minutes = selectedMinutes()
        val left = if (active == null || switching) minutes * MINUTE else state.remaining(now).coerceAtLeast(0)
        agenda.update(now, suggestFocus = idle && mode == TimerKind.FOCUS && plannedRest == null)
        val choosingFocus = (idle || switching) && mode == TimerKind.FOCUS
        val plan = when {
            choosingFocus -> agenda.available.previewFocus(now, minutes, plannedRest)
            active != null && !switching -> agenda.available.activePlan(now, active)
            mode == TimerKind.BREAK || mode == TimerKind.LONG_BREAK -> agenda.available.previewBreak(now, minutes)
            else -> null
        }
        val heading = when {
            switching -> modeName(mode)
            finished != null -> if (finished.kind == TimerKind.FOCUS) "Focus complete" else "Session complete"
            paused -> "Paused"
            active?.kind == TimerKind.EVENT -> "Event"
            active != null -> active.title
            else -> plan?.idleHeading ?: "Ready"
        }
        var shortHint: String? = null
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
            finished != null -> "Up next · " + modeName(mode).lowercase(java.util.Locale.ROOT)
            paused -> "Resume when ready"
            active?.kind == TimerKind.EVENT -> active.title
            else -> {
                val end = active?.endsAt ?: (now + left)
                val finish = local(end)
                val today = local(now).toLocalDate()
                val prefix = if (active == null && plan?.rest != null) "Focus ends" else "Ends"
                shortHint = when (finish.toLocalDate()) {
                    today -> null
                    today.plusDays(1) -> "Ends ${time(end)} tomorrow"
                    else -> finish.format(DateTimeFormatter.ofPattern("HH:mm · d MMM"))
                }
                if (shortHint == null) "$prefix at ${time(end)}" else "$prefix ${endLabel(end, now)}"
            }
        }
        val digits = formatCountdown(left)
        val fraction = if (active == null || switching) 1.0 else left.toDouble() / (active.endsAt - active.startedAt)
        val kind = if (switching) mode else active?.kind ?: mode
        val onBreak = kind == TimerKind.BREAK || kind == TimerKind.LONG_BREAK
        clock.display(heading, digits, hint, fraction, onBreak, plan, shortHint)
        // Window titles can appear in the system task switcher and screen sharing.
        val windowTitle = if (active != null) formatCountdown(state.remaining(now)) +
            (if (paused) " · Paused" else "") + " — Time Left" else "Time Left"
        if (title != windowTitle) title = windowTitle
        // A quiet Mac login needs a menu item before the first timer. Respect
        // an explicit Off and return to the saved policy when the user opens us.
        val idleMenu = mac && model.background && state.panelMode == PanelMode.TIMERS
        statusPanel?.display(if (idleMenu) state.copy(panelMode = PanelMode.ALWAYS) else state, now, reminders.singleKey)
        smallTitle.text = when {
            finished != null -> "Next · " + modeName(mode)
            paused -> "Paused"
            active?.kind == TimerKind.EVENT -> "Event"
            active?.kind == TimerKind.FREE_TIME -> "Free time"
            else -> modeName(active?.kind ?: mode)
        }
        smallTitle.foreground = if (onBreak) Tone.BREAK.color else muted
        val presentationHint = if (active?.kind == TimerKind.EVENT && !switching)
            "Ends at " + endLabel(active.endsAt, now) else hint
        smallRail.display(fraction, onBreak, plan)
        smallRail.toolTipText = plan?.summary ?: presentationHint
        smallTime.text = digits
        val miniSize = when {
            digits.length <= 5 -> 30
            digits.length <= 7 -> 25
            else -> 21
        }
        if (smallTime.font.size != ui(miniSize)) smallTime.font = face(miniSize, true)
        val action = when {
            switching -> "Switch to " + modeName(mode).lowercase(java.util.Locale.ROOT)
            paused -> "Resume"
            state.canPause -> "Pause"
            active != null -> "Dismiss"
            finished?.plannedBreakMinutes == minutes -> "Start $minutes min rest"
            else -> "Start " + modeName(mode).lowercase(java.util.Locale.ROOT)
        }
        start.timerAction(action)
        smallAction.text = if (active == null) "Start" else action
        smallSecondary.text = if (finished != null) "Done" else "+1 min"
        smallSecondary.isVisible = state.canPause || finished != null
        smallSecondary.isEnabled = !saving && (state.canExtend || finished != null)
        screen?.display(if (active == null) heading else smallTitle.text,
            digits, presentationHint, fraction, onBreak, plan, action,
            !saving, smallSecondary.text.takeIf { smallSecondary.isVisible }, smallSecondary.isEnabled, notice.text.ifEmpty {
                if (!nearby.enabled || active == null) ""
                else if (timers.mirrored) "Completion alert on the device that started this timer"
                else "Completion alert on this device"
            })
        modes.forEach { (kind, button) ->
            button.selectedStyle((if (switching) mode else active?.kind ?: mode) == kind)
        }
        val options = mode.durationChoices(state.minutes(mode))
        lengths.zip(options).forEach { (button, value) ->
            button.text = "$value min"
            button.actionCommand = value.toString()
            button.selectedStyle(minutes == value)
        }
        otherLength.selectedStyle(minutes !in options)
        choices.isVisible = active == null || switching
        afterFocus.isVisible = choosingFocus
        val rests = timers.restChoices()
        restChoices.forEachIndexed { index, choice ->
            val rest = if (index == 0) null else rests[index - 1]
            choice.text = if (rest == null) "Later" else "$rest min rest"
            choice.actionCommand = rest.toString()
            choice.selectedStyle(rest == plannedRest)
            choice.icon = if (choice.isSelected) Symbol.CHECK else null
        }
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
            sessions.text = "of $goal today" + if (count >= goal) "  ·  Goal met" else ""
            val recent = week.update(timers, today)
            weekTotal.text = if (recent == 1) "1 session" else "$recent sessions"
        }
        if (calendarVisible) calendar.tick(now, state)
        rootPane.defaultButton = when {
            calendarVisible -> null
            compact -> smallAction
            else -> start
        }
        val delay = if (active != null && !paused) nextCountdownUpdate(state.remaining(now))
            else minOf(MINUTE - now.mod(MINUTE), agenda.delayUntilChange(now))
        ticker.initialDelay = minOf(delay, reminders.nextWake - now).coerceAtLeast(1).toInt()
        ticker.restart()
    }

    private fun modeName(kind: TimerKind) = modes.getValue(kind).text

    private fun JButton.selectedStyle(selected: Boolean) {
        background = when {
            this in modes.values -> if (selected) surface else strip
            selected && this !in restChoices -> tint
            else -> paper
        }
        foreground = if (selected) accent else muted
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
        val sound = JCheckBox("Play a sound at completion", state.sound).apply { isOpaque = false }
        val reminderControls = ReminderControls(state.eventReminders)
        val appearance = JCheckBox("Dark appearance", state.dark).apply { isOpaque = false }
        val initialPanelMode = state.panelMode
        val panelChoice = JComboBox(PanelMode.entries.toTypedArray()).apply { selectedItem = initialPanelMode }
        val automatic = JCheckBox("Check GitHub daily while open", updates.checks.enabled).apply { isOpaque = false }
        val fields = column("insets 4 24 12 24, fillx, gapy 12, wrap 1").apply {
            add(settingsGroup("[grow,fill][110!,fill]") {
                add(label("Session lengths", 16, strong = true), "split 2, span, growx")
                add(label("1–180 minutes", 13, muted))
                add(panel("insets 0, wrap 3, fillx, gap 14 4", "[grow,fill,sg]".repeat(3)).apply {
                    add(label("Focus", 13, accent, true).apply { labelFor = focus })
                    add(label("Break", 13, Tone.BREAK.color, true).apply { labelFor = rest })
                    add(label("Long break", 13, Tone.BREAK.color, true).apply { labelFor = longBreak })
                    for (field in listOf(focus, rest, longBreak)) add(field, "h 38!")
                }, "span 2, growx")
                add(label("Long break after (sessions)").apply { labelFor = interval })
                add(interval, "h 34!")
                add(label("Daily focus goal (sessions)").apply { labelFor = goal })
                add(goal, "h 34!")
                add(sound, "span 2, h 32!")
            })
            add(reminderControls.view)
            add(settingsGroup {
                add(label("On this computer", 16, strong = true))
                add(button("Nearby devices…") { showDevices(this@TimerWindow, nearby, model.startup) }
                    .quiet(canvas = Tone.PAPER).withSymbol(Symbol.DEVICES).apply { background = paper })
                add(appearance, "span 2, h 32!")
                add(label(if (mac) "Menu bar timer" else "Top panel timer").apply { labelFor = panelChoice })
                add(panelChoice, "growx, h 36!")
                add(paragraph("If unavailable, closing an active timer opens mini mode."), "span 2, growx, wmin 0")
            })
            add(settingsGroup {
                add(label("Time Left " + updates.version, 16, strong = true), "span 2")
                add(automatic, "span 2, h 32!")
                add(paragraph("GitHub sees your IP address. Timer data stays private. You choose when to download and install."),
                    "span 2, growx, wmin 0")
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
            })
        }
        try {
            if (!confirm("Settings", fields, focus, rest, longBreak, interval, goal, settings = true)) return
        } finally { reminderControls.closePreview() }
        updates.setEnabled(automatic.isSelected).whenComplete { _, failure ->
            if (!closed) {
                settingsButton.isEnabled = !saving
                if (failure == null) updates.refresh(System.currentTimeMillis())
                else JOptionPane.showMessageDialog(this, "Could not save your update preference. Check file permissions.")
            }
        }
        val selectedFocus = (focus.value as Int).takeUnless { it == initialFocus }
        val selectedRest = (rest.value as Int).takeUnless { it == initialRest }
        val selectedLong = (longBreak.value as Int).takeUnless { it == initialLong }
        val selectedInterval = (interval.value as Int).takeUnless { it == initialInterval }
        val selectedGoal = (goal.value as Int).takeUnless { it == initialGoal }
        val soundEnabled = sound.isSelected
        val eventReminders = reminderControls.selection
        val dark = appearance.isSelected
        // The panel menu can turn itself off while this dialog is open.
        val selectedPanelMode = (panelChoice.selectedItem as PanelMode).takeUnless { it == initialPanelMode }
        change(targeted = false) { s, now ->
            val timers = s.timers.withDurations(selectedFocus, selectedRest, selectedLong, selectedInterval)
            val progress = if (selectedGoal == null) timers.progress else
                (timers.progress ?: FocusProgress.importHistory(timers.focusFinishedAt, now, java.time.ZoneId.systemDefault()))
                    .copy(dailyGoal = selectedGoal)
            s.copy(timers = timers.copy(progress = progress), sound = soundEnabled, dark = dark,
                panelMode = selectedPanelMode ?: s.panelMode, eventReminders = eventReminders)
        }
    }

    private fun chooseTime() {
        val target = local(System.currentTimeMillis() + 30 * MINUTE)
        val hours = number(target.hour, 0, 23)
        val minutes = number(target.minute, 0, 59)
        val fields = panel("insets 8, wrap 2, gap 14 8", "[132!,fill][132!,fill]").apply {
            add(label("Hour (0–23)").apply { labelFor = hours })
            add(label("Minute").apply { labelFor = minutes })
            add(hours, "h 44!")
            add(minutes, "h 44!")
            add(label("Past times count down to tomorrow.", 13, muted), "span 2")
        }
        if (!confirm("Count down to a time", fields, hours, minutes)) return
        startUntil(nextTime(System.currentTimeMillis(), hours.value as Int, minutes.value as Int))
    }

    private fun number(value: Int, min: Int, max: Int) = JSpinner(SpinnerNumberModel(value, min, max, 1)).apply {
        (editor as JSpinner.NumberEditor).textField.apply {
            focusLostBehavior = JFormattedTextField.PERSIST
            horizontalAlignment = SwingConstants.CENTER
            font = face(16, true)
        }
    }

    private fun confirm(title: String, fields: JPanel, vararg inputs: JSpinner, settings: Boolean = false): Boolean {
        val dialog = JDialog(this, title, true)
        var accepted = false
        val ok = button("OK") {
            try {
                inputs.forEach { it.commitEdit() }
                accepted = true
                dialog.dispose()
            } catch (_: java.text.ParseException) {
                JOptionPane.showMessageDialog(dialog, "Enter a whole number in the allowed range.")
            }
        }.primary()
        dialog.contentPane = panel("insets 0, wrap, gapy 4, fill", "[grow,fill]", "[][grow,fill][]").apply {
            background = surface
            isOpaque = true
            add(label(title, 22, strong = true).apply {
                icon = if (settings) Symbol.SETTINGS else Symbol.TIMER
                iconTextGap = 10
            }, "gap 24 24 20 8")
            if (settings) {
                val scroll = verticalScroll(fields)
                add(scroll, "hmin 0, wmin 0")
                // The initial spinner shares its labels with its neighbours above the editor row.
                dialog.addWindowListener(object : WindowAdapter() {
                    override fun windowOpened(e: WindowEvent) {
                        SwingUtilities.invokeLater { scroll.verticalScrollBar.value = 0 }
                    }
                })
            } else add(fields, "gap 16 16 4 4")
            add(panel("insets 12 24 18 24, fillx, gapx 8", "[grow][][]").apply {
                add(button("Cancel") { dialog.dispose() }.quiet(), "skip, h 42!")
                add(ok, "w 108!, h 44!")
            })
        }
        dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        dialog.rootPane.defaultButton = ok
        dialog.rootPane.registerKeyboardAction({ dialog.dispose() }, KeyStroke.getKeyStroke("ESCAPE"),
            JComponent.WHEN_IN_FOCUSED_WINDOW)
        dialog.pack()
        if (settings) dialog.fit(560, 900, 480, 380) else dialog.isResizable = false
        dialog.setLocationRelativeTo(this)
        dialog.isVisible = true
        return accepted
    }
}
