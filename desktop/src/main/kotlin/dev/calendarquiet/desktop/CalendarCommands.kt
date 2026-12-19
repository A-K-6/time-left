package dev.calendarquiet.desktop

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

    fun show() {
        val search = JTextField().apply {
            putClientProperty("JTextField.placeholderText", "Find a command or shortcut")
            getAccessibleContext().accessibleName = "Find a command"
        }
        val list = JList<String>().apply { fixedCellHeight = 30; selectionMode = ListSelectionModel.SINGLE_SELECTION }
        var matches = commands.toList()
        fun filter() {
            matches = commands.filter { it.name.contains(search.text, true) || it.hint.contains(search.text, true) }
            list.setListData(matches.map { it.name + "     " + it.hint }.toTypedArray())
            if (matches.isNotEmpty()) list.selectedIndex = 0
        }
        filter()
        search.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = filter()
            override fun removeUpdate(e: DocumentEvent) = filter()
            override fun changedUpdate(e: DocumentEvent) = filter()
        })
        val content = panel("insets 6, wrap, gapy 8, fill", "[grow,fill]").apply {
            add(search, "h 36!")
            add(JScrollPane(list).apply { preferredSize = Dimension(390, 280) })
        }
        val pane = object : JOptionPane(content, PLAIN_MESSAGE, OK_CANCEL_OPTION) {
            override fun selectInitialValue() { search.requestFocusInWindow() }
        }
        val dialog = pane.createDialog(owner, "Calendar commands")
        fun accept() { if (list.selectedIndex >= 0) pane.value = JOptionPane.OK_OPTION }
        search.addActionListener { accept() }
        search.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val delta = when (e.keyCode) {
                    KeyEvent.VK_UP -> -1
                    KeyEvent.VK_DOWN -> 1
                    else -> return
                }
                if (matches.isNotEmpty()) {
                    list.selectedIndex = (list.selectedIndex + delta).mod(matches.size)
                    list.ensureIndexIsVisible(list.selectedIndex)
                }
                e.consume()
            }
        })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) { if (e.clickCount == 2) accept() }
        })
        dialog.addWindowListener(object : WindowAdapter() {
            override fun windowOpened(e: WindowEvent) { search.requestFocusInWindow() }
        })
        dialog.isVisible = true
        dialog.dispose()
        if (pane.value == JOptionPane.OK_OPTION) matches.getOrNull(list.selectedIndex)?.action?.invoke()
    }
}
