package dev.calendarquiet

import android.app.AppOpsManager
import android.app.job.JobScheduler
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.pm.PackageInfo
import android.os.Process
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import dev.calendarquiet.core.ScreenTime
import dev.calendarquiet.core.UsageItem
import dev.calendarquiet.timer.TimerCoordinator
import dev.calendarquiet.usage.ChromePackageManager
import dev.calendarquiet.usage.UsageCollectorTest.ControlledHistory
import dev.calendarquiet.usage.UsageJobService
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowUsageStatsManager
import org.robolectric.util.ReflectionHelpers
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

/** Only synthetic events, app-ops and files in Robolectric's temporary application. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w392dp-h832dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenReviewTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.quietApp
    private val log get() = app.timers.nearby.screenTime
    private val today get() = LocalDate.now()

    private fun find(text: String): SemanticsNodeInteraction {
        ui.waitUntil(5_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNodeWithText(text)
    }

    private fun open() {
        find("Progress").performClick()
        ui.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToIndex(0)
        if (ui.onAllNodesWithText("Review").fetchSemanticsNodes().isEmpty())
            ui.onNode(hasScrollToIndexAction()).performScrollToIndex(2)
        find("Review").performScrollTo().performClick()
        find("Manage")
    }

    private fun save() {
        log.enableMonitoring(true)
        log.replaceApps(today, 75_000, listOf(UsageItem("demo.browser", "Browser", 64_000),
            UsageItem("demo.notes", "Notebook", 18_000)))
        log.enableMonitoring(false)
    }

    private fun allowAccess(enabled: Boolean) {
        shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(), app.packageName, if (enabled) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_IGNORED)
    }

    private fun seedYesterday() {
        val start = today.minusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val stats = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        fun event(at: Long, type: Int) = stats.addEvent(ShadowUsageStatsManager.EventBuilder.buildEvent()
            .setTimeStamp(start + at).setEventType(type).setPackage("test.reader").setClass("Reader").build())
        allowAccess(true)
        event(1000, Event.SCREEN_INTERACTIVE)
        event(2000, Event.ACTIVITY_RESUMED)
        event(9000, Event.ACTIVITY_PAUSED)
        event(12000, Event.SCREEN_NON_INTERACTIVE)
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun yesterdayShowsTheReadFailureUntilARefreshRecoversTheMissingReport() {
        seedYesterday()
        val midnight = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val stats = shadowOf(app.getSystemService(UsageStatsManager::class.java)) as ControlledHistory
        stats.onQuery = { end -> check(end != midnight) { "Unavailable" } }
        log.enableMonitoring(true)
        open()
        ui.onNodeWithContentDescription("Previous day").performClick()
        find("Couldn’t read Android history for this day. Try Refresh.").assertExists()
        stats.onQuery = {}
        find("Refresh").performScrollTo().performClick()
        find("test.reader").assertExists()
        find("7 s").assertExists()
        ui.onNodeWithText("Couldn’t read Android history for this day. Try Refresh.").assertDoesNotExist()
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun markingOrOpeningASavedDayDoesNotRescanSystemHistory() {
        seedYesterday()
        val queries = AtomicInteger()
        val stats = shadowOf(app.getSystemService(UsageStatsManager::class.java)) as ControlledHistory
        stats.onQuery = { queries.incrementAndGet() }
        log.enableMonitoring(true)
        open()
        val reads = queries.get()
        assertTrue(reads > 0)
        ui.onNodeWithContentDescription("Previous day").performClick()
        find("test.reader").performScrollTo().performClick()
        find("Distracting apps · 7 s").assertExists()
        assertEquals(reads, queries.get())
        find("Refresh").performScrollTo().performClick()
        ui.waitUntil(5_000) { queries.get() > reads }
    }

    @Test fun usageAccessGrantedInAnotherWindowEnablesSavingWithoutLeavingManage() {
        allowAccess(false)
        open()
        find("Manage").performScrollTo().performClick()
        find("Save app and screen time").assertIsNotEnabled()
        allowAccess(true)
        ui.mainClock.advanceTimeBy(11_000)
        ui.waitUntil(5_000) {
            ui.onAllNodes(hasText("Save app and screen time") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse(log.monitoring)
        allowAccess(false)
        ui.mainClock.advanceTimeBy(11_000)
        ui.waitUntil(5_000) {
            ui.onAllNodes(hasText("Save app and screen time") and isNotEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun revokingAccessWhileYesterdayIsOpenRemovesANonSavedPreview() {
        seedYesterday()
        open()
        ui.onNodeWithContentDescription("Previous day").performClick()
        find("Preview Android history").performScrollTo().performClick()
        find("test.reader").assertExists()
        allowAccess(false)
        ui.mainClock.advanceTimeBy(11_000)
        find("Open Usage Access").assertExists()
        ui.onNodeWithText("test.reader").assertDoesNotExist()
        assertTrue(log.reports(today.minusDays(1)).single().apps.isEmpty())
    }

    @Test fun todayFollowsTheNewCivilDateAcrossRecreationButAChosenDayStaysPinned() {
        val old = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Honolulu"))
            save()
            open()
            find("Notebook")
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
            ui.activityRule.scenario.recreate()
            find("No saved report for this day.").assertExists()
            ui.onNodeWithText("Notebook").assertDoesNotExist()
            ui.onNodeWithContentDescription("Previous day").performClick()
            find("Notebook")
            ui.activityRule.scenario.recreate()
            find("Notebook").assertExists()
        } finally { TimeZone.setDefault(old) }
    }

    @Test fun shortRowsMarksAndMeasuredZeroAreVisibleWithoutChangingFocusHistory() {
        val history = app.timers.state.value.focusFinishedAt
        save()
        open()
        find("Notebook").performScrollTo().performClick()
        ui.waitUntil(5_000) { log.isMarked("demo.notes", false) }
        find("Distracting apps · 18 s").performScrollTo().assertIsDisplayed()
        find("1 min 15 s").assertExists()
        find("Notebook").assertIsOn().performClick()
        find("Distracting apps · 0 s").assertExists()
        ui.onNodeWithContentDescription("Previous day").performClick()
        find("No saved report for this day.").assertExists()
        ui.onNodeWithText("Notebook").assertDoesNotExist()
        ui.onNodeWithContentDescription("Next day").performClick()
        find("Notebook").assertIsOff()
        assertEquals(history, app.timers.state.value.focusFinishedAt)
    }

    private fun reopen() {
        ui.waitForIdle()
        val context = app
        context.timers.nearby.close()
        ReflectionHelpers.setField(context, "timers\$delegate", lazy { TimerCoordinator(context) })
        ui.activityRule.scenario.recreate()
        ui.waitForIdle()
    }

    @Test fun aLinkedDeviceShowsItsOwnDatesReplacementsAndReadErrorsWithoutFallingBackToLocal() {
        val id = "A".repeat(43)
        val date = today.plusDays(1)
        val dir = app.noBackupFilesDir
        val peer = dir.resolve("screen-time/peer.$id")
        val source = app.cacheDir.resolve("sender")
        val sender = ScreenTime(source) { date }.apply { enableMonitoring(true) }
        fun deliver(ms: Long) {
            sender.replaceApps(date, 34_000, listOf(UsageItem("demo.reader", "Reading", ms)))
            val day = source.resolve("screen-time/day.$date").readBytes()
            DataOutputStream(peer.outputStream()).use {
                it.writeUTF("Tablet")
                it.writeByte(1)
                it.writeInt(day.size)
                it.write(day)
            }
        }
        save()
        log.enableSharing(true)
        dir.resolve("nearby.properties").writeText("peer.$id=Tablet\n")
        deliver(14_000)
        reopen()
        open()
        find("Tablet · AAAAAA").performScrollTo().performClick()
        find("No shared report for this day.")
        ui.onNodeWithText("Notebook").assertDoesNotExist()
        ui.onNodeWithText("Latest report ·", substring = true).performScrollTo().performClick()
        find("Reading").performScrollTo().performClick()
        find("Distracting apps · 14 s")
        assertFalse(sender.isMarked("demo.reader", false))
        peer.writeBytes(byteArrayOf(1))
        ui.mainClock.advanceTimeBy(11_000)
        find("Couldn’t read this shared report. Reconnect the device.")
        ui.onNodeWithText("Reading").assertDoesNotExist()
        deliver(8_000)
        ui.mainClock.advanceTimeBy(11_000)
        find("Distracting apps · 8 s")
        find("Hide").performScrollTo().performClick()
        find("Review").performScrollTo().performClick()
        find("Distracting apps · 8 s")
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        find("Distracting apps · 8 s")
        assertTrue(peer.delete())
        ui.mainClock.advanceTimeBy(11_000)
        find("This shared report is no longer available. Choose another device.")
        find("This device").performScrollTo().performClick()
        find("Notebook").assertIsOff()
    }

    @Test fun unavailableMarksCannotBeMisreportedAsZero() {
        save()
        log.mark("demo.notes", false, true)
        app.noBackupFilesDir.resolve("screen-time/controls.properties").writeText("bad=\\uXC09")
        reopen()
        assertFalse(log.settingsAvailable)
        open()
        find("1 min 15 s").assertExists()
        find("Notebook").assertIsNotEnabled()
        ui.onNodeWithText("Distracting apps · 0 s").assertDoesNotExist()
        find("Distracting apps · —").assertExists()
    }

    @Test fun aRankChangeKeepsTheAccessibilityNodeWithTheSameApp() {
        save()
        log.enableSharing(true)
        open()
        val id = find("Notebook").performScrollTo().fetchSemanticsNode().id
        log.enableMonitoring(true)
        log.replaceApps(today, 100_000, listOf(UsageItem("demo.browser", "Browser", 64_000),
            UsageItem("demo.notes", "Notebook", 81_000)))
        log.enableMonitoring(false)
        ui.mainClock.advanceTimeBy(11_000)
        find("1 min 21 s")
        assertEquals(id, find("Notebook").fetchSemanticsNode().id)
    }

    @Test fun unavailableDayStillAllowsRecoveryAndDeletion() {
        save()
        val file = app.noBackupFilesDir.resolve("screen-time/day.$today")
        file.writeBytes(byteArrayOf(1))
        open()
        find("Couldn’t read this saved day.").assertExists()
        find("Manage").performScrollTo().performClick()
        find("Delete screen time data").performScrollTo().performClick()
        find("Delete").performClick()
        ui.waitUntil(5_000) { !file.exists() }
        assertFalse(log.monitoring)
        assertFalse(log.sharing)
    }

    @Test fun aPartialDeletionStillStopsTheImporterAndLetsTheUserRetry() {
        val scheduler = app.getSystemService(JobScheduler::class.java)
        fun pending() = scheduler.allPendingJobs.any { it.service.className == UsageJobService::class.java.name }
        seedYesterday()
        log.enableMonitoring(true)
        open()
        assertTrue(pending())
        val blocked = app.noBackupFilesDir.resolve("screen-time/day.${today.minusDays(2)}")
        val child = blocked.resolve("occupied")
        assertTrue(blocked.mkdir())
        child.writeText("fixture")
        find("Manage").performScrollTo().performClick()
        fun delete() {
            find("Delete screen time data").performScrollTo().performClick()
            find("Delete").performClick()
        }
        delete()
        ui.waitUntil(5_000) {
            ui.onAllNodesWithText("Couldn’t save your change. Try again.").fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse(log.monitoring)
        assertFalse("A stopped collector left a periodic job scheduled", pending())
        assertTrue(child.delete())
        delete()
        ui.waitUntil(5_000) { !blocked.exists() }
        assertTrue(log.localDay(today.minusDays(1)).apps.isEmpty())
    }

    private fun installChrome(version: String = "133.0.6943.137") {
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = "com.android.chrome"
            versionName = version
        })
    }

    @Test fun anUnverifiedChromePackageDoesNotOfferAccess() {
        installChrome()
        open()
        find("Sites").performScrollTo().performClick()
        find("Chrome time is unavailable on this device.").assertExists()
        ui.onNodeWithText("Set up Chrome time").assertDoesNotExist()
        find("Open Chrome usage").assertExists()
        assertNull(log.siteTimingSession)
    }

    @Test @Config(shadows = [ChromePackageManager::class])
    fun anUnreviewedChromeReleaseCannotStartRecording() {
        installChrome("161.0.0.1")
        open()
        find("Sites").performScrollTo().performClick()
        find("Chrome time is unavailable on this device.").assertExists()
        ui.onNodeWithText("Set up Chrome time").assertDoesNotExist()
        assertNull(log.siteTimingSession)
    }

    @Test @Config(shadows = [ChromePackageManager::class])
    fun sitesAreReachableBeforeAnyRecordingAndSetupNeedsSeparateConsent() {
        installChrome()
        allowAccess(false)
        open()
        find("Sites").performScrollTo().performClick()
        find("Set up Chrome time").performScrollTo().performClick()
        find("Use Accessibility for Chrome?").assertExists()
        for (detail in listOf("background", "domain totals", "30 days", "Incognito", "in Manage",
            "regular tab", "Edit shortcut", "Share this page", "your language")) {
            ui.onNodeWithText(detail, substring = true).assertExists()
        }
        ui.onNodeWithText("English", substring = true).assertDoesNotExist()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        find("Cancel").performClick()
        assertNull(log.siteTimingSession)
        assertNull(log.browserProfile)
        assertFalse(log.sitesEnabled || log.sharing || log.monitoring)
    }

    @Test @Config(shadows = [ChromePackageManager::class])
    fun agreeingFromManageOpensAndroidAndStoppingInvalidatesTheSession() {
        installChrome()
        open()
        find("Manage").performScrollTo().performClick()
        find("Set up Chrome time").performScrollTo().performClick()
        assertNull(log.siteTimingSession)
        find("Agree and open Settings").assertIsDisplayed().performClick()
        ui.waitUntil(5_000) { shadowOf(ui.activity).peekNextStartedActivity() != null }
        assertEquals(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS,
            shadowOf(ui.activity).nextStartedActivity.action)
        assertNotNull(log.siteTimingSession)
        assertFalse(log.sitesEnabled || log.sharing || log.monitoring)
        find("Stop Chrome time").performScrollTo().performClick()
        ui.waitUntil(5_000) { log.siteTimingSession == null }
        assertFalse(log.hasTimedSites())
    }

    private fun saveChrome() {
        log.enableSiteTiming(true)
        log.addTimedSite(log.siteTimingSession!!, today, "demo.example", 12_500)
        log.enableSiteTiming(false)
    }

    @Test fun localChromeOnlyDayCanBeMarkedWithoutUsageAccessOrAppTime() {
        allowAccess(false)
        saveChrome()
        open()
        find("Sites").performScrollTo().performClick()
        find("Time on sites").assertExists()
        ui.onNodeWithText("Open Usage Access").assertDoesNotExist()
        ui.onNodeWithText("Unavailable").assertDoesNotExist()
        find("demo.example").performScrollTo().performClick()
        find("Distracting sites · 12 s").assertExists()
        assertTrue(log.isMarked("demo.example", true))
        assertNull(log.localDay(today).screenMs)
        assertFalse(log.sitesEnabled || log.sharing || log.monitoring)
    }

    @Test @Config(shadows = [ChromePackageManager::class], qualifiers = "w320dp-h600dp-port-night-mdpi")
    fun largeTextCanReachDisclosureAndKeepFirefoxWithoutConsenting() {
        RuntimeEnvironment.setFontScale(1.7f)
        ui.activityRule.scenario.recreate()
        installChrome("159.0.8154.112")
        open()
        find("Sites").performScrollTo().performClick()
        find("Set up Chrome time").performScrollTo().performClick()
        find("Agree and open Settings").assertIsDisplayed()
        find("Cancel").assertIsDisplayed().performClick()
        assertNull(log.siteTimingSession)
        find("Manage").performScrollTo().performClick()
        find("Optional Firefox extension").performScrollTo().performClick()
        find("Save sites from Firefox").performScrollTo().assertIsEnabled()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun twoSourcesStaySeparateAndDeletingChromeLeavesFirefoxAndApps() {
        save()
        log.enableSites(true)
        log.addSite(today, "other.example", 44_000)
        log.enableSites(false)
        saveChrome()
        log.mark("other.example", true, true)
        open()
        find("Sites").performScrollTo().performClick()
        find("Chrome").performScrollTo().performClick()
        find("demo.example").assertExists()
        ui.onNodeWithText("other.example").assertDoesNotExist()
        find("Firefox").performScrollTo().performClick()
        find("other.example").assertIsOn()
        ui.onNodeWithText("demo.example").assertDoesNotExist()
        find("Apps").performScrollTo().performClick()
        find("Notebook").assertExists()
        ui.onNodeWithText("Distracting sites · 44 s").assertDoesNotExist()
        find("Manage").performScrollTo().performClick()
        find("Delete Chrome time").performScrollTo().performClick()
        find("Cancel").performClick()
        assertTrue(log.hasTimedSites())
        find("Delete Chrome time").performScrollTo().performClick()
        find("Delete").performClick()
        ui.waitUntil(5_000) { !log.hasTimedSites() }
        assertEquals("other.example", log.localDay(today).sites.single().id)
        assertEquals(75_000L, log.localDay(today).screenMs)
        assertTrue(log.isMarked("other.example", true))
    }

    @Test @Config(shadows = [ControlledHistory::class])
    fun sitesClosesTheAppPreviewAndDoesNotPollHiddenHistory() {
        allowAccess(true)
        val reads = AtomicInteger()
        val stats = shadowOf(app.getSystemService(UsageStatsManager::class.java)) as ControlledHistory
        val now = System.currentTimeMillis()
        stats.addEvent(ShadowUsageStatsManager.EventBuilder.buildEvent()
            .setTimeStamp(now - 1000).setEventType(Event.SCREEN_INTERACTIVE).build())
        stats.onQuery = { reads.incrementAndGet() }
        open()
        find("Preview Android history").performScrollTo().performClick()
        find("Close preview").assertExists()
        ui.waitUntil(5_000) { reads.get() > 0 }
        find("Sites").performScrollTo().performClick()
        find("Open Chrome usage").assertExists()
        val before = reads.get()
        ui.mainClock.advanceTimeBy(22_000)
        ui.waitForIdle()
        assertEquals(before, reads.get())
        find("Apps").performScrollTo().performClick()
        find("Preview Android history").assertExists()
        assertFalse(log.monitoring)
    }

    @Test fun failedChromeStopStillInvalidatesConsentAndCanBeRetried() {
        log.enableSiteTiming(true)
        val controls = app.noBackupFilesDir.resolve("screen-time/controls.properties")
        assertTrue(controls.delete())
        assertTrue(controls.mkdir())
        val blocker = controls.resolve("occupied").apply { writeText("fixture") }
        open()
        find("Manage").performScrollTo().performClick()
        find("Stop Chrome time").performScrollTo().performClick()
        ui.waitUntil(5_000) {
            ui.onAllNodesWithText("Couldn’t save your change. Try again.").fetchSemanticsNodes().isNotEmpty()
        }
        assertNull(log.siteTimingSession)
        assertTrue(blocker.delete())
        assertTrue(controls.delete())
        find("Stop Chrome time").performScrollTo().performClick()
        ui.waitUntil(5_000) { controls.isFile }
        assertNull(ScreenTime(app.noBackupFilesDir).siteTimingSession)
    }

    @Test @Config(shadows = [ChromePackageManager::class])
    fun androidsOwnReportIsStillAvailableWhenChromeTimingIsEnabled() {
        installChrome()
        log.enableSiteTiming(true)
        val session = log.siteTimingSession
        open()
        find("Manage").performScrollTo().performClick()
        find("Open Chrome usage").performScrollTo().performClick()
        assertEquals(android.provider.Settings.ACTION_APP_USAGE_SETTINGS,
            shadowOf(ui.activity).nextStartedActivity.action)
        assertEquals(session, log.siteTimingSession)
        assertFalse(log.sharing || log.monitoring || log.sitesEnabled)
    }

    @Test fun localSitesLinkToAndroidsReportWithoutTurningOnAnExtension() {
        save()
        open()
        find("Sites").performScrollTo().performClick()
        find("Open Chrome usage").performScrollTo().performClick()
        val intent = shadowOf(ui.activity).nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_APP_USAGE_SETTINGS, intent.action)
        assertEquals("com.android.chrome", intent.getStringExtra(android.content.Intent.EXTRA_PACKAGE_NAME))
        assertFalse(log.sitesEnabled || log.sharing || log.monitoring)
        find("Manage").performScrollTo().performClick()
        find("Optional Firefox extension").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Save sites from Firefox").assertDoesNotExist()
        find("Optional Firefox extension").performClick()
        find("Save sites from Firefox").assertIsOff()
        ui.onNodeWithText("Reveal private token").assertDoesNotExist()
    }

    @Test fun retryingABusyListenerKeepsTheBrowserCodeAndDoesNotEnableAppSavingOrSharing() {
        val port = ServerSocket(46271, 1, InetAddress.getByName("127.0.0.1"))
        try {
            assertThrows(java.net.BindException::class.java) { log.enableSites(true) }
            val saved = log.siteToken
            assertTrue(saved.isNotBlank())
            open()
            find("Manage").performScrollTo().performClick()
            port.close()
            find("Retry listener").performScrollTo().performClick()
            ui.waitUntil(5_000) { log.sitesListening }
            assertEquals(saved, log.siteToken)
            assertFalse(log.monitoring)
            assertFalse(log.sharing)
        } finally {
            port.close()
            log.close()
        }
    }

    @Test fun revokingUsageAccessPreservesSavedDataAndLetsTheUserPause() {
        save()
        log.enableMonitoring(true)
        allowAccess(false)
        open()
        find("Open Usage Access").assertExists()
        find("Notebook").assertExists()
        ui.onNodeWithText("Preview Android history").assertDoesNotExist()
        find("Manage").performScrollTo().performClick()
        find("Save app and screen time").assertIsOn().performClick()
        ui.waitUntil(5_000) { !log.monitoring }
        assertEquals(75_000L, log.reports(today).single().screenMs)
        assertFalse(log.sharing)
    }

    @Test @Config(qualifiers = "w1120dp-h780dp-land-mdpi")
    fun aSavedDayAndTheAndroidPreviewAreIndependentlyReachableWhileSaving() {
        val yesterday = today.minusDays(1)
        seedYesterday()
        log.enableMonitoring(true)
        open()
        ui.onNodeWithContentDescription("Previous day").performClick()
        find("test.reader").assertExists()
        val saved = log.reports(yesterday).single()
        assertEquals(11_000L, saved.screenMs)
        assertEquals(7_000L, saved.apps.single().ms)
        find("Preview Android history").performScrollTo().performClick()
        find("Close preview").assertExists()
        find("7 s").assertExists()
        find("11 s").assertExists()
        assertEquals(saved, log.reports(yesterday).single())
        find("Close preview").performClick()
        find("Preview Android history").assertExists()
    }

    @Test @Config(qualifiers = "w320dp-h600dp-port-night-mdpi")
    fun enlargedTextKeepsTheAppNameAndDurationReadableAndTheMarkReachable() {
        RuntimeEnvironment.setFontScale(1.7f)
        ui.activityRule.scenario.recreate()
        save()
        open()
        find("Notebook").performScrollTo().assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText("Notebook", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("Notebook wraps or clips", layouts.single().let { it.lineCount == 1 && !it.hasVisualOverflow })
        find("18 s").assertIsDisplayed()
        find("Notebook").performClick()
        find("Distracting apps · 18 s").assertExists()
    }
}
