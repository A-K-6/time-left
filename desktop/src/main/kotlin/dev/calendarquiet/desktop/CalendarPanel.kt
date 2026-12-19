package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import dev.calendarquiet.core.MINUTE
import java.awt.*
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.net.URI
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import javax.swing.*
import javax.swing.border.MatteBorder
import javax.swing.filechooser.FileNameExtensionFilter

private fun compactButton(text: String, action: () -> Unit) = button(text) { action() }.apply {
    putClientProperty(FlatClientProperties.STYLE, "arc: 10; margin: 6,9,6,9; minimumWidth: 0")
    font = face(13, true)
}

private fun LocalDate.monday() = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

internal class CalendarPanel(
    private val model: ScheduleModel,
    private val back: () -> Unit,
    private val idle: () -> Boolean,
    private val timeEvent: (Appointment) -> Unit,
) : JPanel(BorderLayout()) {
    private var chosen = LocalDate.now()
    private var month = YearMonth.from(chosen)
    private var days = 7
    private val timeline = Timeline(::select, ::edit) { navigate(it, 1) }
    private val commands = CalendarCommands(this)
    private val hint = label("", 12, muted)
    private val details = compactButton("Edit", ::openSelection)
    private val duplicate = compactButton("Duplicate", ::duplicateSelection)
    private val remove = compactButton("Delete", ::deleteSelection)
    private val calendarScroll = JScrollPane(timeline).apply {
        setColumnHeaderView(timeline.header)
        border = null
        verticalScrollBar.unitIncrement = 36
        horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
    }
    private val timer = compactButton("‹  Timer", back)
    private val heading = label("", 21, ink, true)
    private val monthLabel = label("", 14, ink, true)
    private val mini = JPanel(GridLayout(7, 7, 0, 1)).apply { isOpaque = false }
    private val calendars = panel("insets 0, fillx, gapy 4, wrap 1", "[grow,fill]")
    private val status = label("", 12, muted)
    private val day = compactButton("Day") { navigate(chosen, 1) }
    private val week = compactButton("Week") { navigate(chosen, 7) }
    private val device = compactButton("Use device calendars", ::deviceSettings)

    fun deviceSettings() {
        if (model.usingDevice) {
            if (JOptionPane.showConfirmDialog(this, "Hide device calendars and forget their selection?",
                    "Device calendars", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
                model.useDevice(false, ::problem)
        } else {
            val provider = if (mac) "Apple Calendar" else "GNOME / Evolution"
            if (JOptionPane.showConfirmDialog(if (isShowing) this else null,
                    "Read events from $provider for your schedule and free time?\n" +
                    "Time Left won’t edit these calendars or save copies of their events.",
                    "Device calendars", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
                model.useDevice(true, ::problem)
        }
    }
    private val more = compactButton("Other calendars…") {
        val actions = arrayOf(if (model.hasFile) "Manage .ics" else "Open .ics",
            if (model.connected) "Google settings" else "Connect Google", "Cancel")
        when (JOptionPane.showOptionDialog(this, "Choose a calendar source", "Other calendars",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, actions, actions.last())) {
            0 -> fileSettings()
            1 -> googleSettings()
        }
    }
    private val refresh = compactButton("Refresh") { model.refresh() }
    private val create = compactButton("+ Event", ::newEvent).primary()
    private var initialized = false
    private val first get() = if (days == 1) chosen else chosen.monday()

    init {
        background = white
        status.addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mouseClicked(e: java.awt.event.MouseEvent) { problem(model.issue) }
        })
        val sidebar = panel("insets 15 13 14 13, fill, wrap, gapy 10", "[grow,fill]",
            "[][4!][][183!][10!][][grow,fill][][][]").apply {
            isOpaque = true
            background = paper
            preferredSize = Dimension(224, 580)
            border = MatteBorder(0, 0, 0, 1, line)
            add(timer, "h 34!")
            add(JSeparator())
            add(monthLabel, "split 3, growx")
            add(compactButton("‹") { month = month.minusMonths(1); monthView() }.apply { toolTipText = "Previous month" })
            add(compactButton("›") { month = month.plusMonths(1); monthView() }.apply { toolTipText = "Next month" })
            add(mini)
            add(JSeparator())
            add(label("Calendars", 15, strong = true), "split 2, growx")
            add(refresh)
            add(JScrollPane(calendars).apply {
                border = null
                viewport.background = paper
                verticalScrollBar.unitIncrement = 20
                horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
            }, "wmin 0, hmin 45")
            add(status, "wmin 0, h 21!")
            add(device, "h 35!")
            add(more)
        }
        val controls = panel("insets 15 16 15 16, fillx, gap 6", "[grow,fill][][][][][][]").apply {
            border = MatteBorder(0, 0, 1, 0, line)
            add(heading, "wmin 0")
            add(compactButton("Today") { today() })
            add(compactButton("‹") { step(-1) }.apply { toolTipText = "Previous (←)" })
            add(compactButton("›") { step(1) }.apply { toolTipText = "Next (→)" })
            add(day, "gapleft 4")
            add(week)
            add(create, "gapleft 5, h 35!, w 94!")
        }
        val bottom = panel("insets 6 12 6 12, fillx, gap 5, hidemode 3", "[grow,fill][][][][][]").apply {
            border = MatteBorder(1, 0, 0, 0, line)
            add(hint, "wmin 0")
            add(details)
            add(duplicate)
            add(remove)
            add(compactButton("Shortcuts", commands::show))
            add(compactButton("Event list") { listEvents() })
        }
        add(sidebar, BorderLayout.WEST)
        add(JPanel(BorderLayout()).apply {
            background = white
            add(controls, BorderLayout.NORTH)
            add(calendarScroll, BorderLayout.CENTER)
            add(bottom, BorderLayout.SOUTH)
        }, BorderLayout.CENTER)
        select(null)
        val mod = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
        with(commands) {
            bind(KeyEvent.VK_ESCAPE, "Clear selection or return to timer") {
                if (timeline.selected == null) back() else select(null)
            }
            bind(KeyEvent.VK_LEFT, "Previous view") { step(-1) }
            bind(KeyEvent.VK_RIGHT, "Next view") { step(1) }
            bind(KeyEvent.VK_J, "Next week") { navigate(chosen.plusWeeks(1), days) }
            bind(KeyEvent.VK_K, "Previous week") { navigate(chosen.minusWeeks(1), days) }
            bind(KeyEvent.VK_N, "New event", action = ::newEvent)
            bind(KeyEvent.VK_C, "Create event", action = ::newEvent)
            bind(KeyEvent.VK_T, "Today", action = ::today)
            bind(KeyEvent.VK_D, "Day view") { navigate(chosen, 1) }
            bind(KeyEvent.VK_W, "Week view") { navigate(chosen, 7) }
            bind(KeyEvent.VK_L, "Event list", action = ::listEvents)
            bind(KeyEvent.VK_CLOSE_BRACKET, "Select next event") { cycle(1) }
            bind(KeyEvent.VK_OPEN_BRACKET, "Select previous event") { cycle(-1) }
            bind(KeyEvent.VK_ENTER, "Open selected event", action = ::openSelection)
            bind(KeyEvent.VK_E, "Edit selected event", action = ::openSelection)
            bind(KeyEvent.VK_D, "Duplicate selected event", mod, ::duplicateSelection)
            bind(KeyEvent.VK_DELETE, "Delete selected event", action = ::deleteSelection)
            bind(KeyEvent.VK_BACK_SPACE, "", action = ::deleteSelection)
            bind(KeyEvent.VK_UP, "Move 15 minutes earlier", mod) { adjust(-15, false) }
            bind(KeyEvent.VK_DOWN, "Move 15 minutes later", mod) { adjust(15, false) }
            bind(KeyEvent.VK_UP, "Shorten by 15 minutes", mod or InputEvent.SHIFT_DOWN_MASK) { adjust(-15, true) }
            bind(KeyEvent.VK_DOWN, "Extend by 15 minutes", mod or InputEvent.SHIFT_DOWN_MASK) { adjust(15, true) }
            bind(KeyEvent.VK_K, "Calendar commands", mod, commands::show)
            bind(KeyEvent.VK_SLASH, "", InputEvent.SHIFT_DOWN_MASK, commands::show)
        }
    }

    private fun select(event: Appointment?) {
        timeline.selected = event
        details.isVisible = event != null
        details.text = if (event?.editable == true) "Edit" else "Details"
        duplicate.isVisible = event != null
        remove.isVisible = event?.editable == true
        hint.text = event?.title ?: "Drag to create   ·   C  New event   ·   T  Today   ·   ?  Shortcuts"
        hint.toolTipText = hint.text
        if (event != null) {
            timeline.requestFocusInWindow()
            timeline.reveal(event)
        }
    }

    private fun cycle(direction: Int) {
        val entries = visibleEvents()
        if (entries.isEmpty()) return
        val index = entries.indexOf(timeline.selected)
        select(entries[if (index < 0 && direction < 0) entries.lastIndex else (index + direction).mod(entries.size)])
    }

    private fun openSelection() {
        timeline.selected?.let { edit(it, it) } ?: listEvents()
    }

    private fun duplicateSelection() {
        val event = timeline.selected ?: return problem("Select an event to duplicate.")
        edit(null, event.duplicate())
    }

    private fun deleteSelection() {
        val event = timeline.selected ?: return
        if (model.working || !event.editable) return
        val question = if (event.guests) "Delete this event and notify guests?" else "Delete this event?"
        if (JOptionPane.showConfirmDialog(this, arrayOf(question, label(event.title.take(65))),
                "Delete event", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION)
            model.edit(event, null, ::problem)
    }

    private fun adjust(minutes: Int, resize: Boolean) {
        val event = timeline.selected ?: return problem("Select a timed event first.")
        if (!event.editable || event.allDay) return problem("Select an editable timed event.")
        val changed = event.adjust(minutes, resize = resize)
        if (event != changed) edit(event, changed)
    }

    fun open() {
        navigate(chosen, days)
        update()
        if (!initialized) {
            initialized = true
            SwingUtilities.invokeLater { timeline.scrollToNow(initial = true) }
        }
    }

    fun tick(now: Long, digits: String?) {
        timer.text = if (digits == null) "‹  Timer" else "‹  Timer    " + digits
        timeline.tick(now)
    }

    private fun today() {
        navigate(LocalDate.now(), days)
        timeline.scrollToNow()
    }

    private fun step(n: Int) = navigate(chosen.plusDays(n.toLong() * days), days)

    private fun navigate(date: LocalDate, count: Int) {
        select(null)
        chosen = date
        days = count
        month = YearMonth.from(chosen)
        model.visit(chosen)
        heading.text = date.format(DateTimeFormatter.ofPattern(if (days == 1) "d MMM yyyy" else "MMMM yyyy"))
        day.background = if (days == 1) mint else white
        week.background = if (days == 7) mint else white
        monthView()
        updateGrid()
    }

    private fun monthView() {
        monthLabel.text = month.format(DateTimeFormatter.ofPattern("MMM yyyy"))
        mini.removeAll()
        for (name in listOf("M", "T", "W", "T", "F", "S", "S")) {
            mini.add(label(name, 11, muted).apply { horizontalAlignment = SwingConstants.CENTER })
        }
        val start = month.atDay(1).monday()
        val today = LocalDate.now()
        repeat(42) { i ->
            val date = start.plusDays(i.toLong())
            val selected = date >= first && date < first.plusDays(days.toLong())
            mini.add(JButton(date.dayOfMonth.toString()).apply {
                putClientProperty(FlatClientProperties.STYLE, "arc: 10; margin: 0,0,0,0; minimumWidth: 0; borderWidth: 0; focusWidth: 1")
                toolTipText = date.toString()
                getAccessibleContext().accessibleName = date.toString()
                font = face(12, selected || date == today)
                background = when {
                    today == date -> green
                    selected -> Color(0xD6EAE0)
                    else -> paper
                }
                foreground = when {
                    date == today -> white
                    YearMonth.from(date) != month -> Color(0x86998E)
                    selected -> green
                    else -> ink
                }
                addActionListener { navigate(date, days) }
            })
        }
        mini.revalidate()
        mini.repaint()
    }

    private fun updateGrid() {
        if (timeline.selected != null && timeline.selected !in model.events) select(null)
        timeline.showDays(first, days, model.events, model.sources)
    }

    fun update() {
        if (!initialized && parent == null) return
        calendars.removeAll()
        model.sources.forEach { source ->
            val check = JCheckBox().apply {
                putClientProperty("html.disable", true)
                text = source.name
                isSelected = this@CalendarPanel.model.visible(source)
                isEnabled = !this@CalendarPanel.model.working
                isOpaque = false
                font = textFace(source.name, 13)
                foreground = ink
                putClientProperty(FlatClientProperties.STYLE,
                    "icon.selectedBackground: #" + "%06X".format(source.color and 0xffffff) + "; icon.checkmarkColor: #FFFFFF; icon.selectedBorderColor: #" +
                        "%06X".format(source.color and 0xffffff))
                toolTipText = (if (source.writable) "Calendar · " else "Read only · ") + source.name
                addActionListener { this@CalendarPanel.model.toggle(source, ::problem) }
            }
            calendars.add(check, "wmin 0, h 29!")
        }
        calendars.revalidate()
        calendars.repaint()
        refresh.isEnabled = !model.working && !model.loading
        more.isEnabled = !model.working
        device.isEnabled = !model.working
        device.text = if (model.usingDevice) "Disconnect device" else "Use device calendars"
        create.isEnabled = !model.working
        status.text = when {
            model.signingIn -> "Check your browser…"
            model.working -> "Saving…"
            model.loading -> "Refreshing…"
            model.issue != null -> "Refresh failed · See details"
            model.usingDevice && model.sources.none { it.id.startsWith(SYSTEM) } -> "No device calendars"
            model.usingDevice -> "Device calendars linked"
            model.connected -> "Connected to Google"
            else -> "Saved on this device"
        }
        status.cursor = Cursor.getPredefinedCursor(if (model.issue == null) Cursor.DEFAULT_CURSOR else Cursor.HAND_CURSOR)
        status.toolTipText = model.issue
        status.foreground = if (model.issue == null) muted else Color(0xAF3D2F)
        updateGrid()
    }

    private fun newEvent() {
        val now = local(System.currentTimeMillis())
        val start = (if (chosen == now.toLocalDate()) now.plusMinutes(15L - now.minute % 15)
            .withSecond(0).withNano(0) else chosen.atTime(9, 0).atZone(now.zone)).toInstant().toEpochMilli()
        edit(null, Appointment("", "", start, start + 30 * MINUTE))
    }

    private fun edit(old: Appointment?, initial: Appointment) {
        if (model.working) return
        if (old == null && initial.calendar == LOCAL && model.sources.none { it.id == LOCAL && model.visible(it) })
            return problem("Select On this device before copying an event.")
        EventEditor(this, model, old, initial, idle(), timeEvent).showDialog()
    }

    private fun visibleEvents(): List<Appointment> {
        val start = first.midnight()
        val end = first.plusDays(days.toLong()).midnight()
        return model.events.filter { it.start < end && it.end > start }.sortedBy { it.start }
    }

    private fun listEvents() {
        val entries = visibleEvents()
        if (entries.isEmpty()) return JOptionPane.showMessageDialog(this, "No events in this view.")
        val list = JList(entries.map {
            local(it.start).format(DateTimeFormatter.ofPattern("EEE d MMM")) +
                (if (it.allDay) "   All day" else "   " + time(it.start)) + "     " + it.title
        }.toTypedArray()).apply { selectedIndex = 0; fixedCellHeight = 32 }
        val answer = JOptionPane.showOptionDialog(this, JScrollPane(list).apply { preferredSize = Dimension(440, 265) },
            "Events", JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, arrayOf("Open", "Cancel"), "Open")
        if (answer == 0) entries.getOrNull(list.selectedIndex)?.let { edit(it, it) }
    }

    private fun problem(text: String?) {
        if (text != null) JOptionPane.showMessageDialog(this, text, "Calendar", JOptionPane.WARNING_MESSAGE)
    }

    private fun selectFile(title: String, type: String): java.nio.file.Path? {
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileFilter = FileNameExtensionFilter(title, type)
            isAcceptAllFileFilterUsed = false
        }
        return if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) chooser.selectedFile.toPath() else null
    }

    private fun fileSettings() {
        if (model.hasFile) {
            when (JOptionPane.showOptionDialog(this, "This calendar file is read-only. Removing it keeps the original file.",
                "Linked calendar", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                arrayOf("Replace", "Remove", "Cancel"), "Cancel")) {
                0 -> Unit
                1 -> return model.link(null, ::problem)
                else -> return
            }
        }
        selectFile("Choose an iCalendar file", "ics")?.let { model.link(it.toAbsolutePath().toString(), ::problem) }
    }

    private fun googleSettings() {
        if (model.connected) {
            when (JOptionPane.showOptionDialog(this, "Disconnecting removes the saved Google login from this device.\n" +
                    "Your Google events stay in Google Calendar.", "Google Calendar",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null,
                    arrayOf("Reconnect", "Disconnect", "Cancel"), "Cancel")) {
                0 -> return model.connect(null, ::problem)
                1 -> return model.disconnect(::problem)
                else -> return
            }
        }
        val setup = panel("insets 8, wrap 1, fillx, gapy 8", "[grow,fill]").apply {
            fun portal(name: String, path: String) = add(compactButton(name) {
                try { openBrowser(URI.create("https://console.cloud.google.com/" + path)) }
                catch (_: Exception) { problem("Open console.cloud.google.com in your browser.") }
            })
            add(label("Connect Google Calendar", 20, strong = true))
            add(label("Set up once using the same Google Cloud project in each step.", 13, muted))
            portal("1    Choose or create a project and enable the Calendar API", "apis/library/calendar-json.googleapis.com")
            portal("2    Set up Google Auth and add your email as a test user", "auth/audience")
            portal("3    Create a Desktop app client and download its JSON", "auth/clients")
            add(label("Already have the file? Choose it below and sign in using your browser.", 13), "gaptop 6")
            add(label("Your login is stored in a private file on this computer. You can disconnect anytime.", 12, muted))
        }
        if (JOptionPane.showOptionDialog(this, setup, "Google Calendar", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, arrayOf("Choose JSON…", "Cancel"), "Choose JSON…") == 0) {
            selectFile("Google Desktop client JSON", "json")?.let { model.connect(it, ::problem) }
        }
    }
}
