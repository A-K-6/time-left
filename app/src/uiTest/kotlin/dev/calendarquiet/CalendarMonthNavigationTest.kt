package dev.calendarquiet

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.HOUR
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val shortLandscape = "en-rUS-w520dp-h296dp-land-night-xhdpi"
private const val narrow = "en-rUS-w336dp-h680dp-port-xhdpi"
private const val phone = "en-rUS-w360dp-h720dp-port-xhdpi"
private const val regular = "en-rUS-w411dp-h842dp-port-420dpi"

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h496dp-port-night-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarMonthNavigationTest : CalendarActivityFixture() {
    private val today = LocalDate.now()
    private val month = YearMonth.from(today)
    private val last = month.atEndOfMonth()
    private val sunday = month.atDay(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
    private val monthLabel = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
    private val dayLabel = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)
    private val list = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)
    private val refresh = hasContentDescription("Refresh calendar") and isEnabled()

    private fun allDay(date: LocalDate, title: String): CalendarEvent {
        val start = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return CalendarEvent(date.toEpochDay(), 1, title, "", start, start + 24 * HOUR, allDay = true)
    }

    private fun ready() {
        ui.waitUntil(5_000) { ui.onAllNodes(refresh).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }

    private fun open(vararg events: CalendarEvent, scale: Float = 2f) {
        RuntimeEnvironment.setFontScale(scale)
        connect(events.toList(), workName = "Studio")
        val tab = hasText("Calendar") and hasClickAction()
        ui.waitUntil(5_000) { ui.onAllNodes(tab).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(tab).performTouchInput { click() }
        ready()
        ui.onNodeWithContentDescription(today.format(dayLabel)).assertIsDisplayed()
    }

    private fun activate(button: SemanticsNodeInteraction, key: Key? = null) {
        button.assertIsDisplayed()
        if (key == null) button.performTouchInput { click() }
        else {
            ui.runOnIdle { ui.activity.window.decorView.requestFocusFromTouch() }
            button.performSemanticsAction(SemanticsActions.RequestFocus)
                .assertIsFocused().performKeyInput { pressKey(key) }
        }
        ready()
    }

    private fun showMonth(keyboard: Boolean = false) {
        activate(ui.onNode(hasText("Month") and hasClickAction()), if (keyboard) Key.M else null)
        ui.onNodeWithContentDescription(month.format(monthLabel)).assertIsDisplayed()
    }

    private fun cell(day: LocalDate) = block("$day,")

    // assertIsDisplayed also succeeds for the sliver of a cell left at the viewport edge.
    private fun SemanticsNode.fullyVisible() = size.height > 0 && boundsInRoot.height >= size.height - 1f

    private fun firstWeekProblem(expected: YearMonth): String? {
        ui.onNodeWithContentDescription(expected.format(monthLabel)).assertIsDisplayed()
        val cells = ui.onAllNodes(block("$expected-")).fetchSemanticsNodes()
        fun SemanticsNode.dateLabel() = config[SemanticsProperties.ContentDescription].single().substringBefore(',')
        val days = cells.filter { it.fullyVisible() }.map { it.dateLabel() }
        val labels = ui.onAllNodes(hasAnyAncestor(list) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
            useUnmergedTree = true).fetchSemanticsNodes().filter { it.fullyVisible() }
            .map { it.config[SemanticsProperties.Text].single().text }.filter { it.length == 1 && it[0] in "SMTWF" }
        val firstWeek = (1..(7 - expected.atDay(1).dayOfWeek.value % 7)).map { expected.atDay(it).toString() }
        if (days.containsAll(firstWeek) && labels.joinToString("") == "SMTWTFS") return null
        val partial = cells.filter { !it.fullyVisible() && it.boundsInRoot.height > 0 }.map { it.dateLabel() }
        return "$expected fully visible days $days, clipped days $partial, weekday header $labels"
    }

    private fun agenda(title: String) {
        ui.onNode(list).performScrollToNode(hasText(title))
        ui.onNodeWithText(title).performScrollTo().assertIsDisplayed()
        assertFalse("The agenda must be scrolled past the first week", ui.onNodeWithText("W").isDisplayed())
    }

    private fun navigateBothWays(keyboard: Boolean) {
        val next = month.plusMonths(1)
        open(allDay(today, "Studio day"), allDay(next.atDay(1), "Year planning"))
        showMonth(keyboard)
        agenda("Studio day")
        val input = if (keyboard) "keys" else "touch"
        val key = if (keyboard) Key.Enter else null
        render("month-$input-agenda")
        activate(ui.onNodeWithContentDescription("Next month"), key)
        render("month-$input-next")
        val forward = firstWeekProblem(next)
        agenda("Year planning")
        activate(ui.onNodeWithContentDescription("Previous month"), key)
        render("month-$input-previous")
        val back = firstWeekProblem(month)
        activate(ui.onNode(hasText("Day") and hasClickAction()))
        ui.onNodeWithContentDescription(month.atDay(1).format(dayLabel)).assertIsDisplayed()
        val problems = listOfNotNull(forward, back)
        assertTrue("After $input navigation expected the weekday header and first week. $problems", problems.isEmpty())
    }

    @Test fun monthButtonsReturnFromTheAgendaToTheFirstWeek() = navigateBothWays(false)

    @Test @Config(qualifiers = shortLandscape)
    fun focusedMonthButtonsReturnFromTheAgendaToTheFirstWeek() = navigateBothWays(true)

    private fun openOn(date: LocalDate, keyboard: Boolean = false) {
        open(allDay(date, "Studio day"))
        val delta = date.dayOfMonth - today.dayOfMonth
        repeat(abs(delta)) {
            ui.onNodeWithContentDescription(if (delta > 0) "Next day" else "Previous day").performClick()
        }
        ui.onNodeWithContentDescription(date.format(dayLabel)).assertIsDisplayed()
        showMonth(keyboard)
    }

    private fun expectSelection(name: String, date: LocalDate = last, keyboard: Boolean = false) {
        openOn(date, keyboard)
        render(name)
        val day = ui.onNode(block("$date, 1 event")).fetchSemanticsNode()
        assertTrue("Month opened on $date but only ${day.boundsInRoot.height} of ${day.size.height} px are visible",
            day.fullyVisible())
    }

    @Test fun tappingTheLastDateOpensItsAllDayEvent() {
        openOn(last)
        ui.onNode(cell(last)).performScrollTo().performTouchInput { click() }
        ui.onNodeWithContentDescription(last.format(dayLabel)).assertIsDisplayed()
        ui.onNode(hasText("Studio day") and hasClickAction()).assertIsDisplayed().performTouchInput { click() }
        ui.onNode(hasText("Studio day") and hasAnyAncestor(isDialog())).assertIsDisplayed()
    }

    @Test fun openingMonthShowsTheWholeSelectedDayAndItsAllDayMarker() = expectSelection("month-selected")

    @Test fun openingMonthAlsoRevealsAPartiallyClippedFourthRow() {
        val fourthRow = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)).plusWeeks(3)
        expectSelection("month-partial", fourthRow.plusDays(2))
    }

    @Test @Config(qualifiers = regular)
    fun aMonthThatAlreadyFitsKeepsBothTheHeaderAndTheSelectedDay() {
        expectSelection("month-full")
        assertNull(firstWeekProblem(month))
    }

    @Test @Config(qualifiers = shortLandscape)
    fun shortcutRevealsTheLateSelectionInLandscape() = expectSelection("month-selected-keys", keyboard = true)

    @Test fun manualScrollSurvivesRefreshAndRotationWithoutRevealingTheSelectionAgain() {
        openOn(last)
        ui.onNode(cell(last)).performScrollTo().assertIsDisplayed()
        ui.onNode(list).performTouchInput { swipeDown() }
        assertNull(firstWeekProblem(month))
        // A nonzero offset catches an unconditional reset to the top as well as a jump back to the last week.
        ui.onNode(list).performTouchInput { swipe(center, center - Offset(0f, 64.dp.toPx()), 600) }
        fun position() = ui.onNode(cell(sunday.plusDays(7))).fetchSemanticsNode().positionInRoot.y -
            ui.onNode(list).fetchSemanticsNode().positionInRoot.y
        val manual = position()
        assertFalse(ui.onNodeWithText("W").isDisplayed())
        val before = provider.reads
        activate(ui.onNode(refresh))
        ui.waitUntil(5_000) { provider.reads > before }
        ready()
        assertEquals("Refresh changed the visible week", manual, position(), 1f)
        RuntimeEnvironment.setQualifiers(shortLandscape)
        RuntimeEnvironment.setFontScale(2f)
        ui.activityRule.scenario.recreate()
        ready()
        render("month-rotated")
        assertEquals("Rotation changed the visible week", manual, position(), 1f)
        activate(ui.onNode(hasText("Day") and hasClickAction()))
        ui.onNodeWithContentDescription(last.format(dayLabel)).assertIsDisplayed()
    }

    private fun SemanticsNodeInteraction.assertFits() {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val result = layouts.single()
        assertFalse("Clipped label ${result.layoutInput.text}", result.hasVisualOverflow ||
            (0 until result.lineCount).any { result.isLineEllipsized(it) })
    }

    private fun measureWeek(scale: Float) {
        open(scale = scale)
        showMonth()
        ui.onNode(cell(sunday.plusDays(14))).performScrollTo()
        val row = (14L..20L).map { offset ->
            val day = sunday.plusDays(offset)
            ui.onNode(hasText(day.dayOfMonth.toString()) and hasAnyAncestor(cell(day)), useUnmergedTree = true).assertFits()
            ui.onNode(cell(day)).assertIsDisplayed().fetchSemanticsNode()
        }
        val density = ui.density.density
        val windowPx = ui.activity.window.decorView.width
        val available = windowPx / density
        render("month-${available.roundToInt()}-$scale")
        val widths = row.map { it.size.width / density }
        val minimumPx = minOf((48 * density).roundToInt(), windowPx / 7)
        assertTrue("Week in ${available}dp at ${scale}x needs ${minimumPx / density}dp columns. Measured $widths",
            row.all { it.size.width >= minimumPx && it.size.height >= 48 * density })
        assertTrue("Overlapping days", row.zipWithNext().all { (a, b) ->
            a.boundsInRoot.right.roundToInt() <= b.boundsInRoot.left.roundToInt()
        })
    }

    @Test fun tinyWeekUsesAllAvailableWidth() = measureWeek(1f)
    @Test fun tinyLargeTextWeekUsesAllAvailableWidth() = measureWeek(2f)
    @Test @Config(qualifiers = narrow) fun exactlySevenTargetsFit() = measureWeek(1f)
    @Test @Config(qualifiers = narrow) fun exactlySevenLargeTextTargetsFit() = measureWeek(2f)
    @Test @Config(qualifiers = phone) fun phoneWeekFitsFullTargets() = measureWeek(1f)
    @Test @Config(qualifiers = phone) fun phoneWeekFitsFullLargeTextTargets() = measureWeek(2f)
    @Test @Config(qualifiers = regular) fun regularWeekRemainsReadable() = measureWeek(1f)

    @Test fun longMonthNameFitsBetweenArrowsWithItsFullAccessibleLabel() {
        open()
        showMonth()
        val september = month.withMonth(Month.SEPTEMBER.value)
        val delta = september.monthValue - month.monthValue
        repeat(abs(delta)) {
            activate(ui.onNodeWithContentDescription(if (delta > 0) "Next month" else "Previous month"))
        }
        render("month-september")
        ui.onNodeWithContentDescription(september.format(monthLabel), useUnmergedTree = true)
            .assertIsDisplayed().assertFits()
    }

    @Test fun longAgendaHeadingKeepsItsMarginsAndOpensTheAllDayEvent() {
        val title = "Planning the studio calendar for September · London, Tehran and New York · برنامه هفتگی تیم طراحی"
        open(allDay(today, title))
        showMonth()
        agenda(title)
        val heading = ui.onNodeWithText(title)
        heading.assertFits()
        val body = heading.fetchSemanticsNode().boundsInRoot
        val viewport = ui.onNode(list).fetchSemanticsNode().boundsInRoot
        assertTrue("Agenda lost its side margins", minOf(body.left - viewport.left, viewport.right - body.right) >=
            15.5f * ui.density.density)
        render("month-long-agenda")
        ui.onNode(list).performScrollToNode(hasText("Event details"))
        ui.onNodeWithText("Event details").performScrollTo().performTouchInput { click() }
        ui.onNode(hasText(title) and hasAnyAncestor(isDialog())).assertIsDisplayed()
    }
}
