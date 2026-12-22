package dev.calendarquiet

import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.ui.CopyTarget
import dev.calendarquiet.ui.calendarClock
import dev.calendarquiet.ui.calendarPeriod
import org.junit.Assert.*
import org.junit.Test
import java.time.*
import java.time.format.DateTimeFormatter

class CalendarCopyTest {
    private val clock = DateTimeFormatter.ofPattern("HH:mm")
    private val zone = ZoneId.of("America/New_York")
    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()
    private fun event(iso: String, duration: Long = 75 * MINUTE) =
        CalendarEvent(41, 1, "Review", "Private notes", at(iso), at(iso) + duration)

    @Test fun springGapRequiresAnotherWallTimeAndAnOvernightCopyKeepsElapsedDuration() {
        val early = event("2026-03-07T07:30:00Z")
        val missing = CopyTarget.nextDay(early, zone)
        assertEquals(LocalTime.of(2, 30), missing.time)
        assertTrue(missing.offsets(zone).isEmpty())
        assertNull(missing.resolve(early, zone))
        val moved = missing.copy(time = LocalTime.of(3, 0)).resolve(early, zone)!!
        assertEquals(at("2026-03-08T07:00:00Z"), moved.start)
        assertEquals(75 * MINUTE, moved.end - moved.start)
        val overnight = event("2026-03-07T04:30:00Z", 5 * HOUR)
        val span = CopyTarget.nextDay(overnight, zone).resolve(overnight, zone)!!
        assertEquals(at("2026-03-08T04:30:00Z"), span.start)
        assertEquals(at("2026-03-08T09:30:00Z"), span.end)
        assertTrue(clock.calendarPeriod(span.start, span.end, false, zone).contains("Mar 8"))
    }

    @Test fun fallOverlapRequiresAnExplicitOffsetAndEachGridSlotRoundTrips() {
        val original = event("2026-10-31T05:30:00Z")
        val target = CopyTarget.nextDay(original, zone)
        assertNull(target.resolve(original, zone))
        assertEquals(2, target.offsets(zone).size)
        for ((i, offset) in target.offsets(zone).withIndex()) {
            val resolved = target.copy(offset = offset).resolve(original, zone)!!
            assertEquals(at("2026-11-01T05:30:00Z") + i * HOUR, resolved.start)
            assertEquals(resolved, CopyTarget.atSlot(resolved.start, zone).resolve(original, zone))
            assertTrue(clock.calendarPeriod(resolved.start, resolved.end, false, zone).contains(offset.toString()))
        }
        assertNull(target.copy(offset = ZoneOffset.UTC).resolve(original, zone))
        val london = ZoneId.of("Europe/London")
        assertTrue(clock.calendarClock(at("2026-10-25T01:30:00Z"), london).endsWith("GMT+00:00"))
    }

    @Test fun allDayUsesUtcDatesAndOnlyBusyAcceptedOverlapsConflict() {
        val original = event("2026-03-07T00:00:00Z", 48 * HOUR).copy(allDay = true)
        val target = CopyTarget.nextDay(original, zone)
        assertNull(target.time)
        val span = target.resolve(original, zone)!!
        assertEquals(at("2026-03-08T00:00:00Z"), span.start)
        assertEquals(at("2026-03-10T00:00:00Z"), span.end)
        val lastMinute = event("2026-03-10T03:59:00Z")
        assertTrue(span.conflicts(lastMinute, zone))
        assertFalse(span.conflicts(lastMinute.copy(busy = false), zone))
        assertFalse(span.conflicts(lastMinute.copy(declined = true), zone))
        assertFalse(span.conflicts(event("2026-03-10T04:00:00Z"), zone))
        assertFalse(span.conflicts(event("2026-03-08T04:00:00Z", HOUR), zone))
        assertTrue(span.conflicts(original, zone))
        assertNull(target.resolve(original.copy(end = original.start), zone))
    }
}
