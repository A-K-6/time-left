package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.*
import kotlin.math.max
import kotlin.math.min

private const val GUTTER = 57
private const val HOUR_PX = 64
private val todayRed = Color(0xD74842)
private val grid = Color(0xE3E9E6)
private val faint = Color(0xF8FAF9)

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
    private val select: (Appointment?) -> Unit,
    private val open: (Appointment?, Appointment) -> Unit,
    private val selectDay: (LocalDate) -> Unit,
) : JPanel() {
    private var first = LocalDate.now()
    private var count = 7
    private var colors = emptyMap<String, Color>()
    private var slots = List(count) { emptyList<Block>() }
    private var allDay = List(count) { emptyList<Appointment>() }
    private var now = local(System.currentTimeMillis())
    private var anchor: Point? = null
    private var moving: Appointment? = null
    private var draft: Appointment? = null
    private var resize = false
    private var copying = false
    var selected: Appointment? = null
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
                        if (e.clickCount == 2) open(entries.first(), entries.first()) else select(entries.first())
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
            g.color = white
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
                g.color = if (today) green else muted
                g.drawString(dow, center - 17 - g.fontMetrics.stringWidth(dow), 29)
                if (today) {
                    g.fillRoundRect(center - 14, 11, 28, 28, 12, 12)
                    g.color = white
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
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e) || e.x < GUTTER) return
                requestFocusInWindow()
                anchor = e.point
                moving = hit(e.point)
                copying = e.isAltDown && moving != null
                resize = !copying && nearBottom(e.point)
                if (moving != null) select(moving)
            }
            override fun mouseDragged(e: MouseEvent) {
                val start = anchor ?: return
                if (start.distance(e.point) < 4) return
                val event = moving
                draft = if (event == null) create(start, e.y) else {
                    if (!event.editable && !copying) return
                    val days = if (resize) 0 else column(e.x) - column(start.x)
                    val minutes = snap(e.y) - snap(start.y)
                    val item = if (copying) event.duplicate() else event
                    item.adjust(minutes, days.toLong(), resize)
                }
                scrollRectToVisible(Rectangle(0, e.y.coerceIn(0, height - 1), 1, 1))
                repaint()
            }
            override fun mouseReleased(e: MouseEvent) {
                val start = anchor ?: return
                val original = moving
                val candidate = draft ?: original ?: create(start, start.y)
                anchor = null
                moving = null
                draft = null
                repaint()
                if (original == null || candidate != original || e.clickCount == 2) {
                    select(null)
                    open(if (copying) null else original, candidate)
                }
            }
            override fun mouseMoved(e: MouseEvent) {
                val item = hit(e.point)
                cursor = Cursor.getPredefinedCursor(when {
                    nearBottom(e.point) -> Cursor.S_RESIZE_CURSOR
                    item != null -> Cursor.HAND_CURSOR
                    e.x < GUTTER -> Cursor.DEFAULT_CURSOR
                    else -> Cursor.CROSSHAIR_CURSOR
                })
                toolTipText = item?.let { time(it.start) + " – " + time(it.end) + "  " + it.title }
            }
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
    }

    private fun edge(i: Int) = GUTTER + i * (width - GUTTER) / count
    private fun column(x: Int) = ((x - GUTTER) * count / max(1, width - GUTTER)).coerceIn(0, count - 1)
    private fun snap(y: Int) = (y.coerceIn(0, height) * 4 / HOUR_PX) * 15
    private fun create(point: Point, y: Int): Appointment {
        val date = first.plusDays(column(point.x).toLong())
        val begin = min(snap(point.y), snap(y)).coerceAtMost(1425)
        val stop = max(snap(point.y), snap(y)).takeIf { it > begin } ?: min(1440, begin + 30)
        fun stamp(minutes: Int) = date.atStartOfDay().plusMinutes(minutes.toLong())
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val start = stamp(begin)
        return Appointment("", "", start, stamp(stop).takeIf { it > start } ?: (start + 15 * MINUTE))
    }

    fun showDays(start: LocalDate, days: Int, events: List<Appointment>, sources: List<CalendarSource>) {
        first = start
        count = days
        colors = sources.associate { it.id to Color(it.color) }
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

    fun scrollToNow(initial: Boolean = false) {
        val hour = if (initial && now.hour !in 7..16) 8 else max(0, now.hour - 3)
        val y = max(0, hour * HOUR_PX - 14)
        scrollRectToVisible(Rectangle(0, y, 1, max(1, visibleRect.height)))
    }

    private fun bounds(day: Int, block: Block): Rectangle {
        val space = edge(day + 1) - edge(day) - 3
        val x = edge(day) + 2 + space * block.lane / block.lanes
        val end = edge(day) + 2 + space * (block.lane + 1) / block.lanes
        val y = block.from * HOUR_PX / 60
        return Rectangle(x, y, max(2, end - x - 2), max(8, block.to * HOUR_PX / 60 - y - 2))
    }

    private fun nearBottom(point: Point): Boolean {
        if (point.x < GUTTER) return false
        val day = column(point.x)
        val block = slots[day].lastOrNull { bounds(day, it).contains(point) } ?: return false
        val rect = bounds(day, block)
        return block.event.editable && block.to < 1440 && rect.y + rect.height - point.y <= min(6, rect.height / 3)
    }

    private fun hit(point: Point): Appointment? {
        if (point.x < GUTTER) return null
        val day = column(point.x)
        return slots[day].lastOrNull { bounds(day, it).contains(point) }?.event
    }

    private fun chip(g: Graphics2D, rect: Rectangle, item: Appointment, title: String) {
        if (!g.clipBounds.intersects(rect)) return
        val color = colors[item.calendar] ?: green
        val c = g.create(rect.x, rect.y, rect.width, rect.height) as Graphics2D
        c.color = white
        c.fillRect(0, 0, rect.width, rect.height)
        c.color = Color(color.red, color.green, color.blue, if (item.busy) 40 else 13)
        c.fillRoundRect(0, 0, rect.width, rect.height, 9, 9)
        c.color = color
        c.fillRoundRect(0, 0, 4, rect.height, 4, 4)
        c.color = color.darker().darker()
        c.clipText(title, 8, min(16, rect.height / 2 + 4), rect.width - 12, 12, true)
        if (rect.height >= 37) {
            val period = if (rect.width >= 94) time(item.start) + " – " + time(item.end) else time(item.start)
            c.clipText(period, 8, 32, rect.width - 12, 11, false)
        }
        if (item == selected) {
            c.color = color
            c.stroke = BasicStroke(2f)
            c.drawRoundRect(1, 1, rect.width - 3, rect.height - 3, 8, 8)
            if (item.editable && !item.allDay && rect.height >= 20)
                c.fillRoundRect(rect.width / 2 - 9, rect.height - 5, 18, 3, 3, 3)
        }
        c.dispose()
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        g.color = white
        g.fillRect(0, 0, width, height)
        for (i in 0 until count) {
            val day = first.plusDays(i.toLong())
            g.color = when {
                day == now.toLocalDate() -> Color(0xF3FAF6)
                day.dayOfWeek.value >= 6 -> faint
                else -> white
            }
            g.fillRect(edge(i), 0, edge(i + 1) - edge(i), height)
            g.color = grid
            g.drawLine(edge(i), 0, edge(i), height)
        }
        g.font = face(11)
        for (i in 0 until 24) {
            val y = i * HOUR_PX
            g.color = grid
            g.drawLine(GUTTER - 5, y, width, y)
            g.color = muted
            g.drawString("%02d:00".format(i), 11, if (i == 0) 12 else y + 4)
        }
        slots.forEachIndexed { day, blocks ->
            for (block in blocks) chip(g, bounds(day, block), block.event, block.event.title)
        }
        draft?.let { event ->
            layoutDays(listOf(event), first, count).forEachIndexed { day, blocks ->
                blocks.forEach { chip(g, bounds(day, it), event, time(event.start) + " – " + time(event.end)) }
            }
        }
        val index = (now.toLocalDate().toEpochDay() - first.toEpochDay()).toInt()
        if (index in 0 until count) {
            val y = (now.hour * 60 + now.minute) * HOUR_PX / 60
            g.color = todayRed
            g.fillOval(edge(index) - 4, y - 4, 8, 8)
            g.drawLine(edge(index), y, edge(index + 1), y)
        }
        g.dispose()
    }
}
