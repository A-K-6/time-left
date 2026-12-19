package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test

class TodayTest {
    private val now = 1760000000000L
    private fun meeting(minutes: Int) = CalendarEvent(1, 1, "جلسه Team", "", now + minutes * MINUTE, now + (minutes + 30) * MINUTE)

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
