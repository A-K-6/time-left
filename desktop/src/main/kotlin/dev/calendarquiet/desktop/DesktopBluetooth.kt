package dev.calendarquiet.desktop

import dev.calendarquiet.core.BluetoothPlan
import dev.calendarquiet.core.BluetoothRadio
import dev.calendarquiet.core.BluetoothReceiver
import dev.calendarquiet.core.BluetoothState
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal fun bluetoothCommand(background: Boolean): List<String> {
    if (mac) return buildList {
        add(requireNotNull(System.getProperty("timeleft.bluetooth")))
        if (background) add(BACKGROUND)
    }
    val script = requireNotNull(DesktopBluetooth::class.java.getResourceAsStream("/bluetooth.py"))
        .bufferedReader().use { it.readText() }
    return listOf("/usr/bin/python3", "-I", "-u", "-c", script)
}

// A stalled radio may prevent its stream pump from ever reading EOF. Notify the
// helper over the separate control pipe whenever the corresponding TLS session closes.
private class ChannelListener : ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) {
    fun acceptChannel(ended: () -> Unit): Socket {
        val channel = object : Socket() {
            @Synchronized override fun close() {
                if (!isClosed) try { super.close() } finally { ended() }
            }
        }
        implAccept(channel)
        return channel
    }
}

/**
 * The helper speaks CoreBluetooth or BlueZ. Its private stdin carries only discovery
 * hints and one-use loopback credentials. The app owns the TLS session and all trust.
 * Serialize control writes away from the Nearby lock. Never block it on native I/O.
 */
internal class DesktopBluetooth(
    private val receiver: BluetoothReceiver,
    private val command: () -> List<String>,
) : BluetoothRadio {
    private val control = Executors.newSingleThreadScheduledExecutor {
        Thread(it, "Time Left Bluetooth controls").apply { isDaemon = true }
    }
    private val pending = Semaphore(20)
    private var plan: BluetoothPlan? = null
    @Volatile private var child: Process? = null
    @Volatile private var closed = false

    override fun update(value: BluetoothPlan) = enqueue {
        plan = value
        configure()
    }

    private fun enqueue(work: () -> Unit) {
        try { control.execute { if (!closed) work() } } catch (_: RejectedExecutionException) { /* closed */ }
    }

    private fun configure() {
        val value = plan ?: return
        if (closed) return
        if (child == null && value.wanted.isEmpty()) {
            receiver.status(BluetoothState.READY)
            return
        }
        try {
            val process = child ?: ProcessBuilder(command()).redirectError(ProcessBuilder.Redirect.DISCARD)
                .start().also { child = it; listen(it) }
            send(process, (listOf("SET", value.hint) + value.wanted).joinToString(" "))
        } catch (_: Exception) {
            receiver.status(BluetoothState.UNAVAILABLE)
        }
    }

    private fun send(process: Process, line: String) {
        if (child !== process || closed) return
        try {
            process.outputStream.run { write((line + "\n").toByteArray(Charsets.US_ASCII)); flush() }
        } catch (_: java.io.IOException) { process.destroyForcibly() }
    }

    private fun listen(process: Process) {
        thread(isDaemon = true, name = "Time Left Bluetooth events") {
            try {
                process.inputStream.bufferedReader(Charsets.US_ASCII).useLines { lines ->
                    lines.forEach { line -> enqueue { if (child === process) event(process, line.split(' ')) } }
                }
            } catch (_: java.io.IOException) {
                // A restart will use the most recent discovery plan.
            } finally {
                process.destroyForcibly()
                enqueue {
                    if (child === process) {
                        child = null
                        receiver.status(BluetoothState.RETRYING)
                        control.schedule({ if (child == null) configure() }, 10, TimeUnit.SECONDS)
                    }
                }
            }
        }
    }

    private fun event(process: Process, parts: List<String>) {
        if (parts.size == 2 && parts[0] == "STATE") {
            BluetoothState.entries.find { it.name == parts[1] }?.let(receiver::status)
            return
        }
        if (parts.size != 3 || parts[0] != "LINK") return
        val id = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: return
        val hint = parts[2].takeUnless { it == "-" }
        val wanted = plan?.wanted.orEmpty()
        if (wanted.isEmpty() || hint != null && hint !in wanted || !pending.tryAcquire()) {
            send(process, "DROP $id")
            return
        }
        thread(isDaemon = true, name = "Time Left Bluetooth channel") {
            try {
                val cookie = UUID.randomUUID().toString()
                val socket = ChannelListener().use { listener ->
                    listener.soTimeout = 5000
                    enqueue { send(process, "PIPE $id " + listener.localPort + " $cookie") }
                    listener.acceptChannel { enqueue { send(process, "DROP $id") } }
                }
                try {
                    socket.soTimeout = 5000
                    val key = socket.getInputStream().readNBytes(cookie.length)
                    require(key.contentEquals(cookie.toByteArray(Charsets.US_ASCII)))
                    check(!closed && child === process)
                    socket.tcpNoDelay = true
                    receiver.connected(hint, socket)
                } catch (_: Exception) {
                    socket.close()
                }
            } catch (_: Exception) {
                enqueue { send(process, "DROP $id") }
            } finally { pending.release() }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        control.execute {
            val process = child
            child = null
            if (process != null) {
                // Allow the native client to release discovery and any connections it opened.
                runCatching { process.outputStream.close() }
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            }
        }
        control.shutdown()
    }
}
