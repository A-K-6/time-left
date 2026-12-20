package dev.calendarquiet.desktop

import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.*
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

internal class CalendarCommands(private val owner: JPanel) {
    private data class Command(val name: String, val hint: String, val action: () -> Unit)
    private val commands = mutableListOf<Command>()

    fun bind(key: Int, name: String, mask: Int = 0, action: () -> Unit) {
        val stroke = KeyStroke.getKeyStroke(key, mask)
        val hint = listOf(KeyEvent.getModifiersExText(mask), KeyEvent.getKeyText(key))
            .filter { it.isNotBlank() }.joinToString("+")
        if (name.isNotEmpty()) commands += Command(name, hint, action)
        owner.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(stroke, stroke)
        owner.actionMap.put(stroke, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = action()
        })
    }

    fun show() = picker("Calendar commands", "Find a command or shortcut", commands, false)

    fun events(entries: List<Appointment>, sources: List<CalendarSource>, open: (Appointment) -> Unit) {
        val byId = sources.associateBy { it.id }
        val choices = entries.map { event ->
            val source = byId[event.calendar]
            val access = if (event.editable && source?.writable == true) "" else "Read only   ·   "
            Command(event.title.ifBlank { "Busy" }, access + event.period() + "   ·   " +
                (source?.name ?: "Unavailable")) { open(event) }
        }
        picker("Events", "Find an event or calendar in this view", choices, true)
    }

    private fun picker(title: String, prompt: String, choices: List<Command>, events: Boolean) {
        val search = JTextField().apply {
            putClientProperty("JTextField.placeholderText", prompt)
            getAccessibleContext().accessibleName = prompt
        }
        val list = object : JList<Command>() {
            override fun getScrollableTracksViewportWidth() = true
        }.apply {
            fixedCellHeight = ui(if (events) 60 else 38)
            fixedCellWidth = ui(if (events) 480 else 390)
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            val name = label("")
            val hint = label("", 12, muted)
            val row = JPanel(BorderLayout(8, 2)).apply {
                border = BorderFactory.createEmptyBorder(5, 10, 5, 10)
                add(name, BorderLayout.CENTER)
                add(hint, if (events) BorderLayout.SOUTH else BorderLayout.EAST)
            }
            cellRenderer = ListCellRenderer { _, value, _, selected, _ ->
                row.background = if (selected) tint else surface
                name.text = value.name
                name.font = textFace(value.name, 14, events)
                hint.text = value.hint
                hint.font = textFace(value.hint, 12)
                row.accessibleContext.accessibleName = value.name + ", " + value.hint
                row
            }
        }
        val count = label("", 12, muted)
        val open = button(if (events) "Open" else "Run") { search.postActionEvent() }.primary()
        fun filter() {
            val query = search.text.trim()
            val matches = choices.filter { it.name.contains(query, true) || it.hint.contains(query, true) }
            list.setListData(matches.toTypedArray())
            open.isEnabled = matches.isNotEmpty()
            count.text = if (matches.isEmpty()) "No matches" else "${matches.size} of ${choices.size}"
            if (matches.isNotEmpty()) list.selectedIndex = 0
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
            add(open, "h 42!, w 94!")
        }
        val dialog = JDialog(SwingUtilities.getWindowAncestor(owner), title, java.awt.Dialog.ModalityType.APPLICATION_MODAL)
        dialog.contentPane = content.apply { border = BorderFactory.createEmptyBorder(8, 8, 8, 8) }
        dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        dialog.rootPane.defaultButton = open
        dialog.rootPane.registerKeyboardAction({ dialog.dispose() }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW)
        dialog.pack()
        dialog.fit(if (events) 560 else 484, 492, 420, 300)
        dialog.setLocationRelativeTo(owner)
        var chosen: Command? = null
        fun accept() {
            chosen = list.selectedValue ?: return
            dialog.dispose()
        }
        search.addActionListener { accept() }
        search.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val delta = when (e.keyCode) {
                    KeyEvent.VK_UP -> -1
                    KeyEvent.VK_DOWN -> 1
                    else -> return
                }
                if (list.model.size > 0) {
                    list.selectedIndex = (list.selectedIndex + delta).mod(list.model.size)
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
        dialog.isVisible = true
        dialog.dispose()
        chosen?.action?.invoke()
    }
}
