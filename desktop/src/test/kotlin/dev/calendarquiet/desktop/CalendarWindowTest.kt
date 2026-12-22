package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.UsageItem
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Component
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.*

class CalendarWindowTest {
    @get:Rule val folder = TemporaryFolder()

    private fun <T> edt(f: () -> T): T {
        val result = CompletableFuture<T>()
        SwingUtilities.invokeLater {
            try { result.complete(f()) } catch (e: Throwable) { result.completeExceptionally(e) }
        }
        return result.get(5, TimeUnit.SECONDS)
    }

    private fun await(ready: () -> Boolean) {
        repeat(150) {
            if (edt(ready)) return
            Thread.sleep(25)
        }
        fail("Timed out waiting for the calendar")
    }

    private fun Container.descendants(): Sequence<Component> = sequence {
        for (c in components) {
            yield(c)
            if (c is Container) yieldAll(c.descendants())
        }
    }

    private fun Container.button(text: String) = descendants().filterIsInstance<AbstractButton>()
        .single { it.isShowing && it.text == text }

    private fun Container.reminderCard() = descendants().filterIsInstance<JPanel>()
        .singleOrNull { it.accessibleContext.accessibleName == "Calendar reminder" }

    @Test fun reminderSettingsFitShortAndWideDialogsInBothAppearances() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val model = DesktopModel(store)
        val window = edt {
            com.formdev.flatlaf.fonts.inter.FlatInterFont.installBasic()
            com.formdev.flatlaf.fonts.inter.FlatInterFont.installSemiBold()
            installAppearance(false)
            TimerWindow(model).apply { showWindow() }
        }
        fun settings() = window.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing && it.title == "Settings" }
        try {
            for (dark in listOf(false, true)) {
                model.session.change { state, _ -> state.copy(dark = dark) }.get(3, TimeUnit.SECONDS)
                SwingUtilities.invokeLater { window.button("Settings").doClick(0) }
                await { settings() != null }
                val dialog = edt { requireNotNull(settings()) }
                val section = edt { dialog.button("Event reminders").parent as JPanel }
                for ((width, height) in listOf(560 to 900, 480 to 380, 720 to 880)) {
                    edt {
                        dialog.fit(width, height, 480, 380)
                        dialog.setLocationRelativeTo(null)
                        dialog.validate()
                    }
                    await { dialog.width == minOf(ui(width), dialog.usableBounds().width) }
                    edt {
                        dialog.validate()
                        section.scrollRectToVisible(java.awt.Rectangle(0, 0, section.width, section.height))
                        val controls = section.components.filterIsInstance<JComponent>()
                            .filter { it is AbstractButton || it is JComboBox<*> }
                        for (control in controls) {
                            val name = control.accessibleContext.accessibleName
                            assertTrue("$name clipped at $width: ${control.visibleRect} of ${control.bounds}",
                                control.visibleRect.width == control.width && control.width >= control.preferredSize.width)
                            assertTrue("$name is too short", control.height >= ui(32))
                        }
                        assertTrue(dialog.button("Test reminder").isEnabled)
                        assertTrue(dialog.button("OK").isShowing)
                    }
                    edt {
                        if (width == 560) dialog.button("Play sound for reminders and tests").doClick(0)
                        dialog.button("Test reminder").doClick(0)
                    }
                    await { dialog.reminderCard()?.isShowing == true && dialog.button("Done").width > 0 }
                    edt {
                        val card = requireNotNull(dialog.reminderCard())
                        assertTrue(card.descendants().filterIsInstance<JLabel>().any { it.text == "Test reminder" })
                        assertFalse(card.descendants().filterIsInstance<JButton>().any { it.text == "Open calendar" })
                        val save = dialog.rootPane.defaultButton
                        assertFalse(card.bounds.intersects(SwingUtilities.convertRectangle(save.parent, save.bounds, card.parent)))
                        card.button("Done").doClick(0)
                        assertNull(dialog.reminderCard())
                        assertTrue(dialog.isShowing)
                        if (width == 560) {
                            assertFalse(dialog.button("Event reminders").isSelected)
                            dialog.button("Event reminders").doClick(0)
                        }
                    }
                }
                edt { dialog.button("Cancel").doClick(0) }
                await { settings() == null }
                assertEquals(ReminderSettings(), store.load().eventReminders)
                assertTrue(store.load().reminderReceipts.isEmpty())
            }
        } finally { edt { settings()?.dispose(); window.dispose(); installAppearance(false) } }
    }

    @Test fun openingARealReminderDismissesItAndSelectsTheOccurrenceInDayView() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val now = System.currentTimeMillis()
        val event = Appointment(LOCAL, "Synthetic planning", now + 9 * MINUTE, now + 30 * MINUTE)
        val store = StateStore(folder.root.toPath())
        savePrivate(store.directory.resolve("calendar.json"),
            com.google.gson.Gson().toJson(mapOf("appointments" to listOf(event))))
        val model = DesktopModel(store)
        val window = edt { TimerWindow(model).apply { showWindow() } }
        try {
            await { window.isFocused }
            model.session.change { state, _ ->
                state.copy(eventReminders = ReminderSettings(enabled = true, sound = false))
            }.get(3, TimeUnit.SECONDS)
            await { window.reminderCard()?.isShowing == true }
            edt {
                val reminder = requireNotNull(window.reminderCard())
                assertTrue(reminder.descendants().filterIsInstance<JLabel>().any { it.text == event.title })
                reminder.button("Open calendar").doClick(0)
            }
            await { window.contentPane is CalendarPanel && window.descendants().filterIsInstance<Timeline>().single().selected == event }
            edt {
                assertNull(window.reminderCard())
                assertTrue(window.button("Day").isSelected)
                assertTrue(window.button("Edit").isShowing)
            }
            model.session.change { state, _ -> state }.get(3, TimeUnit.SECONDS)
            assertEquals(setOf(event.reminderKey()), store.load().reminderReceipts.keys)
        } finally { edt { window.dispose() } }
    }

    @Test fun optedInLoginAlertsOnceWhileHiddenAndRestoresTheCardOnlyInTheFullWindow() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val file = folder.newFile("future.ics")
        // Let the idle timer wake for the actual reminder boundary while still hidden.
        val future = java.time.Instant.now().plusSeconds(10 * 60 + 2)
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(java.time.ZoneOffset.UTC)
        file.writeText("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:future
            SUMMARY:Upcoming
            DTSTART:${stamp.format(future)}
            DURATION:PT1H
            END:VEVENT
            END:VCALENDAR
        """.trimIndent())
        val store = StateStore(folder.root.toPath())
        store.save(DesktopState(calendarPath = file.path, eventReminders = ReminderSettings(enabled = true)))
        val model = DesktopModel(store)
        val cues = mutableListOf<Boolean>()
        val window = edt { TimerWindow(model, background = true, systemReminder = { cues += it }).apply { addNotify() } }
        try {
            await { !model.schedule.loading && cues.isNotEmpty() }
            edt {
                assertFalse(window.isVisible)
                assertEquals("Upcoming", model.schedule.events.single().title)
                assertEquals(listOf(true), cues)
                assertNull(window.reminderCard())
                model.schedule.refresh()
            }
            await { !model.schedule.loading }
            edt { window.showWindow() }
            await { window.isFocused && window.reminderCard()?.isShowing == true }
            edt {
                window.button("Mini timer").doClick(0)
                assertNull("A mini timer cannot show calendar details", window.reminderCard())
                window.button("Expand").doClick(0)
            }
            await { window.reminderCard()?.isShowing == true }
            edt {
                requireNotNull(window.reminderCard()).button("Done").doClick(0)
                assertNull(window.reminderCard())
                assertEquals(listOf(true), cues)
            }
            model.session.change { state, _ -> state }.get(3, TimeUnit.SECONDS)
            assertEquals(1, store.load().reminderReceipts.size)
        } finally { edt { window.dispose() } }
        val restarted = DesktopModel(store)
        val hidden = edt { TimerWindow(restarted, background = true, systemReminder = { cues += it }).apply { addNotify() } }
        try {
            await { !restarted.schedule.loading && restarted.schedule.checkedAt != null }
            edt {
                assertFalse(hidden.isShowing)
                assertEquals(listOf(true), cues)
            }
        } finally { edt { hidden.dispose() } }
    }

    @Test fun keyboardSwitchesAgendaMiniAndFullScreenWithoutReplacingTheTimer() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        org.junit.Assume.assumeTrue(System.getenv("TIME_LEFT_GESTURE_TESTS") == "1")
        val robot = java.awt.Robot().apply { autoDelay = 35 }
        val key = if (mac) java.awt.event.KeyEvent.VK_META else java.awt.event.KeyEvent.VK_CONTROL
        fun press(code: Int, vararg modifiers: Int) {
            modifiers.forEach(robot::keyPress)
            try { robot.keyPress(code); robot.keyRelease(code) }
            finally { modifiers.reversed().forEach(robot::keyRelease) }
            robot.waitForIdle()
        }
        val store = StateStore(folder.root.toPath())
        val window = edt { TimerWindow(store, store.load()).apply { showWindow() } }
        fun fullScreen() = window.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing && it.title == "Focus" }
        try {
            await { window.isFocused }
            press(java.awt.event.KeyEvent.VK_2, key)
            await { window.contentPane is CalendarPanel }
            press(java.awt.event.KeyEvent.VK_1, key)
            await { window.contentPane !is CalendarPanel }
            edt { window.button("Start focus").doClick(0) }
            await { window.rootPane.defaultButton.isEnabled }
            val id = requireNotNull(store.load().timers.active).id
            press(java.awt.event.KeyEvent.VK_F11)
            await { fullScreen()?.isFocused == true }
            assertEquals(edt { window.graphicsConfiguration.bounds }, edt { fullScreen()!!.bounds })
            press(java.awt.event.KeyEvent.VK_ENTER)
            await { fullScreen()?.rootPane?.defaultButton?.text == "Resume" }
            assertNotNull(store.load().pausedMillis)
            press(java.awt.event.KeyEvent.VK_ESCAPE)
            await { fullScreen() == null && window.isFocused }
            press(java.awt.event.KeyEvent.VK_M, key, java.awt.event.KeyEvent.VK_SHIFT)
            await { window.width < ui(500) }
            edt { window.button("Resume").doClick(0) }
            await { window.rootPane.defaultButton.text == "Pause" && window.rootPane.defaultButton.isEnabled }
            assertEquals(id, store.load().timers.active?.id)
            assertNull(store.load().pausedMillis)
        } finally { edt { window.dispose() } }
    }

    @Test fun nearbyWindowOpensAndAcceptsKeyboardInputWhileTheNetworkLockIsBusy() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val model = DesktopModel(store)
        val window = edt { TimerWindow(model).apply { showWindow() } }
        val responsive = java.util.concurrent.CountDownLatch(1)
        fun dialog() = window.ownedWindows.filterIsInstance<JDialog>().firstOrNull {
            it.isShowing && it.title == "Nearby devices"
        }
        try {
            val opened = synchronized(model.nearby) {
                SwingUtilities.invokeLater {
                    SwingUtilities.invokeLater { if (dialog() != null) responsive.countDown() }
                    window.button("Devices").doClick(0)
                }
                responsive.await(2, TimeUnit.SECONDS)
            }
            assertTrue("Reading the status blocked Swing", opened)
            await { dialog()?.descendants()?.filterIsInstance<JButton>()?.any { it.text == "Turn on local sync" } == true }
            edt {
                val sheet = requireNotNull(dialog())
                val key = sheet.rootPane.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke("ESCAPE"))
                sheet.rootPane.actionMap.get(key).actionPerformed(java.awt.event.ActionEvent(sheet, 0, "escape"))
            }
            await { dialog() == null }
            assertFalse(Files.exists(store.directory.resolve("nearby.pem")))
        } finally { edt { dialog()?.dispose(); window.dispose() } }
    }

    @Test fun cancellingAPhaseChangeReturnsToTheRunningTimer() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        org.junit.Assume.assumeTrue(System.getenv("TIME_LEFT_GESTURE_TESTS") == "1")
        val robot = java.awt.Robot().apply { autoDelay = 35 }
        val store = StateStore(folder.root.toPath())
        val window = edt { TimerWindow(store, store.load()).apply { showWindow() } }
        try {
            await { window.isFocused }
            edt { window.button("Start focus").doClick(0) }
            await { window.rootPane.defaultButton.text == "Pause" && window.rootPane.defaultButton.isEnabled }
            val id = store.load().timers.active!!.id
            for (key in listOf(java.awt.event.KeyEvent.VK_SPACE, java.awt.event.KeyEvent.VK_ESCAPE)) {
                edt {
                    window.button("Break").doClick(0)
                    window.button("Cancel").requestFocusInWindow()
                }
                await { window.button("Cancel").isFocusOwner }
                robot.keyPress(key)
                robot.keyRelease(key)
                robot.waitForIdle()
                await { window.rootPane.defaultButton.text == "Pause" && window.rootPane.defaultButton.isFocusOwner }
                assertEquals(id, store.load().timers.active?.id)
                assertNull(store.load().pausedMillis)
            }
        } finally { edt { window.dispose() } }
    }

    @Test fun aShortReviewShowsSystemRowsAndSharingExplanations() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val model = DesktopModel(StateStore(folder.root.toPath()))
        val parent = edt { installAppearance(false); JFrame().apply { isVisible = true } }
        fun dialog() = parent.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing }
        try {
            SwingUtilities.invokeLater {
                showHistory(parent, SystemHistory(macVersion = null, read = {
                    listOf(UsageItem("id", "Notes", 60_000L))
                }), model.foreground) { emptyList() }
            }
            await { dialog() != null }
            val review = edt { requireNotNull(dialog()) }
            edt {
                review.size = review.minimumSize
                review.descendants().filterIsInstance<JTabbedPane>().single().selectedIndex = 2
                review.button("Read screen time").doClick(0)
            }
            fun result() = review.descendants().filterIsInstance<JLabel>().firstOrNull { it.text == "Notes" }
            await { result()?.height ?: 0 > 0 }
            edt {
                val row = requireNotNull(result())
                val rows = row.parent.parent as JViewport
                assertTrue("System history viewport ${rows.height} clips a ${row.height}px row", rows.height >= row.height)
            }
            SwingUtilities.invokeLater { review.button("Recording & privacy").doClick(0) }
            fun privacy() = review.ownedWindows.filterIsInstance<JDialog>().singleOrNull { it.isShowing }
            await { privacy()?.isFocused == true }
            val settings = edt { requireNotNull(privacy()) }
            val share = edt {
                settings.size = settings.minimumSize
                settings.validate()
                settings.descendants().filterIsInstance<JCheckBox>().single { it.text.startsWith("Share daily") }
            }
            edt { share.requestFocusInWindow() }
            await { share.isFocusOwner }
            edt {
                val explanation = settings.descendants().filterIsInstance<JTextArea>().single { "7 days" in it.text }
                assertTrue("Sharing terms hidden", explanation.visibleRect.height == explanation.height)
                assertEquals(share.height, share.visibleRect.height)
                assertFalse(share.isSelected)
            }
        } finally {
            edt { dialog()?.dispose(); parent.dispose() }
            model.close()
        }
    }

    @Test fun timerAndCalendarOpenTheSameSetupWithoutConnectingOnOpen() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val window = edt { TimerWindow(store, store.load()).apply { showWindow() } }
        fun setup() = window.ownedWindows.filterIsInstance<JDialog>().firstOrNull {
            it.isShowing && it.title == "Calendar setup"
        }
        try {
            repeat(2) { entry ->
                edt {
                    if (entry == 1) window.button("Open calendar").doClick(0)
                    val launch = window.button("Connect calendar")
                    SwingUtilities.invokeLater { launch.doClick(0) }
                }
                await { setup() != null }
                edt {
                    val dialog = requireNotNull(setup())
                    assertTrue(dialog.button("Open .ics").isEnabled)
                    assertTrue(dialog.button("Google API setup").isEnabled)
                    dialog.button("Done").doClick(0)
                }
                assertFalse(Files.exists(store.directory.resolve("calendar.json")))
            }
        } finally { edt { window.dispose() } }
    }

    @Test fun writableMacCalendarKeepsAnEventOnItsOwnAccountAndOutOfLocalStorage() {
        val path = folder.root.toPath()
        val now = System.currentTimeMillis()
        val source = CalendarSource(SYSTEM + "calendar", "Work · Google", 0, true)
        val event = Appointment(source.id, "Private title", now, now + 600000)
        val saved = java.util.concurrent.atomic.AtomicReference<Appointment?>()
        val model = edt {
            ScheduleModel(path, null, { _, _ ->
                DeviceData(listOf(source), listOfNotNull(saved.get()))
            }, deviceWriter = { old, next ->
                check(saved.get() == old)
                saved.set(next.copy(id = "native-id", etag = "version"))
            }) { true }.apply { start(); useDevice(true) {} }
        }
        try {
            await { !model.working && !model.loading }
            edt { model.edit(null, event) {} }
            await { !model.working && !model.loading && model.events.size == 1 }
            val old = edt { model.events.single() }
            assertEquals("native-id", old.id)
            edt { model.edit(old, old.copy(title = "Rescheduled")) {} }
            await { !model.working && !model.loading && model.events.single().title == "Rescheduled" }
            edt {
                model.edit(old, old.copy(calendar = LOCAL)) { assertNotNull(it) }
                model.edit(old, null) { assertNotNull(it) }
                model.edit(old, old.copy(title = "Stale edit")) { assertNotNull(it) }
                assertFalse(model.working)
            }
            assertEquals("Rescheduled", saved.get()!!.title)
            assertFalse(Files.readString(path.resolve("calendar.json")).contains("Rescheduled"))
        } finally { edt { model.close() } }
    }

    @Test fun failedReadAfterSavePreservesTheLastViewAndBlocksASecondExternalWriteUntilRecovery() {
        val source = CalendarSource(SYSTEM + "work", "Work", 0, true)
        val now = System.currentTimeMillis()
        val event = Appointment(source.id, "Review", now, now + 600000, etag = "v1")
        val confirmed = event.adjust(15).copy(etag = "v2")
        val writes = java.util.concurrent.atomic.AtomicInteger()
        val offline = java.util.concurrent.atomic.AtomicBoolean(false)
        val model = edt {
            ScheduleModel(folder.root.toPath(), null, { _, _ ->
                if (offline.get()) throw java.io.IOException("Unavailable")
                DeviceData(listOf(source), listOf(if (writes.get() == 0) event else confirmed))
            }, deviceWriter = { _, _ -> writes.incrementAndGet(); offline.set(true) },
                watchDevice = { null }) { true }.apply { start(); useDevice(true) {} }
        }
        try {
            await { !model.loading && model.events == listOf(event) }
            val lastChecked = edt { model.checkedAt }
            edt { model.edit(event, event.adjust(15)) { assertNull(it) } }
            await { !model.working && !model.loading && model.issue != null }
            edt {
                assertTrue(model.awaitingDeviceRead)
                assertEquals(lastChecked, model.checkedAt)
                assertEquals(event.title, model.events.single().title)
                assertFalse(model.events.single().editable)
                model.edit(null, Appointment(source.id, "Don't duplicate", now, now + 900000)) { assertNotNull(it) }
                assertFalse(model.working)
                offline.set(false)
                model.refresh()
            }
            await { !model.loading && !model.awaitingDeviceRead && model.events == listOf(confirmed) }
            assertEquals(1, writes.get())
        } finally { edt { model.close() } }
    }

    @Test fun withdrawingCalendarPermissionRemovesThePreviousSourceAndItsTimers() {
        val source = CalendarSource(SYSTEM + "private", "Private", 0, true)
        val now = System.currentTimeMillis()
        val event = Appointment(source.id, "Planning", now, now + 600000)
        val allowed = java.util.concurrent.atomic.AtomicBoolean(true)
        val model = edt {
            ScheduleModel(folder.root.toPath(), null, { _, _ ->
                if (!allowed.get()) throw SecurityException()
                DeviceData(listOf(source), listOf(event))
            }, watchDevice = { null }) { true }.apply { start(); useDevice(true) {} }
        }
        try {
            await { !model.loading && model.events == listOf(event) }
            allowed.set(false)
            edt { model.refresh() }
            await { !model.loading && model.issue != null }
            edt {
                assertTrue(model.events.isEmpty() && model.timerEvents.isEmpty() && model.deviceSources.isEmpty())
                allowed.set(true)
                model.refresh()
            }
            await { !model.loading && model.issue == null && model.events == listOf(event) }
        } finally { edt { model.close() } }
    }

    @Test fun onlyCurrentVisibleRemindersSurviveProviderFailureRecoveryRevocationAndHiding() {
        val now = System.currentTimeMillis()
        val source = CalendarSource(SYSTEM + "work", "Work", 0, false)
        val local = Appointment(LOCAL, "Local", now + 9 * MINUTE, now + 30 * MINUTE)
        val remote = local.copy(calendar = source.id, title = "Remote", editable = false)
        val path = folder.root.toPath()
        savePrivate(path.resolve("calendar.json"), com.google.gson.Gson().toJson(mapOf(
            "appointments" to listOf(local), "useDevice" to true)))
        val error = java.util.concurrent.atomic.AtomicReference<Exception?>()
        val model = ScheduleModel(path, null, { _, _ ->
            error.get()?.let { throw it }
            DeviceData(listOf(source), listOf(remote))
        }, watchDevice = { null }) { true }
        var options = ReminderSettings()
        var active = emptySet<String>()
        var deliveries = 0
        val reminders = DesktopReminders(model, DesktopState(), { deliveries++ }) { items, _, _ ->
            active = items.map { it.key }.toSet()
        }
        try {
            edt {
                model.onChange = {
                    reminders.invalidate()
                    reminders.update(options, System.currentTimeMillis(), false)
                }
                model.start()
            }
            await { !model.loading && remote in model.events }
            error.set(java.io.IOException())
            edt { model.refresh() }
            await { !model.loading && model.issue != null }
            edt {
                assertTrue("The agenda still has the stale row", remote in model.events)
                options = ReminderSettings(enabled = true)
                reminders.update(options, System.currentTimeMillis(), false)
                assertEquals(setOf(local.reminderKey()), active)
                error.set(null)
                model.refresh()
            }
            await { !model.loading && model.issue == null }
            edt {
                assertEquals(setOf(local.reminderKey(), remote.reminderKey()), active)
                error.set(SecurityException())
                model.refresh()
            }
            await { !model.loading && model.deviceSources.isEmpty() }
            edt {
                assertEquals(setOf(local.reminderKey()), active)
                model.showAll(false) {}
                assertTrue("Hide removes the alert on the same click", active.isEmpty())
            }
            await { !model.working && !model.loading }
            edt { error.set(null); model.showAll(true) {} }
            await { !model.working && !model.loading && model.events.size == 2 }
            edt {
                assertTrue(active.isEmpty())
                assertEquals(2, deliveries)
            }
        } finally { edt { model.close() } }
    }

    @Test fun unchangedDeviceNotificationKeepsThePendingReminderAndItsReceipt() =
        checkDeviceReminder(visibleAfter = true) { listOf(it.copy()) }

    @Test fun deviceNotificationRemovesTheReminderForADeletedOccurrence() =
        checkDeviceReminder(visibleAfter = false) { emptyList() }

    @Test fun deviceNotificationRemovesTheReminderAfterPermissionRevocation() =
        checkDeviceReminder(visibleAfter = false) { throw SecurityException() }

    @Test fun dirtyDeviceSnapshotCannotDeliverANewReminderBeforeReadBack() =
        checkDeviceReminder(visibleAfter = true, enabledAtStart = false) { listOf(it.copy()) }

    private fun checkDeviceReminder(
        visibleAfter: Boolean,
        enabledAtStart: Boolean = true,
        readBack: (Appointment) -> List<Appointment>,
    ) {
        val source = CalendarSource(SYSTEM + "work", "Work", 0, false)
        val now = System.currentTimeMillis()
        val remote = Appointment(source.id, "Review", now + 9 * MINUTE, now + 30 * MINUTE, editable = false)
        val key = remote.reminderKey()
        val reads = AtomicInteger()
        val release = CountDownLatch(1)
        var notify: (() -> Unit)? = null
        val model = ScheduleModel(folder.root.toPath(), null, { _, _ ->
            val rows = if (reads.incrementAndGet() == 1) listOf(remote) else {
                check(release.await(5, TimeUnit.SECONDS))
                readBack(remote)
            }
            DeviceData(listOf(source), rows)
        }, watchDevice = { listener -> notify = listener; AutoCloseable {} }) { true }
        val receipts = mutableListOf<Map<String, Long>>()
        val displays = mutableListOf<List<String>>()
        val reminders = DesktopReminders(model, DesktopState(), { receipts.add(it) }) { items, _, _ ->
            displays.add(items.map { it.key })
        }
        var options = ReminderSettings(enabled = enabledAtStart, leadMinutes = 10, sound = false)
        try {
            edt {
                model.onChange = {
                    reminders.invalidate()
                    reminders.update(options, System.currentTimeMillis(), false)
                }
                model.start()
                model.useDevice(true) {}
            }
            await { !model.working && !model.loading && remote in model.events }
            edt {
                assertEquals(if (enabledAtStart) key else null, reminders.singleKey)
                requireNotNull(notify).invoke()
                // The observer has invalidated the snapshot before Swing starts the deferred read.
                options = options.copy(enabled = true)
                reminders.update(options, System.currentTimeMillis(), false)
                if (!enabledAtStart) assertTrue(displays.isEmpty() && receipts.isEmpty())
            }
            await { model.loading && reads.get() == 2 }
            edt { if (!enabledAtStart) assertTrue(displays.isEmpty() && receipts.isEmpty()) }
            release.countDown()
            await { !model.loading }
            edt {
                assertEquals(2, reads.get())
                assertEquals(visibleAfter, remote in model.events)
                assertEquals(listOf(mapOf(key to remote.start)), receipts)
                assertEquals("Pending reminder after notification. Display history: $displays",
                    if (visibleAfter) key else null, reminders.singleKey)
                assertEquals(if (visibleAfter) listOf(listOf(key)) else listOf(listOf(key), emptyList()), displays)
            }
        } finally { release.countDown(); edt { model.close() } }
    }

    @Test fun aDueExternalReminderChecksForDeletionBeforeDelivery() {
        val source = CalendarSource(SYSTEM + "work", "Work", 0, false)
        val now = System.currentTimeMillis()
        val later = now + MINUTE
        val event = Appointment(source.id, "Canceled", later + 10 * MINUTE, later + 30 * MINUTE)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val model = ScheduleModel(folder.root.toPath(), null, { _, _ ->
            DeviceData(listOf(source), if (reads.incrementAndGet() == 1) listOf(event) else emptyList())
        }, watchDevice = { null }) { true }
        val options = ReminderSettings(enabled = true)
        var clock = now
        var alerts = 0
        val reminders = DesktopReminders(model, DesktopState(), {}) { _, _, _ -> alerts++ }
        try {
            edt {
                model.onChange = {
                    reminders.invalidate()
                    reminders.update(options, clock, true)
                }
                model.start()
                model.useDevice(true) {}
            }
            await { !model.working && !model.loading && event in model.events }
            edt {
                assertEquals(later, reminders.nextWake)
                clock = later
                reminders.update(options, clock, true)
                assertTrue(model.loading)
                assertEquals(0, alerts)
            }
            await { !model.loading && model.events.isEmpty() }
            edt {
                assertEquals(2, reads.get())
                assertEquals(0, alerts)
                assertEquals(Long.MAX_VALUE, reminders.nextWake)
            }
        } finally { edt { model.close() } }
    }

    @Test fun delayedDeviceSaveDiscardsOldReadAndRefreshesBeforeAcceptingAnotherWrite() {
        val path = folder.root.toPath()
        val source = CalendarSource(SYSTEM + "work", "Work · Google", 0, true)
        val now = System.currentTimeMillis()
        val original = Appointment(source.id, "Review", now, now + 600000, etag = "v1")
        val moved = original.adjust(15)
        val confirmed = moved.copy(etag = "v2")
        val external = confirmed.copy(title = "Other device", etag = "v3")
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val writes = java.util.concurrent.atomic.AtomicInteger()
        val startSave = java.util.concurrent.CountDownLatch(1)
        val finishSave = java.util.concurrent.CountDownLatch(1)
        val finishRead = java.util.concurrent.CountDownLatch(1)
        val saved = CompletableFuture<String?>()
        var notify: (() -> Unit)? = null
        val model = edt {
            ScheduleModel(path, null, { _, _ ->
                val row = when (reads.incrementAndGet()) {
                    1 -> original
                    2 -> {
                        // Simulate a provider returning the old snapshot even after cancellation.
                        try { finishRead.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) {}
                        original
                    }
                    3 -> {
                        check(finishRead.await(5, TimeUnit.SECONDS))
                        confirmed
                    }
                    else -> external
                }
                DeviceData(listOf(source), listOf(row))
            }, deviceWriter = { old, next ->
                check(!SwingUtilities.isEventDispatchThread() && old == original && next == moved)
                writes.incrementAndGet()
                startSave.countDown()
                check(finishSave.await(5, TimeUnit.SECONDS))
            }, watchDevice = { listener -> notify = listener; AutoCloseable {} }) { true }
                .apply { start(); useDevice(true) {} }
        }
        try {
            await { !model.loading && model.events == listOf(original) }
            edt { model.refresh() }
            await { reads.get() == 2 }
            edt { model.edit(original, moved) { saved.complete(it) } }
            assertTrue(startSave.await(3, TimeUnit.SECONDS))
            edt {
                assertTrue(model.working)
                model.edit(original, moved) { assertNotNull(it) }
            }
            finishSave.countDown()
            assertNull(saved.get(3, TimeUnit.SECONDS))
            await { reads.get() == 3 && model.awaitingDeviceRead }
            edt { model.edit(original, moved) { assertNotNull(it) } }
            finishRead.countDown()
            await { !model.loading && !model.awaitingDeviceRead && model.events == listOf(confirmed) }
            edt {
                model.edit(original, moved) { assertNotNull(it) }
                assertEquals(confirmed.start, model.timerEvents.single().start)
                requireNotNull(notify).invoke()
            }
            await { model.events == listOf(external) }
            assertEquals(1, writes.get())
            assertFalse(Files.readString(path.resolve("calendar.json")).contains("Review"))
        } finally { finishRead.countDown(); finishSave.countDown(); edt { model.close() } }
    }

    @Test fun localHistoryRejectsStaleAndHiddenChangesAndSurvivesDiskFailure() {
        val path = folder.root.toPath()
        val model = edt { ScheduleModel(path, null) { true }.apply { start() } }
        val original = Appointment(LOCAL, "Review", 1000000, 2000000)
        val changed = original.adjust(15)
        try {
            edt { model.edit(null, original) {} }
            await { !model.working }
            edt { model.edit(original, changed) {} }
            await { !model.working }
            edt {
                model.edit(original, original.adjust(30)) { assertNotNull(it) }
                model.edit(null, changed) { assertNotNull(it) }
                assertFalse(model.working)
                model.showAll(false) {}
            }
            await { !model.working }
            edt {
                assertFalse(model.canUndo)
                model.edit(null, original.duplicate()) { assertNotNull(it) }
                model.showAll(true) {}
            }
            await { !model.working }
            val storage = path.resolve("calendar.json")
            Files.delete(storage)
            Files.createDirectory(storage)
            val failure = CompletableFuture<String?>()
            edt { model.undo { failure.complete(it) } }
            assertNotNull(failure.get(5, TimeUnit.SECONDS))
            Files.delete(storage)
            edt {
                assertEquals(listOf(changed), model.events)
                model.undo {}
            }
            await { !model.working }
            edt {
                assertEquals(listOf(original), model.events)
                val reopened = ScheduleModel(path, null) { true }.apply { start() }
                try { assertEquals(model.events, reopened.events) } finally { reopened.close() }
            }
        } finally { edt { model.close() } }
    }

    @Test fun convertingAnAllDayDraftAndMovingThroughTheRepeatedHourKeepsTheLaterOffset() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val originalZone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York"))
        val model = ScheduleModel(folder.root.toPath(), null) { true }
        val host = edt { JFrame().apply { setSize(640, 480); isVisible = true } }
        fun editor() = host.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing && it.title == "New event" }
        try {
            val day = java.time.LocalDate.of(2026, 11, 1)
            val draft = Appointment(LOCAL, "Review", day.midnight(), day.plusDays(1).midnight(), allDay = true)
            SwingUtilities.invokeLater {
                model.start()
                EventEditor(host.rootPane, model, null, draft, true, {}).showDialog()
            }
            await { editor() != null }
            edt {
                val dialog = requireNotNull(editor())
                dialog.button("All day").doClick(0)
                val fields = dialog.descendants().filterIsInstance<JTextField>().toList()
                fields[2].text = "01:45"
                fields[4].text = "02:15"
                dialog.button("+15 min").doClick(0)
                assertEquals("01:00", fields[2].text)
                dialog.button("Save").doClick(0)
            }
            await { editor() == null && !model.working }
            val saved = edt { model.events.single() }
            assertEquals(java.time.Instant.parse("2026-11-01T06:00:00Z").toEpochMilli(), saved.start)
            assertEquals(java.time.Instant.parse("2026-11-01T07:30:00Z").toEpochMilli(), saved.end)
        } finally {
            java.util.TimeZone.setDefault(originalZone)
            edt { editor()?.dispose(); host.dispose(); model.close() }
        }
    }

    @Test fun agendaEditMovesTheChosenEventWithoutLeavingTheActiveTimer() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val now = System.currentTimeMillis()
        val at = (now / 900_000L + 3) * 900_000L
        val past = Appointment(LOCAL, "Review", at - 7_200_000L, at - 5_400_000L)
        val next = Appointment(LOCAL, "Review", at, at + 1_800_000L)
        savePrivate(store.directory.resolve("calendar.json"),
            com.google.gson.Gson().toJson(mapOf("appointments" to listOf(past, next))))
        val initial = DesktopState().start(dev.calendarquiet.core.TimerKind.FOCUS, now, 25, 15)
        store.save(initial)
        val model = DesktopModel(store)
        val window = edt { TimerWindow(model).apply { showWindow() } }
        fun editor() = window.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing && it.title == "Edit event" }
        try {
            val edit = edt { window.button("Edit") }
            SwingUtilities.invokeLater { edit.doClick(0) }
            await { editor() != null }
            edt {
                val dialog = requireNotNull(editor())
                dialog.button("+15 min").doClick(0)
                dialog.button("Save").doClick(0)
            }
            await { editor() == null && !model.schedule.working }
            assertEquals(listOf(past, next.copy(start = next.start + 900_000L, end = next.end + 900_000L)),
                edt { model.schedule.events })
            assertEquals(initial.timers.active, store.load().timers.active)
            assertTrue(edt { window.button("Pause").isShowing })
        } finally { edt { editor()?.dispose(); window.dispose() } }
    }

    @Test fun todayOpensAnEventDraftAndMovesBothTimesBeforeSaving() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val window = edt { TimerWindow(store, store.load()).apply { showWindow() } }
        fun editor() = window.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing && it.title == "New event" }
        try {
            val add = edt { window.button("+ Event") }
            SwingUtilities.invokeLater { add.doClick(0) }
            await { editor() != null }
            edt {
                val dialog = requireNotNull(editor())
                val fields = dialog.descendants().filterIsInstance<JTextField>().toList()
                fields[1].text = "2026-12-20"
                fields[2].text = "23:45"
                fields[3].text = "2026-12-21"
                fields[4].text = "00:15"
                dialog.button("+15 min").doClick(0)
                assertEquals(listOf("2026-12-21", "00:00", "2026-12-21", "00:30"), fields.drop(1).map { it.text })
                dialog.button("Cancel").doClick(0)
            }
            assertFalse(Files.exists(store.directory.resolve("calendar.json")))
        } finally { edt { editor()?.dispose(); window.dispose() } }
    }

    @Test fun createEventHideCalendarAndReopenPreservesTimerAndEvent() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val window = edt { TimerWindow(store, store.load()).apply { showWindow() } }
        fun editor() = window.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing && it.title == "New event" }
        try {
            edt { window.button("Start focus").doClick(0) }
            await { window.rootPane.defaultButton.isEnabled }
            val deadline = requireNotNull(store.load().timers.active).endsAt
            edt {
                window.button("Open calendar").doClick(0)
                window.button("Day").doClick(0)
                window.button("Week").doClick(0)
                val add = window.button("+ Event")
                SwingUtilities.invokeLater { add.doClick(0) }
            }
            await { editor() != null }
            edt {
                val dialog = requireNotNull(editor())
                val title = dialog.descendants().filterIsInstance<JTextField>().first()
                dialog.button("Save").doClick(0)
                assertTrue(dialog.isShowing)
                title.text = "Review جلسه"
                dialog.button("Save").doClick(0)
            }
            await { editor() == null }
            assertTrue(edt { window.descendants().filterIsInstance<JLabel>().any { it.text == "Saved locally" } })
            edt { window.button("On this device").doClick(0) }
            await { window.button("On this device").run { !isSelected && isEnabled } }
            edt { window.descendants().filterIsInstance<JButton>().first { it.text.startsWith("‹  Timer") }.doClick(0) }
            assertEquals(deadline, store.load().timers.active?.endsAt)
            edt { window.button("Reset").doClick(0) }
            await { window.rootPane.defaultButton.isEnabled }
            assertNull(store.load().timers.active)
        } finally { edt { window.dispose() } }
        val model = edt { ScheduleModel(store.directory, null) { true }.apply { start() } }
        try {
            edt {
                assertTrue(model.events.isEmpty())
                model.toggle(model.sources.single()) {}
            }
            await { !model.working }
            val saved = edt { model.events.single() }
            assertEquals("Review جلسه", saved.title)
            edt { model.edit(saved, saved.copy(title = "Updated")) {} }
            await { !model.working }
            edt {
                assertEquals("Updated", model.events.single().title)
                model.edit(model.events.single(), null) {}
            }
            await { !model.working }
            edt { assertTrue(model.events.isEmpty()) }
        } finally { edt { model.close() } }
    }

    @Test fun deviceCalendarsRequireOptInAndDoNotPersistEventDetails() {
        val path = folder.root.toPath()
        val now = System.currentTimeMillis()
        val source = CalendarSource(SYSTEM + "work", "Work", 0, false)
        val event = Appointment(source.id, "Private meeting", now, now + 600000, editable = false)
        val model = edt {
            ScheduleModel(path, null, { _, hidden ->
                DeviceData(listOf(source), if ("work" in hidden) emptyList() else listOf(event))
            }) { true }.apply { start() }
        }
        try {
            edt {
                assertFalse(model.usingDevice)
                assertTrue(model.events.isEmpty())
                model.useDevice(true) {}
            }
            await { !model.working && !model.loading && model.events.size == 1 }
            edt {
                assertEquals(event.title, model.timerEvents.single().title)
                model.edit(event, null) { assertEquals("This event is read-only.", it) }
                model.toggle(source) {}
            }
            await { !model.working && !model.loading && model.events.isEmpty() }
            edt { model.useDevice(false) {} }
            await { !model.working && !model.usingDevice }
            edt { assertEquals(listOf(LOCAL), model.sources.map { it.id }) }
            assertFalse(Files.readString(path.resolve("calendar.json")).contains(event.title))
        } finally { edt { model.close() } }
    }

    @Test fun commandSearchOpensTheMatchedEditorAndCancelKeepsCalendarEmpty() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val window = edt { TimerWindow(store, store.load()).apply { showWindow() } }
        fun dialog(title: String) = window.ownedWindows.filterIsInstance<JDialog>()
            .firstOrNull { it.isShowing && it.title == title }
        try {
            edt {
                window.button("Open calendar").doClick(0)
                SwingUtilities.invokeLater { window.button("Shortcuts").doClick(0) }
            }
            await { dialog("Calendar commands") != null }
            edt {
                val commands = requireNotNull(dialog("Calendar commands"))
                val input = commands.descendants().filterIsInstance<JTextField>().single()
                input.text = "Create event"
                assertEquals(1, commands.descendants().filterIsInstance<JList<*>>().single().model.size)
                input.postActionEvent()
            }
            await { dialog("New event") != null }
            edt { requireNotNull(dialog("New event")).button("Cancel").doClick(0) }
            assertFalse(Files.exists(store.directory.resolve("calendar.json")))
        } finally { edt { window.dispose() } }
    }

    @Test fun eventSearchFiltersVisibleTitlesAndSourcesAndOpensReadOnlyDetails() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val source = CalendarSource(SYSTEM + "lab", "Design group", 0x684687, false)
        val start = java.time.LocalDate.now().midnight() + 10 * 3600000L
        val event = Appointment(source.id, "طرح Review", start, start + 3600000, editable = false)
        val model = edt {
            ScheduleModel(folder.root.toPath(), null, { _, _ -> DeviceData(listOf(source), listOf(event)) }) { true }
        }
        val window = edt {
            val panel = CalendarPanel(model, {}, { true }, {})
            JFrame().apply {
                contentPane = panel
                setSize(1100, 750)
                isVisible = true
                model.onChange = panel::update
                model.start()
                panel.open()
                model.useDevice(true) {}
            }
        }
        fun dialog(title: String) = window.ownedWindows.filterIsInstance<JDialog>()
            .firstOrNull { it.isShowing && it.title == title }
        try {
            await { !model.loading && !model.working && event in model.events }
            edt { SwingUtilities.invokeLater { window.button("Event list").doClick(0) } }
            await { dialog("Events") != null }
            edt {
                val search = requireNotNull(dialog("Events"))
                val input = search.descendants().filterIsInstance<JTextField>().single()
                val results = search.descendants().filterIsInstance<JList<*>>().single()
                input.text = "absent"
                assertEquals(0, results.model.size)
                input.postActionEvent()
                assertTrue(search.isShowing)
                input.text = "DESIGN"
                assertEquals(1, results.model.size)
                input.text = "طرح rev"
                assertEquals(1, results.model.size)
                input.postActionEvent()
            }
            await { dialog("Event details") != null }
            edt { requireNotNull(dialog("Event details")).button("Close").doClick(0) }
        } finally { edt { window.dispose(); model.close() } }
    }

    @Test fun visibleSelectionRefreshesWhenAnUnchangedDeviceReadExpiresBetweenWindowChecks() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val source = CalendarSource(SYSTEM + "work", "Work", 0x287AC9, false)
        val now = System.currentTimeMillis()
        val item = Appointment(source.id, "Review", now - MINUTE, now + 90 * MINUTE, editable = false)
        val reads = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val retry = CountDownLatch(1)
        var notify: (() -> Unit)? = null
        val model = ScheduleModel(folder.root.toPath(), null, { _, _ ->
            check(!SwingUtilities.isEventDispatchThread())
            when (reads.incrementAndGet()) {
                1, 2 -> Unit
                3 -> { started.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
                4 -> throw java.io.IOException("Offline")
                else -> retry.countDown()
            }
            DeviceData(listOf(source), listOf(item.copy()))
        }, watchDevice = { listener -> notify = listener; AutoCloseable {} }) { true }
        val panel = edt { CalendarPanel(model, {}, { true }, {}) { fail("Expired focus was submitted") } }
        val window = edt {
            JFrame().apply {
                contentPane = panel
                fit(1180, 780, 790, 560)
                isVisible = true
                model.onChange = panel::update
                model.start()
                panel.open()
                model.useDevice(true) {}
            }
        }
        val grid = edt { panel.descendants().filterIsInstance<Timeline>().single() }
        val actions = edt { panel.descendants().filterIsInstance<CalendarActions>().single() }
        fun ready() = actions.descendants().filterIsInstance<JButton>().any {
            it.isShowing && it.isEnabled && it.text.startsWith("Start focus")
        }
        val idle = DesktopState()
        fun offer() = requireNotNull(model.focusFor(requireNotNull(grid.selected), idle.timers, System.currentTimeMillis()))
        try {
            await { !model.loading && item in model.events }
            edt { panel.reveal(item) }
            await { grid.selected == item && ready() }
            val first = edt { offer() }
            // A notification shifts the one-minute read lifetime away from the 15-second window check.
            repeat(3) { requireNotNull(notify).invoke() }
            await { reads.get() >= 2 && !model.loading && ready() }
            val expiry = edt {
                val request = offer()
                assertNotSame(first.item, request.item)
                assertSame(model.events.single(), grid.selected)
                val at = request.nextUpdate()
                model.refreshVisible(at - 9_000, returning = false)
                actions.update(at - 1)
                assertTrue(ready() && model.canCopy(source.id))
                assertFalse(model.loading)
                assertEquals(2, reads.get())
                // Run the same update as the offer's one-shot Swing timer, before the next window check.
                actions.update(at)
                assertFalse(ready())
                actions.focusSelection()
                assertSame(idle, request.start(idle, at))
                at
            }
            assertTrue("The selected offer expired with no refresh in progress after two unchanged reads",
                started.await(2, TimeUnit.SECONDS))
            edt {
                repeat(3) { actions.update(expiry) }
                assertTrue(model.loading)
                assertFalse(ready() || model.canCopy(source.id))
                assertEquals(item, grid.selected)
                assertEquals(3, reads.get())
            }
            release.countDown()
            await { !model.loading && ready() && model.canCopy(source.id) }
            edt {
                assertSame(model.events.single(), grid.selected)
                assertEquals(3, reads.get())
                actions.update(offer().nextUpdate())
            }
            await { !model.loading && model.issue != null }
            edt {
                repeat(3) { actions.update() }
                assertFalse(ready() || model.canCopy(source.id))
                assertEquals(4, reads.get())
            }
            assertFalse("A failed read started a retry loop", retry.await(500, TimeUnit.MILLISECONDS))
        } finally { release.countDown(); edt { window.dispose(); model.close() } }
    }

    @Test fun returningUpdatesDeviceEventsWithoutMovingTheRunningDeadline() {
        val path = folder.root.toPath()
        val now = System.currentTimeMillis()
        val source = CalendarSource(SYSTEM + "work", "Work", 0, false)
        val meeting = Appointment(source.id, "Review", now, now + 600_000, editable = false)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val model = edt {
            ScheduleModel(path, null, { _, _ ->
                val event = if (calls.incrementAndGet() == 1) meeting else meeting.copy(end = meeting.end + 600_000)
                DeviceData(listOf(source), listOf(event))
            }) { true }.apply { start(); useDevice(true) {} }
        }
        try {
            await { !model.working && !model.loading && model.timerEvents.isNotEmpty() }
            val timer = edt {
                val event = model.timerEvents.single()
                val current = System.currentTimeMillis()
                model.refreshVisible(current, returning = false)
                assertFalse(model.loading)
                model.refreshVisible(current, returning = true)
                assertTrue("An immediate return must reload device events", model.loading)
                DesktopState().until(dev.calendarquiet.core.TimerKind.EVENT, event.title, event.end, now)
            }
            await { !model.loading }
            assertEquals(2, calls.get())
            assertEquals(meeting.end + 600_000, edt { model.timerEvents.single().end })
            assertEquals(meeting.end, timer.tick(now + 30_000).timers.active?.endsAt)
        } finally { edt { model.close() } }
    }

    @Test fun quickReturnDuringAReadRechecksOnceAndRemovesDeletedEvents() {
        val path = folder.root.toPath()
        val source = CalendarSource(SYSTEM + "work", "Work", 0, false)
        val now = System.currentTimeMillis()
        val meeting = Appointment(source.id, "Review", now, now + 600_000, editable = false)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val release = java.util.concurrent.CountDownLatch(1)
        val model = edt {
            ScheduleModel(path, null, { _, _ ->
                when (calls.incrementAndGet()) {
                    1 -> DeviceData(listOf(source), listOf(meeting))
                    2 -> {
                        check(release.await(4, TimeUnit.SECONDS))
                        DeviceData(listOf(source), listOf(meeting))
                    }
                    else -> DeviceData(listOf(source), emptyList())
                }
            }) { true }.apply { start(); useDevice(true) {} }
        }
        try {
            await { !model.loading && model.events.isNotEmpty() }
            edt { model.refresh() }
            await { calls.get() == 2 }
            edt { repeat(3) { model.refreshVisible(System.currentTimeMillis(), returning = true) } }
            release.countDown()
            await { !model.loading }
            edt {
                assertEquals(3, calls.get())
                assertTrue(model.events.isEmpty())
                assertTrue(model.timerEvents.isEmpty())
            }
        } finally { release.countDown(); edt { model.close() } }
    }

    @Test fun deviceNotificationsRefreshOnceAndKeepHiddenCalendarsOutOfBothViews() {
        val path = folder.root.toPath()
        val sources = listOf("Work", "Home").map { CalendarSource(SYSTEM + it, it, 1, false) }
        val now = System.currentTimeMillis()
        val reads = java.util.concurrent.atomic.AtomicInteger()
        var notify: (() -> Unit)? = null
        var stops = 0
        val model = edt {
            ScheduleModel(path, null, { _, _ ->
                val version = reads.incrementAndGet()
                DeviceData(sources, sources.map {
                    Appointment(it.id, it.name + version, now, now + 600_000, editable = false)
                })
            }, watchDevice = { listener ->
                notify = listener
                AutoCloseable { stops++ }
            }) { true }.apply { start() }
        }
        try {
            edt {
                assertNull(notify)
                model.useDevice(true) {}
            }
            await { notify != null && !model.loading }
            edt { model.toggle(sources.first()) {} }
            await { !model.working && !model.loading }
            edt {
                assertEquals(2, reads.get())
                repeat(3) { requireNotNull(notify).invoke() }
            }
            await { reads.get() >= 3 && !model.loading }
            edt {
                assertEquals(listOf("Home3"), model.events.map { it.title })
                assertEquals(listOf("Home3"), model.timerEvents.map { it.title })
                model.useDevice(false) {}
            }
            await { !model.working && !model.usingDevice }
            edt {
                assertEquals(1, stops)
                assertTrue(model.events.isEmpty())
                assertNull(model.checkedAt)
            }
        } finally { edt { model.close() } }
    }

    @Test fun hidingSeveralCalendarsImmediatelyFiltersBothViewsAndSurvivesRestart() {
        val path = folder.root.toPath()
        val sources = listOf("Work", "Home", "Personal").map { CalendarSource(SYSTEM + it, it, 1, false) }
        val now = System.currentTimeMillis()
        val events = sources.map { Appointment(it.id, it.name, now, now + 60_000, editable = false) }
        fun open() = edt {
            // An in-flight provider can still return a hidden calendar.
            ScheduleModel(path, null, { _, _ -> DeviceData(sources, events) }) { true }.apply { start() }
        }
        val model = open()
        try {
            edt { model.useDevice(true) {} }
            await { !model.loading && model.events.size == 3 }
            edt {
                model.toggle(sources[0]) { assertNull(it) }
                model.toggle(sources[1]) { assertNull(it) }
                assertEquals(listOf("Personal"), model.events.map { it.title })
                assertEquals(listOf("Personal"), model.timerEvents.map { it.title })
            }
            await { !model.working && !model.loading }
            edt { assertEquals(listOf("Personal"), model.events.map { it.title }) }
        } finally { edt { model.close() } }
        val reopened = open()
        try {
            await { !reopened.loading }
            edt { assertEquals(listOf("Personal"), reopened.events.map { it.title }) }
        } finally { edt { reopened.close() } }
    }

    @Test fun sidebarSupportsRapidClicksAndChoosingJustOneCalendar() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val sources = listOf("Work", "Home").map { CalendarSource(SYSTEM + it, it, 1, false) }
        val model = edt {
            ScheduleModel(folder.root.toPath(), null, { _, _ -> DeviceData(sources, emptyList()) }) { true }
        }
        val window = edt {
            val panel = CalendarPanel(model, {}, { true }, {})
            JFrame().apply {
                contentPane = panel
                setSize(1100, 750)
                isVisible = true
                model.onChange = panel::update
                model.start()
                panel.open()
                model.useDevice(true) {}
            }
        }
        try {
            await { !model.loading && model.deviceSources.size == 2 }
            edt {
                val work = window.button("Work")
                work.doClick(0)
                window.button("Home").doClick(0)
                assertFalse(work.isSelected)
                assertFalse(window.button("Home").isSelected)
                window.button("All").doClick(0)
                assertTrue(work.isSelected)
                window.button("None").doClick(0)
                assertFalse(work.isSelected)
                work.doClick(0)
            }
            await { !model.working && !model.loading }
            edt {
                assertEquals(listOf("Work"), model.sources.filter(model::visible).map { it.name })
                assertTrue(window.button("Work").isSelected)
                assertTrue(window.descendants().filterIsInstance<JLabel>().any { it.text == "1 of 3" })
            }
        } finally { edt { model.close(); window.dispose() } }
    }

    @Test fun usageIsReadOnlyAfterOptInAndRefreshesWithDateAndActivation() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val days = java.util.concurrent.CopyOnWriteArrayList<java.time.LocalDate>()
        val parent = edt { JFrame().apply { isVisible = true } }
        fun dialog() = parent.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing }
        try {
            SwingUtilities.invokeLater {
                showHistory(parent, SystemHistory(macVersion = null, read = { date ->
                    days.add(date)
                    listOf(UsageItem("session", "Activity", 60_000L))
                })) { emptyList() }
            }
            await { dialog() != null }
            val history = edt { requireNotNull(dialog()) }
            val read = edt { history.button("Read screen time") }
            assertTrue(days.isEmpty())
            edt { read.doClick(0) }
            await { read.isEnabled }
            assertEquals(listOf(java.time.LocalDate.now()), days)
            edt { history.descendants().filterIsInstance<JComboBox<*>>().single().selectedIndex = 1 }
            await { read.isEnabled }
            edt {
                val event = java.awt.event.WindowEvent(history, java.awt.event.WindowEvent.WINDOW_ACTIVATED)
                history.windowListeners.forEach { it.windowActivated(event) }
            }
            await { read.isEnabled }
            assertEquals(3, days.size)
            assertEquals(days[0].minusDays(1), days[1])
            assertEquals(days[1], days[2])
        } finally { edt { dialog()?.dispose(); parent.dispose() } }
    }

    @Test fun cachedOfferSurvivesRestartAndOptOutClearsIt() {
        val path = folder.root.toPath()
        fun open() = Updates(path, java.util.concurrent.ForkJoinPool.commonPool()) {}
        val updates = open()
        assertFalse(updates.checks.enabled)
        assertEquals("0.9.12", updates.version)
        edt { updates.setEnabled(true) }.get(2, TimeUnit.SECONDS)
        assertTrue(open().checks.enabled)
        for (patch in 0..12) {
            Files.writeString(path.resolve("updates.json"),
                """{"updates":"true","releaseTag":"v0.9.$patch","releaseVersion":"0.9.$patch"}""")
            assertNull(open().offer)
        }
        Files.writeString(path.resolve("updates.json"), """{"updates":"true","releaseTag":"v99.0.0","releaseVersion":"99.0.0"}""")
        val restored = open()
        assertEquals("99.0.0", restored.offer?.version)
        edt { restored.setEnabled(false) }.get(2, TimeUnit.SECONDS)
        assertFalse(open().checks.enabled)
        assertNull(restored.offer)
    }

    @Test fun queuedUpdateOptOutDoesNotBlockSwingOrReportSuccessBeforeDeletion() {
        val path = folder.root.toPath()
        val file = path.resolve("updates.json")
        Files.writeString(file, """{"updates":"true"}""")
        val queue = java.util.concurrent.LinkedBlockingQueue<Runnable>()
        val updates = Updates(path, { queue.add(it) }) {}
        val done = edt { updates.setEnabled(false) }
        assertTrue(edt { updates.saving && updates.checks.enabled })
        assertTrue(Files.exists(file))
        assertFalse(done.isDone)
        queue.remove().run()
        done.get(2, TimeUnit.SECONDS)
        assertFalse(edt { updates.saving || updates.checks.enabled })
        assertFalse(Files.exists(file))
    }

    @Test fun openingExternalSettingsCannotHoldTheEventThreadOrStartTwice() {
        val started = CompletableFuture<Boolean>()
        val unblock = CompletableFuture<Unit>()
        val button = edt {
            externalButton("Open", "Error") {
                started.complete(SwingUtilities.isEventDispatchThread())
                unblock.get(3, TimeUnit.SECONDS)
            }.apply { doClick(0) }
        }
        try {
            assertFalse(started.get(2, TimeUnit.SECONDS))
            assertFalse(edt { button.isEnabled })
        } finally { unblock.complete(Unit) }
        await { button.isEnabled }
    }

    @Test fun releaseBadgeWaitsForIdleAndSettingsCanDisableChecks() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val now = System.currentTimeMillis()
        Files.writeString(store.directory.resolve("updates.json"),
            """{"updates":"true","checkedAt":"$now","releaseTag":"v99.0.0","releaseVersion":"99.0.0"}""")
        val window = edt { TimerWindow(store, store.load()).apply { showWindow() } }
        fun settings() = window.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing && it.title == "Settings" }
        try {
            edt { window.button("Start focus").doClick(0) }
            await { window.rootPane.defaultButton.isEnabled }
            edt {
                assertTrue(window.button("Settings").isShowing)
                window.button("Reset").doClick(0)
            }
            await { window.rootPane.defaultButton.isEnabled }
            SwingUtilities.invokeLater { window.button("Settings • Update").doClick(0) }
            await { settings() != null }
            edt {
                val dialog = requireNotNull(settings())
                assertTrue(dialog.button("View 99.0.0 on GitHub").isShowing)
                dialog.button("Check GitHub daily while open").doClick(0)
                dialog.button("OK").doClick(0)
            }
            await { settings() == null && !Files.exists(store.directory.resolve("updates.json")) }
            assertTrue(edt { window.button("Settings").isShowing })
        } finally { edt { settings()?.dispose(); window.dispose() } }
    }

    @Test fun appearanceSwitchIsLocalInstantAndSurvivesAReopen() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val window = edt { TimerWindow(store, store.load()).apply { showWindow() } }
        fun settings() = window.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing && it.title == "Settings" }
        try {
            for (dark in listOf(true, false)) {
                SwingUtilities.invokeLater { window.button("Settings").doClick(0) }
                await { settings() != null }
                edt {
                    val dialog = requireNotNull(settings())
                    dialog.button("Dark appearance").doClick(0)
                    dialog.button("OK").doClick(0)
                }
                await { settings() == null && window.rootPane.defaultButton.isEnabled }
                val color = if (dark) 0x1B2130 else 0xFFFFFF
                assertEquals(color, edt { window.contentPane.background.rgb and 0xffffff })
                assertEquals(dark, store.load().dark)
                for (foreground in listOf(ink, muted, accent, warning, danger, Tone.BREAK.color)) {
                    for (background in listOf(surface, paper))
                        assertTrue("Insufficient contrast: $foreground and $background", foreground.contrast(background) >= 4.5)
                }
                for (rgb in listOf(0, 0xFFFFFF, 0xFDF8E0, 0x161116, 0x6569C1, 0xFAE0E2))
                    assertTrue(sourceColor(rgb).contrast(paper) >= 3.5)
                assertEquals(dark.toString(), java.util.Properties().apply {
                    Files.newInputStream(store.directory.resolve("timer.properties")).use { load(it) }
                }.getProperty("dark"))
                assertNull(store.load().timers.replica)
            }
        } finally { edt { settings()?.dispose(); window.dispose() } }
    }

    @Test fun brokenFileCannotReplaceActiveSource() {
        val file = folder.newFile("wrong.ics").toPath()
        Files.writeString(file, "bad file")
        val problem = CompletableFuture<String?>()
        val model = edt { ScheduleModel(folder.root.toPath(), "old.ics") { fail("Unexpected replace"); false } }
        try {
            edt { model.link(file.toString()) { problem.complete(it) } }
            assertTrue(problem.get(5, TimeUnit.SECONDS)?.contains(".ics") == true)
            edt { assertEquals("old.ics", model.sources.last().name) }
        } finally { edt { model.close() } }
    }
}
