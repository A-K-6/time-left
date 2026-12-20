package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatLightLaf
import com.formdev.flatlaf.fonts.inter.FlatInterFont
import dev.calendarquiet.core.MINUTE
import org.junit.*
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.awt.*
import java.awt.event.InputEvent.BUTTON1_DOWN_MASK
import java.awt.event.KeyEvent.*
import java.io.File
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.*

class CalendarGestureTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var model: ScheduleModel
    private lateinit var window: JFrame
    private lateinit var grid: Timeline
    private lateinit var robot: Robot
    private val monday = LocalDate.now().with(DayOfWeek.MONDAY)
    private val start = monday.atTime(9, 0).gridTime()!!
    private val original = Appointment(LOCAL, "Design review", start, start + 60 * MINUTE)
    @Volatile private var provider = CalendarSource(SYSTEM + "work", "Studio · Google", 0x346DB0, true)
    private val device = AtomicReference<List<Appointment>>(emptyList())
    @Volatile private var writes = 0

    private fun <T> edt(f: () -> T): T {
        val result = CompletableFuture<T>()
        SwingUtilities.invokeLater {
            try { result.complete(f()) } catch (e: Throwable) { result.completeExceptionally(e) }
        }
        return result.get(5, TimeUnit.SECONDS)
    }

    private fun await(ready: () -> Boolean) {
        repeat(150) {
            if (edt { !model.loading && !model.working && ready() }) return
            Thread.sleep(25)
        }
        fail("Timed out. Dialog: " + edt { dialog()?.title } + ", events: " + edt { model.events })
    }

    private fun Container.descendants(): Sequence<Component> = sequence {
        for (c in components) {
            yield(c)
            if (c is Container) yieldAll(c.descendants())
        }
    }

    private fun dialog() = Window.getWindows().filterIsInstance<JDialog>().lastOrNull { it.isShowing }
    private fun click(text: String) {
        val point = edt {
            val b = dialog()!!.descendants().filterIsInstance<JButton>().single { it.text == text }
            b.locationOnScreen.apply { translate(b.width / 2, b.height / 2) }
        }
        robot.mouseMove(point.x, point.y)
        robot.mousePress(BUTTON1_DOWN_MASK)
        robot.mouseRelease(BUTTON1_DOWN_MASK)
    }

    @Before fun setup() {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless())
        assumeTrue("Run Robot input only on a dedicated test display", System.getenv("TIME_LEFT_GESTURE_TESTS") == "1")
        robot = Robot().apply { autoDelay = 35 }
        edt {
            FlatInterFont.installBasic()
            FlatInterFont.installSemiBold()
            FlatLightLaf.setup()
            model = ScheduleModel(folder.root.toPath(), null, { _, _ ->
                DeviceData(listOf(provider), device.get())
            }, deviceWriter = { old, next ->
                writes++
                check(next.calendar == provider.id && next.etag == old?.etag)
                device.set((device.get() - listOfNotNull(old).toSet()) + next.copy(id = old?.id ?: "remote$writes", etag = "v$writes"))
            }, watchDevice = { null }) { true }
            val panel = CalendarPanel(model, {}, { true }, {})
            window = JFrame().apply {
                contentPane = panel
                setBounds(15, 15, ui(1180), ui(780))
                isVisible = true
            }
            grid = panel.descendants().filterIsInstance<Timeline>().single()
            model.onChange = panel::update
            model.start()
            panel.open()
        }
        robot.waitForIdle()
        edt { (grid.parent as JViewport).viewPosition = Point(0, 7 * ui(64)) }
    }

    @After fun close() {
        if (::robot.isInitialized) {
            robot.mouseRelease(BUTTON1_DOWN_MASK)
            listOf(VK_ALT, VK_CONTROL, VK_SHIFT).forEach(robot::keyRelease)
        }
        if (::window.isInitialized) edt { model.close(); window.dispose() }
    }

    private fun screenshot(name: String) {
        val directory = System.getenv("TIME_LEFT_GESTURE_EVIDENCE") ?: return
        robot.waitForIdle()
        robot.delay(150)
        val rect = edt { window.bounds }
        ImageIO.write(robot.createScreenCapture(rect), "png", File(directory, "$name.png"))
    }

    private fun point(day: Int, minute: Int) {
        val p = edt { grid.locationOnScreen.apply {
            translate(ui(57) + (grid.width - ui(57)) * (2 * day + 1) / 14, minute * ui(64) / 60)
        } }
        robot.mouseMove(p.x, p.y)
    }

    private fun press(day: Int, minute: Int = 570) {
        point(day, minute)
        robot.mousePress(BUTTON1_DOWN_MASK)
    }

    private fun release() = robot.mouseRelease(BUTTON1_DOWN_MASK)
    private fun key(code: Int) { robot.keyPress(code); robot.keyRelease(code) }
    private fun undo() {
        robot.keyPress(VK_CONTROL)
        key(VK_Z)
        robot.keyRelease(VK_CONTROL)
    }

    @Test fun focusedTimelineNavigatesWithArrowsAndDayFollowsTheSelectedEvent() {
        val date = if (LocalDate.now() == monday) monday.plusDays(2) else monday
        val time = date.atTime(9, 0).gridTime()!!
        val event = original.copy(start = time, end = time + 60 * MINUTE)
        edt { model.edit(null, event) {} }
        await { model.events == listOf(event) && grid.isFocusOwner }
        key(VK_CLOSE_BRACKET)
        await { grid.selected == event }
        key(VK_RIGHT)
        robot.waitForIdle()
        assertNull("Right should advance to the next week", edt { grid.selected })
        key(VK_LEFT)
        key(VK_CLOSE_BRACKET)
        await { grid.selected == event }
        key(VK_D)
        robot.waitForIdle()
        val day = date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy"))
        assertTrue("Day should open on the selected appointment", edt {
            window.descendants().filterIsInstance<JLabel>().any { it.isShowing && it.text == day }
        })
        assertEquals(event, edt { grid.selected })
    }

    @Test fun longCalendarNameFitsTheDragPreviewAtFractionalScale() {
        provider = provider.copy(name = "Long calendar name · ".repeat(18))
        val event = original.copy(calendar = provider.id, etag = "initial")
        device.set(listOf(event))
        edt { model.useDevice(true) {} }
        await { model.events == listOf(event) }
        press(0)
        point(1, 630)
        robot.waitForIdle()
        edt {
            val image = java.awt.image.BufferedImage(grid.width, grid.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics()
            try { grid.paint(graphics) } finally { graphics.dispose() }
        }
        key(VK_ESCAPE)
        release()
        assertEquals(0, writes)
    }

    @Test fun commandAndEventListsFitTheirNarrowestDialog() {
        edt { model.edit(null, original) {} }
        await { model.events == listOf(original) }
        for (name in listOf("Shortcuts", "Event list")) {
            SwingUtilities.invokeLater {
                window.descendants().filterIsInstance<JButton>().single { it.text == name }.doClick(0)
            }
            await { dialog() != null }
            edt {
                val picker = requireNotNull(dialog())
                picker.size = picker.minimumSize
                picker.validate()
                val list = picker.descendants().filterIsInstance<JList<*>>().single()
                val width = (list.parent as JViewport).extentSize.width
                assertTrue("${picker.title} clips the hint at ${list.width} in $width", list.width <= width)
            }
            edt { dialog()!!.dispose() }
            await { dialog() == null }
        }
    }

    @Test fun todayShowsTheWholeFirstHourLabelAndKeepsNowInView() {
        edt {
            val today = LocalDate.of(2026, 1, 14)
            val viewport = grid.parent as JViewport
            for (minute in listOf(0, 5, 15, 30, 45, 59)) {
                grid.tick(today.atTime(14, minute).gridTime()!!)
                grid.scrollToNow()
                val top = viewport.viewPosition.y
                val hour = ui(64)
                val labelOffset = (hour - top % hour) % hour
                assertTrue("Header clips the first hour at 14:$minute (offset $labelOffset)", labelOffset >= ui(9))
                val marker = (14 * 60 + minute) * hour / 60 - top
                assertEquals(viewport.height / 3.0, marker.toDouble(), hour / 2.0 + 1)
            }
            grid.tick(today.atStartOfDay().gridTime()!!)
            grid.scrollToNow()
            assertEquals(0, viewport.viewPosition.y)
            grid.tick(today.atTime(23, 59).gridTime()!!)
            grid.scrollToNow()
            assertEquals(grid.height, viewport.viewPosition.y + viewport.height)
        }
    }

    @Test fun scaledWeekKeepsOverlappingLanesAndSelectedTimeAligned() {
        val second = original.copy(title = "Sketch", id = "second", start = start + 15 * MINUTE)
        val items = listOf(original, second)
        edt { model.editLocal(emptyList(), items) {} }
        await { model.events == items }
        assertEquals(ui(64) * 24, edt { grid.height })
        assertTrue(edt { grid.header.height >= ui(68) })
        for ((lane, item) in items.withIndex()) {
            val p = edt {
                grid.locationOnScreen.apply {
                    translate(ui(57) + (grid.width - ui(57)) * (2 * lane + 1) / 28, 570 * ui(64) / 60)
                }
            }
            robot.mouseMove(p.x, p.y)
            robot.mousePress(BUTTON1_DOWN_MASK)
            release()
            robot.waitForIdle()
            assertEquals(item, edt { grid.selected })
            val labels = edt { window.descendants().filterIsInstance<JLabel>().filter { it.isShowing }.map { it.text }.toList() }
            assertTrue("Selection missing title or time", labels.any { item.title in it } &&
                labels.any { time(item.start) in it && time(item.end) in it })
        }
    }

    @Test fun copyMidDragEscapeConflictMoveResizeAndUndo() {
        edt { model.edit(null, original) {} }
        await { model.events.size == 1 }
        press(0)
        point(2, 630)
        robot.keyPress(VK_ALT)
        screenshot("local-copy")
        release()
        robot.keyRelease(VK_ALT)
        await { model.events.size == 2 }
        val copy = edt { model.events.single { it != original } }
        assertNotEquals(original.id, copy.id)
        assertEquals(monday.plusDays(2).atTime(10, 0).gridTime(), copy.start)
        press(2, 630)
        point(0, 570)
        release()
        await { dialog()?.title == "Move event" }
        click("Cancel")
        await { dialog() == null && model.events == listOf(original, copy) }
        press(2, 630)
        point(1, 630)
        key(VK_ESCAPE)
        release()
        robot.waitForIdle()
        await { model.events == listOf(original, copy) }
        undo()
        await { model.events == listOf(original) }
        press(0)
        point(1, 570)
        release()
        val moved = original.adjust(days = 1)
        await { model.events == listOf(moved) }
        press(1, 595)
        point(1, 625)
        release()
        await { model.events.single().end == moved.end + 30 * MINUTE }
        press(1, 543)
        point(1, 528)
        release()
        await { model.events.single().start == moved.start - 15 * MINUTE }
        undo()
        await { model.events.single().start == moved.start }
    }

    @Test fun moveMorningPlanAndUndoAsOneChange() {
        val second = original.copy(title = "Sketch", id = "second", start = start + 90 * MINUTE, end = start + 120 * MINUTE)
        val plan = listOf(original, second)
        edt { model.editLocal(emptyList(), plan) {} }
        await { model.events == plan }
        press(0)
        release()
        robot.keyPress(VK_SHIFT)
        press(0, 645)
        release()
        robot.keyRelease(VK_SHIFT)
        await { grid.selection.size == 2 }
        press(0)
        point(3, 570)
        screenshot("plan-move")
        release()
        await { model.events == plan.map { it.adjust(days = 3) } }
        undo()
        await { model.events == plan }
    }

    @Test fun crossDayCreateAndCancel() {
        press(0, 540)
        point(1, 600)
        release()
        await { dialog()?.title == "New event" }
        val fields = edt { dialog()!!.descendants().filterIsInstance<JTextField>().map { it.text }.toList() }
        assertEquals(listOf("", monday.toString(), "09:00", monday.plusDays(1).toString(), "10:00"), fields)
        key(VK_ESCAPE)
        await { dialog() == null && model.events.isEmpty() }
    }

    @Test fun keyboardCopiesToTomorrowAndDoesNotMoveTheSource() {
        edt { model.edit(null, original) {} }
        await { model.events.size == 1 }
        press(0)
        release()
        robot.keyPress(VK_CONTROL)
        robot.keyPress(VK_SHIFT)
        key(VK_D)
        robot.keyRelease(VK_SHIFT)
        robot.keyRelease(VK_CONTROL)
        await { model.events.size == 2 }
        edt {
            assertTrue(original in model.events)
            assertEquals(original.adjust(days = 1).start, grid.selected!!.start)
        }
        undo()
        await { model.events == listOf(original) }
    }

    @Test fun simpleDeviceFormSaveNeedsOnlyOneExplicitSave() {
        edt { model.useDevice(true) {} }
        await { model.sources.size == 2 }
        edt { model.toggle(model.sources.first()) {} }
        await { !model.visible(model.sources.first()) }
        press(0, 540)
        point(0, 600)
        release()
        await { dialog()?.title == "New event" }
        edt {
            val fields = dialog()!!.descendants()
            assertEquals(provider, fields.filterIsInstance<JComboBox<*>>().single().selectedItem)
            fields.filterIsInstance<JTextField>().first().text = original.title
        }
        click("Save")
        await { dialog() == null && model.events.size == 1 }
        assertEquals(1, writes)
        assertEquals(provider.id, device.get().single().calendar)
    }

    @Test fun readOnlyMoveIsBlockedAndCopyRequiresChoosingADestination() {
        provider = provider.copy(writable = false)
        val locked = original.copy(calendar = provider.id, editable = false)
        device.set(listOf(locked))
        edt { model.useDevice(true) {} }
        await { model.events == listOf(locked) }
        press(0)
        point(1, 570)
        release()
        robot.waitForIdle()
        assertNull(edt { dialog() })
        press(0)
        point(1, 570)
        key(VK_ALT)
        release()
        await { dialog()?.title == "Duplicate event" }
        val destination = edt { dialog()!!.descendants().filterIsInstance<JComboBox<*>>().single() }
        assertEquals(-1, edt { destination.selectedIndex })
        click("Save")
        await { dialog()?.title == "Duplicate event" }
        edt { destination.selectedIndex = 0 }
        click("Save")
        await { dialog()?.title == "Copy event" }
        click("Cancel")
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        key(VK_ESCAPE)
        await { dialog() == null && model.events == listOf(locked) }
        assertEquals(0, writes)
        assertFalse(Files.readString(folder.root.toPath().resolve("calendar.json")).contains(locked.title))
    }

    @Test fun cancelCopyWithModifierHeldAndDropOutsideLeaveSourceAlone() {
        edt { model.edit(null, original) {} }
        await { model.events == listOf(original) }
        robot.keyPress(VK_ALT)
        press(0)
        point(1, 570)
        key(VK_ESCAPE)
        release()
        robot.keyRelease(VK_ALT)
        robot.waitForIdle()
        press(0)
        robot.mouseMove(120, 310)
        release()
        robot.waitForIdle()
        await { model.events == listOf(original) && dialog() == null }
    }

    @Test fun deviceMoveAndCrossDayResizeRefreshTheSameEventAndRevision() {
        val remote = original.copy(calendar = provider.id, etag = "initial")
        device.set(listOf(remote))
        edt { model.useDevice(true) {} }
        await { model.events == listOf(remote) }
        press(0)
        point(1, 570)
        release()
        await { dialog()?.title == "Move event" }
        click("Move")
        val moved = remote.copy(start = monday.plusDays(1).atTime(9, 0).gridTime()!!,
            end = monday.plusDays(1).atTime(10, 0).gridTime()!!, etag = "v1")
        await { dialog() == null && model.events == listOf(moved) }
        press(1, 595)
        point(2, 625)
        release()
        await { dialog()?.title == "Change end" }
        click("Change end")
        val resized = moved.copy(end = monday.plusDays(2).atTime(10, 30).gridTime()!!, etag = "v2")
        await { dialog() == null && model.events == listOf(resized) }
        assertEquals(2, writes)
        assertFalse(Files.readString(folder.root.toPath().resolve("calendar.json")).contains(remote.title))
    }

    @Test fun deviceCopyWithLocalHiddenRequiresReviewAndSurvivesRefresh() {
        val remote = original.copy(calendar = provider.id, etag = "revision")
        device.set(listOf(remote))
        edt { model.useDevice(true) {} }
        await { model.events == listOf(remote) }
        edt { model.toggle(model.sources.first()) {} }
        await { !model.visible(model.sources.first()) }
        fun drag() {
            robot.keyPress(VK_ALT)
            press(0)
            point(2, 600)
            screenshot("device-copy")
            release()
            robot.keyRelease(VK_ALT)
            await { dialog()?.title == "Copy event" }
        }
        drag()
        screenshot("device-review")
        click("Cancel")
        await { dialog() == null && model.events == listOf(remote) }
        assertEquals(0, writes)
        drag()
        click("Copy")
        await { dialog() == null && model.events.size == 2 }
        assertEquals(1, writes)
        edt {
            assertTrue(remote in model.events)
            val added = model.events.single { it.id != remote.id }
            assertEquals(provider.id, added.calendar)
            assertFalse(added.guests || added.recurring)
            assertEquals("remote1", added.id)
            assertEquals(monday.plusDays(2).atTime(9, 30).gridTime(), added.start)
        }
        screenshot("device-saved")
        assertFalse(Files.readString(folder.root.toPath().resolve("calendar.json")).contains(remote.title))
        press(0)
        point(1, 570)
        device.set(listOf(remote.copy(etag = "new")))
        edt { model.refresh() }
        await { model.events.single().etag == "new" }
        release()
        robot.waitForIdle()
        assertNull(edt { dialog() })
        assertEquals(1, writes)
    }
}
