package dev.calendarquiet.core

import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

private val domainLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
private val numericSuffix = Regex("[0-9]+|0x[0-9a-f]*")

internal fun validSiteHost(host: String): Boolean =
    host.length in 3..253 && '.' in host &&
        !numericSuffix.matches(host.substringAfterLast('.')) && host.split('.').all(domainLabel::matches)

/** One short, authenticated HTTP POST per sample. No general HTTP service, CORS or request logging. */
internal class SiteBridge(
    token: String,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now() },
    saved: Collection<String> = emptyList(),
    private val onUsage: (LocalDate, String, Long, String) -> Unit,
) : AutoCloseable {
    private val key = SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()), "AES")
    // A restart can also change the receiver's time zone. Recognize completed
    // deliveries before mapping the timestamp to a potentially different day.
    private val recent = saved.filter { it.length == 16 }.toCollection(linkedSetOf())
    private val partial = saved.filter { it.length > 16 && validReceipt(it) }
        .associateTo(linkedMapOf()) { it.take(16) to it.substring(17).toLong() }
    private val listener = ServerSocket(PORT, 8, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    @Volatile private var active: Socket? = null
    val listening get() = !listener.isClosed

    init {
        thread(name = "Time Left sites", isDaemon = true) {
            while (!listener.isClosed) {
                val client = try { listener.accept() } catch (_: IOException) { break }
                active = client
                try {
                    client.use {
                        if (listener.isClosed) return@use
                        it.soTimeout = 1000
                        val status = receive(it.getInputStream().buffered())
                        it.getOutputStream().write(
                            "HTTP/1.1 $status\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray()
                        )
                    }
                } catch (_: Exception) {
                    // A timed-out, disconnected or failed request must not stop subsequent samples.
                } finally {
                    active = null
                }
            }
            listener.close()
        }
    }

    override fun close() {
        listener.close()
        active?.close()
    }

    private fun readPacket(input: InputStream): ByteArray? {
        val deadline = System.nanoTime() + 1_500_000_000L
        var remaining = 4096
        fun line(): String? {
            val text = StringBuilder()
            while (--remaining >= 0 && System.nanoTime() < deadline) {
                val c = input.read()
                if (c == 13 && --remaining >= 0 && input.read() == 10) return text.toString()
                if (c !in 32..126 && c != 9) return null
                text.append(c.toChar())
            }
            return null
        }
        if (line() != "POST /sites HTTP/1.1") return null
        var hostSeen = false
        var length = 0
        while (true) {
            val header = line() ?: return null
            if (header.isEmpty()) break
            if (':' !in header || header.first().isWhitespace()) return null
            val value = header.substringAfter(':').trim()
            when (header.substringBefore(':').trim().lowercase()) {
                "transfer-encoding", "expect" -> return null
                "host" -> {
                    if (hostSeen || value != "127.0.0.1:$PORT") return null
                    hostSeen = true
                }
                "content-length" -> {
                    if (length != 0 || !value.all { it in '0'..'9' }) return null
                    length = value.toIntOrNull() ?: return null
                    // Legacy samples plus an optional LF and 13-digit Unix end time in ms.
                    if (length !in 33..300) return null
                }
            }
        }
        if (!hostSeen || length == 0) return null
        val packet = ByteArray(length)
        var offset = 0
        while (offset < length && System.nanoTime() < deadline) {
            val count = input.read(packet, offset, length - offset)
            if (count < 1) return null
            offset += count
        }
        if (offset != length || System.nanoTime() >= deadline) return null
        return packet
    }

    private fun receive(input: InputStream): String {
        val packet = readPacket(input) ?: return BAD
        // The token never travels over HTTP, even if a different local app binds the port.
        val iv = packet.copyOf(12)
        val nonce = Base64.getEncoder().encodeToString(iv)
        val plaintext = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            cipher.doFinal(packet, iv.size, packet.size - iv.size).toString(Charsets.US_ASCII)
        } catch (_: GeneralSecurityException) {
            return DENIED
        }
        val fields = plaintext.split('\n')
        if (fields.size !in 2..3) return BAD
        val (host, duration) = fields
        if (!validSiteHost(host) || duration.length !in 1..4 || !duration.all { it in '0'..'9' }) return BAD
        val ms = duration.toLongOrNull() ?: return BAD
        if (ms !in 1..7500 || listener.isClosed) return BAD
        val now = clock()
        val stamp = fields.getOrNull(2)
        val end = if (stamp == null) now else {
            if (stamp.length != 13 || !stamp.all { it in '0'..'9' }) return BAD
            val at = stamp.toLong()
            val age = now.toInstant().toEpochMilli() - at
            if (age !in -1000L..90_000L) return BAD
            Instant.ofEpochMilli(at).atZone(now.zone)
        }
        // A lost response leads to an identical, authenticated retry. Acknowledge only
        // after every affected day has been saved. Legacy companions never retry.
        if (nonce in recent) return if (stamp == null) DENIED else OK
        if (end.toLocalDate() > now.toLocalDate()) return RETRY
        try {
            val paid = partial[nonce] ?: 0L
            if (paid >= ms) return BAD
            if (paid > 0) {
                // Midnight may have moved since the first write. Never re-split
                // the whole visit using a different zone.
                onUsage(end.toLocalDate(), host, ms - paid, nonce)
            } else split(end, ms) { day, elapsed ->
                if (elapsed < ms && day != end.toLocalDate()) {
                    onUsage(day, host, elapsed, "$nonce.$elapsed")
                    partial[nonce] = elapsed
                    if (partial.size > RECEIPTS) partial.remove(partial.keys.first())
                } else onUsage(day, host, elapsed, nonce)
            }
        } catch (_: IOException) {
            return RETRY
        }
        partial.remove(nonce)
        recent.add(nonce)
        if (recent.size > RECEIPTS) recent.remove(recent.first())
        return OK
    }

    companion object {
        private const val PORT = 46271
        internal const val RECEIPTS = 256
        private const val OK = "204 No Content"
        private const val BAD = "400 Bad Request"
        private const val DENIED = "401 Unauthorized"
        private const val RETRY = "503 Service Unavailable"
        private val receipt = Regex("[A-Za-z0-9+/]{16}(?:\\.[1-9][0-9]{0,3})?")
        internal fun validReceipt(value: String) = receipt.matches(value) &&
            (value.length == 16 || value.substring(17).toInt() < 7500)

        // Older companions use receipt time. New ones keep their measured end across retries.
        internal fun split(end: ZonedDateTime, ms: Long, record: (LocalDate, Long) -> Unit) {
            val day = end.toLocalDate()
            val today = end.toInstant().toEpochMilli() - day.atStartOfDay(end.zone).toInstant().toEpochMilli()
            if (ms > today) record(day.minusDays(1), ms - today)
            if (today > 0) record(day, minOf(today, ms))
        }
    }
}
