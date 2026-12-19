package dev.calendarquiet.desktop

import java.awt.*
import java.awt.event.KeyEvent
import java.net.URI
import javax.swing.*
import javax.swing.filechooser.FileNameExtensionFilter

/** One connection flow shared by the timer and the calendar sidebar. */
internal class CalendarConnections(private val model: ScheduleModel, private val apple: Boolean = mac) {
    private var dialog: JDialog? = null
    private var refreshView: (() -> Unit)? = null

    fun update() { refreshView?.invoke() }

    fun show(parent: Component) {
        val owner = if (parent is Window) parent else SwingUtilities.getWindowAncestor(parent)
        val window = JDialog(owner, "Calendar setup", Dialog.ModalityType.APPLICATION_MODAL)
        dialog = window
        val status = JTextArea(2, 36).apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            font = face(13)
        }
        val provider = if (apple) "Apple Calendar" else "GNOME Calendar"
        val open = button(if (apple) "Open Apple Calendar" else "Online Accounts") {
            try {
                if (apple) ProcessBuilder("/usr/bin/open", "-b", "com.apple.iCal").start()
                else ProcessBuilder("gnome-control-center", "online-accounts").start()
            } catch (_: Exception) {
                problem(if (apple) "Open Calendar from Applications." else "Open Online Accounts in GNOME Settings.")
            }
        }
        val connect = button("") {
            if (model.usingDevice) model.refresh() else model.useDevice(true, ::problem)
        }.primary()
        val disconnect = compactButton("Disconnect") {
            if (JOptionPane.showConfirmDialog(window, "Hide device calendars and forget their selection?",
                    provider, JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
                model.useDevice(false, ::problem)
        }
        val google = compactButton(if (model.connected) "Google settings" else "Google API setup") {
            googleSettings()
        }
        val file = compactButton(if (model.hasFile) "Manage .ics" else "Open .ics") {
            fileSettings()
        }
        val done = button("Done") { window.dispose() }
        val body = panel("insets 24, fillx, wrap 1, gapy 8, hidemode 3", "[460!,fill]").apply {
            background = white
            isOpaque = true
            add(label("Google Calendar", 24, ink, true))
            add(label(if (apple) "Connect through your Mac" else "Connect through GNOME", 15, green, true))
            add(label(if (apple) "1    In Apple Calendar, choose Calendar → Add Account → Google."
                      else "1    In Online Accounts, add Google and enable Calendars.", 13), "gaptop 10")
            add(label(if (apple) "2    Sign in and check that your events appear in Apple Calendar."
                      else "2    Check that your events appear in GNOME Calendar.", 13))
            add(label(if (apple) "3    Return here and allow full calendar access when prompted."
                      else "3    Return here to read your calendars with Evolution Data Server.", 13))
            add(panel("insets 0, fillx, gapx 8", "[grow,fill,sg][grow,fill,sg]").apply {
                add(open, "h 42!")
                add(connect, "h 42!")
            }, "gaptop 6")
            add(status, "h 52!, wmin 0")
            add(disconnect, "align left, w pref!")
            add(JSeparator(), "gaptop 6, gapbottom 6")
            add(label("Other options", 15, ink, true))
            add(label("Link a read-only file or use your own Google Cloud credentials.", 13, muted))
            add(panel("insets 0, fillx, gapx 8", "[][][grow][]").apply {
                add(file)
                add(google)
                add(done, "skip 1, w 85!")
            })
        }
        refreshView = {
            val sources = model.deviceSources
            val writable = sources.count { it.writable }
            connect.text = if (model.usingDevice) "Refresh calendars" else "Use $provider"
            connect.isEnabled = !model.working && !model.loading
            disconnect.isVisible = model.usingDevice
            disconnect.isEnabled = !model.working
            file.text = if (model.hasFile) "Manage .ics" else "Open .ics"
            google.text = if (model.connected) "Google settings" else "Google API setup"
            file.isEnabled = !model.working
            google.isEnabled = !model.working
            status.foreground = if (model.issue == null) muted else Color(0x9B392B)
            status.text = when {
                model.signingIn -> "Finish Google sign-in in your browser."
                model.loading || model.working -> "Checking calendars…"
                model.issue != null -> model.issue
                !model.usingDevice && model.connected -> "Google Calendar is connected directly. Manage it in Google settings."
                !model.usingDevice && model.hasFile -> "Calendar file linked. Use Manage .ics to replace or remove it."
                !model.usingDevice -> if (apple) "Time Left can read your Mac calendars. When you save an event, it goes to the calendar you choose."
                    else "Device calendars are read-only. You can also use an .ics file."
                sources.isEmpty() -> "No calendars found. Check your account in $provider, then refresh here."
                apple && writable == 0 -> "All calendars are read-only. Add a writable account in Apple Calendar, then refresh."
                apple -> "${sources.size} found · $writable writable. In New event, choose your Google calendar from the Calendar menu."
                else -> "${sources.size} calendars found. Choose which ones to show in the calendar sidebar."
            }
            window.pack()
        }
        window.contentPane = body
        window.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        window.rootPane.registerKeyboardAction({ window.dispose() }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW)
        update()
        window.isResizable = false
        window.setLocationRelativeTo(parent)
        try { window.isVisible = true } finally {
            refreshView = null
            dialog = null
        }
    }

    private fun problem(text: String?) {
        if (text != null) JOptionPane.showMessageDialog(dialog, text, "Calendar", JOptionPane.WARNING_MESSAGE)
    }

    private fun selectFile(title: String, type: String): java.nio.file.Path? {
        val chooser = JFileChooser().apply {
            dialogTitle = title
            fileFilter = FileNameExtensionFilter(title, type)
            isAcceptAllFileFilterUsed = false
        }
        return if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION) chooser.selectedFile.toPath() else null
    }

    private fun fileSettings() {
        if (model.hasFile) {
            when (JOptionPane.showOptionDialog(dialog, "This calendar file is read-only. Removing it keeps the original file.",
                "Linked calendar", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                arrayOf("Replace", "Remove", "Cancel"), "Cancel")) {
                0 -> Unit
                1 -> return model.link(null, ::problem)
                else -> return
            }
        }
        selectFile("Choose an iCalendar file", "ics")?.let { model.link(it.toAbsolutePath().toString(), ::problem) }
    }

    private fun googleSettings() {
        if (model.connected) {
            when (JOptionPane.showOptionDialog(dialog, "Disconnecting removes the saved Google login from this device.\n" +
                    "Your Google events stay in Google Calendar.", "Google Calendar",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null,
                    arrayOf("Reconnect", "Disconnect", "Cancel"), "Cancel")) {
                0 -> return model.connect(null, ::problem)
                1 -> return model.disconnect(::problem)
                else -> return
            }
        }
        val setup = panel("insets 8, wrap 1, fillx, gapy 8", "[grow,fill]").apply {
            fun portal(name: String, path: String) = add(compactButton(name) {
                try { openBrowser(URI.create("https://console.cloud.google.com/" + path)) }
                catch (_: Exception) { problem("Open console.cloud.google.com in your browser.") }
            })
            add(label("Connect Google Calendar", 20, strong = true))
            add(label("Set up once using the same Google Cloud project in each step.", 13, muted))
            portal("1    Choose or create a project and enable the Calendar API", "apis/library/calendar-json.googleapis.com")
            portal("2    Set up Google Auth and add your email as a test user", "auth/audience")
            portal("3    Create a Desktop app client and download its JSON", "auth/clients")
            add(label("Already have the file? Choose it below and sign in using your browser.", 13), "gaptop 6")
            add(label("Your login is stored in a private file on this computer. You can disconnect anytime.", 12, muted))
        }
        if (JOptionPane.showOptionDialog(dialog, setup, "Google Calendar", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, arrayOf("Choose JSON…", "Cancel"), "Choose JSON…") == 0) {
            selectFile("Google Desktop client JSON", "json")?.let { model.connect(it, ::problem) }
        }
    }
}
