package dev.calendarquiet.core

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Only the Bluetooth byte stream is simulated. Start with no LAN and then attach a private one. */
object BluetoothProbe {
    private class Client(private val name: String) {
        val dir = Files.createTempDirectory("time-left-").toFile()
        val id = Identity(dir).id
        private val prefs = File(dir, "nearby.properties")
        @Volatile var receiver: BluetoothReceiver? = null
        @Volatile var plan: BluetoothPlan? = null
        @Volatile var state = TimerState()
        private val lock = Any()
        lateinit var app: Nearby

        fun open(vararg peers: Client) {
            if (!prefs.exists()) prefs.writeText(peers.joinToString("") { "peer." + it.id + "=Saved\n" })
            app = Nearby(dir, name, state.replica) { edit ->
                synchronized(lock) { state = edit(state); state }
            }
            app.installBluetooth { listener ->
                receiver = listener
                object : BluetoothRadio {
                    override fun update(value: BluetoothPlan) {
                        plan = value
                        listener.status(BluetoothState.READY)
                    }
                    override fun close() { receiver = null; plan = null }
                }
            }
            app.enable(true)
        }
        fun edit(focus: Int? = null, rest: Int? = null) = synchronized(lock) {
            state = app.record(state, state.withDurations(focus = focus, shortBreak = rest))
            app.changed()
        }
        fun current() = app.status().devices.singleOrNull()?.let { it.current && it.viaBluetooth } == true
        fun current(other: Client) = app.status().devices.any {
            it.id == other.id && it.current && it.viaBluetooth
        }
        fun assertNoLocalAddress() = check(!prefs.readText().contains("127.0.0.1"))
    }

    private fun await(label: String, test: () -> Boolean) {
        repeat(400) {
            if (test()) { println(label); return }
            Thread.sleep(40)
        }
        error("Timed out at " + label)
    }

    private fun connect(a: Client, b: Client, inbound: BluetoothReceiver = b.receiver!!,
                        observed: (Int) -> Unit = {}): Socket {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
            val socket = Socket(listener.inetAddress, listener.localPort)
            inbound.connected(null, listener.accept())
            // Exercise the same Android stream adapter with fragmented, untrusted bytes.
            val fragmented = object : java.io.FilterInputStream(socket.getInputStream()) {
                override fun read(bytes: ByteArray, off: Int, len: Int) =
                    super.read(bytes, off, minOf(79, len)).also { if (it > 0) observed(it) }
            }
            a.receiver!!.bridge(b.plan!!.hint, fragmented, socket.getOutputStream(), socket)
            return socket
        }
    }

    private fun introductions() {
        val phone = Client("phone")
        val mac = Client("mac")
        val tablet = Client("tablet")
        phone.open(mac, tablet)
        mac.open(phone)
        tablet.open(phone)
        val devices = listOf(phone, mac, tablet)
        try {
            for (p in devices) {
                p.app.setMeshEnabled(true)
                p.app.setBluetoothEnabled(true)
            }
            connect(mac, phone)
            connect(tablet, phone)
            await("paired phone introduced Mac and tablet over Bluetooth") {
                tablet.plan!!.hint in mac.plan!!.wanted && mac.plan!!.hint in tablet.plan!!.wanted &&
                    listOf(mac, tablet).all { it.app.status().devices.any { device -> device.introducedBy != null } }
            }
            phone.app.close()
            await("phone went offline") { !mac.current(phone) && !tablet.current(phone) }
            mac.edit(focus = 33)
            tablet.edit(rest = 9)
            connect(mac, tablet)
            await("Mac and tablet caught up directly after the phone left") {
                mac.current(tablet) && tablet.current(mac) && tablet.state.focusMinutes == 33 &&
                    mac.state.breakMinutes == 9
            }
            devices.forEach { it.assertNoLocalAddress() }
            tablet.app.setMeshEnabled(false)
            await("disabling automatic links stopped the introduced session") {
                !mac.current(tablet) && tablet.app.status().devices.none { it.id == mac.id }
            }
        } finally {
            for (p in devices) { p.app.close(); p.app.screenTime.close() }
        }
    }

    @JvmStatic fun main(args: Array<String>) {
        val signals = args.firstOrNull()?.let(::File)
        if (signals != null) await("isolated") { File(signals, "offline").exists() }
        introductions()
        val phone = Client("phone")
        val mac = Client("mac")
        val stranger = Client("stranger")
        val today = LocalDate.now()
        phone.open(mac)
        mac.open(phone)
        stranger.open(mac)
        try {
            check(listOf(phone, mac, stranger).none { it.app.status().bluetoothEnabled || it.receiver != null })
            for (p in listOf(phone, mac, stranger)) p.app.setBluetoothEnabled(true)
            await("only trusted hints requested") {
                val planned = phone.plan ?: return@await false
                val other = mac.plan ?: return@await false
                val unknown = stranger.plan ?: return@await false
                other.hint in planned.wanted && unknown.hint !in planned.wanted
            }
            mac.app.invite()
            val alien = connect(stranger, mac)
            await("unpaired peer rejected even while a QR invitation is active") { alien.isClosed }
            check(mac.app.status().request == null && !stranger.current())
            mac.app.cancel()
            phone.edit(focus = 47)
            mac.edit(rest = 11)
            val reports = mac.app.screenTime
            reports.enableMonitoring(true)
            // Larger than one Bluetooth report chunk.
            reports.replaceApps(today, 60000, List(400) { UsageItem("org.test.app." + it, "Example app " + it, 150) })
            reports.enableSharing(true)
            val transfer = AtomicBoolean()
            val received = AtomicInteger()
            val timely = AtomicBoolean()
            val link = connect(phone, mac) { count ->
                if (transfer.get()) {
                    // This direction carries more than 17 KiB of encrypted report bytes.
                    // Edit while the first part is still arriving, then check the other
                    // device before even the final part has reached the stream adapter.
                    val before = received.getAndAdd(count)
                    if (before < 4096 && before + count >= 4096) phone.edit(focus = 41)
                    if (before < 12000 && before + count >= 12000) timely.set(mac.state.focusMinutes == 41)
                }
            }
            await("merged independent changes without any LAN") {
                phone.current() && mac.current() && phone.state.breakMinutes == 11 && mac.state.focusMinutes == 47
            }
            check(phone.app.screenTime.reports(today).size == 1)
            transfer.set(true)
            phone.app.screenTime.enableSharing(true)
            phone.edit(focus = 43)
            await("opted-in daily report reached the other device directly") {
                phone.app.screenTime.reports(today).any {
                    it.deviceId == mac.id && it.screenMs == 60000L && it.apps.size == 400
                }
            }
            check(timely.get()) { "Timer edit waited behind the whole screen time report" }
            println("delivered timer edit before the large report finished")
            link.close()
            await("disconnect released both sessions") { !phone.current() && !mac.current() }
            val stale = mac.receiver!!
            mac.app.close()
            phone.edit(focus = 46)
            mac.open()
            await("Bluetooth consent restored") { mac.plan != null && phone.plan?.wanted?.isNotEmpty() == true }
            val revoked = connect(phone, mac, stale)
            await("old callback rejected after restart") { revoked.isClosed }
            val active = connect(phone, mac)
            await("automatic catch-up after restart") { mac.current() && phone.current() && mac.state.focusMinutes == 46 }
            phone.assertNoLocalAddress()
            mac.assertNoLocalAddress()
            mac.app.setBluetoothEnabled(false)
            await("switch off closed both sides") { active.isClosed && mac.receiver == null && !phone.current() }
            mac.app.setBluetoothEnabled(true)
            await("switch on resumed discovery") { mac.plan != null }
            connect(mac, phone)
            await("reverse direction works") { phone.current() && mac.current() }
            if (signals != null) {
                File(signals, "attach").createNewFile()
                await("verified local network replaced Bluetooth without re-pairing") {
                    listOf(mac, phone).all { peer ->
                        peer.app.status().devices.single().let { it.current && !it.viaBluetooth }
                    }
                }
                mac.edit(rest = 13)
                await("LAN delivered the change") { phone.state.breakMinutes == 13 }
                File(signals, "detach").createNewFile()
                await("loss of LAN restarted both discovery roles") {
                    listOf(mac, phone).all { it.plan?.wanted?.isNotEmpty() == true }
                }
                phone.edit(focus = 39)
                connect(phone, mac)
                await("caught up again on Bluetooth") { mac.current() && phone.current() && mac.state.focusMinutes == 39 }
            }
            phone.app.revoke(mac.id)
            await("revocation stopped Bluetooth and removed report") {
                phone.receiver == null && !mac.current() && phone.app.screenTime.reports(today).size == 1
            }
            check(phone.app.status().devices.isEmpty())
        } finally {
            for (p in listOf(phone, mac, stranger)) { p.app.close(); p.app.screenTime.close() }
        }
    }
}
