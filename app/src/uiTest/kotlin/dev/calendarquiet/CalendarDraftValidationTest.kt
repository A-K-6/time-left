package dev.calendarquiet

import android.Manifest
import android.app.DatePickerDialog
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Looper
import android.provider.CalendarContract
import android.view.WindowManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.HOUR
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h842dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarDraftValidationTest : CalendarActivityFixture() {
    private val date by lazy { YearMonth.now().atEndOfMonth().minusDays(1) }
    private fun LocalDate.utc() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun LocalDate.local(hour: Int) = atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val trip by lazy {
        CalendarEvent(41, 1, "Winter studio", "Private notes", date.utc(), date.plusDays(5).utc(), allDay = true)
    }
    private val review = hasText("Review in calendar") and hasClickAction()
    private val loading = hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)
    private fun exists(matcher: SemanticsMatcher) = ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun awaitReview() = ui.waitUntil(5_000) { !exists(loading) && exists(review and isEnabled()) }
    private fun tap(text: String) = ui.onNode(hasText(text) and hasClickAction()).assertIsEnabled()
        .performScrollTo().assertIsDisplayed().performTouchInput { click() }

    private fun open(event: CalendarEvent = trip, others: List<CalendarEvent> = emptyList(),
        copy: Boolean = true, configure: ReminderCalendars.() -> Unit = {}) {
        connect(listOf(event) + others, workName = "Studio", configure = configure)
        ui.onNode(hasText("Calendar") and hasClickAction()).performTouchInput { click() }
        ui.onNode(hasText("Month") and hasClickAction()).performTouchInput { click() }
        val source = if (event.allDay) date else Instant.ofEpochMilli(event.start).atZone(ZoneId.systemDefault()).toLocalDate()
        val day = hasContentDescription("$source, 1 event")
        ui.waitUntil(5_000) { exists(day) }
        ui.onNode(day).performTouchInput { click() }
        val card = if (event.allDay) block("Studio, All day") else block(event.title)
        ui.waitUntil(5_000) { exists(card) }
        ui.onNode(card).assertIsDisplayed().performTouchInput { click() }
        ui.onNodeWithText("Studio · On this device").assertIsDisplayed()
        if (copy) {
            tap("Copy to…")
            awaitReview()
            ui.onNodeWithText("Copy ${event.title}").assertIsDisplayed()
        }
    }

    private fun notifyProvider() {
        app.contentResolver.notifyChange(CalendarContract.Calendars.CONTENT_URI, null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
    }

    private fun reload(recreate: Boolean = false) {
        val cache = app.uiCalendars
        val generation = cache.generation()
        val reads = provider.reads
        if (recreate) ui.activityRule.scenario.recreate() else notifyProvider()
        ui.waitUntil(5_000) {
            cache.generation() > generation &&
                cache.peekSources()?.let { it.isEmpty() || provider.reads > reads } == true && !exists(loading)
        }
        ui.waitForIdle()
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(Manifest.permission.READ_CALENDAR))
    }

    private fun sensitiveNodes() = listOf(trip.title, "Studio · On this device", "Copy to…", "Move or edit",
        "Start focus", "Review in calendar", "Change copy date").filter {
        exists(hasText(it, substring = true) or hasContentDescription(it, substring = true))
    }

    private fun assertCleared(name: String) {
        render(name)
        val leaked = sensitiveNodes()
        assertTrue("After $name, the old selection exposed $leaked", leaked.isEmpty())
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        assertNull(app.timers.state.value.active)
    }

    @Test fun hidingADefaultSourceClearsTheDraftAndCancelCannotRediscloseIt() {
        open()
        render("visible-draft")
        provider.workVisible = false
        reload()
        assertFalse(app.uiCalendars.peekSources()!!.single { it.id == 1L }.visible)
        render("hidden-draft")
        val disclosed = sensitiveNodes()
        val offered = exists(review and isEnabled())
        if (offered) {
            tap("Review in calendar")
            val retry = hasText("Refresh calendar") and hasClickAction()
            ui.waitUntil(5_000) { exists(retry) || !exists(review) || shadowOf(ui.activity).peekNextStartedActivity() != null }
            assertNull(shadowOf(ui.activity).nextStartedActivity)
            if (exists(retry)) {
                val reads = provider.reads
                tap("Refresh calendar")
                ui.waitUntil(5_000) { provider.reads > reads && !exists(loading) }
            }
        }
        val refreshed = sensitiveNodes()
        if (exists(hasText("Cancel") and hasClickAction())) tap("Cancel")
        render("hidden-after-cancel")
        val canceled = sensitiveNodes()
        assertTrue("Hidden source after reload=$disclosed (Review enabled=$offered), after refresh=$refreshed, " +
            "after cancel=$canceled",
            disclosed.isEmpty() && refreshed.isEmpty() && canceled.isEmpty())
    }

    @Test fun removingTheSourceClearsTheOpenDetails() {
        open(copy = false)
        provider.workPresent = false
        reload()
        assertTrue(app.uiCalendars.peekSources()!!.none { it.id == 1L })
        assertCleared("removed-source")
    }

    @Test fun aConfirmedEmptyDirectoryClearsTheDraft() {
        open()
        provider.emptyDirectory = true
        reload()
        assertTrue(app.uiCalendars.peekSources()!!.isEmpty())
        assertCleared("empty-directory")
    }

    @Test fun aHiddenSourceIsClearedBeforeTheNextEventReadFinishesOrFails() {
        open()
        provider.workVisible = false
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        provider.rejectWindow = { _, _ ->
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            true
        }
        try {
            notifyProvider()
            ui.waitUntil(5_000) { entered.count == 0L }
            assertFalse(app.uiCalendars.peekSources()!!.single { it.id == 1L }.visible)
            assertCleared("hidden-during-read")
        } finally {
            release.countDown()
        }
        ui.waitUntil(5_000) { exists(hasText("Could not load calendar events", substring = true)) }
        assertCleared("hidden-after-failed-read")
    }

    @Test fun revokingReadPermissionOnReturnClearsTheDraft() {
        open()
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Allow calendar access").assertIsDisplayed()
        assertCleared("permission-lost")
    }

    @Test fun selectingAnotherCalendarClearsTheDraft() {
        open()
        runBlocking { app.timers.selectCalendars(setOf(2L)) }
        ui.waitUntil(5_000) { !exists(review) && !exists(loading) }
        assertCleared("filter-changed")
    }

    @Test fun disablingDefaultSyncDuringRecreationClearsTheDraft() {
        open()
        provider.workSynced = false
        reload(recreate = true)
        assertFalse(app.uiCalendars.peekSources()!!.single { it.id == 1L }.syncEnabled)
        assertCleared("sync-disabled")
    }

    @Test fun reusingAnExplicitlySelectedIdForAnotherAccountClearsTheOldDraft() {
        runBlocking { app.timers.selectCalendars(setOf(1L)) }
        open()
        // The target month contains no rows from the original occurrence. Check its source separately.
        choose(date.plusMonths(3))
        provider.workAccount = "another@example.test"
        provider.events = listOf(trip.copy(title = "Other account event"))
        reload(recreate = true)
        assertEquals(provider.workAccount, app.uiCalendars.peekSources()!!.single { it.id == 1L }.account)
        assertCleared("replaced-account")
    }

    @Test fun changingTheOccurrenceInTheLoadedMonthDisablesReviewBeforeAnotherTap() {
        open()
        provider.events = listOf(trip.copy(end = trip.end + 24 * HOUR))
        reload()
        render("changed-occurrence")
        assertFalse("The refreshed occurrence changed duration, but the old draft can still be submitted",
            exists(review and isEnabled()))
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    private fun reviewTrip(day: LocalDate = date.plusDays(1), duration: Long = trip.end - trip.start) {
        awaitReview()
        tap("Review in calendar")
        val activity = shadowOf(ui.activity)
        ui.waitUntil(5_000) {
            activity.peekNextStartedActivity() != null || exists(hasText("Refresh calendar") and hasClickAction())
        }
        assertNotNull("A valid draft should reach the calendar editor", activity.peekNextStartedActivity())
        val intent = singleIntent()
        assertEquals(Intent.ACTION_INSERT, intent.action)
        assertEquals(trip.title, intent.getStringExtra(CalendarContract.Events.TITLE))
        assertEquals(day.utc(), intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1))
        assertEquals(day.utc() + duration, intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, -1))
        assertTrue(intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false))
    }

    @Test fun anExplicitlySelectedHiddenSourceRemainsUsable() {
        runBlocking { app.timers.selectCalendars(setOf(1L)) }
        open { workVisible = false }
        reload()
        reviewTrip()
    }

    @Test fun hidingAnExplicitlySelectedSourceKeepsItsValidDraft() {
        runBlocking { app.timers.selectCalendars(setOf(1L)) }
        open()
        provider.workVisible = false
        reload()
        reviewTrip()
    }

    @Test fun aFailedDirectoryReadKeepsTheDraftRetryable() {
        open()
        provider.unavailable = true
        notifyProvider()
        val retry = hasText("Refresh calendar") and hasClickAction()
        ui.waitUntil(5_000) { exists(retry) }
        ui.onNode(review).assertIsNotEnabled()
        provider.unavailable = false
        tap("Refresh calendar")
        reviewTrip()
    }

    @Test fun aFailedMonthReadBlocksReviewUntilRefreshAndKeepsTheDraft() {
        open()
        val target = date.plusDays(1).local(12)
        provider.rejectWindow = { from, end -> target in from until end }
        notifyProvider()
        val retry = hasText("Refresh calendar") and hasClickAction()
        ui.waitUntil(5_000) { exists(retry) }
        ui.onNode(review).assertIsNotEnabled()
        ui.onNodeWithText("Copy ${trip.title}").assertIsDisplayed()
        provider.rejectWindow = null
        tap("Refresh calendar")
        reviewTrip()
    }

    private fun choose(day: LocalDate) {
        ui.onNodeWithContentDescription("Change copy date").performTouchInput { click() }
        ui.runOnIdle {
            val picker = ShadowDialog.getLatestDialog() as DatePickerDialog
            picker.updateDate(day.year, day.monthValue - 1, day.dayOfMonth)
            picker.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        }
        awaitReview()
    }

    @Test fun aDistantDraftSurvivesARecreationWhileTheProviderIsStillLoading() {
        open()
        val distant = date.plusMonths(3)
        choose(distant)
        val original = provider.onRead
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        provider.onRead = {
            original?.invoke()
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        try {
            ui.activityRule.scenario.recreate()
            ui.waitUntil(5_000) { entered.count == 0L }
            assertFalse("Review must wait for revalidation", exists(review and isEnabled()))
        } finally {
            provider.onRead = original
            release.countDown()
        }
        reviewTrip(distant)
    }

    private fun busy(at: Long, id: Long = 72, source: Long = 2) =
        CalendarEvent(id, source, "Private appointment", "", at, at + HOUR)

    private val timed = hasText("Overlaps 1 busy event")
    private val partial = hasText("conflict", substring = true, ignoreCase = true) or
        hasText("availability", substring = true, ignoreCase = true)

    // On Dec 30 the destination is Dec 31 through Jan 5 exclusive. The normal December
    // read stops at Jan 2, so the Jan 3 appointment needs coverage beyond that read.
    @Test fun aFiveDayCopyChecksTheWholeIntervalBeforeAndAfterAMonthChange() {
        val inside = date.plusDays(4).local(12)
        open(others = listOf(busy(inside), busy(inside, 73).copy(busy = false),
            busy(inside, 74).copy(declined = true), busy(inside, 75, 3)))
        fun warning(day: LocalDate, name: String): Boolean {
            awaitReview()
            val label = day.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
            ui.onNodeWithContentDescription("Change copy date").assert(hasText(label))
            ui.onNodeWithText("1 busy all-day event").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Private appointment", substring = true).assertDoesNotExist()
            render(name)
            return exists(timed) && !exists(partial)
        }
        val initial = warning(date.plusDays(1), "month-initial")
        ui.onNodeWithContentDescription("Next day").performTouchInput { click() }
        val control = warning(date.plusDays(2), "month-control")
        ui.onNodeWithContentDescription("Previous day").performTouchInput { click() }
        val back = warning(date.plusDays(1), "month-return")
        assertTrue("One timed conflict expected throughout. Initial=$initial, next month=$control, return=$back",
            initial && control && back)
        reviewTrip()
    }

    @Test fun aCrossMonthCopyRespectsSelectedSourcesAndSkipsFreeAndDeclinedEvents() {
        runBlocking { app.timers.selectCalendars(setOf(1L)) }
        val inside = date.plusDays(4).local(12)
        open(others = listOf(busy(inside), busy(inside, 73, 1).copy(busy = false),
            busy(inside, 74, 1).copy(declined = true)))
        ui.onNodeWithText("1 busy all-day event").assertIsDisplayed()
        ui.onNodeWithText("Overlaps", substring = true).assertDoesNotExist()
        ui.onNode(partial).assertDoesNotExist()
        reviewTrip()
    }

    @Test fun aWholeDayCopyChecksTheLastLocalHourAndExcludesTheNextMidnight() {
        val prior = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            val midnight = date.plusDays(6).local(0)
            open(others = listOf(busy(midnight - HOUR), busy(midnight, 73)))
            assertTrue("The last local hour is inside the copy despite falling after its encoded UTC end",
                exists(timed))
            reviewTrip()
        } finally {
            TimeZone.setDefault(prior)
        }
    }

    @Test fun aMultiYearCopyDisclosesPartialCoverageWithoutReadingYearsOfData() {
        val years = trip.copy(end = date.plusYears(10).utc())
        val widths = CopyOnWriteArrayList<Long>()
        open(years) { rejectWindow = { from, until -> widths.add(until - from); false } }
        val days = widths.map { it / (24 * HOUR) }
        val month = YearMonth.from(date)
        val maxWindow = month.plusMonths(2).atDay(1).local(0) - month.atDay(1).minusDays(1).local(0)
        assertTrue("A multi-year draft caused unbounded reads in days: $days",
            widths.all { it <= maxWindow } && widths.sum() < years.end - years.start)
        render("long-span")
        assertTrue("Multi-year draft gives no incomplete conflict check notice. Read days=$days", exists(partial))
        reviewTrip(duration = years.end - years.start)
    }

    @Test fun aFailedReadBeyondTheMonthDisclosesPartialCoverageAndCanRecover() {
        val inside = date.plusDays(4).local(12)
        val rejected = AtomicInteger()
        open(others = listOf(busy(inside)))
        provider.rejectWindow = { from, end ->
            (inside in from until end).also { if (it) rejected.incrementAndGet() }
        }
        reload()
        render("missing-coverage")
        val disclosed = exists(partial) ||
            (exists(review and isNotEnabled()) && exists(hasText("Refresh calendar") and hasClickAction()))
        provider.rejectWindow = null
        reload()
        awaitReview()
        val recovered = exists(timed) && !exists(partial)
        reviewTrip()
        assertTrue("Failed reads=${rejected.get()}, coverage notice=$disclosed, conflict after recovery=$recovered",
            rejected.get() > 0 && disclosed && recovered)
    }

    @Test fun movingATimedCopyWithinTheLoadedMonthDoesNotReadTheProvider() {
        val day = date.minusDays(14)
        val at = (if (day == LocalDate.now()) day.minusDays(1) else day).local(11)
        open(trip.copy(start = at, end = at + HOUR, allDay = false))
        val queries = countFurtherReads()
        val preview = ui.onNodeWithContentDescription("Copy preview,", substring = true)
        fun label() = preview.fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
        val initial = label()
        preview.assertIsDisplayed().performTouchInput { click(Offset(center.x, 58.dp.toPx())) }
        awaitReview()
        assertNotEquals(initial, label())
        for (direction in listOf("Next day", "Previous day")) {
            ui.onNodeWithContentDescription(direction).performTouchInput { click() }
            awaitReview()
        }
        assertEquals("Moving inside the loaded month queried the provider", 0, queries.get())
    }

    @Test fun movingBackInsideTheExtendedMonthReusesTheLoadedEvents() {
        open(others = listOf(busy(date.plusDays(4).local(12))))
        val queries = countFurtherReads()
        for (direction in listOf("Previous day", "Next day")) {
            ui.onNodeWithContentDescription(direction).performTouchInput { click() }
            awaitReview()
            ui.onNode(timed).assertIsDisplayed()
        }
        assertEquals("Shortening a covered date range queried the provider", 0, queries.get())
    }

    private fun countFurtherReads(): AtomicInteger {
        val queries = AtomicInteger()
        val original = provider.onRead
        provider.onRead = { original?.invoke(); queries.incrementAndGet() }
        return queries
    }

    private fun checkDialogWindow(dark: Boolean) {
        open(copy = false)
        ui.runOnIdle {
            val window = checkNotNull(ShadowDialog.getLatestDialog().window)
            val mode = ui.activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            assertEquals(dark, mode == Configuration.UI_MODE_NIGHT_YES)
            val attrs = window.attributes
            val dimsBars = attrs.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0 && attrs.dimAmount > 0f
            val light = WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars
            assertTrue("Dark theme=$dark, light status bar=$light, window dimming=$dimsBars (amount=${attrs.dimAmount})",
                !dimsBars && light == !dark)
        }
    }

    @Test fun lightEventDetailsDoNotDimSystemBars() = checkDialogWindow(dark = false)

    @Test @Config(qualifiers = "en-rUS-w411dp-h842dp-port-night-420dpi")
    fun darkEventDetailsUseLightIconsAndDoNotDimSystemBars() = checkDialogWindow(dark = true)
}
