package dev.calendarquiet

import android.Manifest
import android.provider.CalendarContract
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w1280dp-h960dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarAgendaCountdownTest : CalendarActivityFixture() {
    private val now = System.currentTimeMillis()
    private val live = CalendarEvent(57, 1, "Studio review", "Private notes", now - 5 * MINUTE, now + 30 * MINUTE)
    private val countdown = hasText("Count down this event") and hasClickAction()
    private val timers by lazy { app.timers }

    private fun open(event: CalendarEvent = live, action: SemanticsMatcher = countdown) {
        connect(listOf(event), access = CalendarContract.Calendars.CAL_ACCESS_READ)
        ui.waitUntil(5_000) { ui.onAllNodes(action and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(live.title).assertIsDisplayed()
        ui.onNode(action).assertIsDisplayed()
        assertNull(timers.state.value.active)
    }

    private fun assertRejected(reason: String, before: TimerState) {
        ui.waitUntil(5_000) {
            timers.state.value.active?.kind == TimerKind.EVENT ||
                ui.onAllNodes(hasText("OK") and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty()
        }
        val after = timers.state.value
        render("agenda-$reason")
        assertTrue("After $reason, agenda started ${after.active?.kind} with the old title=" +
            "${after.active?.title == live.title}, revision ${before.revision} -> ${after.revision}", after == before)
        assertEquals(before.active, timers.store.read().active)
    }

    // No notification. Reusing the displayed suggestions cannot prove the occurrence still exists.
    private fun silentlyChange(reason: String, change: ReminderCalendars.() -> Unit) {
        open()
        val before = timers.state.value
        provider.change()
        ui.onNode(countdown).performTouchInput { click() }
        assertRejected(reason, before)
    }

    @Test fun silentlyRemovedLiveRowCannotStartACountdown() = silentlyChange("removal") { events = emptyList() }

    @Test fun changedEndCannotStartTheOldDeadline() = silentlyChange("changed-end") {
        events = listOf(live.copy(end = live.end + MINUTE))
    }

    @Test fun aReusedCalendarIdDoesNotAuthorizeTheOldCountdown() = silentlyChange("new-account") {
        workAccount = "another@example.test"
    }

    @Test fun aNewlyHiddenDefaultSourceCannotAuthorizeAnAgendaTimer() = silentlyChange("hidden") {
        workVisible = false
    }

    @Test fun anUnavailableProviderCannotAuthorizeAnAgendaTimer() = silentlyChange("unavailable") {
        unavailable = true
    }

    @Test fun losingReadPermissionBlocksTheDisplayedCountdown() = silentlyChange("permission") {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
    }

    // Deliver the action that was actually displayed, with a mutation between rendering and dispatch.
    private fun race(reason: String, change: suspend () -> Unit) {
        open()
        lateinit var before: TimerState
        ui.onNode(countdown).performSemanticsAction(SemanticsActions.OnClick) { click ->
            runBlocking(Dispatchers.IO) { change() }
            before = timers.state.value
            assertTrue(click())
        }
        assertRejected(reason, before)
    }

    @Test fun oldAgendaCannotOverrideAChangedCalendarFilter() = race("filter") {
        timers.selectCalendars(setOf(2L))
    }

    @Test fun startingAndClearingAnotherTimerInvalidatesTheDisplayedAction() = race("revision") {
        val revision = timers.state.value.revision
        timers.startDuration(TimerKind.BREAK, 5)
        timers.clear()
        assertTrue(timers.state.value.revision > revision)
    }

    @Test fun aConcurrentManualTimerSurvivesTheAgendaTap() = race("manual") {
        timers.startDuration(TimerKind.BREAK, 5)
    }

    @Test fun aTimerRevisionDuringTheProviderReadAlsoInvalidatesTheCountdown() {
        open()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val original = provider.onRead
        provider.onRead = {
            original?.invoke()
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        val before = try {
            ui.onNode(countdown).performTouchInput { click() }
            ui.waitUntil(5_000) { entered.count == 0L }
            runBlocking(Dispatchers.IO) {
                timers.startDuration(TimerKind.BREAK, 5)
                timers.clear()
            }
            timers.state.value
        } finally {
            provider.onRead = original
            release.countDown()
        }
        assertRejected("revision-during-read", before)
    }

    @Test fun aCurrentReadOnlyEventKeepsItsFixedCountdown() {
        open()
        ui.onNode(countdown).performTouchInput { click() }
        ui.waitUntil(5_000) { timers.state.value.active != null }
        val active = checkNotNull(timers.state.value.active)
        assertEquals(TimerKind.EVENT, active.kind)
        assertEquals(live.title, active.title)
        assertEquals(live.end, active.endsAt)
        assertFalse(active.canPause)
    }

    @Test fun freeTimeStillEndsAtTheNextEvent() {
        val next = live.copy(start = now + 15 * MINUTE)
        val free = hasText("Count down free time") and hasClickAction()
        open(next, free)
        ui.onNode(free).performTouchInput { click() }
        ui.waitUntil(5_000) { timers.state.value.active != null }
        val active = checkNotNull(timers.state.value.active)
        assertEquals(TimerKind.FREE_TIME, active.kind)
        assertEquals(next.start, active.endsAt)
    }
}
