package dev.calendarquiet.desktop

import dev.calendarquiet.core.ScreenTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test
import java.time.LocalDate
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
        counter.sample(midnight - 2_000, editor)
        counter.sample(midnight + 3_000, browser)
        counter.sample(midnight + 8_000, editor)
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
        for (invalid in listOf("", "[]", """{"id":"a","name":" "}""", """{"id":"/folder/file","name":"a"}""")) {
            assertTrue(runCatching { parseForeground(invalid) }.isFailure)
        }
    }
}
