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

    private fun exercise(test: (StateStore, (String) -> Unit) -> Unit) {
        assumeFalse("Needs a graphical desktop or Xvfb", GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val model = DesktopModel(store)
        lateinit var window: TimerWindow
        SwingUtilities.invokeAndWait { window = TimerWindow(model).apply { showWindow() } }
        try {
            test(store) { text ->
                SwingUtilities.invokeAndWait {
                    val button = window.contentPane.children().filterIsInstance<JButton>()
                        .single { it.isShowing && it.text == text }
                    assertTrue(text, button.isEnabled)
                    button.doClick(0)
                }
                // Wait outside Swing, then verify both durable state and the actual controls.
                model.session.change { s, _ -> s }.get(3, java.util.concurrent.TimeUnit.SECONDS)
                SwingUtilities.invokeAndWait { assertTrue(window.rootPane.defaultButton.isEnabled) }
            }
        } finally { SwingUtilities.invokeAndWait { window.dispose() } }
    }

    @Test fun fullAndMiniControlsShareOneTimer() = exercise { store, click ->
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
    }

    @Test fun switchFromPausedBreakAndRunningFocusWithoutFalseCompletions() = exercise { store, click ->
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
    }

    private fun Container.children(): Sequence<Component> = sequence {
        for (child in components) {
            yield(child)
            if (child is Container) yieldAll(child.children())
        }
    }
}
