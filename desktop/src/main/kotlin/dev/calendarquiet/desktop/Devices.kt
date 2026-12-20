package dev.calendarquiet.desktop

import dev.calendarquiet.core.Nearby
import dev.calendarquiet.core.NearbyStatus
import dev.calendarquiet.core.PairingQr
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import javax.swing.*

internal fun showDevices(parent: JFrame, nearby: Nearby, startup: LoginStartup) =
    DeviceWindow(parent, nearby, startup).open()

// Read metadata before allocating pixels. A camera photo can be much larger than the code.
internal fun invitationFromImage(file: File): String {
    require(file.isFile && file.length() in 1..16L * 1024 * 1024)
    val image = requireNotNull(ImageIO.createImageInputStream(file)).use { input ->
        val reader = ImageIO.getImageReaders(input).next()
        try {
            reader.input = input
            val edge = maxOf(reader.getWidth(0), reader.getHeight(0))
            require(edge in 1..16384)
            val sample = (edge + 1599) / 1600
            reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(sample, sample, 0, 0) })
        } finally { reader.dispose() }
    }
    val w = image.width
    val h = image.height
    return PairingQr.read(image.getRGB(0, 0, w, h, null, 0, w), w, h)
}

private class DeviceWindow(parent: JFrame, private val nearby: Nearby, private val startup: LoginStartup) :
    JDialog(parent, "Nearby devices", true) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Time Left device controls").apply { isDaemon = true } }
    private val body = column("insets 12 22 20 22, wrap, fillx, gapy 10", "[0:0,grow,fill]")
    private val progress = label("Checking devices…", 13, muted)
    private var previous: NearbyStatus? = null
    private var busy = false
    private var refreshing = false
    private var legacy = false
    private var showPairing = false
    private val showQr = button("Show QR") { legacy = false; submit(work = nearby::invite) }.primary()
    private var lastCode: String? = null
    private var lastImage: BufferedImage? = null
    private val lastUpdates = mutableMapOf<String, JLabel>()
    private var latest: NearbyStatus? = null
    private var login: LoginStatus? = null

    fun open() {
        defaultCloseOperation = DISPOSE_ON_CLOSE
        val done = button("Done") { dispose() }.quiet()
        contentPane = panel("insets 0, fill, wrap, gapy 0", "[grow,fill]", "[][grow,fill][]").apply {
            isOpaque = true
            background = surface
            add(label("Nearby devices", 22, strong = true).apply {
                icon = Symbol.DEVICES
                iconTextGap = 10
            }, "gap 22 0 20 8")
            add(verticalScroll(body), "wmin 0, hmin 0")
            add(progress, "split 2, growx, wmin 0, gap 22 0 8 12")
            add(done, "gap 0 22 8 12")
        }
        rootPane.registerKeyboardAction({ dispose() }, KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW)
        pack()
        fit(560, 560, 460, 360)
        setLocationRelativeTo(parent)
        addWindowListener(object : WindowAdapter() {
            override fun windowActivated(e: WindowEvent) {
                // Recheck the OS switch after returning from login settings.
                if (login != null && !busy) submit(refreshLogin = true)
            }
        })
        val timer = Timer(600) { if (previous?.enabled == true && !busy && !refreshing) submit() }
        val ages = Timer(60_000) {
            latest?.devices?.forEach { peer -> lastUpdates[peer.id]?.text = peer.lastUpdate() }
        }
        submit()
        timer.start()
        ages.start()
        try { isVisible = true } finally {
            timer.stop()
            ages.stop()
            worker.execute { nearby.cancel() }
            worker.shutdown()
            dispose()
        }
    }

    private fun submit(failureMessage: String? = null, refreshLogin: Boolean = false, work: (() -> Unit)? = null) {
        if (busy) return
        if (work != null) {
            busy = true
            progress.foreground = muted
            progress.text = "Working…"
        }
        refreshing = true
        val useLegacy = legacy
        val cachedLogin = login.takeIf { work == null && !refreshLogin }
        worker.execute {
            val result = runCatching { work?.invoke() }
            val status = nearby.status()
            val registration = cachedLogin ?: startup.status()
            val code = status.code?.takeIf { status.request == null }?.let { if (useLegacy) it.substringBefore('@') else it }
            if (lastCode != code) {
                lastCode = code
                lastImage = code?.let { value ->
                    runCatching {
                        BufferedImage(220, 220, BufferedImage.TYPE_INT_RGB).apply {
                            setRGB(0, 0, 220, 220, PairingQr.pixels(value, 220), 0, 220)
                        }
                    }.getOrNull()
                }
            }
            val image = lastImage
            SwingUtilities.invokeLater {
                if (!isDisplayable) return@invokeLater
                refreshing = false
                if (work != null || previous == null) {
                    busy = false
                    progress.foreground = if (result.isSuccess) muted else warning
                    progress.text = when {
                        result.isSuccess -> "Direct device sync"
                        failureMessage != null -> failureMessage
                        result.exceptionOrNull() is java.io.IOException -> "Check storage and network access. Try again."
                        else -> "Check the code, device name or image and try again."
                    }
                }
                // Do not steal focus or a code selection on every heartbeat.
                latest = status
                val key = status.copy(devices = status.devices.map { it.copy(lastSync = 0L) })
                if (key != previous || work != null || login != registration) {
                    login = registration
                    render(status, code, image)
                    previous = key
                }
            }
        }
    }

    private fun note(text: String) = body.add(paragraph(text), "wmin 0")

    private fun action(title: String, work: () -> Unit) = button(title) { submit(work = work) }

    private fun render(status: NearbyStatus, code: String?, image: BufferedImage?) {
        val pairing = status.joining || status.request != null || code != null
        val changedStep = previous?.request?.id != status.request?.id || previous?.code != status.code ||
            previous?.joining != status.joining
        val focused = (focusOwner as? JButton)?.takeIf { it.parent == body }
        body.removeAll()
        lastUpdates.clear()
        if (pairing) {
            showPairing = false
            pairingStep(status, code, image)
        } else {
            thisDevice(status)
            if (status.id != null && status.devices.isEmpty()) {
                body.add(JSeparator())
                body.add(label("Pair another device", 16, strong = true))
                pairingOptions(status)
            }
            login?.let { loginControls(status, it) }
            trustedDevices(status)
            if (status.enabled) connections(status)
        }
        body.revalidate()
        body.repaint()
        if (changedStep) {
            SwingUtilities.invokeLater { body.scrollRectToVisible(java.awt.Rectangle(0, 0, 1, 1)) }
        } else if (focused != null) {
            // A disclosure changes its spoken label when expanded. Keep its keyboard identity.
            fun JButton.key() = name ?: accessibleContext.accessibleName
            body.components.filterIsInstance<JButton>().singleOrNull { it.key() == focused.key() }
                ?.requestFocusInWindow()
        }
    }

    private fun loginControls(status: NearbyStatus, choice: LoginStatus) {
        fun change(enabled: Boolean) = submit("Couldn’t change startup. Check file permissions.") { startup.setEnabled(enabled) }
        body.add(JSeparator())
        val paired = status.enabled && status.devices.isNotEmpty()
        val state = when {
            !choice.selected -> "Off"
            !choice.ready || !paired || status.id == null -> "Paused"
            else -> "On"
        }
        body.add(label("Startup · $state", 16, strong = true), "split 2, growx")
        val action = if (choice.selected) "Turn off startup" else "Start at login"
        body.add(button(action) { change(!choice.selected) }.quiet().apply {
            name = "login-toggle"
            isEnabled = choice.selected || (paired && choice.canEnable)
        })
        if (!paired) note("Turn on local sync and pair a device to start at login.")
        else note("Reconnect in the background at login. Recording settings stay the same.")
        choice.message?.let { note(it) }
        if (choice.selected && choice.canEnable && paired) {
            body.add(button("Update startup") { change(true) })
        }
    }

    private fun thisDevice(status: NearbyStatus) {
        body.add(label("This computer", 13, muted, true))
        body.add(label(status.name, 16, strong = true).apply { toolTipText = status.name }, "split 2, growx, wmin 0")
        body.add(button("Rename") {
            JOptionPane.showInputDialog(this, "Device name (1–32 characters)", status.name)?.let { next ->
                submit { nearby.rename(next) }
            }
        }.quiet())
        if (!status.enabled) {
            body.add(JSeparator(), "gapy 6 8")
            body.add(label("One timer across your devices", 19, strong = true))
            note("Share timers, presets, goals and recent focus progress.")
            note("Screen time sharing is a separate choice in History.")
            note("Calendar details and focus names stay private.")
            if (status.meshEnabled) note("Automatic links will resume.")
            if (status.bluetoothEnabled) note("Bluetooth sync will resume.")
            body.add(action("Turn on local sync") { nearby.enable(true) }.primary(), "h 50!, gaptop 8")
        } else {
            body.add(label("Local sync on", 14, accent, true), "split 2, growx")
            body.add(action("Turn off sync") { nearby.enable(false) }.quiet())
            status.id?.let { note("Your device ID · " + it.take(10)) }
        }
        if (status.message != "Off") note(status.message)
        if (status.enabled && status.id == null) body.add(action("Retry") { nearby.start() })
    }

    private fun pairingStep(status: NearbyStatus, code: String?, image: BufferedImage?) {
        val request = status.request
        when {
            request != null -> {
                body.add(paragraph("Pair with " + request.name + "?", ink).apply { font = textFace(text, 16, true) })
                note("Compare with the ID on that device · " + request.id.take(10))
                body.add(action("Approve") { nearby.approve(request.id) }.primary(), "split 2, h 40!")
                body.add(action("Decline", nearby::cancel))
            }
            code != null -> {
                if (image != null) body.add(JLabel(ImageIcon(image)), "align center")
                note("Scan within two minutes or copy the code. Keep it private.")
                body.add(JTextField(code, 28).apply { isEditable = false; accessibleContext.accessibleName = "Pairing code" })
                body.add(action("Cancel pairing", nearby::cancel), "split 2")
                if ('@' in status.code.orEmpty()) body.add(button(if (legacy) "Use direct pairing" else "Code for older versions") {
                    legacy = !legacy
                    submit {}
                }.quiet())
            }
            status.joining -> {
                body.add(label("Your device ID · " + status.id.orEmpty().take(10), 16, strong = true))
                note(status.message)
                body.add(action("Cancel request", nearby::cancel))
            }
        }
    }

    private fun pairingOptions(status: NearbyStatus) {
        note("Use the same private network. Only use codes from your own devices.")
        if (status.devices.any { !it.online }) note("A fresh code can reconnect a device without removing it.")
        body.add(showQr, "split 3, h 36!")
        body.add(button("Read QR image") {
            val chooser = JFileChooser()
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                val file = chooser.selectedFile
                submit { nearby.join(invitationFromImage(file)) }
            }
        })
        body.add(button("Enter code") {
            JOptionPane.showInputDialog(this, "Paste the code from your other device")?.let { value ->
                submit { nearby.join(value) }
            }
        })
        note("The device that starts a timer normally gives the completion alert.")
    }

    private fun connections(status: NearbyStatus) {
        body.add(JSeparator())
        body.add(label("Bluetooth sync", 16, strong = true), "split 2, growx, wmin 0")
        body.add(action(if (status.bluetoothEnabled) "Turn off Bluetooth sync" else "Turn on Bluetooth sync") {
            nearby.setBluetoothEnabled(!status.bluetoothEnabled)
        }.quiet())
        if (status.bluetoothEnabled) note(status.bluetooth.label)
        note("Enable on both devices to sync nearby on different networks.")
        if (status.id == null) return
        body.add(JSeparator())
        body.add(label("Automatic links", 16, strong = true), "split 2, growx")
        body.add(button(if (status.meshEnabled) "Turn off" else "Enable") {
            val enable = !status.meshEnabled
            val text = if (enable) arrayOf(
                "Turn this on across your own devices. Devices you pair",
                "directly can introduce their other paired devices.",
                "They share device names, IDs and local addresses.",
                "Linked devices can change timers and exchange screen",
                "time if both enable sharing.")
            else arrayOf("Keep only manually paired devices and stop introducing",
                "them to one another? This removes automatic links here.")
            val choice = if (enable) "Enable" else "Remove links"
            if (JOptionPane.showOptionDialog(this, text, "Automatic links",
                    JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                    arrayOf("Cancel", choice), "Cancel") == 1) submit { nearby.setMeshEnabled(enable) }
        }.quiet().apply { accessibleContext.accessibleName = "Automatic links" })
        note(if (status.meshEnabled) "On · Devices you pair can introduce your other devices."
            else "Link your Mac and tablet through a paired phone without another code.")
    }

    private fun trustedDevices(status: NearbyStatus) {
        if (status.devices.isNotEmpty()) {
            body.add(JSeparator())
            body.add(label("Trusted devices", 16, strong = true), if (status.id == null) "" else "split 2, growx, wmin 0")
            if (status.id != null) {
                val toggle = button(if (showPairing) "Hide pairing options" else "Pair or reconnect a device") {
                    showPairing = !showPairing
                    render(status, null, null)
                    if (showPairing) SwingUtilities.invokeLater {
                        if (showQr.isShowing) body.scrollRectToVisible(showQr.bounds)
                    }
                }.quiet().apply { name = "pairingOptions" }
                body.add(toggle)
                if (showPairing) pairingOptions(status)
            }
            if (status.enabled && status.devices.any { !it.online && it.detail == null })
                note(if (status.bluetoothEnabled) "Changes sync when devices are nearby or on the same network."
                    else "Changes sync when your devices share a local network again.")
        }
        for ((index, peer) in status.devices.withIndex()) {
            if (index != 0 || showPairing) body.add(JSeparator())
            body.add(label(peer.name, 15, strong = true).apply { toolTipText = peer.name }, "split 2, growx, wmin 0")
            body.add(button("Revoke") {
                if (JOptionPane.showConfirmDialog(this, arrayOf(label("Stop syncing directly with " + peer.displayName + "?"),
                        label("Links it introduced will also be removed."),
                        label("Copies on other devices remain. Pair manually to add it back.")), "Revoke device", JOptionPane.YES_NO_OPTION)
                    == JOptionPane.YES_OPTION) submit { nearby.revoke(peer.id) }
            }.quiet().apply {
                foreground = warning
                accessibleContext.accessibleName = "Revoke " + peer.displayName
            })
            val color = when { peer.current -> accent; peer.blocked && status.enabled -> warning; else -> ink }
            body.add(paragraph(peer.stateLabel(status.enabled), color).apply { font = face(14, true) })
            body.add(label(peer.lastUpdate(), 13, muted).also { lastUpdates[peer.id] = it }, "split 2, growx")
            body.add(label("ID · " + peer.id.take(10), 13, muted))
            peer.introducedBy?.let { note("Linked through $it") }
            if (!peer.online) peer.detail?.let { note(it) }
        }
        if (status.canReset) {
            body.add(JSeparator())
            body.add(button("Reset pairing…") {
                val answer = JOptionPane.showOptionDialog(this,
                    arrayOf("Forget all pairings and remove this computer’s device ID?",
                        "Timers and progress stay here. Remove the old pairing on",
                        "each other device before pairing again."),
                    "Reset pairing?", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                    null, arrayOf("Cancel", "Reset pairing"), "Cancel")
                if (answer == 1) submit(work = nearby::resetPairing)
            }.quiet().apply { foreground = danger }, "align left")
        }
    }
}
