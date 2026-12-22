package dev.calendarquiet.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class DeviceSpanTest {
    private val eastern = ZoneId.of("America/New_York")

    @Test fun springDayClipsBothEdgesAndOmitsEmptyOrOutsideSpans() {
        val day = dayTimeline(emptyList(), LocalDate.of(2026, 3, 8), eastern)
        val first = DeviceSpan("phone", day.start - HOUR, day.start + MINUTE / 2)
        val last = DeviceSpan("laptop", day.end - MINUTE, day.end + HOUR)
        val spans = listOf(
            first, last, first.copy(end = day.start), last.copy(start = day.end),
            first.copy(start = first.end), last.copy(end = last.start - 1),
        )
        assertEquals(listOf(DeviceSpanPlacement(first, 0f, .5f), DeviceSpanPlacement(last, 1379f, 1380f)),
            day.projectDeviceSpans(spans))
    }

    @Test fun repeatedLocalHourHasTwoDistinctPositions() {
        val day = dayTimeline(emptyList(), LocalDate.of(2026, 11, 1), eastern)
        val first = Instant.parse("2026-11-01T05:15:00Z").toEpochMilli()
        val phone = DeviceSpan("phone", first, first + 5 * MINUTE)
        val laptop = DeviceSpan("laptop", first + HOUR, first + HOUR + 5 * MINUTE)
        assertEquals(listOf(DeviceSpanPlacement(phone, 75f, 80f), DeviceSpanPlacement(laptop, 135f, 140f)),
            day.projectDeviceSpans(listOf(phone, laptop)))
    }

    @Test fun optionalOverlaysLeaveAppointmentsAndDraftSlotsUntouched() {
        val date = LocalDate.of(2026, 12, 22)
        val start = date.atTime(9, 0).atZone(eastern).toInstant().toEpochMilli()
        val event = CalendarEvent(1, 7, "Review", "", start, start + HOUR)
        val events = listOf(event, event.copy(id = 2, start = start + 5 * MINUTE))
        val day = dayTimeline(events, date, eastern)
        val phone = DeviceSpan("phone", start, start + MINUTE)
        val laptop = phone.copy(deviceId = "laptop")
        assertTrue(day.projectDeviceSpans(emptyList()).isEmpty())
        val placements = day.projectDeviceSpans(listOf(phone, laptop))
        assertEquals(dayTimeline(events, date, eastern), day)
        assertEquals(start, day.draftStart(540f))
        assertEquals(listOf(DeviceSpanPlacement(phone, 540f, 541f), DeviceSpanPlacement(laptop, 540f, 541f)), placements)
    }
}
