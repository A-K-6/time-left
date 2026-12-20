package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test

class TodayTest {
    private val now = 1760000000000L
    private fun meeting(minutes: Int) = CalendarEvent(1, 1, "جلسه Team", "", now + minutes * MINUTE, now + (minutes + 30) * MINUTE)

    @Test fun presetChoicesKeepTheSavedDurationAndBothFocusLengths() {
        assertEquals(listOf(15, 25, 45, 50), TimerKind.FOCUS.durationChoices(25))
        assertEquals(listOf(25, 45, 90), TimerKind.FOCUS.durationChoices(90, 3))
        assertEquals(listOf(5, 10, 15, 20), TimerKind.BREAK.durationChoices(5))
        assertEquals(listOf(15, 20, 30, 60), TimerKind.LONG_BREAK.durationChoices(60))
    }

    @Test fun activePlanShowsTimeLostToInterruptionsAndExtension() {
        val window = TimerSuggestions.from(listOf(meeting(45)), now)
        val focus = Countdown.duration(TimerKind.FOCUS, 25, now, 0, -1, plannedBreakMinutes = 15)
        assertEquals(5, window.activePlan(now + 4 * MINUTE, focus)?.spare)
        val paused = focus.pause(now + 5 * MINUTE, 5 * MINUTE, -1)
        assertEquals(2, window.activePlan(now + 8 * MINUTE, paused)?.spare)
        val extended = paused.extend(3)
        assertEquals(-1, window.activePlan(now + 8 * MINUTE, extended)?.spare)
        assertEquals(28, window.activePlan(now + 8 * MINUTE, extended)?.minutes)
        assertNull(window.activePlan(now, Countdown(kind = TimerKind.EVENT, title = "Meeting", startedAt = now, endsAt = now + MINUTE)))
        assertNull(null.activePlan(now, focus)?.spare)
    }

    @Test fun startingDoesNotHideALastPartialMinuteInThePreviewWindow() {
        val window = TimerSuggestions.from(listOf(meeting(181)), now)
        val start = now + 30_000
        val focus = Countdown.duration(TimerKind.FOCUS, 25, start, 0, -1, plannedBreakMinutes = 15)
        assertEquals(140, window.previewFocus(start, 25, 15).spare)
        assertEquals(window.previewFocus(start, 25, 15), window.activePlan(start, focus))
    }

    @Test fun pauseSpareChangesAtTheSessionsOwnMinuteBoundary() {
        val window = TimerSuggestions.from(listOf(meeting(45)), now)
        val focus = Countdown.duration(TimerKind.FOCUS, 25, now, 0, -1, plannedBreakMinutes = 15)
        val at = now + 150_000L
        val paused = focus.pause(at, 150_000L, -1)
        assertEquals(5, window.activePlan(at, paused)?.spare)
        assertEquals(4, window.activePlan(at + 1, paused)?.spare)
        assertEquals(at + 1, window.nextPlanUpdate(at, paused))
        assertEquals(at + 30_001, window.nextPlanUpdate(at + 1, paused))
        assertEquals(at + 60_001, window.nextPlanUpdate(at + 30_001, paused))
        assertEquals(at + 30_001, window.nextPlanUpdate(at, focus))
        assertEquals(Long.MAX_VALUE, TimerSuggestions(emptyList(), null).nextPlanUpdate(at, paused))
    }

    @Test fun aBreakKeepsTheGapVisibleWithoutChangingItsDeadline() {
        val window = TimerSuggestions.from(listOf(meeting(20)), now)
        for (kind in listOf(TimerKind.BREAK, TimerKind.LONG_BREAK)) {
            val rest = Countdown.duration(kind, 15, now, 0, -1)
            assertEquals("15 min rest  ·  5 min spare", window.activePlan(now, rest)?.summary)
            assertEquals(window.previewBreak(now, 15), window.activePlan(now, rest))
            val paused = rest.pause(now + 90_000, 90_000, -1)
            val late = now + 90_000 + 6 * MINUTE
            assertEquals("15 min rest  ·  1 min over", window.activePlan(late, paused)?.summary)
            assertEquals(late + 1, window.nextPlanUpdate(late, paused))
            assertEquals(15 * MINUTE, rest.durationMillis)
            assertNull(null.activePlan(now, rest))
        }
    }

    @Test fun plannedRestIsOptionalAndDoesNotHideAnOverlap() {
        val window = TimerSuggestions.from(listOf(meeting(45)), now)
        val plan = window.previewFocus(now, 25, 15)
        assertEquals(5, plan.spare)
        assertEquals(45, plan.span)
        assertEquals("45 min until next event", plan.idleHeading)
        assertEquals("Next event in under a minute", window.previewFocus(now + 45 * MINUTE - 1, 25, 15).idleHeading)
        assertNull(null.previewFocus(now, 25, 15).idleHeading)
        assertEquals(-1, window.previewFocus(now + 6 * MINUTE, 25, 15).spare)
        assertEquals(20, window.previewFocus(now, 25, null).spare)
        assertNull(null.previewFocus(now, 25, 15).spare)
        assertNull(TimerSuggestions.from(listOf(meeting(-2), meeting(45)), now).previewFocus(now, 25, 15).spare)
        assertNull(TimerSuggestions.from(listOf(meeting(181)), now).previewFocus(now, 25, 15).spare)
        assertThrows(IllegalArgumentException::class.java) {
            Countdown.duration(TimerKind.BREAK, 3, now, 0, -1, plannedBreakMinutes = 15)
        }
    }

    @Test fun suggestOnceWithPreparationTimeAndRecheckAtStart() {
        val window = TimerSuggestions.from(listOf(meeting(52)), now)
        assertEquals(45, window.focusFit(now))
        assertEquals(40, window.focusFit(now + 3 * MINUTE))
        assertEquals(5, window.focusFit(now + 42 * MINUTE))
        assertNull(window.focusFit(now + 43 * MINUTE))
        assertNull(window.focusFit(now + 52 * MINUTE))
        assertNull(TimerSuggestions.from(listOf(meeting(70)), now).focusFit(now))
        assertNull(TimerSuggestions.from(emptyList(), now).focusFit(now))
        assertNull(TimerSuggestions.from(listOf(meeting(-2), meeting(52)), now).focusFit(now))
    }

    @Test fun changingCalendarCanWarnButCannotChangeOrPauseAFocus() {
        val focus = Countdown.duration(TimerKind.FOCUS, 25, now, 0, -1)
        val window = TimerSuggestions.from(listOf(meeting(15)), now)
        assertEquals(meeting(15), window.overlap(focus, now))
        assertNull(window.overlap(focus.pause(now, 0, -1), now))
        assertNull(window.overlap(null, now))
        assertNull(TimerSuggestions.from(listOf(meeting(25)), now).overlap(focus, now))
        assertNull(TimerSuggestions.from(listOf(meeting(12).copy(busy = false)), now).overlap(focus, now))
        assertEquals(now + 25 * MINUTE, focus.endsAt)
    }
}
