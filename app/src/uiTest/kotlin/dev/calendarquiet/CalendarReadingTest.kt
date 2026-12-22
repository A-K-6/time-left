package dev.calendarquiet

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.Settings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import androidx.test.platform.app.InstrumentationRegistry
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.timer.TimerCoordinator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

// Usable height of the 320 × 568 dp phone after the status and navigation bars.
private const val compact = "en-rUS-w320dp-h496dp-port-night-xhdpi"
private const val persian = "fa-rIR-ldrtl-w320dp-h496dp-port-night-xhdpi"
private const val invitation = "Studio planning · مرور طرح و برنامه هفته آینده — schedule, deadlines and the revised agenda " +
    "for teams working in London, Tehran and New York · هماهنگی جلسه با همکاران طراحی و برنامه‌ریزی تقویم"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h842dp-port-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarReadingTest : CalendarActivityFixture() {
    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.now(zone).plusDays(5)
    private val start = day.atTime(15, 45).atZone(zone).toInstant().toEpochMilli()
    private val selected = CalendarEvent(41, 1, "Lunch with Mira", "Private notes", start, start + 70 * MINUTE)
    private val dialog = hasAnyAncestor(isDialog())
    private val titleControl = (hasContentDescription("title", substring = true, ignoreCase = true) or
        hasText("title", substring = true, ignoreCase = true)) and hasClickAction() and dialog
    private var previousClock: String? = null

    @After fun resetClock() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, previousClock)
    }

    private fun open(event: CalendarEvent, others: List<CalendarEvent> = emptyList(), use24: Boolean = true,
        select: Boolean = true, source: String = "Studio") {
        previousClock = Settings.System.getString(app.contentResolver, Settings.System.TIME_12_24)
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, if (use24) "24" else "12")
        connect(listOf(event) + others, workName = source)
        ui.activityRule.scenario.onActivity { activity ->
            val original = activity.intent
            val intent = Intent(activity, MainActivity::class.java).setAction(MainActivity.OPEN_CALENDAR)
                .setData(Uri.parse("calendar:${event.start}"))
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, intent)
            activity.intent = original
        }
        val tile = block(event.title)
        ui.waitUntil(5_000) { ui.onAllNodes(tile).fetchSemanticsNodes().isNotEmpty() }
        val card = ui.onNode(tile).assertIsDisplayed()
        if (select) {
            card.performTouchInput { click() }
            ui.waitUntil(5_000) { ui.onAllNodes(hasText("Start focus", substring = true) and dialog)
                .fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun denseDayKeepsBothOverscanEdgesAndTheSpanningEventDuringPans() {
        val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val spanning = selected.copy(title = "Spanning appointment", start = midnight, end = end)
        val slots = (midnight until end step 10 * MINUTE).mapIndexed { index, at ->
            selected.copy(id = 100L + index, title = "Slot #${100 + index}", start = at, end = at + 30 * MINUTE)
        }
        val noon = slots[72]
        open(noon, slots - noon + spanning, select = false)
        val grid = ui.onNode(hasScrollAction() and hasAnyDescendant(block(spanning.title)))
        fun checkVisible(): Float {
            val viewport = grid.fetchSemanticsNode()
            val offset = viewport.config[SemanticsProperties.VerticalScrollAxisRange].value()
            val px = with(ui.density) { 1.75.dp.toPx() }
            val first = offset / px - 60
            val last = (offset + viewport.boundsInRoot.height) / px + 60
            val expected = slots.filter {
                (it.end - midnight) / MINUTE >= first && (it.start - midnight) / MINUTE <= last
            }.map { it.title }.toSet()
            val actual = ui.onAllNodes(block("Slot #")).fetchSemanticsNodes().map {
                it.config[SemanticsProperties.ContentDescription].single().substringBefore(",")
            }.toSet()
            assertEquals("Slots in the viewport plus one hour on either side", expected, actual)
            ui.onNode(block(spanning.title)).assertIsDisplayed()
            return offset
        }
        val before = checkVisible()
        grid.performTouchInput { swipe(center, center - Offset(0f, 180.dp.toPx()), 600) }
        val after = checkVisible()
        assertTrue(after > before)
        render("dense-pan")
        grid.performTouchInput { swipe(center, center + Offset(0f, 120.dp.toPx()), 600) }
        assertTrue(checkVisible() < after)
    }

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    private fun busy(at: Long) = selected.copy(id = 42, title = "Confidential planning", start = at, end = at + HOUR)
    private fun overlap() = busy(System.currentTimeMillis() - 10 * MINUTE).copy(id = 43, title = "Private call")

    private fun longHeading(name: String) {
        RuntimeEnvironment.setFontScale(2f)
        open(selected.copy(title = invitation), listOf(overlap(), busy(System.currentTimeMillis() + 19 * MINUTE + 45_000)),
            use24 = false)
        render(name)
        val heading = ui.onNode(hasText(invitation) and dialog, useUnmergedTree = true).assertIsDisplayed().layout()
        assertTrue("The identifying words should fit",
            heading.getLineEnd(heading.lineCount - 1, visibleEnd = true) >= "Studio planning".length)
        ui.onNode((hasText(invitation) or hasContentDescription(invitation, substring = true)) and dialog).assertIsDisplayed()
        // A live focus end or busy limit can coincide with either clock at some times of day.
        val period = hasText(day.format(DateTimeFormatter.ofPattern("EEE, MMM d")), substring = true) and
            hasText("3:45", substring = true) and hasText("4:55", substring = true)
        val labels = listOf("date and time" to period, "source" to hasText("Studio ·", substring = true),
            "warning" to hasText("overlap", substring = true, ignoreCase = true))
        val clipped = labels.mapNotNull { (label, matcher) ->
            val text = ui.onNode(matcher and dialog, useUnmergedTree = true)
            val layout = text.layout()
            val height = text.fetchSemanticsNode().boundsInRoot.height
            if (height + 1 >= layout.size.height && !layout.isLineEllipsized(layout.lineCount - 1)) null
            else "$label $height/${layout.size.height}px"
        }
        val focus = ui.onNode(hasText("Start focus · 19 min") and hasClickAction()).assertIsEnabled().fetchSemanticsNode()
        val height = focus.boundsInRoot.height / ui.density.density
        assertTrue("Before scrolling, clipped metadata $clipped, visible focus height ${height}dp",
            clipped.isEmpty() && height >= 48 && focus.boundsInRoot.height >= focus.size.height - 1)
        ui.onNode(titleControl).assertIsDisplayed()
        val range = ui.onNode(period and dialog, useUnmergedTree = true).layout()
        val text = range.layoutInput.text.text
        for (clock in listOf("3:45", "4:55")) {
            val at = text.indexOf(clock)
            assertEquals("Keep $clock and its PM suffix on one line",
                range.getLineForOffset(at), range.getLineForOffset(text.indexOf("PM", at)))
        }
    }

    @Test @Config(qualifiers = compact)
    fun longTitleLeavesRoomForTheWarningAndFocusOnTheSmallPhone() = longHeading("long-320")

    @Test fun longTitleIsReadableAndExpandableOnTheRegularPhone() = longHeading("long-411")

    @Test @Config(qualifiers = compact)
    fun draggingTheHandleDismissesWhileTheBodyScrollsIndependently() {
        RuntimeEnvironment.setFontScale(2f)
        open(selected.copy(title = invitation))
        val surface = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss) and dialog)
        val heading = ui.onNode(hasText(invitation) and dialog)
        heading.performTouchInput { click() }
        surface.performTouchInput { swipeUp() }
        ui.onNodeWithText("Copy to…").assertIsDisplayed()
        surface.performTouchInput { swipe(Offset(center.x, height * .3f), Offset(center.x, height * .85f)) }
        heading.assertIsDisplayed()
        surface.performTouchInput { swipe(Offset(center.x, 24.dp.toPx()), Offset(center.x, 128.dp.toPx())) }
        ui.onNode(isDialog()).assertDoesNotExist()
        ui.onNode(block(invitation)).assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test @Config(qualifiers = compact)
    fun overflowCanBeReadByKeyboardCollapsedByTouchAndCopiedInFull() {
        RuntimeEnvironment.setFontScale(2f)
        open(selected.copy(title = invitation))
        val heading = ui.onNode(hasText(invitation) and dialog, useUnmergedTree = true)
        val expand = ui.onNode(titleControl).assertIsDisplayed()
        fun spokenLabel() = ui.onNode(titleControl).fetchSemanticsNode().config.let { node ->
            node.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.joinToString().ifBlank {
                node[SemanticsProperties.Text].joinToString()
            }
        }
        val expandLabel = spokenLabel()
        val target = expand.fetchSemanticsNode().touchBoundsInRoot
        assertTrue("Title toggle needs a full target: $target", minOf(target.width, target.height) >= 48 * ui.density.density)
        val compactLines = heading.layout().lineCount
        ui.runOnIdle { ShadowDialog.getLatestDialog().window!!.decorView.requestFocusFromTouch() }
        expand.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        render("expanded-title")
        val full = heading.layout()
        assertNotEquals("The spoken action must change when expanded", expandLabel, spokenLabel())
        assertTrue("All title lines must be available", full.lineCount > compactLines && !full.isLineEllipsized(full.lineCount - 1))
        assertEquals(invitation.length, full.getLineEnd(full.lineCount - 1))
        ui.onNode(titleControl).performScrollTo().assertIsDisplayed().performTouchInput { click() }
        assertEquals(expandLabel, spokenLabel())
        assertEquals(compactLines, heading.layout().lineCount)
        ui.onNodeWithText("Copy to…").performScrollTo().performTouchInput { click() }
        val review = hasText("Review in calendar") and hasClickAction() and isEnabled()
        ui.waitUntil(5_000) { ui.onAllNodes(review).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(review).performScrollTo().performTouchInput { click() }
        val insert = singleIntent()
        assertEquals(Intent.ACTION_INSERT, insert.action)
        assertEquals(invitation, insert.getStringExtra(CalendarContract.Events.TITLE))
        assertFalse(insert.hasExtra(CalendarContract.Events.DESCRIPTION))
    }

    private fun checkShorterOffer(use24: Boolean) {
        // The minute displayed for the competitor differs from the rounded 19-minute focus end.
        val now = System.currentTimeMillis()
        val next = busy((now / MINUTE + 20) * MINUTE + now % MINUTE / 2)
        open(selected, listOf(overlap(), next), use24)
        render(if (use24) "busy-limit" else "busy-limit-twelve")
        ui.onNodeWithText("Start focus · 19 min").assertIsDisplayed()
        ui.onNodeWithText("overlap", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Before this event", substring = true).assertIsDisplayed()
        ui.onNode(hasText(next.title, substring = true) or hasContentDescription(next.title, substring = true))
            .assertDoesNotExist()
        val clock = DateTimeFormatter.ofPattern(if (use24) "HH:mm" else "h:mm a")
        val time = Instant.ofEpochMilli(next.start).atZone(zone).format(clock)
        ui.onNodeWithText("Next busy time at $time", substring = true).assertIsDisplayed()
    }

    @Test fun aCompetingStartExplainsTheShorterOfferEvenDuringAnotherMeeting() = checkShorterOffer(true)
    @Test fun theLimitAlsoRespectsTheTwelveHourClock() = checkShorterOffer(false)

    @Test fun aPresetLengthOfferNeedsNoBusyLimitOrTitleToggle() {
        open(selected, listOf(busy(System.currentTimeMillis() + 35 * MINUTE)))
        ui.onNodeWithText("Start focus · 25 min").assertIsDisplayed()
        ui.onNodeWithText("Next busy", substring = true).assertDoesNotExist()
        ui.onNode(titleControl).assertDoesNotExist()
        ui.onNodeWithText("Copy to…").assertIsDisplayed()
    }

    @Test fun aTieAtTheSelectedStartIsNotACompetingLimit() {
        val at = System.currentTimeMillis() + 9 * MINUTE + 45_000
        open(selected.copy(start = at, end = at + HOUR), listOf(busy(at)))
        ui.onNodeWithText("Start focus · 9 min").assertIsDisplayed()
        ui.onNodeWithText("Next busy", substring = true).assertDoesNotExist()
    }

    // Logical strings can be correct even when their glyph runs appear in reverse order.
    private fun TextLayoutResult.assertLeftOf(first: String, second: String) {
        val text = layoutInput.text.text
        fun x(token: String) = getBoundingBox(text.indexOf(token)).center.x
        assertTrue("In '$text', '$first' is at x=${x(first)} and '$second' is at x=${x(second)}",
            x(first) < x(second))
    }

    // BasicText can reconstruct a different paragraph for accessibility than the one it draws.
    // On these single-line labels, check the first word boundary against the real window too.
    private fun SemanticsNodeInteraction.drawnLabel(): TextLayoutResult {
        val result = layout()
        val text = result.layoutInput.text.text
        val space = result.getBoundingBox(text.indexOf(' '))
        val bounds = fetchSemanticsNode().boundsInWindow
        val x = (bounds.left + space.center.x - result.getLineLeft(0)).toInt()
        val pixels = ui.runOnIdle {
            val window = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window ?: ui.activity.window
            window.decorView.drawToBitmap()
        }
        val background = pixels.getPixel(x, bounds.top.toInt())
        assertTrue("A glyph occupies the expected space after '${text.substringBefore(' ')}' at x=$x in '$text'",
            (bounds.top.toInt() until bounds.bottom.toInt()).all { y -> pixels.getPixel(x, y) == background })
        return result
    }

    private val lunchAt = day.atTime(13, 0).atZone(zone).toInstant().toEpochMilli()
    private val lunch = selected.copy(start = lunchAt, end = lunchAt + 45 * MINUTE)

    // A caret at a bidi boundary has two positions. Select each glyph's own visual range.
    private fun TextLayoutResult.glyphCenters(token: String): List<Float> {
        val start = layoutInput.text.text.indexOf(token)
        assertTrue(start >= 0)
        return (start until start + token.length).map { getPathForRange(it, it + 1).getBounds().center.x }
    }

    @Test @Config(qualifiers = "en-rUS-w1280dp-h744dp-land-xhdpi")
    fun numericIdentifierAfterPersianKeepsItsOrderInDetailsAndOnTheTimeline() {
        val title = "Design critique · طرح و مرور برنامه · 24-2"
        open(lunch.copy(title = title), select = false)
        ui.onNode(block(title)).performTouchInput { click() }
        ui.onNodeWithText("Copy to…").assertIsDisplayed()
        render("mixed-numeric-identifier")
        ui.onNodeWithText(title).assertIsDisplayed()
        assertEquals(title, provider.events.single().title)
        val tile = hasAnyAncestor(block(title))
        fun positions(location: SemanticsMatcher): List<Float> {
            val label = hasText("Design critique", substring = true) and location
            return ui.onNode(label, useUnmergedTree = true).assertIsDisplayed().layout().glyphCenters("24-2")
        }
        val details = positions(!tile)
        val timeline = positions(tile)
        ui.onNodeWithText("Copy to…").performTouchInput { click() }
        val review = hasText("Review in calendar") and isEnabled()
        ui.waitUntil(5_000) { ui.onAllNodes(review).fetchSemanticsNodes().isNotEmpty() }
        val preview = positions(hasText("Copy $title"))
        render("mixed-numeric-copy")
        ui.onNode(review).performTouchInput { click() }
        assertEquals(title, singleIntent().getStringExtra(CalendarContract.Events.TITLE))
        assertTrue("Expected increasing glyph centers for 24-2 in details=$details and timeline=$timeline",
            listOf(details, timeline).all { xs -> xs.zipWithNext().all { (left, right) -> left < right } })
        assertTrue("Expected 24-2 in the copy preview, got $preview", preview.zipWithNext().all { (a, b) -> a < b })
    }

    @Test @Config(qualifiers = "en-rUS-w1280dp-h744dp-land-xhdpi")
    fun isoDateAfterPersianKeepsItsOrderAndOriginalAgendaLabel() {
        val title = "برنامه · 2026-12-24"
        val now = System.currentTimeMillis()
        connect(listOf(lunch.copy(title = title, start = now - MINUTE, end = now + 30 * MINUTE)))
        ui.waitUntil(5_000) { ui.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        val heading = ui.onNodeWithText(title, useUnmergedTree = true).assertIsDisplayed()
        assertEquals(listOf(title), heading.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text })
        ui.onNodeWithContentDescription("Move or edit $title in calendar app").assertIsDisplayed()
        val positions = heading.layout().glyphCenters("2026-12-24")
        render("mixed-iso-agenda")
        assertTrue("Expected 2026-12-24 in the agenda, got $positions", positions.zipWithNext().all { (a, b) -> a < b })
    }

    @Test @Config(qualifiers = compact)
    fun anEnglishPhoneKeepsTheMixedHeadingAndCopyLabelInOrder() {
        val title = "Design review · مرور طرح"
        open(lunch.copy(title = title))
        val heading = ui.onNode(hasText(title) and dialog, useUnmergedTree = true)
        assertEquals(ResolvedTextDirection.Ltr, heading.drawnLabel().getParagraphDirection(0))
        ui.onNodeWithText("Copy to…", useUnmergedTree = true).drawnLabel().assertLeftOf("to", "…")
    }

    @Test @Config(qualifiers = persian)
    fun rtlGridMirrorsTheGutterButReadsFromTheStartToTheEndTime() {
        open(lunch, select = false)
        val bounds = ui.onNode(block(lunch.title)).fetchSemanticsNode().boundsInRoot
        assertTrue("Gutter should be on the right", bounds.left < ui.activity.window.decorView.width - bounds.right)
        render("rtl-grid")
        ui.onNodeWithText("13:45", substring = true, useUnmergedTree = true).assertIsDisplayed()
            .layout().assertLeftOf("13:00", "13:45")
    }

    @Test @Config(qualifiers = persian)
    fun rtlDetailsKeepAChronologicalRangeBesideThePersianDate() {
        open(lunch)
        render("rtl-details")
        val range = hasText("13:00", substring = true) and hasText("13:45", substring = true)
        ui.onNode(range and dialog, useUnmergedTree = true)
            .assertIsDisplayed().layout().assertLeftOf("13:00", "13:45")
    }

    @Test @Config(qualifiers = persian)
    fun rtlCopyActionKeepsTheEllipsisAfterTheWords() {
        open(lunch)
        ui.onNodeWithText("Copy to…", useUnmergedTree = true).assertIsDisplayed().drawnLabel().assertLeftOf("to", "…")
    }

    @Test @Config(qualifiers = persian)
    fun rtlCopyKeepsTheCountBeforeTheAllDayConflictLabel() {
        val at = day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        open(lunch, listOf(busy(at).copy(allDay = true, end = at + 24 * HOUR)))
        ui.onNodeWithText("Copy to…").performTouchInput { click() }
        val conflict = ui.onNodeWithText("1 busy all-day event").performScrollTo().assertIsDisplayed()
        render("rtl-copy")
        conflict.drawnLabel().assertLeftOf("1", "busy")
    }

    @Test @Config(qualifiers = persian)
    fun rtlSheetKeepsAnEnglishLedMixedTitleInItsOwnDirection() {
        open(lunch.copy(title = "Design review · مرور طرح"))
        render("rtl-mixed")
        val title = ui.onNode(hasText("Design review · مرور طرح") and dialog, useUnmergedTree = true)
        assertEquals(ResolvedTextDirection.Ltr, title.drawnLabel().getParagraphDirection(0))
    }

    @Test fun anEnglishSheetKeepsAPersianLedMixedTitleInItsOwnDirection() {
        open(lunch.copy(title = "مرور طرح · Design review"))
        val title = ui.onNode(hasText("مرور طرح · Design review") and dialog, useUnmergedTree = true)
        render("ltr-mixed")
        assertEquals(ResolvedTextDirection.Rtl, title.drawnLabel().getParagraphDirection(0))
    }

    private fun showPartiallyVisibleGroup(source: String = "Studio") {
        val groupAt = lunchAt + 50 * MINUTE
        val calls = (1L..9L).map { busy(groupAt).copy(id = it, title = "Team $it", end = groupAt + 90 * MINUTE) }
        open(lunch, calls, select = false, source = source)
        val count = hasText("9 events")
        val group = ui.onNode(count and hasClickAction()).fetchSemanticsNode()
        val grid = ui.onNode(hasScrollAction() and hasAnyDescendant(count))
        // Put the middle of the long group at the lower edge as it passes behind navigation.
        val pan = group.positionInRoot.y + group.size.height / 2f - grid.fetchSemanticsNode().boundsInRoot.bottom
        grid.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, pan) }
        ui.onNode(count).assertIsDisplayed()
    }

    @Test @Config(qualifiers = persian)
    fun rtlGridKeepsTheNumberBeforeTheGroupLabel() {
        showPartiallyVisibleGroup()
        ui.onNodeWithText("9 events", useUnmergedTree = true).assertIsDisplayed().drawnLabel().assertLeftOf("9", "events")
    }

    @Test @Config(qualifiers = persian)
    fun rtlGroupRowsKeepTheRangeInOrderBesideAPersianCalendarName() {
        showPartiallyVisibleGroup("شخصی")
        ui.onNodeWithText("9 events").performTouchInput { click() }
        val label = hasText("شخصی", substring = true) and hasText("13:50", substring = true) and dialog
        render("rtl-group-list")
        ui.onAllNodes(label, useUnmergedTree = true).onFirst().assertIsDisplayed().layout().assertLeftOf("13:50", "15:20")
    }

    @Test @Config(qualifiers = compact)
    fun englishGridKeepsTheNumberBeforeTheGroupLabel() {
        showPartiallyVisibleGroup()
        ui.onNodeWithText("9 events", useUnmergedTree = true).assertIsDisplayed().drawnLabel().assertLeftOf("9", "events")
    }

    @Test @Config(qualifiers = persian)
    fun rtlGridKeepsViewWholeAtTheViewportEdge() {
        showPartiallyVisibleGroup()
        render("rtl-group")
        val label = ui.onNodeWithText("View", useUnmergedTree = true).assertIsDisplayed()
        val visible = label.fetchSemanticsNode().boundsInRoot.height
        val full = label.layout().size.height
        assertTrue("Only $visible of ${full}px of the View label is visible", visible + 1 >= full)
    }

    private fun startSelectedFocus(): TimerCoordinator {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        ShadowAlarmManager.setAutoSchedule(false)
        // Robolectric omits BOOT_COUNT. Reopen the coordinator after seeding the Android
        // setting so the real duration uses the emulator's controllable elapsed clock.
        val application = app
        Settings.Global.putInt(application.contentResolver, Settings.Global.BOOT_COUNT, 7)
        application.timers.nearby.close()
        ReflectionHelpers.setField(application, "timers\$delegate", lazy { TimerCoordinator(application) })
        open(selected, listOf(busy(System.currentTimeMillis() + MINUTE + 45_000)))
        ui.onNodeWithText("Start focus · 1 min").assertIsDisplayed().performTouchInput { click() }
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Pause").fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(hasText("Calendar") and hasClickAction()).performTouchInput { click() }
        ui.onNodeWithText("View timer").assertIsDisplayed()
        return application.timers
    }

    @Test fun pausedFocusDoesNotExpireAtTheOriginalDeadline() {
        val timers = startSelectedFocus()
        val active = checkNotNull(timers.state.value.active)
        runBlocking { timers.pauseOrResume(active.id) }
        val paused = timers.state.value
        ui.onNodeWithText("Focus · paused", substring = true).assertIsDisplayed()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        ui.mainClock.advanceTimeBy(2_000)
        ui.onNodeWithText("Focus · paused", substring = true).assertIsDisplayed()
        assertEquals(paused, timers.state.value)
    }

    @Test fun theVisibleSelectionSettlesFocusOnceWithoutAnExactAlarmOrLeavingCalendar() {
        val timers = startSelectedFocus()
        render("active")
        assertSettledOnce(timers, "past-deadline")
        ui.onNode(hasText(selected.title) and dialog).assertIsDisplayed()
    }

    @Test fun anOpenCopyDraftSettlesFocusWithoutLeavingOrResettingTheDraft() {
        val timers = startSelectedFocus()
        ui.onNodeWithText("Copy to…").performScrollTo().performTouchInput { click() }
        val draft = ui.onNodeWithText("Copy ${selected.title}").assertIsDisplayed()
        val time = ui.onNodeWithContentDescription("Change copy start time")
        val before = time.fetchSemanticsNode().config[SemanticsProperties.Text]
        render("copy-before-expiry")
        assertSettledOnce(timers, "copy-after-expiry")
        draft.assertIsDisplayed()
        assertEquals(before, time.fetchSemanticsNode().config[SemanticsProperties.Text])
        ui.onNodeWithText("Review in calendar").assertIsEnabled()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
    }

    @Test fun browsingAfterClosingDetailsSettlesFocusWithoutAnAlarm() {
        val timers = startSelectedFocus()
        ui.onNodeWithText("Close").performScrollTo().performTouchInput { click() }
        ui.onNodeWithText("View timer").assertDoesNotExist()
        ui.onNode(block(selected.title)).assertIsDisplayed()
        assertSettledOnce(timers, "day-after-expiry")
        ui.onNode(block(selected.title)).assertIsDisplayed()
        ui.onNode(hasText(selected.title) and dialog).assertDoesNotExist()
    }

    private fun assertSettledOnce(timers: TimerCoordinator, name: String) {
        val before = timers.state.value
        val active = checkNotNull(before.active)
        assertTrue("Expected an elapsed timer, boot ${timers.bootCount()}", active.usesElapsedClock(timers.bootCount()))
        val left = active.elapsedDeadline!! - SystemClock.elapsedRealtime()
        ShadowSystemClock.advanceBy(Duration.ofMillis(left + 1_200))
        ui.mainClock.advanceTimeBy(2_000)
        runBlocking { withTimeoutOrNull(1_000) { timers.state.first { it.active == null } } }
        render(name)
        val after = timers.state.value
        val saved = timers.store.read()
        val zero = ui.onNodeWithText("Focus · 00:00").isDisplayed()
        val view = ui.onNodeWithText("View timer").isDisplayed()
        assertTrue("Past deadline with Focus · 00:00=$zero, View timer=$view, active=${after.active != null}, " +
            "persisted active=${saved.active != null}, persisted credits=${saved.focusFinishedAt.size - before.focusFinishedAt.size}, " +
            "credits=${after.focusFinishedAt.size - before.focusFinishedAt.size}", !zero && !view && after.active == null)
        assertEquals(active.id, after.completed?.id)
        assertEquals(before.focusFinishedAt.size + 1, after.focusFinishedAt.size)
        assertNull(saved.active)
        assertEquals(active.id, saved.completed?.id)
        assertEquals(after.focusFinishedAt, saved.focusFinishedAt)
        runBlocking { timers.refresh() } // The late platform refresh must not credit this focus again.
        assertEquals(after.focusFinishedAt, timers.state.value.focusFinishedAt)
        assertEquals(saved.focusFinishedAt, timers.store.read().focusFinishedAt)
    }
}
