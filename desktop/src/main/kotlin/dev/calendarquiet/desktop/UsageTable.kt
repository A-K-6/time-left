package dev.calendarquiet.desktop

import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageItem
import dev.calendarquiet.core.formatUsage
import java.awt.Component
import java.awt.Graphics
import javax.swing.*
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableCellRenderer
import kotlin.math.roundToInt

internal class UsageTable private constructor(
    initial: List<UsageItem>, private val site: Boolean,
    private val marked: (String, Boolean) -> Boolean,
    private val change: ((String, Boolean, Boolean) -> Unit)?,
) : JTable() {
    constructor(day: ScreenDay, site: Boolean, marked: (String, Boolean) -> Boolean,
                change: (String, Boolean, Boolean) -> Unit) :
        this(if (site) day.sites else day.apps, site, marked, change)

    // The local system preview has no connection to saved days or their marks.
    constructor(preview: List<UsageItem>) : this(preview, false, { _, _ -> false }, null)

    private val items = initial.sortedByDescending { it.ms }.toMutableList()
    private data class Name(val full: String, val compact: String)
    private fun labels(): List<Name> {
        // Keep the differing part of package IDs visible when the full label won't fit.
        val common = items.groupBy({ it.name }, { it.id }).filterValues { it.size > 1 }.mapValues { (_, ids) ->
            val prefix = ids.reduce { a, b -> a.commonPrefixWith(b) }.substringBeforeLast('.', "")
            val suffix = ids.reduce { a, b -> a.commonSuffixWith(b) }.substringAfter('.', "")
            prefix to suffix
        }
        return items.map { item ->
            val (prefix, suffix) = common[item.name] ?: return@map Name(item.name, item.name)
            val part = item.id.removePrefix("$prefix.").removeSuffix(".$suffix").ifBlank { item.id }
            Name("${item.name} · ${item.id}", "${item.name} · $part")
        }
    }
    private var names = labels()
    private val marks = items.map { marked(it.id, site) }.toMutableList()
    private val data = object : AbstractTableModel() {
        override fun getRowCount() = items.size
        override fun getColumnCount() = if (change == null) 2 else 3
        override fun getColumnName(column: Int) = when (column) {
            0 -> if (site) "Domain" else "Application"
            1 -> "Time"
            else -> "Distracting"
        }
        override fun getColumnClass(column: Int) = if (column == 2) java.lang.Boolean::class.java else String::class.java
        override fun isCellEditable(row: Int, column: Int) = change != null && column == 2 && isEnabled
        override fun getValueAt(row: Int, column: Int): Any = when (column) {
            0 -> names[row].full
            1 -> formatUsage(items[row].ms)
            else -> marks[row]
        }
        override fun setValueAt(value: Any?, row: Int, column: Int) {
            if (!isCellEditable(row, column) || value !is Boolean) return
            marks[row] = value
            fireTableRowsUpdated(row, row)
            change?.invoke(items[row].id, site, value)
        }
    }
    fun refresh(day: ScreenDay) = refresh(if (site) day.sites else day.apps)

    // Keep keyboard selection attached to the item ID when rankings change.
    fun refresh(rows: List<UsageItem>) {
        if (isEditing) return
        val next = rows.sortedByDescending { it.ms }
        val nextMarks = next.map { marked(it.id, site) }
        if (items == next && marks == nextMarks) return
        val oldRow = selectedRow
        val id = items.getOrNull(oldRow)?.id
        val column = selectedColumn.coerceAtLeast(0)
        items.clear()
        items.addAll(next)
        names = labels()
        marks.clear()
        marks.addAll(nextMarks)
        data.fireTableDataChanged()
        val row = items.indexOfFirst { it.id == id }
        if (row >= 0) {
            setRowSelectionInterval(row, row)
            setColumnSelectionInterval(column, column)
            if (isFocusOwner && row != oldRow) scrollRectToVisible(getCellRect(row, column, true))
        }
    }

    init {
        model = data
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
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
        columnModel.getColumn(0).cellRenderer = UsageBar(items, marks) { names[it].compact }
        val durationWidth = getFontMetrics(font).stringWidth("25 h 59 min 59 s") + ui(20)
        columnModel.getColumn(1).apply {
            minWidth = durationWidth
            maxWidth = durationWidth
            cellRenderer = DefaultTableCellRenderer().apply { horizontalAlignment = SwingConstants.CENTER }
        }
        if (change != null) columnModel.getColumn(2).apply {
            val check = getDefaultRenderer(java.lang.Boolean::class.java)
            minWidth = ui(120)
            maxWidth = ui(120)
            cellRenderer = TableCellRenderer { table, value, selected, focused, row, column ->
                check.getTableCellRendererComponent(table, value, selected, focused, row, column).apply {
                    accessibleContext.accessibleName = "Mark ${names[row].full} as distracting"
                    isEnabled = table.isEnabled
                }
            }
        }
        getAccessibleContext().accessibleName = when {
            change == null -> "Mac app history, read only"
            site -> "Site time by domain"
            else -> "Time by app"
        }
    }
}

// One renderer for the entire list, including days with hundreds of apps.
private class UsageBar(private val items: List<UsageItem>, private val marks: List<Boolean>,
                       private val compact: (Int) -> String) : DefaultTableCellRenderer() {
    private var index = 0

    init { putClientProperty("html.disable", true) }

    override fun getTableCellRendererComponent(table: JTable, value: Any?, selected: Boolean, focus: Boolean,
                                               row: Int, column: Int): Component {
        super.getTableCellRendererComponent(table, value, selected, focus, row, column)
        index = row
        val item = items[row]
        font = textFace(item.name, 14, true)
        border = BorderFactory.createEmptyBorder(0, ui(10), ui(10), ui(12))
        if (value != item.name && preferredSize.width > table.getCellRect(row, column, false).width)
            text = compact(row)
        getAccessibleContext().accessibleName = value.toString()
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
