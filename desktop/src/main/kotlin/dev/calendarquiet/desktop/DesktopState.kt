package dev.calendarquiet.desktop

import dev.calendarquiet.core.Countdown
import dev.calendarquiet.core.EventReminders
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import java.time.Instant
import java.time.ZoneId

internal data class ReminderSettings(
    val enabled: Boolean = false,
    val leadMinutes: Int = EventReminders.DEFAULT_LEAD_MINUTES,
    val sound: Boolean = true,
)

internal data class DesktopState(
    val timers: TimerState = TimerState(),
    val sound: Boolean = true,
    val calendarPath: String? = null,
    val dark: Boolean = false,
    val panelMode: PanelMode = PanelMode.TIMERS,
    val eventReminders: ReminderSettings = ReminderSettings(),
    val reminderReceipts: Map<String, Long> = emptyMap(),
) {
    val pausedMillis get() = timers.active?.pausedRemaining
    val canPause get() = timers.active?.canPause == true
    val canExtend get() = timers.active?.canExtendBy(1) == true

    fun minutes(kind: TimerKind) = timers.minutesFor(kind)

    fun start(kind: TimerKind, now: Long, minutes: Int = minutes(kind), plannedBreak: Int? = null): DesktopState {
        check(timers.active == null)
        // The JVM has no portable, suspend-aware boot clock. Use the core's saved deadline path.
        val timer = Countdown.duration(kind, minutes, now, 0, -1,
            title = if (kind == TimerKind.BREAK) "Break" else null, plannedBreakMinutes = plannedBreak).copy(elapsedDeadline = null)
        return copy(timers = timers.copy(active = timer, completed = null))
    }

    fun until(kind: TimerKind, title: String, end: Long, now: Long): DesktopState {
        check(timers.active == null)
        require(kind == TimerKind.EVENT || kind == TimerKind.FREE_TIME)
        val timer = Countdown(kind = kind, title = title, startedAt = now, endsAt = end)
        return copy(timers = timers.copy(active = timer, completed = null))
    }

    fun remaining(now: Long): Long = timers.active?.remaining(now, 0, -1) ?: 0L

    fun tick(now: Long): DesktopState {
        val finished = timers.completeDue(now, 0, -1)
        if (finished === timers) return this
        return copy(timers = finished)
    }

    fun togglePause(now: Long): DesktopState {
        val active = timers.active ?: return this
        if (!active.canPause) return this
        if (remaining(now) <= 0) return tick(now)
        val changed = if (active.isPaused) active.resume(now, 0, -1).copy(elapsedDeadline = null)
            else active.pause(maxOf(active.startedAt, now), 0, -1)
        return copy(timers = timers.copy(active = changed))
    }

    fun extend(): DesktopState {
        if (!canExtend) return this
        return copy(timers = timers.copy(active = timers.active?.extend(1)))
    }

    fun reset() = copy(timers = timers.copy(active = null, completed = null))
}

internal fun nextTime(now: Long, hour: Int, minute: Int, zone: ZoneId = ZoneId.systemDefault()): Long {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val target = today.atTime(hour, minute)
    return sequenceOf(target, target.plusDays(1)).flatMap {
        val time = it.atZone(zone)
        sequenceOf(time, time.withLaterOffsetAtOverlap())
    }.map { it.toInstant().toEpochMilli() }.first { it > now }
}
