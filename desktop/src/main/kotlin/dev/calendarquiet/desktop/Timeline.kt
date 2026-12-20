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

private const val GUTTER = 57
private const val HOUR_PX = 64
private val todayRed get() = Tone.NOW.color
private val grid get() = Tone.GRID.color
private val faint get() = Tone.WEEKEND.color

private fun Graphics2D.clipText(value: String, x: Int, y: Int, space: Int, size: Int, strong: Boolean) {
    if (space < 7) return
    font = textFace(value, size, strong)
    var end = value.length
    if (fontMetrics.stringWidth(value) > space) {
        end = min(end, space / 3)
        while (end > 0 && fontMetrics.stringWidth(value.substring(0, end) + "…") > space) end--
    }
    drawString(if (end == value.length) value else value.take(end) + "…", x, y)
}

internal class Timeline(
    private val choose: (List<Appointment>) -> Unit,
    private val drop: (CalendarChange) -> Unit,
    private val open: (Appointment?, Appointment) -> Unit,
    private val selectDay: (LocalDate) -> Unit,
) : JPanel() {
    private var first = LocalDate.now()
    private var count = 7
    private var colors = emptyMap<String, Color>()
    private var slots = List(count) { emptyList<Block>() }
    private var allDay = List(count) { emptyList<Appointment>() }
    private var now = local(System.currentTimeMillis())
    private data class Drag(val start: Point, val originals: List<Appointment>, val kind: EditKind,
                            var copying: Boolean, var point: Point = start, var moved: Boolean = false)
    private var drag: Drag? = null
    private var draft: CalendarChange? = null
    private var events = emptyList<Appointment>()
    private var sources = emptyList<CalendarSource>()
    val selected get() = selection.firstOrNull()
    var selection = emptyList<Appointment>()
        set(value) {
            field = value
            header.repaint()
            repaint()
        }

    fun reveal(event: Appointment) {
        slots.forEachIndexed { day, blocks ->
            val block = blocks.find { it.event == event } ?: return@forEachIndexed
            scrollRectToVisible(bounds(day, block))
            return
        }
    }

    val header = object : JPanel() {
        init {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    if (e.x < GUTTER) return
                    val day = column(e.x)
                    val entries = allDay[day]
                    if (e.y < 48) selectDay(first.plusDays(day.toLong()))
                    else if (entries.isEmpty()) {
                        val date = first.plusDays(day.toLong())
                        open(null, Appointment("", "", date.midnight(), date.plusDays(1).midnight(), allDay = true))
                    } else if (entries.size == 1) {
                        if (e.clickCount == 2) open(entries.first(), entries.first()) else choose(entries)
                    }
                    else JPopupMenu().apply {
                        entries.forEach { item ->
                            add(JMenuItem().apply {
                                putClientProperty("html.disable", true)
                                text = item.title
                                addActionListener { open(item, item) }
                            })
                        }
                    }.show(e.component, e.x, e.y)
                }
            })
        }

        override fun paintComponent(graphics: Graphics) {
            val g = graphics.smooth()
            g.color = surface
            g.fillRect(0, 0, width, height)
            g.color = muted
            g.font = face(11)
            g.drawString(now.offset.id.replace("Z", "UTC"), 8, 29)
            g.drawString("All day", 8, 63)
            for (i in 0 until count) {
                val x = edge(i)
                val right = edge(i + 1)
                val date = first.plusDays(i.toLong())
                val today = date == now.toLocalDate()
                g.color = grid
                g.drawLine(x, 48, x, height)
                val dow = date.format(DateTimeFormatter.ofPattern(if (count == 1) "EEEE" else "EEE"))
                g.font = face(13, true)
                val num = date.dayOfMonth.toString()
                val center = (x + right + g.fontMetrics.stringWidth(dow) + 5) / 2
                g.color = if (today) accent else muted
                g.drawString(dow, center - 17 - g.fontMetrics.stringWidth(dow), 29)
                if (today) {
                    g.fillRoundRect(center - 14, 11, 28, 28, 12, 12)
                    g.color = surface
                } else g.color = ink
                g.font = face(15, true)
                g.drawString(num, center - g.fontMetrics.stringWidth(num) / 2, 30)
                val entries = allDay[i]
                if (entries.isNotEmpty()) {
                    val text = if (entries.size == 1) entries.first().title else "${entries.size} events"
                    chip(g, Rectangle(x + 3, 46, right - x - 6, 22), entries.first(), text)
                }
            }
            g.color = line
            g.drawLine(0, height - 1, width, height - 1)
            g.dispose()
        }
    }

    init {
        isFocusable = true
        preferredSize = Dimension(0, HOUR_PX * 24)
        header.preferredSize = Dimension(0, 74)
        cursor = Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR)
        getAccessibleContext().accessibleName = "Schedule. Press N to create an event or use the day list."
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
                if (!SwingUtilities.isLeftMouseButton(e) || e.x < GUTTER || e.isPopupTrigger) return
                requestFocusInWindow()
                val event = hit(e.point)
                if (e.isShiftDown && event?.calendar == LOCAL && selection.all { it.calendar == LOCAL && !it.allDay }) {
                    choose(if (event in selection) selection - event else selection + event)
                    return
                }
                val items = when {
                    event == null -> emptyList()
                    event in selection -> listOf(event) + (selection - event)
                    else -> listOf(event)
                }
                choose(items)
                val kind = when {
                    event == null -> EditKind.CREATE
                    items.size > 1 -> EditKind.MOVE
                    else -> handle(e.point) ?: EditKind.MOVE
                }
                drag = Drag(e.point, items, kind, event != null && e.isAltDown)
            }

            override fun mouseDragged(e: MouseEvent) {
                val current = drag ?: return
                current.point = e.point
                if (e.isAltDown && current.originals.isNotEmpty()) current.copying = true
                if (current.start.distance(e.point) >= 4) current.moved = true
                scrollRectToVisible(Rectangle(0, e.y.coerceIn(0, height - 1), 1, 1))
                preview(current)
            }

            override fun mouseReleased(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val current = drag ?: return
                cancelDrag()
                if (e.x !in GUTTER until width || !visibleRect.contains(e.point)) return
                val original = current.originals.firstOrNull()
                if (!current.moved && current.start.distance(e.point) < 4) {
                    if (original == null) create(current.start, current.start)?.let { open(null, it) }
                    else if (e.clickCount == 2) open(original, original)
                    else choose(listOf(original))
                    return
                }
                current.point = e.point
                if (e.isAltDown && original != null) current.copying = true
                plan(current)?.let(drop)
            }

            override fun mouseMoved(e: MouseEvent) {
                val item = hit(e.point)
                cursor = Cursor.getPredefinedCursor(when (handle(e.point)) {
                    EditKind.START -> Cursor.N_RESIZE_CURSOR
                    EditKind.END -> Cursor.S_RESIZE_CURSOR
                    else -> when {
                        item != null -> Cursor.HAND_CURSOR
                        e.x < GUTTER -> Cursor.DEFAULT_CURSOR
                        else -> Cursor.CROSSHAIR_CURSOR
                    }
                })
                toolTipText = item?.let { it.period() + "  " + it.title }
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
        if (point.x !in GUTTER until width || !visibleRect.contains(point)) return null
        val start = current.start
        val event = current.originals.firstOrNull()
        if (event == null) {
            val item = create(start, point) ?: return null
            return CalendarChange(EditKind.CREATE, emptyList(), listOf(item))
        }
        val minutes = (column(point.x) - column(start.x)) * 1440L +
            ((point.y - start.y) * 4.0 / HOUR_PX).roundToLong() * 15
        val kind = if (current.copying) EditKind.COPY else current.kind
        return shiftBlocks(current.originals, kind, minutes, sources.copyTarget(event))
    }

    private fun edge(i: Int) = GUTTER + i * (width - GUTTER) / count
    private fun column(x: Int) = ((x - GUTTER + 1) * count - 1).div(max(1, width - GUTTER)).coerceIn(0, count - 1)
    private fun create(start: Point, point: Point): Appointment? {
        fun slot(p: Point) = first.plusDays(column(p.x).toLong()).atStartOfDay()
            .plusMinutes((p.y * 4L / HOUR_PX) * 15)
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
        this.events = events
        this.sources = sources
        first = start
        count = days
        colors = sources.associate { it.id to sourceColor(it.color) }
        slots = layoutDays(events, start, days)
        allDay = List(days) { i ->
            val date = first.plusDays(i.toLong())
            val from = date.midnight()
            val until = date.plusDays(1).midnight()
            events.filter { it.allDay && it.start < until && it.end > from }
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
        val inset = 12
        val target = minute * HOUR_PX / 60 - viewport / 3
        val firstHour = (target + inset + HOUR_PX / 2) / HOUR_PX
        val y = (firstHour * HOUR_PX - inset).coerceIn(0, max(0, height - viewport))
        scrollRectToVisible(Rectangle(0, y, 1, viewport))
    }

    private fun bounds(day: Int, block: Block): Rectangle {
        val space = edge(day + 1) - edge(day) - 3
        val x = edge(day) + 2 + space * block.lane / block.lanes
        val end = edge(day) + 2 + space * (block.lane + 1) / block.lanes
        val y = block.from * HOUR_PX / 60
        return Rectangle(x, y, max(2, end - x - 2), max(8, block.to * HOUR_PX / 60 - y - 2))
    }

    private fun handle(point: Point): EditKind? {
        val event = hit(point) ?: return null
        if (!event.editable) return null
        val day = column(point.x)
        val date = first.plusDays(day.toLong())
        val rect = bounds(day, slots[day].first { it.event == event })
        val tolerance = min(6, rect.height / 3)
        return when {
            point.y - rect.y < tolerance && event.start >= date.midnight() -> EditKind.START
            rect.y + rect.height - point.y <= tolerance && event.end <= date.plusDays(1).midnight() -> EditKind.END
            else -> null
        }
    }

    private fun hit(point: Point): Appointment? {
        if (point.x < GUTTER) return null
        val day = column(point.x)
        return slots[day].lastOrNull { bounds(day, it).contains(point) }?.event
    }

    private fun chip(g: Graphics2D, rect: Rectangle, item: Appointment, title: String) {
        if (!g.clipBounds.intersects(rect)) return
        val color = colors[item.calendar] ?: accent
        val c = g.create(rect.x, rect.y, rect.width, rect.height) as Graphics2D
        c.color = surface
        c.fillRect(0, 0, rect.width, rect.height)
        c.color = Color(color.red, color.green, color.blue, if (item.busy) 40 else 13)
        c.fillRoundRect(0, 0, rect.width, rect.height, 9, 9)
        c.color = color
        c.fillRoundRect(0, 0, 4, rect.height, 4, 4)
        c.color = ink
        c.clipText(title, 8, min(16, rect.height / 2 + 4), rect.width - 12, 12, true)
        if (rect.height >= 37) {
            val period = if (rect.width >= 94) time(item.start) + " – " + time(item.end) else time(item.start)
            c.clipText(period, 8, 32, rect.width - 12, 11, false)
        }
        if (item in selection) {
            c.color = color
            c.stroke = BasicStroke(2f)
            c.drawRoundRect(1, 1, rect.width - 3, rect.height - 3, 8, 8)
            if (item.editable && !item.allDay && rect.height >= 20 && selection.size == 1) {
                val date = first.plusDays(column(rect.x).toLong())
                if (item.start >= date.midnight()) c.fillRoundRect(rect.width / 2 - 9, 2, 18, 3, 3, 3)
                if (item.end <= date.plusDays(1).midnight()) c.fillRoundRect(rect.width / 2 - 9, rect.height - 5, 18, 3, 3, 3)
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
        val nowY = (now.hour * 60 + now.minute) * HOUR_PX / 60
        g.font = face(11)
        for (i in 0 until 24) {
            val y = i * HOUR_PX
            g.color = grid
            g.drawLine(GUTTER - 5, y, width, y)
            if (index !in 0 until count || kotlin.math.abs(y - nowY) >= 18) {
                g.color = muted
                g.drawString("%02d:00".format(i), 11, if (i == 0) 12 else y + 4)
            }
        }
        slots.forEachIndexed { day, blocks ->
            for (block in blocks) chip(g, bounds(day, block), block.event, block.event.title)
        }
        if (index in 0 until count) {
            g.font = face(11, true)
            g.color = todayRed
            g.drawString(now.format(DateTimeFormatter.ofPattern("HH:mm")), 10, (nowY + 4).coerceIn(12, 24 * HOUR_PX - 3))
            g.fillOval(edge(index) - 4, nowY - 4, 8, 8)
            g.drawLine(edge(index), nowY, edge(index + 1), nowY)
        }
        drag?.takeIf { it.moved }?.let { feedback(g, it) }
        g.dispose()
    }

    private fun feedback(g: Graphics2D, current: Drag) {
        val change = draft
        val event = change?.items?.first()
        val conflicts = change?.conflicts(events) ?: 0
        val color = if (change == null || conflicts > 0) warning else accent
        var top = current.point.y - 12
        var bottom = current.point.y + 12
        val message = if (change == null || event == null) {
            if (current.originals.firstOrNull()?.editable == false && !current.copying)
                "Read only   ·   Hold $copyKey to copy"
            else "Cannot drop here   ·   Esc to cancel"
        } else {
            layoutDays(change.items, first, count).forEachIndexed { day, blocks ->
                for (block in blocks) {
                    val r = bounds(day, block)
                    if (block.event == event && day == column(current.point.x)) {
                        top = r.y
                        bottom = r.y + r.height
                    }
                    g.color = Color(surface.red, surface.green, surface.blue, 215)
                    g.fillRoundRect(r.x, r.y, r.width, r.height, 9, 9)
                    g.color = Color(color.red, color.green, color.blue, 48)
                    g.fillRoundRect(r.x, r.y, r.width, r.height, 9, 9)
                    g.color = color
                    if (r.height >= 20) g.clipText(block.event.title, r.x + 8, r.y + 16, r.width - 14, 12, true)
                    g.stroke = BasicStroke(2f)
                    g.drawRoundRect(r.x, r.y, r.width - 1, r.height - 1, 9, 9)
                }
            }
            val target = sources.singleOrNull { it.id == event.calendar }?.name ?: "Choose calendar"
            val count = if (change.items.size > 1) " ${change.items.size}" else ""
            val warning = if (conflicts > 0) "   ·   $conflicts busy" else ""
            change.kind.verb + count + "   ·   " + event.period() + warning + "   ·   " + target
        }
        g.font = textFace(message, 13, true)
        val size = min(width - 12, g.fontMetrics.stringWidth(message) + 28)
        val x = (current.point.x - size / 2).coerceIn(6, width - size - 6)
        val view = visibleRect
        val y = when {
            top - 42 >= view.y -> top - 42
            bottom + 42 <= view.y + view.height -> bottom + 8
            else -> max(view.y + 4, current.point.y - 50)
        }
        g.color = color
        g.fillRoundRect(x, y, size, 34, 14, 14)
        g.color = surface
        g.clipText(message, x + 14, y + 22, size - 24, 13, true)
    }
}
