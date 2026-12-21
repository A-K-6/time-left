package dev.calendarquiet.core

import java.nio.file.Files
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ScreenTimeTest {
    @Test fun appSnapshotsAndSiteTimeStaySeparateAndDistractionsArePersonal() {
        val dir = Files.createTempDirectory("time-left-activity").toFile()
        try {
            val today = LocalDate.now()
            val log = ScreenTime(dir)
            assertFalse(log.sharing)
            assertFalse(log.sitesEnabled)
            assertTrue(log.reports(today).single().apps.isEmpty())
            log.enableMonitoring(true)
            val browser = UsageItem("org.browser", "Browser", 60000L)
            log.replaceApps(today, 90000L, listOf(browser))
            log.replaceApps(today, 90000L, listOf(browser))
            log.mark("org.browser", false, true)
            log.addSite(today, "example.org", 10000L)
            assertTrue(log.reports(today).single().sites.isEmpty())
            log.enableSites(true)
            log.addSite(today, "example.org", 10000L)
            val day = ScreenTime(dir).reports(today).single()
            assertEquals(90000L, day.screenMs)
            assertEquals(listOf(browser), day.apps)
            assertEquals(10000L, day.sites.single().ms)
            assertEquals(60000L, day.distractingMs)
            log.clear()
            assertTrue(ScreenTime(dir).reports(today).single().apps.isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @get:org.junit.Rule val tmp = org.junit.rules.TemporaryFolder()

    @Test fun browserTimeIsAnOptInLocalSnapshotAndNeverAddedToExtensionTime() {
        val dir = tmp.newFolder()
        val date = LocalDate.now()
        val log = ScreenTime(dir)
        val profile = "chrome:Default"
        val site = UsageItem("alpha.example", "alpha.example", 6_000)
        val days = mapOf(date to listOf(site))
        log.enableMonitoring(true)
        log.addApp(date, "browser", "Browser", 15_000)
        log.enableSharing(true)
        log.enableSites(true)
        log.addSite(date, "alpha.example", 2_000)
        log.enableSites(false)
        log.mark(site.id, true, true)
        val original = log.outgoing()!!
        assertNull(log.browserProfile)
        log.saveBrowserDays(profile, days)
        assertEquals(2_000L, log.localDay(date).distractingSiteMs)
        log.chooseBrowser(profile)
        assertFalse(log.sitesListening || log.sitesEnabled)
        assertTrue(log.localDay(date).sites.isEmpty())
        log.saveBrowserDays(profile, days)
        log.saveBrowserDays(profile, days)
        assertArrayEquals(original, log.outgoing())
        val reopened = ScreenTime(dir)
        assertEquals(profile, reopened.browserProfile)
        assertEquals(6_000L, reopened.localDay(date).distractingSiteMs)
        assertEquals(15_000L, reopened.localDay(date).screenMs)
        assertArrayEquals(original, reopened.outgoing())
        reopened.chooseBrowser("firefox:example.default")
        reopened.saveBrowserDays(profile, days) // A read from a previous profile finishes late.
        assertTrue(reopened.localDay(date).sites.isEmpty())
        reopened.chooseBrowser(null)
        assertEquals(2_000L, reopened.localDay(date).distractingSiteMs)
        reopened.clear()
        assertNull(ScreenTime(dir).browserProfile)
    }

    @Test fun browserChangesAndDeletionCannotLeavePrivateRowsBehind() {
        val dir = tmp.newFolder()
        var date = LocalDate.now()
        val log = ScreenTime(dir) { date }
        val profile = "chrome:Default"
        val site = UsageItem("alpha.example", "alpha.example", 6_000)
        log.chooseBrowser(profile)
        log.saveBrowserDays(profile, mapOf(date to listOf(site)))
        assertThrows(IllegalArgumentException::class.java) {
            log.saveBrowserDays(profile, mapOf(date to listOf(site.copy(id = "alpha.example/secret"))))
        }
        assertEquals(listOf(site), log.localDay(date).sites)
        val old = date
        date = date.plusDays(30)
        log.saveBrowserDays(profile, mapOf(date to listOf(site)))
        assertFalse(dir.resolve("screen-time/browser.$old").exists())
        assertTrue(log.localDay(old).sites.isEmpty())
        log.saveBrowserDays(profile, mapOf(date to listOf(site)))
        log.saveBrowserDays(profile, emptyMap())
        assertTrue(log.localDay(date).sites.isEmpty())
        log.saveBrowserDays(profile, mapOf(date to listOf(site)))
        log.enableWindowState(true)
        assertTrue(log.windowState && log.monitoring)
        log.clear()
        log.saveBrowserDays(profile, mapOf(date to listOf(site)))
        assertTrue(dir.resolve("screen-time").listFiles()!!.isEmpty())
        assertFalse(log.windowState)
    }

    @Test fun failedBrowserCleanupStillStopsNewReadsAndClearsOtherDays() {
        val dir = tmp.newFolder()
        val date = LocalDate.now()
        val log = ScreenTime(dir)
        val profile = "chrome:Default"
        log.chooseBrowser(profile)
        val blocked = dir.resolve("screen-time/browser.$date")
        val old = dir.resolve("screen-time/browser.${date.minusDays(1)}")
        assertTrue(blocked.mkdir())
        blocked.resolve("other").writeText("fixture")
        old.writeText("cache")
        assertThrows(java.io.IOException::class.java) { log.chooseBrowser(null) }
        assertNull(log.browserProfile)
        assertFalse(old.exists())
        assertNull(ScreenTime(dir).browserProfile)
    }

    @Test fun anOfflinePeerKeepsTheDaysStillInsideTheWindow() {
        var date = LocalDate.of(2026, 12, 10)
        val a = ScreenTime(tmp.newFolder()) { date }
        val b = ScreenTime(tmp.newFolder()) { date }
        val id = digest(byteArrayOf(3))
        a.enableMonitoring(true)
        a.enableSharing(true)
        b.enableSharing(true)
        for (i in 0L..6) a.addApp(date.minusDays(i), "pkg", "Notes", 500L)
        val payload = a.outgoing()!!
        b.receive(id, "Tablet", payload)
        b.receive(id, "Tablet", payload)
        b.mark("pkg", false, true)
        val recorded = date
        date = date.plusDays(3)
        assertEquals(500L, b.reports(recorded).single { !it.local }.distractingMs)
        assertEquals(1, b.reports(recorded.minusDays(4)).size)
        assertArrayEquals(byteArrayOf(0), b.outgoing())
        b.enableSharing(false)
        assertEquals(1, b.reports(recorded).size)
        assertNull(b.outgoing())
    }

    @Test fun corruptLocalDayDoesNotBreakOtherDaysOrTheTimerExchange() {
        val dir = tmp.newFolder()
        val log = ScreenTime(dir)
        log.enableSharing(true)
        log.enableMonitoring(true)
        val day = LocalDate.now()
        log.addApp(day, "ok", "Notes", 100)
        dir.resolve("screen-time/day." + day.minusDays(1)).writeBytes(byteArrayOf(1))
        val peer = ScreenTime(tmp.newFolder())
        peer.enableSharing(true)
        val id = digest(byteArrayOf(9))
        val data = log.outgoing()!!
        peer.receive(id, "Mac", data)
        assertEquals(100L, peer.reports(day).last().screenMs)
        assertTrue(runCatching { peer.receive(id, "Mac", data + byteArrayOf(42)) }.isFailure)
        assertEquals(100L, peer.reports(day).last().screenMs)
    }

    @Test fun localRetentionAndPauseGuardLateSamplesAndExpireOldDays() {
        var day = LocalDate.now()
        val log = ScreenTime(tmp.newFolder()) { day }
        log.addApp(day, "pkg", "Notes", 1000)
        assertNull(log.reports(day).single().screenMs)
        log.enableMonitoring(true)
        log.addApp(day, "pkg", "Notes", 2000)
        log.enableMonitoring(false)
        log.addApp(day, "pkg", "Notes", 1000)
        assertEquals(2000L, log.reports(day).single().screenMs)
        day = day.plusDays(30)
        assertNull(log.reports(day.minusDays(30)).single().screenMs)
    }
}
