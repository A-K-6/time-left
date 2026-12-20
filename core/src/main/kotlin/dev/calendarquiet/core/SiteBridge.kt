package dev.calendarquiet.core

import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.MessageDigest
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
    private val onUsage: (LocalDate, String, Long) -> Unit
) : AutoCloseable {
    private val key = SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()), "AES")
    private val recent = linkedSetOf<String>()
    private val listener = ServerSocket(PORT, 8, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    @Volatile private var active: Socket? = null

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
                    // 12-byte IV + domain (3..253) + LF + milliseconds (1..4) + 16-byte tag.
                    if (length !in 33..286) return null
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
        if (nonce in recent) return DENIED
        val plaintext = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            cipher.doFinal(packet, iv.size, packet.size - iv.size).toString(Charsets.US_ASCII)
        } catch (_: GeneralSecurityException) {
            return DENIED
        }
        val host = plaintext.substringBefore('\n')
        val duration = plaintext.substringAfter('\n', "")
        if (!validSiteHost(host) || !duration.all { it in '0'..'9' }) return BAD
        val ms = duration.toLongOrNull() ?: return BAD
        if (ms !in 1..7500 || listener.isClosed) return BAD
        recent.add(nonce)
        if (recent.size > 256) recent.remove(recent.first())
        split(ZonedDateTime.now(), ms) { day, elapsed -> onUsage(day, host, elapsed) }
        return "204 No Content"
    }

    companion object {
        private const val PORT = 46271
        private const val BAD = "400 Bad Request"
        private const val DENIED = "401 Unauthorized"

        // There is no client timestamp. Infer the short interval from local receipt time.
        internal fun split(end: ZonedDateTime, ms: Long, record: (LocalDate, Long) -> Unit) {
            val day = end.toLocalDate()
            val today = end.toInstant().toEpochMilli() - day.atStartOfDay(end.zone).toInstant().toEpochMilli()
            if (ms > today) record(day.minusDays(1), ms - today)
            if (today > 0) record(day, minOf(today, ms))
        }
    }
}
