package dev.calendarquiet.desktop

import dev.calendarquiet.core.ScreenTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ForegroundTest {
    @get:Rule val folder = TemporaryFolder()

    private val editor = AppIdentity("com.example.editor", "Editor")
    private val browser = AppIdentity("org.example.browser", "Browser")
    private val day = LocalDate.of(2026, 12, 8)
    private val midnight = day.midnight()
    private val entries = mutableListOf<Triple<LocalDate, String, Long>>()
    private val counter = ForegroundCounter { date, app, duration ->
        entries += Triple(date, app.id, duration)
    }

    @Test fun creditsPreviousAppOnlyUntilNextActiveSampleAndSplitsAtMidnight() {
        assertFalse(counter.sample(midnight - 2_000, editor))
        assertTrue(counter.sample(midnight + 3_000, browser))
        assertTrue(counter.sample(midnight + 8_000, editor))
        assertEquals(listOf(
            Triple(day.minusDays(1), editor.id, 2_000L),
            Triple(day, editor.id, 3_000L),
            Triple(day, browser.id, 5_000L),
        ), entries)
    }

    @Test fun neverBridgesIdleLockStopFailureSuspendOrClockReversal() {
        counter.sample(midnight, editor)
        counter.sample(midnight + 5_000, null)
        counter.sample(midnight + 10_000, browser)
        counter.sample(midnight + 60_000, editor)
        counter.sample(midnight + 30_000, editor)
        counter.reset()
        counter.sample(midnight + 35_000, browser)
        assertTrue(entries.isEmpty())
    }

    @Test fun changingTimeZoneCannotMoveThePreviousAppIntoTomorrow() {
        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val start = Instant.parse("2026-12-08T22:00:00Z").toEpochMilli()
            counter.sample(start, editor)
            counter.sample(start + 5_000, editor)
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tehran"))
            assertFalse(counter.sample(start + 10_000, browser))
            assertTrue(counter.sample(start + 15_000, browser))
            assertEquals(listOf(
                Triple(day, editor.id, 5_000L),
                Triple(day.plusDays(1), browser.id, 5_000L),
            ), entries)
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    @Test fun autumnClockChangeAndWakeUseOnlyTheObservedActiveIntervals() {
        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val start = Instant.parse("2026-11-01T05:59:58Z").toEpochMilli()
            val date = LocalDate.of(2026, 11, 1)
            counter.sample(start, editor)
            counter.sample(start + 5_000, editor) // 01:59:58 EDT to 01:00:03 EST
            assertFalse(counter.sample(start + 600_000, browser))
            assertTrue(counter.sample(start + 605_000, browser))
            assertEquals(listOf(
                Triple(date, editor.id, 5_000L),
                Triple(date, browser.id, 5_000L),
            ), entries)
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    @Test fun recorderProbesOnlyAfterConsentAndClearStopsIt() {
        val log = ScreenTime(folder.root)
        val count = AtomicInteger()
        val sampled = CountDownLatch(1)
        ForegroundRecorder(log) {
            count.incrementAndGet()
            sampled.countDown()
            editor
        }.use { recorder ->
            val today = LocalDate.now()
            recorder.reports(today).get(2, TimeUnit.SECONDS)
            assertEquals(0, count.get())
            recorder.edit { enableMonitoring(true) }.get(2, TimeUnit.SECONDS)
            assertTrue(sampled.await(2, TimeUnit.SECONDS))
            recorder.edit { clear() }.get(2, TimeUnit.SECONDS)
            assertFalse(log.monitoring)
            assertTrue(recorder.reports(today).get(2, TimeUnit.SECONDS).first().apps.isEmpty())
            assertEquals("App recording off", recorder.status)
        }
    }

    @Test fun helperSeparatesIdleFromFailureAndRejectsBadIdentifiers() {
        assertNull(parseForeground("{}"))
        assertEquals(editor, parseForeground("""{"id":"com.example.editor","name":"Editor"}"""))
        for (invalid in listOf(
            "", "[]", """{"id":"a","name":" "}""", """{"id":"/folder/file","name":"a"}""",
            """{"id":"<unknown>","name":"a"}""", """{"id":"a\u202Eb","name":"a"}""", """{"id":"a\u2066b","name":"a"}""",
        )) {
            assertTrue(runCatching { parseForeground(invalid) }.isFailure)
        }
    }

    @Test fun recorderDistinguishesFirstSampleUnusableAppAndUnavailableHelper() {
        fun status(json: String): String {
            val log = ScreenTime(folder.newFolder()) { day }
            log.enableMonitoring(true)
            ForegroundRecorder(log) { parseForeground(json) }.use { recorder ->
                // This read is queued behind the first probe. No interval has elapsed yet.
                assertTrue(recorder.reports(day).get(2, TimeUnit.SECONDS).single().apps.isEmpty())
                return recorder.status
            }
        }
        assertEquals("Waiting for next sample", status("""{"id":"Editor","name":"Editor"}"""))
        assertEquals("Waiting for activity", status("{}"))
        assertEquals("App recording unavailable", status("[]"))
        assertEquals("Couldn’t identify app", status("""{"id":"<unknown>","name":"<unknown>"}"""))
        assertEquals("Couldn’t identify app", status("""{"id":"/bad/id","name":"Editor"}"""))
        assertEquals("Couldn’t identify app", status("""{"id":null,"name":"Editor"}"""))
    }
}
