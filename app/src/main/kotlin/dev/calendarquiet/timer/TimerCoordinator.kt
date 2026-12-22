package dev.calendarquiet.timer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import dev.calendarquiet.AndroidBluetooth
import dev.calendarquiet.core.CalendarWindow
import dev.calendarquiet.core.Countdown
import dev.calendarquiet.core.EventFocus
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import dev.calendarquiet.core.TimerSuggestions
import dev.calendarquiet.core.eventFocus
import dev.calendarquiet.core.focusFit
import dev.calendarquiet.core.FocusProgress
import dev.calendarquiet.data.Occurrence
import dev.calendarquiet.data.UiCalendars
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TimerCoordinator(private val context: Context) {
    val store = TimerStore(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = TimerNotifications(context)
    private val mutableOngoing = MutableStateFlow(notifications.showOngoing)
    val showOngoing = mutableOngoing.asStateFlow()
    private val mutex = Mutex()
    private data class AlarmKey(val type: Int, val at: Long, val exact: Boolean)
    private data class PresentationKey(val revision: Long, val today: Int, val cycle: Int, val every: Int,
                                       val notificationsEnabled: Boolean, val zone: String, val day: Long)
    private var alarmInitialized = false
    private var installedAlarm: AlarmKey? = null
    private var presented: PresentationKey? = null
    private val mutableState = MutableStateFlow(store.read())
    val state = mutableState.asStateFlow()
    private val devices = MutableStateFlow("Devices")
    val deviceHeading = devices.asStateFlow()
    val nearby = dev.calendarquiet.core.Nearby(context.noBackupFilesDir, "Android", mutableState.value.replica) { edit ->
        kotlinx.coroutines.runBlocking {
            mutex.withLock {
                // Settle a local deadline before merging the same completion
                // arriving from a faster peer, so the origin can still alert.
                val activeBefore = mutableState.value.active
                if (mutableState.value.activeAlreadyCredited || activeBefore != null && !activeBefore.isPaused &&
                    activeBefore.remaining(System.currentTimeMillis(), SystemClock.elapsedRealtime(), bootCount()) <= 0) {
                    refreshLocked()
                }
                val current = mutableState.value
                val next = edit(current)
                if (next != current) {
                    val active = next.active
                    val local = if (active == null || !active.canPause || active.isPaused ||
                        active == current.active) active else active.copy(
                            elapsedDeadline = SystemClock.elapsedRealtime() + active.endsAt - System.currentTimeMillis(),
                            bootCount = bootCount())
                    commit(next.copy(active = local))
                    refreshLocked()
                }
                mutableState.value
            }
        }
    }
    init {
        nearby.installBluetooth { AndroidBluetooth(context.applicationContext, it) }
        nearby.observeHeading { devices.value = it }
    }
    private val mutableCalendarSelection = MutableStateFlow(store.calendarIds())
    val calendarSelection = mutableCalendarSelection.asStateFlow()

    private val currentBoot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    fun bootCount(): Int = currentBoot
    suspend fun refresh(forcePresentation: Boolean = false, forceAlarm: Boolean = false, restoreNotification: Boolean = false) = mutex.withLock {
        refreshLocked(forcePresentation, forceAlarm, restoreNotification)
    }

    suspend fun startDuration(kind: TimerKind, minutes: Int, rememberDuration: Boolean = true, title: String? = null,
                              plannedBreak: Int? = null) = mutex.withLock {
        refreshLocked()
        startDurationLocked(kind, minutes, rememberDuration, title, plannedBreak = plannedBreak)
    }

    suspend fun startSuggestedFocus(suggestions: TimerSuggestions, minutes: Int, title: String) = mutex.withLock {
        refreshLocked()
        val now = System.currentTimeMillis()
        check(suggestions.focusFit(now) == minutes) { "The gap changed. Check the latest suggestion." }
        startDurationLocked(TimerKind.FOCUS, minutes, rememberDuration = false, title = title, now = now)
    }

    internal suspend fun startEventFocus(original: Occurrence, proposal: EventFocus, revision: Long,
        cache: UiCalendars, generation: Long, stillSelected: () -> Boolean) {
        // A slow provider must never block manual timer controls. Recheck its generation
        // and the exact displayed proposal under the same lock as the timer mutation.
        val at = System.currentTimeMillis()
        val window = CalendarWindow(at - MINUTE, at + 4 * HOUR, original.selectedIds)
        val events = cache.verify(original, generation, window)
        mutex.withLock {
            refreshLocked()
            val current = mutableState.value
            val now = System.currentTimeMillis()
            currentCoroutineContext().ensureActive()
            check(current.active == null && current.revision == revision && proposal.minutes > 0)
            check(now >= window.from && now + current.focusMinutes * MINUTE <= window.until)
            check(original.zone == java.time.ZoneId.systemDefault() && original.selectedIds == calendarSelection.value)
            check(eventFocus(original.event, events, now, original.zone, current.focusMinutes) == proposal)
            check(stillSelected() && cache.isCurrent(generation))
            startDurationLocked(TimerKind.FOCUS, proposal.minutes, rememberDuration = false, now = now)
        }
    }

    suspend fun switchDuration(id: String, kind: TimerKind, minutes: Int) = mutex.withLock {
        refreshLocked()
        val active = mutableState.value.active ?: return@withLock
        if (active.id != id || !active.canPause || active.kind == kind) return@withLock
        startDurationLocked(kind, minutes, rememberDuration = false, replacing = id)
    }

    private fun startDurationLocked(kind: TimerKind, minutes: Int, rememberDuration: Boolean = true,
                                    title: String? = null, replacing: String? = null, now: Long = System.currentTimeMillis(),
                                    plannedBreak: Int? = null) {
        check(mutableState.value.active?.id == replacing) { "A timer is already running." }
        val previous = mutableState.value
        val rest = kind == previous.nextSessionKind && previous.completed?.plannedBreakMinutes == minutes
        val timer = Countdown.duration(kind, minutes, now, SystemClock.elapsedRealtime(), bootCount(),
            if (rest) "Break" else title, plannedBreak)
        save(previous.copy(active = timer, completed = null,
            focusMinutes = if (rememberDuration && kind == TimerKind.FOCUS) minutes else previous.focusMinutes,
            breakMinutes = if (rememberDuration && kind == TimerKind.BREAK) minutes else previous.breakMinutes,
            longBreakMinutes = if (rememberDuration && kind == TimerKind.LONG_BREAK) minutes else previous.longBreakMinutes))
        publish()
        notifications.started(timer)
    }

    suspend fun startUntil(kind: TimerKind, title: String, endsAt: Long, isCurrent: () -> Boolean = { true }) = mutex.withLock {
        require(kind == TimerKind.EVENT || kind == TimerKind.FREE_TIME)
        refreshLocked()
        check(mutableState.value.active == null) { "A timer is already running." }
        check(isCurrent())
        val timer = Countdown(kind = kind, title = title.ifBlank { "Timer" }, startedAt = System.currentTimeMillis(), endsAt = endsAt)
        save(mutableState.value.copy(active = timer, completed = null))
        publish()
    }

    suspend fun saveSettings(focus: Int?, shortBreak: Int?, longBreak: Int?, every: Int?) = mutex.withLock {
        save(mutableState.value.withDurations(focus, shortBreak, longBreak, every))
        publish()
    }

    suspend fun setShowOngoing(enabled: Boolean) = mutex.withLock {
        notifications.setShowOngoing(enabled)
        mutableOngoing.value = enabled
        refreshLocked(forcePresentation = true)
    }

    suspend fun saveDailyGoal(goal: Int) = mutex.withLock {
        require(goal in 1..12)
        refreshLocked()
        val progress = mutableState.value.progress!!
        if (progress.dailyGoal != goal) {
            save(mutableState.value.copy(progress = progress.copy(dailyGoal = goal)))
        }
    }

    suspend fun pauseOrResume(id: String) = mutex.withLock {
        refreshLocked()
        updatePauseLocked(id)
    }

    private fun updatePauseLocked(id: String) {
        val timer = mutableState.value.active?.takeIf { it.id == id && it.canPause } ?: return
        val next = if (timer.isPaused) timer.resume(System.currentTimeMillis(), SystemClock.elapsedRealtime(), bootCount())
            else timer.pause(System.currentTimeMillis(), SystemClock.elapsedRealtime(), bootCount())
        save(mutableState.value.copy(active = next))
        publish()
    }

    suspend fun extend(id: String, minutes: Int) = mutex.withLock {
        refreshLocked()
        val timer = mutableState.value.active?.takeIf { it.id == id } ?: return@withLock
        extendLocked(timer, minutes)
    }

    private fun extendLocked(timer: Countdown, minutes: Int) {
        save(mutableState.value.copy(active = timer.extend(minutes)))
        publish()
    }

    suspend fun clear(id: String? = null) = mutex.withLock {
        // Settle an already elapsed timer before interpreting a late Stop tap.
        refreshLocked()
        if (id != null && mutableState.value.active?.id != id) return@withLock
        clearLocked()
    }

    suspend fun dismissCompletion(id: String) = mutex.withLock {
        if (mutableState.value.completed?.id == id) clearLocked()
    }

    private fun clearLocked() {
        save(mutableState.value.copy(active = null, completed = null))
        publish()
    }

    // PendingIntents are tied to the exact rendered state. Repeated or old taps cannot
    // pause a replacement timer, stop a newer session, or accidentally start another one.
    suspend fun handleAction(action: String?, revision: Long) = mutex.withLock {
        refreshLocked()
        val current = mutableState.value
        if (revision != current.revision) return@withLock
        when (action) {
            TimerReceiver.PAUSE -> current.active?.takeIf { !it.isPaused }?.let { updatePauseLocked(it.id) }
            TimerReceiver.RESUME -> current.active?.takeIf { it.isPaused }?.let { updatePauseLocked(it.id) }
            TimerReceiver.EXTEND -> current.active?.takeIf { it.canExtendBy(1) }?.let { extendLocked(it, 1) }
            TimerReceiver.STOP -> if (current.active != null) clearLocked()
            TimerReceiver.DONE -> if (current.completed != null) clearLocked()
            TimerReceiver.START_FOCUS -> if (current.active == null) startDurationLocked(TimerKind.FOCUS, current.focusMinutes)
            TimerReceiver.START_BREAK -> if (current.active == null) startDurationLocked(current.nextBreakKind, current.minutesFor(current.nextBreakKind))
            TimerReceiver.START_NEXT -> if (current.active == null)
                startDurationLocked(current.nextSessionKind, current.nextSessionMinutes, rememberDuration = false)
            TimerReceiver.START_PLAN -> if (current.active == null)
                startDurationLocked(TimerKind.FOCUS, current.focusMinutes, rememberDuration = false, plannedBreak = current.longBreakMinutes)
        }
    }

    suspend fun selectCalendars(ids: Set<Long>?) = mutex.withLock {
        store.selectCalendars(ids)
        mutableCalendarSelection.value = ids
    }

    private fun save(state: TimerState) {
        val current = mutableState.value
        if (state != current) {
            val next = nearby.record(current, state)
            commit(next)
            if (next.replica != current.replica) nearby.changed()
        }
    }

    // A received edit already carries its peer version. Commit it directly so
    // receiving a change never creates a competing local edit.
    private fun commit(state: TimerState) {
        val current = mutableState.value
        val next = state.withActionRevisionFrom(current)
        store.write(next)
        mutableState.value = next
        if (next.revision != current.revision && (current.completed != null || next.active?.id != current.active?.id)) {
            notifications.clearFinished()
        }
    }

    private fun refreshLocked(forcePresentation: Boolean = false, forceAlarm: Boolean = false, restoreNotification: Boolean = false) {
        val previous = mutableState.value
        val now = System.currentTimeMillis()
        val elapsedNow = SystemClock.elapsedRealtime()
        val boot = bootCount()
        val rebased = previous.copy(active = previous.active?.rebaseWallClock(now, elapsedNow, boot),
            progress = previous.progress ?: FocusProgress.importHistory(previous.focusFinishedAt, now, java.time.ZoneId.systemDefault()))
        val next = rebased.completeDue(now, elapsedNow, boot)
        save(next)
        publish(forcePresentation, forceAlarm, restoreNotification)
        val expired = previous.active
        if (expired != null && next.active == null && !previous.activeAlreadyCredited && (!nearby.enabled || !previous.mirrored)) {
            val finishedAt = expired.finishTime(now, elapsedNow, boot)
            notifications.finished(expired, mutableState.value, late = now - finishedAt > 5 * MINUTE)
        }
    }

    private fun alarmIntent() = PendingIntent.getBroadcast(context, 700,
        Intent(context, TimerReceiver::class.java).setAction(TimerReceiver.REFRESH),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun publish(forcePresentation: Boolean = false, forceAlarm: Boolean = false, restoreNotification: Boolean = false) {
        val state = mutableState.value
        val timer = state.active
        val boot = bootCount()
        val desiredAlarm = timer?.takeUnless { it.isPaused }?.let {
            val elapsed = it.usesElapsedClock(boot)
            AlarmKey(if (elapsed) AlarmManager.ELAPSED_REALTIME_WAKEUP else AlarmManager.RTC_WAKEUP,
                if (elapsed) it.elapsedDeadline!! else it.endsAt, alarms.canScheduleExactAlarms())
        }
        // The completion alarm changes only with its deadline/clock/access, or after
        // Android explicitly invalidates it. UI refreshes do not churn AlarmManager.
        if (!alarmInitialized || forceAlarm || desiredAlarm != installedAlarm) {
            val pending = alarmIntent()
            var effectiveAlarm = desiredAlarm
            if (desiredAlarm == null) alarms.cancel(pending)
            else try {
                if (desiredAlarm.exact) alarms.setExactAndAllowWhileIdle(desiredAlarm.type, desiredAlarm.at, pending)
                else alarms.setAndAllowWhileIdle(desiredAlarm.type, desiredAlarm.at, pending)
            } catch (_: SecurityException) {
                alarms.setAndAllowWhileIdle(desiredAlarm.type, desiredAlarm.at, pending)
                effectiveAlarm = desiredAlarm.copy(exact = false)
            }
            installedAlarm = effectiveAlarm
            alarmInitialized = true
        }
        val zone = java.time.ZoneId.systemDefault()
        // The widget shows these counts independently of its action tokens.
        val presentation = PresentationKey(state.revision, state.completedToday(System.currentTimeMillis(), zone),
            state.focusesInCycle, state.longBreakEvery, notifications.enabled(), zone.id,
            java.time.LocalDate.now(zone).toEpochDay())
        if (forcePresentation || presentation != presented ||
            (restoreNotification && timer != null && presentation.notificationsEnabled && !notifications.hasRunning())) {
            if (timer == null || !presentation.notificationsEnabled) notifications.clearRunning()
            else notifications.running(timer, boot, state.revision, state.mirrored)
            TimerWidget.render(context, state, boot)
            presented = presentation
        }
    }
}
