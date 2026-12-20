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
    Font(if (strong) FlatInterFont.FAMILY_SEMIBOLD else FlatInterFont.FAMILY, Font.PLAIN, size)

internal fun panel(layout: String, columns: String = "", rows: String = "") =
    JPanel(MigLayout(layout, columns, rows)).apply { isOpaque = false }

internal fun textFace(text: String, size: Int, strong: Boolean = false): Font {
    val font = face(size, strong)
    // Let the platform's composite font choose a script-specific fallback for calendar text.
    return if (font.canDisplayUpTo(text) == -1) font
        else Font(Font.SANS_SERIF, if (strong) Font.BOLD else Font.PLAIN, size)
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
    putClientProperty(FlatClientProperties.STYLE, "arc: 18; margin: 7,13,7,13; minimumWidth: 0")
    font = face(14, true)
    background = surface
    foreground = accent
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

internal fun JButton.quiet() = apply {
    putClientProperty(FlatClientProperties.STYLE, "arc: 16; margin: 8,10,8,10; minimumWidth: 0; " +
        "borderWidth: 0; focusWidth: 1; hoverBackground: \$TimeLeft.HOVER; pressedBackground: \$TimeLeft.PRESSED")
    foreground = accent
    font = face(13, true)
}

internal fun JButton.choice() = apply {
    putClientProperty(FlatClientProperties.STYLE, "arc: 18; margin: 8,8,8,8; minimumWidth: 0; " +
        "borderWidth: 0; focusWidth: 1; selectedBackground: \$TimeLeft.TINT; selectedForeground: \$TimeLeft.ACCENT; " +
        "hoverBackground: \$TimeLeft.PRESSED; pressedBackground: \$TimeLeft.PRESSED")
}

internal fun JButton.primary() = apply {
    putClientProperty(FlatClientProperties.STYLE,
        "arc: 22; focusWidth: 1; background: \$TimeLeft.ACCENT; foreground: \$TimeLeft.SURFACE; hoverBackground: \$TimeLeft.ACTION_HOVER; pressedBackground: \$TimeLeft.ACTION_PRESSED; borderWidth: 0")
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

/** The same focus, rest and free-space scale is used in the Android timer. */
internal class SessionClock : JPanel(MigLayout("insets 0, fill, wrap, gapy 5", "[grow,center]",
    "[grow,bottom][][top][][grow,top]")) {
    private val caption = label("", 16, accent, true)
    private val digits = label("", 104, ink, true)
    private val detail = label("", 15, muted)
    private val summary = label("", 13, muted)
    private val rail = SessionRail()

    init {
        isOpaque = false
        add(caption, "wmax 352")
        add(digits)
        add(detail, "wmax 350")
        add(rail, "gaptop 22, w 352!, h 10!")
        add(summary, "gaptop 5")
        for (text in listOf(caption, detail, summary)) text.horizontalAlignment = SwingConstants.CENTER
    }

    fun display(heading: String, time: String, hint: String, progress: Double, onBreak: Boolean,
                plan: SessionPlan?, footer: String) {
        caption.text = heading
        caption.foreground = if (onBreak) Tone.BREAK.color else accent
        caption.font = textFace(heading, 16, true)
        digits.text = time
        val size = when {
            time.length <= 5 -> 104
            time.length <= 7 -> 77
            else -> 60
        }
        if (digits.font.size != size) digits.font = face(size, true)
        if (detail.text != hint) {
            detail.text = hint
            detail.font = textFace(hint, 15)
            detail.toolTipText = hint
        }
        summary.text = plan?.summary ?: footer
        summary.foreground = if ((plan?.spare ?: 0) < 0) warning else muted
        rail.display(progress, onBreak, plan)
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
            g.fillRoundRect(x, 0, end - x, height, 7, 7)
        }
        val preview = plan
        if (preview == null) {
            segment(0, width, Tone.RAIL.color)
            segment(width - (width * fraction).roundToInt(), width, if (rest) Tone.REST_BAR.color else accent)
        } else {
            val leading = if (preview.isBreak) Tone.REST_BAR.color else accent
            val parts = listOf(preview.minutes to leading, (preview.rest ?: 0) to Tone.REST_BAR.color,
                (preview.spare ?: 0) to Tone.RAIL.color).filter { it.first > 0 }
            val space = width - 4 * (parts.size - 1)
            var x = 0
            var elapsed = 0
            parts.forEachIndexed { index, (length, color) ->
                elapsed += length
                val end = (space.toDouble() * elapsed / preview.span).roundToInt() + 4 * index
                if (index == 0 && fraction < 1.0) {
                    segment(x, end, if (preview.isBreak) Tone.REST_TRACK.color else tint)
                    segment(end - ((end - x) * fraction).roundToInt(), end, color)
                } else segment(x, end, color)
                x = end + 4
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
            val h = height - 44
            val filled = h * count / largest
            g.color = if (index == 6) tint else strip
            g.fillRoundRect(x - 10, 18, 20, h, 14, 14)
            g.color = accent
            if (count > 0) g.fillRoundRect(x - 10, 18 + h - filled, 20, filled.coerceAtLeast(2), 14, 14)
            g.font = face(12, true)
            if (count > 0) g.drawString(count.toString(), x - g.fontMetrics.stringWidth(count.toString()) / 2, 13)
            g.color = if (index == 6) accent else muted
            g.font = face(12, index == 6)
            val text = day.format(dayLabel)
            g.drawString(text, x - g.fontMetrics.stringWidth(text) / 2, height - 5)
        }
        g.dispose()
    }
}
