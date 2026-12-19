package dev.calendarquiet.core

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageHistoryTest {
    @Test fun clipsAtBothMidnightsAndDoesNotCountRepeatedStartsTwice() {
        val history = UsageHistory(100, 200)
        history.transition("A", 30, true)
        history.transition("A", 110, true)
        history.transition("Unknown", 115, false)
        history.transition("A", 125, false)
        history.transition("B", 140, true)
        history.closeAll(150)
        history.transition("B", 185, true)
        history.transition("B", 240, false)
        assertEquals(mapOf("A" to 25L, "B" to 25L), history.totals())
    }
}
