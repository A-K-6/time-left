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
import java.awt.event.MouseEvent
import java.io.File
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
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
    @Volatile private var loseResponse = false
    @Volatile private var laggedRead: List<Appointment>? = null
    @Volatile private var blockRead: CountDownLatch? = null
    @Volatile private var revoked = false
    @Volatile private var unavailable = false
    @Volatile private var denyWrite = false
    @Volatile private var denyAccessOnSave = false
    private var timed: Appointment? = null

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
                blockRead?.let { check(it.await(5, TimeUnit.SECONDS)) }
                if (revoked) throw SecurityException()
                if (unavailable) throw java.io.IOException("Temporary outage")
                DeviceData(listOf(provider), laggedRead ?: device.get())
            }, deviceWriter = { old, next ->
                writes++
                check(next.calendar == provider.id && next.etag == old?.etag)
                if (denyAccessOnSave) throw CalendarProblem("Calendar access denied.", accessDenied = true, writeRejected = true)
                if (denyWrite) throw CalendarProblem("This calendar no longer allows edits.", writeRejected = true)
                device.set((device.get() - listOfNotNull(old).toSet()) + next.copy(id = old?.id ?: "remote$writes", etag = "v$writes"))
                if (loseResponse) throw java.io.IOException("Simulated lost response")
            }, watchDevice = { null }) { true }
            val panel = CalendarPanel(model, {}, { true }, { timed = it })
            window = JFrame().apply {
                contentPane = panel
                // Match TimerWindow so the window manager doesn't move an oversized frame under Robot.
                fit(1180, 780, 790, 560)
                setLocationRelativeTo(null)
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
            listOf(VK_ALT, VK_CONTROL, VK_SHIFT, VK_META).forEach(robot::keyRelease)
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
    private fun command(code: Int) {
        val modifier = if (mac) VK_META else VK_CONTROL
        robot.keyPress(modifier)
        key(code)
        robot.keyRelease(modifier)
        robot.waitForIdle()
    }
    private fun undo() = command(VK_Z)

    private fun copyNextDay() {
        val modifier = if (mac) VK_META else VK_CONTROL
        robot.keyPress(modifier)
        robot.keyPress(VK_SHIFT)
        try { key(VK_D) } finally {
            robot.keyRelease(VK_SHIFT)
            robot.keyRelease(modifier)
        }
        robot.waitForIdle()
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

    private fun openDeviceChoices(): List<Appointment> {
        val rows = List(2) { original.copy(calendar = provider.id, title = "Private $it", id = "entry-$it", etag = "v1") }
        device.set(rows)
        edt {
            window.size = window.minimumSize
            window.validate()
            (grid.parent as JViewport).viewPosition = Point(0, 8 * ui(64))
            model.useDevice(true) {}
        }
        await { model.events == rows }
        press(0)
        release()
        await { dialog()?.title == "Choose an event" && dialog()?.isFocused == true }
        return rows
    }

    @Test fun crowdedDeviceChooserPreservesTheCurrentChoiceAcrossAnUnchangedRead() {
        val rows = openDeviceChoices()
        key(VK_DOWN)
        robot.waitForIdle()
        val fresh = rows.map { it.copy() }
        device.set(fresh)
        edt { model.refresh() }
        await { model.events.firstOrNull() === fresh.first() }
        assertEquals("Choose an event", edt { dialog()?.title })
        key(VK_ENTER)
        await { dialog() == null }
        assertSame(fresh.last(), edt { grid.selected })
        assertEquals(0, writes)
    }

    private fun revokeDevice() {
        revoked = true
        edt { model.refresh() }
        await { model.issue != null && model.events.isEmpty() && model.deviceSources.isEmpty() }
        robot.waitForIdle()
    }

    private fun privateSource(writable: Boolean, current: Boolean = false): Appointment {
        provider = provider.copy(name = "Confidential team", writable = writable)
        val at = if (current) System.currentTimeMillis() - 5 * MINUTE else start
        val item = original.copy(calendar = provider.id, title = "Private appointment", start = at,
            end = at + 60 * MINUTE, id = "private", editable = writable, etag = "v1")
        device.set(listOf(item))
        edt { model.useDevice(true) {} }
        await { model.events == listOf(item) }
        if (current) edt { (window.contentPane as CalendarPanel).reveal(item) }
        else {
            // Keep the 09:30 press and 10:00 drop in the viewport on a 640 × 480 logical display.
            edt { (grid.parent as JViewport).viewPosition = Point(0, 17 * ui(64) / 2) }
            press(0)
            release()
        }
        await { grid.selected === item && grid.isFocusOwner }
        return item
    }

    // Include a modal's parent and a combo's other choices. Revoked data must not
    // reappear when the user cancels a nested confirmation or opens the dropdown.
    private fun exposed(title: String?, source: String): List<String> = edt {
        val findings = mutableSetOf<String>()
        for (sheet in Window.getWindows().filter { it.isShowing }) {
            val name = (sheet as? JDialog)?.title ?: "Calendar"
            fun inspect(where: String, text: String?) {
                if (text != null && (source in text || title != null && title in text))
                    findings.add("$name $where='$text'")
            }
            for (c in sheet.descendants().filterIsInstance<JComponent>().filter { it.isShowing }) {
                when (c) {
                    is JTextField -> inspect("field", c.text)
                    is JLabel -> inspect("label", c.text)
                    is JToolTip -> inspect("popup", c.tipText)
                    is JComboBox<*> -> for (i in 0 until c.itemCount)
                        inspect("choice", (c.getItemAt(i) as? CalendarSource)?.name)
                    is JButton -> if (sheet is JDialog && c.isEnabled &&
                        (c.text == "Copy" || title != null && c.text in listOf("Save", "Time this event", "Delete")))
                        findings.add("$name enabled '${c.text}'")
                }
                inspect("tooltip", c.toolTipText)
                inspect("accessible name", c.accessibleContext?.accessibleName)
                inspect("accessible description", c.accessibleContext?.accessibleDescription)
            }
        }
        findings.toList()
    }

    private fun checkRevoked(item: Appointment, evidence: String, cancel: Boolean = false) {
        val name = provider.name
        val book = folder.root.resolve("calendar.json")
        val before = book.readText()
        val initial = exposed(item.title, name)
        val heading = edt { requireNotNull(dialog()).title }
        assertTrue("Source title was never displayed in $heading: $initial",
            initial.any { it.startsWith("$heading ") && item.title in it })
        revokeDevice()
        screenshot("revoked-$evidence")
        val stale = exposed(item.title, name)
        val top = edt { dialog()?.title }
        if (top == "Copy event" && cancel) click("Cancel")
        else if (top == "Event details" && edt { dialog()!!.descendants().filterIsInstance<JButton>()
                .any { it.isShowing && it.isEnabled && it.text == "Time this event" } }) click("Time this event")
        else if (top != null) key(VK_ESCAPE)
        robot.waitForIdle()
        val after = exposed(item.title, name)
        if (edt { dialog() != null }) key(VK_ESCAPE)
        robot.waitForIdle()
        assertNull(edt { grid.selected })
        assertNull(edt { timed })
        assertEquals(0, writes)
        assertEquals(before, book.readText())
        assertTrue("After revocation $stale. After cancel or action $after", stale.isEmpty() && after.isEmpty())
    }

    @Test fun revokedSourceCannotRemainInLiveEventDetails() {
        val item = privateSource(writable = false, current = true)
        key(VK_ENTER)
        await { dialog()?.title == "Event details" && dialog()?.isFocused == true }
        assertTrue(edt { dialog()!!.descendants().filterIsInstance<JButton>()
            .any { it.isShowing && it.isEnabled && it.text == "Time this event" } })
        checkRevoked(item, "details")
    }

    @Test fun revokedSourceCannotRemainInAnEditableEvent() {
        val item = privateSource(writable = true)
        key(VK_E)
        await { dialog()?.title == "Edit event" && dialog()?.isFocused == true }
        checkRevoked(item, "edit")
    }

    @Test fun revokedSourceCannotRemainInADuplicateDraft() {
        val item = privateSource(writable = true)
        command(VK_D)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        checkRevoked(item, "duplicate")
    }

    @Test fun revokedSourceDismissesTheOpenCalendarTooltipInTheDuplicateDraft() {
        val item = privateSource(writable = true)
        command(VK_D)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        val point = edt {
            val box = dialog()!!.descendants().filterIsInstance<JComboBox<*>>().single()
            box.locationOnScreen.apply { translate(box.width / 2, box.height / 2) }
        }
        robot.mouseMove(point.x, point.y)
        robot.mouseMove(point.x + 2, point.y)
        await { Window.getWindows().any { w -> w.descendants().filterIsInstance<JToolTip>().any {
            it.isShowing && provider.name in it.tipText
        } } }
        checkRevoked(item, "open-tooltip")
    }

    @Test fun revokedSourceCannotRemainInADirectAltCopyReview() {
        val item = privateSource(writable = true)
        robot.keyPress(VK_ALT)
        try { press(0); point(1, 600); release() } finally { robot.keyRelease(VK_ALT) }
        await { dialog()?.title == "Copy event" && dialog()?.isFocused == true }
        checkRevoked(item, "direct-review")
    }

    @Test fun revokedSourceCannotRemainInADirectDeleteConfirmation() {
        val api = offlineGoogle(status = { if (revoked) 403 else 200 }) { request ->
            if (request.method() != "GET") writes++
            if (request.uri().path.endsWith("calendarList"))
                """{"items":[{"id":"studio","summary":"Private team","accessRole":"owner","primary":true}]}"""
            else """{"items":[{"id":"original","summary":"${original.title}","etag":"v1",
                "start":{"dateTime":"${Instant.ofEpochMilli(original.start)}"},
                "end":{"dateTime":"${Instant.ofEpochMilli(original.end)}"}}]}"""
        }
        edt {
            model.close()
            model = ScheduleModel(folder.newFolder().toPath(), null, initialGoogle = api) { true }
            val panel = CalendarPanel(model, {}, { true }, {})
            window.contentPane = panel
            window.validate()
            grid = panel.descendants().filterIsInstance<Timeline>().single()
            model.onChange = panel::update
            model.start()
            panel.open()
        }
        await { model.events.size == 1 }
        edt { (window.contentPane as CalendarPanel).reveal(model.events.single()) }
        await { grid.selected?.deletable == true && grid.isFocusOwner }
        key(VK_DELETE)
        await { dialog()?.title == "Delete event" && dialog()?.isFocused == true }
        assertTrue(exposed(original.title, "Private team").any { "Delete event" in it && original.title in it })
        revoked = true
        edt { model.refresh() }
        await { model.issue != null && model.events.isEmpty() }
        screenshot("revoked-delete")
        val stale = exposed(original.title, "Private team")
        assertTrue("After revoked access to the delete confirmation $stale", stale.isEmpty())
        assertNull(edt { dialog() })
        assertEquals(0, writes)
    }

    @Test fun revokedSourceCannotReappearOnCancellingANestedAltCopyToLocal() {
        val item = privateSource(writable = false)
        press(0)
        point(1, 600)
        key(VK_ALT)
        release()
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        edt { dialog()!!.descendants().filterIsInstance<JComboBox<*>>().single().selectedIndex = 0 }
        click("Save")
        await { dialog()?.title == "Copy event" && dialog()?.isFocused == true }
        checkRevoked(item, "nested-review", cancel = true)
    }

    @Test fun revokedSourceCannotReappearWhenASourceIdIsReused() {
        val item = privateSource(writable = true)
        val name = provider.name
        command(VK_D)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        revokeDevice()
        provider = provider.copy(name = "Replacement calendar")
        val replacement = item.copy(title = "Other appointment", etag = "v2")
        device.set(listOf(replacement))
        revoked = false
        edt { model.refresh() }
        await { model.issue == null && model.events == listOf(replacement) }
        val stale = exposed(item.title, name)
        screenshot("revoked-replacement")
        if (edt { dialog() != null }) key(VK_ESCAPE)
        robot.waitForIdle()
        assertEquals(listOf(replacement), edt { model.events })
        assertNull(edt { timed })
        assertEquals(0, writes)
        assertTrue("Old draft after a new grant under the same ID: $stale", stale.isEmpty())
    }

    @Test fun crowdedDeviceChooserDropsRevokedLabelsAccessibleNamesTooltipsAndActions() {
        val rows = openDeviceChoices()
        fun visibleRows(): List<List<String>> {
            val picker = dialog() ?: return emptyList()
            @Suppress("UNCHECKED_CAST")
            val list = picker.descendants().filterIsInstance<JList<*>>().singleOrNull { it.isShowing }
                as? JList<Any> ?: return emptyList()
            return List(list.model.size) { i ->
                val cell = list.cellRenderer.getListCellRendererComponent(list, list.model.getElementAt(i), i, false, false)
                val labels = (cell as Container).descendants().filterIsInstance<JLabel>().joinToString { it.text }
                val name = list.accessibleContext.getAccessibleChild(i).accessibleContext.accessibleName
                val bounds = list.getCellBounds(i, i)
                val hover = MouseEvent(list, MouseEvent.MOUSE_MOVED, 0, 0, bounds.centerX.toInt(),
                    bounds.centerY.toInt(), 0, false)
                listOf(labels, name.orEmpty(), list.getToolTipText(hover).orEmpty())
            }
        }
        val before = edt { visibleRows() }
        for (row in rows) assertTrue("Missing original choice in $before", before.any { it.all { text -> row.title in text } })
        revokeDevice()
        screenshot("revoked-chooser")
        val after = edt { visibleRows() }
        val selectable = edt { dialog()?.descendants()?.filterIsInstance<JButton>()?.any {
            it.isShowing && it.isEnabled && it.text == "Select"
        } == true }
        assertTrue("After permission loss, Select enabled=$selectable, labels/names/tooltips=$after",
            !selectable && after.flatten().none { text -> rows.any { it.title in text } })
        assertNull(edt { grid.selected })
        assertEquals(0, writes)
    }

    @Test fun stationaryPointerCannotDiscloseARevokedDeviceEventInTheTimelineTooltip() {
        val source = original.copy(calendar = provider.id, etag = "v1")
        device.set(listOf(source))
        edt { model.useDevice(true) {} }
        await { model.events == listOf(source) }
        point(0, 510)
        point(0, 570)
        await { source.title in grid.toolTipText.orEmpty() }
        revokeDevice()
        val tip = edt { grid.toolTipText }
        assertFalse("Timeline tooltip after permission loss: $tip", source.title in tip.orEmpty())
    }

    @Test fun stationaryPointerCannotDiscloseARevokedCalendarInTheSidebarTooltip() {
        edt { model.useDevice(true) {} }
        await { provider in model.sources }
        val point = edt {
            val check = window.descendants().filterIsInstance<JCheckBox>().single { it.text == provider.name }
            check.scrollRectToVisible(Rectangle(check.size))
            check.locationOnScreen.apply { translate(check.width / 2, check.height / 2) }
        }
        robot.mouseMove(point.x, point.y)
        robot.mouseMove(point.x + 2, point.y)
        await { Window.getWindows().any { w -> w.descendants().filterIsInstance<JToolTip>().any {
            it.isShowing && provider.name in it.tipText
        } } }
        revokeDevice()
        val stale = exposed(null, provider.name)
        assertTrue("Sidebar after revocation $stale", stale.isEmpty())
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
            // A display narrower than a full week can collapse both lanes into one selectable count.
            if (edt { window.width < ui(1180) && dialog()?.title == "Choose an event" }) {
                await { dialog()?.isFocused == true }
                assertEquals(items.size, edt { dialog()!!.descendants().filterIsInstance<JList<*>>().single().model.size })
                if (lane == 0) screenshot("scaled-overlap-picker")
                repeat(lane) { key(VK_DOWN) }
                key(VK_ENTER)
                await { dialog() == null }
            }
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

    @Test fun scrollingAStationaryPressCannotMoveAnEvent() {
        edt { model.edit(null, original) {} }
        await { model.events == listOf(original) }
        val top = edt { grid.visibleRect.y }
        press(0)
        // A scroll bar or accessibility action can change the viewport without delivering a wheel event.
        edt { (grid.parent as JViewport).viewPosition = Point(0, top + ui(64)) }
        robot.waitForIdle()
        assertTrue("The test must scroll while the button is down", edt { grid.visibleRect.y > top })
        release()
        robot.waitForIdle()
        await { !model.working }
        assertEquals("Scrolling supplied a phantom drag delta", listOf(original), edt { model.events })
        assertNull(edt { dialog() })
    }

    private val tuesday = original.adjust(days = 1).copy(id = "meeting", title = "Other meeting")
    private val planningDay = Appointment(LOCAL, "Planning day", monday.plusDays(1).midnight(),
        monday.plusDays(2).midnight(), allDay = true)

    private fun copyToTuesday() {
        press(0)
        release()
        await { grid.selected?.start == original.start }
        copyNextDay()
        await { dialog()?.title == "Copy event" && dialog()?.isFocused == true }
    }

    private fun reviewLines() = edt {
        dialog()!!.descendants().filterIsInstance<JLabel>().filter { it.isShowing && !it.text.isNullOrBlank() }
            .map { it.text.trimEnd('.') to it.foreground }.toList()
    }

    private val distant = monday.plusWeeks(6)

    private fun includeBusyFile(): File {
        val file = folder.newFile("busy.ics")
        file.writeText(buildString {
            appendLine("BEGIN:VCALENDAR")
            appendLine("VERSION:2.0")
            for (day in listOf(monday.plusDays(1), distant)) {
                val date = day.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                appendLine("BEGIN:VEVENT")
                appendLine("UID:$date@example.invalid")
                appendLine("SUMMARY:File meeting")
                appendLine("DTSTART:${date}T091500")
                appendLine("DTEND:${date}T094500")
                appendLine("END:VEVENT")
            }
            appendLine("END:VCALENDAR")
        })
        val far = file.inputStream().use { fileEvents(it, distant.midnight(), distant.plusDays(1).midnight()).single() }
        assertTrue(far.busy && far.start == distant.atTime(9, 15).gridTime() && far.end == distant.atTime(9, 45).gridTime())
        edt { model.link(file.absolutePath) {} }
        await { model.events.singleOrNull()?.start == tuesday.start + 15 * MINUTE }
        return file
    }

    private fun openLocalCopy() {
        edt { model.edit(null, original) {} }
        await { original in model.events }
        press(0)
        release()
        await { grid.selected == original }
        command(VK_D)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
    }

    private fun submitCopyDate(day: LocalDate) {
        val fields = edt {
            dialog()!!.descendants().filterIsInstance<JLabel>().filter { it.text == "Starts" || it.text == "Ends" }
                .map { it.labelFor as JTextField }.toList()
        }
        assertEquals(2, fields.size)
        for (field in fields) {
            edt { field.requestFocusInWindow() }
            await { field.isFocusOwner }
            command(VK_A)
            for (c in day.toString()) key(if (c == '-') VK_MINUS else VK_0 + c.digitToInt())
            assertEquals(day.toString(), edt { field.text })
        }
        command(VK_ENTER)
        await { dialog()?.let { it.title != "Duplicate event" && it.isFocused } ?: true }
    }

    @Test fun copyEditorWarnsBeforeSavingOutsideTheLoadedDatesOfAnIncludedFile() {
        val file = includeBusyFile()
        val calendar = file.readText()
        openLocalCopy()
        val book = folder.root.resolve("calendar.json")
        val before = book.readText()
        command(VK_ENTER)
        await { dialog()?.title == "Copy event" && dialog()?.isFocused == true }
        assertTrue(reviewLines().any { it.first == "Overlaps 1 busy event" })
        screenshot("copy-range-near")
        click("Cancel")
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        assertEquals(before, book.readText())
        submitCopyDate(distant)
        screenshot("copy-range-distant")
        val local = edt { model.events.filter { it.calendar == LOCAL } }
        assertTrue("Expected review before saving $distant against the 09:15–09:45 file event. Local rows: " +
            local.map { it.period() }, local == listOf(original) && book.readText() == before)
        assertEquals("Copy event", edt { dialog()?.title })
        val lines = reviewLines()
        assertTrue(lines.any { it.first == original.adjust(days = 42).period() })
        assertTrue("Missing conflict warning in $lines", lines.any { (text, color) ->
            color == warning && (text.contains("conflict", ignoreCase = true) || text.startsWith("Overlaps"))
        })
        key(VK_ESCAPE)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        key(VK_ESCAPE)
        await { dialog() == null && grid.selected == original }
        assertEquals(before, book.readText())
        assertEquals(calendar, file.readText())
        assertEquals(0, writes)
    }

    @Test fun copyEditorSavesACoveredFreeDateInOneStep() {
        includeBusyFile()
        checkSingleCopy(monday.plusDays(2))
    }

    @Test fun copyEditorSavesADistantDateInOneStepWhenTheFileIsHidden() {
        includeBusyFile()
        edt { model.toggle(model.sources.single { it.id == FILE }) {} }
        await { model.events.isEmpty() }
        checkSingleCopy(distant)
    }

    @Test fun copyEditorSavesADistantLocalOnlyDateInOneStep() = checkSingleCopy(distant)

    private fun checkSingleCopy(day: LocalDate) {
        openLocalCopy()
        submitCopyDate(day)
        assertNull("Unexpected confirmation for $day", edt { dialog()?.title })
        val rows = edt { model.events.filter { it.calendar == LOCAL } }
        assertEquals(2, rows.size)
        assertTrue(original in rows)
        assertEquals(day.atTime(9, 0).gridTime(), rows.single { it.id != original.id }.start)
        assertEquals(0, writes)
    }

    @Test fun copyEditorRejectsALocalCalendarHiddenDuringReview() = changeDestinationDuringReview(local = true)

    @Test fun copyEditorRejectsADisconnectedDestinationDuringReview() = changeDestinationDuringReview(local = false)

    @Test fun revokedDestinationRemovesPrivateChoicesButPreservesTheLocalDraftForReselection() =
        checkLostDestination(onSave = false)

    @Test fun appleSaveAccessDenialLetsALocalDraftChooseAnotherDestinationWithoutRetrying() =
        checkLostDestination(onSave = true)

    private fun checkLostDestination(onSave: Boolean) {
        edt { model.useDevice(true) {} }
        await { provider in model.sources }
        openLocalCopy()
        val typed = "My local follow-up"
        val editor = edt { dialog()!! }
        edt {
            editor.descendants().filterIsInstance<JTextField>().first().text = typed
            editor.descendants().filterIsInstance<JComboBox<*>>().single().selectedItem = provider
        }
        command(VK_ENTER)
        await { dialog()?.title == "Copy event" && dialog()?.isFocused == true }
        val attempts = if (onSave) 1 else 0
        if (onSave) {
            denyAccessOnSave = true
            unavailable = true
            click("Copy")
        } else {
            revoked = true
            edt { model.refresh() }
        }
        await { model.issue != null && model.events == listOf(original) && model.deviceSources.isEmpty() }
        screenshot(if (onSave) "save-denial-local-destination" else "revoked-local-destination")
        val stale = exposed(null, provider.name)
        if (edt { dialog()?.title == "Copy event" }) click("Cancel")
        await { dialog() === editor && editor.isFocused }
        val after = exposed(null, provider.name)
        edt {
            assertEquals(typed, editor.descendants().filterIsInstance<JTextField>().first().text)
            val choices = editor.descendants().filterIsInstance<JComboBox<*>>().single()
            assertTrue(choices.isEnabled)
            assertNull(choices.selectedItem)
            choices.selectedItem = model.sources.single { it.id == LOCAL }
            assertEquals(LOCAL, (choices.selectedItem as CalendarSource).id)
        }
        assertEquals(attempts, writes)
        assertEquals(listOf(original), edt { model.events })
        command(VK_ENTER)
        await { dialog()?.title == "Copy event" || model.events.size == 2 }
        if (edt { dialog()?.title == "Copy event" }) click("Copy")
        await { dialog() == null && model.events.size == 2 }
        val saved = edt { model.events.single { it != original } }
        assertEquals(LOCAL, saved.calendar)
        assertEquals(typed, saved.title)
        assertEquals(attempts, writes)
        assertTrue("Revoked destination at review $stale, after returning to local draft $after",
            stale.isEmpty() && after.isEmpty())
    }

    @Test fun authorizedDraftSurvivesUnrelatedRefreshAndTemporaryReadFailure() {
        val item = privateSource(writable = true)
        command(VK_D)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        val editor = edt { dialog()!! }
        val title = edt { editor.descendants().filterIsInstance<JTextField>().first() }
        val typed = "My unsaved work"
        edt { title.text = typed }
        val gate = CountDownLatch(1)
        try {
            blockRead = gate
            device.set(listOf(item.copy(), original.copy(calendar = provider.id, id = "unrelated")))
            edt { model.refresh() }
            edt { assertTrue(model.loading && editor.isShowing); assertEquals(typed, title.text) }
        } finally { gate.countDown() }
        await { model.events.size == 2 }
        unavailable = true
        edt { model.refresh() }
        await { model.issue != null && model.events.any { it.id == item.id && !it.editable } }
        edt { assertSame(editor, dialog()); assertEquals(typed, title.text) }
        unavailable = false
        edt { model.refresh() }
        await { model.issue == null && item in model.events }
        edt { assertSame(editor, dialog()); assertEquals(typed, title.text) }
        key(VK_ESCAPE)
        await { dialog() == null }
        assertEquals(0, writes)
    }

    @Test fun appleSaveAccessDenialClearsTheSelectionAndDraftBeforeAFailedReadBack() {
        val item = privateSource(writable = true, current = true)
        command(VK_D)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        val first = CompletableFuture<List<Int>>()
        fun snapshot() = listOf(model.deviceSources.size, model.events.size, model.timerEvents.size)
        edt {
            assertEquals(listOf(1, 1, 1), snapshot())
            val update = model.onChange
            model.onChange = {
                update()
                if (writes == 1 && !model.working) first.complete(snapshot())
            }
        }
        val gate = CountDownLatch(1)
        val held = try {
            blockRead = gate
            unavailable = true
            denyAccessOnSave = true
            command(VK_ENTER)
            first.get(4, TimeUnit.SECONDS)
            edt { assertTrue(model.loading) }
            screenshot("save-denial-held")
            exposed(item.title, provider.name)
        } finally { gate.countDown() }
        await { model.issue != null }
        val after = edt { snapshot() }
        val stale = exposed(item.title, provider.name)
        assertEquals(1, writes)
        val empty = listOf(0, 0, 0)
        assertTrue("On change ${first.get()}, held $held, after outage $after $stale",
            first.get() == empty && held.isEmpty() && after == empty && stale.isEmpty())
        edt { assertNull(grid.selected); assertNull(dialog()); assertFalse(model.currentForReminder(item, pending = true)) }
    }

    @Test fun authorizedDraftSurvivesARejectedWriteAndReadOnlyAccess() {
        val item = privateSource(writable = true)
        command(VK_D)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        val editor = edt { dialog()!! }
        val title = edt { editor.descendants().filterIsInstance<JTextField>().first() }
        val typed = "Keep this draft"
        edt { title.text = typed }
        denyWrite = true
        command(VK_ENTER)
        await { writes == 1 && model.issue == null }
        edt { assertSame(editor, dialog()); assertTrue(title.isEditable); assertEquals(typed, title.text) }
        provider = provider.copy(writable = false)
        device.set(listOf(item.copy(editable = false)))
        edt { model.refresh() }
        await { model.events == device.get() && provider in model.sources }
        edt { assertSame(editor, dialog()); assertEquals(typed, title.text) }
        key(VK_ESCAPE)
        await { dialog() == null }
        assertEquals(1, writes)
    }

    @Test fun authorizedDraftSurvivesWhenOnlyTheEventDisappears() {
        privateSource(writable = true)
        command(VK_D)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        val editor = edt { dialog()!! }
        val title = edt { editor.descendants().filterIsInstance<JTextField>().first() }
        edt { title.text = "My draft" }
        device.set(emptyList())
        edt { model.refresh() }
        await { model.events.isEmpty() && provider in model.sources }
        edt { assertSame(editor, dialog()); assertEquals("My draft", title.text) }
        command(VK_ENTER)
        await { dialog()?.descendants()?.filterIsInstance<JLabel>()?.any {
            it.text.orEmpty().contains("Calendar changed")
        } == true }
        assertEquals(0, writes)
    }

    private fun changeDestinationDuringReview(local: Boolean) {
        if (local) includeBusyFile() else {
            edt { model.useDevice(true) {} }
            await { provider in model.sources }
        }
        openLocalCopy()
        if (!local) edt { dialog()!!.descendants().filterIsInstance<JComboBox<*>>().single().selectedItem = provider }
        command(VK_ENTER)
        await { dialog()?.title == "Copy event" && dialog()?.isFocused == true }
        edt {
            if (local) model.toggle(model.sources.single { it.id == LOCAL }) {}
            else model.useDevice(false) {}
        }
        await { if (local) original !in model.events else provider !in model.sources }
        val book = folder.root.resolve("calendar.json")
        val before = book.readText()
        if (local) {
            click("Copy")
            await { dialog()?.descendants()?.filterIsInstance<JLabel>()?.any {
                it.text.orEmpty().contains("Calendar changed")
            } == true }
        } else {
            val stale = exposed(null, provider.name)
            assertTrue("Disconnected destination still exposed in $stale", stale.isEmpty())
            assertEquals("Duplicate event", edt { dialog()?.title })
            assertNull(edt { dialog()!!.descendants().filterIsInstance<JComboBox<*>>().single().selectedItem })
        }
        assertEquals(before, book.readText())
        assertEquals(0, writes)
    }

    @Test fun copyConflictReviewSeparatesAnAllDayNoticeFromATimedWarning() =
        checkCopyReview(timed = 0, days = 1)

    @Test fun copyConflictReviewKeepsTheTimedWarning() = checkCopyReview(timed = 1, days = 0)

    @Test fun copyConflictReviewCountsAllDayAndTimedEventsSeparately() = checkCopyReview(timed = 2, days = 2)

    private fun checkCopyReview(timed: Int, days: Int) {
        val rows = listOf(original) + List(timed) { tuesday.copy(id = "meeting-$it") } +
            List(days) { planningDay.copy(id = "day-$it") }
        edt { model.editLocal(emptyList(), rows) {} }
        await { model.events == rows }
        copyToTuesday()
        val lines = reviewLines()
        screenshot("copy-timed-$timed-day-$days")
        key(VK_ESCAPE)
        await { dialog() == null }
        assertEquals("Cancel changed the calendar", rows, edt { model.events })
        val warnings = lines.filter { it.second == warning }.map { it.first }
        val notes = lines.filter { "all-day" in it.first }
        val expected = if (timed == 0) emptyList() else listOf("Overlaps $timed busy " + if (timed == 1) "event" else "events")
        assertEquals("Timed warning in $lines", expected, warnings)
        val dayText = if (days == 0) emptyList() else listOf("$days busy all-day " + if (days == 1) "event" else "events")
        assertEquals("All-day notice in $lines", dayText, notes.map { it.first })
        assertTrue("All-day count should be neutral", notes.none { it.second == warning || it.second == danger })
    }

    @Test fun copyConflictReviewIgnoresHiddenDeclinedAndFreeRowsAndWritesOnce() {
        val source = original.copy(calendar = provider.id, etag = "source")
        val ignored = listOf(tuesday, planningDay).flatMap {
            listOf(it.copy(calendar = provider.id, id = it.id + "-declined", declined = true),
                it.copy(calendar = provider.id, id = it.id + "-free", busy = false))
        }
        device.set(listOf(source) + ignored)
        edt { model.editLocal(emptyList(), listOf(tuesday, planningDay)) {} }
        await { model.events.size == 2 }
        edt { model.useDevice(true) {} }
        await { model.events == device.get() + listOf(tuesday, planningDay) }
        edt { model.toggle(model.sources.single { it.id == LOCAL }) {} }
        await { model.events == device.get() }
        copyToTuesday()
        val lines = reviewLines()
        screenshot("copy-ignored")
        click("Copy")
        await { dialog() == null && writes > 0 && model.events == device.get() }
        assertEquals("A single confirmation must submit once", 1, writes)
        assertEquals(tuesday.start, device.get().last().start)
        assertFalse("Hidden, declined or free events counted in $lines", lines.any { "busy" in it.first })
    }

    @Test fun copyConflictReviewRejectsAnAllDayEventChangingToATimedMeetingWhileOpen() {
        val source = original.copy(calendar = provider.id, etag = "source")
        val day = planningDay.copy(calendar = provider.id)
        device.set(listOf(source, day))
        edt { model.useDevice(true) {} }
        await { model.events == device.get() }
        copyToTuesday()
        val refreshed = listOf(source, tuesday.copy(calendar = provider.id, id = day.id))
        device.set(refreshed)
        edt { model.refresh() }
        await { model.events == refreshed }
        click("Copy")
        await { writes > 0 || dialog()?.descendants()?.filterIsInstance<JLabel>()?.any {
            it.text.orEmpty().contains("Calendar changed")
        } == true }
        screenshot("copy-changed")
        assertEquals("The reviewed all-day event became a timed meeting while the confirmation was open", 0, writes)
        assertEquals(refreshed, device.get())
    }

    @Test fun copyConflictReviewDoesNotRetryAnUnconfirmedProviderSave() {
        val source = original.copy(calendar = provider.id, etag = "source")
        device.set(listOf(source, planningDay.copy(calendar = provider.id)))
        edt { model.useDevice(true) {} }
        await { model.events == device.get() }
        press(0)
        release()
        command(VK_D)
        await { dialog()?.title == "Duplicate event" }
        click("Save")
        await { dialog()?.title == "Copy event" }
        loseResponse = true
        click("Copy")
        await { writes == 1 && model.events == device.get() }
        assertUnconfirmed("Apple Calendar", "copy-conflict-lost-reply")
    }

    @Test fun keyboardCopiesToTomorrowAndDoesNotMoveTheSource() {
        edt { model.edit(null, original) {} }
        await { model.events.size == 1 }
        press(0)
        release()
        copyNextDay()
        await { model.events.size == 2 }
        edt {
            assertTrue(original in model.events)
            assertEquals(original.adjust(days = 1).start, grid.selected!!.start)
        }
        undo()
        await { model.events == listOf(original) }
    }

    @Test fun localShortcutReviewsMissingCoverageAfterFailedFirstDeviceDiscovery() =
        checkLocalShortcutCoverage(cached = false)

    @Test fun localShortcutReviewsMissingCoverageWhileFirstDeviceDiscoveryIsPending() {
        edt { model.edit(null, original) {} }
        await { model.events == listOf(original) }
        press(0)
        release()
        await { grid.selected == original }
        val enabled = CountDownLatch(1)
        val read = CountDownLatch(1)
        try {
            blockRead = read
            edt { model.useDevice(true) { enabled.countDown() } }
            assertTrue(enabled.await(3, TimeUnit.SECONDS))
            edt { assertTrue(model.loading && model.deviceSources.isEmpty()) }
            copyNextDay()
            val review = edt { dialog()?.title }
            if (review == "Copy event") click("Cancel")
            assertEquals("Pending discovery needs a review before saving", "Copy event", review)
        } finally { read.countDown() }
        await { provider in model.sources }
        assertEquals(listOf(original), edt { model.events })
        assertEquals(0, writes)
    }

    @Test fun localShortcutReviewsMissingCoverageAfterACachedDeviceReadFails() =
        checkLocalShortcutCoverage(cached = true)

    @Test fun localShortcutStillCopiesInOneStepWithAnExplicitlyHiddenDeviceCalendar() =
        checkLocalShortcutCoverage(cached = true, hide = true)

    private fun checkLocalShortcutCoverage(cached: Boolean, hide: Boolean = false) {
        edt { model.edit(null, original) {} }
        await { model.events == listOf(original) }
        unavailable = !cached
        val remote = original.adjust(days = 2).copy(calendar = provider.id, id = "unrelated")
        device.set(listOf(remote))
        edt { model.useDevice(true) {} }
        await { model.usingDevice && (if (cached) provider in model.sources else model.issue != null) }
        if (hide) {
            edt { model.toggle(provider) {} }
            await { !model.visible(provider) && model.events == listOf(original) }
        } else if (cached) {
            unavailable = true
            edt { model.refresh() }
            await { model.issue != null && model.events.any { it.id == remote.id && !it.editable } }
        } else {
            assertEquals(listOf(LOCAL), edt { model.sources.map { it.id } })
        }
        val book = folder.root.resolve("calendar.json")
        val before = book.readText()
        press(0)
        release()
        await { grid.selected == original }
        copyNextDay()
        await { dialog() != null || model.events.count { it.calendar == LOCAL } == 2 }
        if (hide) {
            assertNull(edt { dialog() })
            assertEquals(tuesday.start, edt { model.events.single { it != original }.start })
        } else {
            screenshot(if (cached) "coverage-cached" else "coverage-first")
            val saved = book.readText() != before
            assertTrue("Device enabled, read failed, cached=$cached. Review=${edt { dialog()?.title }}, saved=$saved",
                !saved && edt { dialog()?.title == "Copy event" })
            val lines = reviewLines()
            assertTrue("No incomplete coverage warning in $lines",
                lines.any { (text, color) -> color == warning && "conflict" in text.lowercase() })
            click("Cancel")
            await { dialog() == null }
            assertEquals(before, book.readText())
            assertEquals(listOf(original), edt { model.events.filter { it.calendar == LOCAL } })
        }
        assertEquals(0, writes)
    }

    @Test fun simpleDeviceFormSaveNeedsOnlyOneExplicitSave() {
        edt { model.useDevice(true) {} }
        await { model.sources.size == 2 }
        edt { model.toggle(model.sources.first()) {} }
        await { !model.visible(model.sources.first()) }
        press(0, 540)
        point(0, 600)
        release()
        await { dialog()?.title == "New event" && dialog()?.isFocused == true }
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

    @Test fun losingTheProviderResponseCannotResubmitAnIndependentCopy() = lostDeviceReply(staleRead = false)

    @Test fun successfulButStaleReadCannotRearmTheSameCopyDraft() = lostDeviceReply(staleRead = true)

    private fun lostDeviceReply(staleRead: Boolean) {
        val source = original.copy(calendar = provider.id, etag = "original")
        device.set(listOf(source))
        edt { model.useDevice(true) {} }
        await { model.events == listOf(source) }
        edt { model.toggle(model.sources.first()) {} }
        await { !model.visible(model.sources.first()) }
        press(0)
        release()
        command(VK_D)
        await { dialog()?.title == "Duplicate event" }
        repeat(5) { click("+15 min") }
        loseResponse = true
        if (staleRead) laggedRead = device.get()
        if (staleRead) command(VK_ENTER) else click("Save")
        await { writes == 1 && model.events == (laggedRead ?: device.get()) }
        assertEquals(source, device.get().first())
        val saved = device.get().last()
        assertEquals(source.adjust(75, days = 1).start, saved.start)
        assertEquals(provider.id, saved.calendar)
        assertFalse(saved.guests || saved.recurring)
        assertUnconfirmed("Apple Calendar", if (staleRead) "stale-read" else "lost-response")
        assertFalse(Files.readString(folder.root.toPath().resolve("calendar.json")).contains(source.title))
    }

    private fun assertUnconfirmed(name: String, evidence: String) {
        screenshot(evidence)
        click("Save")
        command(VK_ENTER)
        command(VK_S)
        assertEquals("An unresolved draft must never submit a second write", 1, writes)
        edt {
            val sheet = requireNotNull(dialog())
            assertEquals("Duplicate event", sheet.title)
            val controls = sheet.descendants()
            val title = controls.filterIsInstance<JTextField>().first()
            assertTrue("The unresolved draft should stay readable", title.isEnabled && !title.isEditable)
            assertEquals(original.title, title.text)
            assertFalse(controls.filterIsInstance<JButton>().single { it.text == "Save" }.isEnabled)
            assertTrue(controls.filterIsInstance<JLabel>().any {
                it.isShowing && "unconfirmed" in it.text && name in it.text && it.width >= it.preferredSize.width
            })
        }
        click("Close")
        await { dialog() == null }
        assertEquals(1, writes)
    }

    @Test fun googleCreateWithLostReplyAndStaleReadCannotBeRetriedFromTheSameForm() = googleWriteFailure(null)

    @Test fun googleCreateWithServerErrorCannotBeRetriedFromTheSameForm() = googleWriteFailure(503)

    @Test fun googleCreateExplainsAnExplicitPermissionRejection() = googleWriteFailure(403, "denied")

    @Test fun googleEditExplainsAnExplicitVersionRejection() = googleWriteFailure(412, "changed")

    private fun googleWriteFailure(status: Int?, rejection: String? = null) {
        val directory = folder.newFolder().toPath()
        val edit = status == 412
        val api = offlineGoogle(status = { if (it.method() == "GET") 200 else requireNotNull(status) }) { request ->
            check(!SwingUtilities.isEventDispatchThread())
            when {
                request.method() != "GET" -> {
                    writes++
                    check(request.method() == if (edit) "PATCH" else "POST")
                    if (edit) check(request.headers().firstValue("If-Match").orElse(null) == "v1")
                    if (status == null) throw java.io.IOException("Reply lost after create")
                    "{}"
                }
                request.uri().path.endsWith("calendarList") ->
                    """{"items":[{"id":"studio","summary":"Studio","accessRole":"owner","primary":true}]}"""
                else -> """{"items":[{"id":"original","summary":"${original.title}","etag":"v1",
                    "start":{"dateTime":"${Instant.ofEpochMilli(original.start)}"},
                    "end":{"dateTime":"${Instant.ofEpochMilli(original.end)}"}}]}"""
            }
        }
        val schedule = ScheduleModel(directory, null, initialGoogle = api) { true }
        var unconfirmed = false
        try {
            edt {
                schedule.onChange = { if (schedule.unconfirmed("studio")) unconfirmed = true }
                schedule.start()
            }
            await { !schedule.loading && schedule.events.size == 1 }
            edt { schedule.toggle(schedule.sources.first()) {} }
            await { !schedule.loading && !schedule.working && !schedule.visible(schedule.sources.first()) }
            val source = edt { schedule.events.single() }
            SwingUtilities.invokeLater {
                if (edit) EventEditor(window.rootPane, schedule, source, source, true, {}).showDialog()
                else EventEditor(window.rootPane, schedule, null, source.duplicate(source.calendar), true, {}, source)
                    .showDialog(nextDay = true)
            }
            val heading = if (edit) "Edit event" else "Duplicate event"
            await { dialog()?.title == heading && dialog()?.isFocused == true }
            if (edit) click("+15 min")
            command(VK_ENTER)
            await { writes > 0 && !schedule.working && !schedule.loading }
            assertEquals(listOf(source), edt { schedule.events })
            assertFalse("A fresh read must clear the provider lock", edt { schedule.unconfirmed(source.calendar) })
            if (rejection == null) {
                assertTrue(unconfirmed)
                assertUnconfirmed("Google Calendar", if (status == null) "google-stale-read" else "google-$status")
            } else {
                screenshot("google-$status")
                val labels = edt { requireNotNull(dialog()).descendants().filterIsInstance<JLabel>()
                    .filter { it.isShowing }.map { it.text }.toList() }
                key(VK_ESCAPE)
                await { dialog() == null }
                assertEquals("No repeat after a definitive rejection", 1, writes)
                assertTrue("Google $status marked unconfirmed=$unconfirmed. Visible labels: $labels",
                    !unconfirmed && labels.any { it.contains(rejection, ignoreCase = true) })
            }
            assertFalse(Files.readString(directory.resolve("calendar.json")).contains(original.title))
        } finally { edt { dialog()?.dispose(); schedule.close() } }
    }

    @Test fun failedLocalSaveKeepsTheDraftEditableForRetry() {
        val target = folder.root.toPath().resolve("calendar.json")
        Files.createDirectory(target)
        press(0, 540)
        point(0, 600)
        release()
        await { dialog()?.title == "New event" }
        val title = edt { requireNotNull(dialog()).descendants().filterIsInstance<JTextField>().first() }
        edt { title.text = "Offline" }
        click("Save")
        await { dialog()?.title == "New event" && title.isEnabled && title.isEditable }
        assertTrue(edt { model.events.isEmpty() })
        Files.move(target, target.resolveSibling("blocked"))
        edt { title.text = "Recovered" }
        command(VK_ENTER)
        await { dialog() == null && model.events.singleOrNull()?.title == "Recovered" }
        assertTrue(edt { model.canUndo })
    }

    @Test fun nextDayCopyExplainsMissingAndRepeatedHoursAndKeepsElapsedDuration() {
        val savedZone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            fun at(day: LocalDate, hour: Int, minute: Int): Appointment {
                val start = day.atTime(hour, minute).gridTime()!!
                return Appointment(LOCAL, "Review", start, start + 30 * MINUTE)
            }
            val spring = at(LocalDate.of(2026, 3, 7), 2, 15)
            val autumn = at(LocalDate.of(2026, 10, 31), 1, 45)
            val originals = listOf(spring, autumn)
            edt { model.editLocal(emptyList(), originals) {} }
            await { model.events == originals }
            fun duplicate(item: Appointment) {
                SwingUtilities.invokeLater {
                    EventEditor(window.rootPane, model, null, item.duplicate(), true, {}, item).showDialog(nextDay = true)
                }
                await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
            }
            fun labels() = edt {
                requireNotNull(dialog()).descendants().filterIsInstance<JLabel>().filter { it.isShowing }.map { it.text }.toList()
            }
            duplicate(spring)
            assertTrue(labels().any { "does not exist" in it })
            click("Save")
            robot.waitForIdle()
            assertEquals(originals, edt { model.events })
            assertTrue(labels().any { "does not exist" in it })
            key(VK_ESCAPE)
            await { dialog() == null }
            duplicate(autumn)
            screenshot("repeated-hour-copy")
            val hints = labels()
            assertTrue(hints.toString(), hints.any { "-04:00" in it && "-05:00" in it })
            click("Save")
            await { dialog() == null && model.events.size == 3 }
            val copy = edt { model.events.last() }
            assertEquals(30 * MINUTE, copy.end - copy.start)
            assertEquals("01:45", time(copy.start))
            assertEquals("01:15", time(copy.end))
            assertTrue(copy.period(), "-04:00" in copy.period() && "-05:00" in copy.period())
        } finally {
            edt { dialog()?.dispose() }
            TimeZone.setDefault(savedZone)
        }
    }

    @Test fun copyReviewCannotExportAnOccurrenceWhileItsProviderIsBeingRechecked() {
        provider = provider.copy(writable = false)
        val source = original.copy(calendar = provider.id, editable = false)
        device.set(listOf(source))
        edt { model.useDevice(true) {} }
        await { model.events == listOf(source) }
        press(0)
        release()
        command(VK_D)
        await { dialog()?.title == "Duplicate event" }
        edt { requireNotNull(dialog()).descendants().filterIsInstance<JComboBox<*>>().single().selectedIndex = 0 }
        click("Save")
        await { dialog()?.title == "Copy event" }
        val releaseRead = CountDownLatch(1)
        try {
            device.set(emptyList())
            blockRead = releaseRead
            edt { model.refresh() }
            assertTrue(edt { model.loading })
            click("Copy")
            robot.waitForIdle()
        } finally { releaseRead.countDown() }
        await { model.events.none { it.calendar == provider.id } }
        assertTrue("An unverified provider row was copied to local storage", edt { model.events.isEmpty() })
        assertFalse(edt { model.canUndo })
        assertEquals(0, writes)
        assertFalse(Files.readString(folder.root.toPath().resolve("calendar.json")).contains(source.title))
        key(VK_ESCAPE)
        await { dialog()?.title == "Duplicate event" }
        key(VK_ESCAPE)
        await { dialog() == null }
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

    @Test fun crowdedDeviceChooserDismissesAnOpenTooltipWithoutSelectingADifferentEvent() {
        val rows = openDeviceChoices()
        val list = edt { dialog()!!.descendants().filterIsInstance<JList<*>>().single { it.isShowing } }
        val point = edt {
            val bounds = list.getCellBounds(0, 0)
            list.locationOnScreen.apply { translate(bounds.centerX.toInt(), bounds.centerY.toInt()) }
        }
        fun hasRemovedTitle() = Window.getWindows().filter { it.isShowing }.any { window ->
            window.descendants().filterIsInstance<JToolTip>().any { it.isShowing && rows.first().title in it.tipText }
        }
        robot.mouseMove(point.x, point.y)
        robot.mouseMove(point.x + 2, point.y)
        await { hasRemovedTitle() }
        val survivor = rows.last().copy()
        device.set(listOf(survivor))
        edt { model.refresh() }
        await { model.events.singleOrNull() === survivor }
        edt {
            assertFalse(hasRemovedTitle())
            assertEquals(1, list.model.size)
            assertTrue(list.isSelectionEmpty)
            assertFalse(dialog()!!.descendants().filterIsInstance<JButton>().single { it.text == "Select" }.isEnabled)
        }
        key(VK_ENTER)
        robot.waitForIdle()
        assertNull(edt { grid.selected })
        key(VK_DOWN)
        key(VK_ENTER)
        await { dialog() == null }
        assertSame(survivor, edt { grid.selected })
        assertEquals(0, writes)
    }
}
