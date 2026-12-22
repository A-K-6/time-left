package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import com.formdev.flatlaf.fonts.inter.FlatInterFont
import dev.calendarquiet.core.TimerState
import dev.calendarquiet.core.SessionPlan
import net.miginfocom.swing.MigLayout
import java.awt.*
import java.awt.image.BufferedImage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.*
import kotlin.math.*

internal fun face(size: Int, strong: Boolean = false) =
    Font(if (strong) FlatInterFont.FAMILY_SEMIBOLD else FlatInterFont.FAMILY, Font.PLAIN, ui(size))

internal fun panel(layout: String, columns: String = "", rows: String = "") =
    JPanel(MigLayout(layout, columns, rows)).apply { isOpaque = false }

internal fun textFace(text: String, size: Int, strong: Boolean = false): Font {
    val font = face(size, strong)
    // Let the platform's composite font choose a script-specific fallback for calendar text.
    return if (font.canDisplayUpTo(text) == -1) font
        else Font(Font.SANS_SERIF, if (strong) Font.BOLD else Font.PLAIN, ui(size))
}

internal fun label(text: String, size: Int = 14, color: Color = ink, strong: Boolean = false) =
    JLabel().apply {
        putClientProperty("html.disable", true)
        this.text = text
        font = textFace(text, size, strong)
        foreground = color
    }

internal fun button(text: String, action: (java.awt.event.ActionEvent) -> Unit) = JButton(text).apply {
    putClientProperty("html.disable", true)
    putClientProperty(FlatClientProperties.STYLE, "arc: 18; margin: 8,12,8,12; minimumWidth: 0")
    font = face(14, true)
    background = surface
    foreground = ink
    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    addActionListener(action)
}

/** Desktop integration can itself start another process. Keep that wait off Swing. */
internal fun externalButton(text: String, fallback: String, launch: () -> Unit) = button(text) { event ->
    val source = event.source as JButton
    source.isEnabled = false
    object : SwingWorker<Unit, Unit>() {
        override fun doInBackground() = launch()
        override fun done() {
            source.isEnabled = true
            if (source.isShowing && runCatching { get() }.isFailure)
                JOptionPane.showMessageDialog(source, fallback)
        }
    }.execute()
}

internal fun JButton.quiet(padding: Int = 9, canvas: Tone = Tone.SURFACE) = apply {
    putClientProperty(FlatClientProperties.STYLE, "arc: 18; margin: 8,$padding,8,$padding; minimumWidth: 0; " +
        "borderWidth: 0; focusWidth: 1; hoverBackground: \$TimeLeft.HOVER; pressedBackground: \$TimeLeft.PRESSED; " +
        "disabledBackground: \$TimeLeft.$canvas; disabledText: \$TimeLeft.MUTED")
    foreground = accent
    font = face(13, true)
}

internal fun JButton.choice(selection: Tone = Tone.TINT) = apply {
    val edge = if (selection == Tone.SURFACE)
        "borderWidth: 1.5; borderColor: \$TimeLeft.STRIP; selectedBorderColor: \$TimeLeft.ACCENT"
        else "borderWidth: 0"
    putClientProperty(FlatClientProperties.STYLE, "arc: 18; margin: 8,8,8,8; minimumWidth: 0; " +
        "$edge; focusWidth: 1; selectedBackground: \$TimeLeft.$selection; selectedForeground: \$TimeLeft.INK; " +
        "hoverBackground: \$TimeLeft.PRESSED; pressedBackground: \$TimeLeft.PRESSED")
}

internal fun JButton.primary() = apply {
    putClientProperty(FlatClientProperties.STYLE,
        "arc: 28; focusWidth: 1; background: \$TimeLeft.ACCENT; foreground: \$TimeLeft.SURFACE; " +
        "focusedBackground: \$TimeLeft.ACCENT; focusColor: \$TimeLeft.INK; " +
        "hoverBackground: \$TimeLeft.ACTION_HOVER; pressedBackground: \$TimeLeft.ACTION_PRESSED; borderWidth: 0")
    font = face(16, true)
}

internal fun Graphics.smooth() = (create() as Graphics2D).apply {
    setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
}

internal fun logo(size: Int): BufferedImage {
    val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    val g = image.graphics.smooth()
    g.scale(size / 64.0, size / 64.0)
    g.color = Color(0x344EDE)
    g.fillRoundRect(0, 0, 64, 64, 17, 17)
    g.color = Color.WHITE
    g.stroke = BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
    g.drawOval(14, 17, 36, 36)
    g.drawLine(27, 10, 37, 10)
    g.drawLine(47, 21, 50, 18)
    g.color = Color(0xFFCC88)
    g.drawLine(32, 35, 32, 24)
    g.drawLine(32, 35, 39, 39)
    g.dispose()
    return image
}

/** The dial shows remaining time. The linear scale is reserved for multi-part plans. */
internal class SessionClock : JPanel(null) {
    private val caption = label("", 14, accent, true)
    private var shortCaption: String? = null
    private val digits = label("", 80, ink, true)
    private val detail = label("", 14, muted)
    private var shortDetail: String? = null
    private val summary = label("", 13, muted)
    private val rail = SessionRail()
    private var fraction = 1.0
    private var rest = false
    // Toggling a planned rest or crossing the gap horizon must not move the clock.
    private val dialHeight get() = height - ui(44)
    private val diameter get() = minOf(width, dialHeight, ui(376))
    private val showRing get() = diameter >= ui(182)

    init {
        isOpaque = false
        for (text in listOf(caption, digits, detail, summary)) {
            text.horizontalAlignment = SwingConstants.CENTER
            add(text)
        }
        add(rail)
    }

    private fun JLabel.fitCaption(short: String?) {
        val full = toolTipText.orEmpty()
        // The circular edge comes closer to the text at both ends of a caption.
        text = short?.takeIf { getFontMetrics(font).stringWidth(full) > width - ui(12) } ?: full
    }

    override fun doLayout() {
        val size = diameter.coerceAtLeast(1)
        val center = dialHeight / 2
        val space = if (showRing) size * 0.76 else width * 0.9
        val fontSize = minOf(space / (digits.text.length * 0.59), size * 0.4).toInt().coerceIn(24, ui(108))
        if (digits.font.size != fontSize) digits.font = face(80, true).deriveFont(fontSize.toFloat())
        val inset = if (showRing) (width - size * 3 / 4) / 2 else 0
        caption.setBounds(inset, center - fontSize / 2 - ui(30), width - inset * 2, ui(24))
        caption.fitCaption(shortCaption)
        digits.setBounds(0, center - size / 4, width, size / 2)
        detail.setBounds(inset, center + fontSize / 2 + ui(5), width - inset * 2, ui(24))
        detail.fitCaption(shortDetail)
        val length = minOf(width, ui(344))
        rail.setBounds((width - length) / 2, height - ui(33), length, ui(7))
        summary.setBounds(0, height - ui(22), width, ui(20))
    }

    override fun paintComponent(graphics: Graphics) {
        if (!showRing) return
        val g = graphics.smooth()
        val size = diameter
        g.translate(width / 2, dialHeight / 2)
        val r = size / 2 - ui(6)
        g.color = surface
        g.fillOval(-r, -r, 2 * r, 2 * r)
        g.stroke = BasicStroke(ui(8).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = if (rest) Tone.REST_TRACK.color else strip
        g.drawOval(-r, -r, 2 * r, 2 * r)
        g.color = if (rest) Tone.REST_BAR.color else accent
        g.draw(java.awt.geom.Arc2D.Double(-r.toDouble(), -r.toDouble(), 2.0 * r, 2.0 * r, 90.0,
            -360.0 * fraction, java.awt.geom.Arc2D.OPEN))
        g.stroke = BasicStroke(ui(3) / 2f)
        if (size >= ui(236)) repeat(60) {
            g.color = if (it % 5 == 0) muted else Tone.RAIL.color
            g.drawLine(0, ui(11) - r, 0, ui(if (it % 5 == 0) 18 else 14) - r)
            g.rotate(Math.PI / 30)
        }
        g.dispose()
    }

    fun display(heading: String, time: String, hint: String, progress: Double, onBreak: Boolean,
                plan: SessionPlan?, shortHint: String?) {
        if (caption.toolTipText != heading) {
            shortCaption = plan?.free?.takeIf { heading == plan.idleHeading }?.let {
                if (it == 0) "Event in <1 min" else "Event in $it min"
            }
            caption.accessibleContext.accessibleName = heading
            caption.text = heading
            caption.font = textFace(heading, 13, true)
            caption.toolTipText = heading
        }
        caption.foreground = if (onBreak) Tone.BREAK.color else accent
        digits.text = time
        if (detail.toolTipText != hint || shortDetail != shortHint) {
            shortDetail = shortHint
            detail.accessibleContext.accessibleName = hint
            detail.text = hint
            detail.font = textFace(hint, 13)
            detail.toolTipText = hint
        }
        summary.text = plan?.summary.orEmpty()
        summary.foreground = if ((plan?.spare ?: 0) < 0) warning else muted
        summary.isVisible = plan?.free != null || plan?.rest != null
        rail.isVisible = summary.isVisible
        rail.display(progress, onBreak, plan)
        fraction = progress.coerceIn(0.0, 1.0)
        rest = onBreak
        repaint()
    }
}

internal class SessionRail : JPanel() {
    private var fraction = 1.0
    private var rest = false
    private var plan: SessionPlan? = null

    init { isOpaque = false }

    fun display(progress: Double, onBreak: Boolean, preview: SessionPlan?) {
        val value = progress.coerceIn(0.0, 1.0)
        if (fraction == value && rest == onBreak && plan == preview) return
        fraction = value
        rest = onBreak
        plan = preview
        getAccessibleContext().accessibleName = preview?.summary ?: "Time remaining"
        repaint()
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        fun segment(x: Int, end: Int, color: Color) {
            if (end <= x) return
            g.color = color
            g.fillRoundRect(x, 0, end - x, height, ui(7), ui(7))
        }
        val preview = plan
        if (preview == null) {
            segment(0, width, Tone.RAIL.color)
            segment(width - (width * fraction).roundToInt(), width, if (rest) Tone.REST_BAR.color else accent)
        } else {
            val leading = if (preview.isBreak) Tone.REST_BAR.color else accent
            val parts = listOf(preview.minutes to leading, (preview.rest ?: 0) to Tone.REST_BAR.color,
                (preview.spare ?: 0) to Tone.RAIL.color).filter { it.first > 0 }
            val space = width - ui(4) * (parts.size - 1)
            var x = 0
            var elapsed = 0
            parts.forEachIndexed { index, (length, color) ->
                elapsed += length
                val end = (space.toDouble() * elapsed / preview.span).roundToInt() + ui(4) * index
                if (index == 0 && fraction < 1.0) {
                    segment(x, end, if (preview.isBreak) Tone.REST_TRACK.color else tint)
                    segment(end - ((end - x) * fraction).roundToInt(), end, color)
                } else segment(x, end, color)
                x = end + ui(4)
            }
        }
        g.dispose()
    }
}

internal class Week : JPanel() {
    init { isOpaque = false }
    private var days = listOf<Pair<LocalDate, Int>>()

    fun update(timers: TimerState, day: LocalDate): Int {
        val zone = ZoneId.systemDefault()
        val totals = timers.progress?.days ?: timers.focusFinishedAt.groupingBy { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }.eachCount()
        days = (6L downTo 0L).map { day.minusDays(it) }.map { it to (totals[it] ?: 0) }
        getAccessibleContext().accessibleName = days.joinToString { (date, count) -> "$date, $count focus sessions" }
        repaint()
        return days.sumOf { it.second }
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.smooth()
        val dayLabel = DateTimeFormatter.ofPattern("EEE")
        val largest = max(4, days.maxOfOrNull { it.second } ?: 0)
        days.forEachIndexed { index, (day, count) ->
            val x = ((index + 0.5) * width / 7).toInt()
            val h = height - ui(44)
            val filled = h * count / largest
            g.color = if (index == 6) tint else strip
            g.fillRoundRect(x - ui(10), ui(18), ui(20), h, ui(14), ui(14))
            g.color = accent
            if (count > 0) g.fillRoundRect(x - ui(10), ui(18) + h - filled, ui(20), filled.coerceAtLeast(2), ui(14), ui(14))
            g.font = face(12, true)
            if (count > 0) g.drawString(count.toString(), x - g.fontMetrics.stringWidth(count.toString()) / 2, ui(13))
            g.color = if (index == 6) accent else muted
            g.font = face(12, index == 6)
            val text = day.format(dayLabel)
            g.drawString(text, x - g.fontMetrics.stringWidth(text) / 2, height - ui(5))
        }
        g.dispose()
    }
}
