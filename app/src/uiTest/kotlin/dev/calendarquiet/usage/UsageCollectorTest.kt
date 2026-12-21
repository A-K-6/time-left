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
