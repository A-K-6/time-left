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
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.SwingUtilities

class TimerWindowTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun closeWithoutAPanelOffersToKeepRecordingAndExplicitQuitStillExits() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val model = DesktopModel(StateStore(folder.root.toPath()))
        // Change just the saved preference. Never start a real system probe.
        model.nearby.screenTime.enableMonitoring(true)
        SwingUtilities.invokeAndWait {
            val window = TimerWindow(model, enablePanel = false).apply { showWindow() }
            try {
                var offered = false
                SwingUtilities.invokeLater {
                    val prompt = window.ownedWindows.filterIsInstance<javax.swing.JDialog>().firstOrNull { it.isShowing }
                    val minimize = prompt?.children()?.filterIsInstance<JButton>()?.firstOrNull { it.text == "Minimize" }
                    offered = minimize != null
                    if (minimize != null) minimize.doClick(0) else prompt?.dispose()
                }
                window.dispatchEvent(java.awt.event.WindowEvent(window, java.awt.event.WindowEvent.WINDOW_CLOSING))
                assertTrue("Closing would silently stop recording", offered && window.isDisplayable)
                assertTrue(model.nearby.screenTime.monitoring)
                window.showWindow()
                assertTrue(window.isShowing)
                assertTrue(window.quit())
                assertFalse(window.isDisplayable)
            } finally { window.dispose() }
        }
    }

    @Test fun anOvernightTimerKeepsTheFinishTimeVisibleInsideTheDial() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val now = System.currentTimeMillis()
        val end = local(now).toLocalDate().plusDays(1).midnight() + 8 * MINUTE
        val store = StateStore(folder.root.toPath())
        store.save(DesktopState().until(TimerKind.FREE_TIME, "Countdown", end, now))
        val model = DesktopModel(store)
        SwingUtilities.invokeAndWait {
            com.formdev.flatlaf.fonts.inter.FlatInterFont.installBasic()
            installAppearance(false)
            val window = TimerWindow(model).apply { showWindow() }
            try {
                val clock = window.contentPane.children().filterIsInstance<SessionClock>().single()
                for ((width, height) in listOf(520 to 600, 1024 to 900, 520 to 600)) {
                    window.setSize(ui(width), ui(height))
                    window.validate()
                    val detail = clock.components.filterIsInstance<javax.swing.JLabel>()
                        .single { it.toolTipText?.contains(time(end)) == true }
                    assertEquals(detail.toolTipText, detail.accessibleContext.accessibleName)
                    assertTrue(detail.text, time(end) in detail.text)
                    assertTrue("Missing day in ${detail.text}",
                        detail.text.endsWith("tomorrow") || detail.text.endsWith(endLabel(end, System.currentTimeMillis())))
                    assertTrue("Clipped ${detail.text} at ${detail.width}px, needs ${detail.preferredSize.width}px",
                        detail.preferredSize.width <= detail.width)
                }
            } finally { window.dispose() }
        }
    }

    @Test fun loginKeepsAnExistingTimerHiddenAndDefersCalendarUntilManualOpen() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val now = System.currentTimeMillis()
        val saved = DesktopState(panelMode = PanelMode.OFF, calendarPath = folder.newFile("calendar.ics").path)
            .start(TimerKind.FOCUS, now).togglePause(now + 1)
        store.save(saved)
        val model = DesktopModel(store)
        SwingUtilities.invokeAndWait {
            val window = TimerWindow(model, background = true)
            try {
                window.addNotify()
                assertTrue(window.isDisplayable)
                assertFalse(window.isVisible)
                assertFalse(model.schedule.loading)
                assertNull(model.schedule.checkedAt)
                window.showWindow()
                assertTrue(window.isShowing)
                assertTrue(model.schedule.loading)
                assertEquals("Resume", window.rootPane.defaultButton.text)
                assertEquals(saved, store.load())
            } finally { window.dispose() }
        }
    }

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
                SwingUtilities.invokeAndWait {
                    assertTrue(window.rootPane.defaultButton.isEnabled)
                    if (text == "15 min rest") {
                        assertFalse("A separate focus shortcut would drop the selected rest",
                            window.contentPane.children().filterIsInstance<JButton>().any { it.isShowing && it.text.startsWith("Focus for ") })
                    }
                    if (window.contentPane.children().filterIsInstance<JButton>().any { it.isShowing && it.text == "Expand" }) {
                        window.validate()
                        val rail = window.contentPane.children().filterIsInstance<SessionRail>().single()
                        assertTrue("Mini timeline width after $text was ${rail.width}", rail.width > 330)
                    }
                }
            }
        } finally { SwingUtilities.invokeAndWait { window.dispose() } }
    }

    @Test fun enterOnLaunchStartsTheTimerAndKeepsFocusOnPause() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        org.junit.Assume.assumeTrue(System.getenv("TIME_LEFT_GESTURE_TESTS") == "1")
        val store = StateStore(folder.root.toPath())
        val model = DesktopModel(store)
        val robot = java.awt.Robot()
        lateinit var window: TimerWindow
        SwingUtilities.invokeAndWait {
            com.formdev.flatlaf.fonts.inter.FlatInterFont.installBasic()
            com.formdev.flatlaf.fonts.inter.FlatInterFont.installSemiBold()
            installAppearance(false)
            window = TimerWindow(model).apply { showWindow() }
        }
        fun awaitFocus(action: String) {
            repeat(120) {
                var ready = false
                SwingUtilities.invokeAndWait {
                    val primary = window.rootPane.defaultButton
                    ready = primary.text == action && primary.isEnabled && primary.isFocusOwner
                }
                if (ready) return
                Thread.sleep(25)
            }
            fail("Expected keyboard focus on $action")
        }
        fun checkTimer(action: String) {
            awaitFocus(action)
            SwingUtilities.invokeAndWait {
                val buttons = window.contentPane.children().filterIsInstance<JButton>().filter { it.isShowing }.toList()
                for (name in listOf("Focus", "Break", "Long break", action)) {
                    val button = buttons.single { it.text == name }
                    assertTrue("$name clipped with $action: ${button.visibleRect.height}/${button.height}",
                        button.visibleRect.height >= button.height - 2)
                }
            }
        }
        try {
            checkTimer("Start focus")
            robot.keyPress(java.awt.event.KeyEvent.VK_ENTER)
            robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER)
            checkTimer("Pause")
            assertEquals(TimerKind.FOCUS, store.load().timers.active?.kind)

            val release = java.util.concurrent.CountDownLatch(1)
            model.session.storage.execute { release.await(5, java.util.concurrent.TimeUnit.SECONDS) }
            lateinit var history: JButton
            try {
                robot.keyPress(java.awt.event.KeyEvent.VK_ENTER)
                robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER)
                robot.waitForIdle()
                SwingUtilities.invokeAndWait {
                    history = window.contentPane.children().filterIsInstance<JButton>().single { it.text == "History" }
                    history.requestFocusInWindow()
                }
                robot.waitForIdle()
                SwingUtilities.invokeAndWait { assertTrue(history.isFocusOwner) }
            } finally { release.countDown() }
            model.session.change { state, _ -> state }.get(3, java.util.concurrent.TimeUnit.SECONDS)
            robot.waitForIdle()
            SwingUtilities.invokeAndWait {
                assertEquals("Resume", window.rootPane.defaultButton.text)
                assertTrue("Saving stole focus from History", history.isFocusOwner)
            }
        } finally { SwingUtilities.invokeAndWait { window.dispose() } }
    }

    @Test fun aLongAgendaTitleCannotPushEditOutsideTheViewport() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val at = System.currentTimeMillis() + 45 * MINUTE
        val event = Appointment(LOCAL, "جلسه / Design review ".repeat(12), at, at + 30 * MINUTE)
        savePrivate(folder.root.toPath().resolve("calendar.json"),
            com.google.gson.Gson().toJson(mapOf("appointments" to listOf(event))))
        val model = DesktopModel(StateStore(folder.root.toPath()))
        SwingUtilities.invokeAndWait {
            val window = TimerWindow(model).apply { showWindow() }
            try {
                window.validate()
                val edit = window.contentPane.children().filterIsInstance<JButton>().single { it.text == "Edit" }
                assertTrue("Edit is clipped: ${edit.visibleRect} of ${edit.bounds}",
                    edit.width > 0 && edit.visibleRect.width == edit.width)
            } finally { window.dispose() }
        }
    }

    // A native resize can complete after setSize returns. Let the display
    // settle between user actions before checking the actual viewport.
    private fun windowStep(action: () -> Unit) {
        SwingUtilities.invokeAndWait(action)
        if (System.getenv("TIME_LEFT_GESTURE_TESTS") == "1") java.awt.Robot().waitForIdle()
    }

    private fun withMappedWindow(model: DesktopModel, check: (TimerWindow) -> Unit) {
        lateinit var window: TimerWindow
        windowStep { window = TimerWindow(model).apply { showWindow() } }
        try { check(window) } finally { SwingUtilities.invokeAndWait { window.dispose() } }
    }

    @Test fun largerTextKeepsAgendaActionsAndTimerToolsInsideThePairedWindow() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val at = System.currentTimeMillis() + 45 * MINUTE
        val event = Appointment(LOCAL, "Design review ".repeat(10), at, at + 30 * MINUTE)
        savePrivate(folder.root.toPath().resolve("calendar.json"),
            com.google.gson.Gson().toJson(mapOf("appointments" to listOf(event))))
        val model = DesktopModel(StateStore(folder.root.toPath()))
        SwingUtilities.invokeAndWait {
            com.formdev.flatlaf.fonts.inter.FlatInterFont.installBasic()
            com.formdev.flatlaf.fonts.inter.FlatInterFont.installSemiBold()
            installAppearance(false)
        }
        withMappedWindow(model) { window ->
            windowStep {
                for (control in window.contentPane.children()) {
                    if (control is JButton || control is javax.swing.JLabel)
                        control.font = control.font.deriveFont(control.font.size2D * 1.3f)
                }
                // Measure the paired layout at 790 content pixels, excluding frame decorations.
                val border = window.insets
                window.setSize(ui(790) + border.left + border.right, ui(620) + border.top + border.bottom)
            }
            windowStep {
                window.validate()
                val workspace = window.contentPane.children().filterIsInstance<Workspace>().single()
                window.setSize(window.width + ui(790) - workspace.width, window.height)
            }
            SwingUtilities.invokeAndWait {
                assertTrue(window.contentPane.children().filterIsInstance<Workspace>().single().width >= ui(780))
                window.validate()
                val buttons = window.contentPane.children().filterIsInstance<JButton>().filter { it.isShowing }.toList()
                for (name in listOf("Open calendar", "Edit", "Free until", "Mini timer", "Full screen", "Count down to a time")) {
                    val button = buttons.single { it.text.startsWith(name) }
                    assertTrue("$name clipped: ${button.visibleRect} of ${button.bounds}",
                        button.visibleRect.width >= button.preferredSize.width - 2 && button.visibleRect.height > 0)
                    if (name == "Open calendar") assertEquals(button.height, button.visibleRect.height)
                }
            }
        }
    }

    @Test fun returningFromMiniKeepsTheOriginalMonitorLimits() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val model = DesktopModel(StateStore(folder.root.toPath()))
        withMappedWindow(model) { window ->
            lateinit var initial: java.awt.Rectangle
            lateinit var minimum: java.awt.Dimension
            windowStep {
                initial = window.bounds
                minimum = window.minimumSize
                window.panelAction(PanelAction.MINI)
                window.panelAction(PanelAction.SHOW)
            }
            SwingUtilities.invokeAndWait {
                assertEquals(minimum, window.minimumSize)
                assertEquals(initial, window.bounds)
            }
        }
    }

    @Test fun narrowHeaderFitsLargeTextAndBothStatusBadges() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val model = DesktopModel(StateStore(folder.root.toPath()))
        SwingUtilities.invokeAndWait {
            installAppearance(false)
            val window = TimerWindow(model).apply { showWindow() }
            try {
                val controls = window.contentPane.children().filterIsInstance<JButton>()
                    .filter { it.text in listOf("History", "Devices", "Settings") }.toList()
                assertEquals(3, controls.size)
                model.onDevices("Devices · Check")
                controls.single { it.text == "Settings" }.text = "Settings • Update"
                for (control in controls) control.font = control.font.deriveFont(control.font.size2D * 1.3f)
                window.size = window.minimumSize
                window.validate()
                for (button in controls) {
                    assertTrue(button.text, button.isShowing && button.visibleRect.width >= button.preferredSize.width - 1)
                }
                val brand = window.contentPane.children().filterIsInstance<javax.swing.JLabel>().single { it.text == "Time Left" }
                assertTrue("Brand was clipped", !brand.isShowing || brand.width >= brand.preferredSize.width)
            } finally { window.dispose() }
        }
    }

    @Test fun narrowWindowKeepsStartVisibleAndRestoresItsWidthAfterMini() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val model = DesktopModel(StateStore(folder.root.toPath()))
        withMappedWindow(model) { window ->
            windowStep { window.setSize(ui(520), ui(640)) }
            fun checkTimer() = SwingUtilities.invokeAndWait {
                window.validate()
                assertEquals(ui(520), window.width)
                val action = window.rootPane.defaultButton
                assertEquals("Start focus", action.text)
                assertTrue(action.visibleRect.height >= ui(48))
                assertEquals(action.width, action.visibleRect.width)
            }
            checkTimer()
            windowStep { window.panelAction(PanelAction.MINI) }
            windowStep { window.panelAction(PanelAction.SHOW) }
            checkTimer()
        }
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

    @Test fun aPlannedRestSurvivesRestartWithoutReplacingTheBreakPreset() {
        exercise { store, click ->
            click("15 min rest")
            click("Start focus")
            val running = store.load()
            val focus = requireNotNull(running.timers.active)
            assertEquals(25 * MINUTE, focus.durationMillis)
            val finished = running.tick(focus.endsAt)
            assertNull(finished.timers.active)
            store.save(finished)
        }
        exercise { store, click ->
            click("Start 15 min rest")
            val after = store.load().timers
            assertEquals(15 * MINUTE, after.active!!.durationMillis)
            assertEquals(5, after.breakMinutes)
            assertEquals(1, after.focusFinishedAt.size)
        }
    }

    @Test fun restPreviewAndRunningBreakShowWhenThePlanNoLongerFits() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val at = System.currentTimeMillis()
        val store = StateStore(folder.root.toPath())
        store.save(DesktopState().start(TimerKind.FOCUS, at - 25 * MINUTE, 25, 15).tick(at))
        val event = Appointment(LOCAL, "Review", at + 10 * MINUTE + 45_000, at + 40 * MINUTE)
        savePrivate(folder.root.toPath().resolve("calendar.json"),
            com.google.gson.Gson().toJson(mapOf("appointments" to listOf(event))))
        val model = DesktopModel(store)
        lateinit var window: TimerWindow
        SwingUtilities.invokeAndWait { window = TimerWindow(model).apply { showWindow() } }
        try {
            fun assertOver() {
                val captions = window.contentPane.children().filterIsInstance<javax.swing.JLabel>()
                    .filter { it.isShowing }.map { it.text }.toList()
                assertTrue(captions.toString(), "15 min rest  ·  5 min over" in captions)
            }
            SwingUtilities.invokeAndWait {
                assertOver()
                assertEquals("Start 15 min rest", window.rootPane.defaultButton.text)
                window.rootPane.defaultButton.doClick(0)
            }
            val saved = model.session.change { s, _ -> s }.get(3, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(15 * MINUTE, saved.timers.active!!.durationMillis)
            SwingUtilities.invokeAndWait { assertOver() }
        } finally { SwingUtilities.invokeAndWait { window.dispose() } }
    }

    @Test fun aDeadlineOnAnotherDayIncludesItsDate() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val now = System.currentTimeMillis()
        val end = now + 3 * 24 * 60 * MINUTE
        val store = StateStore(folder.root.toPath())
        store.save(DesktopState().until(TimerKind.FREE_TIME, "Free time", end, now))
        SwingUtilities.invokeAndWait {
            val window = TimerWindow(DesktopModel(store)).apply { showWindow() }
            try {
                val date = local(end).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM"))
                val labels = window.contentPane.children().filterIsInstance<javax.swing.JLabel>()
                    .filter { it.isShowing }.mapNotNull { it.text }.toList()
                assertTrue(labels.toString(), labels.any { date in it && time(end) in it })
            } finally { window.dispose() }
        }
    }

    @Test fun changingTheCycleAfterCompletionKeepsThePlannedDuration() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val at = System.currentTimeMillis()
        val store = StateStore(folder.root.toPath())
        store.save(DesktopState().start(TimerKind.FOCUS, at - 25 * MINUTE, 25, 15).tick(at))
        val model = DesktopModel(store)
        lateinit var window: TimerWindow
        SwingUtilities.invokeAndWait { window = TimerWindow(model).apply { showWindow() } }
        try {
            model.session.change { s, _ -> s.copy(timers = s.timers.withDurations(longBreak = 28, every = 1)) }
                .get(3, java.util.concurrent.TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait {
                val button = window.rootPane.defaultButton
                assertEquals("Start 15 min rest", button.text)
                button.doClick(0)
            }
            val after = model.session.change { s, _ -> s }.get(3, java.util.concurrent.TimeUnit.SECONDS).timers
            assertEquals(TimerKind.LONG_BREAK, after.active!!.kind)
            assertEquals(15 * MINUTE, after.active!!.durationMillis)
            assertEquals(28, after.longBreakMinutes)
            assertEquals(listOf(at), after.focusFinishedAt)
        } finally { SwingUtilities.invokeAndWait { window.dispose() } }
    }

    @Test fun doneReturnsToFocusAndKeepsTheCredit() {
        val store = StateStore(folder.root.toPath())
        val at = System.currentTimeMillis()
        store.save(DesktopState().start(TimerKind.FOCUS, at - 25 * MINUTE, 25, 15).tick(at))
        exercise { saved, click ->
            click("Done")
            click("Start focus")
            val state = saved.load().timers
            assertEquals(1, state.focusFinishedAt.size)
            assertEquals(25 * MINUTE, state.active!!.durationMillis)
            assertNull(state.active!!.plannedBreakMinutes)
        }
    }

    @Test fun closingWithoutAPanelKeepsTheTimerReachableInMiniMode() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val initial = DesktopState().start(TimerKind.FOCUS, System.currentTimeMillis(), 25, 15)
        val store = StateStore(folder.root.toPath())
        store.save(initial)
        val model = DesktopModel(store)
        SwingUtilities.invokeAndWait {
            val window = TimerWindow(model) // a desktop without a status area
            try {
                window.showWindow()
                window.dispatchEvent(java.awt.event.WindowEvent(window, java.awt.event.WindowEvent.WINDOW_CLOSING))
                assertTrue(window.isShowing)
                assertTrue(window.contentPane.children().filterIsInstance<javax.swing.JLabel>()
                    .any { it.isShowing && it.text.orEmpty().contains("Panel unavailable") })
                assertTrue(window.contentPane.children().filterIsInstance<JButton>()
                    .any { it.isShowing && it.text == "Pause" && it.isEnabled })
                window.contentPane.children().filterIsInstance<JButton>().single { it.text == "Expand" }.doClick(0)
                assertFalse(window.contentPane.children().filterIsInstance<javax.swing.JLabel>()
                    .any { it.isShowing && it.text.orEmpty().contains("Panel unavailable") })
                assertEquals(initial.timers.active, store.load().timers.active)
            } finally { window.dispose() }
        }
    }

    @Test fun eventRemindersAreOptInAndKeepTheSelectedTimeAfterRestart() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        fun settings(edit: (JCheckBox, JComboBox<*>) -> Unit) {
            val model = DesktopModel(StateStore(folder.root.toPath()))
            withMappedWindow(model) { window ->
                // Open the modal dialog on Swing's queue. Its nested event loop runs the next step.
                val dismissed = java.util.concurrent.FutureTask<Unit> {
                    window.contentPane.children().filterIsInstance<JButton>()
                        .single { it.isShowing && it.text == "Settings" }.doClick(0)
                }
                SwingUtilities.invokeLater(dismissed)
                windowStep {
                    val dialog = window.ownedWindows.filterIsInstance<javax.swing.JDialog>().single { it.isShowing }
                    val controls = dialog.contentPane.children().filter { it.isShowing }
                    val enabled = controls.filterIsInstance<JCheckBox>()
                        .singleOrNull { it.accessibleContext.accessibleName == "Event reminders" }
                    assertNotNull("Settings needs an accessible Event reminders checkbox", enabled)
                    val timing = controls.filterIsInstance<JComboBox<*>>()
                        .single { it.accessibleContext.accessibleName == "Reminder time" }
                    edit(enabled!!, timing)
                    assertTrue("A reminder can be tested from Settings", controls.filterIsInstance<JButton>()
                        .any { it.accessibleContext.accessibleName == "Test reminder" && it.isEnabled })
                    dialog.rootPane.defaultButton.doClick(0)
                }
                dismissed.get(4, java.util.concurrent.TimeUnit.SECONDS)
                model.session.change { state, _ -> state }.get(3, java.util.concurrent.TimeUnit.SECONDS)
            }
        }
        settings { enabled, timing ->
            assertFalse(enabled.isSelected)
            assertFalse(timing.isEnabled)
            assertEquals("10 min before", timing.selectedItem.toString())
            enabled.doClick(0)
            assertTrue(timing.isEnabled)
            assertEquals(listOf("At start", "5 min before", "10 min before", "15 min before", "30 min before"),
                (0 until timing.itemCount).map { timing.getItemAt(it).toString() })
            timing.selectedIndex = 0
        }
        settings { enabled, timing ->
            assertTrue(enabled.isSelected)
            assertTrue(timing.isEnabled)
            assertEquals("At start", timing.selectedItem.toString())
        }
    }

    @Test fun savingOtherSettingsPreservesTurningOffThePanelFromItsMenu() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val model = DesktopModel(StateStore(folder.root.toPath()))
        lateinit var window: TimerWindow
        SwingUtilities.invokeAndWait { window = TimerWindow(model).apply { showWindow() } }
        try {
            val opened = java.util.concurrent.CountDownLatch(1)
            val dismissed = java.util.concurrent.CountDownLatch(1)
            SwingUtilities.invokeLater {
                SwingUtilities.invokeLater { opened.countDown() }
                window.contentPane.children().filterIsInstance<JButton>().single {
                    it.isShowing && it.text == "Settings"
                }.doClick(0)
                dismissed.countDown()
            }
            assertTrue(opened.await(4, java.util.concurrent.TimeUnit.SECONDS))
            fun stored() = model.session.change { s, _ -> s }.get(3, java.util.concurrent.TimeUnit.SECONDS)
            SwingUtilities.invokeAndWait { window.panelAction(PanelAction.OFF) }
            assertEquals(PanelMode.OFF, stored().panelMode)
            SwingUtilities.invokeAndWait {
                val dialog = window.ownedWindows.filterIsInstance<javax.swing.JDialog>().single { it.isShowing }
                val controls = dialog.contentPane.children()
                controls.filterIsInstance<javax.swing.JCheckBox>().single { it.text == "Dark appearance" }.doClick(0)
                dialog.rootPane.defaultButton.doClick(0)
            }
            assertTrue(dismissed.await(4, java.util.concurrent.TimeUnit.SECONDS))
            val saved = stored()
            assertTrue(saved.dark)
            assertEquals(PanelMode.OFF, saved.panelMode)
        } finally { SwingUtilities.invokeAndWait { window.dispose() } }
    }

    @Test fun hiddenCalendarStaysPrivateDuringPanelCommandsUntilExplicitlyShown() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val initial = DesktopState().start(TimerKind.FOCUS, System.currentTimeMillis() - 2 * MINUTE)
        val store = StateStore(folder.root.toPath())
        store.save(initial)
        val model = DesktopModel(store)
        lateinit var window: TimerWindow
        SwingUtilities.invokeAndWait { window = TimerWindow(model).apply { showWindow() } }
        try {
            SwingUtilities.invokeAndWait {
                fun button(text: String) = window.contentPane.children().filterIsInstance<JButton>()
                    .singleOrNull { it.isShowing && it.text == text }
                fun hideCalendar() {
                    requireNotNull(button("Open calendar")).doClick(0)
                    assertTrue(window.contentPane is CalendarPanel)
                    window.isVisible = false
                }
                for (command in listOf(PanelAction.STOP, PanelAction.QUIT)) {
                    hideCalendar()
                    var privateDuringConfirmation = false
                    SwingUtilities.invokeLater {
                        // Inspect the owner while the modal confirmation is still on screen.
                        val dialog = window.ownedWindows.singleOrNull { it.isShowing && it is javax.swing.JDialog }
                        privateDuringConfirmation = dialog != null && button("Expand") != null
                        dialog?.dispose()
                    }
                    window.panelAction(command)
                    assertTrue(command.name, privateDuringConfirmation)
                    assertNotNull(button("Expand"))
                    window.panelAction(PanelAction.SHOW)
                }
                hideCalendar()
                window.panelAction(PanelAction.OFF)
                assertNotNull(button("Expand"))
            }
            val saved = model.session.change { s, _ -> s }.get(3, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals(PanelMode.OFF, saved.panelMode)
            assertEquals(initial.timers.active, saved.timers.active)
        } finally { SwingUtilities.invokeAndWait { window.dispose() } }
    }

    @Test fun doneInMiniModeKeepsTheCreditAndReturnsToTheUsualFocus() {
        val store = StateStore(folder.root.toPath())
        val at = System.currentTimeMillis()
        store.save(DesktopState().start(TimerKind.FOCUS, at - 25 * MINUTE, 25, 15).tick(at))
        exercise { saved, click ->
            click("Mini timer")
            click("Done")
            click("Start")
            val state = saved.load().timers
            assertEquals(1, state.focusFinishedAt.size)
            assertEquals(TimerKind.FOCUS, state.active!!.kind)
            assertEquals(25 * MINUTE, state.active!!.durationMillis)
        }
    }

    @Test fun fullAndMiniControlsShareOneTimer() = exercise { store, click ->
        click("15 min")
        click("Start focus")
        val active = requireNotNull(store.load().timers.active)
        assertEquals(15 * MINUTE, active.endsAt - active.startedAt)
        click("Mini timer")
        click("Pause")
        val left = requireNotNull(store.load().pausedMillis)
        click("+1 min")
        assertEquals(left + MINUTE, store.load().pausedMillis)
        click("Expand")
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
            click("15 min rest")
            click("Later")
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
                val agenda = Agenda(model, { state }, {}, {}, { fail() }, { fail() }, { fail() })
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
            agenda = Agenda(model, { state }, {}, {}, { fail() }, { fail() }, { fail() })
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
