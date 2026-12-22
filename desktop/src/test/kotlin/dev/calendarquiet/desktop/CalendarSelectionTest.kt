package dev.calendarquiet.desktop

import com.formdev.flatlaf.fonts.inter.FlatInterFont
import com.google.gson.Gson
import com.google.gson.JsonParser
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.*
import java.awt.event.InputEvent.BUTTON1_DOWN_MASK
import java.awt.event.KeyEvent.*
import java.awt.event.MouseEvent
import java.awt.font.TextHitInfo
import java.awt.font.TextLayout
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import javax.imageio.ImageIO
import javax.swing.*
import javax.swing.plaf.basic.BasicHTML

class CalendarSelectionTest {
    @get:Rule val folder = TemporaryFolder()
    private val monday = LocalDate.now().with(DayOfWeek.MONDAY).plusWeeks(1)
    private val start = monday.atTime(9, 0).gridTime()!!
    private val event = Appointment(LOCAL, "Private review", start, start + 60 * MINUTE)
    private lateinit var store: StateStore
    private lateinit var model: DesktopModel
    private lateinit var window: TimerWindow
    private lateinit var robot: Robot
    private val grid get() = window.contentPane.descendants().filterIsInstance<Timeline>().single()

    private fun <T> edt(block: () -> T): T {
        val task = FutureTask { runCatching(block) }
        SwingUtilities.invokeLater(task)
        return task.get(5, TimeUnit.SECONDS).getOrThrow()
    }

    private fun Container.descendants(): Sequence<Component> = sequence {
        for (c in components) {
            yield(c)
            if (c is Container) yieldAll(c.descendants())
        }
    }

    private fun buttons() = window.contentPane.descendants().filterIsInstance<JButton>().filter { it.isShowing }
    private fun dialog() = window.ownedWindows.filterIsInstance<JDialog>().singleOrNull { it.isShowing }

    private fun await(ready: () -> Boolean) {
        repeat(150) {
            if (edt(ready)) return
            Thread.sleep(25)
        }
        fail("Calendar did not settle. Dialog ${edt { dialog()?.title }}, buttons ${edt { buttons().map { it.text }.toList() }}")
    }

    private fun key(code: Int) {
        robot.keyPress(code)
        robot.keyRelease(code)
        robot.waitForIdle()
    }

    private fun command(code: Int) {
        val modifier = if (mac) VK_META else VK_CONTROL
        robot.keyPress(modifier)
        key(code)
        robot.keyRelease(modifier)
        robot.waitForIdle()
    }

    private fun click(point: Point) {
        robot.mouseMove(point.x, point.y)
        robot.mousePress(BUTTON1_DOWN_MASK)
        robot.mouseRelease(BUTTON1_DOWN_MASK)
        robot.waitForIdle()
    }

    private fun clickButton(match: (JButton) -> Boolean) = click(edt {
        val button = buttons().single(match)
        button.locationOnScreen.apply { translate(button.width / 2, button.height / 2) }
    })

    private fun clickDialogButton(text: String) = click(edt {
        val button = requireNotNull(dialog()).descendants().filterIsInstance<JButton>().single { it.text == text }
        button.locationOnScreen.apply { translate(button.width / 2, button.height / 2) }
    })

    private fun screenshot(name: String, target: Window = window) {
        val output = System.getenv("TIME_LEFT_GESTURE_EVIDENCE") ?: return
        ImageIO.write(robot.createScreenCapture(edt { target.bounds }), "png", File(output, "$name.png"))
    }

    private fun openTimer(items: List<Appointment>, dark: Boolean, focusMinutes: Int) {
        assumeTrue("Robot needs a dedicated test display",
            !GraphicsEnvironment.isHeadless() && System.getenv("TIME_LEFT_GESTURE_TESTS") == "1")
        robot = Robot().apply { autoDelay = 35 }
        store = StateStore(folder.root.toPath())
        store.save(DesktopState(timers = TimerState(focusMinutes = focusMinutes), dark = dark))
        savePrivate(store.directory.resolve("calendar.json"), Gson().toJson(mapOf("appointments" to items)))
        model = DesktopModel(store)
        edt {
            FlatInterFont.installBasic()
            FlatInterFont.installSemiBold()
            installAppearance(dark)
            window = TimerWindow(model).apply { showWindow() }
        }
        robot.waitForIdle()
    }

    private fun openWeek(items: List<Appointment>, small: Boolean = false, dark: Boolean = false, focusMinutes: Int = 17) {
        openTimer(items, dark, focusMinutes)
        clickButton { it.text == "Open calendar" }
        if (small) edt { window.size = window.minimumSize; window.validate() }
        robot.waitForIdle()
        clickButton { it.toolTipText == "Next (→)" }
        edt { (grid.parent as JViewport).viewPosition = Point(0, 8 * ui(64)) }
        robot.waitForIdle()
    }

    @After fun close() {
        if (::robot.isInitialized) {
            robot.mouseRelease(BUTTON1_DOWN_MASK)
            robot.keyRelease(if (mac) VK_META else VK_CONTROL)
        }
        if (::window.isInitialized) edt {
            window.dispose()
            installAppearance(false)
        }
    }

    private fun mondayMorning() = edt {
        grid.locationOnScreen.apply {
            translate(ui(57) + (grid.width - ui(57)) / 14, (9 * 60 + 15) * ui(64) / 60)
        }
    }

    private fun clickMondayMorning() = click(mondayMorning())

    private fun dragMonday(hour: Int, minute: Int, days: Int, minutes: Int) {
        val column = edt { (grid.width - ui(57)) / 7 }
        val p = edt { grid.locationOnScreen.apply {
            translate(ui(57) + column / 2, (hour * 60 + minute) * ui(64) / 60)
        } }
        robot.mouseMove(p.x, p.y)
        robot.mousePress(BUTTON1_DOWN_MASK)
        robot.mouseMove(p.x + days * column, p.y + minutes * ui(64) / 60)
        robot.mouseRelease(BUTTON1_DOWN_MASK)
        robot.waitForIdle()
    }

    private fun saveLocal(count: Int): List<Appointment> {
        command(VK_ENTER)
        await { dialog() == null && model.schedule.canUndo && model.schedule.events.size == count }
        val rows = edt { model.schedule.events }
        val json = JsonParser.parseString(Files.readString(store.directory.resolve("calendar.json"))).asJsonObject
        assertEquals(rows, Gson().fromJson(json["appointments"], Array<Appointment>::class.java).toList())
        return rows
    }

    @Test fun editorHintVisibleWhenCreating() = checkEditorHint("New event")
    @Test fun editorHintVisibleWhenEditing() = checkEditorHint("Edit event")
    @Test fun editorHintVisibleWhenDuplicating() = checkEditorHint("Duplicate event")
    @Test fun editorHintReachableWithTheWheelInAShortDialog() = checkEditorHint("New event", short = true)

    private fun checkEditorHint(title: String, short: Boolean = false) {
        openWeek(listOf(event))
        clickMondayMorning()
        when (title) {
            "New event" -> key(VK_N)
            "Edit event" -> key(VK_E)
            "Duplicate event" -> command(VK_D)
        }
        await { dialog()?.title == title && dialog()?.focusOwner is JTextField }
        val editor = edt { requireNotNull(dialog()) }
        if (short) {
            edt { editor.size = editor.minimumSize }
            robot.waitForIdle()
            val point = edt {
                val scroll = editor.descendants().filterIsInstance<JScrollPane>().single()
                assertTrue(scroll.verticalScrollBar.isShowing)
                scroll.locationOnScreen.apply { translate(scroll.width / 2, scroll.height / 2) }
            }
            robot.mouseMove(point.x, point.y)
            robot.mouseWheel(12)
        }
        robot.waitForIdle()
        screenshot("hint-" + if (short) "short" else title.substringBefore(' '), editor)
        edt {
            val hint = editor.descendants().filterIsInstance<JLabel>().single {
                it.text.contains("YYYY-MM-DD") && it.text.contains("HH:mm") && it.text.contains(ZoneId.systemDefault().id)
            }
            assertTrue("$title at ${editor.size} shows ${hint.visibleRect} of ${hint.size} for '${hint.text}'",
                hint.isShowing && hint.visibleRect.size == hint.size && hint.height >= hint.preferredSize.height &&
                    hint.width >= hint.preferredSize.width)
            for (name in listOf("Save", "Cancel")) {
                val button = editor.descendants().filterIsInstance<JButton>().single { it.text == name }
                assertTrue("$title clipped $name", button.isShowing && button.visibleRect.size == button.size)
            }
        }
        key(VK_ESCAPE)
        await { dialog() == null }
    }

    @Test fun localEditorCreateSelectsThePersistedRowAndEnablesFocus() {
        openWeek(emptyList(), small = true)
        dragMonday(9, 0, days = 0, minutes = 60)
        await { dialog()?.title == "New event" && dialog()?.isFocused == true }
        listOf(VK_S, VK_T, VK_U, VK_D, VK_I, VK_O).forEach(::key)
        val saved = saveLocal(1).single()
        assertEquals("studio", saved.title)
        assertEquals(start, saved.start)
        screenshot("local-create")
        assertSame("Create lost the saved appointment", saved, edt { grid.selected })
        key(VK_F)
        await { window.rootPane.defaultButton?.text == "Pause" }
        assertEquals(TimerKind.FOCUS, store.load().timers.active?.kind)
    }

    @Test fun localEditorCancelAfterDraggingEmptyTimeKeepsThePreviousSelection() {
        openWeek(listOf(event), small = true)
        clickMondayMorning()
        val selected = edt { grid.selected }
        assertEquals(event, selected)
        dragMonday(10, 30, days = 0, minutes = 30)
        await { dialog()?.title == "New event" && dialog()?.isFocused == true }
        key(VK_ESCAPE)
        await { dialog() == null }
        assertSame("Cancel lost the previous selection", selected, edt { grid.selected })
        assertEquals(listOf(event), edt { model.schedule.events })
        assertFalse(edt { model.schedule.canUndo })
    }

    @Test fun localEditorCopyEditsTheNewOccurrenceAndKeepsItOnCancelUntilUndo() {
        openWeek(listOf(event))
        clickMondayMorning()
        command(VK_D)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        val rows = saveLocal(2)
        assertTrue(event in rows)
        val copy = rows.single { it.id != event.id }
        assertEquals(event.adjust(days = 1).start, copy.start)
        screenshot("local-copy")
        key(VK_E)
        await { dialog()?.title == "Edit event" && dialog()?.isFocused == true }
        val date = edt { dialog()!!.descendants().filterIsInstance<JTextField>().elementAt(1).text }
        key(VK_ESCAPE)
        await { dialog() == null }
        assertEquals("E edited the wrong occurrence after Duplicate", monday.plusDays(1).toString(), date)
        assertSame(copy, edt { grid.selected })
        command(VK_Z)
        await { !model.schedule.working && model.schedule.events == listOf(event) }
        assertNull(edt { grid.selected })
    }

    @Test fun localEditorEditSelectsTheChangedTime() {
        openWeek(listOf(event))
        clickMondayMorning()
        key(VK_E)
        await { dialog()?.title == "Edit event" && dialog()?.isFocused == true }
        clickDialogButton("+15 min")
        val saved = saveLocal(1).single()
        assertEquals(event.adjust(15), saved)
        screenshot("local-edit")
        assertSame("Edit lost the updated occurrence", saved, edt { grid.selected })
    }

    @Test fun localEditorOpeningShortcutCannotTypeIntoTheFocusedField() {
        openWeek(listOf(event))
        clickMondayMorning()
        for (code in listOf(VK_E, VK_N, VK_C, VK_L)) {
            // Hold the opening letter through key repeat, then type normally in the focused field.
            robot.keyPress(code)
            try { robot.delay(950) } finally { robot.keyRelease(code) }
            await { dialog()?.focusOwner is JTextField }
            val field = edt { dialog()!!.focusOwner as JTextField }
            assertEquals("The opening shortcut entered text", if (code == VK_E) event.title else "", edt { field.text })
            key(VK_F)
            assertEquals("f", edt { field.text })
            key(VK_ESCAPE)
            await { dialog() == null && grid.isFocusOwner }
            assertEquals(event, edt { grid.selected })
            assertNull(store.load().timers.active)
        }
    }

    @Test fun localEditorCopyOutsideWeekRevealsTheNewMondayInWeekView() {
        val sunday = event.adjust(days = 6)
        openWeek(listOf(sunday), small = true)
        key(VK_CLOSE_BRACKET)
        await { grid.selected == sunday }
        edt { (grid.parent as JViewport).viewPosition = Point(0, 15 * ui(64)) }
        clickButton { it.text.startsWith("Copy") }
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        val copy = saveLocal(2).single { it.id != sunday.id }
        assertEquals(event.adjust(days = 7).start, copy.start)
        screenshot("local-copy-next-week")
        assertSame("Copy did not follow Sunday into next week", copy, edt { grid.selected })
        assertTrue(edt { buttons().single { it.text == "Week" }.isSelected })
        assertTrue("Saved time out of view", edt { grid.visibleRect.contains(ui(80), 9 * ui(64) + ui(16)) })
        clickMondayMorning()
        assertSame(copy, edt { grid.selected })
    }

    private fun moveWhile(interrupt: () -> Unit): Appointment? {
        // Queue the later interaction on the EDT before the real local writer can post its completion.
        var intervened = false
        var selection: Appointment? = null
        edt {
            val schedule = model.schedule
            val update = schedule.onChange
            schedule.onChange = {
                update()
                if (schedule.working) {
                    schedule.onChange = update
                    SwingUtilities.invokeLater {
                        interrupt()
                        selection = grid.selected
                        intervened = schedule.working
                    }
                }
            }
        }
        dragMonday(9, 30, days = 1, minutes = 0)
        await { model.schedule.canUndo && event.adjust(days = 1) in model.schedule.events }
        assertTrue("Interaction must precede the save callback", intervened)
        return selection
    }

    @Test fun delayedLocalMoveDoesNotReplaceANewerSelection() {
        val other = event.adjust(days = 3).copy(id = "other", title = "Other")
        openWeek(listOf(event, other))
        val selected = moveWhile {
            val panel = window.contentPane as CalendarPanel
            val next = panel.actionMap.get(KeyStroke.getKeyStroke(VK_CLOSE_BRACKET, 0))
            next.actionPerformed(java.awt.event.ActionEvent(panel, 0, "next"))
        }
        assertEquals(other, selected)
        assertSame("Move replaced the newer selection", selected, edt { grid.selected })
    }

    @Test fun delayedLocalMoveDoesNotFollowAfterNavigatingAwayAndBack() {
        openWeek(listOf(event))
        val selected = moveWhile {
            buttons().single { it.toolTipText == "Next (→)" }.doClick(0)
            buttons().single { it.toolTipText == "Previous (←)" }.doClick(0)
        }
        assertNull(selected)
        assertNull("Move followed after week navigation", edt { grid.selected })
    }

    @Test fun delayedLocalMoveDoesNotFollowAfterBrowsingAnotherMonth() {
        openWeek(listOf(event))
        moveWhile { buttons().single { it.toolTipText == "Next month" }.doClick(0) }
        assertNull("Move followed after browsing the next month", edt { grid.selected })
    }

    @Test fun delayedLocalMoveDoesNotFollowAcrossATimerRoundTrip() {
        openWeek(listOf(event))
        moveWhile {
            buttons().single { it.text.startsWith("‹") && "Timer" in it.text }.doClick(0)
            buttons().single { it.text == "Open calendar" }.doClick(0)
        }
        assertNull("Move followed after leaving the calendar", edt { grid.selected })
    }

    @Test fun delayedLocalMoveDoesNotFollowAfterHidingAndReopeningTheWindow() {
        openWeek(listOf(event))
        moveWhile {
            window.isVisible = false
            window.showWindow()
        }
        assertNull("Move followed after the window was hidden", edt { grid.selected })
    }

    @Test fun selectedEventOffersFocusAndStartsAPrivateSessionWithTheSavedPreset() {
        openWeek(listOf(event), small = true)
        clickMondayMorning()
        assertEquals(event, edt { grid.selected })
        clickButton { it.text == "Day" }
        assertEquals(event, edt { grid.selected })
        screenshot("selected-day")
        edt {
            val focus = buttons().singleOrNull { it.text.startsWith("Start focus") }
            val actions = buttons().map { it.text }.filter { it.isNotBlank() && it.toIntOrNull() == null }.toList()
            assertNotNull("No Start focus for ${event.period()} in ${window.size}. Visible buttons $actions", focus)
            requireNotNull(focus)
            assertTrue(focus.text, focus.isEnabled && "17 min" in focus.text)
            assertTrue("Clipped focus action ${focus.visibleRect} of ${focus.bounds}",
                focus.visibleRect.size == focus.size && focus.width >= focus.preferredSize.width && focus.height >= ui(48))
        }
        clickButton { it.text.startsWith("Start focus") }
        await { window.contentPane !is CalendarPanel && window.rootPane.defaultButton?.text == "Pause" }
        val timers = store.load().timers
        val timer = requireNotNull(timers.active)
        assertEquals(TimerKind.FOCUS, timer.kind)
        assertEquals("Focus", timer.title)
        assertEquals(17 * MINUTE, timer.durationMillis)
        assertNull(timer.plannedBreakMinutes)
        assertEquals(17, timers.focusMinutes)
    }

    @Test fun keyboardFocusIsLegibleOnLightCalendar() = checkKeyboardFocus(dark = false)
    @Test fun keyboardFocusIsLegibleOnDarkCalendar() = checkKeyboardFocus(dark = true)

    private fun checkKeyboardFocus(dark: Boolean) {
        openWeek(listOf(event), small = true, dark = dark)
        key(VK_CLOSE_BRACKET)
        await { grid.selected == event && grid.isFocusOwner }
        key(VK_TAB)
        key(VK_TAB)
        await { buttons().any { it.isFocusOwner && it.text.startsWith("Copy") } }
        key(VK_SPACE)
        await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
        key(VK_ESCAPE)
        await { dialog() == null && grid.isFocusOwner }
        assertEquals(event, edt { grid.selected })
        assertEquals(listOf(event), edt { model.schedule.events })

        val problems = mutableListOf<String>()
        fun activate(name: String) {
            val action = edt { buttons().single { it.text.startsWith(name) } }
            val bounds = edt {
                assertTrue("Clipped $name at ${action.bounds}", action.visibleRect.size == action.size &&
                    action.height >= ui(48) && action.width >= action.preferredSize.width)
                Rectangle(action.locationOnScreen, action.size)
            }
            val idle = robot.createScreenCapture(bounds)
            key(VK_TAB)
            await { action.isFocusOwner }
            val focused = robot.createScreenCapture(bounds)
            screenshot("keyboard-${if (dark) "dark" else "light"}-${name.substringBefore(' ')}")
            // FlatLaf can paint a different fill on focus without changing JButton.background.
            val w = focused.width
            val h = focused.height
            val colors = focused.getRGB(w / 8, h / 4, w * 3 / 4, h / 2, null, 0, w * 3 / 4)
                .asSequence().groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
            val fill = Color(colors.first().key)
            val contrast = colors.take(2).maxOf { Color(it.key).contrast(fill) }
            if (contrast < 4.5) problems += "$name text contrast $contrast on $fill"
            val outline = (0 until ui(3)).any { y ->
                val edge = Color(focused.getRGB(w / 2, y))
                edge != fill && edge.contrast(Color(idle.getRGB(w / 2, y))) >= 3
            }
            if (!outline) problems += "$name has no distinct keyboard focus outline"
            key(VK_SPACE)
            await { window.rootPane.defaultButton?.text == "Pause" }
        }
        activate("Start focus")
        val running = requireNotNull(store.load().timers.active)
        assertEquals(17 * MINUTE, running.durationMillis)
        command(VK_2)
        await { window.contentPane is CalendarPanel && grid.selected == event && grid.isFocusOwner }
        activate("View timer")
        assertEquals(running, store.load().timers.active)
        assertTrue(problems.joinToString(), problems.isEmpty())
    }

    @Test fun agendaTitleAfterFocusFitsBesideEdit() =
        checkAgendaTitle("Project brief · مرور طرح و برنامه هفته آینده", "mixed")

    @Test fun agendaTitleAfterFocusKeepsPersianLegible() =
        checkAgendaTitle("بررسی برنامه و تصمیم‌های گروه در جلسه هفته آینده", "persian")

    @Test fun agendaTitleAfterFocusPreservesJoinedEmojiAndCombiningMarks() =
        checkAgendaTitle("👩🏽‍💻e\u0301".repeat(14), "emoji")

    private val literal = "<html><b>Team & plan</b> · مرور"

    @Test fun agendaTitleAfterFocusKeepsMarkupLiteral() = checkAgendaTitle(literal, "literal")

    private fun checkAgendaTitle(title: String, capture: String) {
        val now = System.currentTimeMillis()
        val live = Appointment(LOCAL, title, now - 15 * MINUTE, now + 65 * MINUTE)
        openWeek(listOf(live), small = true)
        edt { (window.contentPane as CalendarPanel).reveal(live) }
        await { grid.selected == live && buttons().any { it.text.startsWith("Start focus") } }
        key(VK_F)
        await { window.contentPane !is CalendarPanel && window.rootPane.defaultButton?.text == "Pause" }
        robot.waitForIdle()
        screenshot("agenda-$capture")
        fun checkRow() = edt {
            val edit = buttons().single { it.text == "Edit" }
            val label = edit.parent.components.filterIsInstance<JLabel>().single { it.toolTipText.orEmpty().contains(title) }
            assertTrue("Clipped Edit ${edit.visibleRect} of ${edit.bounds}",
                edit.visibleRect.size == edit.size && edit.width >= edit.preferredSize.width)
            assertFalse("Title ${label.bounds} overlaps Edit ${edit.bounds}", label.bounds.intersects(edit.bounds))
            assertFittedLabel(label, title)
            assertPlainTip(label, title)
        }
        checkRow()
        for (width in listOf(790, 1310)) {
            edt {
                window.setSize(minOf(ui(width), window.usableBounds().width), window.height)
                window.setLocationRelativeTo(null)
            }
            robot.waitForIdle()
            checkRow()
        }
    }

    private fun assertFittedLabel(label: JLabel, full: String) {
        val metrics = label.getFontMetrics(label.font)
        val text = Rectangle()
        val visible = SwingUtilities.layoutCompoundLabel(label, metrics, label.text, label.icon,
            label.verticalAlignment, label.horizontalAlignment, label.verticalTextPosition, label.horizontalTextPosition,
            label.visibleRect, Rectangle(), text, label.iconTextGap)
        assertTrue("Empty calendar label for '$full'", visible.isNotBlank())
        // Font metrics include leading. Only ink outside the visible line is clipped.
        val ink = TextLayout(visible, label.font, metrics.fontRenderContext)
            .getPixelBounds(null, text.x.toFloat(), (text.y + metrics.ascent).toFloat())
        val prefix = visible.removeSuffix("…")
        val fits = metrics.stringWidth(visible) <= label.visibleRect.width && label.visibleRect.contains(ink)
        val complete = visible == full || metrics.stringWidth(full) > label.visibleRect.width &&
            visible.endsWith("…") && prefix.isNotEmpty() && full.startsWith(prefix) &&
            Pattern.compile("\\X").matcher(full).results().anyMatch { it.end() == prefix.length }
        assertTrue("'${label.text}' needs ${metrics.stringWidth(label.text)} px in ${label.visibleRect}, Swing lays out '$visible' at $ink",
            fits && complete && visible == label.text)
        assertNull(label.getClientProperty(BasicHTML.propertyKey))
        assertTrue("Missing full accessible name", full in label.accessibleContext.accessibleName.orEmpty())
    }

    private fun assertPlainTip(component: JComponent, full: String, text: String? = component.toolTipText) {
        assertTrue("Incomplete tooltip '$text'", full in text.orEmpty())
        val tip = component.createToolTip().apply { tipText = text }
        assertNull("Tooltip parsed '$text' as HTML", tip.getClientProperty(BasicHTML.propertyKey))
        if ("مرور" in full) assertPersianGlyphs(tip.font)
    }

    @Test fun calendarTextInNarrowGridKeepsTheEventTooltipLiteral() {
        openWeek(listOf(event.copy(title = literal)), small = true)
        clickMondayMorning()
        edt { assertPlainTip(grid, literal) }
    }

    @Test fun mixedTitleKeepsAHyphenatedNumberInReadingOrder() = checkMixedTitle("24-2")

    @Test fun mixedTitleKeepsAnIsoDateInReadingOrder() = checkMixedTitle("2026-12-24")

    @Test fun mixedTitleKeepsASlashSeparatedNumberInReadingOrder() = checkMixedTitle("24/2")

    private fun checkMixedTitle(token: String) {
        val item = event.copy(title = "Design critique · طرح و مرور برنامه · $token")
        openWeek(listOf(item))
        clickMondayMorning()
        key(VK_D)
        await { grid.selected == item && grid.isFocusOwner }
        screenshot("mixed-day-" + token.replace('/', '_'))
        val positions = edt {
            val footer = window.contentPane.descendants().filterIsInstance<CalendarActions>().single()
            val title = footer.components.filterIsInstance<JLabel>().single {
                item.title in it.accessibleContext.accessibleName.orEmpty()
            }
            val metrics = title.getFontMetrics(title.font)
            val visible = SwingUtilities.layoutCompoundLabel(title, metrics, title.text, title.icon,
                title.verticalAlignment, title.horizontalAlignment, title.verticalTextPosition, title.horizontalTextPosition,
                title.visibleRect, Rectangle(), Rectangle(), title.iconTextGap)
            // Measure actual glyph positions. Logical string equality alone misses 24-2 rendered as 2-24.
            val layout = TextLayout(visible, title.font, metrics.fontRenderContext)
            val digits = visible.indices.filter { visible[it].isDigit() }
            assertEquals(token.filter { it.isDigit() }, digits.map { visible[it] }.joinToString(""))
            digits.map { layout.getCaretInfo(TextHitInfo.leading(it))[0] }
        }
        key(VK_E)
        await { dialog()?.title == "Edit event" && dialog()?.isFocused == true }
        assertEquals(item.title, edt { dialog()!!.descendants().filterIsInstance<JTextField>().first().text })
        clickDialogButton("+15 min")
        val saved = saveLocal(1).single()
        assertEquals(item.adjust(15), saved)
        assertSame(saved, edt { grid.selected })
        assertTrue("Selected title $token has digit x positions $positions after exact editor and storage round trip",
            positions.zipWithNext().all { (left, right) -> left < right })
    }

    @Test fun calendarTextInNarrowFooterKeepsTheFullLiteralTitleAndTime() {
        val item = event.copy(title = literal + " · مرور طرح و برنامه هفته آینده 👩🏽‍💻".repeat(3))
        openWeek(listOf(item), small = true)
        clickMondayMorning()
        screenshot("literal-footer")
        edt {
            val footer = window.contentPane.descendants().filterIsInstance<CalendarActions>().single()
            val labels = footer.components.filterIsInstance<JLabel>()
            val title = labels.single { item.title in it.toolTipText.orEmpty() }
            assertFittedLabel(title, item.title)
            assertFalse(labels.any { it !== title && it.bounds.intersects(title.bounds) })
            assertTrue(item.period() in title.accessibleContext.accessibleName)
            assertPlainTip(title, item.title)
        }
    }

    @Test fun calendarTextInCrowdedChooserKeepsTheEventTooltipLiteral() {
        val items = List(5) { event.copy(id = "event-$it", title = "$literal $it") }
        openWeek(items, small = true)
        clickMondayMorning()
        await { dialog()?.title == "Choose an event" }
        screenshot("literal-chooser", edt { dialog()!! })
        edt {
            val list = dialog()!!.descendants().filterIsInstance<JList<*>>().single()
            val cell = list.getCellBounds(0, 0)
            val hover = MouseEvent(list, MouseEvent.MOUSE_MOVED, 0, 0, cell.centerX.toInt(), cell.centerY.toInt(), 0, false)
            val name = list.accessibleContext.getAccessibleChild(0).accessibleContext.accessibleName
            assertTrue(items.first().title in name && items.first().period() in name)
            assertPlainTip(list, items.first().title, list.getToolTipText(hover))
        }
    }

    private fun openImportedAgenda(): String {
        val source = folder.newFile("<html><b>Studio · " + "مرور طرح گروه 👩🏽‍💻 ".repeat(4) + ".ics")
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(java.time.ZoneOffset.UTC)
        source.writeText("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:studio
            SUMMARY:Planning
            DTSTART:${stamp.format(Instant.now().plusSeconds(3600))}
            DURATION:PT1H
            END:VEVENT
            END:VCALENDAR
        """.trimIndent())
        openWeek(emptyList(), small = true)
        edt { model.schedule.link(source.path) {} }
        await { !model.schedule.loading && model.schedule.events.singleOrNull()?.calendar == FILE }
        command(VK_1)
        await { buttons().any { it.text == "Details" } }
        robot.waitForIdle()
        return source.name
    }

    @Test fun calendarTextInAgendaFitsALongCalendarNameAfterTheTimes() {
        val source = openImportedAgenda()
        screenshot("literal-calendar-agenda")
        edt {
            val row = buttons().single { it.text == "Details" }.parent
            val context = row.components.filterIsInstance<JLabel>().single { source in it.toolTipText.orEmpty() }
            val item = model.schedule.events.single()
            assertTrue(time(item.start) in context.text && time(item.end) in context.text)
            assertFittedLabel(context, context.toolTipText)
            assertPlainTip(context, source)
        }
    }

    private fun openImportedEditor(): JComboBox<*> {
        val source = openImportedAgenda()
        clickButton { it.text == "Details" }
        await { dialog()?.title == "Event details" }
        robot.waitForIdle()
        return edt {
            val calendar = dialog()!!.descendants().filterIsInstance<JComboBox<*>>().single()
            assertEquals(source, (calendar.selectedItem as CalendarSource).name)
            calendar
        }
    }

    @Test fun calendarTextInEditorKeepsCalendarTooltipLiteral() {
        val calendar = openImportedEditor()
        edt { assertPlainTip(calendar, (calendar.selectedItem as CalendarSource).name) }
    }

    @Test fun calendarTextInEditorFitsTheSelectedSourceBeforeTheArrow() {
        val calendar = openImportedEditor()
        edt {
            val source = (calendar.selectedItem as CalendarSource).name
            val image = BufferedImage(calendar.width, calendar.height, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics()
            try { calendar.paint(graphics) } finally { graphics.dispose() }
            val label = calendar.renderer as JLabel
            val arrow = calendar.components.filterIsInstance<AbstractButton>().single()
            val space = arrow.x - calendar.insets.left
            val width = label.getFontMetrics(label.font).stringWidth(label.text)
            assertTrue("Calendar '${label.text}' needs $width px before the arrow at $space",
                width <= space && label.text.endsWith("…") && source.startsWith(label.text.dropLast(1)))
            assertEquals(source, calendar.accessibleContext.accessibleDescription)
        }
    }

    @Test fun calendarTextInEditorUsesAvailablePersianGlyphsForTheCalendar() {
        val calendar = openImportedEditor()
        screenshot("literal-calendar-editor", edt { dialog()!! })
        edt { assertPersianGlyphs((calendar.renderer as? JLabel)?.font ?: calendar.font) }
    }

    private fun assertPersianGlyphs(font: Font) {
        val script = "مرور طرح گروه"
        if (Font(Font.SANS_SERIF, Font.PLAIN, font.size).canDisplayUpTo(script) == -1) {
            assertEquals("Calendar renderer draws missing glyphs with $font", -1, font.canDisplayUpTo(script))
        }
    }

    @Test fun returningFromTimerKeepsTheSelectedOccurrenceAndScrollPosition() {
        openWeek(listOf(event), dark = true)
        clickMondayMorning()
        clickButton { it.text == "Day" }
        assertEquals(event, edt { grid.selected })
        val before = edt { grid.visibleRect.y }
        screenshot("before-timer")
        clickButton { it.text.startsWith("‹") && "Timer" in it.text }
        assertFalse(edt { window.contentPane is CalendarPanel })
        clickButton { it.text == "Open calendar" }
        screenshot("after-timer")
        assertTrue(edt { buttons().single { it.text == "Day" }.isSelected })
        assertEquals("Returning to the same day cleared the selection", event, edt { grid.selected })
        assertEquals(before, edt { grid.visibleRect.y })
    }

    @Test fun returningFromTimerKeepsTheLastHourInPlaceInANarrowWindow() {
        val late = event.copy(start = monday.atTime(23, 55).gridTime()!!, end = monday.plusDays(1).midnight())
        openWeek(listOf(late), small = true)
        key(VK_CLOSE_BRACKET)
        await { grid.selected == late }
        val before = edt { grid.visibleRect }
        assertEquals(edt { grid.height }, before.y + before.height)
        clickButton { it.text.startsWith("‹") && "Timer" in it.text }
        clickButton { it.text == "Open calendar" }
        assertEquals(late, edt { grid.selected })
        assertEquals("The calendar moved away from the last hour on return", before, edt { grid.visibleRect })
    }

    @Test fun adjacentFiveMinuteEventsHaveSeparateUsableTargetsOrOneSharedTarget() = edt {
        val items = List(4) { i ->
            val from = start + i * 5 * MINUTE
            Appointment(LOCAL, "Check $i", from, from + 5 * MINUTE)
        }
        // Observe the actual event rectangles sent to Swing, without reimplementing the layout math.
        val targets = mutableListOf<Rectangle>()
        val timeline = Timeline({}, {}, { _, _ -> }, {})
        val viewport = object : JViewport() {
            override fun scrollRectToVisible(rect: Rectangle) { targets += Rectangle(rect) }
        }
        viewport.view = timeline
        timeline.setSize(ui(470), timeline.preferredSize.height)
        timeline.showDays(monday, 1, items, emptyList())
        items.forEach(timeline::reveal)
        assertEquals(items.size, targets.size)
        val distinct = targets.distinct()
        assertTrue("Five-minute targets overlap or are too small to read and select: $targets",
            distinct.all { it.height >= ui(32) && it.width >= ui(32) } &&
                distinct.indices.all { i -> distinct.take(i).none { it.intersects(distinct[i]) } })
    }

    @Test fun crowdedWeekOffersEveryOccurrenceAndLetsTheKeyboardSelectOneWithoutEditing() {
        val items = List(5) { event.copy(id = "review-$it", title = "Review $it") }
        openWeek(items, small = true)
        screenshot("crowded-count")
        clickMondayMorning()
        screenshot("crowded-week")
        edt {
            val list = window.ownedWindows.filter { it.isShowing }.asSequence()
                .flatMap { it.descendants() }.filterIsInstance<JList<*>>().singleOrNull { it.isShowing }
            assertNotNull("Expected a choice of five events. A single click selected ${grid.selected?.title}", list)
            requireNotNull(list)
            assertEquals(items.size, list.model.size)
            val rows = List(list.model.size) { list.accessibleContext.getAccessibleChild(it).accessibleContext.accessibleName }
            for (item in items) {
                assertTrue("Missing title, source or time in $rows", rows.any {
                    item.title in it && "On this device" in it && time(item.start) in it && time(item.end) in it
                })
            }
        }
        key(VK_DOWN)
        key(VK_ENTER)
        assertEquals(items[1], edt { grid.selected })
        assertFalse("Selecting an occurrence opened an editor", edt { window.ownedWindows.any { it.isShowing } })
    }

    @Test fun allDayPickerSelectsBeforeCopyAndCancelAndUndoLeaveTheOriginalsAlone() {
        val items = List(2) { i -> Appointment(LOCAL, "Studio $i", monday.midnight(), monday.plusDays(2).midnight(),
            allDay = true) }
        openWeek(items, small = true, dark = true)
        click(edt { grid.header.locationOnScreen.apply {
            translate(ui(57) + (grid.width - ui(57)) / 14, grid.header.height - ui(20))
        } })
        await { dialog()?.isFocused == true }
        key(VK_DOWN)
        key(VK_ENTER)
        await { dialog() == null && grid.selected == items[1] }
        val scroll = edt { grid.visibleRect.y }
        screenshot("all-day-selected")
        repeat(2) { attempt ->
            clickButton { it.text.startsWith("Copy") }
            await { dialog()?.title == "Duplicate event" && dialog()?.isFocused == true }
            edt {
                val fields = dialog()!!.descendants().filterIsInstance<JTextField>().toList()
                assertEquals(items[1].title, fields[0].text)
                assertEquals(monday.plusDays(1).toString(), fields[1].text)
                assertEquals(monday.plusDays(2).toString(), fields[3].text)
                assertFalse(fields[2].isEnabled || fields[4].isEnabled)
            }
            if (attempt == 0) {
                key(VK_ESCAPE)
                await { dialog() == null }
                assertEquals(scroll, edt { grid.visibleRect.y })
                assertEquals(items[1], edt { grid.selected })
                assertEquals(items, edt { model.schedule.events })
            }
        }
        clickDialogButton("Next day")
        screenshot("copy-draft")
        robot.keyPress(if (mac) VK_META else VK_CONTROL)
        repeat(2) { key(VK_S) }
        robot.keyRelease(if (mac) VK_META else VK_CONTROL)
        await { dialog() == null && model.schedule.canUndo }
        val copy = edt { (model.schedule.events - items.toSet()).single() }
        assertTrue(copy.allDay)
        assertEquals(items[1].title, copy.title)
        assertNotEquals(items[1].id, copy.id)
        assertEquals(monday.plusDays(2).midnight(), copy.start)
        assertEquals(monday.plusDays(4).midnight(), copy.end)
        clickButton { it.text == "Undo local" }
        await { !model.schedule.working && model.schedule.events == items }
    }

    @Test fun fiveMinuteTargetsCanBePickedInWeekAndIndividuallyInDayWithoutEditingOnScroll() {
        val items = listOf("Design · طراحی", "Check-up", "Studio call", "Quick sync").mapIndexed { i, title ->
            Appointment(LOCAL, title, start + i * 5 * MINUTE, start + (i + 1) * 5 * MINUTE)
        }
        openWeek(items, small = true)
        clickMondayMorning()
        await { dialog()?.isFocused == true }
        key(VK_DOWN)
        key(VK_ENTER)
        await { grid.selected == items[1] && dialog() == null }
        clickButton { it.text == "Day" }
        screenshot("short-day")
        for ((i, item) in items.withIndex()) {
            val point = edt { grid.locationOnScreen.apply {
                translate(ui(57) + (grid.width - ui(57)) * (2 * i + 1) / 8, (9 * 60 + i * 5 + 12) * ui(64) / 60)
            } }
            click(point)
            assertEquals(item, edt { grid.selected })
            assertTrue(edt { grid.accessibleContext.accessibleDescription.contains(item.period()) })
        }
        val top = edt { grid.visibleRect.y }
        robot.mousePress(BUTTON1_DOWN_MASK)
        robot.mouseWheel(1)
        robot.mouseRelease(BUTTON1_DOWN_MASK)
        robot.waitForIdle()
        assertNotEquals(top, edt { grid.visibleRect.y })
        assertNull(edt { dialog() })
        assertEquals(items, edt { model.schedule.events })
        assertFalse(edt { model.schedule.canUndo })
    }

    private fun holdWriter(action: () -> Unit) {
        val waiting = CountDownLatch(1)
        val release = CountDownLatch(1)
        model.session.storage.execute {
            waiting.countDown()
            check(release.await(8, TimeUnit.SECONDS))
        }
        assertTrue(waiting.await(3, TimeUnit.SECONDS))
        try { action() } finally { release.countDown() }
        model.session.change { state, _ -> state }.get(3, TimeUnit.SECONDS)
        robot.waitForIdle()
    }

    private fun linkOccurrence(at: Long): File {
        val source = folder.newFile("appointment.ics")
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(java.time.ZoneOffset.UTC)
        source.writeText("""
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:held-occurrence
            SUMMARY:${event.title}
            DTSTART:${stamp.format(Instant.ofEpochMilli(at))}
            DURATION:PT1H
            END:VEVENT
            END:VCALENDAR
        """.trimIndent())
        edt { model.schedule.link(source.path) {} }
        await { !model.schedule.working && !model.schedule.loading && model.schedule.events.singleOrNull()?.calendar == FILE }
        return source
    }

    private fun removeOccurrence(source: File) {
        source.writeText("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nEND:VCALENDAR\r\n")
        edt { model.schedule.refresh() }
        await { !model.schedule.loading && model.schedule.issue == null && model.schedule.events.isEmpty() }
    }

    @Test fun stationaryReleaseUsesTheRefreshedOccurrenceForFocus() = releaseAfterRead(deleted = false)

    @Test fun stationaryReleaseCannotReopenADeletedOccurrence() = releaseAfterRead(deleted = true)

    private fun releaseAfterRead(deleted: Boolean) {
        openWeek(emptyList())
        val source = linkOccurrence(start)
        val before = source.readText()
        val pressed = edt { model.schedule.events.single() }
        val point = mondayMorning()
        robot.mouseMove(point.x, point.y)
        robot.mousePress(BUTTON1_DOWN_MASK)
        fun ready() = buttons().any { it.isEnabled && it.text.startsWith("Start focus") }
        try {
            await { grid.selected === pressed && ready() }
            if (deleted) removeOccurrence(source) else {
                edt { model.schedule.refresh() }
                await { !model.schedule.loading && model.schedule.events.single() !== pressed }
                edt {
                    assertEquals(pressed, model.schedule.events.single())
                    assertSame(model.schedule.events.single(), grid.selected)
                    assertTrue(ready())
                }
            }
        } finally { robot.mouseRelease(BUTTON1_DOWN_MASK) }
        robot.waitForIdle()
        assertNull(edt { dialog() })
        assertNull(store.load().timers.active)
        assertFalse(edt { model.schedule.canUndo })
        if (deleted) {
            assertNull(edt { grid.selected })
            assertFalse(edt { ready() })
        } else {
            screenshot("release-after-refresh")
            assertEquals(before, source.readText())
            edt {
                assertSame("A stationary release reselected the obsolete instance. Start focus available=${ready()}",
                    model.schedule.events.single(), grid.selected)
                assertTrue(ready())
            }
            key(VK_F)
            await { window.rootPane.defaultButton?.text == "Pause" }
            assertEquals(TimerKind.FOCUS, store.load().timers.active?.kind)
        }
    }

    @Test fun timeThisEventCannotCommitAnOccurrenceDeletedWhileQueued() =
        queuedEventCountdown(details = true, deleteWhileQueued = true)

    @Test fun agendaCountdownCannotCommitAnOccurrenceDeletedWhileQueued() =
        queuedEventCountdown(details = false, deleteWhileQueued = true)

    @Test fun timeThisEventKeepsTheAuthorizedTitleAndFixedDeadlineAfterCommit() =
        queuedEventCountdown(details = true, deleteWhileQueued = false)

    @Test fun agendaCountdownKeepsTheAuthorizedTitleAndFixedDeadlineAfterCommit() =
        queuedEventCountdown(details = false, deleteWhileQueued = false)

    private fun queuedEventCountdown(details: Boolean, deleteWhileQueued: Boolean) {
        openWeek(emptyList())
        val source = linkOccurrence(System.currentTimeMillis() - 10 * MINUTE)
        val item = edt { model.schedule.events.single() }
        if (details) {
            edt { (window.contentPane as CalendarPanel).reveal(item) }
            await { grid.selected == item && grid.isFocusOwner }
            key(VK_ENTER)
            await { dialog()?.title == "Event details" && dialog()?.isFocused == true }
        } else {
            command(VK_1)
            await { buttons().any { it.text.startsWith("Time event until") } }
        }
        holdWriter {
            if (details) clickDialogButton("Time this event")
            else clickButton { it.text.startsWith("Time event until") }
            await { dialog() == null && window.rootPane.defaultButton?.isEnabled == false }
            assertNull(store.load().timers.active)
            if (deleteWhileQueued) removeOccurrence(source)
        }
        val active = store.load().timers.active
        if (deleteWhileQueued) {
            screenshot(if (details) "deleted-details-countdown" else "deleted-agenda-countdown")
            val savedTitle = item.title in Files.readString(store.directory.resolve("timer.properties"))
            assertTrue("Deleted occurrence committed as ${active?.kind}, title persisted=$savedTitle",
                active == null && !savedTitle)
        } else {
            assertEquals(TimerKind.EVENT, active?.kind)
            assertEquals(item.title, active?.title)
            assertEquals(item.end, active?.endsAt)
            removeOccurrence(source)
            assertEquals(active, store.load().timers.active)
        }
    }

    @Test fun agendaFreeTimeStillCountsDownToTheNextStart() {
        val now = System.currentTimeMillis()
        val next = event.copy(start = now + 30 * MINUTE, end = now + 60 * MINUTE)
        openWeek(listOf(next))
        command(VK_1)
        await { buttons().any { it.text.startsWith("Free until") } }
        holdWriter { clickButton { it.text.startsWith("Free until") } }
        val active = store.load().timers.active
        assertEquals(TimerKind.FREE_TIME, active?.kind)
        assertEquals("Free time", active?.title)
        assertEquals(next.start, active?.endsAt)
    }

    @Test fun manualCountdownStillWorksWithoutAnyCalendarEvents() {
        openWeek(emptyList())
        command(VK_1)
        clickButton { it.text == "Count down to a time…" }
        await { dialog()?.title == "Count down to a time" && dialog()?.isFocused == true }
        holdWriter { clickDialogButton("OK") }
        val active = store.load().timers.active
        assertEquals(TimerKind.FREE_TIME, active?.kind)
        assertEquals("Free time", active?.title)
    }

    @Test fun keyboardFocusRejectsAClearedSelectionAndFastRepeatStartsOnlyOneTimer() {
        openWeek(listOf(event))
        clickMondayMorning()
        holdWriter {
            key(VK_F)
            await { buttons().any { it.text == "Starting…" && !it.isEnabled } }
            key(VK_F)
            key(VK_ESCAPE)
            assertNull(edt { grid.selected })
        }
        assertNull(store.load().timers.active)
        assertTrue(edt { window.contentPane is CalendarPanel })
        key(VK_CLOSE_BRACKET)
        assertEquals(event, edt { grid.selected })
        holdWriter { repeat(3) { key(VK_F) } }
        await { window.rootPane.defaultButton?.text == "Pause" }
        val running = requireNotNull(store.load().timers.active)
        assertEquals("Focus", running.title)
        assertEquals(17 * MINUTE, running.durationMillis)
        clickButton { it.text == "Open calendar" }
        assertEquals(event, edt { grid.selected })
        assertFalse(edt { buttons().any { it.text.startsWith("Start focus") } })
        key(VK_F)
        screenshot("active-event")
        clickButton { it.text == "View timer" }
        await { window.rootPane.defaultButton?.text == "Pause" }
        assertEquals(running, store.load().timers.active)
    }

    @Test fun queuedFocusCannotReplaceAPausedBreakFromAPeer() {
        openWeek(listOf(event))
        clickMondayMorning()
        holdWriter {
            model.session.change(incoming = true) { state, now ->
                val paused = state.start(TimerKind.BREAK, now, 7).togglePause(now)
                paused.copy(timers = paused.timers.copy(mirrored = true))
            }
            key(VK_F)
        }
        await { buttons().any { it.text == "View timer" } }
        assertTrue(edt { window.contentPane.descendants().filterIsInstance<JLabel>().any {
            it.isShowing && "Break paused" in it.text && "07:00" in it.text
        } })
        val timer = requireNotNull(store.load().timers.active)
        assertEquals(TimerKind.BREAK, timer.kind)
        assertTrue(timer.isPaused)
        assertEquals(event, edt { grid.selected })
    }

    @Test fun aPressedStartCannotTransferToAnotherSelection() {
        val later = event.copy(title = "Other", start = start + 75 * MINUTE, end = start + 120 * MINUTE, id = "other")
        openWeek(listOf(event, later), small = true)
        clickMondayMorning()
        val point = edt {
            val action = buttons().single { it.text.startsWith("Start focus") }
            action.locationOnScreen.apply { translate(action.width / 2, action.height / 2) }
        }
        robot.mouseMove(point.x, point.y)
        robot.mousePress(BUTTON1_DOWN_MASK)
        key(VK_CLOSE_BRACKET)
        assertEquals(later, edt { grid.selected })
        robot.mouseMove(point.x, point.y - ui(60))
        robot.mouseMove(point.x, point.y)
        robot.mouseRelease(BUTTON1_DOWN_MASK)
        robot.waitForIdle()
        model.session.change { state, _ -> state }.get(3, TimeUnit.SECONDS)
        assertNull("A press started a replacement event", store.load().timers.active)
    }

    @Test fun aFailedTimerSaveKeepsTheSelectionAvailableToRetry() {
        openWeek(listOf(event))
        clickMondayMorning()
        val path = store.directory.resolve("timer.properties")
        val before = Files.move(path, path.resolveSibling("previous"))
        Files.createDirectory(path)
        key(VK_F)
        await { window.contentPane.descendants().filterIsInstance<JLabel>().any {
            it.isShowing && "Timer not saved" in it.text
        } }
        assertEquals(event, edt { grid.selected })
        assertTrue(edt { buttons().single { it.text.startsWith("Start focus") }.isEnabled })
        Files.move(path, path.resolveSibling("blocked"))
        Files.move(before, path)
        assertNull(store.load().timers.active)
        key(VK_F)
        await { window.rootPane.defaultButton?.text == "Pause" }
        assertEquals("Focus", store.load().timers.active?.title)
    }

    @Test fun typingNewMinutesRetainsTheLaterRepeatedHourAndTheUntouchedEndInstant() {
        val savedZone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val late = Instant.parse("2026-11-01T06:15:00Z").toEpochMilli()
            val source = event.copy(start = late, end = late + 30 * MINUTE)
            openWeek(listOf(source))
            for (extra in listOf(0L, 37_250L)) {
                val item = source.copy(end = source.end + extra)
                if (extra != 0L) {
                    edt { model.schedule.editLocal(model.schedule.events, listOf(item)) {} }
                    await { !model.schedule.working && model.schedule.events == listOf(item) }
                }
                edt { (window.contentPane as CalendarPanel).reveal(item) }
                await { grid.selected == item && grid.isFocusOwner }
                assertTrue(edt { grid.accessibleContext.accessibleDescription.contains("UTC-05:00") })
                key(VK_ENTER)
                await { dialog()?.title == "Edit event" && dialog()?.isFocused == true }
                val field = edt { requireNotNull(dialog()).descendants().filterIsInstance<JTextField>()
                    .single { it.accessibleContext.accessibleName == "Start time" } }
                click(edt { field.locationOnScreen.apply { translate(field.width / 2, field.height / 2) } })
                listOf(VK_END, VK_BACK_SPACE, VK_BACK_SPACE, VK_2, VK_0).forEach(::key)
                assertEquals("01:20", edt { field.text })
                if (extra == 0L) screenshot("later-hour-edit")
                robot.keyPress(if (mac) VK_META else VK_CONTROL)
                key(VK_ENTER)
                robot.keyRelease(if (mac) VK_META else VK_CONTROL)
                await { dialog() == null && !model.schedule.working }
                val saved = edt { model.schedule.events.single() }
                assertEquals(late + 5 * MINUTE, saved.start)
                assertEquals(item.end, saved.end)
                assertEquals(25 * MINUTE + extra, saved.end - saved.start)
                assertNull(store.load().timers.active)
            }
        } finally {
            if (::window.isInitialized) edt { dialog()?.dispose() }
            TimeZone.setDefault(savedZone)
        }
    }

    @Test fun narrowUndoFooterKeepsTheWholeActionRowAt25Minutes() = checkNarrowUndo(25)

    @Test fun narrowUndoFooterKeepsTheWholeActionRowAt180Minutes() = checkNarrowUndo(180)

    @Test fun narrowUndoFooterShowsTheOngoingConflictAndExactNextBusyTime() = checkNarrowUndo(25, crowded = true)

    @Test fun narrowUndoFooterInWeekKeepsTheConflictDeleteAndKeyboardRecovery() =
        checkNarrowUndo(25, crowded = true, week = true)

    private fun checkNarrowUndo(minutes: Int, crowded: Boolean = false, week: Boolean = false) {
        val source = event.copy(title = "Design review · طرح تقویم و مرور برنامه هفته آینده · documents and budget",
            allDay = true, start = monday.midnight(), end = monday.plusDays(1).midnight())
        val now = System.currentTimeMillis()
        val busy = Appointment(LOCAL, "Other meeting", now - MINUTE, now + 5 * MINUTE)
        val next = Appointment(LOCAL, "Other deadline", now + 7 * MINUTE + 45_000, now + 30 * MINUTE)
        val initial = if (crowded) listOf(source, busy, next) else listOf(source)
        openTimer(initial, dark = false, focusMinutes = minutes)
        command(VK_2)
        val footer = edt {
            val panel = window.contentPane as CalendarPanel
            // A 1280px display at 200% leaves about 391 logical pixels after the sidebar.
            window.minimumSize = Dimension(0, 0)
            window.setSize(ui(640), minOf(ui(480), window.graphicsConfiguration.bounds.height))
            window.setLocationRelativeTo(null)
            window.validate()
            panel.reveal(source)
            panel.descendants().filterIsInstance<CalendarActions>().single()
        }
        await { grid.selected == source && grid.isFocusOwner }
        if (week) key(VK_W)
        robot.keyPress(VK_SHIFT)
        try { command(VK_D) } finally { robot.keyRelease(VK_SHIFT) }
        val action = "Start focus · ${if (crowded) 7 else minutes} min"
        await { model.schedule.canUndo && grid.selected?.start == monday.plusDays(1).midnight() &&
            buttons().any { it.text == action } }
        robot.waitForIdle()
        screenshot("undo-${if (week) "week" else if (crowded) "busy" else minutes}")
        fun geometryProblems() = edt {
            val errors = mutableListOf<String>()
            val shown = footer.descendants().filterIsInstance<JComponent>().filter {
                it.isShowing && (it is JButton || it is JLabel && !it.text.isNullOrBlank())
            }.toList()
            val controls = shown.filterIsInstance<JButton>()
            for (name in listOf(action, "Copy…", "Edit", "Delete", "Undo local", "Shortcuts", "Event list")) {
                val control = controls.singleOrNull { it.text == name }
                if (control == null || !control.isEnabled || !control.isFocusable ||
                    control.accessibleContext.accessibleName.isNullOrBlank()) errors.add("Unreachable $name")
            }
            val labels = shown.filterIsInstance<JLabel>()
            val note = labels.joinToString(" ") { it.text }
            if (crowded && ("in progress" !in note || "next" !in note.lowercase() || time(next.start) !in note))
                errors.add("Missing current/next busy information in $note")
            if (labels.none { source.title in it.toolTipText.orEmpty() && source.title in it.accessibleContext.accessibleName.orEmpty() })
                errors.add("Full title unavailable")
            val boxes = shown.associateWith { SwingUtilities.convertRectangle(it.parent, it.bounds, footer) }
            for ((c, box) in boxes) {
                val text = if (c is JButton) c.text else (c as JLabel).text
                val room = c.width - c.insets.left - c.insets.right
                val need = c.getFontMetrics(c.font).stringWidth(text)
                if (c.visibleRect.size != c.size || need > room + 1 || c.height < c.getFontMetrics(c.font).height)
                    errors.add("'$text' visible ${c.visibleRect.width}/${c.width} x ${c.visibleRect.height}/${c.height}, text $need/$room")
                // Allow a pixel of rounding on the outer bounds of adjacent controls.
                if (boxes.any { (other, bounds) ->
                    val overlap = box.intersection(bounds)
                    other !== c && overlap.width > 1 && overlap.height > 1
                })
                    errors.add("Overlap at '$text'")
            }
            errors
        }
        val problems = geometryProblems()
        if (week) {
            repeat(5) { key(VK_TAB) }
            await { buttons().any { it.text == "Undo local" && it.isFocusOwner } }
            screenshot("undo-week-keyboard")
            // Exercise the transition between stacked and inline tools while the same action has focus.
            val screen = edt { window.graphicsConfiguration.bounds.width }
            for (width in listOf(720, 779, 780, 790, 860, 900, 1180, 640).filter { ui(it) <= screen }) {
                edt {
                    window.setSize(ui(width), window.height)
                    window.setLocationRelativeTo(null)
                    window.validate()
                }
                robot.waitForIdle()
                problems += geometryProblems().map { "Width $width: $it" }
                assertTrue(edt { buttons().any { it.text == "Undo local" && it.isFocusOwner } })
            }
            robot.keyPress(VK_SHIFT)
            try { repeat(5) { key(VK_TAB) } } finally { robot.keyRelease(VK_SHIFT) }
            await { grid.isFocusOwner }
            val afterCopy = edt { model.schedule.events }
            key(VK_DELETE)
            await { dialog()?.title == "Delete event" && dialog()?.isFocused == true }
            key(VK_ESCAPE)
            await { dialog() == null && grid.isFocusOwner }
            assertEquals(afterCopy, edt { model.schedule.events })
            key(VK_DELETE)
            await { dialog()?.title == "Delete event" && dialog()?.isFocused == true }
            clickDialogButton(UIManager.getString("OptionPane.okButtonText"))
            await { !model.schedule.working && model.schedule.events == initial }
            command(VK_Z)
            await { !model.schedule.working && model.schedule.events == afterCopy }
        }
        command(VK_Z)
        await { !model.schedule.working && model.schedule.events == initial }
        assertNull(store.load().timers.active)
        assertTrue("Footer width ${edt { footer.width }}, keyboard undo restored the original. $problems", problems.isEmpty())
    }

    private fun focusNote(selected: Appointment, minutes: Int, screenshotName: String, vararg others: Appointment,
                          withUndo: Boolean = false): String {
        openWeek(listOf(selected, *others), small = true, focusMinutes = 41)
        if (withUndo) {
            edt { model.schedule.edit(null, event.duplicate().adjust(days = 2)) {} }
            await { model.schedule.canUndo }
        }
        val before = System.currentTimeMillis()
        edt { (window.contentPane as CalendarPanel).reveal(selected) }
        val action = "Start focus · $minutes min"
        await { grid.selected == selected && buttons().any { it.text == action } }
        robot.waitForIdle()
        screenshot(screenshotName)
        return edt {
            val footer = window.contentPane.descendants().filterIsInstance<CalendarActions>().single()
            val labels = footer.descendants().filterIsInstance<JLabel>().filter {
                it.isShowing && it.text.isNotBlank() && it.text != selected.period() && it.text != selected.title
            }.toList()
            for (label in labels) {
                assertTrue("Clipped footer '${label.text}' in ${window.size}",
                    label.visibleRect.size == label.size && label.width >= label.preferredSize.width &&
                        label.height >= label.preferredSize.height)
                assertFalse("Overlapping footer bounds for '${label.text}'", labels.any {
                    it !== label && it.bounds.intersects(label.bounds)
                })
            }
            val note = labels.joinToString(" ") { it.text }
            val focus = buttons().single { it.text == action }
            assertTrue("Unavailable F shortcut in $note", " F " in note || "(F)" in focus.toolTipText.orEmpty() ||
                "(F)" in focus.accessibleContext.accessibleDescription.orEmpty())
            assertFalse("Another event leaked into the footer", others.any { it.title in note })
            // A minute may turn between the click and the frame we inspect.
            val ends = setOf(time(before + minutes * MINUTE), time(System.currentTimeMillis() + minutes * MINUTE))
            assertTrue("Expected a visible focus end $ends for $action, saw '$note'", ends.any { it in note })
            note
        }
    }

    @Test fun focusEstimateExplainsWhyTheNextBusyEventShortensThePreset() {
        val now = System.currentTimeMillis()
        val selected = event.copy(start = now - 15 * MINUTE, end = now + 65 * MINUTE)
        val busy = Appointment(LOCAL, "Private commitment", now + 12 * MINUTE + 45_000, now + 50 * MINUTE)
        val note = focusNote(selected, 12, "estimate-before-busy", busy)
        assertTrue(note, listOf("busy", "schedule", "next event").any { note.contains(it, ignoreCase = true) })
    }

    @Test fun focusEstimateExplainsWhenTheSelectedEndShortensThePreset() {
        val now = System.currentTimeMillis()
        val selected = event.copy(start = now - 15 * MINUTE, end = now + 9 * MINUTE + 45_000)
        val note = focusNote(selected, 9, "estimate-selected-end")
        assertTrue(note, note.contains("event", ignoreCase = true) && note.contains("end", ignoreCase = true))
    }

    @Test fun focusEstimateKeepsFutureMeaningAndBusyNowWarningAtMinimumWidth() {
        val now = System.currentTimeMillis()
        val selected = event.copy(start = now + 7 * MINUTE + 45_000, end = now + 60 * MINUTE)
        val live = Appointment(LOCAL, "Private meeting", now - MINUTE, now + 4 * MINUTE)
        val note = focusNote(selected, 7, "estimate-before-selected", live)
        assertTrue(note, "Before this event" in note && "in progress" in note)
    }

    @Test fun focusEstimateDistinguishesTheNextBusyCutoffFromTheOngoingConflict() {
        val now = System.currentTimeMillis()
        val live = Appointment(LOCAL, "Private meeting", now - MINUTE, now + 4 * MINUTE)
        val next = Appointment(LOCAL, "Private deadline", now + 7 * MINUTE + 45_000, now + 25 * MINUTE)
        val note = focusNote(event, 7, "estimate-before-busy-with-warning", live, next, withUndo = true)
        assertTrue(note, "Before this event" in note && "in progress" in note)
        assertTrue(note, listOf("next", "schedule", "busy at").any { note.contains(it, ignoreCase = true) })
    }

    @Test fun focusEstimateShowsTheFinishForTheFullPresetBeforeAFutureEvent() {
        val note = focusNote(event, 41, "estimate-full-preset")
        assertTrue(note, "Before this event" in note)
        val idle = store.load()
        edt {
            val footer = window.contentPane.descendants().filterIsInstance<CalendarActions>().single()
            val at = System.currentTimeMillis() + MINUTE
            footer.tick(at, idle)
            assertTrue("A full-length offer kept the previous minute's finish", footer.descendants()
                .filterIsInstance<JLabel>().any { it.isShowing && time(at + 41 * MINUTE) in it.text &&
                    it.text != event.period() })
        }
        assertNull(store.load().timers.active)
    }

    @Test fun futureSelectionShowsBusyWarningAndCapAndRejectsAnInvalidatedRequest() {
        val now = System.currentTimeMillis()
        val live = Appointment(LOCAL, "Private meeting", now - MINUTE, now + 4 * MINUTE)
        val next = Appointment(LOCAL, "Private deadline", now + 7 * MINUTE + 45_000, now + 20 * MINUTE)
        openWeek(listOf(event, live, next), small = true)
        clickMondayMorning()
        fun warning() = window.contentPane.descendants().filterIsInstance<JLabel>().singleOrNull {
            it.isShowing && "Before this event" in it.text && "in progress" in it.text
        }
        await { buttons().any { it.text == "Start focus · 7 min" } && warning() != null }
        edt {
            val label = requireNotNull(warning())
            assertTrue("Busy warning is clipped at the minimum width", label.width >= label.preferredSize.width)
        }
        screenshot("busy-warning")
        val unchanged = Files.readString(store.directory.resolve("calendar.json"))
        holdWriter {
            key(VK_F)
            edt { model.schedule.refresh() }
        }
        assertNull(store.load().timers.active)
        assertEquals(event, edt { grid.selected })
        assertNotNull(edt { warning() })
        key(VK_F)
        await { window.rootPane.defaultButton?.text == "Pause" }
        val active = requireNotNull(store.load().timers.active)
        assertEquals(7 * MINUTE, active.durationMillis)
        assertEquals("Focus", active.title)
        assertEquals(unchanged, Files.readString(store.directory.resolve("calendar.json")))
    }
}
