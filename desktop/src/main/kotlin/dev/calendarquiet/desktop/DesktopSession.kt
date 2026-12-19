package dev.calendarquiet.desktop

import dev.calendarquiet.core.TimerState
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors

/**
 * One queue owns the committed value. A peer can only observe a change after
 * the same write that committed the timer and its deduplication receipts.
 * Callbacks run in commit order on the writer and must never wait for Swing.
 */
internal class DesktopSession(
    initial: DesktopState,
    private val save: (DesktopState) -> Unit,
    private val record: (TimerState, TimerState) -> TimerState,
    private val changed: () -> Unit = {},
    private val published: (before: DesktopState, next: DesktopState, finished: Boolean) -> Unit,
) : AutoCloseable {
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "Time Left timer storage") }
    private var current = initial

    // Independent preferences must also finish before the instance lock is released.
    val storage = java.util.concurrent.Executor { writer.execute(it) }

    @Synchronized fun change(
        incoming: Boolean = false,
        action: (DesktopState, Long) -> DesktopState,
    ): CompletableFuture<DesktopState> = CompletableFuture.supplyAsync({
        val now = System.currentTimeMillis()
        val settled = current.tick(now)
        if (settled != current) commit(settled, false, finished = !current.timers.activeAlreadyCredited)
        val changed = action(current, now)
        if (changed != current) commit(changed, incoming, finished = false)
        current
    }, writer)

    private fun commit(raw: DesktopState, incoming: Boolean, finished: Boolean) {
        val before = current
        val next = if (!incoming && raw.timers != before.timers)
            raw.copy(timers = record(before.timers, raw.timers)) else raw
        save(next)
        current = next
        if (!incoming && before.timers.replica != next.timers.replica) changed()
        published(before, next, finished)
    }

    @Synchronized fun finish(afterWrites: () -> Unit) {
        writer.execute(afterWrites)
        close()
    }

    override fun close() = writer.shutdown()
}
