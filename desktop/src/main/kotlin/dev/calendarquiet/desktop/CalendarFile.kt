package dev.calendarquiet.desktop

import biweekly.Biweekly
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.HOUR
import java.io.InputStream
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.TimeZone

// Only expand timed, opaque occurrences in the same seven-day window as the Android timer.
internal fun readCalendar(input: InputStream, now: Long): List<CalendarEvent> =
    fileEvents(input, now, now + 7 * 24 * HOUR).filter { !it.allDay && it.busy }
        .mapIndexed { index, event -> event.forTimer(index) }

internal fun fileEvents(input: InputStream, now: Long, until: Long): List<Appointment> {
    val calendars = Biweekly.parse(input).all()
    require(calendars.isNotEmpty()) { "Choose an iCalendar (.ics) file." }
    val events = mutableListOf<Appointment>()
    var examined = 0
    for (calendar in calendars) {
        if (calendar.method?.isCancel == true) continue
        val overrides = calendar.events.mapNotNull { event ->
            val uid = event.uid?.value ?: return@mapNotNull null
            val original = event.recurrenceId?.value ?: return@mapNotNull null
            uid to original.time
        }.toSet()
        for (event in calendar.events) {
            if (event.status?.isCancelled == true) continue
            val start = event.dateStart?.value ?: continue
            val allDay = !start.hasTime()
            val duration = event.dateEnd?.value?.let { it.time - start.time }
                ?: event.duration?.value?.toMillis() ?: (if (allDay) 24 * HOUR else continue)
            if (duration <= 0) continue
            // A recurring DATE occupies the same number of civil days even on a 23 or 25 hour day.
            val days = if (allDay) event.dateEnd?.value?.let {
                ChronoUnit.DAYS.between(local(start.time).toLocalDate(), local(it.time).toLocalDate())
            } ?: duration / (24 * HOUR) else 0
            if (allDay && days <= 0) continue
            val zones = calendar.timezoneInfo
            val zone = zones.getTimezone(event.dateStart)?.timeZone
                ?: if (allDay || zones.isFloating(event.dateStart)) TimeZone.getDefault() else TimeZone.getTimeZone("UTC")
            val dates = event.getDateIterator(zone)
            dates.advanceTo(Date(if (allDay) local(now).toLocalDate().minusDays(days).midnight() else now - duration))
            while (dates.hasNext()) {
                val time = dates.next().time
                if (time >= until) break
                require(++examined <= 20000) { "Too many calendar occurrences." }
                val end = if (allDay) local(time).toLocalDate().plusDays(days).midnight() else time + duration
                if (end <= now) continue
                if (event.recurrenceId == null && (event.uid?.value to time) in overrides) continue
                val title = event.summary?.value?.trim()?.takeIf { it.isNotEmpty() } ?: "Busy"
                val id = event.uid?.value?.takeIf { it.isNotBlank() } ?: missingEventId(title, end)
                events += Appointment(FILE, title, time, end, id,
                    allDay, event.transparency?.isTransparent != true, editable = false)
            }
        }
    }
    return events.sortedBy { it.start }
}
