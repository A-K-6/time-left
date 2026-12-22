package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import java.awt.*
import java.awt.event.*
import java.time.LocalDate
import kotlin.math.roundToLong
import java.time.format.DateTimeFormatter
import javax.swing.*
import kotlin.math.max
import kotlin.math.min

private val todayRed get() = Tone.NOW.color
private val grid get() = Tone.GRID.color
private val faint get() = Tone.WEEKEND.color

private fun Graphics2D.clipText(value: String, x: Int, y: Int, space: Int, size: Int, strong: Boolean) {
    if (space < ui(7)) return
    font = textFace(value, size, strong)
    drawString(fontMetrics.fitCalendarText(value, space), x, y)
}

internal class Timeline(
    private val choose: (List<Appointment>) -> Unit,
    private val drop: (CalendarChange) -> Unit,
    private val open: (Appointment?, Appointment) -> Unit,
    private val selectDay: (LocalDate) -> Unit,
) : JPanel() {
    var pick: (List<Appointment>) -> Unit = choose
    // Paint, hit testing, drag deltas, and scroll positions use the same scaled grid.
    private val gutter = ui(57)
    private val hourHeight = ui(64)
    private val allDayTop = ui(46)
    private var first = LocalDate.now()
    private var count = 7
    private var colors = emptyMap<String, Color>()
    private var slots = List(count) { emptyList<Block>() }
    private var targetWidth = -1
    private var targets = List(count) { emptyList<CalendarTarget>() }
    private var allDay = List(count) { emptyList<Appointment>() }
    private var now = local(System.currentTimeMillis())
    private data class Drag(val start: Point, val screenStart: Point, val originals: List<Appointment>, val kind: EditKind,
                            var copying: Boolean, var point: Point = start, var moved: Boolean = false)
    private var drag: Drag? = null
    private var draft: CalendarChange? = null
    private var events = emptyList<Appointment>()
    private var sources = emptyList<CalendarSource>()
    val selected get() = selection.firstOrNull()
    var selection = emptyList<Appointment>()
        set(value) {
            field = value
            accessibleContext.accessibleDescription = value.singleOrNull()?.let(::description)
            header.repaint()
            repaint()
        }

    private fun description(item: Appointment) = listOfNotNull(item.title.ifBlank { "Busy" }, item.period(),
        sources.firstOrNull { it.id == item.calendar }?.name).joinToString("   ·   ")

    override fun createToolTip() = CalendarToolTip(this)

    private fun hint(items: List<Appointment>) = when (items.size) {
        0 -> null
        1 -> description(items.first())
        else -> "${items.size} events · Click to choose"
    }

    private fun targets(): List<List<CalendarTarget>> {
        if (targetWidth != width) {
            targets = slots.mapIndexed { day, blocks -> calendarTargets(blocks, edge(day), edge(day + 1), hourHeight) }
            targetWidth = width
        }
        return targets
    }

    fun reveal(event: Appointment) {
        targets().forEach { day ->
            val target = day.find { event in it.items } ?: return@forEach
            scrollRectToVisible(Rectangle(target.bounds))
            return
        }
    }

    val header = object : JPanel() {
        init {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            getAccessibleContext().accessibleName = "Dates and all-day events. Use [ and ] to select events."
            toolTipText = ""
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (!SwingUtilities.isLeftMouseButton(e) || e.x < gutter) return
                    this@Timeline.requestFocusInWindow()
                    val day = column(e.x)
                    val entries = allDay[day]
                    if (e.y < allDayTop) selectDay(first.plusDays(day.toLong()))
                    else if (entries.isEmpty()) {
                        val date = first.plusDays(day.toLong())
                        open(null, Appointment("", "", date.midnight(), date.plusDays(1).midnight(), allDay = true))
                    } else if (entries.size == 1) {
                        if (e.clickCount == 2) open(entries.first(), entries.first()) else choose(entries)
                    }
                    else pick(entries)
                }
            })
        }

        override fun createToolTip() = CalendarToolTip(this)

        override fun getToolTipText(e: MouseEvent): String? =
            if (e.x >= gutter && e.y >= allDayTop) hint(allDay[column(e.x)]) else null

        override fun paintComponent(graphics: Graphics) {
            val g = graphics.smooth()
            g.color = surface
            g.fillRect(0, 0, width, height)
            g.color = muted
            g.font = textFace("", 11)
            g.drawString(now.offset.id.replace("Z", "UTC"), ui(8), ui(29))
            g.drawString("All day", ui(8), allDayTop + ui(20))
            val format = DateTimeFormatter.ofPattern(if (count == 1) "EEEE" else "EEE")
            val labels = List(count) { first.plusDays(it.toLong()).format(format) }
            val widest = labels.maxOf { g.getFontMetrics(textFace(it, 13, true)).stringWidth(it) }
            val stacked = edge(1) - edge(0) < widest + ui(38)
            for (i in 0 until count) {
                val x = edge(i)
                val right = edge(i + 1)
                val date = first.plusDays(i.toLong())
                val today = date == now.toLocalDate()
                g.color = grid
                g.drawLine(x, allDayTop, x, height)
                val dow = labels[i]
                g.font = textFace(dow, 13, true)
                val num = date.dayOfMonth.toString()
                val labelWidth = g.fontMetrics.stringWidth(dow)
                val center = (x + right) / 2
                val dateX = if (stacked) center else center + (labelWidth + ui(5)) / 2
                val dateY = ui(if (stacked) 32 else 25)
                g.color = if (today) accent else muted
                if (stacked) {
                    val space = right - x - ui(4)
                    g.clipText(dow, center - min(space, labelWidth) / 2, ui(14), space, 13, true)
                } else g.drawString(dow, dateX - ui(17) - labelWidth, ui(29))
                if (today) {
                    val radius = ui(if (stacked) 12 else 14)
                    g.fillRoundRect(dateX - radius, dateY - radius, 2 * radius, 2 * radius, ui(12), ui(12))
                    g.color = surface
                } else g.color = ink
                g.font = face(15, true)
                g.drawString(num, dateX - g.fontMetrics.stringWidth(num) / 2, dateY + ui(5))
                val entries = allDay[i]
                if (entries.isNotEmpty()) {
                    chip(g, Rectangle(x + ui(2), allDayTop, right - x - ui(4), ui(32)), entries)
                }
            }
            g.color = line
            g.drawLine(0, height - 1, width, height - 1)
            g.dispose()
        }
    }

    init {
        isFocusable = true
        preferredSize = Dimension(0, hourHeight * 24)
        header.preferredSize = Dimension(0, ui(82))
        cursor = Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR)
        getAccessibleContext().accessibleName = "Schedule. Use [ and ] to select events, N to create or L for the event list."
        addFocusListener(object : FocusAdapter() {
            override fun focusLost(e: FocusEvent) { cancelDrag() }
        })
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val current = drag ?: return
                when (e.keyCode) {
                    KeyEvent.VK_ESCAPE -> cancelDrag()
                    KeyEvent.VK_ALT -> {
                        current.copying = current.originals.isNotEmpty()
                        preview(current)
                    }
                }
                e.consume()
            }
        })
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e) || e.x < gutter || e.isPopupTrigger) return
                requestFocusInWindow()
                val target = hit(e.point)
                val event = target?.items?.singleOrNull() ?: target?.items?.singleOrNull { it in selection }
                if (target != null && event == null) return
                if (e.isShiftDown && event?.calendar == LOCAL && selection.all { it.calendar == LOCAL && !it.allDay }) {
                    choose(if (event in selection) selection - event else selection + event)
                    return
                }
                val items = when {
                    event == null -> emptyList()
                    event in selection -> listOf(event) + (selection - event)
                    else -> listOf(event)
                }
                // A new draft has no originals. Keep the current selection until the user saves it.
                choose(if (event == null) selection else items)
                val kind = when {
                    event == null -> EditKind.CREATE
                    items.size > 1 -> EditKind.MOVE
                    else -> handle(e.point, target) ?: EditKind.MOVE
                }
                drag = Drag(e.point, e.locationOnScreen, items, kind, event != null && e.isAltDown)
            }

            override fun mouseDragged(e: MouseEvent) {
                val current = drag ?: return
                current.point = e.point
                if (e.isAltDown && current.originals.isNotEmpty()) current.copying = true
                if (current.screenStart.distance(e.locationOnScreen) >= ui(4)) current.moved = true
                scrollRectToVisible(Rectangle(0, e.y.coerceIn(0, height - 1), 1, 1))
                preview(current)
            }

            override fun mouseReleased(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val current = drag ?: return
                cancelDrag()
                if (e.x !in gutter until width || !visibleRect.contains(e.point)) return
                val original = current.originals.firstOrNull()
                if (!current.moved) {
                    // The view can scroll under a stationary pointer without a wheel event.
                    if (current.start.distance(e.point) >= ui(4)) return
                    if (original == null) create(current.start, current.start)?.let { open(null, it) }
                    else {
                        val item = hit(e.point)?.items?.singleOrNull() ?: return
                        if (item != original) return
                        if (e.clickCount == 2) open(item, item) else choose(listOf(item))
                    }
                    return
                }
                current.point = e.point
                if (e.isAltDown && original != null) current.copying = true
                plan(current)?.let(drop)
            }

            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e) || e.isPopupTrigger) return
                hit(e.point)?.items?.takeIf { it.size > 1 }?.let(pick)
            }

            override fun mouseMoved(e: MouseEvent) {
                val target = hit(e.point)
                cursor = Cursor.getPredefinedCursor(when (handle(e.point, target)) {
                    EditKind.START -> Cursor.N_RESIZE_CURSOR
                    EditKind.END -> Cursor.S_RESIZE_CURSOR
                    else -> when {
                        target != null -> Cursor.HAND_CURSOR
                        e.x < gutter -> Cursor.DEFAULT_CURSOR
                        else -> Cursor.CROSSHAIR_CURSOR
                    }
                })
                toolTipText = target?.items?.let(::hint)
            }
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
    }

    fun cancelDrag(): Boolean {
        if (drag == null) return false
        drag = null
        draft = null
        repaint()
        return true
    }

    private fun preview(current: Drag) {
        if (!current.moved) return
        draft = plan(current)
        repaint()
    }

    private fun plan(current: Drag): CalendarChange? {
        val point = current.point
        if (point.x !in gutter until width || !visibleRect.contains(point)) return null
        val start = current.start
        val event = current.originals.firstOrNull()
        if (event == null) {
            val item = create(start, point) ?: return null
            return CalendarChange(EditKind.CREATE, emptyList(), listOf(item))
        }
        val minutes = (column(point.x) - column(start.x)) * 1440L +
            ((point.y - start.y) * 4.0 / hourHeight).roundToLong() * 15
        val kind = if (current.copying) EditKind.COPY else current.kind
        return shiftBlocks(current.originals, kind, minutes, sources.copyTarget(event))
    }

    private fun edge(i: Int) = gutter + i * (width - gutter) / count
    private fun column(x: Int) = ((x - gutter + 1) * count - 1).div(max(1, width - gutter)).coerceIn(0, count - 1)
    private fun create(start: Point, point: Point): Appointment? {
        fun slot(p: Point) = first.plusDays(column(p.x).toLong()).atStartOfDay()
            .plusMinutes((p.y * 4L / hourHeight) * 15)
        val a = slot(start)
        val b = slot(point)
        val begin = minOf(a, b).gridTime() ?: return null
        val end = if (a == b) begin + 30 * MINUTE else maxOf(a, b).gridTime() ?: return null
        if (end <= begin) return null
        return Appointment("", "", begin, end)
    }

    fun showDays(start: LocalDate, days: Int, events: List<Appointment>, sources: List<CalendarSource>) {
        if (first != start || count != days || sources != this.sources ||
            drag?.originals?.any { it !in events } == true) cancelDrag()
        val changed = first != start || count != days || this.events !== events
        if (changed || sources != this.sources) {
            dismissCalendarTip()
            header.dismissCalendarTip()
            toolTipText = null
        }
        this.events = events
        this.sources = sources
        first = start
        count = days
        colors = sources.associate { it.id to sourceColor(it.color) }
        if (changed) {
            slots = splitDays(events, start, days)
            targetWidth = -1
            allDay = List(days) { i ->
                val date = first.plusDays(i.toLong())
                val from = date.midnight()
                val until = date.plusDays(1).midnight()
                events.filter { it.allDay && it.start < until && it.end > from }
            }
        }
        header.repaint()
        repaint()
    }

    fun tick(millis: Long) {
        val current = local(millis)
        if (current.toEpochSecond() / 60 == now.toEpochSecond() / 60) return
        now = current
        repaint()
        header.repaint()
    }

    fun scrollToNow() {
        val viewport = visibleRect.height.coerceAtLeast(1)
        val minute = now.hour * 60 + now.minute
        // Leave the first hour label clear of the fixed all-day header.
        val inset = ui(12)
        val target = minute * hourHeight / 60 - viewport / 3
        val firstHour = (target + inset + hourHeight / 2) / hourHeight
        val y = (firstHour * hourHeight - inset).coerceIn(0, max(0, height - viewport))
        scrollRectToVisible(Rectangle(0, y, 1, viewport))
    }

    private fun previewBounds(day: Int, block: Block): Rectangle {
        val space = edge(day + 1) - edge(day) - ui(3)
        val x = edge(day) + ui(2) + space * block.lane / block.lanes
        val end = edge(day) + ui(2) + space * (block.lane + 1) / block.lanes
        val y = block.from * hourHeight / 60
        return Rectangle(x, y, max(2, end - x - ui(2)), max(ui(8), block.to * hourHeight / 60 - y - ui(2)))
    }

    private fun handle(point: Point, target: CalendarTarget?): EditKind? {
        val event = target?.items?.singleOrNull() ?: return null
        if (!event.editable) return null
        val day = column(point.x)
        val date = first.plusDays(day.toLong())
        val rect = target.bounds
        val tolerance = min(ui(6), rect.height / 3)
        return when {
            point.y - rect.y < tolerance && event.start >= date.midnight() -> EditKind.START
            rect.y + rect.height - point.y <= tolerance && event.end <= date.plusDays(1).midnight() -> EditKind.END
            else -> null
        }
    }

    private fun hit(point: Point): CalendarTarget? {
        if (point.x < gutter) return null
        val day = column(point.x)
        return targets()[day].firstOrNull { it.bounds.contains(point) }
    }

    private fun chip(g: Graphics2D, rect: Rectangle, items: List<Appointment>, view: Rectangle? = null) {
        if (!g.clipBounds.intersects(rect)) return
        val selected = items.firstOrNull { it in selection }
        val item = selected ?: items.first()
        val group = items.size > 1
        val color = colors[item.calendar] ?: accent
        val c = g.create(rect.x, rect.y, rect.width, rect.height) as Graphics2D
        val h = rect.height - ui(2)
        c.color = surface
        c.fillRect(0, 0, rect.width, h)
        c.color = Color(color.red, color.green, color.blue, if (item.busy || group) 40 else 13)
        c.fillRoundRect(0, 0, rect.width, h, ui(9), ui(9))
        c.color = color
        c.fillRoundRect(0, 0, ui(4), h, ui(4), ui(4))
        val x = ui(8)
        val space = rect.width - x - ui(4)
        val title = if (group) "${items.size} events" else item.title.ifBlank { "Busy" }
        val titleFont = textFace(title, 12, true)
        val titleMetrics = c.getFontMetrics(titleFont)
        val clock = face(11)
        val clockMetrics = c.getFontMetrics(clock)
        val showHandles = selected != null && !group && item.editable && !item.allDay && selection.size == 1
        val pad = if (showHandles) ui(6) else ui(3)
        val top = if (view == null) 0 else maxOf(0, view.y - rect.y)
        val bottom = if (view == null) h else minOf(h, view.y + view.height - rect.y)
        val available = bottom - top - pad * 2
        val showClock = !item.allDay && available >= titleMetrics.height + clockMetrics.height + ui(1)
        val start = if (item.allDay) "" else calendarTime(items.minOf { it.start })
        val period = if (item.allDay) "" else start + " – " + calendarTime(items.maxOf { it.end })
        // Draw the clock independently. An RTL title can otherwise reverse the endpoints of a range.
        val prefix = when {
            item.allDay || group || showClock -> ""
            titleMetrics.stringWidth(period) + ui(60) <= space -> period
            titleMetrics.stringWidth(start) + ui(44) <= space -> start
            else -> ""
        }
        val indent = if (prefix.isEmpty()) 0 else titleMetrics.stringWidth(prefix) + ui(8)
        val text = when {
            group -> listOf("$title  ›", title, "${items.size}  ›", items.size.toString())
                .firstOrNull { titleMetrics.stringWidth(it) <= space }.orEmpty()
            else -> titleMetrics.fitCalendarTitle(title, space - indent)
        }
        c.color = ink
        c.font = titleFont
        val textY = if (showClock) top + pad else top + (bottom - top - titleMetrics.height) / 2
        if (titleMetrics.height <= available) {
            if (prefix.isNotEmpty()) c.drawString(prefix, x, textY + titleMetrics.ascent)
            c.drawString(text, x + indent, textY + titleMetrics.ascent)
        }
        if (showClock) {
            c.font = clock
            val label = when {
                clockMetrics.stringWidth(period) <= space -> period
                clockMetrics.stringWidth(start) <= space -> start
                else -> ""
            }
            val y = textY + titleMetrics.height + ui(1)
            c.drawString(label, x, y + clockMetrics.ascent)
        }
        if (selected != null) {
            c.color = accent
            c.stroke = BasicStroke(ui(2).toFloat())
            c.drawRoundRect(ui(1), ui(1), rect.width - ui(3), h - ui(3), ui(8), ui(8))
            if (showHandles) {
                val date = first.plusDays(column(rect.x).toLong())
                if (item.start >= date.midnight()) c.fillRoundRect(rect.width / 2 - ui(9), ui(2), ui(18), ui(3), ui(3), ui(3))
                if (item.end <= date.plusDays(1).midnight()) c.fillRoundRect(rect.width / 2 - ui(9), h - ui(5), ui(18), ui(3), ui(3), ui(3))
            }
        }
        c.dispose()
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        g.color = surface
        g.fillRect(0, 0, width, height)
        for (i in 0 until count) {
            val day = first.plusDays(i.toLong())
            g.color = when {
                day == now.toLocalDate() -> Tone.TODAY.color
                day.dayOfWeek.value >= 6 -> faint
                else -> surface
            }
            g.fillRect(edge(i), 0, edge(i + 1) - edge(i), height)
            g.color = grid
            g.drawLine(edge(i), 0, edge(i), height)
        }
        val index = (now.toLocalDate().toEpochDay() - first.toEpochDay()).toInt()
        val nowY = (now.hour * 60 + now.minute) * hourHeight / 60
        val view = visibleRect
        fun baseline(y: Int): Int? {
            val metrics = g.fontMetrics
            if (y !in view.y until view.y + view.height || view.height < metrics.height) return null
            return (y + ui(4)).coerceIn(view.y + metrics.ascent, view.y + view.height - metrics.descent)
        }
        g.font = textFace("", 11, true)
        val nowLabel = if (index in 0 until count) baseline(nowY) else null
        g.font = textFace("", 11)
        for (i in 0 until 24) {
            val y = i * hourHeight
            g.color = grid
            g.drawLine(gutter - ui(5), y, width, y)
            val label = baseline(y) ?: continue
            if (nowLabel == null || kotlin.math.abs(label - nowLabel) >= g.fontMetrics.height + ui(2)) {
                g.color = muted
                g.drawString("%02d:00".format(i), ui(11), label)
            }
        }
        if (nowLabel != null) {
            g.font = textFace("", 11, true)
            g.color = todayRed
            g.drawString(now.format(DateTimeFormatter.ofPattern("HH:mm")), ui(10), nowLabel)
            g.fillOval(edge(index) - ui(4), nowY - ui(4), ui(8), ui(8))
            g.drawLine(edge(index), nowY, edge(index + 1), nowY)
        }
        val clip = g.clipBounds
        for (day in targets()) {
            for (target in day) {
                if (target.bounds.y >= clip.y + clip.height) break
                if (clip.intersects(target.bounds)) chip(g, target.bounds, target.items, view)
            }
        }
        drag?.takeIf { it.moved }?.let { feedback(g, it) }
        g.dispose()
    }

    private fun feedback(g: Graphics2D, current: Drag) {
        val change = draft
        val event = change?.items?.first()
        val conflicts = change?.conflicts(events) ?: CalendarConflicts(0, 0)
        val color = if (change == null || conflicts.timed > 0) warning else accent
        var top = current.point.y - ui(12)
        var bottom = current.point.y + ui(12)
        val message = if (change == null || event == null) {
            if (current.originals.firstOrNull()?.editable == false && !current.copying)
                "Read only   ·   Hold $copyKey to copy"
            else "Cannot drop here   ·   Esc to cancel"
        } else {
            layoutDays(change.items, first, count).forEachIndexed { day, blocks ->
                for (block in blocks) {
                    val r = previewBounds(day, block)
                    if (block.event == event && day == column(current.point.x)) {
                        top = r.y
                        bottom = r.y + r.height
                    }
                    g.color = Color(surface.red, surface.green, surface.blue, 215)
                    g.fillRoundRect(r.x, r.y, r.width, r.height, ui(9), ui(9))
                    g.color = Color(color.red, color.green, color.blue, 48)
                    g.fillRoundRect(r.x, r.y, r.width, r.height, ui(9), ui(9))
                    g.color = color
                    if (r.height >= ui(20)) {
                        g.font = textFace(block.event.title, 12, true)
                        g.drawString(g.fontMetrics.fitCalendarTitle(block.event.title, r.width - ui(14)),
                            r.x + ui(8), r.y + ui(16))
                    }
                    g.stroke = BasicStroke(ui(2).toFloat())
                    g.drawRoundRect(r.x, r.y, r.width - 1, r.height - 1, ui(9), ui(9))
                }
            }
            val target = sources.singleOrNull { it.id == event.calendar }?.name ?: "Choose calendar"
            val count = if (change.items.size > 1) " ${change.items.size}" else ""
            val timed = if (conflicts.timed > 0) "   ·   ${conflicts.timed} busy" else ""
            val days = if (conflicts.allDay > 0) "   ·   ${conflicts.allDay} busy all-day" else ""
            change.kind.verb + count + "   ·   " + event.period() + timed + days + "   ·   " + target
        }
        g.font = textFace(message, 13, true)
        val margin = min(ui(6), width / 2)
        val size = min(width - 2 * margin, g.fontMetrics.stringWidth(message) + ui(28))
        val x = (current.point.x - size / 2).coerceIn(margin, width - size - margin)
        val view = visibleRect
        val y = when {
            top - ui(42) >= view.y -> top - ui(42)
            bottom + ui(42) <= view.y + view.height -> bottom + ui(8)
            else -> max(view.y + ui(4), current.point.y - ui(50))
        }
        g.color = color
        g.fillRoundRect(x, y, size, ui(34), ui(14), ui(14))
        g.color = surface
        g.clipText(message, x + ui(14), y + ui(22), size - ui(24), 13, true)
    }
}
