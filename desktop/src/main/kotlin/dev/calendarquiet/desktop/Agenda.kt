package dev.calendarquiet.desktop

import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.Countdown
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerSuggestions
import dev.calendarquiet.core.focusFit
import dev.calendarquiet.core.laterToday
import dev.calendarquiet.core.nextPlanUpdate
import dev.calendarquiet.core.overlap
import java.awt.Color
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.*

internal fun local(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
internal fun time(millis: Long): String = local(millis).format(DateTimeFormatter.ofPattern("HH:mm"))

internal fun endLabel(end: Long, now: Long) = if (local(end).toLocalDate() == local(now).toLocalDate())
    time(end) else local(end).format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm"))

/** Fit the complete value again after the layout has reserved space for Edit or Details. */
private class AgendaLabel(private val full: String, size: Int = 14, color: Color = ink, strong: Boolean = false,
                          private val eventTitle: Boolean = false) :
    CalendarLabel(color) {
    init {
        font = textFace(full, size, strong)
        text = full
        toolTipText = full
        getAccessibleContext().accessibleName = full
        border = BorderFactory.createEmptyBorder(ui(2), 0, ui(2), 0)
    }

    override fun doLayout() {
        val metrics = getFontMetrics(font)
        text = if (eventTitle) metrics.fitCalendarTitle(full, width - ui(2))
            else metrics.fitCalendarText(full, width - ui(2))
    }
}

internal class Agenda(
    private val model: ScheduleModel,
    private val state: () -> DesktopState,
    private val showCalendar: () -> Unit,
    private val setup: () -> Unit,
    private val timeEvent: (Appointment) -> Unit,
    private val freeUntil: (Long) -> Unit,
    private val shortFocus: (Int) -> Unit,
    newEvent: (() -> Unit)? = null,
) {
    private val list = column("insets 2, wrap 1, gapy 6, fillx, hidemode 3", "[grow,fill]")
    private val later = panel("insets 8 0 0 0, wrap 2, gap 12 9, fillx", "[][grow,fill]")
    private val scroll = verticalScroll(list)
    private val create = newEvent?.let { open ->
        button("+ Event") { open() }.quiet(4).apply { toolTipText = "Add an event today" }
    }
    val view = panel("insets 0, fill, wrap 1, gapy 10", "[grow,fill]", "[][grow,fill]").apply {
        add(ActionRow("insets 0, gapx 4, fillx, novisualpadding").apply {
            add(label("Agenda", 16, ink, true), "growx, wmin 0")
            create?.let { add(it) }
            add(button("Open calendar") { showCalendar() }.quiet(4).withSymbol(Symbol.CALENDAR).apply {
                toolTipText = if (mac) "Open calendar (⌘2)" else "Open calendar (Ctrl+2)"
            })
        }, "wmin 0")
        add(scroll, "wmin 0, hmin 0")
    }

    private var rendered: TimerSuggestions? = null
    private var lastTimer: Countdown? = null
    private var lastSuggestFocus = false
    private var lastMinute = -1L
    private var nextUpdate = Long.MAX_VALUE
    fun invalidate() { rendered = null }

    val available: TimerSuggestions? get() = rendered.takeIf { ready }

    fun delayUntilChange(now: Long) = nextUpdate - now

    private fun suggestions(now: Long) =
        TimerSuggestions.from(model.timerEvents.filter { it.start < now + 7 * 24 * HOUR }, now)

    private val ready get() = !model.loading && !model.working && model.issue == null && !model.awaitingDeviceRead

    fun update(now: Long, suggestFocus: Boolean = true) {
        create?.isEnabled = !model.working
        val active = state().timers.active
        val minute = now / MINUTE
        if (rendered != null && active == lastTimer && minute == lastMinute && suggestFocus == lastSuggestFocus &&
            delayUntilChange(now) > 0) return
        lastSuggestFocus = suggestFocus
        val suggestions = suggestions(now)
        lastTimer = active
        lastMinute = minute
        rendered = suggestions
        val next = suggestions.next?.start ?: Long.MAX_VALUE
        nextUpdate = minOf(next, suggestions.current.firstOrNull()?.end ?: Long.MAX_VALUE,
            suggestions.nextPlanUpdate(now, active))
        val empty = suggestions.next == null && suggestions.current.isEmpty()
        list.removeAll()
        fun note(text: String, color: java.awt.Color = muted) =
            list.add(label(text, 13, color).apply { toolTipText = text }, "wmin 0")
        fun connect(text: String) {
            list.add(button(text) { setup() }.quiet().apply {
                isEnabled = !this@Agenda.model.working
                background = tint
            }, "wmin 0, h 36!")
        }
        fun describe(event: CalendarEvent) {
            val title = event.title.ifBlank { "Busy" }
            val item = model.appointmentFor(event)
            val source = model.sources.singleOrNull { it.id == item?.calendar }
            val group = panel("insets 6 12 10 8, wrap, gapy 2, fillx", "[grow,fill]").apply {
                background = paper
                isOpaque = true
                border = BorderFactory.createMatteBorder(0, ui(4), 0, 0, source?.let { sourceColor(it.color) } ?: accent)
            }
            val titleLabel = AgendaLabel(title, 16, strong = true, eventTitle = true)
            if (ready && item != null) {
                group.add(titleLabel, "split 2, growx, wmin 0")
                val action = if (item.editable) "Edit" else "Details"
                group.add(button(action) {
                    if (ready && model.appointmentFor(event) === item) {
                        EventEditor(view, model, item, item, state().timers.active == null, timeEvent).showDialog()
                    } else {
                        invalidate()
                        update(System.currentTimeMillis(), suggestFocus)
                    }
                }.quiet().apply {
                    background = paper
                    toolTipText = "$action · $title"
                    accessibleContext.accessibleName = toolTipText
                }, "h 32!, w pref!")
            } else group.add(titleLabel, "wmin 0")
            // A future event needs its date once. Keep both times ahead of the calendar name.
            val sameDay = local(event.start).toLocalDate() == local(event.end).toLocalDate()
            val whenText = endLabel(event.start, now) + " – " +
                if (sameDay) time(event.end) else endLabel(event.end, now)
            val context = if (source == null) whenText else whenText + "  ·  " + source.name
            group.add(AgendaLabel(context, 13, muted), "wmin 0")
            list.add(group, "wmin 0, gapbottom 4")
        }
        when {
            model.signingIn -> note("Finish Google sign-in in your browser.")
            model.issue != null -> {
                note("Calendar needs attention", warning)
                connect("Review calendar setup")
            }
            model.working -> note("Saving calendar changes…")
            model.loading -> note("Checking calendars…")
            model.sources.none(model::visible) -> {
                note("All calendars are hidden.")
                list.add(button("Choose calendars") { showCalendar() })
            }
            empty && !model.hasExternalCalendar -> {
                list.add(label("No upcoming meetings", 17, ink, true), "wmin 0, gaptop 24")
                note("Add an event here or link a calendar.")
            }
            empty -> {
                note(if (model.usingDevice && model.deviceSources.isEmpty()) "No device calendars found."
                    else "No busy events in the next 7 days.")
                connect("Calendar accounts")
            }
        }
        for (event in suggestions.current) {
            note("Happening now", accent)
            describe(event)
            if (active == null && ready) list.add(button("Time event until " + endLabel(event.end, now)) {
                if (ready && event in suggestions(System.currentTimeMillis()).current)
                    model.appointmentFor(event)?.let(timeEvent)
            }, "wmin 0")
        }
        suggestions.next?.let { next ->
            val gap = (next.start - now) / MINUTE
            val conflict = suggestions.overlap(active, now)
            when {
                conflict != null -> note("Starts before focus ends · timer unchanged", warning)
                active != null && suggestions.freeUntil != null && gap in 1..180 && ready ->
                    note("$gap min until your next event", accent)
                else -> note("Up next", accent)
            }
            describe(next)
            if (active == null && ready && suggestions.freeUntil != null) {
                val fit = suggestions.focusFit(now).takeIf { suggestFocus }
                val free = button("Free until " + endLabel(next.start, now)) {
                    if (ready && suggestions(System.currentTimeMillis()).freeUntil == next.start)
                        freeUntil(next.start)
                }
                if (fit == null) {
                    free.text = "Count down to " + endLabel(next.start, now)
                    list.add(free, "wmin 0")
                } else {
                    note("Focus only · ${gap - fit} min to prepare")
                    val focus = button("Focus for $fit min") {
                        val at = System.currentTimeMillis()
                        val fresh = suggestions(at)
                        if (ready && fresh.next == next && fresh.focusFit(at) == fit) shortFocus(fit)
                        else { invalidate(); update(at, suggestFocus) }
                    }.quiet(4).apply {
                        background = tint
                        toolTipText = "This session only. Leaves at least five minutes to prepare."
                    }
                    val sameDay = local(next.start).toLocalDate() == local(now).toLocalDate()
                    list.add(focus, (if (sameDay) "split 2, growx, " else "") + "gaptop 4, h 38!, wmin 0")
                    list.add(free.quiet(4), if (sameDay) "growx, gaptop 4, h 38!, wmin 0" else "wmin 0")
                }
            }
            if (ready && suggestions.current.isEmpty()) {
                val midnight = local(now).toLocalDate().plusDays(1).atStartOfDay(ZoneId.systemDefault())
                val events = model.timerEvents.laterToday(next, midnight.toInstant().toEpochMilli())
                if (events.isNotEmpty()) {
                    later.removeAll()
                    later.add(label("Later today", 13, muted, true), "span 2")
                    for (event in events.take(3)) {
                        later.add(label(time(event.start), 13, muted))
                        val title = event.title.ifBlank { "Busy" }
                        later.add(AgendaLabel(title, eventTitle = true), "wmin 0")
                    }
                    list.add(later, "wmin 0")
                }
            }
        }
        if (empty && !model.hasExternalCalendar && ready && model.sources.any(model::visible)) connect("Connect calendar")
        view.revalidate()
        view.repaint()
    }
}
