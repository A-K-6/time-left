package dev.calendarquiet.desktop

import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import dev.calendarquiet.core.eventFocus
import java.time.ZoneId

/** One offer for one selection in one visible snapshot. The timer writer never calls Swing. */
internal class CalendarFocus(
    val item: Appointment,
    private val row: CalendarEvent,
    private val rows: List<CalendarEvent>,
    private val shown: TimerState,
    private val offeredAt: Long,
    private val expiresAt: Long,
    private val current: () -> Boolean,
) {
    private val zone = ZoneId.systemDefault()
    private fun evaluate(now: Long) = eventFocus(row, rows, now, zone, shown.focusMinutes)
    val proposal = evaluate(offeredAt)
    val limit: Long?
    private val refreshAt: Long
    @Volatile private var cancelled = false

    fun cancel() { cancelled = true }

    // Keep the boundary already needed for refresh. Only explain a cap that matches the core offer.
    init {
        var edge = if (item.start > offeredAt) item.start else item.end
        var next = expiresAt
        if (!item.declined && item.end > offeredAt) {
            for (event in rows) {
                if (event === row || event.allDay || event.declined || !event.busy ||
                    event.end <= maxOf(offeredAt, event.start)) continue
                if (event.start > offeredAt) edge = minOf(edge, event.start)
                else next = minOf(next, event.end)
            }
            // Whole minutes left can change between wall-clock minutes.
            val remaining = (edge - offeredAt) / MINUTE
            val change = edge - minOf(remaining, shown.focusMinutes.toLong()) * MINUTE + 1
            next = minOf(next, edge, change)
        }
        limit = edge.takeIf { proposal.minutes in 1 until shown.focusMinutes &&
            (edge - offeredAt) / MINUTE == proposal.minutes.toLong() }
        refreshAt = next
    }

    fun nextUpdate() = refreshAt

    fun start(state: DesktopState, now: Long): DesktopState {
        if (state.timers.active != null || state.timers != shown || now !in offeredAt until expiresAt ||
            proposal.minutes == 0 || ZoneId.systemDefault() != zone || evaluate(now) != proposal ||
            cancelled || !current()) return state
        return state.start(TimerKind.FOCUS, now, proposal.minutes)
    }
}
