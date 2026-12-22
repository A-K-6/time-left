package dev.calendarquiet.desktop

import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.*
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

internal class CalendarCommands(private val owner: JPanel) {
    private data class Command(val name: String, val hint: String, val action: () -> Unit, val item: Appointment? = null)
    private val commands = mutableListOf<Command>()
    private var updatePicker: ((List<Appointment>) -> Unit)? = null

    fun eventsChanged(events: List<Appointment>) { updatePicker?.invoke(events) }

    fun bind(key: Int, name: String, mask: Int = 0, action: () -> Unit) =
        register(key, name, mask, false, action)

    // Let the opening letter finish typing on the grid before a modal text field takes focus.
    fun bindOnRelease(key: Int, name: String, action: () -> Unit) =
        register(key, name, 0, true, action)

    private fun register(key: Int, name: String, mask: Int, onRelease: Boolean, action: () -> Unit) {
        val stroke = KeyStroke.getKeyStroke(key, mask, onRelease)
        val hint = listOf(KeyEvent.getModifiersExText(mask), KeyEvent.getKeyText(key))
            .filter { it.isNotBlank() }.joinToString("+")
        if (name.isNotEmpty()) commands += Command(name, hint, action)
        owner.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(stroke, stroke)
        owner.actionMap.put(stroke, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = action()
        })
    }

    fun show() = picker("Calendar commands", "Find a command or shortcut", commands, false)

    fun events(entries: List<Appointment>, sources: List<CalendarSource>, selectOnly: Boolean,
               open: (Appointment) -> Unit) {
        val byId = sources.associateBy { it.id }
        val choices = entries.map { event ->
            val source = byId[event.calendar]
            val access = if (event.editable && source?.writable == true) "" else "   ·   Read only"
            Command(event.title.ifBlank { "Busy" }, event.period() + "   ·   " +
                (source?.name ?: "Unavailable") + access, { open(event) }, event)
        }
        picker(if (selectOnly) "Choose an event" else "Events", "Find an event or calendar in this view", choices,
            true, selectOnly)
    }

    private fun picker(title: String, prompt: String, entries: List<Command>, events: Boolean, selectOnly: Boolean = false) {
        var choices = entries
        val search = JTextField().apply {
            putClientProperty("JTextField.placeholderText", prompt)
            getAccessibleContext().accessibleName = prompt
        }
        val list = object : JList<Command>() {
            override fun getScrollableTracksViewportWidth() = true
            override fun createToolTip() = CalendarToolTip(this)
        }.apply {
            fixedCellHeight = ui(if (events) 60 else 38)
            fixedCellWidth = ui(if (events) 480 else 390)
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            toolTipText = ""
            val name = label("")
            val hint = label("", 12, muted)
            val row = JPanel(BorderLayout(8, 2)).apply {
                border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                add(name, BorderLayout.CENTER)
                add(hint, if (events) BorderLayout.SOUTH else BorderLayout.EAST)
            }
            cellRenderer = ListCellRenderer { list, value, _, selected, _ ->
                row.background = if (selected) tint else surface
                name.font = textFace(value.name, 14, events)
                hint.font = textFace(value.hint, 12)
                val space = list.width - row.insets.left - row.insets.right - ui(2)
                name.text = if (events) name.getFontMetrics(name.font).fitCalendarTitle(value.name, space) else value.name
                name.accessibleContext.accessibleName = value.name
                hint.text = if (events) hint.getFontMetrics(hint.font).fitCalendarText(value.hint, space) else value.hint
                row.accessibleContext.accessibleName = value.name + ", " + value.hint
                row.toolTipText = row.accessibleContext.accessibleName
                row
            }
        }
        val count = label("", 12, muted)
        val open = button(if (selectOnly) "Select" else if (events) "Open" else "Run") { search.postActionEvent() }.primary()
        list.addListSelectionListener { open.isEnabled = !list.isSelectionEmpty }
        fun filter(keepSelection: Boolean = false) {
            val selected = list.selectedValue
            val query = search.text.trim()
            val matches = choices.filter { it.name.contains(query, true) || it.hint.contains(query, true) }
            list.setListData(matches.toTypedArray())
            count.text = if (matches.isEmpty()) "No matches" else "${matches.size} of ${choices.size}"
            if (keepSelection) {
                if (selected in matches) list.setSelectedValue(selected, true)
            } else if (matches.isNotEmpty()) list.selectedIndex = 0
            open.isEnabled = !list.isSelectionEmpty
        }
        filter()
        search.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = filter()
            override fun removeUpdate(e: DocumentEvent) = filter()
            override fun changedUpdate(e: DocumentEvent) = filter()
        })
        val content = panel("insets 12, wrap, gapy 12, fill", "[grow,fill]", "[][][grow,fill][]").apply {
            background = surface
            isOpaque = true
            add(label(title, 20, strong = true))
            add(search, "h 42!")
            add(verticalScroll(list).apply { preferredSize = Dimension(list.fixedCellWidth + ui(24), ui(288)) })
            add(count, "split 3, growx")
            add(button("Cancel") { SwingUtilities.getWindowAncestor(this).dispose() }.quiet())
            add(open, "h 48!, w 94!")
        }
        val dialog = JDialog(SwingUtilities.getWindowAncestor(owner), title, java.awt.Dialog.ModalityType.APPLICATION_MODAL)
        dialog.contentPane = content.apply { border = BorderFactory.createEmptyBorder(8, 8, 8, 8) }
        dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        dialog.rootPane.defaultButton = open
        dialog.rootPane.registerKeyboardAction({ dialog.dispose() }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW)
        dialog.pack()
        dialog.fit(if (events) 560 else 484, if (events) 530 else 492, 420, 300)
        dialog.setLocationRelativeTo(owner)
        var chosen: Command? = null
        fun accept() {
            chosen = list.selectedValue ?: return
            dialog.dispose()
        }
        search.addActionListener { accept() }
        list.registerKeyboardAction({ accept() }, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), JComponent.WHEN_FOCUSED)
        search.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val delta = when (e.keyCode) {
                    KeyEvent.VK_UP -> -1
                    KeyEvent.VK_DOWN -> 1
                    else -> return
                }
                if (list.model.size > 0) {
                    val index = if (list.isSelectionEmpty && delta < 0) 0 else list.selectedIndex
                    list.selectedIndex = (index + delta).mod(list.model.size)
                    list.ensureIndexIsVisible(list.selectedIndex)
                }
                e.consume()
            }
        })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && list.getCellBounds(list.selectedIndex, list.selectedIndex)?.contains(e.point) == true)
                    accept()
            }
        })
        dialog.addWindowListener(object : WindowAdapter() {
            override fun windowOpened(e: WindowEvent) { search.requestFocusInWindow() }
        })
        // A modal picker keeps processing provider updates. Remove lost rows even from
        // the search results, without moving a pending choice to a different occurrence.
        if (events) updatePicker = { current ->
            val available = current.toHashSet()
            val remaining = choices.filter { it.item in available }
            if (remaining.size != choices.size) {
                list.dismissCalendarTip()
                choices = remaining
                filter(keepSelection = true)
                if (remaining.isEmpty()) dialog.dispose()
            }
        }
        try {
            dialog.isVisible = true
        } finally {
            if (events) updatePicker = null
            dialog.dispose()
        }
        chosen?.action?.invoke()
    }
}
