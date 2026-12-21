package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import org.junit.Assert.*
import org.junit.Test

class ReminderPanelTest {
    @Test fun panelCanDismissASingleReminderWithoutTouchingTheTimerOrShowingCalendarDetails() {
        val now = 100 * MINUTE
        val state = DesktopState().until(TimerKind.EVENT, "Private review", now + MINUTE, now)
        val frame = state.panelFrame(now, 4, singleReminder = true)!!
        assertFalse(frame.toString().contains("Private review"))
        assertEquals("Done with reminder", frame.actions[PanelAction.REMINDER_DONE])
        assertEquals(PanelAction.REMINDER_DONE, frame.action("4 REMINDER_DONE"))
        assertNull(frame.action("3 REMINDER_DONE"))
        assertNull(frame.action("4 DONE"))
        assertEquals(state, state.applyPanelAction(PanelAction.REMINDER_DONE, now))
        assertNull(state.panelFrame(now, 5)!!.action("5 REMINDER_DONE"))
        val finished = state.tick(now + MINUTE).panelFrame(now + MINUTE, 6, singleReminder = true)!!
        assertEquals("Done for now", finished.actions[PanelAction.DONE])
        assertEquals("Done with reminder", finished.actions[PanelAction.REMINDER_DONE])
    }

    @Test fun aReminderNeverTurnsOnAnIdleOrDisabledPanel() {
        val idle = DesktopState()
        assertNull(idle.panelFrame(0, 1, singleReminder = true))
        assertNull(idle.copy(panelMode = PanelMode.OFF).start(TimerKind.FOCUS, 0)
            .panelFrame(0, 2, singleReminder = true))
        val always = idle.copy(panelMode = PanelMode.ALWAYS)
        assertTrue(PanelAction.REMINDER_DONE in always.panelFrame(0, 3, singleReminder = true)!!.actions)
        assertFalse(PanelAction.REMINDER_DONE in always.panelFrame(0, 4)!!.actions)
    }
}
