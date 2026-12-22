package dev.calendarquiet

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.CalendarContract
import dev.calendarquiet.automation.Automation
import dev.calendarquiet.automation.AutomationReceiver
import dev.calendarquiet.automation.CalendarJobService
import dev.calendarquiet.automation.ReminderNotifications
import dev.calendarquiet.automation.Scheduler
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.EventReminders
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.Rule
import dev.calendarquiet.core.Session
import dev.calendarquiet.data.EventReminderSettings
import dev.calendarquiet.data.Occurrence
import dev.calendarquiet.data.Store
import dev.calendarquiet.timer.TimerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.util.ReflectionHelpers
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Synthetic provider only. Exercise the real CalendarContract reader, including its source filters. */
class ReminderCalendars : ContentProvider() {
    @Volatile var events = emptyList<CalendarEvent>()
    @Volatile var unavailable = false
    @Volatile var workName = "Work"
    @Volatile var workAccount = ""
    @Volatile var emptyDirectory = false
    @Volatile var workPresent = true
    @Volatile var workVisible = true
    @Volatile var workSynced = true
    @Volatile var workAccess: Int? = CalendarContract.Calendars.CAL_ACCESS_EDITOR
    @Volatile var onRead: (() -> Unit)? = null
    @Volatile var rejectWindow: ((Long, Long) -> Boolean)? = null
    @Volatile var reads = 0

    override fun onCreate() = true
    override fun query(uri: Uri, columns: Array<out String>?, selection: String?, args: Array<out String>?,
        order: String?): MatrixCursor? {
        onRead?.invoke()
        if (unavailable) return null
        return MatrixCursor(requireNotNull(columns)).apply {
            if (uri.pathSegments.first() == "calendars") {
                if (emptyDirectory) return@apply
                val requested = uri.lastPathSegment?.toLongOrNull()
                fun source(id: Long, name: String, visible: Int, access: Int?) {
                    if (requested != null && id != requested) return
                    addRow(columnNames.map { column ->
                        when (column) {
                            CalendarContract.Calendars._ID -> id
                            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME -> name
                            CalendarContract.Calendars.ACCOUNT_NAME -> if (id == 1L) workAccount else ""
                            CalendarContract.Calendars.ACCOUNT_TYPE -> "LOCAL"
                            CalendarContract.Calendars.VISIBLE -> visible
                            CalendarContract.Calendars.SYNC_EVENTS -> if (id == 1L && !workSynced) 0 else 1
                            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL -> access
                            else -> error("Unexpected calendar projection: $column")
                        }
                    })
                }
                if (workPresent) source(1, workName, if (workVisible) 1 else 0, workAccess)
                source(2, "Personal", 1, CalendarContract.Calendars.CAL_ACCESS_OWNER)
                source(3, "Hidden", 0, CalendarContract.Calendars.CAL_ACCESS_EDITOR)
            } else {
                check(uri.pathSegments.first() == "instances")
                reads++
                val (from, until) = uri.pathSegments.takeLast(2).map(String::toLong)
                if (rejectWindow?.invoke(from, until) == true) {
                    close()
                    return null
                }
                for (event in events) {
                    if (event.end <= from || event.start >= until) continue
                    if (event.calendarId.toString() !in args.orEmpty().drop(1)) continue
                    addRow(arrayOf<Any?>(event.id, event.calendarId, event.title, event.description, event.start, event.end,
                        if (event.allDay) 1 else 0, if (event.declined) CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
                            else CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED,
                        if (event.busy) CalendarContract.Events.AVAILABILITY_BUSY else CalendarContract.Events.AVAILABILITY_FREE,
                        event.displayColor))
                }
            }
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?) = error("Read only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = error("Read only")
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = error("Read only")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EventReminderDeliveryTest {
    private val app get() = RuntimeEnvironment.getApplication().quietApp
    private val automation get() = app.automation
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val jobs get() = app.getSystemService(JobScheduler::class.java)
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    @Suppress("DEPRECATION") // The pending intent is exposed only by this field in Robolectric 4.18.
    private fun ShadowAlarmManager.ScheduledAlarm.intent() = operation?.let { shadowOf(it).savedIntent }
    private fun wake() = alarms.scheduledAlarms.singleOrNull {
        it.intent()?.component?.className == AutomationReceiver::class.java.name
    }
    private fun active() = manager.activeNotifications.filter { it.notification.category == Notification.CATEGORY_REMINDER }
    private fun delivered() = automation.store.delivered(System.currentTimeMillis())
    private lateinit var provider: ReminderCalendars
    private lateinit var event: CalendarEvent
    private val enabled = EventReminderSettings(enabled = true)

    @Before fun init() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.POST_NOTIFICATIONS)
        provider = Robolectric.setupContentProvider(ReminderCalendars::class.java, CalendarContract.AUTHORITY)
        val start = System.currentTimeMillis() + 10 * MINUTE
        event = CalendarEvent(41, 1, "Project meeting", "Private notes", start, start + 30 * MINUTE)
        provider.events = listOf(event)
    }

    @Test fun confirmedRevocationRetiresSessionsBeforeHeldReadsCanPublish() = runBlocking {
        val source = app.uiCalendars.sources().first()
        val token = app.uiCalendars.generation()
        val live = event.copy(start = System.currentTimeMillis() - MINUTE, description = "#focus")
        val rule = automation.store.rules().single().copy(reminderLeadMinutes = 0, hiddenPackages = setOf("test.chat"))
        provider.events = listOf(live)
        automation.store.saveRules(listOf(rule))
        automation.setEnabled(true)
        assertEquals(live, automation.status.value.active.single().event)
        assertNotNull(automation.snoozeDeadline("test.chat"))
        assertEquals(Session(rule, live).reminderKey, active().single().tag)
        val ledger = delivered()
        val oldRead = CountDownLatch(1)
        val releaseOld = CountDownLatch(1)
        val freshRead = CountDownLatch(1)
        val releaseFresh = CountDownLatch(1)
        // The first query already selected the old source. The next one must not be needed to hide its data.
        provider.rejectWindow = { _, _ ->
            val old = oldRead.count != 0L
            (if (old) oldRead else freshRead).countDown()
            check((if (old) releaseOld else releaseFresh).await(5, TimeUnit.SECONDS))
            false
        }
        val previous = async(Dispatchers.IO) { automation.reconcile() }
        try {
            assertTrue(oldRead.await(3, TimeUnit.SECONDS))
            provider.workVisible = false
            val original = Occurrence(live, source, null, ZoneId.systemDefault())
            assertTrue(runCatching { app.uiCalendars.verify(original, token) }.isFailure)
            withTimeout(2_000) { while (automation.status.value.active.isNotEmpty() || active().isNotEmpty()) delay(5) }
            assertTrue(automation.status.value.upcoming.isEmpty())
            releaseOld.countDown()
            previous.await()
            assertTrue(freshRead.await(3, TimeUnit.SECONDS))
            assertTrue(automation.status.value.active.isEmpty() && automation.status.value.upcoming.isEmpty())
            assertNull(automation.snoozeDeadline("test.chat"))
            assertTrue(active().isEmpty())
        } finally {
            releaseOld.countDown()
            releaseFresh.countDown()
        }
        withTimeout(2_000) { automation.status.first { !it.loading } }
        assertEquals(ledger, delivered())
    }

    @Test fun confirmedRevocationKeepsOtherEventOnlyRemindersAndReceipts() = runBlocking {
        val source = app.uiCalendars.sources().first()
        val token = app.uiCalendars.generation()
        val other = event.copy(calendarId = 2, id = 42, title = "Other calendar")
        provider.events = listOf(event, other)
        automation.setEventReminders(enabled)
        assertFalse(automation.store.enabled)
        assertEquals(2, active().size)
        val ledger = delivered()
        provider.workVisible = false
        val original = Occurrence(event, source, null, ZoneId.systemDefault())
        assertTrue(runCatching { app.uiCalendars.verify(original, token) }.isFailure)
        withTimeout(2_000) { while (active().size == 2) delay(5) }
        assertEquals(EventReminders.key(other), active().single().tag)
        assertEquals(ledger, delivered())
    }

    @Test fun otherQuietSourceExplicitSelectionKeepsOrdinaryReminderWhenSyncStops() = runBlocking {
        val cache = app.uiCalendars
        val sources = cache.sources()
        val ids = setOf(1L, 2L)
        app.timers.selectCalendars(ids)
        val work = event.copy(start = System.currentTimeMillis() - MINUTE, description = "#focus")
        val personal = work.copy(calendarId = 2, id = 42, title = "Personal")
        val ordinary = work.copy(id = 43, title = "Ordinary", description = "")
        val rule = automation.store.rules().single().copy(reminderLeadMinutes = 0)
        provider.events = listOf(work, personal, ordinary)
        automation.store.saveRules(listOf(rule))
        automation.setEnabled(true)
        automation.setEventReminders(enabled.copy(leadMinutes = 0))
        val kept = setOf(Session(rule, personal).reminderKey, EventReminders.key(ordinary))
        assertEquals(kept + Session(rule, work).reminderKey, active().map { it.tag }.toSet())
        val receipts = delivered()
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        provider.rejectWindow = { from, until ->
            if (until - from > 2 * 24 * 60 * MINUTE) {
                held.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            false
        }
        try {
            provider.workSynced = false
            val original = Occurrence(personal, sources.single { it.id == 2L }, ids, ZoneId.systemDefault())
            cache.verify(original, cache.generation())
            assertTrue("Quiet did not reconcile after verified sync loss", held.await(2, TimeUnit.SECONDS))
            assertEquals(personal, automation.status.value.active.single().event)
            assertEquals(kept, active().map { it.tag }.toSet())
        } finally { release.countDown() }
        withTimeout(2_000) { automation.status.first { !it.loading } }
        assertEquals(kept, active().map { it.tag }.toSet())
        // The custom alert already covered this instant. Record the ordinary receipt without reposting.
        assertEquals(receipts + (EventReminders.key(work) to work.end), delivered())
        val source = cache.sources().single { it.id == 1L }
        assertFalse(source.syncEnabled)
        val prior = sources.single { it.id == 1L }
        assertTrue(cache.verify(Occurrence(ordinary, prior, ids, ZoneId.systemDefault()), cache.generation()).isEmpty())
    }

    @Test fun offByDefaultThenOnlyBusySelectedOccurrencesSurviveWithoutQuietRules() = runBlocking {
        automation.reconcile()
        assertEquals(0, provider.reads)
        assertNull(wake())
        assertNull(jobs.getPendingJob(Scheduler.CALENDAR_JOB))
        val hidden = event.copy(calendarId = 3)
        provider.events = listOf(event, hidden, hidden.copy(id = 42, declined = true),
            hidden.copy(id = 43, busy = false), hidden.copy(id = 44, allDay = true))
        TimerStore(app).selectCalendars(setOf(3))
        automation.setEventReminders(enabled)
        assertFalse(automation.canRunRules)
        assertTrue(automation.canSchedule)
        assertEquals(1, provider.reads)
        val notice = active().single()
        assertEquals(EventReminders.key(hidden), notice.tag)
        assertEquals(event.start, notice.notification.`when`)
        assertTrue(notice.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(":"))
        assertFalse(notice.notification.extras.toString().contains(event.description))
        assertFalse(automation.store.prefs.all.toString().contains(event.title))
        assertTrue(notice.tag in delivered())
        TimerStore(app).selectCalendars(emptySet())
        automation.reconcile(fromUi = true)
        assertTrue(active().isEmpty())
        assertEquals(1, provider.reads)
        automation.setEventReminders(EventReminderSettings())
        assertNull(wake())
        assertNull(jobs.getPendingJob(Scheduler.CALENDAR_JOB))
        assertNull(jobs.getPendingJob(Scheduler.PERIODIC_JOB))
    }

    @Test fun scheduledAlarmDeliversOnceAndAProcessRestartDoesNotReplayIt() = runBlocking {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val later = event.copy(start = event.start + 2 * MINUTE)
        provider.events = listOf(later)
        automation.setEventReminders(enabled)
        val alarm = requireNotNull(wake())
        assertEquals(later.start - 10 * MINUTE, alarm.triggerAtMs)
        assertTrue(alarm.isAllowWhileIdle)
        assertEquals(0L, alarm.windowLengthMs)
        assertNotNull(jobs.getPendingJob(Scheduler.CALENDAR_JOB))
        assertNotNull(jobs.getPendingJob(Scheduler.PERIODIC_JOB))
        assertTrue(active().isEmpty())

        val receiver = AutomationReceiver()
        val action = requireNotNull(alarm.intent()).action
        app.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        try {
            // Move the event into its due window before firing the real alarm's pending intent.
            provider.events = listOf(event)
            alarms.fireAlarm(alarm)
            shadowOf(Looper.getMainLooper()).idle()
            withTimeout(5_000) { automation.status.first { !it.loading && it.nextWake > alarm.triggerAtMs } }
        } finally { app.unregisterReceiver(receiver) }
        val notice = active().single()
        assertEquals(EventReminders.key(event), notice.tag)
        manager.cancel(notice.tag, notice.id)
        Automation(app).reconcile(fromUi = true)
        assertTrue(active().isEmpty())
        assertEquals(enabled, Automation(app).eventReminders.value)
    }

    @Test fun bootRestoresEventOnlyAlarmsAndCalendarChangesRearmWithoutExactAccess() = runBlocking {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val later = event.copy(start = event.start + 2 * MINUTE)
        provider.events = listOf(later)
        Store(app).eventReminders = enabled
        val boot = Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(app.packageName)
        assertTrue(app.packageManager.queryBroadcastReceivers(boot, 0).any {
            it.activityInfo.name == AutomationReceiver::class.java.name && !it.activityInfo.exported
        })
        val receiver = AutomationReceiver()
        app.registerReceiver(receiver, IntentFilter(boot.action), Context.RECEIVER_NOT_EXPORTED)
        try {
            app.sendBroadcast(boot)
            shadowOf(Looper.getMainLooper()).idle()
            withTimeout(5_000) { automation.status.first { !it.loading && it.nextWake > 0 } }
        } finally { app.unregisterReceiver(receiver) }
        val alarm = requireNotNull(wake())
        assertEquals(later.start - 10 * MINUTE, alarm.triggerAtMs)
        assertTrue(alarm.isAllowWhileIdle && alarm.windowLengthMs != 0L)
        assertFalse(automation.canRunRules)

        val previous = requireNotNull(jobs.getPendingJob(Scheduler.CALENDAR_JOB))
        val controller = Robolectric.buildService(CalendarJobService::class.java).create()
        try {
            val params = ReflectionHelpers.callConstructor(JobParameters::class.java)
            ReflectionHelpers.setField(params, "jobId", Scheduler.CALENDAR_JOB)
            provider.events = listOf(event)
            assertTrue(controller.get().onStartJob(params))
            withTimeout(5_000) {
                while (jobs.getPendingJob(Scheduler.CALENDAR_JOB) === previous) {
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(5)
                }
            }
            assertEquals(EventReminders.key(event), active().single().tag)
            assertNotNull(jobs.getPendingJob(Scheduler.CALENDAR_JOB))
            assertTrue(controller.get().onStopJob(params))
        } finally { controller.destroy() }
    }

    @Test fun customReminderAtADifferentTimeKeepsItsOwnWakeAfterEventRemindersAreDisabled() = runBlocking {
        val rule = Rule(name = "Later", marker = "#work", reminderText = "Bring notes", reminderLeadMinutes = 5)
        val work = event.copy(description = "#work")
        provider.events = listOf(work)
        automation.store.saveRules(listOf(rule))
        automation.store.enabled = true
        automation.setEventReminders(enabled)
        assertEquals(EventReminders.key(work), active().single().tag)
        val custom = Session(rule, work)
        assertEquals(custom.reminderAt, requireNotNull(wake()).triggerAtMs)
        assertFalse(custom.reminderKey in delivered())
        automation.setEventReminders(enabled.copy(enabled = false))
        assertTrue(active().isEmpty())
        assertEquals(custom.reminderAt, requireNotNull(wake()).triggerAtMs)
        assertTrue(automation.canRunRules)
    }

    @Test fun blockedPermissionDoesNotConsumeAnOccurrenceAndCalendarRevocationClearsIt() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        automation.setEventReminders(enabled)
        assertTrue(delivered().isEmpty())
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(false)
        automation.reconcile(fromUi = true)
        assertTrue(delivered().isEmpty())
        assertTrue(active().isEmpty())
        shadowOf(manager).setNotificationsEnabled(true)
        automation.reconcile(fromUi = true)
        assertEquals(EventReminders.key(event), active().single().tag)
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        automation.reconcile(fromUi = true)
        assertTrue(active().isEmpty())
        assertNull(wake())
        assertNull(jobs.getPendingJob(Scheduler.CALENDAR_JOB))
    }

    @Test fun blockedChannelPreventsCustomAndOrdinaryReceipts() = runBlocking {
        manager.createNotificationChannel(NotificationChannel("reminders", "Reminders", NotificationManager.IMPORTANCE_NONE))
        provider.events = listOf(event, event.copy(id = 42, description = "#focus"))
        automation.setEnabled(true)
        automation.setEventReminders(enabled)
        assertEquals(ReminderNotifications.Access.CHANNEL_BLOCKED, automation.reminders.access())
        assertTrue(delivered().isEmpty())
        assertTrue(active().isEmpty())
        assertFalse(automation.reminders.test(10))
    }

    @Test fun interpolatedMessagesNameTheEventOnlyOnceInEachNotificationLayout() {
        val starter = automation.store.rules().single()
        val custom = starter.copy(reminderText = "Bring the notes for {event}. " + "Review the agenda. ".repeat(12))
        for (rule in listOf(starter, custom)) {
            assertTrue(automation.reminders.post(Session(rule, event)))
            val extras = active().single().notification.extras
            val heading = rule.reminderText.replace("{event}", event.title)
            assertEquals(heading, extras.getCharSequence(Notification.EXTRA_TITLE).toString())
            val timing = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
            assertTrue(timing.contains(":"))
            assertFalse(timing.contains(event.title))
            assertEquals(timing, extras.getCharSequence(Notification.EXTRA_TITLE_BIG).toString())
            assertEquals(heading, extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
        }
    }

    @Test fun blankTitlesHaveAFallbackAndPlainCustomMessagesKeepTheEventName() {
        val starter = automation.store.rules().single()
        val blank = event.copy(title = "   ")
        assertTrue(automation.reminders.post(Session(starter, blank)))
        assertEquals("Time to focus: Untitled event",
            active().single().notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        val plain = starter.copy(reminderText = "Bring notes")
        assertTrue(automation.reminders.post(Session(plain, event)))
        val extras = active().single().notification.extras
        assertEquals(event.title, extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        val detail = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(detail.contains(plain.reminderText) && detail.contains(":"))
    }

    @Test fun distinctCustomInstructionsAtTheSameTimeBothSurviveWithoutAGenericThirdAlert() = runBlocking {
        val first = Rule(name = "Work", marker = "#work", reminderText = "Bring the notes")
        val second = Rule(name = "Travel", marker = "#travel", reminderText = "Leave for the station")
        val meeting = event.copy(description = "#work #travel")
        provider.events = listOf(meeting)
        automation.store.saveRules(listOf(first, second))
        automation.store.enabled = true
        automation.setEventReminders(enabled)
        val keys = setOf(first, second).map { Session(it, meeting).reminderKey }.toSet()
        assertEquals(keys, active().map { it.tag }.toSet())
        automation.reminders.dismiss(Session(first, meeting).reminderKey)
        automation.reconcile()
        assertEquals(Session(second, meeting).reminderKey, active().single().tag)
        automation.setEnabled(false)
        assertTrue(active().isEmpty())
    }

    @Test fun customAndRegularRemindersKeepSeparateCalendarsAndNeverDoubleAlertOnPause() = runBlocking {
        val custom = Rule(name = "Meeting", marker = "#work", reminderText = "Bring notes")
        val work = event.copy(description = "#work")
        val other = event.copy(id = 42, calendarId = 2, description = "#work")
        val hidden = event.copy(id = 43, calendarId = 3, description = "#work")
        TimerStore(app).selectCalendars(setOf(1, 3))
        provider.events = listOf(work, other, hidden)
        automation.store.saveRules(listOf(custom))
        automation.store.enabled = true
        automation.setEventReminders(enabled)
        assertEquals(1, provider.reads)
        assertEquals(setOf(Session(custom, work).reminderKey, Session(custom, other).reminderKey,
            EventReminders.key(hidden)), active().map { it.tag }.toSet())
        automation.setEnabled(false)
        assertEquals(EventReminders.key(hidden), active().single().tag)
        assertNotNull(wake())
        assertTrue(automation.status.value.upcoming.isEmpty())
        provider.events = listOf(hidden.copy(title = "Changed"))
        automation.reconcile()
        assertTrue(active().isEmpty())
    }

    @Test fun anUnavailableProviderRetriesAndRescheduledEventsMoveTheirAlarm() = runBlocking {
        provider.unavailable = true
        automation.setEventReminders(enabled)
        assertNotNull(automation.status.value.reminderError)
        assertNotNull(wake())
        assertTrue(delivered().isEmpty())
        provider.unavailable = false
        automation.reconcile()
        assertNull(automation.status.value.reminderError)
        assertEquals(1, active().size)
        val moved = event.copy(start = event.start + 15 * MINUTE)
        provider.events = listOf(moved)
        automation.reconcile()
        assertTrue(active().isEmpty())
        assertEquals(moved.start - 10 * MINUTE, requireNotNull(wake()).triggerAtMs)
        automation.setEventReminders(enabled.copy(leadMinutes = 0))
        assertEquals(moved.start, requireNotNull(wake()).triggerAtMs)
    }
}
