package dev.calendarquiet.desktop

import dev.calendarquiet.core.calendarTitleText
import java.awt.Color
import java.awt.FontMetrics
import java.awt.Rectangle
import java.awt.event.MouseEvent
import java.util.regex.Pattern
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JToolTip
import javax.swing.ToolTipManager

// Swing tooltips inherit neither the label's plain text setting nor its script-specific font.
internal class CalendarToolTip(owner: JComponent) : JToolTip() {
    init {
        component = owner
        putClientProperty("html.disable", true)
    }

    override fun setTipText(text: String?) {
        font = textFace(text.orEmpty(), 14)
        super.setTipText(text)
    }

    override fun addNotify() {
        super.addNotify()
        component.putClientProperty(CalendarToolTip::class.java, this)
    }

    override fun removeNotify() {
        component.putClientProperty(CalendarToolTip::class.java, null)
        super.removeNotify()
    }
}

// Swing keeps an open popup's text even if the owner's tooltip is cleared.
internal fun JComponent.dismissCalendarTip() {
    if (getClientProperty(CalendarToolTip::class.java) == null) return
    ToolTipManager.sharedInstance().mouseExited(
        MouseEvent(this, MouseEvent.MOUSE_EXITED, System.currentTimeMillis(), 0, -1, -1, 0, false))
}

internal open class CalendarLabel(color: Color) : JLabel() {
    init {
        putClientProperty("html.disable", true)
        foreground = color
    }

    override fun createToolTip() = CalendarToolTip(this)

    override fun setToolTipText(text: String?) {
        if (text != toolTipText) dismissCalendarTip()
        super.setToolTipText(text)
    }
}

internal data class CalendarTarget(val bounds: Rectangle, val items: List<Appointment>)

/**
 * Assign lanes to the actual desktop targets. The stored occurrence and the drag delta
 * keep their real times, even for the last few minutes before midnight.
 */
internal fun calendarTargets(blocks: List<Block>, left: Int, right: Int, hour: Int): List<CalendarTarget> {
    val minHeight = ui(32)
    val gap = ui(2)
    val space = (right - left - 2 * gap).coerceAtLeast(1)
    val spans = inLanes(blocks.map { block ->
        val y = minOf(block.from * hour / 60, hour * 24 - minHeight)
        block.copy(from = y, to = maxOf(y + minHeight, block.to * hour / 60))
    })
    val targets = mutableListOf<CalendarTarget>()
    var i = 0
    while (i < spans.size) {
        val span = spans[i]
        if (span.lanes > 1 && space / span.lanes < ui(54)) {
            // Once grouped, the minimum hit height is needed only once. Don't swallow a
            // separate meeting just because a five-minute event ended shortly before it.
            val first = i++
            var bottom = span.to
            while (i < spans.size && spans[i].from < bottom) {
                bottom = maxOf(bottom, blocks[i].to * hour / 60)
                i++
            }
            val rect = Rectangle(left + gap, span.from, space, bottom - span.from)
            targets += CalendarTarget(rect, blocks.subList(first, i).map { it.event })
        } else {
            val x = left + gap + (space + gap) * span.lane / span.lanes
            val end = left + (space + gap) * (span.lane + 1) / span.lanes
            val rect = Rectangle(x, span.from, end - x, span.to - span.from)
            targets += CalendarTarget(rect, listOf(span.event))
            i++
        }
    }
    return targets
}

private val grapheme = Pattern.compile("\\X")

// Fit raw graphemes first so ellipsis never splits an isolate. Only shape the visible text.
internal fun FontMetrics.fitCalendarTitle(value: String, space: Int) =
    calendarTitleText(fitCalendarText(value, space))

internal fun calendarTitleLabel(value: String, size: Int = 14, strong: Boolean = false) =
    label(calendarTitleText(value), size, ink, strong).apply {
        font = textFace(value, size, strong)
        accessibleContext.accessibleName = value
    }

/** Java 17's extended grapheme matcher keeps joined emoji and combining marks intact. */
internal fun FontMetrics.fitCalendarText(value: String, space: Int): String {
    if (space <= 0) return ""
    if (stringWidth(value) <= space) return value
    var low = 0
    var high = value.length
    while (low + 1 < high) {
        val middle = (low + high) / 2
        if (stringWidth(value.take(middle) + "…") <= space) low = middle else high = middle
    }
    val clusters = grapheme.matcher(value)
    var end = 0
    while (clusters.find() && clusters.end() <= low) end = clusters.end()
    val prefix = value.take(end).trimEnd()
    return if (prefix.isEmpty()) "" else "$prefix…"
}
