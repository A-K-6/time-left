package dev.calendarquiet.core

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Only the service UUID is advertised. Read the dynamic LE channel and hint after discovery. */
object BluetoothService {
    const val SERVICE = "3a4026f1-8c43-4fc7-a849-3cc26a31ef61"
    const val CHANNEL = "eafc69e7-9e97-42e5-8934-bb807782d02a"
    internal const val PROTOCOL = "tl2-ble-1"

    // A single GATT read at the minimum ATT MTU. PSM is little-endian, followed by 16 ASCII bytes.
    fun record(psm: Int, hint: String): ByteArray {
        require(psm in 128..255 && valid(hint))
        return byteArrayOf(psm.toByte(), 0) + hint.toByteArray(Charsets.US_ASCII)
    }

    fun read(value: ByteArray): Pair<Int, String>? {
        if (value.size != 18 || value[1].toInt() != 0) return null
        val psm = value[0].toInt() and 255
        val hint = String(value, 2, 16, Charsets.US_ASCII)
        return if (psm >= 128 && valid(hint)) psm to hint else null
    }

    internal fun valid(value: String) = value.length == 16 && value.all {
        it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_'
    }
}

enum class BluetoothState(val label: String) {
    OFF("Bluetooth sync is off"),
    WAITING("Pair a device on your private network first."),
    STARTING("Starting Bluetooth…"),
    READY("Bluetooth is ready"),
    SCAN_ONLY("Can find devices, but cannot advertise on this adapter."),
    RECEIVE_ONLY("Waiting for another device to find this one."),
    PERMISSION("Allow Bluetooth access in system settings."),
    POWERED_OFF("Turn on Bluetooth to reconnect nearby."),
    UNAVAILABLE("Bluetooth is unavailable on this device."),
    RETRYING("Bluetooth disconnected. Retrying…")
}

/** A discovery hint changes every 15 minutes. It never grants access to a session. */
class BluetoothPlan(val hint: String, val wanted: Set<String>) {
    init { require(BluetoothService.valid(hint) && wanted.all(BluetoothService::valid)) }
    override fun toString() = "BluetoothPlan(searching=" + wanted.isNotEmpty() + ")"
}

internal class BluetoothHints(id: String, peers: Collection<String>, val period: Long) {
    private fun hint(pin: String, slot: Long) =
        digest("Time Left BLE 1/$slot/$pin".toByteArray()).take(16)

    // Permit small clock differences and a period boundary during connection setup.
    private val targets = buildMap {
        for (peer in peers) for (slot in period - 1..period + 1) put(hint(peer, slot), peer)
    }
    val plan = BluetoothPlan(hint(id, period), targets.keys)
    fun peer(token: String) = targets[token]

    companion object {
        fun now() = System.currentTimeMillis() / TimeUnit.MINUTES.toMillis(15)
    }
}

/** Both callbacks are asynchronous. A channel carries only mutually authenticated TLS traffic.
 * The socket is a local adapter for a Bluetooth byte stream. Its address is never a route.
 * A null hint represents an incoming channel. Ownership transfers to the receiver. */
interface BluetoothReceiver {
    fun status(value: BluetoothState)
    fun connected(hint: String?, socket: Socket)
}

/** Creation, update and close must enqueue any platform work and return without blocking. */
interface BluetoothRadio : Closeable {
    fun update(value: BluetoothPlan)
}

/**
 * Android exposes LE channels as streams. JSSE on Android needs a real socket descriptor.
 * Create a private, short-lived pair on this device, then pass only TLS records to the radio.
 * Closing any end closes the rest, including a stalled read on a lost connection.
 */
fun BluetoothReceiver.bridge(hint: String?, input: InputStream, output: OutputStream, channel: Closeable) {
    val local = InetAddress.getLoopbackAddress()
    val finished = AtomicBoolean()
    val tls = object : Socket() {
        override fun close() {
            if (finished.compareAndSet(false, true)) {
                try { super.close() } finally { runCatching { channel.close() } }
            }
        }
    }
    try {
        val pump = ServerSocket(0, 1, local).use { listener ->
            tls.connect(listener.localSocketAddress, 2500)
            listener.soTimeout = 2500
            listener.accept().apply {
                if (remoteSocketAddress != tls.localSocketAddress) {
                    close()
                    throw java.io.IOException("Unexpected local peer")
                }
                tcpNoDelay = true
            }
        }
        fun copy(source: InputStream, sink: OutputStream) {
            thread(name = "Time Left Bluetooth stream", isDaemon = true) {
                try { source.copyTo(sink, 4096) } catch (_: java.io.IOException) {
                    // The owner will retry on a new channel.
                } finally {
                    runCatching { pump.close() }
                    runCatching { tls.close() }
                }
            }
        }
        copy(input, pump.getOutputStream())
        copy(pump.getInputStream(), output)
        connected(hint, tls)
    } catch (failure: Exception) {
        runCatching { tls.close() }
        throw failure
    }
}
