package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import com.formdev.flatlaf.fonts.inter.FlatInterFont
import dev.calendarquiet.core.TimerState
import net.miginfocom.swing.MigLayout
import java.awt.*
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.*
import kotlin.math.*

internal val warning = Color(0x96401F)
internal val ink = Color(0x152F29)
internal val muted = Color(0x576D65)
internal val green = Color(0x12634E)
internal val mint = Color(0xE2F2E9)
internal val line = Color(0xDAE5DF)
internal val paper = Color(0xF5F8F5)
internal val white = Color.WHITE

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
    background = white
    foreground = green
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
        "borderWidth: 0; focusWidth: 1; hoverBackground: #E4EFE9; pressedBackground: #D7E8DE")
    foreground = green
    font = face(13, true)
}

internal fun JButton.choice() = apply {
    putClientProperty(FlatClientProperties.STYLE, "arc: 18; margin: 8,8,8,8; minimumWidth: 0; " +
        "borderWidth: 0; focusWidth: 1; selectedBackground: #12634E; selectedForeground: #FFFFFF; " +
        "hoverBackground: #D7E8DE; pressedBackground: #B9D7C8")
}

internal fun JButton.primary() = apply {
    putClientProperty(FlatClientProperties.STYLE,
        "arc: 22; focusWidth: 1; background: #12634E; foreground: #FFFFFF; hoverBackground: #0B513F; pressedBackground: #083F31; borderWidth: 0")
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
    g.color = green
    g.fillRoundRect(0, 0, 64, 64, 17, 17)
    g.color = white
    g.stroke = BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
    g.drawOval(14, 17, 36, 36)
    g.drawLine(27, 10, 37, 10)
    g.drawLine(47, 21, 50, 18)
    g.color = Color(0xB9F0AE)
    g.drawLine(32, 35, 32, 24)
    g.drawLine(32, 35, 39, 39)
    g.dispose()
    return image
}

internal class Dial : JPanel(MigLayout("insets 0, fill, gap 0", "[center]", "[grow,bottom]6[]6[grow,top]")) {
    private val caption = label("", 14, green, true)
    private val digits = label("", 72, ink, true)
    private val detail = label("", 14, muted)
    private var fraction = 1.0
    private var accent = green

    init {
        isOpaque = false
        add(caption, "wrap")
        add(digits, "wrap")
        add(detail, "wmax 210, align center")
        detail.horizontalAlignment = SwingConstants.CENTER
    }

    fun display(heading: String, time: String, hint: String, progress: Double, onBreak: Boolean) {
        val color = if (onBreak) Color(0xA45424) else green
        if (accent != color) {
            accent = color
            caption.foreground = accent
            repaint()
        }
        caption.text = heading
        digits.text = time
        val size = when {
            time.length <= 5 -> 72
            time.length <= 7 -> 49
            else -> 38
        }
        if (digits.font.size != size) digits.font = face(size, true)
        if (detail.text != hint) {
            detail.text = hint
            detail.font = textFace(hint, 14)
        }
        val value = progress.coerceIn(0.0, 1.0)
        if (fraction != value) {
            fraction = value
            repaint()
        }
    }

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        val g = graphics.smooth()
        val diameter = min(366, min(width, height)) - 24.0
        val r = diameter / 2
        g.translate(width / 2.0, height / 2.0)
        g.color = white
        val circle = Ellipse2D.Double(-r, -r, diameter, diameter)
        g.fill(circle)
        g.stroke = BasicStroke(7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = line
        g.draw(circle)
        g.color = accent
        g.draw(Arc2D.Double(-r, -r, diameter, diameter, 90.0, -360 * fraction, Arc2D.OPEN))
        val angle = 2 * PI * fraction
        g.color = white
        g.fill(Ellipse2D.Double(r * sin(angle) - 2.5, -r * cos(angle) - 2.5, 5.0, 5.0))
        g.stroke = BasicStroke(1.6f)
        for (i in 0 until 60) {
            val major = i % 5 == 0
            g.color = if (major) Color(0x90A89C) else line
            g.drawLine(0, 16 - r.toInt(), 0, (if (major) 24 else 20) - r.toInt())
            g.rotate(PI / 30)
        }
        g.dispose()
    }
}

internal class Week : JPanel() {
    init { isOpaque = false }
    private var days = listOf<Pair<LocalDate, Int>>()

    fun update(timers: TimerState, day: LocalDate): Int {
        val zone = ZoneId.systemDefault()
        val totals = timers.focusFinishedAt.groupingBy { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }.eachCount()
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
            g.color = if (index == 6) Color(0xDBEDE1) else Color(0xEDF1EE)
            g.fillRoundRect(x - 10, 18, 20, h, 14, 14)
            g.color = green
            if (count > 0) g.fillRoundRect(x - 10, 18 + h - filled, 20, filled.coerceAtLeast(2), 14, 14)
            g.font = face(12, true)
            if (count > 0) g.drawString(count.toString(), x - g.fontMetrics.stringWidth(count.toString()) / 2, 13)
            g.color = if (index == 6) green else muted
            g.font = face(12, index == 6)
            val text = day.format(dayLabel)
            g.drawString(text, x - g.fontMetrics.stringWidth(text) / 2, height - 5)
        }
        g.dispose()
    }
}
