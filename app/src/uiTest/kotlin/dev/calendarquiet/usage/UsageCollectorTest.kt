package dev.calendarquiet.usage

import android.app.AppOpsManager
import android.app.job.JobParameters
import android.app.usage.UsageEvents
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.os.Looper
import android.os.Process
import dev.calendarquiet.MainActivity
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.ScreenTime
import dev.calendarquiet.core.UsageItem
import dev.calendarquiet.quietApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowUsageStatsManager
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Only the disposable Robolectric application sees these events and app-op changes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UsageCollectorTest {
    private val app get() = RuntimeEnvironment.getApplication().quietApp
    private val log get() = app.timers.nearby.screenTime
    private val history get() = shadowOf(app.getSystemService(UsageStatsManager::class.java))
    private val controlledHistory get() = history as ControlledHistory
    private val originalZone = TimeZone.getDefault()
    // Keep all closed visits safely in the past even when the host is near midnight.
    private val offset = ZoneOffset.ofHours(12 - LocalTime.now(ZoneOffset.UTC).hour)
    private val today by lazy { LocalDate.now() }
    private val midnight by lazy { today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }

    @Before fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone(offset))
        AndroidUsage.reset(app)
        usageAccess(AppOpsManager.MODE_ALLOWED)
    }

    @After fun tearDown() {
        TimeZone.setDefault(originalZone)
        AndroidUsage.reset(app)
    }

    private fun usageAccess(mode: Int) {
        shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, mode)
    }

    private fun event(ms: Long, type: Int, pkg: String = "android", activity: String? = null) {
        val builder = ShadowUsageStatsManager.EventBuilder.buildEvent()
            .setTimeStamp(midnight + ms).setEventType(type).setPackage(pkg)
        if (activity != null) builder.setClass("$pkg.$activity")
        history.addEvent(builder.build())
    }

    private fun visit(start: Long, end: Long, pkg: String = "test.notes") {
        event(start, Event.ACTIVITY_RESUMED, pkg, "Main")
        event(end, Event.ACTIVITY_PAUSED, pkg, "Main")
    }

    private fun preview(day: LocalDate = today) = readUsage(app, day, now = midnight + 1_000)
    private fun saved(day: LocalDate = today) = log.reports(day).single { it.local }
    private fun clock(ms: Long, zone: ZoneId = ZoneId.systemDefault()) =
        Clock.fixed(Instant.ofEpochMilli(midnight + ms), zone)

    @Test fun overlappingClassesCountTheirUnionOncePerPackage() {
        event(10, Event.ACTIVITY_RESUMED, "test.notes", "List")
        event(11, Event.ACTIVITY_RESUMED, "test.notes", "List") // Duplicate delivery.
        event(20, Event.ACTIVITY_RESUMED, "test.notes", "Editor")
        event(30, Event.ACTIVITY_PAUSED, "test.notes", "List")
        event(40, Event.ACTIVITY_PAUSED, "test.notes", "Editor")
        assertEquals(listOf(UsageItem("test.notes", "test.notes", 30)), preview().apps)
    }

    @Test fun simultaneousPackagesKeepBothDurationsWithoutInflatingTheScreen() {
        event(10, Event.SCREEN_INTERACTIVE)
        visit(10, 50)
        visit(20, 45, "test.maps")
        event(50, Event.SCREEN_NON_INTERACTIVE)
        val snapshot = preview()
        assertEquals(40L, snapshot.screen)
        assertEquals(mapOf("test.notes" to 40L, "test.maps" to 25L), snapshot.apps.associate { it.id to it.ms })
    }

    @Test fun aLateStopForTheOldClassDoesNotEndItsSuccessor() {
        visit(10, 20)
        event(25, Event.ACTIVITY_RESUMED, "test.notes", "Editor")
        event(30, Event.ACTIVITY_STOPPED, "test.notes", "Main")
        event(50, Event.ACTIVITY_PAUSED, "test.notes", "Editor")
        assertEquals(35L, preview().apps.single().ms)
    }

    @Test fun aMatchingStopBoundsAVisitWhenThePauseIsMissing() {
        event(10, Event.ACTIVITY_RESUMED, "test.notes", "Main")
        event(17, Event.ACTIVITY_STOPPED, "test.notes", "Main")
        event(200, Event.SCREEN_NON_INTERACTIVE)
        assertEquals(7L, preview().apps.single().ms)
    }

    @Test fun stoppingOneClassBeforeUnlockLeavesOnlyItsSiblingWaiting() {
        event(1, Event.SCREEN_NON_INTERACTIVE)
        event(2, Event.KEYGUARD_SHOWN)
        event(3, Event.ACTIVITY_RESUMED, "test.notes", "List")
        event(4, Event.ACTIVITY_RESUMED, "test.notes", "Editor")
        event(5, Event.ACTIVITY_STOPPED, "test.notes", "List")
        event(6, Event.SCREEN_INTERACTIVE)
        event(8, Event.KEYGUARD_HIDDEN)
        event(11, Event.ACTIVITY_PAUSED, "test.notes", "Editor")
        assertEquals(3L, preview().apps.single().ms)
    }

    @Test fun aShortVisitAcrossMidnightIsSplitBetweenCivilDays() {
        event(-20, Event.SCREEN_INTERACTIVE)
        visit(-7, 3)
        event(8, Event.SCREEN_NON_INTERACTIVE)
        assertEquals(UsageSnapshot(20, listOf(UsageItem("test.notes", "test.notes", 7))), preview(today.minusDays(1)))
        assertEquals(UsageSnapshot(8, listOf(UsageItem("test.notes", "test.notes", 3))), preview())
    }

    @Test fun previewDoesNotSaveAndMatchesStoredRowsEvenWhenDurationsTie() {
        event(10, Event.SCREEN_INTERACTIVE)
        visit(10, 20, "test.notes")
        visit(30, 40, "test.maps")
        event(50, Event.SCREEN_NON_INTERACTIVE)
        val snapshot = preview()
        assertTrue(saved().apps.isEmpty())
        assertNull(saved().screenMs)
        log.enableMonitoring(true)
        assertTrue(AndroidUsage.refresh(app, log).imported)
        val report = saved()
        assertEquals(snapshot.screen, report.screenMs)
        assertEquals(report.apps.map { it.id }, snapshot.apps.map { it.id })
        assertEquals(snapshot.apps, report.apps)
    }

    @Test fun aPartialBackfillDoesNotEraseBetterSavedHistory() {
        val yesterday = today.minusDays(1)
        log.enableMonitoring(true)
        log.replaceApps(yesterday, 300, listOf(UsageItem("test.notes", "Notes", 100)))
        val before = saved(yesterday)
        visit(-300, -100) // Missing screen history.
        visit(10, 30)
        assertTrue(AndroidUsage.refresh(app, log).imported)
        assertEquals(20L, saved().apps.single().ms)
        assertEquals(before, saved(yesterday))
    }

    @Test fun aScreenOnlyReadPreservesAppsButACompleteCorrectionCanDecreaseBothTotals() {
        log.enableMonitoring(true)
        log.replaceApps(today, 500, listOf(UsageItem("test.notes", "Notes", 300)))
        val before = saved()
        event(10, Event.SCREEN_INTERACTIVE)
        event(80, Event.SCREEN_NON_INTERACTIVE)
        assertFalse(AndroidUsage.refresh(app, log).imported)
        assertEquals(before, saved())
        visit(20, 50)
        assertTrue(AndroidUsage.refresh(app, log).imported)
        assertEquals(70L, saved().screenMs)
        assertEquals(30L, saved().apps.single().ms)
    }

    @Test fun emptyHistoryStaysUnknownAndAnOffScreenSinceYesterdaySavesZero() {
        log.enableMonitoring(true)
        assertFalse(AndroidUsage.refresh(app, log).imported)
        assertNull(saved().screenMs)
        event(-100, Event.SCREEN_NON_INTERACTIVE)
        assertTrue(AndroidUsage.refresh(app, log).imported)
        assertEquals(0L, saved().screenMs)
        assertTrue(saved().apps.isEmpty())
    }

    @Test fun aLonePriorScreenOffCannotEraseKnownActivityOnAnUnchangedDay() {
        event(-100, Event.SCREEN_NON_INTERACTIVE)
        log.enableMonitoring(true)
        log.replaceApps(today, 11_000, listOf(UsageItem("test.notes", "Notes", 8_000)))
        val before = saved()
        val status = AndroidUsage.refresh(app, log)
        assertEquals(AndroidUsage.Import.INCOMPLETE, status.today)
        assertEquals(before, saved())
    }

    @Test fun returningFromAnotherAppImmediatelyRefreshesSavedTime() {
        log.enableMonitoring(true)
        visit(10, 20)
        Robolectric.buildActivity(MainActivity::class.java).use { activity ->
            activity.create().start().resume()
            runBlocking(AndroidUsage.dispatcher) {}
            assertEquals(10L, saved().apps.single().ms)
            activity.pause()
            visit(30, 45)
            assertEquals(25L, preview().apps.single().ms)
            activity.resume()
            runBlocking(AndroidUsage.dispatcher) {}
            assertEquals(25L, saved().apps.single().ms)
        }
    }

    @Test fun midnightAndZoneChangesRefreshBothCivilDaysEvenDuringPassivePolling() {
        log.enableMonitoring(true)
        val yesterday = today.minusDays(1)
        visit(-HOUR - 150, -HOUR - 50)
        visit(-500, -400)
        visit(-75, -25)
        visit(5, 25)
        assertTrue(AndroidUsage.refresh(app, log, passive = true, clock = clock(-100)).imported)
        assertEquals(200L, saved(yesterday).apps.single().ms)
        assertTrue(AndroidUsage.refresh(app, log, passive = true, clock = clock(40)).imported)
        assertEquals(250L, saved(yesterday).apps.single().ms)
        assertEquals(20L, saved().apps.single().ms)
        // Move the day's start an hour earlier at the same instant.
        val zone = ZoneOffset.ofTotalSeconds(offset.totalSeconds + 3600)
        assertTrue(AndroidUsage.refresh(app, log, passive = true, clock = clock(40, zone)).imported)
        assertEquals(100L, saved(yesterday).apps.single().ms)
        assertEquals(170L, saved().apps.single().ms)
    }

    @Test fun movingTheOnlyVisitAcrossMidnightReplacesAProvenInactiveDayAndPreservesItsSites() {
        val yesterday = today.minusDays(1)
        log.enableMonitoring(true)
        log.enableSites(true)
        try { log.addSite(yesterday, "study.example", 2_500) } finally { log.enableSites(false) }
        event(-26 * HOUR, Event.SCREEN_NON_INTERACTIVE)
        event(-30_000, Event.SCREEN_INTERACTIVE)
        visit(-28_000, -20_000)
        event(-19_000, Event.SCREEN_NON_INTERACTIVE)
        AndroidUsage.refresh(app, log, clock = clock(3_000))
        assertEquals(11_000L, saved(yesterday).screenMs)
        assertEquals(8_000L, saved(yesterday).apps.single().ms)
        val nextZone = ZoneOffset.ofTotalSeconds(offset.totalSeconds + 3600)
        AndroidUsage.refresh(app, log, clock = clock(3_000, nextZone))
        assertEquals(11_000L, saved().screenMs)
        assertEquals(8_000L, saved().apps.single().ms)
        assertEquals(0L, saved(yesterday).screenMs)
        assertTrue(saved(yesterday).apps.isEmpty())
        assertEquals(2_500L, saved(yesterday).sites.single().ms)
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun passivePollingSkipsQueriesForOneMinuteThenReadsTodayOnly() {
        log.enableMonitoring(true)
        visit(10, 20)
        var queries = 0
        controlledHistory.onQuery = { queries++ }
        assertTrue(AndroidUsage.refresh(app, log, clock = clock(30)).imported)
        val initial = queries
        assertTrue(initial > 0)
        visit(35, 40)
        assertTrue(AndroidUsage.refresh(app, log, passive = true, clock = clock(30 + MINUTE - 1)).imported)
        assertEquals(initial, queries)
        assertEquals(10L, saved().apps.single().ms)
        assertTrue(AndroidUsage.refresh(app, log, passive = true, clock = clock(30 + MINUTE)).imported)
        assertEquals(initial + 1, queries)
        assertEquals(15L, saved().apps.single().ms)
    }

    @Test fun revokingAccessWhileReadingTheSavedDayPreventsItsReplacement() {
        visit(10, 20)
        val date = today
        ScreenTime(app.cacheDir.resolve("another")) {
            usageAccess(AppOpsManager.MODE_IGNORED)
            date
        }.use { store ->
            store.enableMonitoring(true)
            assertFalse(AndroidUsage.refresh(app, store, clock = clock(30)).allowed)
            assertTrue(store.localDay(date).apps.isEmpty())
        }
    }

    @Test fun movingTheOnlyAppVisitLeavesJustTheEarlierLockScreenInterval() {
        val yesterday = today.minusDays(1)
        log.enableMonitoring(true)
        event(-2 * HOUR - 1_000, Event.KEYGUARD_SHOWN)
        event(-2 * HOUR, Event.SCREEN_INTERACTIVE)
        event(-2 * HOUR + 5_000, Event.SCREEN_NON_INTERACTIVE)
        event(-30_000, Event.SCREEN_INTERACTIVE)
        event(-29_000, Event.KEYGUARD_HIDDEN)
        visit(-28_000, -20_000)
        event(-19_000, Event.SCREEN_NON_INTERACTIVE)
        AndroidUsage.refresh(app, log, clock = clock(3_000))
        assertEquals(16_000L, saved(yesterday).screenMs)
        assertEquals(8_000L, saved(yesterday).apps.single().ms)
        val nextZone = ZoneOffset.ofTotalSeconds(offset.totalSeconds + 3600)
        AndroidUsage.refresh(app, log, clock = clock(3_000, nextZone))
        assertEquals(11_000L, saved().screenMs)
        assertEquals(8_000L, saved().apps.single().ms)
        assertEquals(5_000L, saved(yesterday).screenMs)
        assertTrue(saved(yesterday).apps.isEmpty())
    }

    @Test fun anEastboundZoneChangeAcrossMidnightDoesNotDuplicateYesterdaysVisitAfterRestart() {
        val originalDate = today
        val yesterday = originalDate.minusDays(1)
        val nextZone = ZoneOffset.ofTotalSeconds(offset.totalSeconds + 3600)
        val time = clock(24 * HOUR - MINUTE)
        var date = originalDate
        val dir = app.cacheDir.resolve("traveller")
        event(-26 * HOUR, Event.SCREEN_NON_INTERACTIVE)
        event(-30_000, Event.SCREEN_INTERACTIVE)
        visit(-28_000, -20_000)
        event(-19_000, Event.SCREEN_NON_INTERACTIVE)
        ScreenTime(dir) { date }.use { store ->
            store.enableMonitoring(true)
            AndroidUsage.refresh(app, store, clock = time)
            assertEquals(8_000L, store.localDay(yesterday).apps.single().ms)
        }
        date = date.plusDays(1)
        ScreenTime(dir) { date }.use { store ->
            AndroidUsage.refresh(app, store, clock = time.withZone(nextZone))
            assertEquals(8_000L, store.localDay(originalDate).apps.single().ms)
            assertEquals(11_000L, store.localDay(originalDate).screenMs)
            assertEquals(0L, store.localDay(yesterday).screenMs)
            assertTrue(store.localDay(yesterday).apps.isEmpty())
        }
    }

    @Test fun movingWestAddsTheVisitToTheEarlierSavedDateAsItLeavesYesterday() {
        val earlier = today.minusDays(2)
        val yesterday = today.minusDays(1)
        val nextZone = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        val noon = clock(12 * HOUR)
        event(-36 * HOUR, Event.SCREEN_INTERACTIVE)
        visit(-36 * HOUR + 1_000, -36 * HOUR + 4_000)
        event(-36 * HOUR + 5_000, Event.SCREEN_NON_INTERACTIVE)
        event(-24 * HOUR + 10_000, Event.SCREEN_INTERACTIVE)
        visit(-24 * HOUR + 12_000, -24 * HOUR + 20_000)
        event(-24 * HOUR + 21_000, Event.SCREEN_NON_INTERACTIVE)
        log.enableMonitoring(true)
        AndroidUsage.refresh(app, log, clock = clock(-12 * HOUR))
        AndroidUsage.refresh(app, log, clock = noon)
        assertEquals(5_000L, saved(earlier).screenMs)
        assertEquals(11_000L, saved(yesterday).screenMs)
        AndroidUsage.refresh(app, log, clock = noon.withZone(nextZone))
        assertEquals(0L, saved(yesterday).screenMs)
        val expected = readUsage(app, earlier, nextZone, noon.millis())
        assertEquals(16_000L, expected.screen)
        assertEquals(11_000L, expected.apps.single().ms)
        assertEquals(expected.screen, saved(earlier).screenMs)
        assertEquals(expected.apps, saved(earlier).apps)
    }

    @Test fun movingWestBeforeTheFirstSavedDayKeepsJustThePreviouslyCoveredVisit() {
        val earlier = today.minusDays(2)
        val yesterday = today.minusDays(1)
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        val noon = clock(12 * HOUR)
        // A separate visit before the original import window must stay out of saved reports.
        event(-36 * HOUR, Event.SCREEN_INTERACTIVE)
        visit(-36 * HOUR + 1_000, -36 * HOUR + 4_000, "test.older")
        event(-36 * HOUR + 5_000, Event.SCREEN_NON_INTERACTIVE)
        event(-24 * HOUR + 10_000, Event.SCREEN_INTERACTIVE)
        visit(-24 * HOUR + 12_000, -24 * HOUR + 20_000)
        event(-24 * HOUR + 21_000, Event.SCREEN_NON_INTERACTIVE)
        log.enableMonitoring(true)
        AndroidUsage.refresh(app, log, clock = noon)
        assertNull(saved(earlier).screenMs)
        assertEquals(11_000L, saved(yesterday).screenMs)
        repeat(2) { AndroidUsage.refresh(app, log, clock = noon.withZone(west)) }
        assertEquals(0L, saved(yesterday).screenMs)
        assertEquals(11_000L, saved(earlier).screenMs)
        assertEquals(listOf(UsageItem("test.notes", "test.notes", 8_000)), saved(earlier).apps)
        // A second correction still must not expand the original import window.
        val fartherWest = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 7200)
        AndroidUsage.refresh(app, log, clock = noon.withZone(fartherWest))
        assertEquals(11_000L, saved(earlier).screenMs)
        assertEquals("test.notes", saved(earlier).apps.single().id)
        AndroidUsage.refresh(app, log, clock = noon)
        assertNull(saved(earlier).screenMs)
        assertTrue(saved(earlier).apps.isEmpty())
        assertEquals(11_000L, saved(yesterday).screenMs)
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun anUnreadableEarlierDestinationDoesNotEraseTheOriginalVisit() {
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        val noon = clock(12 * HOUR)
        val yesterday = today.minusDays(1)
        event(-24 * HOUR + 10_000, Event.SCREEN_INTERACTIVE)
        visit(-24 * HOUR + 12_000, -24 * HOUR + 20_000)
        event(-24 * HOUR + 21_000, Event.SCREEN_NON_INTERACTIVE)
        log.enableMonitoring(true)
        AndroidUsage.refresh(app, log, clock = noon)
        controlledHistory.onQuery = { end -> check(end != midnight - 23 * HOUR) }
        val failed = AndroidUsage.refresh(app, log, clock = noon.withZone(west))
        assertEquals(AndroidUsage.Import.FAILED, failed.yesterday)
        assertEquals(11_000L, saved(yesterday).screenMs)
        assertEquals(offset, log.appDayBoundary?.offset)
        controlledHistory.onQuery = {}
        AndroidUsage.refresh(app, log, clock = noon.withZone(west))
        assertEquals(0L, saved(yesterday).screenMs)
        assertEquals(11_000L, saved(today.minusDays(2)).screenMs)
    }

    @Test fun crossingMidnightWestThenPausingCannotShareOneVisitOnBothDates() {
        val tuesday = today
        val monday = tuesday.minusDays(1)
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        val time = clock(30 * MINUTE)
        var date = tuesday
        event(10_000, Event.SCREEN_INTERACTIVE)
        visit(12_000, 20_000)
        event(21_000, Event.SCREEN_NON_INTERACTIVE)
        ScreenTime(app.cacheDir.resolve("west")) { date }.use { store ->
            store.enableMonitoring(true)
            store.enableSites(true)
            try { store.addSite(tuesday, "study.example", 2_500) } finally { store.enableSites(false) }
            store.enableSharing(true)
            AndroidUsage.refresh(app, store, clock = time)
            assertEquals(11_000L, store.localDay(tuesday).screenMs)
            date = monday
            AndroidUsage.refresh(app, store, clock = time.withZone(west))
            store.enableMonitoring(false)
            date = tuesday
            assertEquals(11_000L, store.localDay(monday).screenMs)
            assertEquals(8_000L, store.localDay(monday).apps.single().ms)
            val later = store.localDay(tuesday)
            assertEquals(2_500L, later.sites.single().ms)
            assertNull(later.screenMs)
            assertTrue(later.apps.isEmpty())
        }
    }

    @Test fun returningFromALongPauseInAnotherZoneImportsOnlyTwoDays() {
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        val noon = clock(12 * HOUR)
        log.enableMonitoring(true)
        visit(-7 * 24 * HOUR + 10_000, -7 * 24 * HOUR + 15_000)
        AndroidUsage.refresh(app, log, clock = clock(-7 * 24 * HOUR + 30_000))
        log.enableMonitoring(false)
        visit(-36 * HOUR, -36 * HOUR + 7_000, "test.earlier")
        visit(-10 * HOUR, -10 * HOUR + 8_000)
        visit(HOUR, HOUR + 9_000)
        log.enableMonitoring(true)
        AndroidUsage.refresh(app, log, clock = noon.withZone(west))
        assertEquals(9_000L, saved().apps.single().ms)
        assertEquals(8_000L, saved(today.minusDays(1)).apps.single().ms)
        assertTrue(saved(today.minusDays(2)).apps.isEmpty())
    }

    @Test fun unrelatedOlderSavedDaysCannotBlockTravelCorrectionsWhenAndroidHasExpiredTheirEvents() {
        checkExpiredOlderDays(ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600))
    }

    @Test fun anEmptyEastboundOverlapCannotLetExpiredReportsBlockToday() {
        checkExpiredOlderDays(ZoneOffset.ofTotalSeconds(offset.totalSeconds + 3600))
    }

    private fun checkExpiredOlderDays(zone: ZoneOffset) {
        val noon = clock(12 * HOUR)
        log.enableMonitoring(true)
        val earlier = listOf(today.minusDays(2), today.minusDays(3))
        for (day in earlier) log.addApp(day, "test.expired", "Old", 60_000)
        visit(-10 * HOUR, -10 * HOUR + 8_000)
        AndroidUsage.refresh(app, log, clock = noon)
        visit(HOUR, HOUR + 9_000)
        assertTrue(AndroidUsage.refresh(app, log, clock = noon.withZone(zone)).imported)
        assertEquals(9_000L, saved().apps.single().ms)
        for (day in earlier) assertEquals(60_000L, saved(day).apps.single().ms)
    }

    @Test fun changingYesterdayDoesNotDropTheFirstHourOfAnOlderSavedDay() {
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        val noon = clock(12 * HOUR)
        val earlier = today.minusDays(2)
        log.enableMonitoring(true)
        visit(-48 * HOUR + 10_000, -48 * HOUR + 15_000, "test.early")
        visit(-24 * HOUR + 10_000, -24 * HOUR + 18_000)
        visit(-10 * HOUR, -10 * HOUR + 9_000)
        AndroidUsage.refresh(app, log, clock = clock(-12 * HOUR))
        AndroidUsage.refresh(app, log, clock = noon)
        assertEquals(5_000L, saved(earlier).apps.single().ms)
        assertEquals(17_000L, saved(today.minusDays(1)).apps.single().ms)
        AndroidUsage.refresh(app, log, clock = noon.withZone(west))
        assertEquals(9_000L, saved(today.minusDays(1)).apps.single().ms)
        assertEquals(listOf(8_000L, 5_000L), saved(earlier).apps.map { it.ms })
    }

    @Test fun anOlderDayFromBeforeUpgradeKeepsItsOwnVisitWhenItGainsAnother() {
        val earlier = today.minusDays(2)
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        log.enableMonitoring(true)
        visit(-40 * HOUR, -40 * HOUR + 5_000)
        // A 0.9.6 report has no record of the hours previously imported.
        log.replaceApps(earlier, null, listOf(UsageItem("test.notes", "test.notes", 5_000)))
        visit(-24 * HOUR + 10_000, -24 * HOUR + 18_000)
        AndroidUsage.refresh(app, log, clock = clock(12 * HOUR))
        AndroidUsage.refresh(app, log, clock = clock(12 * HOUR, west))
        assertEquals(13_000L, saved(earlier).apps.single().ms)
        assertTrue(saved(today.minusDays(1)).apps.isEmpty())
        AndroidUsage.refresh(app, log, clock = clock(12 * HOUR))
        assertEquals(5_000L, saved(earlier).apps.single().ms)
        assertEquals(8_000L, saved(today.minusDays(1)).apps.single().ms)
    }

    @Test fun anOldReportCanBecomeYesterdayWhenMovingWestAcrossMidnightAfterUpgrade() {
        val earlier = today.minusDays(2)
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        log.enableMonitoring(true)
        visit(-48 * HOUR + 10_000, -48 * HOUR + 15_000)
        log.replaceApps(earlier, null, listOf(UsageItem("test.notes", "test.notes", 5_000)))
        visit(-24 * HOUR + 10_000, -24 * HOUR + 18_000)
        AndroidUsage.refresh(app, log, clock = clock(30 * MINUTE))
        AndroidUsage.refresh(app, log, clock = clock(30 * MINUTE, west))
        assertEquals(5_000L, saved(earlier.minusDays(1)).apps.singleOrNull()?.ms)
        assertEquals(8_000L, saved(earlier).apps.single().ms)
        assertTrue(saved(today.minusDays(1)).apps.isEmpty())
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun aFailedFirstBackfillDoesNotLetAnEqualIncomingVisitOverwriteYesterday() {
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        val yesterday = today.minusDays(1)
        log.enableMonitoring(true)
        visit(-24 * HOUR + 10_000, -24 * HOUR + 18_000)
        log.replaceApps(yesterday, null, listOf(UsageItem("test.notes", "test.notes", 8_000)))
        visit(10_000, 18_000)
        controlledHistory.onQuery = { end -> check(end != midnight) }
        val failed = AndroidUsage.refresh(app, log, clock = clock(12 * HOUR))
        assertEquals(AndroidUsage.Import.FAILED, failed.yesterday)
        controlledHistory.onQuery = {}
        AndroidUsage.refresh(app, log, clock = clock(12 * HOUR, west))
        assertEquals(8_000L, saved(yesterday.minusDays(1)).apps.singleOrNull()?.ms)
        assertEquals(8_000L, saved(yesterday).apps.single().ms)
        assertTrue(saved().apps.isEmpty())
    }

    @Test fun anUnverifiableOldReportCannotBeOverwrittenOrExpandedAfterUpgrade() {
        val earlier = today.minusDays(2)
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        log.enableMonitoring(true)
        log.replaceApps(earlier, null, listOf(UsageItem("test.notes", "test.notes", 5_000)))
        visit(-33 * HOUR, -33 * HOUR + 7_000, "test.private")
        visit(-24 * HOUR + 10_000, -24 * HOUR + 18_000)
        AndroidUsage.refresh(app, log, clock = clock(12 * HOUR))
        val result = AndroidUsage.refresh(app, log, clock = clock(12 * HOUR, west))
        assertEquals(AndroidUsage.Import.INCOMPLETE, result.yesterday)
        assertEquals(listOf(UsageItem("test.notes", "test.notes", 5_000)), saved(earlier).apps)
        assertEquals(8_000L, saved(today.minusDays(1)).apps.single().ms)
    }

    @Test fun aPreUpgradeVisitThatEntersYesterdayToTheEastRetiresItsOldCopy() {
        val earlier = today.minusDays(2)
        val east = ZoneOffset.ofTotalSeconds(offset.totalSeconds + 3600)
        log.enableMonitoring(true)
        visit(-25 * HOUR + 10_000, -25 * HOUR + 15_000)
        log.replaceApps(earlier, null, listOf(UsageItem("test.notes", "test.notes", 5_000)))
        visit(-12 * HOUR, -12 * HOUR + 8_000)
        AndroidUsage.refresh(app, log, clock = clock(12 * HOUR))
        AndroidUsage.refresh(app, log, clock = clock(12 * HOUR, east))
        assertEquals(13_000L, saved(today.minusDays(1)).apps.single().ms)
        assertTrue(saved(earlier).apps.isEmpty())
    }

    @Test fun aSecondWestwardMoveKeepsTheOriginalLowerBoundEvenForOneApp() {
        val noon = clock(12 * HOUR)
        val earlier = today.minusDays(2)
        log.enableMonitoring(true)
        visit(-48 * HOUR + 10_000, -48 * HOUR + 15_000)
        visit(-24 * HOUR + 10_000, -24 * HOUR + 18_000)
        visit(-23 * HOUR + 10_000, -23 * HOUR + 17_000)
        visit(-10 * HOUR, -10 * HOUR + 9_000)
        AndroidUsage.refresh(app, log, clock = clock(-12 * HOUR))
        AndroidUsage.refresh(app, log, clock = noon)
        AndroidUsage.refresh(app, log, clock = noon.withZone(ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)))
        assertEquals(13_000L, saved(earlier).apps.single().ms)
        assertEquals(16_000L, saved(today.minusDays(1)).apps.single().ms)
        AndroidUsage.reset(app)
        AndroidUsage.refresh(app, log, clock = noon.withZone(ZoneOffset.ofTotalSeconds(offset.totalSeconds - 7200)))
        assertEquals(20_000L, saved(earlier).apps.single().ms)
        assertEquals(9_000L, saved(today.minusDays(1)).apps.single().ms)
    }

    @Test fun returningFromTheEastDoesNotDuplicateAVisitFromAnUnchangedDay() {
        val noon = clock(12 * HOUR)
        val east = ZoneOffset.ofTotalSeconds(offset.totalSeconds + 3600)
        log.enableMonitoring(true)
        visit(-49 * HOUR + 10_000, -49 * HOUR + 15_000, "test.a")
        visit(-36 * HOUR, -36 * HOUR + 4_000, "test.b")
        visit(-25 * HOUR + 10_000, -25 * HOUR + 18_000, "test.c")
        visit(-12 * HOUR, -12 * HOUR + 9_000, "test.d")
        for (elapsed in listOf(-36 * HOUR, -12 * HOUR, 12 * HOUR))
            AndroidUsage.refresh(app, log, clock = clock(elapsed))
        AndroidUsage.refresh(app, log, clock = noon.withZone(east))
        assertEquals(listOf("test.b"), saved(today.minusDays(2)).apps.map { it.id })
        AndroidUsage.refresh(app, log, clock = noon)
        assertEquals(listOf("test.a"), saved(today.minusDays(3)).apps.map { it.id })
        assertEquals(listOf("test.c", "test.b"), saved(today.minusDays(2)).apps.map { it.id })
        assertEquals(listOf("test.d"), saved(today.minusDays(1)).apps.map { it.id })
    }

    @Test fun changingZonesAfterTwoDaysPausedCannotSavePrivateVisitsBeforeYesterday() {
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        log.enableMonitoring(true)
        visit(-40 * HOUR, -40 * HOUR + 5_000)
        AndroidUsage.refresh(app, log, clock = clock(-36 * HOUR))
        log.enableMonitoring(false)
        visit(-33 * HOUR, -33 * HOUR + 7_000, "test.private")
        visit(-24 * HOUR + 10_000, -24 * HOUR + 18_000, "test.private")
        visit(-10 * HOUR, -10 * HOUR + 8_000)
        visit(HOUR, HOUR + 9_000)
        log.enableMonitoring(true)
        AndroidUsage.refresh(app, log, clock = clock(12 * HOUR, west))
        assertEquals(listOf(UsageItem("test.notes", "test.notes", 5_000)), saved(today.minusDays(2)).apps)
        assertEquals(8_000L, saved(today.minusDays(1)).apps.single().ms)
        assertEquals(9_000L, saved().apps.single().ms)
    }

    @Test fun aTwoDayGapCanStillOverlapYesterdayToTheEast() {
        val east = ZoneOffset.ofTotalSeconds(offset.totalSeconds + 3600)
        log.enableMonitoring(true)
        visit(-25 * HOUR + 10_000, -25 * HOUR + 18_000)
        AndroidUsage.refresh(app, log, clock = clock(-24 * HOUR - MINUTE))
        assertEquals(8_000L, saved(today.minusDays(2)).apps.single().ms)
        log.enableMonitoring(false)
        log.enableMonitoring(true)
        AndroidUsage.refresh(app, log, clock = clock(12 * HOUR, east))
        assertTrue(saved(today.minusDays(2)).apps.isEmpty())
        assertEquals(8_000L, saved(today.minusDays(1)).apps.single().ms)
    }

    @Test fun addingAVisitToAPartiallySavedDayKeepsTheGapPrivateAcrossRestart() {
        val dir = app.cacheDir.resolve("partial-day")
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        visit(-40 * HOUR, -40 * HOUR + 5_000)
        ScreenTime(dir) { today }.use { store ->
            store.enableMonitoring(true)
            AndroidUsage.refresh(app, store, clock = clock(-36 * HOUR))
            store.enableMonitoring(false)
            visit(-33 * HOUR, -33 * HOUR + 7_000, "test.private")
            visit(-24 * HOUR + 10_000, -24 * HOUR + 18_000)
            store.enableMonitoring(true)
            AndroidUsage.refresh(app, store, clock = clock(12 * HOUR))
        }
        ScreenTime(dir) { today }.use { store ->
            AndroidUsage.refresh(app, store, clock = clock(12 * HOUR, west))
            assertEquals(listOf(UsageItem("test.notes", "test.notes", 13_000)),
                store.localDay(today.minusDays(2)).apps)
            assertTrue(store.localDay(today.minusDays(1)).apps.isEmpty())
            AndroidUsage.refresh(app, store, clock = clock(12 * HOUR))
            assertEquals(listOf(UsageItem("test.notes", "test.notes", 5_000)),
                store.localDay(today.minusDays(2)).apps)
            assertEquals(8_000L, store.localDay(today.minusDays(1)).apps.single().ms)
        }
    }

    @Test fun aRoundTripWithAppOnlyEventsKeepsOneCopyOfTheOnlyVisit() {
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        val noon = clock(12 * HOUR)
        log.enableMonitoring(true)
        visit(-24 * HOUR + 10_000, -24 * HOUR + 18_000)
        AndroidUsage.refresh(app, log, clock = noon)
        AndroidUsage.refresh(app, log, clock = noon.withZone(west))
        assertEquals(8_000L, saved(today.minusDays(2)).apps.single().ms)
        assertTrue(saved(today.minusDays(1)).apps.isEmpty())
        AndroidUsage.refresh(app, log, clock = noon)
        assertEquals(8_000L, saved(today.minusDays(1)).apps.single().ms)
        assertTrue(saved(today.minusDays(2)).apps.isEmpty())
    }

    @Test fun travelRetriesAfterInterruptionBetweenDayWritesWithoutDuplicatingTheVisit() {
        val east = ZoneOffset.ofTotalSeconds(offset.totalSeconds + 3600)
        val now = clock(3_000)
        val yesterday = today.minusDays(1)
        event(-26 * HOUR, Event.SCREEN_NON_INTERACTIVE)
        event(-30_000, Event.SCREEN_INTERACTIVE)
        visit(-28_000, -20_000)
        event(-19_000, Event.SCREEN_NON_INTERACTIVE)
        val dir = app.cacheDir.resolve("move-east")
        ScreenTime(dir) { today }.use { store ->
            store.enableMonitoring(true)
            AndroidUsage.refresh(app, store, clock = now)
            // Block the second write after staging today's destination.
            val blocked = dir.resolve("screen-time/day.$yesterday.next")
            check(blocked.mkdir())
            blocked.resolve("occupied").writeText("fixture")
            val failed = AndroidUsage.refresh(app, store, clock = now.withZone(east))
            assertEquals(AndroidUsage.Import.FAILED, failed.yesterday)
            assertEquals(11_000L, store.localDay(yesterday).screenMs)
            assertTrue(store.localDay(today).apps.isEmpty())
            assertEquals(offset, store.appDayBoundary?.offset)
            assertFalse(dir.resolve("screen-time/day.$today.next").exists())
            check(blocked.deleteRecursively())
        }
        ScreenTime(dir) { today }.use { store ->
            AndroidUsage.refresh(app, store, clock = now.withZone(east))
            assertEquals(0L, store.localDay(yesterday).screenMs)
            assertEquals(11_000L, store.localDay(today).screenMs)
            assertEquals(8_000L, store.localDay(today).apps.single().ms)
            assertEquals(east, store.appDayBoundary?.offset)
        }
    }

    @Test fun aNewEarlierDestinationSurvivesInterruptionBeforeTheSourceIsRemoved() {
        val west = ZoneOffset.ofTotalSeconds(offset.totalSeconds - 3600)
        val earlier = today.minusDays(2)
        val yesterday = today.minusDays(1)
        val dir = app.cacheDir.resolve("move-west")
        visit(-36 * HOUR, -36 * HOUR + 4_000, "test.private")
        visit(-24 * HOUR + 10_000, -24 * HOUR + 18_000)
        ScreenTime(dir) { today }.use { store ->
            store.enableMonitoring(true)
            AndroidUsage.refresh(app, store, clock = clock(12 * HOUR))
            // Stop after staging the destination, before committing either day.
            val draft = app.cacheDir.resolve("uncommitted")
            ScreenTime(draft) { today }.use {
                it.enableMonitoring(true)
                it.replaceApps(earlier, null, store.localDay(yesterday).apps)
            }
            draft.resolve("screen-time/day.$earlier").copyTo(dir.resolve("screen-time/day.$earlier.next"))
        }
        ScreenTime(dir) { today }.use { store ->
            assertTrue(store.localDay(earlier).apps.isEmpty())
            assertEquals(8_000L, store.localDay(yesterday).apps.single().ms)
            AndroidUsage.refresh(app, store, clock = clock(12 * HOUR, west))
            assertEquals(listOf(UsageItem("test.notes", "test.notes", 8_000)), store.localDay(earlier).apps)
            assertTrue(store.localDay(yesterday).apps.isEmpty())
            assertEquals(west, store.appDayBoundary?.offset)
        }
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun autumnClockChangeAtHomeDoesNotRepeatedlyRescanOlderDates() {
        val zone = ZoneId.of("America/New_York")
        val monday = LocalDate.of(2024, 11, 4)
        val start = monday.atStartOfDay(zone).toInstant().toEpochMilli()
        val time = Clock.fixed(Instant.ofEpochMilli(start + HOUR), zone)
        visit(start - midnight + 100, start - midnight + 400)
        ScreenTime(app.cacheDir.resolve("autumn")) { monday }.use { store ->
            store.enableMonitoring(true)
            store.addApp(monday.minusDays(2), "test.notes", "Notes", 500)
            assertTrue(AndroidUsage.refresh(app, store, clock = time).imported)
            val queried = mutableListOf<Long>()
            controlledHistory.onQuery = { end -> queried.add(end) }
            assertTrue(AndroidUsage.refresh(app, store, clock = time).imported)
            assertEquals(listOf(time.millis(), start), queried)
        }
    }

    @Test fun zonesCanAgreeAtTodaysMidnightButChangeWhichVisitsBelongToYesterday() {
        val fixed = ZoneOffset.ofHours(-5)
        val eastern = ZoneId.of("America/New_York")
        val monday = LocalDate.of(2024, 11, 4)
        val sunday = monday.minusDays(1)
        val saturday = monday.minusDays(2)
        val start = monday.atStartOfDay().toInstant(fixed).toEpochMilli()
        val noon = Clock.fixed(Instant.ofEpochMilli(start + 12 * HOUR), fixed)
        val first = start - midnight - 25 * HOUR + 10 * MINUTE
        val second = start - midnight - 12 * HOUR + 10 * MINUTE
        visit(first, first + 5_000)
        visit(second, second + 8_000)
        ScreenTime(app.cacheDir.resolve("autumn-trip")) { monday }.use { store ->
            store.enableMonitoring(true)
            AndroidUsage.refresh(app, store, clock = Clock.offset(noon, java.time.Duration.ofHours(-22)))
            AndroidUsage.refresh(app, store, clock = noon)
            assertEquals(5_000L, store.localDay(saturday).apps.single().ms)
            assertEquals(8_000L, store.localDay(sunday).apps.single().ms)
            AndroidUsage.refresh(app, store, clock = noon.withZone(eastern))
            assertEquals(13_000L, store.localDay(sunday).apps.single().ms)
            assertTrue(store.localDay(saturday).apps.isEmpty())
            AndroidUsage.refresh(app, store, clock = noon)
            assertEquals(5_000L, store.localDay(saturday).apps.single().ms)
            assertEquals(8_000L, store.localDay(sunday).apps.single().ms)
        }
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun aFailedTravelCorrectionIsRetriedBeforeForgettingTheOldBoundary() {
        val nextZone = ZoneOffset.ofTotalSeconds(offset.totalSeconds + 3600)
        val time = clock(3_000)
        event(-26 * HOUR, Event.SCREEN_NON_INTERACTIVE)
        event(-30_000, Event.SCREEN_INTERACTIVE)
        visit(-28_000, -20_000)
        event(-19_000, Event.SCREEN_NON_INTERACTIVE)
        log.enableMonitoring(true)
        AndroidUsage.refresh(app, log, clock = time)
        controlledHistory.onQuery = { end -> check(end != midnight - HOUR) }
        val failed = AndroidUsage.refresh(app, log, clock = time.withZone(nextZone))
        assertEquals(AndroidUsage.Import.FAILED, failed.yesterday)
        assertEquals(offset, log.appDayBoundary?.offset)
        controlledHistory.onQuery = {}
        val retry = AndroidUsage.refresh(app, log, clock = time.withZone(nextZone))
        assertEquals(AndroidUsage.Import.SAVED, retry.yesterday)
        assertEquals(nextZone, log.appDayBoundary?.offset)
        assertEquals(0L, saved(today.minusDays(1)).screenMs)
        assertEquals(8_000L, saved().apps.single().ms)
        log.clear()
        assertNull(log.appDayBoundary)
        assertTrue(log.appCoverage.isEmpty())
    }

    @Test fun pollingANewStoreCannotReuseAnotherStoresImportResult() {
        visit(10, 20)
        log.enableMonitoring(true)
        assertTrue(AndroidUsage.refresh(app, log, clock = clock(30)).imported)
        ScreenTime(app.cacheDir.resolve("another")).use { another ->
            another.enableMonitoring(true)
            assertTrue(AndroidUsage.refresh(app, another, passive = true, clock = clock(40)).imported)
            assertEquals(10L, another.localDay(today).apps.singleOrNull()?.ms)
        }
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun revocationDuringAQueryPreventsBothPreviewAndSaving() {
        visit(10, 20)
        controlledHistory.onQuery = { usageAccess(AppOpsManager.MODE_IGNORED) }
        assertThrows(IllegalStateException::class.java) { preview() }
        usageAccess(AppOpsManager.MODE_ALLOWED)
        log.enableMonitoring(true)
        val status = AndroidUsage.refresh(app, log)
        assertFalse(status.imported)
        assertTrue(saved().apps.isEmpty())
        assertFalse(status.allowed)
    }

    private fun runJob() {
        val controller = Robolectric.buildService(UsageJobService::class.java).create()
        val service = controller.get()
        try {
            assertTrue(service.onStartJob(Shadow.newInstanceOf(JobParameters::class.java)))
            runBlocking(AndroidUsage.dispatcher) {} // Drain the serialized import before jobFinished on Main.
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(shadowOf(service).isJobFinished)
        } finally { controller.destroy() }
    }

    @Test fun aJobHonorsMonitoringAndUsageAccessAndImportsBothDaysWhenAllowed() {
        visit(-60, -20)
        visit(10, 30)
        runJob()
        assertTrue(saved().apps.isEmpty())
        log.enableMonitoring(true)
        usageAccess(AppOpsManager.MODE_IGNORED)
        assertThrows(IllegalStateException::class.java) { preview() }
        runJob()
        assertTrue(saved().apps.isEmpty())
        assertTrue(saved(today.minusDays(1)).apps.isEmpty())
        usageAccess(AppOpsManager.MODE_ALLOWED)
        runJob()
        assertEquals(20L, saved().apps.single().ms)
        assertEquals(40L, saved(today.minusDays(1)).apps.single().ms)
    }

    @Implements(UsageStatsManager::class)
    class ControlledHistory : ShadowUsageStatsManager() {
        var onQuery: (Long) -> Unit = {}
        @Implementation override fun queryEvents(begin: Long, end: Long): UsageEvents {
            onQuery(end)
            return super.queryEvents(begin, end)
        }
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun aFailedReadTodayPreservesTheSavedDayAndStillBackfillsYesterday() {
        log.enableMonitoring(true)
        log.replaceApps(today, 100, listOf(UsageItem("test.notes", "Notes", 40)))
        val before = saved()
        visit(-300, -250)
        controlledHistory.onQuery = { end -> check(end <= midnight) { "History temporarily unavailable" } }
        val status = AndroidUsage.refresh(app, log)
        assertTrue(status.allowed)
        assertFalse(status.imported)
        assertEquals(before, saved())
        assertEquals(50L, saved(today.minusDays(1)).apps.single().ms)
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun aJobRetriesFailedBackfillEvenAfterASuccessfulImportToday() {
        val yesterday = today.minusDays(1)
        visit(-60, -20)
        visit(10, 30)
        log.enableMonitoring(true)
        var failed = false
        controlledHistory.onQuery = { end ->
            if (end == midnight) {
                failed = true
                error("History temporarily unavailable")
            }
        }
        assertTrue(AndroidUsage.refresh(app, log).imported)
        assertTrue(failed)
        assertEquals(20L, saved().apps.single().ms)
        assertTrue(saved(yesterday).apps.isEmpty())
        controlledHistory.onQuery = {}
        assertEquals(40L, preview(yesterday).apps.single().ms)
        runJob()
        assertEquals(40L, saved(yesterday).apps.singleOrNull()?.ms)
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun stoppingAJobDuringAQueryPreventsBothWrites() {
        log.enableMonitoring(true)
        visit(-60, -20)
        visit(10, 30)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        controlledHistory.onQuery = {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        val controller = Robolectric.buildService(UsageJobService::class.java).create()
        val service = controller.get()
        val params = Shadow.newInstanceOf(JobParameters::class.java)
        try {
            assertTrue(service.onStartJob(params))
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            service.onStopJob(params)
        } finally {
            release.countDown()
            runBlocking(AndroidUsage.dispatcher) {}
            shadowOf(Looper.getMainLooper()).idle()
            controller.destroy()
        }
        assertFalse(shadowOf(service).isJobFinished)
        assertTrue(saved().apps.isEmpty())
        assertTrue(saved(today.minusDays(1)).apps.isEmpty())
    }
}
