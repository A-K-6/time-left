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

    @Test fun aMissingLocalKeyShowsTheRecoveryHintOnFirstLaunch() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        folder.root.resolve("nearby.properties").writeText("enabled=true\npeer.test=Tablet\n")
        val model = DesktopModel(StateStore(folder.root.toPath()))
        // As in Main, loading precedes construction of the window on the event queue.
        SwingUtilities.invokeAndWait {
            val window = TimerWindow(model)
            try {
                window.showWindow()
                assertTrue(window.contentPane.children().filterIsInstance<JButton>()
                    .any { it.isShowing && it.text == "Devices · Check" })
            } finally { window.dispose() }
        }
        assertFalse(folder.root.resolve("nearby.pem").exists())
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

    @Test fun focusFitsBeforeNextMeetingWithoutChangingTheUsualLength() {
        val now = System.currentTimeMillis()
        val event = Appointment(LOCAL, "جلسه / Design", now + 53 * MINUTE, now + 83 * MINUTE)
        val calendar = folder.root.toPath().resolve("calendar.json")
        savePrivate(calendar, com.google.gson.Gson().toJson(mapOf("appointments" to listOf(event))))
        exercise { store, click ->
            click("Focus for 45 min")
            assertEquals(45 * MINUTE, store.load().timers.active!!.durationMillis)
            assertEquals(25, store.load().timers.focusMinutes)
            click("Pause")
            click("Reset")
            click("Long break")
            click("Start long break")
            assertEquals(TimerKind.LONG_BREAK, store.load().timers.active!!.kind)
            assertEquals(15 * MINUTE, store.load().timers.active!!.durationMillis)
        }
    }

    @Test fun suggestionsExpireAtTheActualGapBoundaryEvenBetweenWallClockMinutes() {
        val now = System.currentTimeMillis().let { it - it.mod(MINUTE) + 10_000 }
        val state = DesktopState()
        val model = ScheduleModel(folder.root.toPath(), null) { true }
        val saved = java.util.concurrent.CompletableFuture<String?>()
        try {
            SwingUtilities.invokeAndWait {
                model.start()
                model.edit(null, Appointment(LOCAL, "Review", now + 50*MINUTE + 2000, now + 90*MINUTE)) { saved.complete(it) }
            }
            assertNull(saved.get(3, java.util.concurrent.TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait {
                val agenda = Agenda(model, { state }, {}, {}, { _, _, _ -> fail() }, { fail() })
                fun suggestions() = agenda.view.children().filterIsInstance<javax.swing.JButton>()
                    .map { it.text }.filter { it.startsWith("Focus for") }.toList()
                agenda.update(now)
                assertEquals(listOf("Focus for 45 min"), suggestions())
                assertEquals(2001L, agenda.delayUntilChange(now))
                agenda.update(now + 2001)
                assertEquals(listOf("Focus for 40 min"), suggestions())
            }
        } finally { SwingUtilities.invokeAndWait { model.close() } }
    }

    @Test fun aChangedMeetingFlagsAConflictWithoutAdjustingTheDeadline() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val now = System.currentTimeMillis()
        val state = DesktopState().start(TimerKind.FOCUS, now)
        val model = ScheduleModel(folder.root.toPath(), null) { true }
        val saved = java.util.concurrent.CompletableFuture<String?>()
        lateinit var agenda: Agenda
        SwingUtilities.invokeAndWait {
            agenda = Agenda(model, { state }, {}, {}, { _, _, _ -> fail() }, { fail() })
            model.onChange = { agenda.invalidate(); agenda.update(now) }
            model.start()
            model.edit(null, Appointment(LOCAL, "Planning", now + 15*MINUTE, now + 40*MINUTE)) { saved.complete(it) }
        }
        try {
            assertNull(saved.get(3, java.util.concurrent.TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait {
                assertTrue(agenda.view.children().filterIsInstance<javax.swing.JLabel>()
                    .any { it.text.contains("before focus ends") })
                assertEquals(now + 25 * MINUTE, state.timers.active!!.endsAt)
            }
        } finally { SwingUtilities.invokeAndWait { model.close() } }
    }

    private fun Container.children(): Sequence<Component> = sequence {
        for (child in components) {
            yield(child)
            if (child is Container) yieldAll(child.children())
        }
    }
}
