package dev.calendarquiet.automation

import android.content.Context
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.EventReminders
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.RuleEngine
import dev.calendarquiet.core.Session
import dev.calendarquiet.core.selectCalendarSources
import dev.calendarquiet.data.CalendarLoss
import dev.calendarquiet.data.DeviceCalendars
import dev.calendarquiet.data.EventReminderSettings
import dev.calendarquiet.data.Store
import dev.calendarquiet.timer.TimerStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class AutomationStatus(
    val active: List<Session> = emptyList(),
    val upcoming: List<Session> = emptyList(),
    val lastRefresh: Long = 0,
    val nextWake: Long = 0,
    val message: String = "Automation is paused.",
    val loading: Boolean = false,
    val legacySoundCleanupNeeded: Boolean = false,
    val reminderError: String? = null,
)

class Automation(private val context: Context) {
    val store = Store(context)
    val calendars = DeviceCalendars(context)
    private val legacySound = LegacySoundCleanup(context, store)
    private val scheduler = Scheduler(context)
    internal val reminders = ReminderNotifications(context)
    private val selection = TimerStore(context)
    private val mutex = Mutex()
    // A provider read can block. Revocation must be able to retire its results without waiting for it.
    private val publication = Mutex()
    private var sourceGeneration = 0L
    private val mutableStatus = MutableStateFlow(AutomationStatus())
    val status = mutableStatus.asStateFlow()
    private val mutableEventReminders = MutableStateFlow(store.eventReminders)
    val eventReminders = mutableEventReminders.asStateFlow()
    private var pausedSettled = false
    // Derived from current calendar data. Never reuse a prior process's windows.
    @Volatile private var snoozeWindows = emptyMap<String, Long>()

    internal val canRunRules: Boolean get() = store.enabled && calendars.hasPermission()
    internal val canSchedule: Boolean get() = (store.enabled || store.eventReminders.enabled) && calendars.hasPermission()

    internal fun snoozeDeadline(packageName: String): Long? =
        if (canRunRules) snoozeWindows[packageName] else null

    internal suspend fun calendarsRevoked(loss: CalendarLoss?) {
        publication.withLock {
            sourceGeneration++
            snoozeWindows = emptyMap()
            val current = mutableStatus.value
            fun retained(session: Session) = loss != null && session.event.calendarId !in loss.removed &&
                session.event.calendarId !in loss.quietOnly
            mutableStatus.value = AutomationStatus(loading = true,
                active = current.active.filter(::retained), upcoming = current.upcoming.filter(::retained))
            reminders.clearRevoked(loss)
        }
        // Permission loss also needs the normal scheduler and notification cleanup.
        reconcile()
    }

    suspend fun reconcile(fromUi: Boolean = false) = mutex.withLock {
        // Pausing is still settled on process start, explicit changes and system
        // broadcasts. Reopening an already settled paused UI has no effects to redo.
        val settings = store.eventReminders
        val rulesEnabled = store.enabled
        val paused = !rulesEnabled && !settings.enabled
        if (fromUi && pausedSettled && paused) return@withLock
        pausedSettled = false
        val generation = publication.withLock {
            snoozeWindows = emptyMap()
            mutableStatus.value = mutableStatus.value.copy(loading = true)
            sourceGeneration
        }
        val now = System.currentTimeMillis()
        val cleanupNeeded = !legacySound.clear()
        try {
            if (paused || !calendars.hasPermission()) {
                scheduler.cancel()
                reminders.clearObsolete(now)
                mutableStatus.value = AutomationStatus(lastRefresh = now,
                    message = if (rulesEnabled) "Allow calendar access to start automation." else "Automation is paused.",
                    legacySoundCleanupNeeded = cleanupNeeded)
                pausedSettled = paused && !cleanupNeeded
                return@withLock
            }
            // Read instances once. Quiet rules follow visible, synced sources and each rule's own filter.
            // Event reminders follow the Calendar tab, including an explicit empty or hidden selection.
            val sources = calendars.calendars()
            val ruleIds = if (rulesEnabled) selectCalendarSources(sources, null).map { it.id }.toSet() else emptySet()
            val selected = if (settings.enabled) selectCalendarSources(sources, selection.calendarIds())
                .map { it.id }.toSet() else emptySet()
            val events = calendars.events(now - 24 * HOUR, now + 7 * 24 * HOUR, ruleIds + selected, sources)
            val sessions = if (rulesEnabled) RuleEngine.sessions(store.rules(), events.filter { it.calendarId in ruleIds })
                else emptyList()
            val prior = store.delivered(now)
            val delivered = prior.toMutableMap()
            val snapshot = RuleEngine.snapshot(sessions, now, delivered.keys)
            val lead = settings.leadMinutes.takeIf { settings.enabled }
            val plan = EventReminders.plan(events, lead, now, delivered.keys, selected, sessions)
            publication.withLock publish@{
                if (generation != sourceGeneration) return@publish
                reminders.clearObsolete(now, events.filter { it.calendarId in selected }, lead, sessions)

                fun deliver(event: CalendarEvent, key: String, minutes: Int, post: () -> Boolean) {
                    // A settings change must not replay a delivered alert. Two matching custom
                    // rules in this pass can each have their own instructions, even at the same time.
                    if (key in delivered) return
                    val instant = "${EventReminders.key(event)}:$minutes"
                    if (instant !in prior && !post()) return
                    delivered[instant] = event.end
                    delivered[key] = event.end
                    store.saveDelivered(delivered)
                }
                for (session in snapshot.reminders) {
                    deliver(session.event, session.reminderKey, session.rule.reminderLeadMinutes) { reminders.post(session) }
                }
                for (reminder in plan.due) {
                    deliver(reminder.event, reminder.key, settings.leadMinutes) { reminders.post(reminder) }
                }
                val nextWake = minOf(snapshot.nextWake, plan.nextWake)
                scheduler.schedule(nextWake)
                snoozeWindows = snapshot.snoozeUntil
                if (rulesEnabled) QuietNotificationListener.snoozeExisting()
                val message = when {
                    !rulesEnabled -> "Automation is paused."
                    snapshot.active.isEmpty() -> "Ready for your next matching event."
                    else -> "${snapshot.active.size} calendar rule(s) active."
                }
                mutableStatus.value = AutomationStatus(snapshot.active, sessions.filter { it.end > now }.take(30), now,
                    nextWake, message, legacySoundCleanupNeeded = cleanupNeeded)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            publication.withLock publish@{
                if (generation != sourceGeneration) return@publish
                snoozeWindows = emptyMap()
                reminders.clearObsolete(now)
                if (canSchedule) scheduler.schedule(now + MINUTE) else scheduler.cancel()
                mutableStatus.value = AutomationStatus(lastRefresh = now,
                    message = if (rulesEnabled) "Could not refresh calendar rules." else "Automation is paused.",
                    legacySoundCleanupNeeded = cleanupNeeded,
                    reminderError = if (settings.enabled) "Couldn’t refresh reminders. We’ll try again shortly." else null)
            }
        }
    }

    suspend fun setEventReminders(settings: EventReminderSettings) {
        mutex.withLock {
            store.eventReminders = settings
            mutableEventReminders.value = settings
        }
        reconcile()
    }

    suspend fun setEnabled(enabled: Boolean) {
        mutex.withLock {
            snoozeWindows = emptyMap()
            store.enabled = enabled
        }
        reconcile()
    }
    suspend fun updateRules(transform: (List<dev.calendarquiet.core.Rule>) -> List<dev.calendarquiet.core.Rule>) {
        mutex.withLock {
            snoozeWindows = emptyMap()
            store.saveRules(transform(store.rules()))
        }
        reconcile()
    }
}
