package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import dev.calendarquiet.core.MINUTE
import java.awt.*
import java.awt.event.HierarchyEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import javax.swing.*
import javax.swing.border.MatteBorder

internal fun compactButton(text: String, action: () -> Unit) = button(text) { action() }.apply {
    putClientProperty(FlatClientProperties.STYLE, "arc: 16; margin: 7,7,7,7; minimumWidth: 0")
    font = face(13, true)
}

private fun LocalDate.monday() = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

internal class CalendarPanel(
    private val model: ScheduleModel,
    private val back: () -> Unit,
    private val idle: () -> Boolean,
    private val timeEvent: (Appointment) -> Unit,
    startFocus: ((CalendarFocus) -> Unit)? = null,
) : JPanel(BorderLayout()) {
    private var chosen = LocalDate.now()
    private var month = YearMonth.from(chosen)
    private var days = 7
    private val timeline = Timeline(::choose, ::drop, ::edit) { navigate(it, 1) }.apply {
        pick = { entries -> listEvents(entries, selectOnly = true) }
    }
    private val commands = CalendarCommands(this)
    private val actions = CalendarActions(model, back, startFocus, ::openSelection, ::duplicateSelection,
        ::deleteSelection, ::undoLocal, commands::show, ::listEvents)
    private val calendarScroll = object : JScrollPane(timeline) {
        override fun processMouseWheelEvent(e: java.awt.event.MouseWheelEvent) {
            timeline.cancelDrag()
            super.processMouseWheelEvent(e)
        }
    }.apply {
        setColumnHeaderView(timeline.header)
        // Labels are fitted to the visible slice of an event. Repaint them when the viewport moves.
        viewport.scrollMode = JViewport.SIMPLE_SCROLL_MODE
        border = null
        verticalScrollBar.unitIncrement = ui(36)
        horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        // Let the calendar's Previous / Next commands handle arrows while the grid has focus.
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).apply {
            put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), "none")
            put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), "none")
        }
    }
    private val timer = compactButton("‹  Timer", back)
    private val heading = label("", 19, ink, true)
    private val monthLabel = label("", 14, ink, true)
    private val mini = JPanel(GridLayout(7, 7, 0, 1)).apply { isOpaque = false }
    private val calendars = column("insets 0, fillx, gapy 4, wrap 1", "[0:0,grow,fill]")
    private val sourceChecks = linkedMapOf<CalendarSource, JCheckBox>()
    private val shown = label("", 12, muted)
    private val all = compactButton("All") { model.showAll(true, ::problem) }
    private val none = compactButton("None") { model.showAll(false, ::problem) }
    private val status = label("", 12, muted)
    private var saved = ""
    private val clearSaved = Timer(3500) { saved = ""; updateStatus() }.apply { isRepeats = false }
    private val day = compactButton("Day") { changeView(1) }
    private val week = compactButton("Week") { changeView(7) }
    private val setup = compactButton("Connect calendar") { connections.show(this) }
    val connections = CalendarConnections(model)
    private val refresh = compactButton("Refresh") { model.refresh() }.quiet().withSymbol(Symbol.REFRESH).apply { background = paper }
    private val create = compactButton("+ Event", ::newEvent).primary()
    private var initialized = false
    private val first get() = if (days == 1) chosen else chosen.monday()
    // A user choice or leaving the calendar retires outstanding requests to follow a saved row.
    private var selectionVersion = 0L

    init {
        background = surface
        model.onSaved = { saved = it; clearSaved.restart() }
        addHierarchyListener {
            if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && !isShowing) selectionVersion++
        }

        val sidebar = Column(net.miginfocom.swing.MigLayout("insets 12 14, fill, wrap, gapy 8",
            "[0:0,grow,fill]", "[][4!][][182!][4!][][][grow,fill][][]")).apply {
            isOpaque = true
            background = paper
            border = MatteBorder(0, 0, 0, 1, line)
            add(timer, "h 40!")
            add(JSeparator())
            add(monthLabel, "split 3, growx")
            add(compactButton("‹") { browseMonth(-1) }.apply { toolTipText = "Previous month" })
            add(compactButton("›") { browseMonth(1) }.apply { toolTipText = "Next month" })
            add(mini)
            add(JSeparator())
            add(label("Calendars", 16, strong = true), "split 2, growx")
            add(shown)
            add(label("Show in timer", 12, muted), "split 3, growx")
            add(all)
            add(none)
            add(verticalScroll(calendars, paper), "wmin 0, hmin 42")
            add(status, "split 2, growx, wmin 0, h 21!")
            add(refresh)
            add(setup.withSymbol(Symbol.CALENDAR), "h 40!")
        }
        val controls = panel("insets 12 12, fillx, gap 4", "[grow,fill][][][][][]").apply {
            border = MatteBorder(0, 0, 1, 0, line)
            add(heading, "wmin 0")
            addComponentListener(object : java.awt.event.ComponentAdapter() {
                override fun componentResized(e: java.awt.event.ComponentEvent) {
                    val placement = if (width < ui(530)) "span, wrap" else "wmin 0"
                    (layout as net.miginfocom.swing.MigLayout).setComponentConstraints(heading, placement)
                    revalidate()
                }
            })
            add(compactButton("Today") { today() })
            add(compactButton("‹") { step(-1) }.apply { toolTipText = "Previous (←)" })
            add(compactButton("›") { step(1) }.apply { toolTipText = "Next (→)" })
            add(panel("insets 3, gap 0, fill", "[][]").apply {
                isOpaque = true
                background = strip
                putClientProperty(FlatClientProperties.STYLE, "arc: 22")
                add(day.choice(Tone.SURFACE))
                add(week.choice(Tone.SURFACE))
            }, "gapleft 4")
            add(create, "gapleft 4, h 42!, w 100!")
        }
        add(verticalScroll(sidebar, paper).apply {
            preferredSize = Dimension(ui(248), ui(580))
        }, BorderLayout.WEST)
        add(JPanel(BorderLayout()).apply {
            background = surface
            add(controls, BorderLayout.NORTH)
            add(calendarScroll, BorderLayout.CENTER)
            add(actions, BorderLayout.SOUTH)
        }, BorderLayout.CENTER)
        select(null)
        val mod = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
        with(commands) {
            bind(KeyEvent.VK_ESCAPE, "Clear selection or return to timer") {
                if (!timeline.cancelDrag()) { if (timeline.selected == null) back() else select(null) }
            }
            bind(KeyEvent.VK_LEFT, "Previous view") { step(-1) }
            bind(KeyEvent.VK_RIGHT, "Next view") { step(1) }
            bind(KeyEvent.VK_J, "Next week") { navigate(chosen.plusWeeks(1), days) }
            bind(KeyEvent.VK_K, "Previous week") { navigate(chosen.minusWeeks(1), days) }
            bindOnRelease(KeyEvent.VK_N, "New event", ::newEvent)
            bindOnRelease(KeyEvent.VK_C, "Create event", ::newEvent)
            bind(KeyEvent.VK_T, "Today", action = ::today)
            bind(KeyEvent.VK_D, "Day view") { changeView(1) }
            bind(KeyEvent.VK_W, "Week view") { changeView(7) }
            bindOnRelease(KeyEvent.VK_L, "Event list", ::listEvents)
            bind(KeyEvent.VK_F, "Start focus from selection", action = actions::focusSelection)
            bind(KeyEvent.VK_F, "Find events", mod, ::listEvents)
            bind(KeyEvent.VK_1, "Back to timer", mod, back)
            bind(KeyEvent.VK_CLOSE_BRACKET, "Select next event") { cycle(1) }
            bind(KeyEvent.VK_OPEN_BRACKET, "Select previous event") { cycle(-1) }
            bind(KeyEvent.VK_ENTER, "Open selected event", action = ::openSelection)
            bindOnRelease(KeyEvent.VK_E, "Edit selected event", ::openSelection)
            bind(KeyEvent.VK_D, "Duplicate selected event", mod, ::duplicateSelection)
            bind(KeyEvent.VK_D, "Copy to the next day", mod or InputEvent.SHIFT_DOWN_MASK) { adjust(1440, EditKind.COPY) }
            bind(KeyEvent.VK_Z, "Undo local change", mod, ::undoLocal)
            bind(KeyEvent.VK_LEFT, "Move one day earlier", mod) { adjust(-1440, EditKind.MOVE) }
            bind(KeyEvent.VK_RIGHT, "Move one day later", mod) { adjust(1440, EditKind.MOVE) }
            bind(KeyEvent.VK_DELETE, "Delete selected event", action = ::deleteSelection)
            bind(KeyEvent.VK_BACK_SPACE, "", action = ::deleteSelection)
            bind(KeyEvent.VK_UP, "Move 15 minutes earlier", mod) { adjust(-15, EditKind.MOVE) }
            bind(KeyEvent.VK_DOWN, "Move 15 minutes later", mod) { adjust(15, EditKind.MOVE) }
            bind(KeyEvent.VK_UP, "Shorten by 15 minutes", mod or InputEvent.SHIFT_DOWN_MASK) { adjust(-15, EditKind.END) }
            bind(KeyEvent.VK_DOWN, "Extend by 15 minutes", mod or InputEvent.SHIFT_DOWN_MASK) { adjust(15, EditKind.END) }
            bind(KeyEvent.VK_K, "Calendar commands", mod, commands::show)
            bind(KeyEvent.VK_SLASH, "", InputEvent.SHIFT_DOWN_MASK, commands::show)
        }
    }

    private fun select(event: Appointment?) {
        choose(listOfNotNull(event))
        if (event != null) {
            timeline.requestFocusInWindow()
            timeline.reveal(event)
        }
    }

    private fun choose(items: List<Appointment>) {
        selectionVersion++
        showSelection(items)
    }

    private fun showSelection(items: List<Appointment>) {
        timeline.selection = items
        actions.select(items)
    }

    private fun undoLocal() {
        if (!model.canUndo) return
        val version = selectionVersion
        model.undo { error ->
            if (error != null) problem(error)
            else if (isShowing && version == selectionVersion) select(null)
        }
    }

    private fun cycle(direction: Int) {
        val entries = visibleEvents()
        if (entries.isEmpty()) return
        val index = entries.indexOf(timeline.selected)
        select(entries[if (index < 0 && direction < 0) entries.lastIndex else (index + direction).mod(entries.size)])
    }

    private fun openSelection() {
        timeline.selection.singleOrNull()?.let { edit(it, it) } ?: listEvents()
    }

    private fun duplicateSelection() {
        val event = timeline.selection.singleOrNull() ?: return problem("Select one event to duplicate.")
        editor(null, event.duplicate(model.sources.copyTarget(event)), event, nextDay = true)
    }

    private fun deleteSelection() {
        val event = timeline.selection.singleOrNull() ?: return
        if (model.working || !event.deletable) return
        val question = if (event.guests) "Delete this event and notify guests?" else "Delete this event?"
        val pane = JOptionPane(arrayOf(question, calendarTitleLabel(event.title.take(65))),
            JOptionPane.WARNING_MESSAGE, JOptionPane.OK_CANCEL_OPTION)
        if (pane.reviewForSources(this, "Delete event", model, setOf(event.calendar)) == JOptionPane.OK_OPTION)
            model.edit(event, null, ::problem)
    }

    private fun adjust(minutes: Long, kind: EditKind) {
        if (model.working) return
        val event = timeline.selected ?: return problem("Select a timed event first.")
        val change = shiftBlocks(timeline.selection, kind, minutes, model.sources.copyTarget(event))
            ?: return problem("Check the time and select an editable event. Resize one event at a time.")
        drop(change)
    }

    private fun drop(change: CalendarChange) {
        if (model.working) return problem("Wait for the previous change to finish.")
        val item = change.items.first()
        if (change.kind == EditKind.CREATE) return edit(null, item)
        if (item.calendar.isEmpty()) return editor(null, item, change.originals.single())
        val source = model.sources.singleOrNull { it.id == item.calendar && model.visible(it) }
            ?: return problem("Calendar unavailable. Refresh and try again.")
        val version = selectionVersion
        if (!reviewChange(this, model, change, source)) return
        fun saved(error: String?) {
            if (error != null) return problem(error)
            followSave(change.items, version)
        }
        if (item.calendar == LOCAL) model.editLocal(change.replaced, change.items, ::saved)
        else model.edit(change.replaced.singleOrNull(), item, ::saved)
    }

    private fun followSave(items: List<Appointment>, version: Long) {
        if (!isShowing || version != selectionVersion) return
        val localSave = items.first().calendar == LOCAL
        val current = if (localSave) resolve(items) else emptyList()
        if (localSave && current.isEmpty()) return
        val date = local(items.first().start).toLocalDate()
        if (date < first || date >= first.plusDays(days.toLong())) navigate(date, days)
        choose(current)
        if (localSave) {
            timeline.reveal(current.first())
            timeline.requestFocusInWindow()
        }
    }

    fun open() {
        if (initialized) model.visit(chosen) else navigate(chosen, days)
        update()
        timeline.requestFocusInWindow()
        if (!initialized) {
            initialized = true
            SwingUtilities.invokeLater { timeline.scrollToNow() }
        }
    }

    fun reveal(event: Appointment) {
        navigate(local(event.start).toLocalDate(), 1)
        val version = selectionVersion
        // Wait for the newly mapped grid and its initial scroll-to-now pass.
        SwingUtilities.invokeLater {
            if (isShowing && version == selectionVersion) model.events.singleOrNull { it == event }?.let(::select)
        }
    }

    fun updateAppearance() {
        sourceChecks.clear()
        monthView()
        update()
    }

    fun tick(now: Long, state: DesktopState) {
        timer.text = if (state.timers.active == null) "‹  Timer" else "‹  Timer    " +
            dev.calendarquiet.core.formatCountdown(state.remaining(now))
        timeline.tick(now)
        actions.tick(now, state)
    }

    fun focusFinished(error: String?) = actions.finished(error)

    private fun today() {
        navigate(LocalDate.now(), days)
        timeline.scrollToNow()
    }

    private fun step(n: Int) = navigate(chosen.plusDays(n.toLong() * days), days)

    private fun changeView(count: Int) {
        val event = timeline.selection.singleOrNull()
        val date = if (count == 1 && event != null) maxOf(first, local(event.start).toLocalDate()) else chosen
        navigate(date, count)
        if (event != null && event in visibleEvents()) select(event)
    }

    private fun navigate(date: LocalDate, count: Int) {
        select(null)
        chosen = date
        days = count
        month = YearMonth.from(chosen)
        model.visit(chosen)
        heading.text = date.format(DateTimeFormatter.ofPattern(if (days == 1) "d MMM yyyy" else "MMMM yyyy"))
        day.isSelected = days == 1
        week.isSelected = days == 7
        day.background = if (day.isSelected) surface else strip
        week.background = if (week.isSelected) surface else strip
        monthView()
        updateGrid()
    }

    private fun browseMonth(step: Long) {
        selectionVersion++
        month = month.plusMonths(step)
        monthView()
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
                    today == date -> accent
                    selected -> tint
                    else -> paper
                }
                foreground = when {
                    date == today -> surface
                    YearMonth.from(date) != month -> muted
                    selected -> accent
                    else -> ink
                }
                addActionListener { navigate(date, days) }
            })
        }
        mini.revalidate()
        mini.repaint()
    }

    // Match the complete occurrence, including source, ID and time. Refreshes can rebuild equal rows.
    private fun resolve(items: List<Appointment>): List<Appointment> {
        return items.map { item -> model.events.singleOrNull { it == item } ?: return emptyList() }
    }

    private fun updateGrid() {
        val selected = timeline.selection
        if (selected.isNotEmpty()) showSelection(resolve(selected)) else actions.update()
        timeline.showDays(first, days, model.events, model.sources.filter(model::visible))
    }

    fun update() {
        connections.update()
        commands.eventsChanged(model.events)
        if (parent == null) return
        val sources = model.sources
        val count = sources.count(model::visible)
        shown.text = "$count of ${sources.size}"
        val enabled = !model.working || model.choosing
        all.isEnabled = enabled && count < sources.size
        none.isEnabled = enabled && count > 0
        if (sourceChecks.keys.toList() != sources) {
            sourceChecks.values.forEach { it.dismissCalendarTip() }
            calendars.removeAll()
            sourceChecks.clear()
            for (source in sources) {
                val color = "#%06X".format(sourceColor(source.color).rgb and 0xffffff)
                val check = object : JCheckBox() {
                    override fun createToolTip() = CalendarToolTip(this)
                }.apply {
                    putClientProperty("html.disable", true)
                    text = source.name
                    isOpaque = false
                    font = textFace(source.name, 13)
                    foreground = ink
                    putClientProperty(FlatClientProperties.STYLE,
                        "icon.selectedBackground: $color; icon.checkmarkColor: \$TimeLeft.SURFACE; icon.selectedBorderColor: $color")
                    toolTipText = (if (source.writable) "Calendar · " else "Read only · ") + source.name
                    addActionListener { this@CalendarPanel.model.toggle(source, ::problem) }
                }
                sourceChecks[source] = check
                calendars.add(check, "wmin 0, h 30!")
            }
            calendars.revalidate()
            calendars.repaint()
        }
        sourceChecks.forEach { (source, check) ->
            check.isSelected = model.visible(source)
            check.isEnabled = enabled
        }
        refresh.isEnabled = !model.working && !model.loading
        setup.isEnabled = !model.working
        setup.text = if (model.hasExternalCalendar) "Calendar accounts" else "Connect calendar"
        create.isEnabled = !model.working
        if (model.working) { timeline.cancelDrag(); saved = ""; clearSaved.stop() }
        updateStatus()
        updateGrid()
    }

    private fun updateStatus() {
        val checked = model.checkedAt
        status.text = when {
            model.signingIn -> "Check your browser…"
            model.working -> "Saving…"
            model.awaitingDeviceRead && !model.loading -> "Saved · Check setup"
            model.awaitingDeviceRead -> "Saved · Refreshing"
            model.loading -> "Refreshing…"
            model.issue != null -> "Check setup"
            saved.isNotEmpty() -> saved
            model.usingDevice && model.sources.none { it.id.startsWith(SYSTEM) } -> "No device calendars"
            model.sources.none(model::visible) -> "All calendars hidden"
            checked != null -> "Checked at " + time(checked)
            model.usingDevice -> "${model.deviceSources.size} device calendars"
            model.connected -> "Connected to Google"
            model.hasFile -> "Calendar file linked"
            else -> "Time Left only"
        }
        status.toolTipText = model.issue ?: status.text
        status.foreground = when {
            model.issue != null -> warning
            status.text == saved -> accent
            else -> muted
        }
    }

    fun newEventToday() {
        today()
        newEvent()
    }

    private fun newEvent() {
        val now = local(System.currentTimeMillis())
        val start = (if (chosen == now.toLocalDate()) now.plusMinutes(15L - now.minute % 15)
            .withSecond(0).withNano(0) else chosen.atTime(9, 0).atZone(now.zone)).toInstant().toEpochMilli()
        edit(null, Appointment("", "", start, start + 30 * MINUTE))
    }

    private fun edit(old: Appointment?, initial: Appointment) = editor(old, initial, null)

    private fun editor(old: Appointment?, initial: Appointment, copyOf: Appointment?, nextDay: Boolean = false) {
        if (model.working) return
        val version = selectionVersion
        val saved = EventEditor(this, model, old, initial, idle(), timeEvent, copyOf).showDialog(nextDay)
        if (saved != null) followSave(listOf(saved), version)
        else if (isShowing && version == selectionVersion) timeline.requestFocusInWindow()
    }

    private fun visibleEvents(): List<Appointment> {
        val start = first.midnight()
        val end = first.plusDays(days.toLong()).midnight()
        return model.events.filter { it.start < end && it.end > start }.sortedBy { it.start }
    }

    private fun listEvents() = listEvents(visibleEvents(), selectOnly = false)

    private fun listEvents(entries: List<Appointment>, selectOnly: Boolean) {
        if (entries.isEmpty()) return JOptionPane.showMessageDialog(this, "No events in this view.")
        commands.events(entries, model.sources, selectOnly) { item ->
            val current = visibleEvents().singleOrNull { it == item }
            if (current == null) problem("Calendar changed. Search again to open this event.")
            else {
                select(current)
                if (!selectOnly) edit(current, current)
            }
        }
        timeline.requestFocusInWindow()
    }

    private fun problem(text: String?) {
        if (text != null) JOptionPane.showMessageDialog(this, text, "Calendar", JOptionPane.WARNING_MESSAGE)
    }

}
