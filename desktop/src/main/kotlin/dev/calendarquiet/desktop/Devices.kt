package dev.calendarquiet.desktop

import dev.calendarquiet.core.Nearby
import dev.calendarquiet.core.NearbyStatus
import dev.calendarquiet.core.PairingQr
import java.awt.Dimension
import java.awt.image.BufferedImage
import java.text.DateFormat
import java.util.Date
import javax.imageio.ImageIO
import javax.swing.*

internal fun showDevices(parent: JFrame, nearby: Nearby) {
    val dialog = JDialog(parent, "Nearby devices", true)
    val body = panel("insets 16, wrap, gapy 10", "[grow,fill]")
    val scroll = JScrollPane(body).apply {
        preferredSize = Dimension(540, 540)
        verticalScrollBar.unitIncrement = 18
    }
    dialog.contentPane = scroll
    fun action(title: String, work: () -> Unit) = button(title) {
        try { work() } catch (_: Exception) {
            JOptionPane.showMessageDialog(dialog, "Could not complete that step. Check the pairing code, network and file permissions.")
        }
    }
    var previous: NearbyStatus? = null
    fun refresh() {
        val status = nearby.status()
        val key = status.copy(devices = status.devices.map { it.copy(lastSync = it.lastSync / 60000) })
        if (previous == key) return
        previous = key
        body.removeAll()
        body.add(label("Local sync", 20, strong = true))
        body.add(label("Share one timer, durations and recent focus progress.", 14))
        body.add(label("Names of events, focus labels and app usage stay private.", 13, muted))
        body.add(action(if (status.enabled) "Turn off local sync" else "Turn on local sync") {
            nearby.enable(!status.enabled)
        }, "wmin 190, align left")
        body.add(label(status.message, 13, muted))
        if (status.enabled && status.id == null) body.add(action("Retry") { nearby.start() })
        if (status.id != null) {
            body.add(action(status.name + " · Rename") {
                JOptionPane.showInputDialog(dialog, "Device name (1–32 characters)", status.name)?.let(nearby::rename)
            })
            body.add(label("Your device ID · " + status.id!!.take(10), 13, muted))
            val code = status.code
            val pending = status.request
            if (pending != null) {
                body.add(label("Pair with " + pending.name + "?", strong = true))
                body.add(label("Check the ID on that device · " + pending.id.take(10)))
                body.add(action("Approve") { nearby.approve(pending.id) }, "split 2")
                body.add(action("Decline") { nearby.cancel() })
            } else if (code != null) {
                val image = BufferedImage(240, 240, BufferedImage.TYPE_INT_RGB)
                image.setRGB(0, 0, 240, 240, PairingQr.pixels(code, 240), 0, 240)
                body.add(JLabel(ImageIcon(image)))
                body.add(label("Scan on your other device within two minutes, or copy this code."))
                body.add(JTextField(code, 28).apply { isEditable = false })
                body.add(action("Cancel pairing") { nearby.cancel() })
            } else {
                body.add(action("Show QR") { nearby.invite() }, "split 3")
                body.add(action("Read QR image") {
                    val chooser = JFileChooser()
                    if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION) {
                        val image = ImageIO.read(chooser.selectedFile) ?: error("No image")
                        val w = image.width
                        val h = image.height
                        nearby.join(PairingQr.read(image.getRGB(0,0,w,h,null,0,w), w, h))
                    }
                })
                body.add(action("Enter code") {
                    JOptionPane.showInputDialog(dialog, "Paste the code from your other device")?.let(nearby::join)
                })
                if (status.joining) body.add(action("Cancel request") { nearby.cancel() })
            }
        }
        for (peer in status.devices) {
            body.add(JSeparator())
            body.add(label(peer.name + " · " + if (peer.online) "Connected" else "Offline", strong = true))
            val last = if (peer.lastSync == 0L) "Never" else DateFormat.getDateTimeInstance().format(Date(peer.lastSync))
            body.add(label("Last sync · $last", 13, muted), "split 2")
            body.add(action("Revoke") {
                if (JOptionPane.showConfirmDialog(dialog, "Stop syncing directly with " + peer.name + "?",
                        "Revoke device", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) nearby.revoke(peer.id)
            })
        }
        body.revalidate()
        body.repaint()
    }
    refresh()
    dialog.pack()
    dialog.setLocationRelativeTo(parent)
    val timer = Timer(500) { refresh() }
    timer.start()
    try { dialog.isVisible = true } finally { timer.stop(); dialog.dispose() }
}
