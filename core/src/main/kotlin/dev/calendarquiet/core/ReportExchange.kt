package dev.calendarquiet.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.TimeUnit

// Bluetooth can take longer than a heartbeat timeout to drain one report. Confirm each
// full chunk before the last so slow progress is distinguishable from a stalled link.
// LAN sessions keep their original, unframed payloads for existing clients.
internal class SyncPayloads(private val input: DataInputStream, private val output: DataOutputStream,
                            private val bluetooth: Boolean) {
    fun send(bytes: ByteArray) {
        if (!bluetooth) return output.write(bytes)
        var offset = 0
        while (bytes.size - offset > CHUNK) {
            output.write(bytes, offset, CHUNK)
            output.flush()
            require(input.readUnsignedByte() == ACK)
            offset += CHUNK
        }
        output.write(bytes, offset, bytes.size - offset)
    }

    fun receive(size: Int): ByteArray {
        val result = ByteArray(size)
        var offset = 0
        while (bluetooth && size - offset > CHUNK) {
            input.readFully(result, offset, CHUNK)
            output.writeByte(ACK)
            output.flush()
            offset += CHUNK
        }
        input.readFully(result, offset, size - offset)
        return result
    }

    private companion object {
        const val CHUNK = 8192
        const val ACK = 6
    }
}

/** One instance per authenticated socket. A new connection always exchanges a full snapshot. */
internal class ReportExchange(
    private val store: ScreenTime,
    private val input: DataInputStream,
    private val output: DataOutputStream,
    private val outgoing: Boolean,
    private val payloads: SyncPayloads = SyncPayloads(input, output, false),
) {
    private var active: Boolean? = null
    private var previous: ByteArray? = null
    private var lastCheck = 0L

    private var receivedAt = -1L
    val needsReport get() = receivedAt != store.consentRevision

    fun exchange(agreed: Boolean, requested: Boolean, apply: (ByteArray?) -> Unit) {
        if (!agreed) {
            if (active != false) runCatching { apply(null) }
            active = false
            previous = null
            receivedAt = -1
            return
        }
        active = true
        // Changes to the main timer can wake this connection many times per second.
        // Refresh activity at most twice a minute. A zero length means unchanged.
        fun send() {
            val now = System.nanoTime()
            val next = if (requested || previous == null || now - lastCheck >= TimeUnit.SECONDS.toNanos(30)) {
                lastCheck = now
                store.outgoing()
            } else null
            if (next != null && (requested || next !== previous) && store.sharing) {
                output.writeInt(next.size)
                payloads.send(next)
                previous = next
            } else output.writeInt(0)
            output.flush()
        }
        fun receive() {
            val size = input.readInt().also { require(it in 0..MAX_REPORT) }
            if (size > 0) {
                val revision = store.consentRevision
                val payload = payloads.receive(size)
                try {
                    apply(payload)
                    receivedAt = revision
                } catch (_: java.io.IOException) {
                    // A read-only profile can still receive timer edits. Retry the report later.
                    receivedAt = -1
                }
            }
        }
        if (outgoing) send()
        receive()
        if (!outgoing) send()
    }
}
