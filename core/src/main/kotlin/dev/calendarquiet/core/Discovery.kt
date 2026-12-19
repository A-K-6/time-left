package dev.calendarquiet.core

import java.net.*
import java.util.Collections

// Announcements are untrusted hints. No device name, token or timer is broadcast.
// Accept only IPv4 peers on an attached private subnet, never addresses from payloads.
internal class Discovery(private val id: String, private val port: Int,
                         private val found: (String, InetSocketAddress) -> Unit) : AutoCloseable {
    private val group = InetSocketAddress(InetAddress.getByName("239.255.42.78"), 42878)
    private val socket = MulticastSocket(null).apply {
        reuseAddress = true
        bind(InetSocketAddress(group.port))
        timeToLive = 1
        soTimeout = 1000
    }
    @Volatile private var routes = emptyList<InterfaceAddress>()
    private var joined = emptySet<NetworkInterface>()
    fun local(ip: InetAddress): Boolean = ip is Inet4Address && ip.isSiteLocalAddress && routes.any {
        val prefix = it.networkPrefixLength.toInt()
        (0 until prefix).all { bit ->
            val mask = 128 shr (bit % 8)
            ((it.address.address[bit / 8].toInt() xor ip.address[bit / 8].toInt()) and mask) == 0
        }
    }

    fun announce(): Boolean {
        val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces()).filter {
            it.isUp && !it.isLoopback && !it.isPointToPoint && it.supportsMulticast()
        }.associateWith { network ->
            network.interfaceAddresses.filter { it.address is Inet4Address &&
                it.address.isSiteLocalAddress && it.networkPrefixLength in 1..32 }
        }.filterValues { it.isNotEmpty() }
        routes = interfaces.values.flatten()
        (joined - interfaces.keys).forEach { runCatching { socket.leaveGroup(group, it) } }
        joined = interfaces.keys.filter { it in joined || runCatching { socket.joinGroup(group, it) }.isSuccess }.toSet()
        val message = "TL1 $id $port".toByteArray()
        var sent = false
        for (network in joined) runCatching {
            socket.networkInterface = network
            socket.send(DatagramPacket(message, message.size, group))
            sent = true
        }
        return sent
    }

    fun listen() {
        while (!socket.isClosed) {
            val packet = DatagramPacket(ByteArray(96), 96)
            try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
            if (!local(packet.address)) continue
            val parts = String(packet.data, 0, packet.length, Charsets.US_ASCII).split(' ')
            if (parts.size != 3 || parts[0] != "TL1" || parts[1] == id || parts[1].length != 43) continue
            val remote = parts[2].toIntOrNull()?.takeIf { it in 1024..65535 } ?: continue
            found(parts[1], InetSocketAddress(packet.address, remote))
        }
    }

    override fun close() = socket.close()
}
