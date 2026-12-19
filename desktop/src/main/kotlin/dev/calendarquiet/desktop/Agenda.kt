package dev.calendarquiet.desktop

import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.Countdown
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerSuggestions
import dev.calendarquiet.core.focusFit
import dev.calendarquiet.core.overlap
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.*

internal fun local(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
internal fun time(millis: Long): String = local(millis).format(DateTimeFormatter.ofPattern("HH:mm"))

internal class Agenda(
    private val model: ScheduleModel,
    private val state: () -> DesktopState,
    private val showCalendar: () -> Unit,
    private val setup: () -> Unit,
    private val until: (TimerKind, String, Long) -> Unit,
    private val shortFocus: (Int) -> Unit,
) {
    private val list = panel("insets 0, wrap 1, gapy 6, fillx", "[grow,fill]")
    private val scroll = JScrollPane(list).apply {
        border = null
        viewport.background = surface
        verticalScrollBar.unitIncrement = 18
        horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
    }
    val view = panel("insets 0, fill, wrap 1, gapy 8", "[grow,fill]", "[][grow,fill]").apply {
        add(label("Agenda", 17, strong = true), "split 2, growx")
        add(button("Open calendar") { showCalendar() }.quiet().apply {
            toolTipText = if (mac) "Open calendar (⌘2)" else "Open calendar (Ctrl+2)"
        })
        add(scroll, "wmin 0")
    }

    private var rendered: TimerSuggestions? = null
    private var lastTimer: Countdown? = null
    private var lastMinute = -1L
    private var nextUpdate = Long.MAX_VALUE
    fun invalidate() { rendered = null }

    fun delayUntilChange(now: Long) = nextUpdate - now

    private fun suggestions(now: Long) =
        TimerSuggestions.from(model.timerEvents.filter { it.start < now + 7 * 24 * HOUR }, now)

    private val ready get() = !model.loading && !model.working && model.issue == null && !model.awaitingDeviceRead

    fun update(now: Long) {
        val active = state().timers.active
        val minute = now / MINUTE
        if (rendered != null && active == lastTimer && minute == lastMinute && delayUntilChange(now) > 0) return
        val suggestions = suggestions(now)
        lastTimer = active
        lastMinute = minute
        rendered = suggestions
        val next = suggestions.next?.start ?: Long.MAX_VALUE
        val gap = next - now
        // The displayed gap is rounded down relative to the event, even at :00.
        val gapChange = if (suggestions.freeUntil != null && gap in MINUTE..181*MINUTE)
            now + gap.mod(MINUTE) + 1 else Long.MAX_VALUE
        nextUpdate = minOf(next, suggestions.current.firstOrNull()?.end ?: Long.MAX_VALUE, gapChange)
        val empty = suggestions.next == null && suggestions.current.isEmpty()
        list.removeAll()
        fun note(text: String, color: java.awt.Color = muted) =
            list.add(label(text, 13, color).apply { toolTipText = text }, "wmin 0")
        fun connect(text: String) {
            list.add(button(text) { setup() }.quiet().apply {
                isEnabled = !this@Agenda.model.working
                background = mint
            }, "wmin 0, h 36!")
        }
        fun describe(event: CalendarEvent) {
            val title = event.title.ifBlank { "Busy" }
            val source = model.sources.singleOrNull { it.id.hashCode().toLong() == event.calendarId }
            list.add(label(title, 17, strong = true).apply { toolTipText = title }, "wmin 0")
            val whenText = endLabel(event.start, now) + " – " + endLabel(event.end, now)
            note(if (source == null) whenText else whenText + "  ·  " + source.name)
        }
        when {
            model.signingIn -> note("Finish Google sign-in in your browser.")
            model.issue != null -> {
                note("Calendar needs attention")
                connect("Review calendar setup")
            }
            model.working -> note("Saving calendar changes…")
            model.loading -> note("Checking calendars…")
            model.sources.none(model::visible) -> {
                note("All calendars are hidden.")
                list.add(button("Choose calendars") { showCalendar() })
            }
            empty && !model.hasExternalCalendar -> {
                list.add(label("Plan around your meetings", 16, ink, true), "wmin 0")
                note("See your next gap or add an event locally.")
            }
            empty -> {
                note(if (model.usingDevice && model.deviceSources.isEmpty()) "No device calendars found."
                    else "No busy events in the next 7 days.")
                connect("Calendar accounts")
            }
        }
        for (event in suggestions.current) {
            note("Happening now", green)
            describe(event)
            if (active == null && ready) list.add(button("Time event until " + endLabel(event.end, now)) {
                if (ready && event in suggestions(System.currentTimeMillis()).current)
                    until(TimerKind.EVENT, event.title, event.end)
            }, "wmin 0")
        }
        suggestions.next?.let { next ->
            val gap = (next.start - now) / MINUTE
            val conflict = suggestions.overlap(active, now)
            when {
                conflict != null -> note("Starts before focus ends · timer unchanged", warning)
                suggestions.freeUntil != null && gap in 1..180 && ready -> note("$gap min until your next event", green)
                else -> note("Up next", green)
            }
            describe(next)
            if (active == null && ready && suggestions.freeUntil != null) {
                val fit = suggestions.focusFit(now)
                if (fit != null) {
                    note("Leaves ${gap - fit} min to prepare · One session only")
                    list.add(button("Focus for $fit min") {
                        val at = System.currentTimeMillis()
                        val fresh = suggestions(at)
                        if (ready && fresh.next == next && fresh.focusFit(at) == fit) shortFocus(fit)
                        else { invalidate(); update(at) }
                    }.quiet().apply {
                        background = mint
                        toolTipText = "This session only. Leaves at least five minutes to prepare."
                    }, "gaptop 4, h 38!, wmin 0")
                }
                list.add(button("Free until " + endLabel(next.start, now)) {
                    if (ready && suggestions(System.currentTimeMillis()).freeUntil == next.start)
                        until(TimerKind.FREE_TIME, "Free time", next.start)
                }, "wmin 0")
            }
        }
        if (!model.hasExternalCalendar && ready && model.sources.any(model::visible)) connect("Connect calendar")
        view.revalidate()
        view.repaint()
    }

    private fun endLabel(end: Long, now: Long) = if (local(end).toLocalDate() == local(now).toLocalDate())
        time(end) else local(end).format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm"))
}
