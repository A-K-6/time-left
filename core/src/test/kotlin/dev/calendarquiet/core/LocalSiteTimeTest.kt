package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class LocalSiteTimeTest {
    @get:Rule val tmp = TemporaryFolder()
    private var day = LocalDate.of(2026, 12, 21)
    private val host = "mail.example"

    @Test fun timingNeverChangesWhatPeersReceiveEvenAfterAnUpgradeOrRestart() {
        val dir = tmp.newFolder()
        val log = ScreenTime(dir) { day }
        log.enableMonitoring(true)
        log.addApp(day, "browser", "Browser", 20_000)
        log.enableSharing(true)
        log.enableSites(true)
        try {
            log.addSite(day, host, 3_000)
            assertThrows(IllegalArgumentException::class.java) { log.enableSiteTiming(true) }
            assertTrue(log.sitesListening)
        } finally { log.enableSites(false) }
        log.mark(host, true, true)
        val original = log.outgoing()!!
        assertNull(log.siteTimingSession)
        log.enableSiteTiming(true)
        val session = log.siteTimingSession!!
        assertThrows(IllegalArgumentException::class.java) { log.enableSites(true) }
        assertFalse(log.sitesEnabled)
        log.addTimedSite(session, day, host, 2_500)
        log.addTimedSite(session, day, host, 3_000)
        log.addTimedSite(session, day, "private.example/secret", 2_000)
        log.addTimedSite(session, day, "bad.example", -1)
        log.addTimedSite(session, day, "bad.example", HOUR)
        assertArrayEquals(original, log.outgoing())
        val reopened = ScreenTime(dir) { day }
        assertEquals(session, reopened.siteTimingSession)
        assertArrayEquals(original, reopened.outgoing())
        assertEquals(20_000L, reopened.localDay(day).screenMs)
        assertEquals(3_000L, reopened.localDay(day).distractingSiteMs)
        assertEquals(5_500L, reopened.timedSites(day).distractingSiteMs)
        assertEquals(listOf(UsageItem(host, host, 5_500)), reopened.timedSites(day).sites)
        reopened.enableSharing(false)
        assertEquals(5_500L, reopened.timedSites(day).sites.single().ms)
        reopened.clearTimedSites()
        assertTrue(reopened.timedSites(day).sites.isEmpty())
        assertTrue(reopened.isMarked(host, true))
        assertEquals(3_000L, reopened.localDay(day).distractingSiteMs)
        assertTrue(reopened.monitoring)
    }

    @Test fun stopAndDeleteInvalidateQueuedWritesWithoutForcingAHistoryWipeToSwitchSources() {
        val dir = tmp.newFolder()
        val log = ScreenTime(dir) { day }
        log.enableSiteTiming(true)
        val first = log.siteTimingSession!!
        log.addTimedSite(first, day, host, 1_000)
        log.enableSiteTiming(false)
        assertNull(ScreenTime(dir) { day }.siteTimingSession)
        log.enableSites(true)
        try { log.addSite(day, host, 2_000) } finally { log.enableSites(false) }
        assertEquals(1_000L, log.timedSites(day).sites.single().ms)
        log.enableSiteTiming(true)
        val next = log.siteTimingSession!!
        assertNotEquals(first, next)
        log.addTimedSite(first, day, host, 900)
        log.addTimedSite(next, day, host, 200)
        assertEquals(1_200L, log.timedSites(day).sites.single().ms)
        log.clearTimedSites()
        log.addTimedSite(next, day, host, 1_000)
        assertNull(log.siteTimingSession)
        assertTrue(log.timedSites(day).sites.isEmpty())
        assertEquals(2_000L, log.localDay(day).sites.single().ms)
        log.enableSiteTiming(true)
        val last = log.siteTimingSession!!
        log.addTimedSite(last, day, host, 400)
        log.clear()
        log.addTimedSite(last, day, host, 600)
        assertTrue(dir.resolve("screen-time").listFiles()!!.isEmpty())
    }

    @Test fun retentionAndDamageAreIsolatedFromAppImports() {
        val dir = tmp.newFolder()
        val log = ScreenTime(dir) { day }
        log.enableSiteTiming(true)
        val session = log.siteTimingSession!!
        log.addTimedSite(session, day, host, 500)
        val old = day
        day = day.plusDays(29)
        assertEquals(500L, log.timedSites(old).sites.single().ms)
        day = day.plusDays(1)
        assertTrue(log.timedSites(old).sites.isEmpty())
        assertFalse(dir.resolve("screen-time/timed.$old").exists())
        log.addTimedSite(session, day, host, 500)
        val damaged = dir.resolve("screen-time/timed.$day")
        damaged.writeBytes(byteArrayOf(99))
        log.enableMonitoring(true)
        log.addApp(day, "notes", "Notes", 500)
        assertFalse(log.localDay(day).unreadable)
        assertTrue(log.timedSites(day).unreadable)
        assertThrows(IllegalArgumentException::class.java) { log.addTimedSite(session, day, host, 1_000) }
        assertArrayEquals(byteArrayOf(99), damaged.readBytes())
        log.clearTimedSites()
        assertFalse(damaged.exists())
        assertEquals(500L, log.localDay(day).screenMs)
    }

    @Test fun evenWhenSettingsCannotBeChangedStopAndBothDeletesRejectLaterSamples() {
        for (operation in listOf<ScreenTime.() -> Unit>(
            { enableSiteTiming(false) }, { clearTimedSites() }, { clear() }
        )) {
            val dir = tmp.newFolder()
            val log = ScreenTime(dir) { day }
            log.enableSiteTiming(true)
            val old = log.siteTimingSession!!
            val controls = dir.resolve("screen-time/controls.properties")
            assertTrue(controls.delete())
            assertTrue(controls.mkdir())
            val obstacle = controls.resolve("occupied").apply { writeText("synthetic") }
            assertThrows(java.io.IOException::class.java) { log.operation() }
            assertNull(log.siteTimingSession)
            log.addTimedSite(old, day, host, 1_000)
            assertFalse(log.hasTimedSites())
            assertTrue(obstacle.delete())
            assertTrue(controls.delete())
            log.operation()
            assertNull(ScreenTime(dir) { day }.siteTimingSession)
            log.enableSiteTiming(true)
            assertNotEquals(old, log.siteTimingSession)
            log.addTimedSite(old, day, host, 1_000)
            assertFalse(log.hasTimedSites())
        }
    }
}
