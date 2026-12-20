package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageItem
import java.awt.Component
import java.awt.Graphics
import javax.swing.*
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer
import kotlin.math.roundToInt

internal fun usageDuration(ms: Long?): String {
    if (ms == null) return "—"
    val minutes = ms / MINUTE
    return when {
        ms == 0L -> "0 min"
        minutes < 1 -> "<1 min"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0L -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}

internal fun usageRows(
    day: ScreenDay, site: Boolean,
    marked: (String, Boolean) -> Boolean,
    change: (String, Boolean, Boolean) -> Unit,
): JTable {
    val items = (if (site) day.sites else day.apps).sortedByDescending { it.ms }
    val marks = items.map { marked(it.id, site) }.toMutableList()
    val model = object : AbstractTableModel() {
        override fun getRowCount() = items.size
        override fun getColumnCount() = 3
        override fun getColumnName(column: Int) = when (column) {
            0 -> if (site) "Domain" else "Application"
            1 -> "Time"
            else -> "Distracting"
        }
        override fun getColumnClass(column: Int) = if (column == 2) java.lang.Boolean::class.java else String::class.java
        override fun isCellEditable(row: Int, column: Int) = column == 2
        override fun getValueAt(row: Int, column: Int): Any = when (column) {
            0 -> items[row].name
            1 -> usageDuration(items[row].ms)
            else -> marks[row]
        }
        override fun setValueAt(value: Any?, row: Int, column: Int) {
            if (column != 2 || value !is Boolean) return
            marks[row] = value
            fireTableRowsUpdated(row, row)
            change(items[row].id, site, value)
        }
    }
    return JTable(model).apply {
        rowHeight = ui(54)
        background = surface
        foreground = ink
        selectionBackground = tint
        selectionForeground = ink
        setShowGrid(false)
        tableHeader.reorderingAllowed = false
        tableHeader.resizingAllowed = false
        font = face(14, true)
        tableHeader.font = face(13, true)
        tableHeader.preferredSize = java.awt.Dimension(0, ui(38))
        tableHeader.foreground = muted
        tableHeader.background = surface
        tableHeader.defaultRenderer = object : DefaultTableCellRenderer() {
            override fun getTableCellRendererComponent(table: JTable, value: Any?, selected: Boolean,
                                                      focus: Boolean, row: Int, column: Int): Component {
                text = value.toString()
                font = table.tableHeader.font
                foreground = muted
                background = surface
                horizontalAlignment = if (column == 0) SwingConstants.LEFT else SwingConstants.CENTER
                border = BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, line),
                    BorderFactory.createEmptyBorder(0, ui(10), 0, ui(10)))
                return this
            }
        }
        columnModel.getColumn(0).cellRenderer = UsageBar(items, marks)
        columnModel.getColumn(1).apply {
            minWidth = ui(116)
            maxWidth = ui(116)
            cellRenderer = DefaultTableCellRenderer().apply { horizontalAlignment = SwingConstants.CENTER }
        }
        columnModel.getColumn(2).apply { minWidth = ui(120); maxWidth = ui(120) }
        accessibleContext.accessibleName = if (site) "Site time by domain" else "Time by app"
    }
}

// One renderer for the entire list, including days with hundreds of apps.
private class UsageBar(private val items: List<UsageItem>, private val marks: List<Boolean>) : DefaultTableCellRenderer() {
    private var index = 0

    init { putClientProperty("html.disable", true) }

    override fun getTableCellRendererComponent(table: JTable, value: Any?, selected: Boolean, focus: Boolean,
                                               row: Int, column: Int): Component {
        super.getTableCellRendererComponent(table, value, selected, focus, row, column)
        index = row
        val item = items[row]
        font = textFace(item.name, 14, true)
        border = BorderFactory.createEmptyBorder(0, ui(10), ui(10), ui(12))
        toolTipText = if (item.name == item.id) item.name else "${item.name} · ${item.id}"
        return this
    }

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        val g = graphics.smooth()
        val track = (width - ui(22)).coerceAtLeast(1)
        g.color = strip
        g.fillRoundRect(ui(10), height - ui(11), track, ui(5), ui(5), ui(5))
        g.color = if (marks[index]) Tone.REST_BAR.color else accent
        val length = (track.toDouble() * items[index].ms / items.first().ms.coerceAtLeast(1)).roundToInt()
        g.fillRoundRect(ui(10), height - ui(11), length.coerceAtLeast(3), ui(5), ui(5), ui(5))
        g.dispose()
    }
}
