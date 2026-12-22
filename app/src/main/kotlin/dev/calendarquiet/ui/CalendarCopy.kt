package dev.calendarquiet.ui

import android.content.Intent
import android.provider.CalendarContract
import dev.calendarquiet.core.CalendarEvent
import java.time.*

// Keep an unresolved wall time editable. ZonedDateTime.of would silently move a missing hour.
internal data class CopyTarget(val date: LocalDate, val time: LocalTime?, val offset: ZoneOffset? = null) {
    fun offsets(zone: ZoneId): List<ZoneOffset> =
        if (time == null) listOf(ZoneOffset.UTC) else zone.rules.getValidOffsets(date.atTime(time))

    fun resolve(event: CalendarEvent, zone: ZoneId): CopySpan? {
        if (event.end <= event.start || event.allDay != (time == null)) return null
        val valid = offsets(zone)
        val chosen = valid.singleOrNull() ?: offset?.takeIf { it in valid } ?: return null
        val start = date.atTime(time ?: LocalTime.MIDNIGHT).toInstant(chosen).toEpochMilli()
        val end = try { Math.addExact(start, Math.subtractExact(event.end, event.start)) }
            catch (_: ArithmeticException) { return null }
        return CopySpan(start, end, event.allDay)
    }

    companion object {
        fun nextDay(event: CalendarEvent, zone: ZoneId): CopyTarget {
            val local = Instant.ofEpochMilli(event.start).atZone(if (event.allDay) ZoneOffset.UTC else zone)
            return CopyTarget(local.toLocalDate().plusDays(1), if (event.allDay) null else local.toLocalTime())
        }

        fun atSlot(at: Long, zone: ZoneId): CopyTarget {
            val local = Instant.ofEpochMilli(at).atZone(zone)
            return CopyTarget(local.toLocalDate(), local.toLocalTime(), local.offset)
        }
    }
}

internal data class CopyConflicts(val timed: Int, val allDay: Int, val partialThrough: LocalDate? = null)

// Returning from the external editor says nothing about saving. Retain only the planned
// time and the context in which it was reviewed, never an event identity or title.
internal class PlannedSlot(val start: Long, val allDay: Boolean, val zone: ZoneId, val selectedIds: Set<Long>?) {
    val date: LocalDate = Instant.ofEpochMilli(start).atZone(if (allDay) ZoneOffset.UTC else zone).toLocalDate()
}

internal data class CopySpan(val start: Long, val end: Long, val allDay: Boolean) {
    // The exclusive end of an all-day event encodes a UTC date, not the device's midnight.
    fun lastDay(zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(end - 1).atZone(if (allDay) ZoneOffset.UTC else zone).toLocalDate()

    fun conflicts(events: List<CalendarEvent>, zone: ZoneId, through: LocalDate? = null): CopyConflicts {
        var timed = 0
        var days = 0
        for (event in events) if (conflicts(event, zone)) {
            if (event.allDay) days++ else timed++
        }
        return CopyConflicts(timed, days, through?.takeIf { it < lastDay(zone) })
    }

    fun conflicts(other: CalendarEvent, zone: ZoneId): Boolean {
        if (other.declined || !other.busy || other.end <= other.start) return false
        fun boundary(at: Long, wholeDay: Boolean) = if (!wholeDay) at else Instant.ofEpochMilli(at)
            .atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        return boundary(start, allDay) < boundary(other.end, other.allDay) &&
            boundary(end, allDay) > boundary(other.start, other.allDay)
    }

    // Only the system editor chooses a calendar and saves. Never forward provider metadata or guests.
    fun reviewIntent(title: String): Intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, title)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
        .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
}
