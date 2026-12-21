package dev.calendarquiet

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import androidx.test.platform.app.InstrumentationRegistry
import dev.calendarquiet.automation.AutomationReceiver
import dev.calendarquiet.automation.ReminderNotifications
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.EventReminders
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.Rule
import dev.calendarquiet.core.Session
import dev.calendarquiet.data.EventReminderSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlarmManager
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w392dp-h832dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EventRemindersTest {
    @get:org.junit.Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.quietApp
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val toggle get() = ui.onNode(isToggleable() and
        (hasText("Event reminders") or hasContentDescription("Event reminders")))
    private fun notices() = manager.activeNotifications.filter { it.notification.category == Notification.CATEGORY_REMINDER }

    private fun openSetup() {
        val setup = hasText("Setup") and hasClickAction()
        ui.waitUntil(5_000) { ui.onAllNodes(setup).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(setup).performClick()
    }

    private fun connect(notifications: Boolean = true, exact: Boolean = true): ReminderCalendars {
        val provider = Robolectric.setupContentProvider(ReminderCalendars::class.java, CalendarContract.AUTHORITY)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        if (notifications) shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(exact)
        ui.activityRule.scenario.recreate()
        return provider
    }

    private fun waitForSave(lead: Int = 10, enabled: Boolean = true) {
        ui.waitUntil(5_000) {
            app.automation.eventReminders.value == EventReminderSettings(enabled, lead) &&
                ui.onAllNodes(isToggleable() and hasText("Event reminders") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun capture(name: String) {
        val path = System.getenv("TIME_LEFT_REMINDER_EVIDENCE") ?: return
        val bitmap = ui.runOnIdle { ui.activity.window.decorView.drawToBitmap() }
        File(path, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun setupOffersEventRemindersWithoutEnablingQuietRules() {
        openSetup()
        toggle.assertExists().performScrollTo().assertIsOff().performClick().assertIsOn()
        assertFalse(app.automation.store.enabled)
        waitForSave()
        ui.onNodeWithText("10 min before").assertIsSelected()
        capture("phone-permission")
        ui.onNodeWithText("Allow calendar access").performScrollTo().performClick()
        ui.onNodeWithText("How Time Left uses your calendar").assertIsDisplayed()
        ui.onNodeWithText("Not now").performClick()
        assertFalse(app.automation.calendars.hasPermission())
    }

    @Test @Config(qualifiers = "w320dp-h568dp-port-night-mdpi")
    fun largeTextPresetsAndTestReminderSurviveRotationAndTurningOff() {
        RuntimeEnvironment.setFontScale(1.7f)
        connect()
        openSetup()
        toggle.performScrollTo().performTouchInput { click() }
        waitForSave()
        capture("narrow-large-type")
        for (lead in listOf(0, 5, 15, 30)) {
            val option = ui.onNodeWithText(EventReminders.leadLabel(lead)).performScrollTo().assertIsDisplayed()
            option.performTouchInput { click() }
            waitForSave(lead)
            option.assertIsSelected()
        }
        capture("narrow-presets")
        ui.onNodeWithText("Test reminder").performScrollTo().performClick()
        assertEquals("Test reminder", notices().single().notification.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(app.automation.store.delivered(System.currentTimeMillis()).isEmpty())
        toggle.performScrollTo().performClick()
        waitForSave(30, false)
        assertTrue(notices().isEmpty())
        ui.activityRule.scenario.recreate()
        waitForSave(30, false)
        toggle.performScrollTo().assertIsOff().performClick()
        waitForSave(30)
        ui.onNodeWithText("30 min before").assertIsSelected()
    }

    @Test fun blockedChannelLinksToThatChannelWithoutRequestingListenerAccess() {
        manager.createNotificationChannel(NotificationChannel("reminders", "Reminders", NotificationManager.IMPORTANCE_NONE))
        connect()
        openSetup()
        toggle.performClick()
        waitForSave()
        capture("phone-blocked")
        ui.onNodeWithText("Open reminder settings").performScrollTo().performClick()
        val request = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, request.action)
        assertEquals("reminders", request.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertEquals(app.packageName, request.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertTrue(notices().isEmpty())
    }

    @Test fun notificationPermissionAndPreciseTimingHaveSeparateRecoveryPaths() {
        connect(notifications = false, exact = false)
        openSetup()
        toggle.performClick()
        waitForSave()
        ui.onNodeWithText("Allow notifications").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Test reminder").assertDoesNotExist()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ui.activityRule.scenario.recreate()
        waitForSave()
        ui.onNodeWithText("Test reminder").assertExists()
        ui.onNodeWithText("Allow precise timing").performScrollTo().performClick()
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, shadowOf(app).nextStartedActivity.action)
    }

    @Test @Config(qualifiers = "w1120dp-h780dp-land-mdpi")
    fun changingCalendarsKeepsCustomRulesAndProviderEditsRemoveObsoleteReminders() {
        val provider = connect()
        val start = System.currentTimeMillis() + 10 * MINUTE
        val work = CalendarEvent(41, 1, "Project meeting", "", start, start + 30 * MINUTE)
        val personal = work.copy(id = 42, calendarId = 2, title = "Personal")
        val custom = work.copy(id = 43, description = "#focus")
        provider.events = listOf(work, personal, custom)
        runBlocking { app.automation.setEnabled(true) }
        val customKey = Session(app.automation.store.rules().single(), custom).reminderKey
        openSetup()
        toggle.performClick()
        waitForSave()
        assertEquals(3, notices().size)
        ui.onNodeWithText("Android permissions").assertIsDisplayed()
        ui.onNodeWithText("Test reminder").assertIsDisplayed()
        capture("tablet")
        ui.onNodeWithText("Choose calendars").performScrollTo().performClick()
        ui.onNodeWithText("Used by Calendar, timer suggestions and event reminders", substring = true).assertExists()
        ui.onNode(isToggleable() and hasText("Work")).performClick()
        ui.waitUntil(5_000) { app.timers.calendarSelection.value == setOf(2L) && notices().size == 2 }
        ui.onNode(hasText("1 calendar selected") and hasAnyAncestor(isDialog())).assertExists()
        ui.onNodeWithText("Done").performClick()
        assertEquals(setOf(customKey, EventReminders.key(personal)), notices().map { it.tag }.toSet())
        ui.onNodeWithText("1 calendar selected").assertExists()
        provider.events = listOf(work, custom)
        app.contentResolver.notifyChange(CalendarContract.Events.CONTENT_URI, null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        ui.waitUntil(5_000) { notices().size == 1 }
        assertEquals(customKey, notices().single().tag)
        assertTrue(app.automation.store.enabled)
        toggle.performScrollTo().performClick()
        waitForSave(enabled = false)
        assertEquals(customKey, notices().single().tag)
    }

    @Test fun tappingReminderReopensCalendarEvenWhenSetupIsAlreadyVisible() {
        val provider = connect()
        val start = System.currentTimeMillis() + 10 * MINUTE
        provider.events = listOf(CalendarEvent(41, 1, "Project meeting", "", start, start + 30 * MINUTE))
        openSetup()
        toggle.performClick()
        waitForSave()
        capture("phone")
        tapReminder(start)
    }

    @Test fun notificationOpensTheMeetingTimeEvenOnAnotherDayWithAnEarlierMeeting() {
        val provider = connect()
        val afternoon = LocalDate.now().plusDays(1).atTime(16, 0).atZone(ZoneId.systemDefault())
        val start = afternoon.toInstant().toEpochMilli()
        val event = CalendarEvent(41, 1, "Afternoon review", "", start, start + 30 * MINUTE)
        val early = afternoon.withHour(7).toInstant().toEpochMilli()
        provider.events = listOf(event.copy(id = 40, title = "Early meeting", start = early, end = early + 30 * MINUTE), event)
        openSetup()
        assertTrue(app.automation.reminders.post(Session(app.automation.store.rules().single(), event)))
        tapReminder(start)
        val target = hasContentDescription("Afternoon review", substring = true)
        ui.waitUntil(5_000) { ui.onAllNodes(target).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(target).assertIsDisplayed()
        ui.onNodeWithContentDescription("Early meeting", substring = true).assertIsNotDisplayed()
    }

    @Test fun visitingCalendarFromAReminderKeepsTheUnfinishedRuleDraft() {
        connect()
        openSetup()
        ui.onNode(hasText("Rules") and hasClickAction()).performClick()
        ui.onNodeWithText("+ Add rule").performClick()
        ui.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Draft rule")
        val start = System.currentTimeMillis() + 10 * MINUTE
        val event = CalendarEvent(42, 1, "Project meeting", "", start, start + 30 * MINUTE)
        assertTrue(app.automation.reminders.post(Session(app.automation.store.rules().single(), event)))
        tapReminder(start)
        ui.onNode(hasText("Rules") and hasClickAction()).performClick()
        ui.onNodeWithText("Draft rule").assertIsDisplayed()
        assertFalse(app.automation.store.rules().any { it.name == "Draft rule" })
    }

    @Test fun backRestoresAnInterruptedEditAndCancellingItDropsTheDraft() {
        connect()
        openSetup()
        ui.onNode(hasText("Rules") and hasClickAction()).performClick()
        val edit = ui.onNodeWithContentDescription("Edit rule Focus")
        edit.performClick()
        ui.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Unsaved edit")
        val start = System.currentTimeMillis() + 10 * MINUTE
        val event = CalendarEvent(43, 1, "Project meeting", "", start, start + 30 * MINUTE)
        assertTrue(app.automation.reminders.post(Session(app.automation.store.rules().single(), event)))
        tapReminder(start)
        ui.activityRule.scenario.recreate()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Day").fetchSemanticsNodes().isNotEmpty() }
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithText("Unsaved edit").assertIsDisplayed()
        ui.onNodeWithText("Back").performClick()
        edit.performClick()
        ui.onNodeWithText("Unsaved edit").assertDoesNotExist()
        ui.onAllNodes(hasSetTextAction()).onFirst().assertTextContains("Focus")
    }

    private fun tapReminder(start: Long) {
        notices().single().notification.contentIntent.send()
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(MainActivity.OPEN_CALENDAR, intent.action)
        assertEquals(start.toString(), intent.data?.schemeSpecificPart)
        ui.activityRule.scenario.onActivity { activity ->
            // ActivityScenario identifies its activity by the original intent during teardown.
            val original = activity.intent
            try { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, intent) }
            finally { activity.intent = original }
        }
        ui.onNodeWithText("Day").assertIsDisplayed()
        ui.onNodeWithText("Month").assertIsDisplayed()
    }

    @Test fun customReminderRedactsPrivateDetailsAndDoneDismissesOnlyItsOccurrence() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val reminders = ReminderNotifications(app)
        val start = System.currentTimeMillis() + 10 * MINUTE
        val rule = Rule(name = "Work", marker = "#work", reminderText = "Bring notes to {event}")
        val event = CalendarEvent(42, 3, "Private review", "#work", start, start + 30 * MINUTE)
        val first = Session(rule, event)
        val week = 7 * 24 * 60 * MINUTE
        val next = Session(rule, event.copy(start = start + week, end = event.end + week))
        assertTrue(reminders.post(first))
        assertTrue(reminders.post(next))
        assertEquals(2, notices().size)
        val notice = notices().single { it.tag == first.reminderKey }.notification
        fun visibleText(n: Notification) = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT).joinToString(" ") { n.extras.getCharSequence(it).toString() }
        assertTrue(visibleText(notice).contains("Bring notes to Private review"))
        val done = notice.actions.orEmpty().singleOrNull { it.title.toString() == "Done" }
        assertNotNull("A reminder needs a one-tap Done action", done)
        assertEquals(Notification.VISIBILITY_PRIVATE, notice.visibility)
        assertNotNull("Lock screen needs a generic public version", notice.publicVersion)
        val publicText = visibleText(notice.publicVersion)
        assertFalse(publicText.contains(event.title))
        assertFalse(publicText.contains("Bring notes"))
        // Robolectric resolves manifest receivers but only dispatches to registered instances.
        val intent = shadowOf(done!!.actionIntent).savedIntent
        assertEquals(AutomationReceiver::class.java.name, intent.component?.className)
        assertFalse(app.packageManager.getReceiverInfo(requireNotNull(intent.component), 0).exported)
        val receiver = AutomationReceiver()
        app.registerReceiver(receiver, IntentFilter(ReminderNotifications.DONE).apply {
            addDataScheme("timeleft")
        }, Context.RECEIVER_NOT_EXPORTED)
        try {
            done.actionIntent.send()
            shadowOf(Looper.getMainLooper()).idle()
        } finally { app.unregisterReceiver(receiver) }
        assertEquals(listOf(next.reminderKey), notices().map { it.tag })
    }
}
