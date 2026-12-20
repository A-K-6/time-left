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

    private fun validate(report: Report) {
        // Never resume an old frame across a consent change, even after rapid re-enabling.
        if (!store.sharing || report.consent != store.consentRevision)
            throw InterruptedIOException("Screen time sharing changed")
    }

    private fun prepare(requested: Boolean): Report? {
        // Timer edits can wake a connection many times per second.
        val now = System.nanoTime()
        if (!requested && previous != null && now - lastCheck < TimeUnit.SECONDS.toNanos(30)) return null
        lastCheck = now
        val revision = store.consentRevision
        val next = store.outgoing() ?: return null
        return if (requested || next !== previous) Report(next, revision) else null
    }

    private fun send(requested: Boolean) {
        val part = sending ?: prepare(requested)
        if (part != null) {
            validate(part)
            output.writeInt(part.remaining)
            val amount = minOf(part.remaining, limit)
            output.write(part.bytes, part.offset, amount)
            part.offset += amount
            sending = part.takeIf { it.remaining != 0 }
            if (sending == null) previous = part.bytes
        } else output.writeInt(0)
        output.flush()
    }

    private fun receive(apply: (ByteArray?, Long) -> Unit) {
        val revision = store.consentRevision
        val size = input.readInt().also { require(it in 0..MAX_REPORT) }
        if (size == 0) {
            require(receiving == null)
            return
        }
        val part = receiving ?: Report(ByteArray(size), revision)
        require(part.remaining == size)
        validate(part)
        val amount = minOf(size, limit)
        input.readFully(part.bytes, part.offset, amount)
        part.offset += amount
        validate(part)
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

    fun exchange(agreed: Boolean, requested: Boolean, apply: (ByteArray?, Long) -> Unit) {
        if (!agreed) {
            if (active != false) runCatching { apply(null, store.consentRevision) }
            active = false
            sending = null
            receiving = null
            previous = null
            receivedAt = -1
            return
        }
        active = true
        if (outgoing) send(requested)
        receive(apply)
        if (!outgoing) send(requested)
    }
}
