package dev.calendarquiet.core

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

enum class FocusTiming { DURING, BEFORE, ALL_DAY, ENDED, DECLINED, TOO_SHORT }
data class EventFocus(
    val timing: FocusTiming,
    val minutes: Int,
    val busyNow: Boolean,
    /** Epoch milliseconds of the competing start that shortened this offer below the preset. */
    val limitingBusyStart: Long? = null,
)

private val noWindow = EventFocus(FocusTiming.TOO_SHORT, 0, false)

/**
 * Propose a focus starting now. The caller verifies the selection and supplies visible
 * commitments through the preset duration. The selected occurrence may be absent.
 * Invalid intervals and presets have no usable window, so they also return TOO_SHORT.
 */
fun eventFocus(
    selected: CalendarEvent,
    events: List<CalendarEvent>,
    now: Long,
    zone: ZoneId,
    focusMinutes: Int,
): EventFocus {
    if (selected.declined) return EventFocus(FocusTiming.DECLINED, 0, false)

    fun boundary(millis: Long): Instant {
        val instant = Instant.ofEpochMilli(millis)
        // All-day fields encode UTC dates. Each date starts at its own local midnight.
        return if (selected.allDay) instant.atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant()
            else instant
    }

    val start = boundary(selected.start)
    val end = boundary(selected.end)
    val at = Instant.ofEpochMilli(now)
    if (end <= start || focusMinutes !in 1..180) return noWindow
    if (end <= at) return EventFocus(FocusTiming.ENDED, 0, false)

    val timing = when {
        start > at -> FocusTiming.BEFORE
        selected.allDay -> FocusTiming.ALL_DAY
        else -> FocusTiming.DURING
    }
    val selectedBoundary = if (timing == FocusTiming.BEFORE) start else end
    var until = selectedBoundary
    var busyNow = false
    for (event in events) {
        if (event.allDay || event.declined || !event.busy || event.end <= event.start || event.end <= now) continue
        if (event.calendarId == selected.calendarId && event.id == selected.id && event.start == selected.start) continue
        if (event.start <= now) busyNow = true
        else until = minOf(until, Instant.ofEpochMilli(event.start))
    }
    val minutes = minOf(focusMinutes.toLong(), Duration.between(at, until).toMinutes()).toInt()
    if (minutes < 1) return noWindow
    val limitingBusyStart = if (until < selectedBoundary && minutes < focusMinutes) until.toEpochMilli() else null
    return EventFocus(timing, minutes, busyNow, limitingBusyStart)
}
