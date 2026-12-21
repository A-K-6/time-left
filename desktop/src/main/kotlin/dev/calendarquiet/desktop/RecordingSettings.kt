package dev.calendarquiet.desktop

import dev.calendarquiet.core.ScreenTime
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import javax.swing.*

internal fun siteStatus(log: ScreenTime) = when {
    log.sitesListening -> "Listening for sites"
    log.sitesEnabled -> "Site listener unavailable"
    else -> "Sites off"
}

internal fun recordingSettings(parent: JDialog, recorder: ForegroundRecorder) {
    val log = recorder.log
    val dialog = JDialog(parent, "Recording & privacy", true)
    val recording = JCheckBox("Record time by app")
    val sites = JCheckBox("Record sites from the browser extension")
    val share = JCheckBox("Share daily reports with linked devices")
    val appState = label("", 13, accent, true)
    val browserState = label("", 13, accent, true)
    val retry = button("Retry site listener") {}
    val message = label("", 13, muted)
    val reveal = button("Show private code") {
        val code = JTextField(log.siteToken, 36).apply { isEditable = false }
        JOptionPane.showMessageDialog(dialog, arrayOf("Only use this code in the Time Left extension.", code),
            "Private browser code", JOptionPane.PLAIN_MESSAGE)
        code.text = ""
    }
    val copy = button("Copy code") {
        val success = runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(log.siteToken), null)
        }.isSuccess
        message.text = if (success) "Private code copied to the clipboard." else "Couldn’t copy. Use Show private code."
    }
    val clear = button("Delete screen time…") {}.apply { foreground = danger }
    val done = button("Done") { dialog.dispose() }.quiet()
    val controls = listOf(recording, sites, share, clear, reveal, copy, retry, done)
    val recovery = !log.settingsAvailable
    var saving by recorder::savingSettings
    fun update() {
        recording.isSelected = log.monitoring
        sites.isSelected = log.sitesEnabled
        share.isSelected = log.sharing
        appState.text = recorder.status
        browserState.text = siteStatus(log)
        retry.isVisible = log.sitesEnabled && !log.sitesListening
        browserState.foreground = if (retry.isVisible) warning else accent
        reveal.isEnabled = log.sitesListening
        copy.isEnabled = log.sitesListening
    }
    fun save(startingSites: Boolean = false, work: ScreenTime.() -> Unit) {
        val previous = dialog.focusOwner
        saving = true
        controls.forEach { it.isEnabled = false }
        message.foreground = muted
        message.text = "Saving…"
        recorder.edit(work).whenComplete { _, failure ->
            SwingUtilities.invokeLater {
                if (!dialog.isDisplayable) return@invokeLater
                if (recovery && failure == null) {
                    dialog.dispose()
                    return@invokeLater
                }
                saving = false
                controls.forEach { it.isEnabled = true }
                update()
                if (previous == retry && !retry.isVisible) sites.requestFocusInWindow()
                else previous?.requestFocusInWindow()
                message.foreground = if (failure == null) muted else danger
                message.text = when {
                    failure == null -> "Saved"
                    startingSites && retry.isVisible -> "Listener unavailable. Retry to keep your code."
                    else -> "Couldn’t save. Check file permissions."
                }
            }
        }
    }
    fun bind(check: JCheckBox, change: ScreenTime.(Boolean) -> Unit) {
        check.addActionListener {
            val enabled = check.isSelected
            save(startingSites = check == sites && enabled) { change(enabled) }
        }
    }
    bind(recording, ScreenTime::enableMonitoring)
    bind(share, ScreenTime::enableSharing)
    bind(sites, ScreenTime::enableSites)
    retry.addActionListener { save(startingSites = true) { enableSites(true) } }
    clear.addActionListener {
        val confirmed = JOptionPane.showOptionDialog(dialog,
            "Stop saving and sharing on this device?\n" +
            "Deletes reports, marks and the browser code.\n" +
            "To stop browser timing, choose Turn off and forget token\n" +
            "in each browser profile. Focus sessions, system records\n" +
            "and copies on other devices stay intact.",
            "Delete screen time?", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE,
            null, arrayOf("Delete", "Cancel"), "Cancel")
        if (confirmed == 0) save { clear() }
    }
    val view = column("insets 12 24, wrap, gapy 8, fillx", "[grow,fill]").apply {
        fun section(check: JCheckBox) {
            check.foreground = ink
            check.font = face(16, true)
            add(check, "h 34!")
        }
        fun note(text: String) = add(paragraph(text), "wmin 0")
        if (recovery) {
            add(label("Couldn’t read recording settings", 16, danger, true))
            note("Check file permissions and restart Time Left, or delete screen time to reset recording settings.")
            add(clear, "align left")
            return@apply
        }
        section(recording)
        note("Time Left checks the active app every 5 seconds. Minimize it to keep recording.")
        note("It pauses when locked or idle for a minute. Only daily totals, app names and IDs are saved. Window titles and content stay private.")
        when {
            mac -> note("Requires the macOS app with its built-in helper.")
            wayland -> {
                note("Wayland requires GNOME and the Time Left Shell extension.")
                note("The extension lets session D-Bus clients request the active app.")
            }
            else -> note("Requires X11, xprop, idle detection and a session lock service.")
        }
        add(appState)
        add(JSeparator(), "gapy 6 2")
        section(sites)
        note("Use the private code in the Time Left browser extension on this computer.")
        note("It sends the domain, active duration and end time. Turning this off revokes the code.")
        note("To stop timing, pause the extension in each browser profile.")
        add(panel("insets 0, fillx, gapx 8, hidemode 3", "[grow,fill][]").apply {
            add(browserState)
            add(retry)
        })
        add(reveal, "split 2, align left")
        add(copy)
        add(JSeparator(), "gapy 6 2")
        section(share)
        val scope = "Exchange the last 7 days of totals, app names, IDs and domains with every linked device that opts in, including automatically linked devices."
        val withdrawal = "Turning this off clears received reports. Your marks stay on this device."
        note(scope)
        val lastLine = paragraph(withdrawal)
        add(lastLine, "wmin 0")
        share.accessibleContext.accessibleDescription = "$scope $withdrawal"
        share.addFocusListener(object : java.awt.event.FocusAdapter() {
            override fun focusGained(e: java.awt.event.FocusEvent) {
                scrollRectToVisible(share.bounds.union(lastLine.bounds))
            }
        })
        add(JSeparator(), "gapy 6 2")
        add(label("Time Left keeps 30 days of reports on this device", 15, strong = true))
        add(clear, "align left")
    }
    dialog.contentPane = panel("insets 0, wrap, fill, gapy 4", "[grow,fill]", "[][grow,fill][]").apply {
        isOpaque = true
        background = surface
        add(label("Recording & privacy", 22, strong = true).apply {
            icon = Symbol.LOCK
            iconTextGap = 10
        }, "gap 22 0 18 2")
        add(verticalScroll(view), "hmin 0")
        add(message, "split 2, growx, wmin 0, gap 22 0 4 12")
        add(done, "gap 0 22 4 12")
    }
    update()
    val timer = Timer(1000) { if (!saving) update() }
    timer.start()
    try {
        dialog.showReview(620, if (wayland) 714 else 690) { !saving }
    } finally {
        saving = false
        timer.stop()
        dialog.dispose()
    }
}
