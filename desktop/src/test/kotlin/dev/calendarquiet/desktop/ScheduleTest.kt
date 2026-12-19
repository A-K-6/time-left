package dev.calendarquiet.desktop

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ScheduleTest {
    private val zone = ZoneId.of("Europe/Paris")
    private val monday = LocalDate.of(2026, 12, 14)
    private fun at(hour: Int) = monday.atStartOfDay(zone).plusHours(hour.toLong()).toInstant().toEpochMilli()
    private fun event(from: Int, to: Int) = Appointment("local", "Meeting", at(from), at(to))

    @Test fun editsPreviewTheNewTimeAndCopiesDropRemoteIdentity() {
        val original = event(10, 11).copy(etag = "version", guests = true, recurring = true)
        val moved = original.adjust(15, 1)
        assertEquals(at(34) + 900000, moved.start)
        assertEquals(original.end - original.start, moved.end - moved.start)
        assertEquals(original.start, original.adjust(-15, resize = true).start)
        assertEquals(original.end - 900000, original.adjust(-15, resize = true).end)
        assertEquals(original, original.adjust(-60, resize = true))
        val locked = original.copy(editable = false)
        assertEquals(locked, locked.adjust(15))
        val copy = locked.duplicate()
        assertTrue(copy.editable)
        assertNotEquals(original.id, copy.id)
        assertNull(copy.etag)
        assertFalse(copy.guests || copy.recurring)
        assertEquals(original.title, copy.title)
    }

    @Test fun splitAcrossDaysClipToViewAndExcludeTouchingEdges() {
        val events = listOf(event(-2, 0), event(-1, 1), event(23, 26), event(48, 49))
        val days = layoutDays(events, monday, 2, zone)
        assertEquals(listOf(0 to 60, 1380 to 1440), days[0].map { it.from to it.to })
        assertEquals(listOf(0 to 120), days[1].map { it.from to it.to })
    }

    @Test fun overlappingEventsShareSpaceAndFreeLanesAreReused() {
        val events = listOf(event(9, 12), event(10, 11), event(11, 13), event(13, 14))
        val blocks = layoutDays(events.reversed(), monday, 1, zone).single()
        assertEquals(listOf(0, 1, 1, 0), blocks.map { it.lane })
        assertEquals(listOf(2, 2, 2, 1), blocks.map { it.lanes })
    }

    @Test fun displayUsesWallClockAcrossDaylightSaving() {
        val day = LocalDate.of(2026, 3, 29)
        val start = day.atStartOfDay(zone)
        val event = Appointment("a", "Travel", start.plusHours(1).toInstant().toEpochMilli(),
            start.plusHours(3).toInstant().toEpochMilli())
        val block = layoutDays(listOf(event), day, 1, zone).single().single()
        assertEquals(60, block.from)
        assertEquals(240, block.to)
    }
}
