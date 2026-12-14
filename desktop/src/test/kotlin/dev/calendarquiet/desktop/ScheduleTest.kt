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
