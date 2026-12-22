package dev.calendarquiet

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Insets
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import android.view.WindowInsets
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import androidx.test.platform.app.InstrumentationRegistry
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.TimerKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Drive the real activity against a read-only, synthetic CalendarContract provider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w392dp-h832dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarEventActionsTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val title = "Design review · طراحی"
    private val tomorrow = LocalDate.now().plusDays(1).atTime(11, 45).atZone(ZoneId.systemDefault())
    private val start = tomorrow.toInstant().toEpochMilli()
    private val meeting = CalendarEvent(41, 1, title, "Private notes", start, start + 75 * MINUTE)

    private lateinit var provider: ReminderCalendars
    private val app get() = ui.activity.quietApp

    private fun render(name: String) {
        val dir = System.getenv("TIME_LEFT_CALENDAR_EVIDENCE") ?: return
        val images = ui.runOnIdle {
            val dialog = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
            listOfNotNull(ui.activity.window.decorView, dialog?.window?.decorView).map { it.drawToBitmap() }
        }
        for ((index, image) in images.withIndex()) File(dir, "$name-$index.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private fun connect(events: List<CalendarEvent>, access: Int? = CalendarContract.Calendars.CAL_ACCESS_EDITOR) {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        provider = Robolectric.setupContentProvider(ReminderCalendars::class.java, CalendarContract.AUTHORITY)
        provider.workAccess = access
        provider.events = events
        provider.onRead = { check(Looper.myLooper() != Looper.getMainLooper()) { "Calendar read on the UI thread" } }
        ui.activityRule.scenario.recreate()
    }

    private fun open(events: List<CalendarEvent>, today: Boolean = false,
        access: Int? = CalendarContract.Calendars.CAL_ACCESS_EDITOR) {
        connect(events, access)
        val tab = hasText("Calendar") and hasClickAction()
        ui.waitUntil(5_000) { ui.onAllNodes(tab).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(tab).performTouchInput { click() }
        if (!today) ui.onNodeWithContentDescription("Next day").performTouchInput { click() }
    }

    private fun block(name: String) = hasContentDescription(name, substring = true) and hasClickAction()

    private fun selectMeeting() {
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(title)).assertIsDisplayed().performTouchInput { click() }
        ui.onNode(hasText("Move or edit", substring = true) and hasClickAction()).assertIsEnabled()
        ui.onNodeWithText(meeting.description, substring = true).assertDoesNotExist()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        assertNull(ui.activity.quietApp.timers.state.value.active)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun tabletSelectionOffersCopyWithoutOpeningTheEditor() {
        open(listOf(meeting))
        selectMeeting()
        render("tablet-details")
        ui.onNode(hasText("Copy to…") and hasClickAction()).assertIsDisplayed().assertIsEnabled()
    }

    @Test @Config(qualifiers = "w360dp-h692dp-port-night-mdpi")
    fun calendarDisclosureExplainsTheReviewHandoffBeforeAccessIsGranted() {
        RuntimeEnvironment.setFontScale(1.75f)
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        ui.activityRule.scenario.recreate()
        tap("Calendar")
        action("Allow calendar access").performScrollTo().performTouchInput { click() }
        ui.onNodeWithText("How Time Left uses your calendar").assertIsDisplayed()
        val body = ui.onNodeWithText("Review in calendar", substring = true).assertIsDisplayed()
        body.performTouchInput { swipeUp() }
        render("large-disclosure")
        action("Continue").assertIsDisplayed()
        tap("Not now")
        ui.onNodeWithText("How Time Left uses your calendar").assertDoesNotExist()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun phoneSelectionOffersFocusSeparatelyFromTheLiveCountdown() {
        val now = System.currentTimeMillis()
        open(listOf(meeting.copy(start = now - 15 * MINUTE, end = now + 60 * MINUTE)), today = true)
        selectMeeting()
        render("phone-details")
        ui.onNode(hasText("Count down", substring = true) and hasClickAction()).assertIsEnabled()
        ui.onNode(hasText("Start focus", substring = true) and hasClickAction()).assertIsDisplayed().assertIsEnabled()
    }

    @Test @Config(qualifiers = "w480dp-h600dp-port-mdpi")
    fun narrowSplitHasATouchSizedRouteToOverlappingFiveMinuteEvents() {
        val events = (1L..12L).map { meeting.copy(id = it, title = "Call $it", end = start + 5 * MINUTE) }
        open(events)
        val target = events[1].title
        val list = (hasText("12 events", substring = true) or hasText("Day list")) and hasClickAction()
        ui.waitUntil(5_000) { ui.onAllNodes(block(target) or list).fetchSemanticsNodes().isNotEmpty() }
        val grouped = ui.onAllNodes(list).fetchSemanticsNodes().isNotEmpty()
        val route = ui.onNode(if (grouped) list else block(target)).assertIsDisplayed()
        render("split-group")
        val bounds = route.fetchSemanticsNode().boundsInRoot
        val minimum = 48 * ui.density.density
        assertTrue("Twelve simultaneous calls need a 48 dp selection route. Found $bounds",
            bounds.width >= minimum && bounds.height >= minimum)
        // A 48 dp semantics box can overlap its neighbor. Exercise the physical hit area too.
        route.performTouchInput { click(center + Offset(20.dp.toPx(), 0f)) }
        if (grouped) ui.onNode(hasText(target) and hasClickAction()).assertIsDisplayed().performTouchInput { click() }
        ui.onNode(hasText("Move or edit", substring = true) and hasClickAction()).assertIsEnabled()
        ui.onNode(hasText("Call ", substring = true) and !hasClickAction()).assertIsDisplayed().assertTextEquals(target)
    }

    @Test @Config(qualifiers = "w600dp-h950dp-port-night-mdpi")
    fun portraitTabletAtLargeTypeNeverShowsHalfAClockRange() {
        RuntimeEnvironment.setFontScale(1.7f)
        open((1L..4L).map { meeting.copy(id = it, title = "$title $it") })
        val first = block("$title 1")
        ui.waitUntil(5_000) { ui.onAllNodes(first).fetchSemanticsNodes().isNotEmpty() }
        val clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())
        val from = clock.format(Instant.ofEpochMilli(meeting.start))
        val to = clock.format(Instant.ofEpochMilli(meeting.end))
        ui.onNode(first and hasContentDescription(from, substring = true) and
            hasContentDescription(to, substring = true)).assertIsDisplayed()
        // A narrow block may omit the visible time if the full period remains accessible.
        render("portrait-large")
        val ranges = ui.onAllNodesWithText("$from – $to", useUnmergedTree = true)
        for (index in ranges.fetchSemanticsNodes().indices) {
            val layouts = mutableListOf<TextLayoutResult>()
            ranges[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertTrue("The $from – $to range is clipped or ellipsized at ${layout.size}",
                !layout.hasVisualOverflow && !layout.isLineEllipsized(0))
        }
    }

    @Test @Config(qualifiers = "w412dp-h914dp-port-xhdpi")
    fun increasingSystemTypeKeepsTheSameTimeOfDayInView() {
        open(listOf(meeting))
        val noon = block(title)
        ui.waitUntil(5_000) { ui.onAllNodes(noon).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(noon).assertIsDisplayed()
        RuntimeEnvironment.setFontScale(1.75f)
        ui.activityRule.scenario.recreate()
        ui.waitUntil(5_000) { ui.onAllNodes(hasContentDescription("Refresh calendar") and isEnabled())
            .fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(noon).assertIsDisplayed()
    }

    private fun action(text: String, substring: Boolean = true): SemanticsNodeInteraction {
        val match = hasText(text, substring = substring) and hasClickAction() and isEnabled()
        ui.waitUntil(5_000) { ui.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNode(match)
    }

    private fun tap(text: String) = action(text).assertIsDisplayed().performTouchInput { click() }

    private fun beginCopy() {
        selectMeeting()
        tap("Copy to…")
        action("Review in calendar")
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    // The tablet's split window after its status bar and bottom taskbar.
    @Test @Config(qualifiers = "w475dp-h520dp-port-xhdpi")
    fun splitCopyFitsATappablePreviewAndTheFullReviewControls() {
        val at = tomorrow.withHour(13).withMinute(0).toInstant().toEpochMilli()
        val lunch = meeting.copy(start = at, end = at + 45 * MINUTE)
        val destination = tomorrow.plusDays(1).withHour(13).withMinute(0).toInstant().toEpochMilli()
        open(listOf(lunch, lunch.copy(id = 52, title = "Busy", start = destination, end = destination + 45 * MINUTE)))
        beginCopy()
        render("split-preview")
        for (control in listOf(hasContentDescription("Change copy date"), hasContentDescription("Change copy start time"),
            hasText("Cancel"), hasText("Review in calendar"))) {
            val bounds = ui.onNode(control and hasClickAction()).assertIsDisplayed().fetchSemanticsNode().touchBoundsInRoot
            assertTrue("A copy control is clipped at $bounds", bounds.height >= 48 * ui.density.density)
        }
        val preview = hasContentDescription("Copy preview", substring = true)
        val footer = ui.onNode(hasText("Timer") and hasClickAction()).fetchSemanticsNode().boundsInRoot.top
        val review = ui.onNodeWithText("Review in calendar").fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("No copy preview with ${(footer - review) / ui.density.density}dp below Review",
            ui.onNode(preview).isDisplayed())
        val grid = ui.onNode(hasScrollAction() and hasAnyDescendant(preview)).assertIsDisplayed()
        assertTrue("A useful split grid needs at least 128dp",
            grid.fetchSemanticsNode().boundsInRoot.height >= 128 * ui.density.density)
        ui.onNode(preview).performTouchInput { click(Offset(center.x, 58.dp.toPx())) }
        ui.onNodeWithContentDescription("Copy preview, 1:30 PM", substring = true).assertIsDisplayed()
        tap("Review in calendar")
        assertCopy(destination + 30 * MINUTE, destination + 75 * MINUTE)
    }

    private fun singleIntent(): Intent {
        val activity = shadowOf(ui.activity)
        ui.waitUntil(5_000) { activity.peekNextStartedActivity() != null }
        val intent = activity.nextStartedActivity
        ui.waitForIdle()
        val extra = activity.nextStartedActivity
        assertNull("Multiple launches with fields ${intent.extras?.keySet()?.toList()} and ${extra?.extras?.keySet()?.toList()}", extra)
        return intent
    }

    private fun assertCopy(from: Long, until: Long, allDay: Boolean = false) {
        val intent = singleIntent()
        assertEquals(Intent.ACTION_INSERT, intent.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, intent.data)
        assertEquals(setOf(CalendarContract.Events.TITLE, CalendarContract.EXTRA_EVENT_BEGIN_TIME,
            CalendarContract.EXTRA_EVENT_END_TIME, CalendarContract.EXTRA_EVENT_ALL_DAY), intent.extras!!.keySet())
        assertEquals(title, intent.getStringExtra(CalendarContract.Events.TITLE))
        assertEquals(from, intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1))
        assertEquals(until, intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, -1))
        assertEquals(allDay, intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, !allDay))
        val grants = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        assertEquals("A copy must never grant access to a provider URI", 0, intent.flags and grants)
        assertNull(intent.clipData)
        assertNull(intent.component)
    }

    @Test fun tapChangesThePreviewAndDoubleReviewHandsOffOnlyOneSafeCopy() {
        val destination = tomorrow.plusDays(1).toInstant().toEpochMilli()
        val conflict = meeting.copy(id = 80, title = "Other", start = destination + 80 * MINUTE,
            end = destination + 120 * MINUTE)
        open(listOf(meeting, conflict))
        beginCopy()
        render("phone-copy")
        ui.onNodeWithText("Overlaps", substring = true).assertDoesNotExist()
        ui.onNodeWithContentDescription("Copy preview, 11:45 AM", substring = true)
            .assertIsDisplayed().performTouchInput { click(Offset(center.x, 58.dp.toPx())) }
        val moved = ui.onNodeWithContentDescription("Copy preview, 12:15 PM", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Overlaps 1 busy event").assertIsDisplayed()
        render("phone-copy-moved")
        ui.onNodeWithText("12:15 PM – 1:30 PM", substring = true, useUnmergedTree = true).assertIsDisplayed()
        val other = ui.onNode(block(conflict.title)).assertIsNotEnabled().fetchSemanticsNode().boundsInRoot
        assertFalse("Copy preview obscures a conflicting appointment", moved.fetchSemanticsNode().boundsInRoot.overlaps(other))
        action("Review in calendar").performTouchInput { doubleClick() }
        assertCopy(destination + 30 * MINUTE, destination + 105 * MINUTE)
    }

    private fun copyDay(withTimedConflict: Boolean): List<CalendarEvent> {
        val date = tomorrow.plusDays(1)
        val begin = date.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val day = meeting.copy(id = 50, title = "Reading week", start = begin, end = begin + 24 * HOUR, allDay = true)
        val at = date.toInstant().toEpochMilli()
        val timed = meeting.copy(id = 51, title = "Meeting", start = at, end = at + 30 * MINUTE)
        return buildList {
            add(meeting)
            add(day)
            add(timed.copy(id = 55, start = at - 30 * MINUTE, end = at))
            if (withTimedConflict) {
                add(timed)
                add(timed.copy(id = 52, busy = false))
                add(timed.copy(id = 53, declined = true))
                add(timed.copy(id = 54, calendarId = 3))
                add(day.copy(id = 56, busy = false))
                add(day.copy(id = 57, declined = true))
                add(day.copy(id = 58, calendarId = 3))
            }
        }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun allDayOnlyDoesNotWarnThatTheTimedCopySlotIsBusy() {
        open(copyDay(withTimedConflict = false))
        beginCopy()
        render("copy-all-day-only")
        ui.onNodeWithText("Overlaps", substring = true).assertDoesNotExist()
        ui.onNodeWithText("all-day", substring = true, ignoreCase = true).assertIsDisplayed()
        action("Review in calendar").assertIsEnabled()
    }

    @Test @Config(qualifiers = "w320dp-h496dp-port-xhdpi")
    fun shortPhoneCopyKeepsAllDayContextSeparateFromTheTimedWarning() {
        RuntimeEnvironment.setFontScale(2f)
        open(copyDay(withTimedConflict = false))
        selectMeeting()
        action("Copy to…").performScrollTo().performTouchInput { click() }
        action("Review in calendar").performScrollTo().assertIsDisplayed()
        render("short-phone-all-day-copy")
        ui.onNodeWithText("Overlaps", substring = true).assertDoesNotExist()
        ui.onNodeWithText("all-day", substring = true, ignoreCase = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun timedAndAllDayConflictsAreCountedSeparately() {
        open(copyDay(withTimedConflict = true))
        beginCopy()
        render("copy-mixed")
        ui.onNodeWithText("Overlaps 1 busy event").assertIsDisplayed()
        ui.onNodeWithText("1 busy all-day event").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun tabletCopyExplainsCalendarChoiceAndExcludesGuests() {
        open(listOf(meeting))
        beginCopy()
        ui.onNodeWithText("Guests aren’t copied", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Choose a calendar", substring = true, ignoreCase = true).assertIsDisplayed()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun defaultNextDayPreservesTheLocalClockAndDuration() {
        open(listOf(meeting))
        beginCopy()
        render("tablet-copy")
        tap("Review in calendar")
        val expected = tomorrow.plusDays(1).toInstant().toEpochMilli()
        assertCopy(expected, expected + 75 * MINUTE)
        ui.onNodeWithText("Review in calendar").assertIsNotEnabled()
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        ui.onNodeWithText("Review in calendar").assertDoesNotExist()
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(title)).assertIsDisplayed()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    private val planned = hasText("Planned for", substring = true)

    private fun noPlannedSlot() {
        ui.onAllNodes(planned or hasText("View time") or hasText("View day")).assertCountEquals(0)
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    private fun returnToApp(whileAway: () -> Unit = {}) {
        val scenario = ui.activityRule.scenario
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        whileAway()
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        ui.waitForIdle()
    }

    private fun reviewTomorrow() {
        beginCopy()
        tap("Review in calendar")
        val expected = tomorrow.plusDays(1).toInstant().toEpochMilli()
        assertCopy(expected, expected + 75 * MINUTE)
        noPlannedSlot()
    }

    @Test @Config(qualifiers = "w475dp-h520dp-port-xhdpi")
    fun plannedTimeIsOptionalAndJumpsOnceToTheRetargetedSlotWithoutAssumingASave() {
        val date = tomorrow.plusDays(1)
        val at = date.withHour(15).withMinute(15).toInstant().toEpochMilli()
        val early = date.withMinute(15).toInstant().toEpochMilli()
        // These are pre-existing appointments. The external editor makes no changes.
        val marker = meeting.copy(id = 63, title = "Afternoon appointment", start = at, end = at + 45 * MINUTE)
        open(listOf(meeting, meeting.copy(id = 62, title = "Early appointment", start = early, end = early + 30 * MINUTE), marker))
        beginCopy()
        pickTime(15, 15)
        tap("Review in calendar")
        assertCopy(at, at + 75 * MINUTE)
        noPlannedSlot()
        returnToApp()
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(title)).assertIsDisplayed()
        ui.onNodeWithText("Review in calendar").assertDoesNotExist()
        render("planned-return")
        ui.onNode(hasText("View time") and hasClickAction()).assertIsDisplayed().assertIsEnabled()
        val day = date.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
        ui.onNode(planned).assertIsDisplayed().assert(hasText(day, substring = true) and
            hasText("3:15", substring = true) and !hasText(title, substring = true))
        ui.onAllNodes(hasText("Undo") or hasText("saved", substring = true, ignoreCase = true)).assertCountEquals(0)
        tap("View time")
        ui.waitUntil(5_000) { ui.onAllNodes(block(marker.title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(marker.title)).assertIsDisplayed()
        ui.onNode(block(title)).assertDoesNotExist()
        ui.onNodeWithContentDescription("Copy preview", substring = true).assertDoesNotExist()
        render("planned-destination")
        noPlannedSlot()
        returnToApp()
        noPlannedSlot()
    }

    @Test fun plannedDayUsesTheUtcCivilDateAndReadOnlyCopyStaysSourceFree() = inZone("Pacific/Honolulu") {
        val day = LocalDate.now().plusDays(1)
        val begin = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val holiday = meeting.copy(start = begin, end = begin + 24 * HOUR, allDay = true)
        val destination = holiday.copy(id = 42, title = "Tomorrow only", start = holiday.end, end = holiday.end + 24 * HOUR)
        open(listOf(holiday, destination), access = CalendarContract.Calendars.CAL_ACCESS_READ)
        tap(title)
        ui.onNodeWithText("Read-only").assertIsDisplayed()
        tap("Copy to…")
        tap("Review in calendar")
        assertCopy(destination.start, destination.end, allDay = true)
        noPlannedSlot()
        returnToApp()
        action(title).assertIsDisplayed()
        render("planned-all-day")
        ui.onNodeWithText("View day").assertIsDisplayed()
        ui.onNodeWithText("View time").assertDoesNotExist()
        ui.onNode(planned).assert(hasText(day.plusDays(1).format(DateTimeFormatter.ofPattern("EEE, MMM d")),
            substring = true) and !hasText(":", substring = true))
        tap("View day")
        action(destination.title).assertIsDisplayed()
        noPlannedSlot()
    }

    @Test fun plannedTimeDismissalPreservesTheOriginalScrollAndDoesNotReplay() {
        open(listOf(meeting))
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        val card = ui.onNode(block(title))
        val initial = card.fetchSemanticsNode().boundsInRoot
        card.performTouchInput { swipe(center, center + Offset(0f, 60.dp.toPx()), 600) }
        val original = card.fetchSemanticsNode().boundsInRoot
        assertTrue(original.top > initial.top)
        reviewTomorrow()
        returnToApp()
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(planned).assertIsDisplayed()
        ui.onNode((hasContentDescription("Dismiss", substring = true) or hasText("Dismiss")) and hasClickAction())
            .assertIsDisplayed().performTouchInput { click() }
        assertEquals(original, card.fetchSemanticsNode().boundsInRoot)
        noPlannedSlot()
        ui.activityRule.scenario.recreate()
        noPlannedSlot()
    }

    @Test fun plannedTimeClearsOnNavigationAndCannotReturnThroughTheBackStack() {
        open(listOf(meeting))
        reviewTomorrow()
        returnToApp()
        ui.onNode(planned).assertIsDisplayed()
        tap("Timer")
        tap("Calendar")
        noPlannedSlot()
        returnToApp()
        noPlannedSlot()
    }

    private fun rejectLatePlan(changeBeforeTap: (() -> Unit) -> Unit) {
        open(listOf(meeting))
        reviewTomorrow()
        returnToApp()
        val viewTime = action("View time").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        ui.runOnIdle {
            // Change the underlying state after drawing, before another frame can update the button.
            changeBeforeTap { viewTime() }
            viewTime()
        }
        noPlannedSlot()
        ui.onNode(block(title)).assertIsDisplayed()
    }

    @Test fun plannedTimeRechecksAccessOnTapAndRejectsAnAlreadyConsumedAction() {
        val application = app
        rejectLatePlan { tap ->
            shadowOf(application).denyPermissions(Manifest.permission.READ_CALENDAR)
            try { tap() } finally { shadowOf(application).grantPermissions(Manifest.permission.READ_CALENDAR) }
        }
    }

    @Test fun plannedTimeRechecksTheSystemZoneOnTap() = rejectLatePlan { tap ->
        inZone(if (TimeZone.getDefault().id == "Asia/Tokyo") "UTC" else "Asia/Tokyo", tap)
    }

    @Test fun plannedTimeRechecksTheCalendarFilterOnTap() {
        val timers = app.timers
        rejectLatePlan { tap ->
            val original = timers.calendarSelection.value
            runBlocking { timers.selectCalendars(setOf(2L)) }
            try { tap() } finally { runBlocking { timers.selectCalendars(original) } }
        }
    }

    @Test fun aNewSelectionDiscardsTheOldPlannedTimeEvenIfItsActionIsStillQueued() {
        open(listOf(meeting))
        reviewTomorrow()
        returnToApp()
        val old = action("View time").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        ui.waitUntil(5_000) { ui.onAllNodes(hasContentDescription("Refresh calendar") and isEnabled())
            .fetchSemanticsNodes().isNotEmpty() }
        selectMeeting()
        ui.runOnIdle { old() }
        noPlannedSlot()
        action("Copy to…").assertIsDisplayed()
    }

    private fun inZone(id: String, check: () -> Unit) {
        val old = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(id))
            check()
        } finally { TimeZone.setDefault(old) }
    }

    @Test @Config(qualifiers = "w475dp-h520dp-port-xhdpi")
    fun plannedTimeKeepsTheChosenInstantOfARepeatedHour() = inZone("America/New_York") {
        val local = LocalDate.now().plusDays(1).atTime(11, 45).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val second = Instant.parse("2027-11-07T06:30:00Z").toEpochMilli()
        open(listOf(meeting.copy(start = local, end = local + 75 * MINUTE),
            meeting.copy(id = 80, title = "Before fall back", start = second - HOUR, end = second - 45 * MINUTE),
            meeting.copy(id = 81, title = "After fall back", start = second, end = second + 15 * MINUTE)))
        beginCopy()
        pickDate(LocalDate.of(2027, 11, 7))
        pickTime(1, 30)
        action("Second · GMT-05:00").performScrollTo().performTouchInput { click() }
        action("Review in calendar").performScrollTo().performTouchInput { click() }
        assertCopy(second, second + 75 * MINUTE)
        returnToApp()
        ui.onNode(planned).assertIsDisplayed().assert(hasText("GMT-05:00", substring = true))
        tap("View time")
        val later = block("After fall back")
        ui.waitUntil(5_000) { ui.onAllNodes(later).fetchSemanticsNodes().isNotEmpty() }
        val grid = ui.onNode(hasScrollAction() and hasAnyDescendant(later)).fetchSemanticsNode().boundsInRoot
        val marker = ui.onNode(later).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("The requested second occurrence should be the anchor", marker.top - grid.top < grid.height / 2)
        noPlannedSlot()
    }

    @Test fun plannedSlotIsNeverCreatedByResumingAnUnsubmittedDraft() {
        open(listOf(meeting))
        beginCopy()
        returnToApp()
        action("Review in calendar").assertIsDisplayed()
        noPlannedSlot()
        tap("Cancel")
        returnToApp()
        noPlannedSlot()
    }

    @Test fun plannedSlotIsSuppressedIfPermissionIsLostWhileAway() {
        open(listOf(meeting))
        reviewTomorrow()
        val application = app
        returnToApp { shadowOf(application).denyPermissions(Manifest.permission.READ_CALENDAR) }
        action("Allow calendar access").assertIsDisplayed()
        noPlannedSlot()
    }

    @Test fun plannedSlotIsSuppressedIfTheCalendarSelectionChangesWhileAway() {
        open(listOf(meeting))
        reviewTomorrow()
        val timers = app.timers
        returnToApp { runBlocking { timers.selectCalendars(setOf(2L)) } }
        noPlannedSlot()
    }

    @Test fun plannedSlotIsSuppressedIfTheTimeZoneChangesWhileAway() {
        val old = TimeZone.getDefault()
        try {
            open(listOf(meeting))
            reviewTomorrow()
            returnToApp { TimeZone.setDefault(TimeZone.getTimeZone(if (old.id == "Asia/Tokyo") "UTC" else "Asia/Tokyo")) }
            noPlannedSlot()
        } finally { TimeZone.setDefault(old) }
    }

    @Test fun editStillOpensTheOriginalOccurrence() {
        open(listOf(meeting))
        selectMeeting()
        tap("Move or edit")
        assertEditor(meeting)
        returnToApp()
        noPlannedSlot()
    }

    private fun assertEditor(event: CalendarEvent) {
        val intent = singleIntent()
        assertEquals(Intent.ACTION_EDIT, intent.action)
        assertEquals(android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id), intent.data)
        assertTrue("AOSP calendar editors need editMode to open the existing event for editing",
            intent.getBooleanExtra("editMode", false))
        assertEquals(event.start, intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1))
        assertEquals(event.end, intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, -1))
        assertNull(intent.clipData)
        assertNull(intent.component)
    }

    private val readOnly = hasText("Read-only", substring = true, ignoreCase = true)

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun readOnlyAllDayKeepsFocusAndCopyWithoutOfferingEdit() {
        val begin = tomorrow.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val holiday = meeting.copy(start = begin, end = begin + 48 * HOUR, allDay = true)
        open(listOf(holiday), access = CalendarContract.Calendars.CAL_ACCESS_READ)
        val chip = hasContentDescription("Work, All day", substring = true) and hasClickAction()
        ui.waitUntil(5_000) { ui.onAllNodes(chip).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(chip).performTouchInput { click() }
        action("Start focus").assertIsDisplayed()
        action("Copy to…").assertIsDisplayed()
        render("readonly-all-day")
        ui.onNode(hasText("Move or edit") and isEnabled()).assertDoesNotExist()
        ui.onNode(readOnly).assertIsDisplayed()
        tap("Copy to…")
        tap("Review in calendar")
        assertCopy(begin + 24 * HOUR, begin + 72 * HOUR, allDay = true)
    }

    @Test fun unknownCalendarAccessCannotAuthorizeAnEdit() {
        open(listOf(meeting), access = null)
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(title)).performTouchInput { click() }
        action("Copy to…").assertIsEnabled()
        ui.onNode(hasText("Move or edit") and isEnabled()).assertDoesNotExist()
        ui.onNode(readOnly).assertIsDisplayed()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    private fun assertEditBlocked() {
        val activity = shadowOf(ui.activity)
        val feedback = readOnly or hasText("verify", substring = true) or hasText("Calendar changed", substring = true)
        ui.waitUntil(5_000) {
            activity.peekNextStartedActivity() != null || ui.onAllNodes(feedback).fetchSemanticsNodes().isNotEmpty()
        }
        assertNull("Source rights must be checked before handing an occurrence to an editor",
            activity.peekNextStartedActivity()?.action)
    }

    @Test fun calendarEditRejectsRevokedRightsEvenWithoutAnObserverNotification() {
        open(listOf(meeting))
        selectMeeting()
        provider.workAccess = CalendarContract.Calendars.CAL_ACCESS_READ
        tap("Move or edit")
        assertEditBlocked()
        ui.onNode(hasText("Move or edit") and isEnabled()).assertDoesNotExist()
        action("Copy to…").assertIsEnabled()
    }

    @Test @Config(qualifiers = "w1280dp-h960dp-land-mdpi")
    fun agendaEditsOnlyTheWritableCalendarsExactOccurrence() {
        val now = System.currentTimeMillis()
        val live = meeting.copy(id = 42, title = "Live review", start = now - MINUTE, end = now + 30 * MINUTE)
        val next = meeting.copy(calendarId = 2)
        connect(listOf(live, next), access = CalendarContract.Calendars.CAL_ACCESS_READ)
        val edit = hasContentDescription("Move or edit $title in calendar app") and isEnabled()
        ui.waitUntil(5_000) { ui.onAllNodes(edit).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(readOnly).assertIsDisplayed()
        ui.onAllNodes(hasContentDescription("Move or edit", substring = true) and isEnabled()).assertCountEquals(1)
        ui.onNode(edit).performTouchInput { click() }
        assertEditor(next)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun agendaAndCalendarDropEditOnSourceChangeAndClearEventsOnPermissionLoss() {
        connect(listOf(meeting))
        val edit = hasContentDescription("Move or edit $title in calendar app") and isEnabled()
        ui.waitUntil(5_000) { ui.onAllNodes(edit).fetchSemanticsNodes().isNotEmpty() }
        provider.workAccess = CalendarContract.Calendars.CAL_ACCESS_READ
        app.contentResolver.notifyChange(CalendarContract.Calendars.CONTENT_URI, null)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
        ui.waitUntil(5_000) { ui.onAllNodes(readOnly).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(edit).assertDoesNotExist()
        tap("Calendar")
        ui.onNodeWithContentDescription("Next day").performTouchInput { click() }
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(title)).performTouchInput { click() }
        ui.onNode(readOnly).assertIsDisplayed()
        ui.onNode(hasText("Move or edit") and isEnabled()).assertDoesNotExist()
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        action("Allow calendar access").assertIsDisplayed()
        ui.onNode(block(title)).assertDoesNotExist()
        ui.onNodeWithText(title).assertDoesNotExist()
        tap("Timer")
        action("Connect calendars").assertIsDisplayed()
        ui.onNodeWithText(title).assertDoesNotExist()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test @Config(qualifiers = "w1280dp-h960dp-land-mdpi")
    fun readOnlyTimerAgendaHasNoEditShortcutForCurrentOrNext() {
        val now = System.currentTimeMillis()
        val live = meeting.copy(id = 42, title = "Live review", start = now - MINUTE, end = now + 30 * MINUTE)
        connect(listOf(live, meeting), access = CalendarContract.Calendars.CAL_ACCESS_READ)
        ui.waitUntil(5_000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(live.title).assertIsDisplayed()
        action("Count down this event").assertIsEnabled()
        render("readonly-agenda")
        ui.onAllNodes(hasContentDescription("Move or edit", substring = true) and isEnabled()).assertCountEquals(0)
        ui.onAllNodes(readOnly).assertCountEquals(2)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun agendaEditRejectsRevokedRightsForTheNextOccurrence() {
        connect(listOf(meeting))
        val edit = hasContentDescription("Move or edit $title in calendar app") and isEnabled()
        ui.waitUntil(5_000) { ui.onAllNodes(edit).fetchSemanticsNodes().isNotEmpty() }
        provider.workAccess = CalendarContract.Calendars.CAL_ACCESS_READ
        ui.onNode(edit).assertIsDisplayed().performTouchInput { click() }
        assertEditBlocked()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun agendaEditRejectsAnUnavailableProviderForTheCurrentOccurrence() {
        val now = System.currentTimeMillis()
        connect(listOf(meeting.copy(start = now - MINUTE, end = now + 30 * MINUTE)))
        val edit = hasContentDescription("Move or edit $title in calendar app") and isEnabled()
        ui.waitUntil(5_000) { ui.onAllNodes(edit).fetchSemanticsNodes().isNotEmpty() }
        provider.unavailable = true
        ui.onNode(edit).assertIsDisplayed().performTouchInput { click() }
        assertEditBlocked()
    }

    @Test fun createKeepsItsPlainInsertIntent() {
        open(listOf(meeting))
        ui.onNodeWithContentDescription("New event in calendar app").performTouchInput { click() }
        val intent = singleIntent()
        assertEquals(Intent.ACTION_INSERT, intent.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, intent.data)
        assertFalse(intent.hasExtra("editMode"))
        assertNull(intent.component)
        returnToApp()
        noPlannedSlot()
    }

    @Test fun failedEditorLeavesTheChangedDateAndTimeReadyForRetry() {
        open(listOf(meeting))
        beginCopy()
        val day = tomorrow.plusDays(4)
        pickDate(day.toLocalDate())
        pickTime(23, 45)
        ui.onNodeWithContentDescription("Copy preview", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Ends ${day.plusDays(1).format(DateTimeFormatter.ofPattern("EEE, MMM d"))}",
            substring = true).assertIsDisplayed()
        shadowOf(app).checkActivities(true)
        try {
            tap("Review in calendar")
            ui.waitUntil(5_000) { ui.onAllNodesWithText("No calendar editor", substring = true)
                .fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("11:45 PM").assertIsDisplayed()
            returnToApp()
            noPlannedSlot()
        } finally { shadowOf(app).checkActivities(false) }
        action("Review in calendar").performScrollTo().performTouchInput { click() }
        val expected = day.withHour(23).withMinute(45).toInstant().toEpochMilli()
        assertCopy(expected, expected + 75 * MINUTE)
    }

    @Test fun canceledCopyRestoresTheOriginalDaySelectionAndScroll() {
        open(listOf(meeting))
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        val before = ui.onNode(block(title)).fetchSemanticsNode().boundsInRoot
        ui.onNode(block(title)).performTouchInput { swipe(center, center + Offset(0f, 60.dp.toPx()), 600) }
        selectMeeting()
        val original = ui.onNode(block(title)).fetchSemanticsNode().boundsInRoot
        assertTrue("The day needs to be scrolled before the cancel check", original.top > before.top)
        tap("Copy to…")
        ui.onNodeWithContentDescription("Next day").performTouchInput { click() }
        tap("Cancel")
        action("Move or edit").assertIsDisplayed()
        assertEquals(original, ui.onNode(block(title)).fetchSemanticsNode().boundsInRoot)
        tap("Copy to…")
        ui.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        action("Move or edit").assertIsDisplayed()
        assertEquals(original, ui.onNode(block(title)).fetchSemanticsNode().boundsInRoot)
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        returnToApp()
        noPlannedSlot()
    }

    @Test fun recreatingTheActivityPreservesTheEditedCopyButRechecksTheSource() {
        open(listOf(meeting))
        beginCopy()
        pickTime(14, 30)
        ui.activityRule.scenario.recreate()
        action("Review in calendar").assertIsDisplayed()
        ui.onNodeWithText("2:30 PM").assertIsDisplayed()
        provider.workName = "Replacement calendar"
        tap("Review in calendar")
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Couldn’t verify", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun aChangedOccurrenceCannotBeCopiedEvenWithoutAnObserverNotification() {
        open(listOf(meeting))
        beginCopy()
        provider.events = listOf(meeting.copy(start = start + 5 * MINUTE), meeting.copy(calendarId = 2))
        tap("Review in calendar")
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Couldn’t verify", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        action("Cancel").performScrollTo().performTouchInput { click() }
        action("Move or edit").assertExists()
    }

    @Test @Config(qualifiers = "w1280dp-h960dp-land-mdpi")
    fun duplicateProviderIdentitiesRemainReadableButCannotAuthorizeAnAction() {
        open(listOf(meeting, meeting.copy(title = "Other version")))
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(title)).performTouchInput { click() }
        ui.onNodeWithText("This event changed", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Start focus", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Move or edit").assertIsNotEnabled()
        ui.onNodeWithText("Copy to…").assertIsNotEnabled()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test @Config(qualifiers = "w1280dp-h960dp-land-mdpi")
    fun duplicateLiveRowsCannotPreventOpeningCalendarFromTimer() {
        val now = System.currentTimeMillis()
        val current = meeting.copy(start = now - 5 * MINUTE, end = now + HOUR)
        connect(listOf(current, current.copy(title = "Other version")))
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Other version").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Move or edit Other version in calendar app").assertIsNotEnabled()
        ui.onAllNodesWithText("Count down this event").assertAll(!isEnabled())
        tap("Calendar")
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(title)).performTouchInput { click() }
        ui.onNodeWithText("Copy to…").assertIsNotEnabled()
        assertNull(app.timers.state.value.active)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun wideTabletShowsThreeShortAllDayChipsOnOneRowWithoutOverflow() {
        val begin = tomorrow.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val entries = listOf("Studio day", "Out of office", "Reading week").mapIndexed { index, label ->
            meeting.copy(id = index + 1L, title = label, start = begin, end = begin + 24 * HOUR, allDay = true)
        }
        open(entries + meeting)
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        render("wide-all-day")
        val chips = hasContentDescription("Work, All day", substring = true) and hasClickAction()
        ui.onAllNodes(chips).assertCountEquals(3)
        val bounds = entries.map { event ->
            ui.onNode(chips and hasText(event.title)).assertIsDisplayed().fetchSemanticsNode().touchBoundsInRoot
        }
        assertTrue("All three chips should share one row of full targets: $bounds",
            bounds.all { it.center.y == bounds.first().center.y && minOf(it.width, it.height) >= 48 * ui.density.density })
        ui.onNodeWithContentDescription("Show all 3 all-day events").assertDoesNotExist()
        ui.onNode(chips and hasText(entries.last().title)).performTouchInput { click() }
        ui.onNode(hasText(entries.last().title) and !hasClickAction()).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun allDayOverflowShowsTheChosenSourceAndKeepsTheSelectionVisible() {
        val begin = tomorrow.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val first = meeting.copy(start = begin, end = begin + 24 * HOUR, allDay = true, title = "Studio day")
        val second = first.copy(calendarId = 2, title = "برنامه · Conference")
        val timed = (1L..8L).map { meeting.copy(id = it, start = start + it * 5 * MINUTE,
            end = start + (it + 1) * 5 * MINUTE, title = "Short call $it", displayColor = 0xff368151.toInt()) }
        val others = (1L..8L).map { first.copy(id = 50 + it, title = "Long planning workshop $it") }
        open(listOf(first) + others + second + timed)
        val all = hasContentDescription("Show all 10 all-day events")
        ui.waitUntil(5_000) { ui.onAllNodes(all).fetchSemanticsNodes().isNotEmpty() }
        val visible = ui.onAllNodes(hasContentDescription(", All day", substring = true) and hasClickAction())
            .fetchSemanticsNodes().size
        assertTrue("A wide all-day row should fit multiple chips alongside the overflow", visible in 2..9)
        ui.onNode(all).assertTextEquals("+${10 - visible}")
        ui.onNode(all).performTouchInput { click() }
        val chosen = hasText(second.title) and hasText("Personal", substring = true) and hasAnyAncestor(isDialog())
        ui.onNode(hasScrollToIndexAction() and hasAnyAncestor(isDialog())).performScrollToNode(hasText(second.title))
        ui.onNode(chosen)
            .performTouchInput { click() }
        ui.onNodeWithText("Personal · On this device").assertIsDisplayed()
        render("tablet-all-day")
        ui.onNode(hasText(second.title) and hasClickAction()).assertIsDisplayed()
        tap("Copy to…")
        ui.onNodeWithContentDescription("Change copy start time").assertDoesNotExist()
        tap("Cancel")
        ui.onNodeWithText("Personal · On this device").assertIsDisplayed()
    }

    @Test fun allDayRetainsUtcDatesAcrossAnOvernightCopy() {
        val begin = tomorrow.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        open(listOf(meeting.copy(start = begin, end = begin + 48 * HOUR, allDay = true)))
        tap(title)
        tap("Copy to…")
        ui.onNodeWithContentDescription("Change copy start time").assertDoesNotExist()
        tap("Review in calendar")
        assertCopy(begin + 24 * HOUR, begin + 72 * HOUR, allDay = true)
    }

    @Test @Config(qualifiers = "fa-rIR-ldrtl-w392dp-h832dp-port-mdpi")
    fun rightToLeftGridPlacesTheCopyAtTheTappedTime() {
        open(listOf(meeting))
        beginCopy()
        val preview = ui.onNodeWithContentDescription("Copy preview", substring = true)
        preview.performTouchInput { click(Offset(center.x, 58.dp.toPx())) }
        render("phone-rtl")
        val bounds = preview.fetchSemanticsNode().boundsInRoot
        assertTrue("The time gutter should be at the right", bounds.left < ui.activity.window.decorView.width - bounds.right)
        tap("Review in calendar")
        val expected = tomorrow.plusDays(1).toInstant().toEpochMilli() + 30 * MINUTE
        assertCopy(expected, expected + 75 * MINUTE)
    }

    @Test fun futureFocusUsesTheFreeWindowOnlyOnceAndReturnsToTheSelection() {
        val timers = app.timers
        runBlocking { timers.saveSettings(37, null, null, null) }
        val boundary = System.currentTimeMillis() + 9 * MINUTE + 45_000
        open(listOf(meeting, meeting.copy(id = 42, title = "Other", start = boundary, end = boundary + HOUR)))
        selectMeeting()
        ui.onNodeWithText("Before this event", substring = true).assertIsDisplayed()
        action("Start focus · 9 min").performTouchInput { doubleClick() }
        action("Pause").assertIsDisplayed()
        val active = timers.state.value.active!!
        assertEquals(TimerKind.FOCUS, active.kind)
        assertEquals("Focus", active.title)
        assertEquals(9 * MINUTE, active.durationMillis)
        assertEquals(37, timers.store.read().focusMinutes)
        assertNull(active.plannedBreakMinutes)
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        tap("Pause")
        ui.waitUntil(5_000) { timers.state.value.active?.isPaused == true }
        tap("Calendar")
        action("View timer").assertIsDisplayed()
        ui.onNodeWithText("Start focus", substring = true).assertDoesNotExist()
        ui.onNodeWithText("paused", substring = true).assertIsDisplayed()
        ui.onNodeWithText(title).assertIsDisplayed()
        assertEquals(active.id, timers.state.value.active!!.id)
    }

    @Test fun selectingAnotherMonthStillChecksTodaysConflictsAndRetainsQuietRuleActions() {
        val later = LocalDate.now().withDayOfMonth(10).plusMonths(2)
        val distant = later.atTime(11, 45).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val boundary = System.currentTimeMillis() + 12 * MINUTE + 45_000
        open(listOf(meeting.copy(start = distant, end = distant + HOUR, description = "Private notes #focus"),
            meeting.copy(id = 90, title = "Soon", start = boundary, end = boundary + HOUR)), today = true)
        tap("Month")
        repeat(2) { ui.onNodeWithContentDescription("Next month").performTouchInput { click() } }
        val day = hasContentDescription("$later, 1 event")
        ui.waitUntil(5_000) { ui.onAllNodes(day).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(day).performTouchInput { click() }
        selectMeeting()
        action("Start focus · 12 min").assertIsDisplayed()
        action("Focus - ").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Private notes", substring = true).assertDoesNotExist()
        tap("Start focus · 12 min")
        // The quiet rule's “Focus - Paused” also matches a substring search before the timer starts.
        action("Pause", substring = false).assertIsDisplayed()
        assertEquals(12 * MINUTE, app.timers.state.value.active!!.durationMillis)
        tap("Calendar")
        ui.onNodeWithText(title).assertIsDisplayed()
        action("Focus - ").performScrollTo().assertIsDisplayed()
    }

    @Test fun aDeclinedEventCanBeEditedButDoesNotOfferFocusOrCountdown() {
        open(listOf(meeting.copy(declined = true)))
        selectMeeting()
        ui.onNodeWithText("Start focus", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Count down", substring = true).assertDoesNotExist()
        ui.onNodeWithText("declined event", substring = true).assertIsDisplayed()
        tap("Move or edit")
        assertEquals(Intent.ACTION_EDIT, singleIntent().action)
    }

    @Test fun liveEventRetainsItsIndependentFixedCountdown() {
        val now = System.currentTimeMillis()
        val event = meeting.copy(start = now - 15 * MINUTE, end = now + 60 * MINUTE)
        open(listOf(event), today = true)
        selectMeeting()
        tap("Count down to")
        ui.waitUntil(5_000) { app.timers.state.value.active != null }
        val active = app.timers.state.value.active!!
        assertEquals(TimerKind.EVENT, active.kind)
        assertEquals(event.end, active.endsAt)
        assertFalse(active.canPause)
    }

    private fun pickDate(day: LocalDate) {
        ui.onNodeWithContentDescription("Change copy date").performTouchInput { click() }
        ui.runOnIdle {
            val picker = ShadowDialog.getLatestDialog() as DatePickerDialog
            picker.updateDate(day.year, day.monthValue - 1, day.dayOfMonth)
            picker.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        }
    }

    private fun pickTime(hour: Int, minute: Int, twentyFour: Boolean? = null) {
        ui.onNodeWithContentDescription("Change copy start time").performTouchInput { click() }
        ui.runOnIdle {
            val picker = ShadowDialog.getLatestDialog() as TimePickerDialog
            if (twentyFour != null) assertEquals(twentyFour, shadowOf(picker).is24HourView)
            picker.updateTime(hour, minute)
            picker.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        }
    }

    private fun withClock(setting: String, check: () -> Unit) {
        val resolver = app.contentResolver
        val key = Settings.System.TIME_12_24
        val original = Settings.System.getString(resolver, key)
        try {
            Settings.System.putString(resolver, key, setting)
            check()
        } finally { Settings.System.putString(resolver, key, original) }
    }

    private fun evening(): CalendarEvent {
        val at = tomorrow.withHour(22).withMinute(0).toInstant().toEpochMilli()
        return meeting.copy(start = at, end = at + 45 * MINUTE)
    }

    @Test @Config(qualifiers = "en-rUS-w412dp-h842dp-port-420dpi")
    fun explicit24HourPickerMatchesCopyStartEndAndPreviewInUSLocale() = withClock("24") {
        open(listOf(meeting.copy(end = start + 45 * MINUTE)))
        beginCopy()
        pickTime(22, 0, twentyFour = true)
        render("clock-copy")
        ui.onNodeWithContentDescription("Change copy start time").assertTextEquals("22:00")
        ui.onNodeWithText("Ends 22:45").assertIsDisplayed()
        ui.onNodeWithContentDescription("Copy preview, 22:00 – 22:45").assertIsDisplayed()
        ui.onNodeWithText("Copy · 22:00 – 22:45", useUnmergedTree = true).assertIsDisplayed()
        tap("Review in calendar")
        val at = tomorrow.plusDays(1).withHour(22).withMinute(0).toInstant().toEpochMilli()
        assertCopy(at, at + 45 * MINUTE)
        returnToApp()
        ui.onNode(planned).assertIsDisplayed().assert(hasText("22:00", substring = true))
    }

    @Test @Config(qualifiers = "en-rGB-w392dp-h832dp-port-mdpi")
    fun explicit12HourPickerOverridesA24HourLocale() = withClock("12") {
        open(listOf(meeting.copy(end = start + 45 * MINUTE)))
        beginCopy()
        pickTime(22, 0, twentyFour = false)
        render("clock-twelve")
        ui.onNodeWithContentDescription("Change copy start time")
            .assert(hasText("10:00", substring = true) and hasText("pm", substring = true, ignoreCase = true))
        ui.onNodeWithText("Ends 10:45", substring = true).assertIsDisplayed()
        ui.onNodeWithContentDescription("Copy preview, 10:00", substring = true).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "en-rUS-w412dp-h842dp-port-420dpi")
    fun explicit24HourGridGutterAndEventDescriptionMatchAfterResume() {
        open(listOf(evening()))
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(title)).assert(hasContentDescription("10:00 PM", substring = true))
        withClock("24") {
            returnToApp()
            ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
            render("clock-grid")
            ui.onNode(block(title)).assert(hasContentDescription("22:00 – 22:45", substring = true))
            ui.onNodeWithText("22:00").assertIsDisplayed()
            ui.onNodeWithText("22:00 – 22:45", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test @Config(qualifiers = "en-rUS-w412dp-h842dp-port-420dpi")
    fun explicit24HourEventDetailsShowBothEndsOfTheOccurrence() = withClock("24") {
        open(listOf(evening()))
        selectMeeting()
        render("clock-details")
        ui.onNode(hasText(" – ", substring = true) and hasAnyAncestor(isDialog()))
            .assertIsDisplayed().assert(hasText("22:00 – 22:45", substring = true))
    }

    @Test @Config(qualifiers = "en-rUS-w1280dp-h800dp-land-mdpi")
    fun explicit24HourTimerAgendaNamesTheNextEventTime() = withClock("24") {
        connect(listOf(evening()))
        ui.waitUntil(5_000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        render("clock-agenda")
        ui.onNodeWithText("Next · ", substring = true).assertIsDisplayed().assert(hasText("22:00", substring = true))
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun repeatedHoursHaveDistinctReadableLabelsAtTheirActualInstants() {
        val old = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val zone = ZoneId.systemDefault()
            val local = LocalDate.now().plusDays(1).atTime(11, 45).atZone(zone).toInstant().toEpochMilli()
            open(listOf(meeting.copy(start = local, end = local + 75 * MINUTE)))
            beginCopy()
            pickDate(LocalDate.of(2026, 11, 1))
            pickTime(1, 0)
            tap("Second · GMT-05:00")
            render("tablet-repeat")
            val clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(zone)
            fun label(at: Instant, occurrence: String): Float {
                val node = ui.onNodeWithText("${clock.format(at)}\n$occurrence").assertIsDisplayed()
                val layouts = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertTrue("The $occurrence hour must fit", layouts.single().let {
                    it.lineCount == 2 && !it.hasVisualOverflow && !it.isLineEllipsized(1)
                })
                return node.fetchSemanticsNode().boundsInRoot.top
            }
            val first = Instant.parse("2026-11-01T05:00:00Z")
            val second = Instant.parse("2026-11-01T06:00:00Z")
            assertTrue(label(first, "First") < label(second, "Second"))
            // Tap on the actual grid immediately to the right of each repeated clock.
            fun choose(occurrence: String, offset: String) {
                ui.onNodeWithText("\n$occurrence", substring = true).performTouchInput {
                    click(center + Offset(100.dp.toPx(), 0f))
                }
                ui.onNodeWithContentDescription("Copy preview, ${clock.format(first)} GMT$offset", substring = true)
                    .assertIsDisplayed()
            }
            choose("First", "-04:00")
            choose("Second", "-05:00")
            tap("Review in calendar")
            assertCopy(second.toEpochMilli(), second.toEpochMilli() + 75 * MINUTE)
        } finally { TimeZone.setDefault(old) }
    }

    @Test fun missingTimeIsBlockedAndAnAmbiguousTimeNeedsAnExplicitOccurrence() {
        val old = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val local = LocalDate.now().plusDays(1).atTime(11, 45).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            open(listOf(meeting.copy(start = local, end = local + 75 * MINUTE)))
            beginCopy()
            pickDate(LocalDate.of(2027, 3, 14))
            pickTime(2, 30)
            ui.onNodeWithText("doesn’t exist", substring = true).assertIsDisplayed()
            ui.onNodeWithText("Review in calendar").assertIsNotEnabled()
            pickDate(LocalDate.of(2027, 11, 7))
            pickTime(1, 30)
            ui.onNodeWithText("occurs twice", substring = true).assertIsDisplayed()
            ui.onNodeWithText("Review in calendar").assertIsNotEnabled()
            tap("Second · GMT-05:00")
            val expected = Instant.parse("2027-11-07T06:30:00Z").toEpochMilli()
            action("Review in calendar").performScrollTo().performTouchInput { click() }
            assertCopy(expected, expected + 75 * MINUTE)
        } finally { TimeZone.setDefault(old) }
    }

    @Test fun navigatingAwayFromADraftDuringValidationCannotLaunchTheOldCopy() {
        open(listOf(meeting))
        beginCopy()
        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        provider.onRead = {
            entered.countDown()
            check(proceed.await(5, TimeUnit.SECONDS))
        }
        try {
            tap("Review in calendar")
            ui.waitUntil(5_000) { entered.count == 0L }
            noPlannedSlot()
            tap("Cancel")
        } finally { proceed.countDown() }
        action("Move or edit").assertIsDisplayed()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun revokingAccessBeforeReviewNeverLaunchesTheCalendar() {
        open(listOf(meeting))
        beginCopy()
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        ui.onNodeWithText("Review in calendar").performTouchInput { click() }
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Couldn’t verify", substring = true)
            .fetchSemanticsNodes().isNotEmpty() }
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        assertNull(app.timers.state.value.active)
    }

    @Test fun concurrentBusyEventWarnsAndNewCalendarSelectionDropsTheDraft() {
        val now = System.currentTimeMillis()
        val live = meeting.copy(start = now - 5 * MINUTE, end = now + 60 * MINUTE)
        open(listOf(live, live.copy(calendarId = 2)), today = true)
        val personal = block(title) and hasContentDescription("Personal", substring = true)
        ui.waitUntil(5_000) { ui.onAllNodes(personal).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(personal).performTouchInput { click() }
        ui.onNodeWithText("Personal · On this device").assertIsDisplayed()
        ui.onNodeWithText("Another busy event", substring = true).assertIsDisplayed()
        tap("Copy to…")
        runBlocking { app.timers.selectCalendars(setOf(1)) }
        ui.onNodeWithText("Review in calendar").assertDoesNotExist()
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().size == 1 }
        ui.onNode(personal).assertDoesNotExist()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun reminderNavigationReplacesTheDraftAndShowsTheRequestedTime() {
        val at = tomorrow.plusDays(2).withHour(19).toInstant().toEpochMilli()
        val late = meeting.copy(id = 9, title = "Late call", start = at, end = at + HOUR)
        open(listOf(meeting, late))
        beginCopy()
        ui.activityRule.scenario.onActivity { activity ->
            val original = activity.intent
            val intent = Intent(activity, MainActivity::class.java).setAction(MainActivity.OPEN_CALENDAR)
                .setData(android.net.Uri.parse("calendar:$at"))
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, intent)
            // ActivityScenario identifies its activity by the launch intent during teardown.
            activity.intent = original
        }
        ui.waitUntil(5_000) { ui.onAllNodes(block(late.title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(late.title)).assertIsDisplayed()
        ui.onNodeWithText("Review in calendar").assertDoesNotExist()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test @Config(qualifiers = "w640dp-h390dp-land-mdpi")
    fun shortLandscapeUsesExplicitPlacementAndEscapeReturnsToTheSelection() {
        open(listOf(meeting))
        selectMeeting()
        action("Copy to…").performScrollTo().performTouchInput { click() }
        render("short-copy")
        ui.onNodeWithContentDescription("Copy preview", substring = true).assertDoesNotExist()
        ui.onNodeWithContentDescription("Change copy date").assertIsDisplayed()
        ui.onNodeWithContentDescription("Change copy start time").assertIsDisplayed()
        ui.runOnIdle { ui.activity.window.decorView.requestFocusFromTouch() }
        action("Cancel").performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
            .assertIsFocused().performKeyInput { pressKey(Key.Escape) }
        render("short-escape")
        ui.onNodeWithText("Move or edit").performScrollTo().assertIsDisplayed()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    // The usable area of a 2400 × 1080 phone at 420 dpi after system bars and cutout.
    @Test @Config(qualifiers = "w818dp-h387dp-land-night-420dpi")
    fun largeLandscapeLeavesUsableTimeBelowAllDayAndWholeControlLabels() {
        RuntimeEnvironment.setFontScale(1.75f)
        val begin = tomorrow.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val allDay = meeting.copy(id = 7, title = "Studio day", start = begin, end = begin + 24 * HOUR, allDay = true)
        val review = meeting.copy(title = "Design review · طرح تقویم و مرور برنامه هفته آینده")
        open(listOf(review, allDay))
        val card = block(review.title)
        ui.waitUntil(5_000) { ui.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
        fun checkLabel(text: String) {
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val label = layouts.single()
            assertTrue("$text must fit on one line at ${label.size}, got ${label.lineCount}",
                label.lineCount == 1 && !label.isLineEllipsized(0) && label.getLineEnd(0, visibleEnd = true) == text.length &&
                    label.getLineRight(0) <= label.size.width && label.getLineBottom(0) <= label.size.height)
        }
        render("landscape-large")
        checkLabel("Calendars")
        checkLabel("All day")
        checkLabel("Month")
        val grid = ui.onNode(hasScrollAction() and hasAnyDescendant(card)).fetchSemanticsNode().boundsInRoot
        assertTrue("The timed grid needs room for three 48 dp targets, got $grid",
            grid.height >= 144f * ui.density.density)
        ui.onNode(card).assertIsDisplayed().performTouchInput { click() }
        render("landscape-large-details")
        action("Start focus").assertIsDisplayed()
        action("Move or edit").assertIsDisplayed()
        tap("Copy to…")
        render("landscape-large-copy")
        val reviewButton = action("Review in calendar").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Review must fit before scrolling", reviewButton.height >= 48f * ui.density.density)
        tap("Cancel")
        action("Close").performScrollTo().performTouchInput { click() }
        tap("Month")
        render("landscape-large-month")
        checkLabel("Calendars")
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    // The same 568 × 320 dp phone in landscape loses 48 dp at the side and 24 dp at the top.
    @Test @Config(qualifiers = "w520dp-h296dp-land-night-xhdpi")
    fun shortLandscapeCanSelectATimedMeetingAtDoubleType() = checkShortLandscape(0)

    @Test @Config(qualifiers = "w520dp-h296dp-land-night-xhdpi")
    fun shortLandscapeCanSelectATimedMeetingBelowAllDayOverflowAtDoubleType() = checkShortLandscape(7)

    private fun checkShortLandscape(count: Int) {
        RuntimeEnvironment.setFontScale(2f)
        val begin = tomorrow.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val allDay = (1..count).map { meeting.copy(id = it.toLong(), title = "Release week $it", allDay = true,
            start = begin, end = begin + 24 * HOUR) }
        open(allDay + meeting)
        val refresh = hasContentDescription("Refresh calendar") and isEnabled()
        ui.waitUntil(5_000) { ui.onAllNodes(refresh).fetchSemanticsNodes().isNotEmpty() }
        val card = block(title)
        render("short-landscape-$count")
        checkCompactControls()
        val grid = ui.onAllNodes(hasScrollAction() and hasAnyDescendant(card))
            .fetchSemanticsNodes().minOfOrNull { it.boundsInRoot.height } ?: 0f
        val height = grid / ui.density.density
        assertTrue("The landscape grid with $count all-day events has ${height}dp. A timed event needs 48dp.",
            height >= 48)
        if (count > 0) ui.onNodeWithContentDescription("Show all $count all-day events").assertIsDisplayed()
        val visible = ui.onNode(card).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        if (System.getenv("TIME_LEFT_CALENDAR_EVIDENCE") != null)
            println("Landscape with $count all-day events: ${height}dp grid, ${visible.height / ui.density.density}dp visible meeting")
        assertTrue("Timed meeting needs a visible 48dp target, got $visible",
            minOf(visible.height, visible.width) >= 48 * ui.density.density)
        val noon = ui.onNodeWithText("12:00 PM").assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        noon.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val clock = noon.fetchSemanticsNode().boundsInRoot
        assertTrue("The noon label needs ${layouts.single().size.height}px, got $clock",
            clock.height >= layouts.single().size.height)
        ui.onNode(card).performTouchInput { click() }
        action("Copy to…").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText(title).assertExists()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    private fun crowdedPhoneDay(): List<CalendarEvent> {
        val begin = tomorrow.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val allDay = (1L..7L).map { meeting.copy(id = it, title = "Release week $it", allDay = true,
            start = begin, end = begin + 24 * HOUR) }
        return allDay + (1L..16L).map { meeting.copy(id = 20 + it, title = "Review $it") }
    }

    private fun selectLiveLunch() {
        val now = System.currentTimeMillis()
        val lunch = meeting.copy(title = "Lunch with Mira", start = now - 22 * MINUTE, end = now + 23 * MINUTE)
        val begin = LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val allDay = (1L..3L).map { meeting.copy(id = it, title = "Studio day $it", allDay = true,
            start = begin, end = begin + 24 * HOUR) }
        open(allDay + lunch, today = true)
        ui.waitUntil(5_000) { ui.onAllNodes(block(lunch.title)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(block(lunch.title)).assertIsDisplayed().performTouchInput { click() }
        action("Start focus").assertIsDisplayed()
    }

    private fun recreateSelectedSheet(name: String, qualifiers: String? = null) {
        if (qualifiers != null) RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(2f)
        // Let the restored sheet measure while the fresh provider snapshot is still loading.
        val entered = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val original = provider.onRead
        provider.onRead = {
            original?.invoke()
            entered.countDown()
            check(proceed.await(5, TimeUnit.SECONDS))
        }
        try {
            ui.activityRule.scenario.recreate()
            ui.waitUntil(5_000) { entered.count == 0L }
            ui.mainClock.advanceTimeBy(600)
        } finally {
            provider.onRead = original
            proceed.countDown()
        }
        ui.waitUntil(5_000) { ui.onAllNodes(hasContentDescription("Refresh calendar") and isEnabled())
            .fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        render(name)
        ui.onNode(hasText("Lunch with Mira") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        ui.onNode(hasText("Start focus", substring = true) and hasClickAction()).assertIsDisplayed().assertIsEnabled()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test @Config(qualifiers = "w320dp-h496dp-port-night-xhdpi")
    fun selectedSheetKeepsItsActionsAfterLandscapeAndBackAtDoubleType() {
        RuntimeEnvironment.setFontScale(2f)
        selectLiveLunch()
        render("sheet-before")
        recreateSelectedSheet("sheet-landscape", "w520dp-h296dp-land-night-xhdpi")
        recreateSelectedSheet("sheet-return", "w320dp-h496dp-port-night-xhdpi")
        action("Copy to…").performScrollTo().performTouchInput { click() }
        ui.onNodeWithContentDescription("Change copy start time").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w411dp-h842dp-port-420dpi")
    fun selectedSheetSurvivesLargeTypeChangeAndRotationOnARegularPhone() {
        selectLiveLunch()
        recreateSelectedSheet("sheet-font-change")
        recreateSelectedSheet("sheet-regular-landscape", "w818dp-h387dp-land-420dpi")
        action("Close").performScrollTo().performTouchInput { click() }
        ui.onNodeWithContentDescription("Next day").performTouchInput { click() }
        ui.onNodeWithText("Today").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w568dp-h320dp-land-night-xhdpi")
    fun selectedSheetKeepsTheFocusActionInsideTheLandscapeNavigationBarInset() {
        RuntimeEnvironment.setFontScale(2f)
        selectLiveLunch()
        val right = with(ui.density) { 48.dp.roundToPx() }
        val status = with(ui.density) { 24.dp.roundToPx() }
        val usableRight = ui.runOnIdle {
            val decor = checkNotNull(ShadowDialog.getLatestDialog().window).decorView
            // The modal has its own edge-to-edge window. Apply the same bars as the 568 × 320 dp device.
            decor.dispatchApplyWindowInsets(WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, status, 0, 0))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, right, 0))
                .setVisible(WindowInsets.Type.systemBars(), true).build())
            decor.width - right
        }
        render("sheet-side-inset")
        val bounds = action("Start focus").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        assertTrue("Focus action crosses the safe right edge at ${usableRight}px: $bounds", bounds.right <= usableRight)
        assertTrue("The whole focus action should fit: $bounds", bounds.height >= 48 * ui.density.density)
    }

    @Test @Config(qualifiers = "w320dp-h496dp-port-night-xhdpi")
    fun rotatingTheCrowdedPhoneKeepsTheSameGroupVisibleWithoutRevisitingTheDay() = rotateCrowdedDay(false)

    @Test @Config(qualifiers = "w320dp-h496dp-port-night-xhdpi")
    fun rotatingAfterScrollingToALaterGroupDoesNotResetToTheFirstAppointment() = rotateCrowdedDay(true)

    private fun rotateCrowdedDay(manualScroll: Boolean) {
        RuntimeEnvironment.setFontScale(2f)
        val early = meeting.copy(id = 81, title = "Staff briefing", start = start - 45 * MINUTE, end = start - 40 * MINUTE)
        open(if (manualScroll) crowdedPhoneDay() + early else crowdedPhoneDay())
        val group = hasText("16 events", substring = true) and hasClickAction()
        ui.waitUntil(5_000) { ui.onAllNodes(group).fetchSemanticsNodes().isNotEmpty() }
        if (manualScroll) {
            ui.onNode(block(early.title)).assertIsDisplayed()
            ui.onNode(group).assertIsNotDisplayed().performScrollTo()
        }
        ui.onNode(group).assertIsDisplayed()
        val prefix = if (manualScroll) "rotate-scrolled" else "rotate"
        render("$prefix-portrait")
        RuntimeEnvironment.setQualifiers("w520dp-h296dp-land-night-xhdpi")
        ui.activityRule.scenario.recreate()
        ui.waitUntil(5_000) { ui.onAllNodes(hasContentDescription("Refresh calendar") and isEnabled())
            .fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Show all 7 all-day events").assertIsDisplayed()
        render("$prefix-landscape")
        val bounds = ui.onNode(group).fetchSemanticsNode().boundsInRoot
        assertTrue("The 16-event group needs a visible 48dp target after rotation, got $bounds",
            bounds.height >= 48 * ui.density.density)
        ui.onNode(group).performTouchInput { click() }
        ui.onNode(hasText("Review 1") and hasClickAction()).assertIsDisplayed()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    // A 320 × 568 dp phone after the 24 dp status bar and 48 dp navigation bar.
    @Test @Config(qualifiers = "w320dp-h496dp-port-xhdpi")
    fun shortPhoneWithAllDayOverflowKeepsRoomForTimedEventsAtDoubleType() {
        RuntimeEnvironment.setFontScale(2f)
        open(crowdedPhoneDay())
        val group = hasText("16 events", substring = true) and hasClickAction()
        ui.waitUntil(5_000) { ui.onAllNodes(group).fetchSemanticsNodes().isNotEmpty() }
        render("short-phone-day")
        val grid = ui.onNode(hasScrollAction() and hasAnyDescendant(group)).fetchSemanticsNode().boundsInRoot
        val height = grid.height / ui.density.density
        if (System.getenv("TIME_LEFT_CALENDAR_EVIDENCE") != null) println("Portrait with all-day overflow: ${height}dp grid")
        assertTrue("The timed grid has ${height}dp. It needs room for three 48dp touch targets.", height >= 144)
        ui.onNodeWithContentDescription("Show all 7 all-day events").assertIsDisplayed()
        ui.onNode(group).assertIsDisplayed().performTouchInput { click() }
        ui.onNode(hasText("Review 2") and hasClickAction()).assertIsDisplayed().performTouchInput { click() }
        ui.onNodeWithText("Review 2").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w320dp-h496dp-port-xhdpi")
    fun shortPhoneFutureDateFitsOneLineAndKeepsNavigationAtDoubleType() {
        RuntimeEnvironment.setFontScale(2f)
        open(listOf(meeting))
        ui.waitUntil(5_000) { ui.onAllNodes(block(title)).fetchSemanticsNodes().isNotEmpty() }
        render("short-phone-future")
        val day = tomorrow.format(DateTimeFormatter.ofPattern("MMM d"))
        val full = tomorrow.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy"))
        val layouts = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText(day, substring = true, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val label = layouts.single()
        assertTrue("The future date uses ${label.lineCount} lines at ${label.size}",
            label.lineCount == 1 && !label.isLineEllipsized(0) && label.getLineRight(0) <= label.size.width)
        ui.onNode(hasContentDescription(full) or hasText(full)).assertIsDisplayed()
        checkCompactControls()
        tap("Today")
        action("Now").assertIsDisplayed()
    }

    private fun checkCompactControls() {
        for (name in listOf("Day", "Month", "Today", "Calendars", "Refresh calendar",
            "New event in calendar app", "Previous day", "Next day")) {
            val bounds = ui.onNode((hasText(name) or hasContentDescription(name)) and hasClickAction())
                .assertIsDisplayed().assertIsEnabled().fetchSemanticsNode().boundsInRoot
            assertTrue("$name needs a 48dp target, got $bounds", minOf(bounds.width, bounds.height) >= 48 * ui.density.density)
        }
    }

    @Test @Config(qualifiers = "w320dp-h568dp-port-night-mdpi")
    fun largePhoneTypeCanReachAllCopyControlsWithoutClippingTheReviewAction() {
        RuntimeEnvironment.setFontScale(1.75f)
        open(listOf(meeting))
        selectMeeting()
        render("small-details")
        action("Start focus").performScrollTo().assertIsDisplayed()
        action("Copy to…").performScrollTo().performTouchInput { click() }
        render("small-copy")
        ui.onNodeWithContentDescription("Change copy date").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Change copy start time").performScrollTo().assertIsDisplayed()
        action("Review in calendar").performScrollTo().assertIsDisplayed()
        val layout = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText("Review in calendar", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        render("small-review")
        val result = layout.single()
        assertFalse("Review action overflows ${result.size} w=${result.didOverflowWidth} h=${result.didOverflowHeight}",
            result.hasVisualOverflow)
        tap("Review in calendar")
        val expected = tomorrow.plusDays(1).toInstant().toEpochMilli()
        assertCopy(expected, expected + 75 * MINUTE)
        returnToApp()
        render("small-planned")
        ui.onNode(planned).assertIsDisplayed()
        val view = action("View time").assertIsDisplayed().fetchSemanticsNode().touchBoundsInRoot
        assertTrue("The whole View time target should fit: $view", view.height >= 48 * ui.density.density)
        ui.onNodeWithContentDescription("Dismiss planned slot").assertIsDisplayed().performTouchInput { click() }
        noPlannedSlot()
    }

    @Test fun aScrollGestureOnTheDraftNeverChangesItsTimeOrCreatesAnEvent() {
        open(listOf(meeting))
        beginCopy()
        ui.onNodeWithContentDescription("Copy preview", substring = true).performTouchInput { swipeUp() }
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        tap("Review in calendar")
        val expected = tomorrow.plusDays(1).toInstant().toEpochMilli()
        assertCopy(expected, expected + 75 * MINUTE)
    }
}
