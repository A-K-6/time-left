package dev.calendarquiet.desktop

import dev.calendarquiet.core.FocusTiming
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.formatCountdown
import java.awt.Dimension
import javax.swing.*
import javax.swing.border.MatteBorder

/** Keep the same amount of space below the grid before and after a mouse press. */
internal class CalendarActions(
    private val model: ScheduleModel,
    private val viewTimer: () -> Unit,
    private val start: ((CalendarFocus) -> Unit)?,
    edit: () -> Unit, copy: () -> Unit, delete: () -> Unit, undoLocal: () -> Unit,
    shortcuts: () -> Unit, listEvents: () -> Unit,
) : JPanel(null) {
    private val title = CalendarLabel(ink)
    private val source = CalendarLabel(muted)
    private var fullTitle = ""
    private var fullSource = ""
    private val period = label("", 12, accent, true)
    private val note = label("", 13, muted)
    private val detail = label("", 13, ink)
    private var estimateMinute: Long? = null
    private val details = compactButton("Edit", edit)
    private val duplicate = compactButton("Copy…", copy).apply {
        toolTipText = "Choose a date and calendar for an independent copy"
    }
    private val remove = compactButton("Delete", delete).apply { foreground = danger }
    private val undo = compactButton("Undo local", undoLocal).apply { toolTipText = "Undo last local change" }
    private val focus = button("") { activate() }.primary().apply { font = face(14, true) }
    private val actions = panel("insets 0, gap 6, hidemode 3, novisualpadding", "", "[grow,center]").apply {
        add(focus, "h 48!")
        add(duplicate)
        add(details)
        add(remove)
    }
    private val tools = panel("insets 0, gap 6, novisualpadding").apply {
        add(compactButton("Shortcuts", shortcuts))
        add(compactButton("Event list", listEvents).apply {
            toolTipText = if (mac) "Find events (⌘F)" else "Find events (Ctrl+F)"
        })
    }
    private var selection = emptyList<Appointment>()
    private var state = DesktopState()
    private var offer: CalendarFocus? = null
    private var pending: CalendarFocus? = null
    private val refresh = Timer(0) { update() }.apply { isRepeats = false }

    init {
        background = surface
        border = MatteBorder(1, 0, 0, 0, line)
        add(title)
        add(source)
        add(period)
        add(note)
        add(detail)
        add(actions)
        add(undo)
        add(tools)
    }

    // Reserve the recovery and navigation row by width alone. A selection must not move the grid.
    private val stacked get() = width < ui(530)
    private val extraHeight get() = if (stacked) maxOf(tools.preferredSize.height, undo.preferredSize.height) + ui(6) else 0

    override fun getPreferredSize() = Dimension(0, ui(116) + extraHeight)

    override fun doLayout() {
        val left = ui(12)
        val right = width - left
        val gap = ui(8)
        val buttons = tools.preferredSize
        val single = selection.size == 1
        val timeWidth = if (single) period.preferredSize.width else 0
        val noteTop = ui(6) + ui(20)
        // A fallback font for mixed scripts can round above the nominal line height.
        val heading = maxOf(ui(20), title.getFontMetrics(title.font).height, source.getFontMetrics(source.font).height)
        val top = noteTop - heading
        period.setBounds(right - timeWidth, top, timeWidth, heading)
        val room = (right - left - timeWidth - 2 * gap).coerceAtLeast(0)
        // A long title should leave the calendar and both ends of the period legible.
        val sourceMetrics = source.getFontMetrics(source.font)
        source.text = sourceMetrics.fitCalendarText(fullSource, room * 2 / 5)
        val sourceWidth = source.preferredSize.width
        title.text = title.getFontMetrics(title.font).fitCalendarTitle(fullTitle, room - sourceWidth - ui(2))
        val titleWidth = title.preferredSize.width
        title.setBounds(left, top, titleWidth, heading)
        source.setBounds(left + titleWidth + gap, top, sourceWidth, heading)
        val below = height - ui(48) - gap - extraHeight
        val actionWidth = actions.preferredSize.width
        val recovery = undo.preferredSize
        val undoX = left + actionWidth + if (actionWidth > 0) ui(6) else 0
        val last = if (undo.isVisible) undoX + recovery.width else left + actionWidth
        val inline = last + gap + buttons.width <= right
        val noteHeight = below - noteTop
        val toolY = when {
            stacked -> below + ui(48) + ui(6)
            inline -> below + (ui(48) - buttons.height) / 2
            else -> noteTop + (noteHeight - buttons.height) / 2
        }
        tools.setBounds(right - buttons.width, toolY, buttons.width, buttons.height)
        val noteRoom = right - left - if (inline || stacked) 0 else buttons.width + gap
        val detailX = note.preferredSize.width + ui(14)
        if (detail.text.isEmpty() || detailX + detail.preferredSize.width <= noteRoom) {
            note.setBounds(left, noteTop, minOf(noteRoom, note.preferredSize.width), noteHeight)
            detail.setBounds(left + detailX, noteTop, detail.preferredSize.width, noteHeight)
        } else {
            val lineHeight = noteHeight / 2
            note.setBounds(left, noteTop, noteRoom, lineHeight)
            detail.setBounds(left, below - lineHeight, noteRoom, lineHeight)
        }
        actions.setBounds(left, below, actionWidth, ui(48))
        undo.setBounds(if (stacked) left else undoX, if (stacked) toolY else below + (ui(48) - recovery.height) / 2,
            recovery.width, recovery.height)
    }

    override fun removeNotify() {
        refresh.stop()
        offer?.cancel()
        pending?.cancel()
        super.removeNotify()
    }

    fun select(items: List<Appointment>) {
        if (selection != items) pending?.cancel()
        selection = items
        val event = items.singleOrNull()
        details.isVisible = event != null
        details.text = if (event?.editable == true) "Edit" else "Details"
        duplicate.isVisible = event != null
        remove.isVisible = event?.deletable == true
        period.isVisible = event != null
        period.text = event?.period().orEmpty()
        fullTitle = when {
            items.size > 1 -> "${items.size} events selected"
            event == null -> "Select an event to start focus or make a copy"
            else -> event.title.ifBlank { "Busy" }
        }
        fullSource = if (event == null) "" else {
            val name = model.sources.singleOrNull { it.id == event.calendar }?.name ?: "Unavailable"
            "·  " + name + if (event.editable) "" else "  ·  Read only"
        }
        source.font = textFace(fullSource, 13)
        source.toolTipText = fullSource.takeIf { it.isNotEmpty() }
        source.accessibleContext.accessibleName = fullSource
        title.font = textFace(fullTitle, 14, true)
        title.toolTipText = if (event != null) "$fullTitle  $fullSource   ·   ${period.text}" else null
        title.accessibleContext.accessibleName = title.toolTipText ?: fullTitle
        update()
    }

    fun tick(now: Long, current: DesktopState) {
        val changed = current.timers != state.timers
        state = current
        if (changed) update(now)
        else if (current.timers.active != null && selection.size == 1 && pending == null) note.text = phase(now)
        else if (estimateMinute != null && now / MINUTE != estimateMinute) {
            // Update only the clock. The offer schedules its own availability checks.
            offer?.let { showEstimate(it, now) }
        }
    }

    private fun showEstimate(request: CalendarFocus, now: Long) {
        estimateMinute = now / MINUTE
        val proposal = request.proposal
        val timing = if (proposal.timing == FocusTiming.BEFORE) "Before this event" else "Starts now"
        val end = time(now + proposal.minutes * MINUTE)
        val reason = when (val limit = request.limit) {
            null -> ""
            request.item.start -> "Event starts at ${time(limit)}"
            request.item.end -> "Event ends at ${time(limit)}"
            else -> "Next busy time at ${time(limit)}"
        }
        if (proposal.busyNow) {
            note.text = "$timing · Another event is in progress"
            detail.text = "Focus ends $end" + if (reason.isEmpty()) "" else " · $reason"
        } else {
            note.text = "$timing · ends $end"
            detail.text = reason
        }
        focus.accessibleContext.accessibleDescription = "Start focus now (F). ${note.text}. ${detail.text}".trim()
    }

    private fun phase(now: Long): String {
        val active = requireNotNull(state.timers.active)
        val phase = when (active.kind) {
            TimerKind.FOCUS -> "Focus"
            TimerKind.BREAK -> "Break"
            TimerKind.LONG_BREAK -> "Long break"
            TimerKind.FREE_TIME -> "Free time"
            TimerKind.EVENT -> "Event countdown"
        }
        return phase + (if (active.isPaused) " paused" else "") + " · " + formatCountdown(state.remaining(now))
    }

    fun update(now: Long = System.currentTimeMillis()) {
        undo.isVisible = model.canUndo
        refresh.stop()
        val event = selection.singleOrNull()
        val active = state.timers.active
        // A provider refresh or keyboard change must never retarget an already pressed button.
        if (focus.model.isPressed) focus.model.isArmed = false
        val previous = offer
        if (previous !== pending) previous?.cancel()
        val eligible = pending == null && active == null && start != null && isShowing
        offer = if (event != null && eligible) model.focusFor(event, state.timers, now) else null
        // A visible offer can expire between window checks. Only the expiring offer can request a read.
        if (eligible && offer == null && previous != null && previous.item === event && now >= previous.nextUpdate())
            model.refreshVisible(now, returning = false)
        val proposal = offer?.proposal
        val minutes = proposal?.minutes ?: 0
        focus.isVisible = event != null && (pending != null || active != null || minutes > 0)
        focus.isEnabled = pending == null
        focus.text = when {
            pending != null -> "Starting…"
            active != null -> "View timer"
            minutes > 0 -> "Start focus · $minutes min"
            else -> ""
        }
        focus.toolTipText = if (minutes > 0) "Start focus now (F)" else null
        focus.accessibleContext.accessibleDescription = null
        estimateMinute = null
        detail.text = ""
        note.foreground = if (proposal?.busyNow == true || event != null && active == null && minutes == 0 &&
            pending == null) warning else muted
        if (minutes > 0) showEstimate(requireNotNull(offer), now)
        else note.text = when {
            selection.size > 1 -> "Drag to move   ·   $copyKey-drag to copy"
            event == null -> "Drag to create   ·   $copyKey-drag to copy   ·   Shift-click local events to group"
            pending != null -> "Saving timer…"
            active != null -> phase(now)
            proposal == null -> if (model.loading || model.working) "Checking calendars…"
                else "Refresh to check availability."
            proposal.timing == FocusTiming.DECLINED -> "You declined this event."
            proposal.timing == FocusTiming.ENDED -> "This event has ended."
            else -> "Less than a minute available."
        }
        offer?.nextUpdate()?.let { at ->
            if (at != Long.MAX_VALUE) {
                refresh.initialDelay = (at - now).coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
                refresh.restart()
            }
        }
        revalidate()
        repaint()
    }

    fun focusSelection() {
        if (offer?.proposal?.minutes ?: 0 > 0) activate()
    }

    private fun activate() {
        if (pending != null || !isShowing) return
        if (state.timers.active != null) return viewTimer()
        val request = offer ?: return
        if (request.proposal.minutes <= 0 || request.item !== selection.singleOrNull()) return
        pending = request
        update()
        start?.invoke(request)
    }

    fun finished(error: String?) {
        val previous = pending
        pending = null
        update()
        if (error != null && previous?.item == selection.singleOrNull() && state.timers.active == null &&
            offer?.proposal?.busyNow != true) {
            note.text = error
            detail.text = ""
            estimateMinute = null
            note.foreground = danger
        }
    }
}
