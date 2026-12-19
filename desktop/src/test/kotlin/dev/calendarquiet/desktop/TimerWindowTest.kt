package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Component
import java.awt.Container
import java.awt.GraphicsEnvironment
import javax.swing.JButton
import javax.swing.SwingUtilities

class TimerWindowTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun fullAndMiniControlsShareOneTimer() {
        assumeFalse("Needs a graphical desktop or Xvfb", GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        SwingUtilities.invokeAndWait {
            val window = TimerWindow(store, store.load())
            fun click(text: String) {
                val button = window.contentPane.children().filterIsInstance<JButton>()
                    .single { it.isShowing && it.text == text }
                assertTrue(button.isEnabled)
                button.doClick(0)
            }
            try {
                window.showWindow()
                click("15 min")
                click("Start focus")
                val active = requireNotNull(store.load().timers.active)
                assertEquals(15 * MINUTE, active.endsAt - active.startedAt)
                click("Mini timer")
                click("Pause")
                val left = requireNotNull(store.load().pausedMillis)
                click("Expand")
                click("+1 min")
                assertEquals(left + MINUTE, store.load().pausedMillis)
                click("Resume")
                assertNull(store.load().pausedMillis)
                click("Reset")
                click("Break")
                click("Start break")
                assertEquals(TimerKind.BREAK, store.load().timers.active?.kind)
                click("Reset")
                assertEquals(DesktopState(), store.load())
            } finally {
                window.dispose()
            }
        }
    }

    @Test fun switchFromPausedBreakAndRunningFocusWithoutFalseCompletions() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        SwingUtilities.invokeAndWait {
            val window = TimerWindow(store, store.load())
            fun click(text: String) {
                val button = window.contentPane.children().filterIsInstance<JButton>()
                    .single { it.isShowing && it.text == text }
                assertTrue(text, button.isEnabled)
                button.doClick(0)
            }
            try {
                window.showWindow()
                click("Break")
                click("Start break")
                click("Pause")
                val paused = store.load()
                click("Focus")
                click("15 min")
                assertEquals(paused, store.load())
                click("Cancel")
                assertEquals(paused, store.load())
                click("Focus")
                click("15 min")
                click("Switch to focus")
                val focus = requireNotNull(store.load().timers.active)
                assertEquals(TimerKind.FOCUS, focus.kind)
                assertEquals(15 * MINUTE, focus.durationMillis)
                assertFalse(focus.isPaused)
                click("Break")
                click("10 min")
                click("Switch to break")
                assertEquals(10 * MINUTE, store.load().timers.active!!.durationMillis)
                assertTrue(store.load().timers.focusFinishedAt.isEmpty())
            } finally { window.dispose() }
        }
    }

    private fun Container.children(): Sequence<Component> = sequence {
        for (child in components) {
            yield(child)
            if (child is Container) yieldAll(child.children())
        }
    }
}
