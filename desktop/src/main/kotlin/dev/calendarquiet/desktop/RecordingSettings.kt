package dev.calendarquiet.desktop

import dev.calendarquiet.core.ScreenTime
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.time.format.DateTimeFormatter
import javax.swing.*

internal fun ForegroundRecorder.siteStatus() = when {
    log.browserProfile != null -> browserStatus.ifBlank { "Checking browser…" }
    log.sitesListening -> "Listening for sites"
    log.sitesEnabled -> "Site listener unavailable"
    else -> "Sites off"
}

internal fun ScreenTime.browserReadTime() = browserCheckedAt?.let {
    "Last read " + local(it).format(DateTimeFormatter.ofPattern("d MMM, HH:mm"))
} ?: "Waiting for the first update"

internal fun chooseBrowser(parent: JDialog, recorder: ForegroundRecorder): BrowserProfile? {
    val profiles = recorder.history.profiles()
    if (profiles.isEmpty()) {
        JOptionPane.showMessageDialog(parent, "No supported browser history found on this computer.\n" +
            "Use a regular Chrome, Chromium, Edge, Brave or Firefox profile.\n" +
            "Custom profile locations and private windows aren’t included.",
            "Website time", JOptionPane.INFORMATION_MESSAGE)
        return null
    }
    val chooser = JComboBox(profiles.toTypedArray()).apply {
        accessibleContext.accessibleName = "Browser profile"
        prototypeDisplayValue = profiles.firstOrNull { it.toString().length in 20..36 } ?: profiles.first()
        profiles.find { it.key == recorder.log.browserProfile }?.let { selectedItem = it }
    }
    val selected = recorder.log.browserProfile
    val options = arrayOf("Use browser", "Cancel")
    val message = mutableListOf<Any>(
        "Choose a profile on this computer.", chooser, "",
        "Time Left checks its history every minute and keeps up to",
        "30 days of domain totals here. These totals stay on this device.",
        "Some browsers update only after you quit them.",
    )
    if (selected != null) message.add("Switching profiles clears the previous browser totals.")
    val choice = JOptionPane.showOptionDialog(parent, message.toTypedArray(), "Website time",
        JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0])
    return (chooser.selectedItem as? BrowserProfile).takeIf { choice == 0 }
}

internal fun recordingSettings(parent: JDialog, recorder: ForegroundRecorder) {
    val log = recorder.log
    val dialog = JDialog(parent, "Recording & privacy", true)
    val recording = JCheckBox("Record time by app")
    val sites = JCheckBox("Receive visits from the extension")
    val source = button("Choose browser…") {}
    val stop = button("Stop & clear…") {}.quiet()
    val refresh = button("Refresh") {}.quiet()
    val appSource = button("") {}.quiet()
    val extension = button("Optional browser extension") {}.quiet()
    val details = paragraph("")
    var expanded = log.sitesEnabled
    var refreshing = false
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
    val controls = listOf(recording, sites, share, clear, reveal, copy, retry, done, source, stop, refresh,
        extension, appSource)
    val recovery = !log.settingsAvailable
    var saving by recorder::savingSettings
    fun update() {
        recording.isSelected = log.monitoring
        sites.isSelected = log.sitesEnabled
        share.isSelected = log.sharing
        appState.text = recorder.status
        appSource.isVisible = wayland && log.monitoring
        appSource.text = if (log.windowState) "Use installed GNOME extension" else "Use built-in app detection"
        val selected = log.browserProfile != null
        source.text = if (selected) "Change browser…" else "Choose browser…"
        source.isVisible = !log.sitesEnabled
        stop.isVisible = selected
        refresh.isVisible = selected
        refresh.isEnabled = !refreshing
        extension.isVisible = !selected && !log.sitesEnabled
        extension.text = if (expanded) "Hide extension setup" else "Optional browser extension"
        sites.isVisible = !selected && (expanded || log.sitesEnabled)
        val hint = when {
            selected -> log.browserReadTime() + ". Browser totals stay on this computer."
            sites.isVisible -> "The extension sends domains, durations and end times. Turn it off here to revoke the code. Pause it in each browser to stop timing."
            else -> "Use times saved by your browser. No extension or pairing code needed."
        }
        if (details.text != hint) details.text = hint
        browserState.text = recorder.siteStatus()
        browserState.isVisible = selected || log.sitesEnabled
        retry.isVisible = log.sitesEnabled && !log.sitesListening
        browserState.foreground = if (retry.isVisible) warning else accent
        reveal.isVisible = log.sitesListening
        copy.isVisible = log.sitesListening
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
                if (previous == stop && !stop.isVisible) source.requestFocusInWindow()
                else if (previous == retry && !retry.isVisible) sites.requestFocusInWindow()
                else previous?.requestFocusInWindow()
                message.foreground = if (failure == null) muted else danger
                message.text = when {
                    failure == null -> "Saved"
                    previous == stop && log.browserProfile == null -> "Stopped. Couldn’t clear all local files."
                    previous == clear && !log.monitoring && !log.sitesEnabled && log.browserProfile == null &&
                        !log.sharing -> "Recording is off. Couldn’t clear all local files."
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
    bind(recording) { if (wayland) enableWindowState(it) else enableMonitoring(it) }
    appSource.addActionListener { save { enableWindowState(true, useExtension = windowState) } }
    bind(share, ScreenTime::enableSharing)
    bind(sites, ScreenTime::enableSites)
    source.addActionListener {
        val chosen = chooseBrowser(dialog, recorder) ?: return@addActionListener
        expanded = false
        save { chooseBrowser(chosen.key) }
    }
    stop.addActionListener {
        if (JOptionPane.showConfirmDialog(dialog,
                "Stop reading browser history and clear its totals here?\n" +
                "Your browser history, marks and extension reports will stay intact.",
                "Stop using browser history?", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            save { chooseBrowser(null) }
        }
    }
    refresh.addActionListener {
        refreshing = true
        refresh.isEnabled = false
        refresh.text = "Reading…"
        recorder.refreshBrowser().whenComplete { _, _ ->
            SwingUtilities.invokeLater {
                refreshing = false
                refresh.text = "Refresh"
                if (!saving && dialog.isDisplayable) update()
            }
        }
    }
    extension.addActionListener {
        expanded = !expanded
        update()
        if (expanded) sites.requestFocusInWindow()
    }
    retry.addActionListener { save(startingSites = true) { enableSites(true) } }
    clear.addActionListener {
        val confirmed = JOptionPane.showOptionDialog(dialog,
            "Stop saving and sharing on this device?\n" +
            "Deletes reports, marks and any browser code.\n" +
            "If you use an extension, turn it off in each browser too.\n" +
            "Focus sessions, browser history, system records and\n" +
            "copies on other devices stay intact.",
            "Delete screen time?", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE,
            null, arrayOf("Delete", "Cancel"), "Cancel")
        if (confirmed == 0) save { clear() }
    }
    val view = column("insets 12 24, wrap, gapy 8, fillx, hidemode 3", "[grow,fill]").apply {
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
        note("Checks the active app every 5 seconds while Time Left runs. Pauses when locked or idle for a minute. Only app names, IDs and daily totals are saved.")
        when {
            wayland -> {
                note("GNOME uses window activity from the accessibility service. Some apps don’t report it. Window titles and contents stay private.")
                note("The optional GNOME extension lets other session apps request the active app. Disable it in GNOME Extensions to revoke access.")
            }
            !mac -> note("Uses X11 window classes, idle detection and the session lock.")
        }
        add(panel("insets 0, fillx, gapx 8, hidemode 3", "[grow,fill][]").apply {
            add(appState, "wmin 0")
            add(appSource)
        })
        add(JSeparator(), "gapy 6 2")
        add(label("Website time", 16, strong = true))
        add(details, "wmin 0")
        add(panel("insets 0, gapx 4, hidemode 3").apply {
            add(source)
            add(refresh)
            add(stop)
            add(extension)
        }, "align left")
        add(sites)
        add(browserState)
        add(panel("insets 0, gapx 8, hidemode 3").apply {
            add(retry)
            add(reveal)
            add(copy)
        })
        add(JSeparator(), "gapy 6 2")
        section(share)
        val scope = "Share 7 days of app names, IDs, extension domains and totals with all linked devices that opt in, including automatic links. Browser history stays local."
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
