package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class SiteSamplesTest {
    private val start = ZonedDateTime.parse("2026-03-08T23:59:59-04:00[America/New_York]")
    private val host = "one.example"
    private val written = mutableListOf<Triple<LocalDate, String, Long>>()
    private fun timer() = SiteSamples { day, name, ms -> written.add(Triple(day, name, ms)) }
    private fun time(ms: Long) = start.plusNanos(ms * 1_000_000)

    @Test fun creditIsBracketedByMatchingObservationsAndSplitAtLocalMidnight() {
        val timer = timer()
        timer.observe(host, 0, start)
        assertTrue(written.isEmpty())
        timer.observe(host, 2_500, time(2_500))
        timer.observe("two.example", 4_000, time(4_000))
        timer.observe("two.example", 6_000, time(6_000))
        timer.pause()
        timer.pause()
        assertEquals(listOf(
            Triple(start.toLocalDate(), host, 1_000L),
            Triple(start.toLocalDate().plusDays(1), host, 1_500L),
            Triple(start.toLocalDate().plusDays(1), "two.example", 2_000L)
        ), written)
    }

    @Test fun missingOrAmbiguousSamplesRestartTheClockWithoutBridgingGaps() {
        val timer = timer()
        timer.observe(host, 0, start)
        timer.observe(null, 500, time(500))
        timer.observe(host, 1_000, time(1_000))
        timer.pause()
        timer.observe(host, 2_000, time(2_000))
        timer.observe(host, 30_000, time(30_000)) // suspended
        timer.observe(host, 32_000, time(3_200_000)) // clock jumped
        timer.observe(host, 34_000, time(3_202_000).withZoneSameInstant(java.time.ZoneOffset.UTC))
        timer.observe(host, 12, time(3_202_000)) // monotonic clock restarted
        timer.observe(host, 14, time(2_000)) // changed the clock back
        timer.observe("user@one.example", 18, time(2_004))
        timer.observe("user@one.example", 20, time(2_006))
        timer.pause()
        timer().observe(host, 1_000, time(3_000))
        assertTrue(written.isEmpty())
    }

    @Test fun continuousReadingFlushesBoundedBatchesAndFailedWritesAreNeverReplayed() {
        val timer = timer()
        for (i in 0L..13) timer.observe(host, i * 2_000, time(i * 2_000 + 5_000))
        assertTrue(written.isNotEmpty())
        assertTrue(written.size < 10)
        timer.pause()
        assertEquals(26_000L, written.sumOf { it.third })
        assertTrue(written.all { it.third in 1..15_000 })
        var calls = 0
        val interrupted = SiteSamples { _, _, _ -> if (++calls == 1) throw java.io.IOException() }
        interrupted.observe(host, 0, time(4_000))
        interrupted.observe(host, 500, time(4_500))
        assertThrows(java.io.IOException::class.java) { interrupted.pause() }
        interrupted.pause()
        interrupted.observe(host, 1_000, time(5_000))
        interrupted.pause()
        assertEquals(1, calls)
    }
}
