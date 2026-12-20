package dev.calendarquiet.core

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

fun CalendarEvent.occursOn(date: LocalDate, zone: ZoneId): Boolean {
    // Calendar Provider stores all-day dates at UTC midnight, independent of the phone's zone.
    val eventZone = if (allDay) ZoneOffset.UTC else zone
    val dayStart = date.atStartOfDay(eventZone).toInstant().toEpochMilli()
    val dayEnd = date.plusDays(1).atStartOfDay(eventZone).toInstant().toEpochMilli()
    return start < dayEnd && end > dayStart
}

/** Calendar Provider all-day dates use UTC. Compute each boundary once per day, not once per event. */
fun calendarMonth(events: List<CalendarEvent>, month: YearMonth, zone: ZoneId): Map<LocalDate, List<CalendarEvent>> {
    val order = compareByDescending<CalendarEvent> { it.allDay }.thenBy { it.start }
    return (1..month.lengthOfMonth()).associate { day ->
        val date = month.atDay(day)
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val utc = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        date to events.filter {
            if (it.allDay) it.start < utc + 24 * HOUR && it.end > utc
            else it.start < end && it.end > start
        }.sortedWith(order)
    }
}
