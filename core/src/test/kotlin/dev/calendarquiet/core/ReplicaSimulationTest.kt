package dev.calendarquiet.core

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class ReplicaSimulationTest {
    private val now = 1_800_000_000_000L
    private val empty = TimerState()

    private fun TimerState.edit(at: Long, sharing: Boolean = true, change: (TimerState) -> TimerState) =
        Replica.record(this, change(this), at, sharing)

    private fun TimerState.start(at: Long, kind: TimerKind = TimerKind.FOCUS, sharing: Boolean = true) =
        edit(at, sharing) { it.copy(active = Countdown.duration(kind, 1, at, 0, -1, "Local"), completed = null) }

    private fun TimerState.finish(at: Long, zone: ZoneId = ZoneOffset.UTC, sharing: Boolean = true) =
        edit(at, sharing) { it.completeDue(at, 0, -1, zone) }

    private fun TimerState.receive(peer: TimerState, at: Long, zone: ZoneId = ZoneOffset.UTC) =
        Replica.merge(this, Replica.decode(peer.replica!!.encode(), at), at, zone)

    private fun TimerState.restart() = copy(replica = requireNotNull(Replica.restore(replica!!.encode())))

    @Test fun pauseOnSlowClockNeverExceedsOriginalDuration() {
        val origin = empty.start(now)
        val slow = now - 2 * MINUTE
        val peer = empty.receive(origin, slow)
        val paused = peer.edit(slow) { it.copy(active = it.active!!.pause(slow, 0, -1)) }
        val returned = origin.receive(paused, now)
        assertEquals(MINUTE, returned.active!!.pausedRemaining)
        assertEquals(now + MINUTE, returned.active!!.resume(now, 0, -1).endsAt)
        val fast = now + MINUTE / 2
        assertEquals(MINUTE / 2, empty.receive(origin, fast).active!!.pause(fast, 0, -1).pausedRemaining)
    }

    @Test fun enablingSharingDoesNotTurnAnOlderActiveTimerIntoTheNewestStart() {
        val initial = empty.edit(now) { it.withDurations(focus = 15) }
        val old = initial.start(now, sharing = false)
        val fresh = initial.start(now + 1000)
        val enabled = old.edit(now + 2000) { it }
        val joined = fresh.receive(enabled, now + 3000)
        assertEquals(fresh.active, joined.active)
        assertEquals(joined.replica, enabled.receive(fresh, now + 3000).replica)
    }

    @Test fun aRestoredBranchCannotReactivateAnAlreadyFinishedIdentity() {
        val shared = empty.start(now)
        val done = shared.finish(now + MINUTE)
        // The same running countdown is recovered before the first sync on another install.
        val restored = shared.copy(replica = null, active = shared.active!!.pause(now + 1000, 0, -1)
            .resume(now + 2000, 0, -1))
        val stale = restored.edit(now + 2000) { it }
        val at = now + 2 * MINUTE
        for (joined in listOf(done.receive(stale, at), stale.receive(done, at))) {
            assertNull(joined.active)
            assertEquals(shared.active!!.id, joined.completed!!.id)
            assertEquals(listOf(now + MINUTE), joined.restart().finish(at).focusFinishedAt)
        }
    }

    @Test fun remoteBreakCompletionHasTheSameCycleEffectAsLocalCompletion() {
        for (kind in listOf(TimerKind.LONG_BREAK, TimerKind.BREAK)) {
            for (count in listOf(2, 4)) {
                val started = TimerState(focusesInCycle = count).start(now, kind)
                val finished = started.finish(now + MINUTE)
                val joined = started.receive(finished, now + MINUTE)
                assertEquals(finished.focusesInCycle, joined.focusesInCycle)
                assertEquals(joined, joined.receive(finished, now + MINUTE))
            }
        }
    }

    @Test fun shorterIntervalStartsTheNextCycleAtOneLocallyAndRemotely() {
        val shared = TimerState(focusesInCycle = 4).start(now)
        val edited = shared.edit(now + 1) { it.withDurations(every = 3) }
        val done = edited.finish(now + MINUTE)
        assertEquals(1, done.focusesInCycle)
        assertEquals(done.focusesInCycle, edited.receive(done, now + MINUTE).focusesInCycle)
    }

    @Test fun idleRestartDropsExpiredReceiptsBeforeAdvertising() {
        val start = System.currentTimeMillis() - 31 * 24 * HOUR
        val previous = empty.start(start).finish(start + MINUTE).restart()
        val snapshot = Replica.snapshot(previous)
        assertTrue(empty.receive(snapshot, start + MINUTE).focusFinishedAt.isEmpty())
        assertEquals(previous.progress, snapshot.progress)
    }

    @Test fun invalidBooleanAndDuplicateReceiptsAreRejected() {
        val done = empty.start(now).finish(now + MINUTE)
        val bytes = Base64.getDecoder().decode(done.replica!!.encode())
        // TL1 has five settings and each receipt is a UTF UUID followed by a Long.
        val flag = 1 + 5 * (8 + 2 + 36 + 1)
        val receipt = bytes.size - (2 + 36 + 8)
        val duplicate = bytes + bytes.copyOfRange(receipt, bytes.size)
        duplicate[receipt - 1] = 2
        for (bad in listOf(duplicate, bytes.clone().apply { this[flag] = 2 })) {
            val encoded = Base64.getEncoder().encodeToString(bad)
            assertThrows(IllegalArgumentException::class.java) { Replica.decode(encoded, now + MINUTE) }
        }
    }

    @Test fun relayedReceiptStillBlocksARecoveredActiveTimerAfterTheSenderMovesOn() {
        val original = empty.start(now)
        val stale = original.copy(replica = null, active = original.active!!.pause(now + 1000, 0, -1)
            .resume(now + HOUR, 0, -1)).edit(now + HOUR) { it }
        val newer = original.finish(now + MINUTE).start(now + MINUTE, TimerKind.BREAK)
        val at = now + HOUR
        val relay = empty.receive(newer, at).restart()
        val joined = stale.receive(relay, at)
        assertEquals(newer.active!!.id, joined.active!!.id)
        assertEquals(joined.replica, relay.receive(stale, at).replica)
        assertEquals(listOf(now + MINUTE), joined.finish(at + MINUTE).focusFinishedAt)
    }

    @Test fun fiveRolesConvergeAfterOfflineStartsConcurrentEditsAndDelayedRetries() {
        val home = empty.start(now)
        val phone = empty.receive(home, now).edit(now + 1000) { it.withDurations(shortBreak = 9) }
        val tablet = empty.receive(phone, now + 1000).edit(now + 2000) {
            it.copy(active = it.active!!.pause(now + 2000, 0, -1), focusMinutes = 21)
        }
        val office = empty.start(now + 1000)
        val laptop = empty.receive(office, now + 1000).edit(now + 2000) {
            it.copy(progress = it.progress!!.copy(dailyGoal = 8))
        }
        val wake = now + 3 * HOUR
        val first = home.finish(wake)
        val second = office.finish(wake)
        val carried = phone.receive(first, wake).receive(tablet, wake).restart()
        val joined = laptop.receive(carried, wake).receive(second, wake)
        val reverse = second.receive(first, wake).receive(tablet, wake).receive(laptop, wake)
        assertEquals(joined.replica!!.encode(), reverse.replica!!.encode())
        for (role in listOf(first, carried, tablet, second, laptop)) {
            val result = role.receive(joined, wake).restart().receive(tablet, wake).receive(first, wake)
            assertEquals(joined.replica, result.replica)
            assertNull(result.active)
            assertEquals(office.active!!.id, result.completed!!.id)
            assertEquals(listOf(now + MINUTE, now + MINUTE + 1000), result.focusFinishedAt)
            assertEquals(2, result.progress!!.days.values.sum())
            assertEquals(8, result.progress!!.dailyGoal)
            assertEquals(21, result.focusMinutes)
            assertEquals(9, result.breakMinutes)
        }
    }

    @Test fun reenablePublishesOnlySharedReceiptsAfterPrivateActivityAndRestart() {
        val shared = empty.start(now).finish(now + MINUTE)
        val privateDone = shared.start(now + MINUTE, sharing = false)
            .finish(now + 2 * MINUTE, sharing = false).restart()
        val resumed = privateDone.edit(now + 3 * MINUTE) { it.withDurations(shortBreak = 12) }
            .start(now + 4 * MINUTE).finish(now + 5 * MINUTE)
        val peer = empty.receive(resumed, now + 5 * MINUTE)
        assertEquals(listOf(now + MINUTE, now + 5 * MINUTE), peer.focusFinishedAt)
        assertEquals(3, resumed.receive(peer, now + 5 * MINUTE).progress!!.days.values.sum())
    }

    @Test fun delayedReceiptUsesTheReceiversDateThroughBothDstChanges() {
        val zone = ZoneId.of("America/New_York")
        for (stamp in listOf("2026-03-08T00:01:00Z", "2026-03-08T06:59:30Z", "2026-11-01T05:59:30Z")) {
            val start = Instant.parse(stamp).toEpochMilli()
            val wake = start + 24 * HOUR
            val shared = empty.start(start)
            val done = shared.finish(wake)
            val receiver = empty.receive(shared, start, zone)
            val remote = receiver.receive(done, wake, zone)
            val local = receiver.finish(wake, zone)
            assertEquals(local.progress, remote.progress)
            assertEquals(1, remote.completedToday(start + MINUTE, zone))
            assertEquals(0, remote.completedToday(wake, zone))
            assertEquals(remote.progress, remote.restart().receive(local, wake, zone).progress)
        }
    }

    @Test fun delayedLocalCompletionKeepsTheNewestThousandAndCreditsOnce() {
        val timestamps = List(1000) { now + it }
        val active = empty.start(now - 2 * MINUTE).copy(focusFinishedAt = timestamps)
        val delayed = active.finish(now + MINUTE)
        assertEquals(1001, delayed.progress!!.days.values.sum())
        assertEquals(timestamps, delayed.focusFinishedAt)
    }

    @Test fun receiptWindowIncludesTheBoundaryAndNeverReplaysCredit() {
        val done = empty.start(now).finish(now + MINUTE)
        val edge = now + MINUTE + 30 * 24 * HOUR
        val peer = empty.receive(done, edge)
        assertEquals(listOf(now + MINUTE), peer.focusFinishedAt)
        val expired = peer.restart().receive(done, edge + 1)
        assertTrue(expired.focusFinishedAt.isEmpty())
        assertEquals(peer.progress, expired.progress)
        assertEquals(expired, expired.receive(done, edge + 1))
    }

    @Test fun fullReceiptWindowRoundTripsAtTheWireLimitAndIgnoresAnEvictedRetry() {
        val first = empty.start(now).finish(now + MINUTE)
        var source = first
        for (i in 1..1000) {
            val start = now + i * MINUTE
            source = source.start(start).finish(start + MINUTE)
        }
        val end = now + 1001 * MINUTE
        val wire = source.replica!!.encode()
        assertTrue(wire.length <= 70_000)
        assertEquals(1001, source.progress!!.days.values.sum())
        val peer = empty.receive(source, end).restart()
        assertEquals(wire, peer.replica!!.encode())
        assertEquals(1000, peer.progress!!.days.values.sum())
        assertEquals(source.focusFinishedAt, peer.focusFinishedAt)
        assertEquals(peer, peer.receive(first, end))
        assertEquals(source, source.receive(peer, end))
    }

    @Test fun replayOfAStoredActiveTimerWithAnExistingReceiptCannotAwardItAgain() {
        val start = empty.start(now)
        val done = start.finish(now + MINUTE)
        // Older replicas could retain a recovered active copy alongside its receipt.
        val replay = done.copy(active = start.active, completed = null).restart().finish(now + HOUR)
        assertNull(replay.active)
        assertEquals(done.focusFinishedAt, replay.focusFinishedAt)
        assertEquals(done.progress, replay.progress)
        assertEquals(done.focusesInCycle, replay.focusesInCycle)
    }

    @Test fun pausedOrExtendedSnapshotWithAReceiptSettlesImmediatelyWithoutAnotherAlert() {
        val start = empty.start(now)
        val done = start.finish(now + MINUTE)
        val extended = start.active!!.extend(25)
        for (timer in listOf(extended, extended.pause(now + 2 * MINUTE, 0, -1))) {
            val recovered = done.copy(active = timer, completed = null).restart()
            val settled = recovered.completeDue(now + 2 * MINUTE, 0, -1)
            assertNull(settled.active)
            assertEquals(now + MINUTE, settled.completed?.endsAt)
            assertFalse(settled.completed!!.isPaused)
            assertEquals(done.progress, settled.progress)
            assertEquals(done.focusFinishedAt, settled.focusFinishedAt)
            assertEquals(done.focusesInCycle, settled.focusesInCycle)
        }
    }

    @Test fun concurrentStartsAndEditsConvergeAndDelayedResumeCannotUndoStop() {
        val a = empty.start(now).edit(now) { it.withDurations(focus = 20) }
        val b = empty.start(now).edit(now) { it.withDurations(focus = 30) }
        val base = a.receive(b, now)
        assertEquals(base.replica, b.receive(a, now).replica)
        val paused = base.edit(now + 1000) { it.copy(active = it.active!!.pause(now + 1000, 0, -1)) }
        val stopped = paused.edit(now + 2000) { it.copy(active = null) }
        val resumed = paused.edit(now + 3000) { it.copy(active = it.active!!.resume(now + 3000, 0, -1)) }
        assertEquals(stopped.replica, resumed.receive(stopped, now + 3000).replica)
        val replacement = stopped.start(now - MINUTE, TimerKind.BREAK)
        assertEquals(replacement.replica, resumed.receive(replacement, now + 3000).replica)
    }

    @Test fun conflictingValuesWithIdenticalStampsStillHaveAStableWinner() {
        val original = empty.start(now)
        val bytes = Base64.getDecoder().decode(original.replica!!.encode())
        // Simulate divergent stored values with the same TL1 stamps.
        bytes[1 + 8 + 2 + 36] = 30 // focus minutes
        bytes[bytes.size - 4 - 8 - 1] = 1 // low byte of the running deadline
        val other = Replica.merge(empty, Replica.decode(Base64.getEncoder().encodeToString(bytes), now), now)
        assertEquals(original.receive(other, now).replica, other.receive(original, now).replica)
    }
}
