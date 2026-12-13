package dev.calendarquiet.desktop

import biweekly.Biweekly
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.HOUR
import java.io.InputStream
import java.util.Date
import java.util.TimeZone

// Only expand timed, opaque occurrences in the same seven-day window as the Android timer.
internal fun readCalendar(input: InputStream, now: Long): List<CalendarEvent> {
    val calendars = Biweekly.parse(input).all()
    require(calendars.isNotEmpty()) { "Choose an iCalendar (.ics) file." }
    val events = mutableListOf<CalendarEvent>()
    val until = now + 7 * 24 * HOUR
    var examined = 0
    for (calendar in calendars) {
        if (calendar.method?.isCancel == true) continue
        val overrides = calendar.events.mapNotNull { event ->
            val uid = event.uid?.value ?: return@mapNotNull null
            val original = event.recurrenceId?.value ?: return@mapNotNull null
            uid to original.time
        }.toSet()
        for (event in calendar.events) {
            if (event.status?.isCancelled == true || event.transparency?.isTransparent == true) continue
            val start = event.dateStart?.value ?: continue
            if (!start.hasTime()) continue
            val duration = event.dateEnd?.value?.let { it.time - start.time }
                ?: event.duration?.value?.toMillis() ?: continue
            if (duration <= 0) continue
            val zones = calendar.timezoneInfo
            val zone = zones.getTimezone(event.dateStart)?.timeZone
                ?: if (zones.isFloating(event.dateStart)) TimeZone.getDefault() else TimeZone.getTimeZone("UTC")
            val dates = event.getDateIterator(zone)
            dates.advanceTo(Date(now - duration))
            while (dates.hasNext()) {
                val time = dates.next().time
                if (time >= until) break
                require(++examined <= 20000) { "Too many calendar occurrences." }
                if (time + duration <= now) continue
                if (event.recurrenceId == null && (event.uid?.value to time) in overrides) continue
                val title = event.summary?.value?.trim()?.takeIf { it.isNotEmpty() } ?: "Busy"
                events += CalendarEvent(events.size.toLong(), 1, title, "", time, time + duration)
            }
        }
    }
    return events.sortedBy { it.start }
}
