package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class TimerEditsTest {
    @Test fun onlyEditedDurationsReplaceConcurrentChanges() {
        val updated = TimerState(focusMinutes = 45, longBreakMinutes = 30, longBreakEvery = 6)
        assertEquals(updated.copy(breakMinutes = 8), updated.withDurations(shortBreak = 8))
        assertEquals(updated, updated.withDurations())
        assertThrows(IllegalArgumentException::class.java) { updated.withDurations(every = 0) }
    }

    @Test fun nextSessionActionSurvivesBookkeepingButNotAChangedControl() {
        val timer = Countdown.duration(TimerKind.FOCUS, 1, 100, 0, -1)
        val done = TimerState(completed = timer, revision = 17)
        val metadata = done.copy(mirrored = true, progress = FocusProgress(LocalDate.of(2026,1,1)),
            completed = timer.copy(elapsedDeadline = null))
        assertEquals(17L, metadata.withActionRevisionFrom(done).revision)
        assertEquals(18L, done.withDurations(shortBreak = 10).withActionRevisionFrom(done).revision)
        assertEquals(18L, done.copy(focusesInCycle = 4).withActionRevisionFrom(done).revision)
        val active = done.copy(completed = null, active = timer)
        assertEquals(18L, active.withActionRevisionFrom(done).revision)
        assertEquals(18L, active.copy(active = timer.pause(200, 0, -1)).withActionRevisionFrom(active).revision)
    }
}
