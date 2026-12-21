package dev.calendarquiet.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

private const val CHUNK = 8192

// A large timer snapshot can take longer than a heartbeat timeout on Bluetooth.
// Confirm progress between chunks. LAN keeps its original, unframed payloads.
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

    private companion object { const val ACK = 6 }
}

/** One instance per authenticated socket. A new connection always exchanges a full snapshot. */
internal class ReportExchange(
    private val store: ScreenTime,
    private val input: DataInputStream,
    private val output: DataOutputStream,
    private val outgoing: Boolean,
    bluetooth: Boolean,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    // At most one part in each direction per timer round. Both ends know exactly
    // how many bytes remain. The next digest also acknowledges the previous part.
    private val limit = if (bluetooth) CHUNK else MAX_REPORT
    private class Report(val bytes: ByteArray, val consent: Long) {
        var offset = 0
        val remaining get() = bytes.size - offset
    }
    private var sending: Report? = null
    private var receiving: Report? = null
    val inProgress get() = sending != null || receiving != null

    private var active: Boolean? = null
    private var previous: ByteArray? = null
    private var lastCheck = 0L
    private var receivedAt = -1L
    val needsReport get() = receivedAt != store.consentRevision

    private fun validate(consent: Long) {
        // Never resume an old frame across a consent change, even after rapid re-enabling.
        if (!store.sharing || consent != store.consentRevision)
            throw InterruptedIOException("Screen time sharing changed")
    }

    private fun prepare(requested: Boolean, revision: Long): Report? {
        // Timer edits can wake a connection many times per second.
        val now = nanoTime()
        if (!requested && previous != null && now - lastCheck < TimeUnit.SECONDS.toNanos(30)) return null
        lastCheck = now
        val next = store.outgoing() ?: return null
        // A temporarily unreadable day forces a rebuild even if the remaining days did not change.
        return if (requested || !next.contentEquals(previous)) Report(next, revision) else null
    }

    private fun send(requested: Boolean, revision: Long) {
        val part = sending ?: prepare(requested, revision)
        if (part != null) {
            validate(part.consent)
            output.writeInt(part.remaining)
            // A socket write can block across an opt-out. Keep the LAN frame
            // unchanged, but recheck permission between bounded writes.
            val end = part.offset + minOf(part.remaining, limit)
            while (part.offset < end) {
                validate(part.consent)
                val count = minOf(end - part.offset, CHUNK)
                output.write(part.bytes, part.offset, count)
                part.offset += count
            }
            validate(part.consent)
            sending = part.takeIf { it.remaining != 0 }
            if (sending == null) previous = part.bytes
        } else output.writeInt(0)
        output.flush()
    }

    private fun receive(revision: Long, apply: (ByteArray?, Long) -> Unit) {
        val size = input.readInt().also { require(it in 0..MAX_REPORT) }
        if (size == 0) {
            require(receiving == null)
            return
        }
        val part = receiving ?: Report(ByteArray(size), revision)
        require(part.remaining == size)
        validate(part.consent)
        val amount = minOf(size, limit)
        input.readFully(part.bytes, part.offset, amount)
        part.offset += amount
        validate(part.consent)
        receiving = part.takeIf { it.remaining != 0 }
        if (receiving != null) return
        try {
            apply(part.bytes, part.consent)
            receivedAt = part.consent
        } catch (_: java.io.IOException) {
            // A read-only profile can still receive timer edits. Retry the report later.
            receivedAt = -1
        }
    }

    fun exchange(agreed: Boolean, requested: Boolean, revision: Long = store.consentRevision,
                 apply: (ByteArray?, Long) -> Unit) {
        if (!agreed) {
            if (active != false) {
                try {
                    apply(null, store.consentRevision)
                    active = false
                } catch (_: java.io.IOException) {
                    // Retry removal next round. Timer exchange remains independent.
                    active = null
                }
            }
            sending = null
            receiving = null
            previous = null
            receivedAt = -1
            return
        }
        // The timer merge and the first send may both span a change in permission.
        // Pin both directions to the revision that advertised sharing in this round.
        validate(revision)
        active = true
        if (outgoing) send(requested, revision)
        receive(revision, apply)
        if (!outgoing) send(requested, revision)
    }
}
