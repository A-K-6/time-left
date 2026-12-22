package dev.calendarquiet

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.CalendarWindow
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import dev.calendarquiet.core.selectCalendarSources
import dev.calendarquiet.data.DeviceCalendars
import dev.calendarquiet.ui.CalendarActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId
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
    private val owner = "original@example.test"
    private val focus = hasText("Start focus ·", substring = true) and hasClickAction()
    private val review = hasText("Review in calendar") and hasClickAction()
    private val zone = ZoneId.systemDefault()
    private val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    private val windows by lazy {
        val first = today.withDayOfMonth(1)
        val ids = timers.calendarSelection.value
        listOf(today to today.plusDays(8), first.minusDays(1) to first.plusMonths(1).plusDays(1)).map { (from, to) ->
            CalendarWindow(from.atStartOfDay(zone).toInstant().toEpochMilli(),
                to.atStartOfDay(zone).toInstant().toEpochMilli(), ids)
        }
    }

    private fun exists(matcher: SemanticsMatcher) = ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun tap(text: String) = ui.onNode(hasText(text) and hasClickAction())
        .assertIsDisplayed().performTouchInput { click() }

    private fun switchTab(calendar: Boolean) {
        tap(if (calendar) "Calendar" else "Timer")
        if (calendar) ui.onNodeWithContentDescription("Next day").assertIsDisplayed()
        else ui.onNode(hasText("Start focus") and hasClickAction()).assertIsDisplayed().assertIsEnabled()
    }

    private fun open(event: CalendarEvent = live, action: SemanticsMatcher = countdown, hidden: Boolean = false,
        access: Int = CalendarContract.Calendars.CAL_ACCESS_READ) {
        connect(listOf(event), access = access) {
            workAccount = owner
            workVisible = !hidden
        }
        ui.waitUntil(5_000) { ui.onAllNodes(action and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(live.title).assertIsDisplayed()
        ui.onNode(action).assertIsDisplayed()
        assertNull(timers.state.value.active)
    }

    // Include disabled actions, accessibility descriptions, the retained selection and both UI snapshots.
    private fun disclosures(waitForLoad: Boolean = true): List<String> {
        if (waitForLoad) ui.waitUntil(5_000) { !exists(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)) }
        val labels = listOf(live.title, owner, "Work · On this device", "Count down this event", "Count down to ",
            "Start focus ·", "Copy to…", "Move or edit", "Review in calendar", "Change copy date",
            "Change copy start time", "Copy preview")
        val exposed = labels.filter { label ->
            val matcher = hasText(label, substring = true) or hasContentDescription(label, substring = true)
            exists(matcher) || ui.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }.toMutableList()
        val actions = ui.runOnIdle { ViewModelProvider(ui.activity)[CalendarActions::class.java] }
        if (actions.selected != null || actions.target != null) exposed.add("retained selection or draft")
        val cache = app.uiCalendars
        if (selectCalendarSources(cache.peekSources().orEmpty(), timers.calendarSelection.value).any { it.account == owner })
            exposed.add("cached source")
        windows.forEachIndexed { index, window ->
            if (cache.peekEvents(window).orEmpty().any { it.title == live.title })
                exposed.add(if (index == 0) "cached agenda" else "cached month")
        }
        return exposed
    }

    private fun checkRevoked(reason: String, fromCalendar: Boolean, generation: Long) {
        val immediate = disclosures(waitForLoad = false)
        // peekEvents masks denied access, so also check that the old cache generation was retired.
        val masked = app.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED &&
            app.uiCalendars.generation() == generation
        assertNull(shadowOf(ui.activity).peekNextStartedActivity())
        assertNull(timers.state.value.active)
        if (exists(hasText("OK") and hasAnyAncestor(isDialog()))) tap("OK")
        switchTab(calendar = !fromCalendar)
        val other = disclosures()
        switchTab(calendar = fromCalendar)
        val returned = disclosures()
        render("$reason-returned")
        assertNull(shadowOf(ui.activity).peekNextStartedActivity())
        ui.activityRule.scenario.recreate()
        ui.waitForIdle()
        val reopened = disclosures()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        assertNull(timers.state.value.active)
        assertNull(timers.store.read().active)
        assertTrue("$reason retained immediately=$immediate, other tab=$other, returned=$returned, " +
            "reopened=$reopened, permission masked old cache=$masked",
            immediate.isEmpty() && other.isEmpty() && returned.isEmpty() && reopened.isEmpty() && !masked)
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
    private fun silentlyChange(reason: String, revoked: Boolean = false, change: ReminderCalendars.() -> Unit) {
        open()
        ui.onNodeWithText(owner, substring = true).assertIsDisplayed()
        val generation = app.uiCalendars.generation()
        assertTrue(app.uiCalendars.peekEvents(windows.first()).orEmpty().any { it.title == live.title })
        val before = timers.state.value
        provider.change()
        ui.onNode(countdown).performTouchInput { click() }
        assertRejected(reason, before)
        if (revoked) checkRevoked("agenda-$reason", false, generation)
    }

    // A failed agenda action can be the first evidence of access loss. No provider notification,
    // backgrounding, manual refresh or activity recreation occurs between the tap and the schedule.
    private fun checkQuietSchedule(reason: String, revoked: Boolean = true, change: ReminderCalendars.() -> Unit) {
        val automation = app.automation
        val notifications = app.getSystemService(NotificationManager::class.java)
        val event = live.copy(description = "Private notes #focus", start = now - MINUTE)
        fun hasReminder() = notifications.activeNotifications.any {
            it.notification.category == Notification.CATEGORY_REMINDER &&
                it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.contains(event.title) == true
        }
        // Make the live event due for an actual reminder when the rule is enabled.
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        automation.store.saveRules(listOf(automation.store.rules().single().copy(reminderLeadMinutes = 0)))
        open(event)
        val activity = ui.activity
        tap("Rules")
        val toggle = ui.onNodeWithContentDescription("Quiet automation")
        toggle.assertIsOff().performTouchInput { click() }
        ui.waitUntil(5_000) { automation.status.value.active.any { it.event == event } }
        toggle.assertIsOn()
        tap("View quiet schedule")
        ui.onNodeWithText(event.title).assertIsDisplayed()
        ui.onNodeWithText("Active now").assertIsDisplayed()
        assertEquals(event, automation.status.value.upcoming.single().event)
        assertTrue("Expected a posted reminder with the private title", hasReminder())
        render("schedule-$reason-before")
        switchTab(calendar = false)
        val generation = app.uiCalendars.generation()
        val before = timers.state.value
        provider.change()
        ui.onNode(countdown).assertIsEnabled().performTouchInput { click() }
        assertRejected("schedule-$reason", before)
        tap("OK")
        assertEquals(revoked, app.uiCalendars.generation() > generation)
        if (revoked) ui.onNodeWithText(event.title).assertDoesNotExist()
        tap("Rules")
        tap("View quiet schedule")
        ui.onNodeWithText("Next seven days").assertIsDisplayed()
        ui.waitUntil(5_000) { !automation.status.value.loading }
        assertSame(activity, ui.activity)
        assertNull(timers.state.value.active)
        render("schedule-$reason-after")
        val status = automation.status.value
        val privateContent = mapOf(
            "schedule title" to exists(hasText(event.title, substring = true)),
            "upcoming" to status.upcoming.any { it.event == event },
            "active" to status.active.any { it.event == event },
            "posted reminder" to hasReminder(),
        )
        // Only after capturing the rejection, establish that a normal refresh can retire this exact session.
        if (revoked) {
            tap("Refresh")
            ui.waitUntil(5_000) { exists(hasText("No matching events")) }
            ui.onNodeWithText(event.title).assertDoesNotExist()
            assertTrue(automation.status.value.active.isEmpty())
            assertFalse(hasReminder())
            render("schedule-$reason-refreshed")
        }
        assertTrue("$reason after rejected countdown, private event present in $privateContent",
            privateContent.values.all { it == !revoked })
    }

    @Test fun quietScheduleDropsASilentlyHiddenSource() = checkQuietSchedule("hidden") { workVisible = false }

    @Test fun quietScheduleDropsThePriorOwnerOfAReusedId() = checkQuietSchedule("replaced") {
        workAccount = "another@example.test"
        events = emptyList()
    }

    @Test fun quietScheduleDropsAPermissionRevokedEvent() = checkQuietSchedule("permission") {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
    }

    @Test fun quietSchedulePreservesAuthorizedDataOnTransientFailure() = checkQuietSchedule("transient", revoked = false) {
        unavailable = true
    }

    // Quiet follows the default-visible directory even when Calendar only shows Personal.
    // A successful review of Personal can be the first directory read that observes Work's loss.
    private fun checkOtherQuietSource(reason: String, change: ReminderCalendars.() -> Unit) {
        val work = live.copy(description = "#focus", start = now - MINUTE)
        val personal = work.copy(id = 58, calendarId = 2, title = "Personal planning")
        val automation = app.automation
        val notifications = app.getSystemService(NotificationManager::class.java)
        fun reminders() = notifications.activeNotifications.filter { it.notification.category == Notification.CATEGORY_REMINDER }
            .map { it.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        automation.store.saveRules(listOf(automation.store.rules().single().copy(reminderLeadMinutes = 0)))
        runBlocking { timers.selectCalendars(setOf(2L)) }
        connect(listOf(work, personal)) { workAccount = owner }
        ui.waitUntil(5_000) { exists(countdown and isEnabled()) }
        ui.onNodeWithText(personal.title).assertIsDisplayed()
        ui.onNodeWithText(work.title).assertDoesNotExist()
        tap("Rules")
        ui.onNodeWithContentDescription("Quiet automation").assertIsOff().performTouchInput { click() }
        ui.waitUntil(5_000) { automation.status.value.active.size == 2 }
        assertEquals(setOf(work, personal), automation.status.value.active.map { it.event }.toSet())
        assertEquals(2, reminders().size)
        assertTrue(reminders().any { work.title in it })
        val receipts = automation.store.delivered(now)
        switchTab(calendar = true)
        ui.waitUntil(5_000) { exists(block(personal.title)) }
        ui.onNode(block(personal.title)).assertIsDisplayed().performTouchInput { click() }
        tap("Copy to…")
        ui.waitUntil(5_000) { exists(review and isEnabled()) }
        val actions = ui.runOnIdle { ViewModelProvider(ui.activity)[CalendarActions::class.java] }
        val draft = requireNotNull(actions.target)
        assertEquals(setOf(2L), actions.selected?.selectedIds)
        assertEquals(owner, requireNotNull(app.uiCalendars.peekSources()).single { it.id == 1L }.account)
        provider.change()
        val reads = DeviceCalendars.sourceReads.get()
        performCalendar(review)
        val insert = singleIntent()
        assertTrue("Review must read the changed directory", DeviceCalendars.sourceReads.get() > reads)
        assertEquals(Intent.ACTION_INSERT, insert.action)
        assertEquals(personal.title, insert.getStringExtra(CalendarContract.Events.TITLE))
        assertEquals(personal, actions.selected?.event)
        assertEquals(draft, actions.target)
        tap("Setup")
        ui.onNodeWithText("Choose calendars").performScrollTo().assertIsDisplayed().performTouchInput { click() }
        ui.onNodeWithText("Personal").assertIsDisplayed().assertIsOn()
        // The picker may still show a hidden source for explicit selection, but must mark it hidden.
        val oldOwner = hasText(owner, substring = true)
        val staleLabel = if (provider.workVisible) exists(oldOwner)
            else exists(oldOwner and !hasText("Hidden in device calendar display"))
        render("other-sources-$reason")
        tap("Done")
        tap("Rules")
        tap("View quiet schedule")
        ui.waitUntil(5_000) { !automation.status.value.loading && exists(hasText(personal.title)) }
        render("other-quiet-$reason")
        val status = automation.status.value
        val retained = mapOf(
            "source picker label" to staleLabel,
            "cached default source" to selectCalendarSources(app.uiCalendars.peekSources().orEmpty(), null)
                .any { it.id == 1L && it.account == owner },
            "schedule title" to exists(hasText(work.title)),
            "upcoming" to status.upcoming.any { it.event == work },
            "active" to status.active.any { it.event == work },
            "posted reminder" to reminders().any { work.title in it },
        )
        assertTrue(status.active.any { it.event == personal })
        assertEquals(1, reminders().count { personal.title in it })
        // A manual refresh after the observation proves the synthetic provider really revoked Work.
        tap("Refresh")
        ui.waitUntil(5_000) { !automation.status.value.loading && !exists(hasText(work.title)) }
        assertEquals(personal, automation.status.value.active.single().event)
        assertTrue(personal.title in reminders().single())
        assertEquals(receipts, automation.store.delivered(now))
        val notice = notifications.activeNotifications.single { it.notification.category == Notification.CATEGORY_REMINDER }
        notifications.cancel(notice.tag, notice.id)
        runBlocking(Dispatchers.IO) { automation.reconcile() }
        assertTrue("A delivered reminder was replayed", reminders().isEmpty())
        assertTrue("$reason after successful Personal review, stale Work data in $retained", retained.values.none { it })
    }

    @Test fun otherQuietSourceRemovedDuringPersonalReview() = checkOtherQuietSource("removed") { workPresent = false }

    @Test fun otherQuietSourceReplacedDuringPersonalReview() = checkOtherQuietSource("replaced") {
        workAccount = "another@example.test"
        events = events.filterNot { it.calendarId == 1L }
    }

    @Test fun otherQuietSourceHiddenDuringPersonalReview() = checkOtherQuietSource("hidden") { workVisible = false }

    @Test fun silentlyRemovedLiveRowCannotStartACountdown() = silentlyChange("removal") { events = emptyList() }

    @Test fun changedEndCannotStartTheOldDeadline() = silentlyChange("changed-end") {
        events = listOf(live.copy(end = live.end + MINUTE))
    }

    // Even an identical row from the replacement account cannot inherit the original tap.
    @Test fun aReusedCalendarIdDoesNotAuthorizeTheOldCountdown() = silentlyChange("same-row-new-account") {
        workAccount = "another@example.test"
    }

    @Test fun replacingTheAccountClearsItsOldAgenda() = silentlyChange("new-account", revoked = true) {
        workAccount = "another@example.test"
        events = emptyList()
    }

    @Test fun aNewlyHiddenDefaultSourceCannotAuthorizeAnAgendaTimer() = silentlyChange("hidden", revoked = true) {
        workVisible = false
    }

    @Test fun aRemovedSourceCannotLeaveTheAgendaVisible() = silentlyChange("removed-source", revoked = true) {
        workPresent = false
    }

    @Test fun anUnavailableProviderCannotAuthorizeAnAgendaTimer() = silentlyChange("unavailable") {
        unavailable = true
    }

    @Test fun losingReadPermissionBlocksTheDisplayedCountdown() = silentlyChange("permission", revoked = true) {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
    }

    @Test fun aHiddenSourceLosesItsAgendaEditShortcutAndData() {
        val edit = hasContentDescription("Move or edit ${live.title} in calendar app")
        open(action = edit, access = CalendarContract.Calendars.CAL_ACCESS_EDITOR)
        val generation = app.uiCalendars.generation()
        val before = timers.state.value
        provider.workVisible = false
        ui.onNode(edit).performTouchInput { click() }
        assertRejected("edit-hidden", before)
        checkRevoked("agenda-edit-hidden", false, generation)
    }

    private fun selectLive(copy: Boolean, hidden: Boolean = false) {
        open(hidden = hidden, access = CalendarContract.Calendars.CAL_ACCESS_EDITOR)
        switchTab(calendar = true)
        ui.waitUntil(5_000) { exists(block(live.title)) }
        ui.onNode(block(live.title)).assertIsDisplayed().performTouchInput { click() }
        ui.waitUntil(5_000) { exists(focus and isEnabled()) }
        ui.onNodeWithText(owner, substring = true).assertIsDisplayed()
        assertTrue(windows.all { window -> app.uiCalendars.peekEvents(window).orEmpty().any { it.title == live.title } })
        if (copy) {
            tap("Copy to…")
            ui.waitUntil(5_000) { exists(review and isEnabled()) }
            ui.onNodeWithText("Copy ${live.title}").assertIsDisplayed()
        }
    }

    private fun performCalendar(action: SemanticsMatcher) {
        ui.onNode(action).assertIsEnabled().assertIsDisplayed().performTouchInput { click() }
        ui.waitUntil(5_000) {
            exists(hasText("Couldn’t verify", substring = true)) || !exists(action) ||
                timers.state.value.active != null || shadowOf(ui.activity).peekNextStartedActivity() != null
        }
    }

    private fun revokeInCalendar(reason: String, copy: Boolean, action: SemanticsMatcher = if (copy) review else focus,
        revoke: ReminderCalendars.() -> Unit) {
        selectLive(copy)
        val generation = app.uiCalendars.generation()
        provider.revoke()
        performCalendar(action)
        render(reason)
        checkRevoked(reason, true, generation)
    }

    @Test fun silentHidingClearsTheSelectionAtFocusStart() = revokeInCalendar("focus-hidden", false) {
        workVisible = false
    }

    @Test fun silentHidingClearsTheDraftAtReview() = revokeInCalendar("review-hidden", true) {
        workVisible = false
    }

    @Test fun removingTheCalendarAtEditClearsTheSelectedEvent() =
        revokeInCalendar("edit-removed", false, hasText("Move or edit") and hasClickAction()) { workPresent = false }

    @Test fun disablingDefaultSyncAtCalendarCountdownClearsTheSelection() =
        revokeInCalendar("countdown-sync-disabled", false, hasText("Count down to ", substring = true) and hasClickAction()) {
            workSynced = false
        }

    @Test fun lostPermissionClearsTheSelectionAtFocusStart() = revokeInCalendar("focus-permission", false) {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
    }

    @Test fun lostPermissionClearsTheDraftAtReview() = revokeInCalendar("review-permission", true) {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
    }

    @Test fun aReusedExplicitSourceCannotRetainTheOldSelection() {
        runBlocking { timers.selectCalendars(setOf(1L)) }
        revokeInCalendar("focus-replaced", false) {
            workAccount = "another@example.test"
            events = emptyList()
        }
    }

    @Test fun aReusedExplicitSourceCannotRetainTheOldDraft() {
        runBlocking { timers.selectCalendars(setOf(1L)) }
        revokeInCalendar("review-replaced", true) {
            workAccount = "another@example.test"
            events = emptyList()
        }
    }

    @Test fun aTransientReadFailureKeepsTheAuthorizedDraftRecoverable() {
        selectLive(copy = true)
        provider.unavailable = true
        performCalendar(review)
        assertNull(shadowOf(ui.activity).peekNextStartedActivity())
        ui.onNodeWithText("Copy ${live.title}").assertIsDisplayed()
        render("review-transient")
        provider.unavailable = false
        tap("Refresh calendar")
        ui.waitUntil(5_000) { exists(review and isEnabled()) }
        ui.onNodeWithText("Copy ${live.title}").assertIsDisplayed()
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        assertNull(timers.state.value.active)
    }

    @Test fun deletionWithAnAuthorizedSourceLeavesAStaleDraftAfterRefresh() {
        selectLive(copy = true)
        provider.events = emptyList()
        performCalendar(review)
        ui.onNodeWithText("Copy ${live.title}").assertIsDisplayed()
        tap("Refresh calendar")
        val changed = hasText("This event changed or is unavailable", substring = true)
        ui.waitUntil(5_000) { exists(changed) }
        ui.onNode(review).assertIsNotEnabled()
        ui.onNodeWithText("Copy ${live.title}").assertIsDisplayed()
        render("review-deleted-authorized")
        assertNull(shadowOf(ui.activity).nextStartedActivity)
        assertNull(timers.state.value.active)
    }

    @Test fun explicitlySelectingAHiddenCalendarStillAllowsReviewedCopy() {
        runBlocking { timers.selectCalendars(setOf(1L)) }
        selectLive(copy = true, hidden = true)
        performCalendar(review)
        val insert = singleIntent()
        assertEquals(Intent.ACTION_INSERT, insert.action)
        assertEquals(live.title, insert.getStringExtra(CalendarContract.Events.TITLE))
        assertNull(timers.state.value.active)
    }

    @Test fun explicitlySelectedHiddenCalendarStillAllowsFocus() {
        runBlocking { timers.selectCalendars(setOf(1L)) }
        selectLive(copy = false, hidden = true)
        performCalendar(focus)
        val active = checkNotNull(timers.state.value.active)
        assertEquals(TimerKind.FOCUS, active.kind)
        assertNotEquals(live.title, active.title)
        assertNull(shadowOf(ui.activity).nextStartedActivity)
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

    @Test fun oldAgendaCannotOverrideAChangedCalendarFilter() {
        race("filter") { timers.selectCalendars(setOf(2L)) }
        assertEquals(emptyList<String>(), disclosures())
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
