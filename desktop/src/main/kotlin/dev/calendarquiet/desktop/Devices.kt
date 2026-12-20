package dev.calendarquiet.desktop

import dev.calendarquiet.core.Nearby
import dev.calendarquiet.core.NearbyStatus
import dev.calendarquiet.core.PairingQr
import dev.calendarquiet.core.validRelayAddress
import java.awt.Dimension
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import javax.swing.*

internal fun showDevices(parent: JFrame, nearby: Nearby) = DeviceWindow(parent, nearby).open()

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

private class DeviceWindow(parent: JFrame, private val nearby: Nearby) : JDialog(parent, "Nearby devices", true) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Time Left device controls").apply { isDaemon = true } }
    private val body = panel("insets 12 22 20 22, wrap, gapy 10", "[grow,fill]")
    private val progress = label("Checking devices…", 13, muted)
    private var previous: NearbyStatus? = null
    private var busy = false
    private var refreshing = false
    private var legacy = false
    private var lastCode: String? = null
    private var lastImage: BufferedImage? = null
    private val lastUpdates = mutableMapOf<String, JLabel>()
    private var latest: NearbyStatus? = null

    fun open() {
        defaultCloseOperation = DISPOSE_ON_CLOSE
        val done = button("Done") { dispose() }.quiet()
        contentPane = panel("insets 0, fill, wrap, gapy 0", "[grow,fill]", "[][grow,fill][]").apply {
            isOpaque = true
            background = surface
            add(label("Nearby devices", 22, strong = true), "gap 22 0 20 0")
            add(JScrollPane(body).apply {
                preferredSize = Dimension(540, 462)
                border = null
                viewport.background = surface
                horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
                verticalScrollBar.unitIncrement = 18
            })
            add(progress, "split 2, growx, gap 22 0 8 12")
            add(done, "gap 0 22 8 12")
        }
        rootPane.registerKeyboardAction({ dispose() }, KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW)
        pack()
        minimumSize = Dimension(460, 360)
        setLocationRelativeTo(parent)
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

    private fun submit(work: (() -> Unit)? = null) {
        if (busy) return
        if (work != null) {
            busy = true
            progress.foreground = muted
            progress.text = "Working…"
        }
        refreshing = true
        val useLegacy = legacy
        worker.execute {
            val result = runCatching { work?.invoke() }
            val status = nearby.status()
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
                    progress.text = when (result.exceptionOrNull()) {
                        null -> if (status.relay.isEmpty()) "Local network only" else "Local network and optional relay"
                        is java.io.IOException -> "Check storage and network access. Try again."
                        else -> "Check the code, device name or image and try again."
                    }
                }
                // Do not steal focus or a code selection on every heartbeat.
                latest = status
                val key = status.copy(devices = status.devices.map { it.copy(lastSync = 0L) })
                if (key != previous || work != null) {
                    previous = key
                    render(status, code, image)
                }
            }
        }
    }

    private fun editRelay(current: String) {
        val field = JTextField(current, 28).apply { accessibleContext.accessibleName = "Relay host and port" }
        val text = arrayOf("Run a Time Left relay on a server you control.",
            "Enter the same address on each paired device.",
            "Local connections take priority. Clear the address for local only.",
            "Relay host and port, e.g. relay.example.org:42879", field,
            "The relay sees IP addresses, a pair identifier and traffic timing.",
            "Your devices encrypt the data.")
        while (JOptionPane.showConfirmDialog(this, text, "Connect across networks",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            val value = field.text
            if (validRelayAddress(value)) {
                submit { nearby.setRelay(value) }
                return
            }
            JOptionPane.showMessageDialog(this, "Use a host name or IPv4 address and port, without a URL path.",
                "Check the relay address", JOptionPane.WARNING_MESSAGE)
        }
    }

    private fun render(status: NearbyStatus, code: String?, image: BufferedImage?) {
        fun note(text: String) = body.add(label(text, 13, muted).apply { toolTipText = text }, "wmin 0")
        fun action(title: String, work: () -> Unit) = button(title) { submit(work) }
        body.removeAll()
        lastUpdates.clear()
        body.add(label("This computer · " + status.name, 16, strong = true), "split 2, growx, wmin 0")
        body.add(button("Rename") {
            JOptionPane.showInputDialog(this, "Device name (1–32 characters)", status.name)?.let { next ->
                submit { nearby.rename(next) }
            }
        }.quiet())
        if (!status.enabled) {
            body.add(label("One timer across your devices", 18, strong = true), "gaptop 10")
            note("Share timers, presets, goals and recent focus progress.")
            note("Screen time sharing is a separate choice in History.")
            note("Calendar details and focus names stay private.")
            if (status.meshEnabled) note("Automatic links will resume.")
            if (status.relay.isNotEmpty()) note("Relay · " + status.relay)
            body.add(action(if (status.relay.isEmpty()) "Turn on local sync" else "Turn on sync") { nearby.enable(true) }.primary(), "align left, h 46!, gaptop 8")
        } else {
            body.add(action("Turn off sync") { nearby.enable(false) }, "align left")
            if (!status.joining && code == null) status.id?.let { note("Your device ID · " + it.take(10)) }
        }
        if (status.message != "Off") note(status.message)
        if (status.enabled && status.id == null) body.add(action("Retry") { nearby.start() })
        val request = status.request
        when {
            request != null -> {
                body.add(label("Pair with " + request.name + "?", 16, strong = true))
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
                body.add(action("Cancel request", nearby::cancel))
            }
            status.id != null -> {
                body.add(JSeparator())
                body.add(label("Pair another device", 16, strong = true))
                note("Use the same private network. Only use codes from your own devices.")
                body.add(button("Show QR") { legacy = false; submit(nearby::invite) }, "split 3")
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
                body.add(button("Connect across networks…") { editRelay(status.relay) }, "align left")
                if (status.relay.isNotEmpty()) note("Relay · " + status.relay)
            }
        }
        if (status.devices.isNotEmpty()) {
            body.add(JSeparator())
            body.add(label("Trusted devices", 16, strong = true))
        }
        for (peer in status.devices) {
            body.add(label(peer.name, 15, strong = true), "split 2, growx, wmin 0")
            body.add(button("Revoke") {
                if (JOptionPane.showConfirmDialog(this, arrayOf(label("Stop syncing directly with " + peer.displayName + "?"),
                        label("Links it introduced will also be removed."),
                        label("Copies on other devices remain. Pair manually to add it back.")), "Revoke device", JOptionPane.YES_NO_OPTION)
                    == JOptionPane.YES_OPTION) submit { nearby.revoke(peer.id) }
            }.quiet().apply { foreground = warning })
            val color = when { peer.current -> accent; peer.blocked && status.enabled -> warning; else -> ink }
            body.add(label(peer.stateLabel(status.enabled), 14, color, true))
            body.add(label(peer.lastUpdate(), 13, muted).also { lastUpdates[peer.id] = it }, "split 2, growx")
            note("ID · " + peer.id.take(10))
            peer.introducedBy?.let { note("Linked through $it") }
            if (peer.relayed) note("Connected by relay")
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
                if (answer == 1) submit(nearby::resetPairing)
            }.quiet().apply { foreground = danger }, "align left")
        }
        body.revalidate()
        body.repaint()
    }
}
