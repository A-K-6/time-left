package dev.calendarquiet.core

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

internal class RelayAddress private constructor(private val host: String, private val port: Int) {
    val text = "$host:$port"

    // Caller owns the socket and can close it while waiting. A match grants no trust.
    fun meet(socket: Socket, localId: String, peerId: String) {
        require(localId != peerId)
        val side = if (localId < peerId) 0 else 1
        val ids = if (side == 0) "$localId\n$peerId" else "$peerId\n$localId"
        val key = digest(ids.toByteArray())
        socket.connect(InetSocketAddress(host, port), 2500)
        val previousTimeout = socket.soTimeout
        socket.soTimeout = 15000
        socket.getOutputStream().write("TLR1$side$key".toByteArray(Charsets.US_ASCII))
        // Do not buffer even one byte of the following TLS handshake.
        if (socket.getInputStream().read() != 1) throw IOException("Relay unavailable")
        socket.soTimeout = previousTimeout
    }

    companion object {
        private val label = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")

        fun parse(value: String): RelayAddress {
            val address = value.trim()
            val host = address.substringBefore(':')
            val digits = address.substringAfter(':', "")
            require(digits.length in 1..5 && digits.all { it in '0'..'9' })
            val port = digits.toInt()
            require(port in 1..65535 && host.length in 1..253)
            val labels = host.split('.')
            require(labels.all { label.matches(it) })
            if (labels.all { part -> part.all { it in '0'..'9' } }) {
                require(labels.size == 4 && labels.all {
                    it.length <= 3 && it.toInt() <= 255 && (it.length == 1 || it.first() != '0')
                })
            }
            return RelayAddress(host.lowercase(), port)
        }
    }
}

fun validRelayAddress(value: String) = value.isBlank() || runCatching { RelayAddress.parse(value) }.isSuccess
