package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test

class ReplicaTest {
    private val now = 1800000000000L
    private val empty = TimerState()
    private fun start(t: Long = now) = Countdown.duration(TimerKind.FOCUS, 1, t, 100, 4, "Sensitive")
    private fun local(before: TimerState, next: TimerState, at: Long = now) =
        Replica.record(before, next, at)
    private fun TimerState.receive(other: TimerState, at: Long = now) =
        Replica.merge(this, Replica.decode(other.replica!!.encode(), at), at)

    @Test fun restPlanStaysLocalThroughPeerEditsAndExpiresWithItsSession() {
        val home = local(empty, empty.copy(active = start().copy(plannedBreakMinutes = 15)))
        val away = empty.receive(home)
        assertNull(away.active!!.plannedBreakMinutes)
        val extended = local(away, away.copy(active = away.active!!.extend(1)), now + 1000)
        val back = home.receive(extended, now + 1000)
        assertEquals(15, back.active!!.plannedBreakMinutes)
        val at = now + 2 * MINUTE
        val finished = local(extended, extended.completeDue(at, 0, -1), at)
        val done = back.receive(finished, at)
        assertNull(done.active)
        assertEquals(15, done.nextSessionMinutes)
        assertEquals(5, finished.nextSessionMinutes)
        val replacement = local(finished, finished.copy(active = start(at + 1), completed = null), at + 1)
        assertNull(done.receive(replacement, at + 1).active!!.plannedBreakMinutes)
    }

    @Test fun carryBetweenNetworksWithoutLabelsAndFinishOnlyOnce() {
        val home = local(empty, empty.copy(active = start(), focusMinutes = 40))
        val phone = empty.receive(home)
        assertEquals("Focus", phone.active!!.title)
        assertNull(phone.active!!.elapsedDeadline)
        val office = empty.receive(phone)
        val pause = local(office, office.copy(active = office.active!!.pause(now + 1000, 0, -1)), now + 1000)
        val back = home.receive(phone.receive(pause))
        assertEquals("Sensitive", back.active!!.title)
        assertEquals(59000L, back.active!!.pausedRemaining)
        assertEquals(40, back.focusMinutes)
        val resumed = local(back, back.copy(active = back.active!!.resume(now+5000,0,-1)),now+5000)
        val finish = now + 64000
        val done = local(resumed,resumed.completeDue(finish,0,-1),finish)
        val copy = phone.receive(resumed)
        val duplicate = local(copy,copy.completeDue(finish,0,-1),finish)
        val merged = done.receive(duplicate,finish).receive(home,finish)
        assertEquals(listOf(finish),merged.focusFinishedAt)
        assertNull(merged.active)
        assertEquals(1,merged.progress!!.days.values.sum())
        val left = phone.receive(done,finish)
        assertEquals(1,left.focusFinishedAt.size)
        assertEquals(left,left.receive(done,finish))
    }

    @Test fun independentOfflineEditsAndStalePauseCannotUndoStopOrANewerSession() {
        val base = local(empty,empty.copy(active=start()))
        val pause = local(base,base.copy(active=base.active!!.pause(now,100,4),focusMinutes=19),now+3)
        val stop = local(base,base.copy(active=null,breakMinutes=9),now+1)
        val merged = pause.receive(stop)
        assertNull(merged.active)
        assertEquals(merged.replica,stop.receive(pause).replica)
        assertEquals(19,merged.focusMinutes)
        assertEquals(9,merged.breakMinutes)
        val replacement = local(stop,stop.copy(active=start(now+2)),now+2)
        assertEquals(replacement.active!!.id,pause.receive(replacement).active!!.id)
    }

    @Test fun twoIndependentCompletionsSurviveARepeatedRoundTrip() {
        val a = local(empty,empty.copy(active=start()))
        val b = local(empty,empty.copy(active=start(now+1)))
        val t = now+61000
        val aa = local(a,a.completeDue(t,0,-1),t)
        val bb = local(b,b.completeDue(t,0,-1),t)
        val joined = aa.receive(bb,t).receive(aa,t)
        assertEquals(2, joined.focusFinishedAt.size)
        assertEquals(2, joined.progress!!.days.values.sum())
        assertEquals(joined.replica,bb.receive(aa,t).replica)
    }

    @Test fun optingOutKeepsReceiptsButDoesNotSharePrivateCompletions() {
        val first = local(empty, empty.copy(active = start()))
        val done = local(first, first.completeDue(now+MINUTE,0,-1),now+MINUTE)
        val privateStart = Replica.record(done, done.copy(active=start(now+MINUTE),completed=null),
            now+MINUTE, sharing=false)
        val privateEnd = Replica.record(privateStart, privateStart.completeDue(now+2*MINUTE,0,-1),
            now+2*MINUTE, sharing=false)
        assertEquals(2, privateEnd.focusFinishedAt.size)
        assertEquals(1, empty.receive(privateEnd,now+2*MINUTE).focusFinishedAt.size)
        assertEquals(2, privateEnd.receive(done,now+2*MINUTE).focusFinishedAt.size)
    }

    @Test fun calendarTitlesAndHistoricalRecordsStayPrivate() {
        val event = Countdown(kind=TimerKind.EVENT, title="Private meeting", startedAt=now, endsAt=now+HOUR)
        val source = empty.copy(active=event,focusFinishedAt=listOf(now-1))
        val peer = empty.receive(local(source,source))
        assertEquals("Event",peer.active!!.title)
        assertEquals(event.endsAt,peer.active!!.endsAt)
        assertTrue(peer.focusFinishedAt.isEmpty())
        assertFalse(peer.active!!.canPause)
        assertTrue(peer.mirrored)
    }

    @Test fun invalidPayloadsAndFutureClocksAreRejected() {
        val valid = local(empty,empty.copy(active=start())).replica!!.encode()
        for (input in listOf("", "not base64", valid.dropLast(5), "a".repeat(70001))) {
            assertTrue(runCatching { Replica.decode(input,now) }.isFailure)
        }
        assertThrows(Replica.ClockAhead::class.java) { Replica.decode(valid,now-6*MINUTE) }
        assertEquals(valid, Replica.decode(valid,now-5*MINUTE).encode())
    }

    @Test fun elapsedClockDriftDoesNotSplitTheLocalAndSharedCompletion() {
        val shared = local(empty, empty.copy(active = start()))
        val end = now + MINUTE
        val delayed = end + 100
        val phone = local(shared, shared.completeDue(delayed, 60_100, 4), delayed)
        val desktop = local(shared, shared.completeDue(end, 0, -1), end)
        assertEquals(phone.focusFinishedAt, empty.receive(phone, delayed).focusFinishedAt)
        val result = phone.receive(desktop, delayed)
        assertEquals(listOf(end), result.focusFinishedAt)
        assertEquals(1, result.progress!!.days.values.sum())
        assertEquals(result, result.receive(phone, delayed))
    }

    @Test fun offlineExtensionAcrossMidnightReconcilesHistoryAndProgressOnce() {
        val zone = java.time.ZoneOffset.UTC
        val midnight = java.time.Instant.parse("2026-12-20T00:00:00Z").toEpochMilli()
        val end = midnight - 30_000
        val older = end - HOUR
        val initial = empty.copy(focusFinishedAt = listOf(older))
        val shared = local(initial, initial.copy(active = start(end - MINUTE)), end - MINUTE)
        val extended = local(shared, shared.copy(active = shared.active!!.extend(1)), end - 1)
        val at = end + MINUTE
        val early = local(shared, shared.completeDue(at, 0, -1, zone), at)
        val late = local(extended, extended.completeDue(at, 0, -1, zone), at)
        fun merge(a: TimerState, b: TimerState) = Replica.merge(a, b.replica!!, at, zone)
        val expected = merge(early, late)
        val corrected = merge(late, early)
        assertEquals(listOf(older, end), corrected.focusFinishedAt)
        assertEquals(expected.progress, corrected.progress)
        assertEquals(2, corrected.progress!!.days.values.sum())
        assertEquals(corrected, merge(corrected, late))
        assertEquals(listOf(end), merge(empty, corrected).focusFinishedAt)
    }
}
