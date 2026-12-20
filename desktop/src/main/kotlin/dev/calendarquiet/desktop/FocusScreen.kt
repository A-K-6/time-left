package dev.calendarquiet.desktop

import java.awt.Dialog
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.*

/** A presentation of the same timer, tick source and actions as Today. */
internal class FocusScreen(owner: JFrame, primary: () -> Unit, extend: () -> Unit) :
    JDialog(owner, "Focus", Dialog.ModalityType.DOCUMENT_MODAL) {
    private val heading = label("", 24, green, true)
    private val digits = label("", 160, ink, true)
    private val detail = label("", 20, muted)
    private val messages = label("", 15, muted)
    private val action = button("") { primary() }.primary()
    private val more = button("+1 min") { extend() }
    private val progress = JProgressBar(0, 1000).apply {
        background = line
        isBorderPainted = false
        getAccessibleContext().accessibleName = "Time remaining"
    }

    init {
        isUndecorated = true
        defaultCloseOperation = DISPOSE_ON_CLOSE
        bounds = owner.graphicsConfiguration.bounds
        contentPane = panel("insets 28, wrap 1, fill, gapy 8, hidemode 3", "[grow,center]",
            "[][grow,bottom][][][][grow,top][]").apply {
            isOpaque = true
            background = paper
            add(button("Exit full screen") { dispose() }.quiet().apply {
                toolTipText = "Return to Today (Esc)"
                background = paper
            }, "align right")
            add(heading)
            add(digits)
            add(progress, "w 64%, h 5!, gapbottom 20")
            add(detail, "wmax 85%")
            add(panel("insets 0, gapx 12, hidemode 3").apply {
                add(action, "w 210!, h 54!")
                add(more, "w 112!, h 54!")
            }, "gaptop 28")
            add(messages)
        }
        rootPane.defaultButton = action
        for (key in listOf(KeyEvent.VK_ESCAPE, KeyEvent.VK_F11))
            rootPane.registerKeyboardAction({ dispose() }, KeyStroke.getKeyStroke(key, 0), JComponent.WHEN_IN_FOCUSED_WINDOW)
        addWindowListener(object : WindowAdapter() {
            override fun windowOpened(e: WindowEvent) { action.requestFocusInWindow() }
        })
    }

    fun display(title: String, time: String, hint: String, fraction: Double, onBreak: Boolean,
                primary: String, enabled: Boolean, showExtend: Boolean, canExtend: Boolean, message: String) {
        heading.text = title
        heading.foreground = if (onBreak) Tone.BREAK.color else green
        val size = minOf(height / 4, width * 10 / (time.length * 8)).coerceIn(48, 320)
        if (digits.font.size != size) digits.font = face(size, true)
        digits.text = time
        if (detail.text != hint) {
            detail.text = hint
            detail.font = textFace(hint, 20)
        }
        progress.value = (fraction * 1000).toInt()
        progress.foreground = heading.foreground
        action.text = primary
        action.isEnabled = enabled
        more.isVisible = showExtend
        more.isEnabled = enabled && canExtend
        messages.text = message
    }
}
