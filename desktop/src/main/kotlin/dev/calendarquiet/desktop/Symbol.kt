package dev.calendarquiet.desktop

import java.awt.BasicStroke
import java.awt.Component
import java.awt.Graphics
import javax.swing.Icon
import javax.swing.JButton

/** Stroke icons inherit the control's foreground in both appearances. */
internal enum class Symbol : Icon {
    HISTORY, DEVICES, SETTINGS, CALENDAR, MINI, EXPAND, TIMER, PLAY, PAUSE, CLOSE, LOCK, CHART, CHECK, REFRESH;

    override fun getIconWidth() = ui(18)
    override fun getIconHeight() = ui(18)

    override fun paintIcon(c: Component, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.smooth()
        g.translate(x, y)
        g.scale(iconWidth / 18.0, iconHeight / 18.0)
        g.color = if (c.isEnabled) c.foreground else muted
        g.stroke = BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        with(g) {
            when (this@Symbol) {
                HISTORY -> {
                    drawArc(2, 2, 14, 14, 166, 318)
                    drawPolyline(intArrayOf(1, 2, 6), intArrayOf(3, 7, 6), 3)
                    drawPolyline(intArrayOf(9, 9, 12), intArrayOf(5, 9, 11), 3)
                }
                DEVICES -> {
                    drawRoundRect(1, 2, 15, 11, 3, 3)
                    drawLine(6, 16, 10, 16)
                    drawLine(8, 13, 8, 16)
                    color = c.background
                    fillRect(11, 6, 7, 11)
                    color = c.foreground
                    drawRoundRect(11, 6, 6, 11, 2, 2)
                }
                SETTINGS -> {
                    for ((row, dot) in listOf(4 to 6, 9 to 12, 14 to 7)) {
                        drawLine(2, row, dot - 2, row)
                        drawLine(dot + 2, row, 16, row)
                        drawOval(dot - 2, row - 2, 4, 4)
                    }
                }
                CALENDAR -> {
                    drawRoundRect(2, 3, 14, 13, 4, 4)
                    drawLine(2, 7, 16, 7)
                    drawLine(6, 1, 6, 5)
                    drawLine(12, 1, 12, 5)
                    fillOval(5, 10, 3, 3)
                }
                MINI -> {
                    drawRoundRect(1, 3, 16, 12, 4, 4)
                    fillRoundRect(8, 8, 7, 5, 2, 2)
                }
                EXPAND -> repeat(4) {
                    drawPolyline(intArrayOf(2, 2, 6), intArrayOf(6, 2, 2), 3)
                    rotate(Math.PI / 2, 9.0, 9.0)
                }
                TIMER -> {
                    drawOval(2, 3, 14, 14)
                    drawLine(7, 1, 11, 1)
                    drawLine(9, 10, 12, 7)
                }
                PLAY -> fillPolygon(intArrayOf(4, 16, 4), intArrayOf(2, 9, 16), 3)
                PAUSE -> for (left in listOf(4, 11)) fillRoundRect(left, 2, 4, 14, 2, 2)
                CLOSE -> {
                    drawLine(4, 4, 14, 14)
                    drawLine(4, 14, 14, 4)
                }
                LOCK -> {
                    drawArc(5, 1, 8, 10, 0, 180)
                    drawRoundRect(3, 7, 12, 9, 3, 3)
                    drawLine(9, 10, 9, 12)
                }
                CHART -> for ((left, top) in listOf(3 to 9, 9 to 3, 15 to 6))
                    fillRoundRect(left - 2, top, 4, 16 - top, 3, 3)
                CHECK -> drawPolyline(intArrayOf(3, 7, 15), intArrayOf(9, 13, 5), 3)
                REFRESH -> {
                    drawArc(2, 2, 14, 14, 60, 300)
                    drawPolyline(intArrayOf(16, 16, 12), intArrayOf(2, 7, 7), 3)
                }
            }
        }
        g.dispose()
    }
}

internal fun JButton.withSymbol(symbol: Symbol) = apply {
    icon = symbol
    iconTextGap = ui(7)
}

internal fun JButton.timerAction(action: String) {
    text = action
    icon = when (action) {
        "Pause" -> Symbol.PAUSE
        "Dismiss" -> Symbol.CLOSE
        else -> Symbol.PLAY
    }
    iconTextGap = ui(9)
}
