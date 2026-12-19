package dev.calendarquiet.core

import java.util.UUID

internal enum class FocusCommand { READ, START, PAUSE, RESUME }
internal enum class FocusPhase { IDLE, RUNNING, PAUSED, COMPLETED }
internal data class FocusView(val revision: String, val phase: FocusPhase, val remaining: Long)

/**
 * Prototype for one explicitly chosen host. No listener or device discovery.
 * Only the host's clock and timer determine progress. Clients receive no personal
 * labels, history or calendar data. A revision prevents stale writes, it does
 * not authenticate a peer. The transport must authenticate before dispatch.
 */
internal class SharedFocus(private val clock: () -> Long) {
    private var state = TimerState()
    private var revision = UUID.randomUUID().toString()
    val completions get() = state.focusFinishedAt

    @Synchronized
    fun exchange(command: FocusCommand, expected: String): FocusView {
        val now = clock()
        val due = state.completeDue(now, 0, -1)
        val active = due.active
        val next = when {
            due !== state || expected != revision -> due
            command == FocusCommand.START && active == null -> {
                val timer = Countdown.duration(TimerKind.FOCUS, due.focusMinutes, now, 0, -1)
                due.copy(active = timer.copy(elapsedDeadline = null), completed = null)
            }
            command == FocusCommand.PAUSE && active != null && !active.isPaused ->
                due.copy(active = active.pause(maxOf(active.startedAt, now), 0, -1))
            command == FocusCommand.RESUME && active?.isPaused == true ->
                due.copy(active = active.resume(now, 0, -1).copy(elapsedDeadline = null))
            else -> due
        }
        if (next !== state) {
            state = next
            revision = UUID.randomUUID().toString()
        }
        val timer = state.active
        val phase = when {
            timer?.isPaused == true -> FocusPhase.PAUSED
            timer != null -> FocusPhase.RUNNING
            state.completed != null -> FocusPhase.COMPLETED
            else -> FocusPhase.IDLE
        }
        return FocusView(revision, phase, timer?.remaining(now, 0, -1) ?: 0L)
    }
}
