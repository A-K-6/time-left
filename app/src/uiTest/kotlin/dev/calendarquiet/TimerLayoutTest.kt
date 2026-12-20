package dev.calendarquiet

import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.ui.geometry.Offset

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercise the real activity with an empty Android sandbox and no calendar or usage access. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w392dp-h832dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimerLayoutTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun action(text: String): SemanticsNodeInteraction {
        val match = hasText(text) and hasClickAction() and isEnabled()
        ui.waitUntil(5_000) { ui.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNode(match).assertIsDisplayed()
    }

    private fun press(label: String): Offset {
        val target = action(label)
        val bounds = target.fetchSemanticsNode().boundsInRoot
        val density = ui.density.density
        assertTrue("$label is clipped or too small: $bounds", bounds.height >= 48 * density)
        target.performTouchInput { click() }
        return bounds.center / density
    }

    private fun checkActionPosition() {
        val centers = listOf("Start focus", "Pause", "Resume").map(::press)
        action("Pause")
        assertTrue("Primary action moved between states: $centers",
            centers.all { (it - centers.first()).getDistance() < 24 })
    }

    @Test fun startPauseResumeStayWithinThumbReach() = checkActionPosition()

    @Test fun draftRuleSurvivesRecreation() {
        action("Rules").performClick()
        action("+ Add rule").performClick()
        ui.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Long block")
        ui.activityRule.scenario.recreate()
        action("Back")
        ui.onNodeWithText("Long block").assertIsDisplayed()
    }

    @Test fun smallSystemFontCanInflateTimerWidgetsAndNotifications() {
        RuntimeEnvironment.setFontScale(.85f)
        ui.activityRule.scenario.recreate()
        ui.activityRule.scenario.onActivity { activity ->
            val parent = FrameLayout(activity)
            for (id in listOf(R.layout.focus_widget, R.layout.timer_widget_small, R.layout.timer_widget,
                R.layout.timer_notification_compact, R.layout.timer_notification_expanded)) {
                RemoteViews(activity.packageName, id).apply(activity, parent)
            }
        }
    }

    @Test @Config(qualifiers = "w360dp-h692dp-port-night-hdpi")
    fun doubleSizeTextKeepsActionsInPlace() {
        RuntimeEnvironment.setFontScale(2f)
        ui.activityRule.scenario.recreate()
        checkActionPosition()
    }

    @Test @Config(qualifiers = "w320dp-h600dp-port-night-xhdpi")
    fun largeTextKeepsStartVisibleWithoutScrolling() {
        RuntimeEnvironment.setFontScale(1.7f)
        ui.activityRule.scenario.recreate()
        press("Start focus")
        action("Pause")
    }

    @Test @Config(qualifiers = "w320dp-h568dp-port-mdpi")
    fun narrowDurationLabelsFitWholeWords() {
        RuntimeEnvironment.setFontScale(1.3f)
        ui.activityRule.scenario.recreate()
        action("Start focus")
        val layouts = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText("Custom", useUnmergedTree = true).performScrollTo()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val custom = layouts.single()
        assertTrue("Custom wraps or clips", custom.lineCount == 1 && !custom.hasVisualOverflow)
    }

    @Test @Config(qualifiers = "w1120dp-h780dp-land-mdpi")
    fun tabletShowsAgendaAndReportEntryWithoutScrolling() {
        action("Start focus")
        ui.onNodeWithText("Agenda").assertIsDisplayed()
        action("Progress").performTouchInput { click() }
        action("Review")
    }

    @Test @Config(qualifiers = "w1120dp-h780dp-land-mdpi")
    fun openScreenTimeReportSurvivesChangeToOneColumn() {
        action("Progress").performClick()
        action("Review").performClick()
        action("Manage")
        RuntimeEnvironment.setQualifiers("w600dp-h950dp-port-mdpi")
        ui.activityRule.scenario.recreate()
        action("Hide")
        action("Manage")
    }

    @Test fun deviceStartupIsOffByDefaultAndReversible() {
        action("Devices").performClick()
        action("Turn on local sync")
        val startup = ui.onNodeWithContentDescription("Start sync after restart")
        startup.performScrollTo().assertIsOff().performClick()
        ui.activityRule.scenario.recreate()
        action("Turn on local sync")
        startup.performScrollTo().assertIsOn().performClick().assertIsOff()
        action("Turn on local sync")
    }

    @Test @Config(qualifiers = "w320dp-h568dp-port-night-mdpi")
    fun enablingStartupRevealsItsRequirementWithLargeText() {
        RuntimeEnvironment.setFontScale(1.7f)
        ui.activityRule.scenario.recreate()
        action("Devices").performTouchInput { click() }
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Turn on local sync").fetchSemanticsNodes().isNotEmpty() }
        val startup = ui.onNodeWithContentDescription("Start sync after restart")
        startup.performScrollTo().performTouchInput { click() }.assertIsOn()
        ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithText("Turn on local sync to use this setting.").assertIsDisplayed()
        startup.assertIsDisplayed()
    }

    @Test fun ruleSwitchesHaveNamesSeparateFromTheirState() {
        action("Rules").performTouchInput { click() }
        val switches = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        val nodes = ui.onAllNodes(switches).fetchSemanticsNodes()
        assertTrue(nodes.isNotEmpty())
        for (node in nodes) {
            val name = node.config.getOrNull(SemanticsProperties.ContentDescription)
            val label = node.config.getOrNull(SemanticsProperties.Text)
            assertTrue("Unnamed switch at ${node.boundsInRoot}",
                name.orEmpty().any { it.isNotBlank() } || label.orEmpty().any { it.isNotBlank() })
        }
    }
}
