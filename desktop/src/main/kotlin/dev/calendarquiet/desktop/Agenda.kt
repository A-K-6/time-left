package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerSuggestions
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
    private val shortFocus: (Long) -> Unit,
) {
    private val heading = label("Calendar", 18, strong = true)
    private val open = button("Open calendar") { showCalendar() }.quiet()
    private val list = panel("insets 0, wrap 1, gapy 8, fillx", "[grow,fill]")
    private val scroll = JScrollPane(list).apply {
        border = null
        viewport.background = white
        verticalScrollBar.unitIncrement = 18
        horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
    }
    val view = panel("insets 0, fill, wrap 1, gapy 10", "[grow,fill]", "[][grow,fill]").apply {
        add(heading, "split 2, growx")
        add(open)
        add(scroll, "wmin 0")
    }

    private var rendered: TimerSuggestions? = null
    private var enabled = true
    private var gap = 0
    private var lastDay: java.time.LocalDate? = null

    fun invalidate() { rendered = null }

    fun delayUntilChange(now: Long): Long {
        val next = rendered?.next?.start ?: Long.MAX_VALUE
        val currentEnd = rendered?.current?.firstOrNull()?.end ?: Long.MAX_VALUE
        return minOf(next, currentEnd) - now
    }

    fun update(now: Long) {
        val state = state()
        val canStart = state.timers.active == null
        val today = local(now).toLocalDate()
        if (!canStart && !enabled && rendered != null && delayUntilChange(now) > 0 && today == lastDay) return
        val suggestions = TimerSuggestions.from(model.timerEvents.filter { it.start < now + 7 * 24 * 60 * MINUTE }, now)
        val minutes = ((suggestions.freeUntil ?: now) - now).div(MINUTE).toInt()
            .takeIf { canStart && it in 1 until state.timers.focusMinutes } ?: 0
        if (rendered == suggestions && enabled == canStart && gap == minutes && today == lastDay) return
        lastDay = today
        rendered = suggestions
        enabled = canStart
        gap = minutes
        list.removeAll()
        fun note(text: String) = list.add(label(text, 13, muted), "wmin 0")
        fun connect(text: String) {
            list.add(button(text) { setup() }.apply {
                isEnabled = !this@Agenda.model.working
                quiet()
                background = mint
            }, "wmin 0, h 40!")
        }
        val empty = suggestions.next == null && suggestions.current.isEmpty()
        if (model.signingIn) note("Finish Google sign-in in your browser.")
        else if (model.issue != null) {
            note("Calendar needs attention")
            connect("Review calendar setup")
        } else if (model.loading && empty) note("Updating calendars…")
        else if (model.sources.none(model::visible)) {
            note("All calendars are hidden.")
            list.add(button("Choose calendars") { showCalendar() })
        } else if (!model.hasExternalCalendar) {
            if (empty) {
                list.add(label("Plan around your meetings", 15, ink, true), "gaptop 6")
                note(if (mac) "Google Calendar, iCloud or a calendar file" else "Google Calendar, GNOME or a calendar file")
            }
            connect("Connect calendar")
        } else if (empty) {
            note(if (model.usingDevice && model.deviceSources.isEmpty()) "No device calendars found."
                else "No busy events in the next 7 days.")
            connect("Calendar accounts")
        }
        if (!empty) {
            fun eventAction(text: String, action: () -> Unit) {
                list.add(button(text) { action() }.apply { isEnabled = canStart }, "wmin 0")
            }
            for (event in suggestions.current) {
                list.add(label(event.title, 15, strong = true), "wmin 0")
                eventAction("Time event until " + endLabel(event.end, now)) {
                    until(TimerKind.EVENT, event.title, event.end)
                }
            }
            suggestions.next?.let { next ->
                note("Next · " + endLabel(next.start, now))
                list.add(label(next.title, 15, strong = true), "wmin 0")
                if (!model.loading && model.issue == null && suggestions.freeUntil != null) {
                    eventAction("Free until " + endLabel(next.start, now)) {
                        until(TimerKind.FREE_TIME, "Free time", next.start)
                    }
                    if (minutes > 0) eventAction("Fit a $minutes min focus") { shortFocus(next.start) }
                }
            }
        }
        view.revalidate()
        view.repaint()
    }

    private fun endLabel(end: Long, now: Long) = if (local(end).toLocalDate() == local(now).toLocalDate())
        time(end) else local(end).format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm"))
}
