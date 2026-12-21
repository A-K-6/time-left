package dev.calendarquiet.desktop

import com.formdev.flatlaf.fonts.inter.FlatInterFont
import com.google.gson.Gson
import dev.calendarquiet.core.MINUTE
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Component
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.Robot
import java.awt.event.InputEvent.BUTTON1_DOWN_MASK
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import java.time.LocalDate
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.swing.*

class EventReminderPopupTest {
    @get:Rule val folder = TemporaryFolder()

    private val start = LocalDate.of(2026, 12, 21).midnight() + 10 * 60 * MINUTE
    private val first = EventReminderItem("series/1", "<html>جلسه " + "planning ".repeat(30), start, start + 30 * MINUTE)
    private val second = EventReminderItem("other/1", "Design review", start, start + 15 * MINUTE)

    private fun Container.children(): Sequence<Component> = sequence {
        for (c in components) {
            yield(c)
            if (c is Container) yieldAll(c.children())
        }
    }

    private fun JFrame.action(name: String) = layeredPane.children().filterIsInstance<JButton>()
        .single { it.isShowing && it.accessibleContext.accessibleName == name }

    private fun JFrame.labels() = layeredPane.children().filterIsInstance<JLabel>().filter { it.isShowing }

    private fun JFrame.assertRedacted() {
        for (c in children().filterIsInstance<JComponent>()) {
            val fields = listOf((c as? JLabel)?.text, (c as? AbstractButton)?.text, c.toolTipText,
                c.accessibleContext?.accessibleName, c.accessibleContext?.accessibleDescription)
            assertFalse("Private calendar data in ${c.javaClass.simpleName}", fields.filterNotNull().any {
                "planning" in it || second.title in it || first.key in it || second.key in it
            })
        }
    }

    @Test fun overlappingRemindersAreIndividuallyActionableInBothThemes() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        SwingUtilities.invokeAndWait {
            FlatInterFont.installBasic()
            FlatInterFont.installSemiBold()
            for (dark in listOf(false, true)) {
                installAppearance(dark)
                val frame = JFrame("Time Left")
                try {
                    frame.setSize(ui(480), ui(480))
                    frame.isVisible = true
                    val done = mutableListOf<String>()
                    val opened = mutableListOf<String>()
                    val popup = EventReminderPopup(frame, { done += it }, { opened += it }) {
                        fail("The foreground card must not also send a system notification")
                    }
                    fun show(vararg items: EventReminderItem) {
                        popup.update(items.toList(), inApp = true, showTitles = true, sound = false)
                        frame.validate()
                    }
                    show(first, second)
                    val title = frame.labels().single { it.text == first.title }
                    assertNull("Calendar text must stay literal", title.getClientProperty("html"))
                    assertTrue(frame.labels().any { time(start) in it.text && time(first.end) in it.text })
                    assertFalse(frame.ownedWindows.any { it.isShowing })
                    for (name in listOf("Open calendar", "Done")) {
                        val action = frame.action(name)
                        assertTrue(name, action.isFocusable && action.isEnabled)
                        val detail = "$name ${action.visibleRect} of ${action.bounds}, needs ${action.preferredSize}"
                        assertTrue(detail, action.width >= action.preferredSize.width && action.visibleRect.width == action.width)
                        assertTrue(detail, action.visibleRect.height >= ui(if (name == "Done") 48 else 32))
                        assertTrue(name, action.foreground.contrast(action.background) >= 4.5)
                    }
                    frame.action("Next reminder").doClick(0)
                    show(second, first) // Reordering on refresh must preserve the selected occurrence.
                    assertTrue(frame.labels().any { it.text == second.title })
                    frame.action("Open calendar").doClick(0)
                    assertEquals(listOf(second.key), opened)
                    assertTrue(done.isEmpty())
                    frame.action("Done").doClick(0)
                    assertEquals(listOf(second.key), done)
                    show(first)
                    assertTrue(frame.labels().any { it.text == first.title })
                    frame.action("Done").doClick(0)
                    assertEquals(listOf(second.key, first.key), done)
                    show()
                    assertFalse(frame.labels().any { it.text == first.title })
                    assertFalse(frame.children().filterIsInstance<JButton>().any { it.isShowing && it.text == "Done" })

                    // The event expires while the user is pressing Done. The release belongs to the old card.
                    show(first, second)
                    val pressed = frame.action("Done").model
                    pressed.isArmed = true
                    pressed.isPressed = true
                    show(second)
                    pressed.isPressed = false
                    assertEquals("Dismissed a replacement occurrence", listOf(second.key, first.key), done)
                } finally {
                    frame.dispose()
                    installAppearance(false)
                }
            }
        }
    }

    @Test fun resizingKeepsTheClockAndTimerActionClearWithoutANewReminder() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val robot = if (System.getenv("TIME_LEFT_GESTURE_TESTS") == "1") Robot() else null
        fun step(action: () -> Unit) {
            SwingUtilities.invokeAndWait(action)
            robot?.waitForIdle()
        }
        val start = (System.currentTimeMillis() / MINUTE + 5) * MINUTE
        val events = listOf(Appointment(LOCAL, "Design review", start, start + 30 * MINUTE),
            Appointment(LOCAL, "Team check-in", start, start + 15 * MINUTE))
        val items = events.map { EventReminderItem(it.id, it.title, it.start, it.end) }
        val store = StateStore(folder.root.toPath())
        savePrivate(store.directory.resolve("calendar.json"), Gson().toJson(mapOf("appointments" to events)))
        for (dark in listOf(false, true)) {
            lateinit var frame: TimerWindow
            step {
                FlatInterFont.installBasic()
                FlatInterFont.installSemiBold()
                installAppearance(dark)
                frame = TimerWindow(store, DesktopState(dark = dark, sound = false)).apply { showWindow() }
            }
            try {
                step {
                    val popup = EventReminderPopup(frame, {}, {}) { fail("Unexpected OS cue") }
                    popup.update(items, inApp = true, showTitles = true, sound = false)
                }
                for ((width, height) in listOf(480 to 480, 780 to 560, 1024 to 740)) {
                    step {
                        frame.setSize(ui(width), ui(height))
                        frame.validate()
                    }
                    step {
                        frame.validate()
                        val pane = frame.layeredPane
                        val card = pane.getComponentsInLayer(JLayeredPane.PALETTE_LAYER).single()
                        val timer = frame.rootPane.defaultButton
                        val digits = frame.labels().single { it.text == "25:00" }
                        assertTrue("Card outside ${pane.size}", pane.visibleRect.contains(card.bounds))
                        for (control in listOf(timer, digits)) {
                            val area = SwingUtilities.convertRectangle(control.parent, control.bounds, pane)
                            assertTrue("Control $area outside ${pane.size}", pane.visibleRect.contains(area))
                            assertFalse("Control $area covered by ${card.bounds}", area.intersects(card.bounds))
                        }
                        System.getenv("TIME_LEFT_GESTURE_EVIDENCE")?.let { output ->
                            val image = BufferedImage(pane.width, pane.height, BufferedImage.TYPE_INT_RGB)
                            val graphics = image.createGraphics()
                            try { pane.printAll(graphics) } finally { graphics.dispose() }
                            val theme = if (dark) "dark" else "light"
                            ImageIO.write(image, "png", File(output, "reminder-$theme-$width.png"))
                        }
                    }
                }
            } finally { step { frame.dispose(); installAppearance(false) } }
        }
    }

    @Test fun modalSettingsPreviewIsActionableAndCleansUpWithoutOfferingNavigation() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        SwingUtilities.invokeAndWait {
            installAppearance(false)
            val settings = JDialog(null as JFrame?, "Settings", true)
            val save = button("Save") { fail("Preview changed settings") }
            settings.add(save, java.awt.BorderLayout.SOUTH)
            settings.rootPane.defaultButton = save
            settings.setSize(ui(440), ui(520))
            val check = FutureTask {
                try {
                    val pane = settings.layeredPane
                    val original = pane.componentListeners.toSet()
                    val done = mutableListOf<String>()
                    lateinit var popup: EventReminderPopup
                    popup = EventReminderPopup(settings, { key ->
                        done += key
                        popup.update(emptyList(), inApp = true, showTitles = true, sound = false)
                    }, onOpenCalendar = null) { fail("Settings preview must stay in the dialog") }
                    repeat(2) {
                        popup.update(listOf(second), inApp = true, showTitles = true, sound = false)
                        settings.validate()
                        val actions = pane.children().filterIsInstance<JButton>().filter { it.isShowing }.toList()
                        assertFalse(actions.any { it.text == "Open calendar" })
                        val dismiss = actions.single { it.text == "Done" }
                        assertTrue(dismiss.isEnabled && dismiss.visibleRect.height >= ui(48))
                        dismiss.doClick(0)
                        assertFalse(dismiss.isShowing)
                        assertSame(save, settings.rootPane.defaultButton)
                        assertEquals(original, pane.componentListeners.toSet())
                    }
                    assertEquals(listOf(second.key, second.key), done)
                } finally { settings.dispose() }
            }
            SwingUtilities.invokeLater(check)
            settings.isVisible = true
            check.get(3, TimeUnit.SECONDS)
        }
    }

    @Test fun hiddenBatchGetsOneGenericCueAndReturnsWithoutReplayingOrLeakingTitles() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        SwingUtilities.invokeAndWait {
            val frame = JFrame("Time Left")
            try {
                frame.setSize(ui(520), ui(560))
                frame.addNotify()
                val cues = mutableListOf<Boolean>()
                val popup = EventReminderPopup(frame, {}, {}) { cues += it }
                val batch = listOf(first, second)
                repeat(2) { popup.update(batch, inApp = false, showTitles = true, sound = false) }
                assertEquals(listOf(false), cues)
                assertFalse(frame.isVisible)
                assertFalse(frame.ownedWindows.any { it.isShowing })
                frame.assertRedacted()
                frame.isVisible = true
                popup.update(batch, inApp = true, showTitles = true, sound = true)
                assertTrue(frame.labels().any { it.text == first.title })
                popup.update(batch, inApp = true, showTitles = false, sound = true)
                assertTrue(frame.action("Done").isEnabled)
                frame.assertRedacted()
                popup.update(batch, inApp = true, showTitles = true, sound = true)
                popup.update(batch, inApp = false, showTitles = true, sound = true)
                frame.assertRedacted()
                assertFalse(frame.children().filterIsInstance<JButton>().any { it.isShowing && it.text == "Done" })
                assertEquals(listOf(false), cues)
                val next = first.copy(key = "series/2", start = first.end, end = first.end + 30 * MINUTE)
                popup.update(listOf(next), inApp = false, showTitles = false, sound = true)
                assertEquals(listOf(false, true), cues)
            } finally { frame.dispose() }
        }
    }

    @Test fun backgroundActionsAreSingleUseAndOnlyForTheCurrentUnambiguousOccurrence() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        class Cue(val start: Long?, val sound: Boolean, val emit: (ReminderAction) -> Unit) : AutoCloseable {
            var closed = false
            override fun close() { closed = true }
        }
        val cues = mutableListOf<Cue>()
        val results = mutableListOf<Triple<ReminderAction, String, Boolean>>()
        var now = first.start - MINUTE
        lateinit var frame: JFrame
        lateinit var popup: EventReminderPopup
        SwingUtilities.invokeAndWait {
            frame = JFrame("Time Left").apply { setSize(ui(520), ui(560)); addNotify() }
            popup = EventReminderPopup(frame,
                { results += Triple(ReminderAction.DONE, it, SwingUtilities.isEventDispatchThread()) },
                { results += Triple(ReminderAction.OPEN, it, SwingUtilities.isEventDispatchThread()) },
                now = { now }, notify = { start, sound, action -> Cue(start, sound, action).also { cues += it } })
        }
        fun update(vararg items: EventReminderItem, foreground: Boolean = false) = SwingUtilities.invokeAndWait {
            frame.isVisible = foreground
            popup.update(items.toList(), inApp = foreground, showTitles = false, sound = !foreground)
        }
        fun drain() = SwingUtilities.invokeAndWait {}
        try {
            update(first)
            update(first.copy(title = "Renamed"))
            val current = cues.single()
            assertEquals(first.start, current.start)
            assertTrue(current.sound)
            current.emit(ReminderAction.DONE)
            current.emit(ReminderAction.OPEN)
            drain()
            assertTrue(current.closed)
            assertEquals(listOf(Triple(ReminderAction.DONE, first.key, true)), results)
            update(second)
            cues.last().emit(ReminderAction.OPEN)
            drain()
            assertEquals(Triple(ReminderAction.OPEN, second.key, true), results.last())

            update(first)
            val replaced = cues.last()
            update(second)
            assertTrue(replaced.closed)
            replaced.emit(ReminderAction.DONE)
            val single = cues.last()
            update(first, second)
            assertTrue(single.closed)
            single.emit(ReminderAction.OPEN)
            val batch = cues.last()
            assertNull(batch.start)
            batch.emit(ReminderAction.DONE)
            update()
            assertTrue(batch.closed)
            update(first)
            val optedOut = cues.last()
            update()
            assertTrue(optedOut.closed)
            update(first)
            val returning = cues.last()
            optedOut.emit(ReminderAction.OPEN) // The same key has a new delivery after opt-in.
            drain()
            assertFalse(returning.closed)
            update(first, foreground = true)
            assertTrue(returning.closed)
            returning.emit(ReminderAction.DONE)
            update(second)
            now = second.end
            cues.last().emit(ReminderAction.DONE)
            drain()
            assertEquals("Stale, ambiguous or expired action escaped", 2, results.size)
            update(first)
            val last = cues.last()
            SwingUtilities.invokeAndWait { frame.dispose() }
            drain()
            assertTrue("Closing the owner must withdraw the alert", last.closed)
        } finally { SwingUtilities.invokeAndWait { frame.dispose() } }
    }

    @Test fun arrivalLeavesTimerFocusAndEnterAloneUntilTheUserTabsToDone() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        assumeTrue(System.getenv("TIME_LEFT_GESTURE_TESTS") == "1")
        val robot = Robot().apply { autoDelay = 35 }
        lateinit var frame: JFrame
        lateinit var timer: JButton
        lateinit var popup: EventReminderPopup
        val done = mutableListOf<String>()
        var starts = 0
        SwingUtilities.invokeAndWait {
            installAppearance(false)
            frame = JFrame("Time Left")
            timer = button("Start focus") { starts++ }
            frame.add(timer)
            frame.rootPane.defaultButton = timer
            frame.setSize(ui(520), ui(560))
            frame.isVisible = true
            timer.requestFocusInWindow()
        }
        try {
            robot.waitForIdle()
            for (attempt in 1..80) {
                var ready = false
                SwingUtilities.invokeAndWait { ready = timer.isFocusOwner }
                if (ready) break
                Thread.sleep(25)
            }
            SwingUtilities.invokeAndWait {
                assertTrue(timer.isFocusOwner)
                popup = EventReminderPopup(frame, { done += it }, {}) { fail("Unexpected OS cue") }
                popup.update(listOf(first, second), inApp = true, showTitles = true, sound = false)
            }
            robot.waitForIdle()
            SwingUtilities.invokeAndWait {
                assertTrue(timer.isFocusOwner)
                assertSame(timer, frame.rootPane.defaultButton)
            }
            fun key(code: Int) {
                robot.keyPress(code)
                robot.keyRelease(code)
                robot.waitForIdle()
            }
            key(KeyEvent.VK_ENTER)
            SwingUtilities.invokeAndWait {
                assertEquals(1, starts)
                assertTrue(done.isEmpty())
            }
            var focused = false
            for (tab in 1..6) {
                key(KeyEvent.VK_TAB)
                SwingUtilities.invokeAndWait { focused = frame.action("Done").isFocusOwner }
                if (focused) break
            }
            assertTrue("Done must be reachable by keyboard", focused)
            key(KeyEvent.VK_RIGHT)
            key(KeyEvent.VK_ENTER)
            lateinit var point: java.awt.Point
            SwingUtilities.invokeAndWait {
                assertEquals(listOf(second.key), done)
                assertEquals("Reminder Enter must not restart the timer", 1, starts)
                popup.update(listOf(first), inApp = true, showTitles = true, sound = false)
                frame.validate()
                val button = frame.action("Done")
                point = button.locationOnScreen.apply { translate(button.width / 2, button.height / 2) }
            }
            robot.mouseMove(point.x, point.y)
            robot.mousePress(BUTTON1_DOWN_MASK)
            robot.mouseRelease(BUTTON1_DOWN_MASK)
            robot.waitForIdle()
            SwingUtilities.invokeAndWait {
                assertEquals(listOf(second.key, first.key), done)
                assertEquals(1, starts)
            }
        } finally { SwingUtilities.invokeAndWait { frame.dispose() } }
    }
}
