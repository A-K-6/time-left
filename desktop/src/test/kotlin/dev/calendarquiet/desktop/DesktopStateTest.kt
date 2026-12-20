package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.ZoneId

class DesktopStateTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = Instant.parse("2026-10-29T23:30:00Z").toEpochMilli()
    private val idle = DesktopState()

    @Test fun panelCommandsTrackTheVisibleSessionAndDoNotExposeTitles() {
        assertNull(idle.panelFrame(now, 0))
        val shortcut = idle.copy(panelMode = PanelMode.ALWAYS)
        val plan = shortcut.panelFrame(now, 1)!!
        assertEquals(PanelAction.PLAN, plan.action("1 PLAN"))
        assertNull(plan.action("1 EXTEND"))
        val running = shortcut.applyPanelAction(PanelAction.PLAN, now)
        val paused = running.applyPanelAction(PanelAction.PAUSE, now + MINUTE)
        val status = paused.panelFrame(now + 2 * MINUTE, 3)!!
        assertNull(status.action("2 PAUSE"))
        assertNull(status.action("3 PAUSE"))
        assertEquals("Ⅱ 24:00", status.label)
        assertEquals(paused, paused.applyPanelAction(PanelAction.PAUSE, now + 3 * MINUTE))
        val done = running.tick(now + 25 * MINUTE)
        assertEquals("Done", done.panelFrame(now, 4)!!.label)
        assertEquals(15 * MINUTE, done.applyPanelAction(PanelAction.NEXT, now).timers.active!!.durationMillis)
        val event = shortcut.until(TimerKind.EVENT, "Private title", now + MINUTE, now)
        val frame = event.panelFrame(now, 5)!!
        assertFalse(frame.toString().contains("Private title"))
        assertNull(frame.action("5 PAUSE"))
        assertNull(frame.action("5 EXTEND"))
        assertNull(event.copy(panelMode = PanelMode.OFF).panelFrame(now, 6))
        val store = StateStore(folder.root.toPath())
        store.save(shortcut)
        assertEquals(shortcut, store.load())
    }

    @Test fun focusSurvivesPauseSleepRestartAndFinishesExactlyOnce() {
        val store = StateStore(folder.root.toPath())
        val paused = idle.start(TimerKind.FOCUS, now).togglePause(now + 3210)
        store.save(paused)
        val later = now + 90 * MINUTE
        val restored = store.load().tick(later)
        assertEquals(paused, restored)
        assertEquals(25 * MINUTE - 3210, restored.remaining(later))
        val running = restored.togglePause(later).extend()
        assertEquals(26 * MINUTE - 3210, running.remaining(later))
        store.save(running)
        val complete = store.load().tick(later + 30 * MINUTE)
        assertNull(complete.timers.active)
        assertEquals(listOf(later + 26 * MINUTE - 3210), complete.timers.focusFinishedAt)
        store.save(complete)
        assertEquals(complete, store.load().tick(later + 60 * MINUTE))
        assertEquals(complete.timers.focusFinishedAt, complete.reset().timers.focusFinishedAt)
    }

    @Test fun shortFocusPreservesPreferencesAndCanBeExtendedWhilePaused() {
        val short = idle.start(TimerKind.FOCUS, now, 12).togglePause(now + MINUTE).extend()
        assertEquals(12 * MINUTE, short.remaining(now + 80 * MINUTE))
        assertEquals(25, short.timers.focusMinutes)
        assertEquals(idle, short.reset())
    }

    @Test fun breakAndCalendarNeverEarnFocusAndDeadlineIsFixed() {
        val end = now + MINUTE
        for (kind in listOf(TimerKind.EVENT, TimerKind.FREE_TIME)) {
            val state = idle.until(kind, "Meet", end, now)
            assertFalse(state.canPause)
            assertEquals(state, state.togglePause(now).extend())
            val due = state.tick(end)
            assertEquals(kind, due.timers.completed?.kind)
            assertTrue(due.timers.focusFinishedAt.isEmpty())
        }
        assertTrue(idle.start(TimerKind.BREAK, now).tick(now + 5 * MINUTE).timers.focusFinishedAt.isEmpty())
    }

    @Test fun pausingAtDeadlineCompletesInsteadOfResurrecting() {
        val due = idle.start(TimerKind.FOCUS, now).togglePause(now + 25 * MINUTE)
        assertNull(due.pausedMillis)
        assertEquals(1, due.timers.focusFinishedAt.size)
    }

    @Test fun extensionsRespectTheSharedThreeHourLimit() {
        val full = idle.start(TimerKind.FOCUS, now, 179).extend()
        assertEquals(180 * MINUTE, full.remaining(now))
        assertEquals(full, full.extend())
        val paused = full.togglePause(now + MINUTE)
        assertEquals(paused, paused.extend())
    }

    @Test fun movingTheClockBackBeforeStartStillAllowsPause() {
        val paused = idle.start(TimerKind.FOCUS, now).togglePause(now - MINUTE)
        assertEquals(25 * MINUTE, paused.pausedMillis)
    }

    @Test fun onlyOneTimerCanRun() {
        val state = idle.start(TimerKind.FOCUS, now)
        assertThrows(IllegalStateException::class.java) { state.start(TimerKind.BREAK, now) }
        assertThrows(IllegalStateException::class.java) { state.until(TimerKind.EVENT, "A", now + MINUTE, now) }
        assertThrows(IllegalArgumentException::class.java) { idle.start(TimerKind.FOCUS, now, 181) }
        assertThrows(IllegalArgumentException::class.java) { idle.until(TimerKind.EVENT, "A", now, now) }
    }

    @Test fun settingsAndNonLatinTitleRoundTripWithoutLosingTiming() {
        val store = StateStore(folder.root.toPath())
        assertEquals(idle, store.load())
        val state = idle.copy(sound = false, calendarPath = "/a b/کار.ics",
            timers = idle.timers.copy(focusMinutes = 41, breakMinutes = 15))
            .until(TimerKind.EVENT, "گفتگو = <html>", now + MINUTE, now)
        store.save(state)
        assertEquals(state, store.load())
    }

    @Test fun customTimeChoosesTheNextOccurrenceInLocalTime() {
        val zone = ZoneId.of("UTC")
        assertEquals(now + 35 * MINUTE, nextTime(now, 0, 5, zone))
        assertEquals(now + MINUTE, nextTime(now, 23, 31, zone))
    }
}
