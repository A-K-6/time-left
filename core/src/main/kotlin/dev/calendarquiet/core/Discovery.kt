package dev.calendarquiet.core

import java.net.*
import java.nio.ByteBuffer
import java.util.Collections

internal fun InetSocketAddress.literal() = "${address.hostAddress}:$port"

// Never pass user or cache input to a hostname resolver.
internal fun endpoint(value: String): InetSocketAddress? {
    if (value.length !in 12..21) return null
    val octets = value.substringBefore(':').split('.')
    if (octets.size != 4) return null
    val ip = InetAddress.getByAddress(ByteArray(4) { i ->
        octets[i].toIntOrNull()?.takeIf { it in 0..255 }?.toByte() ?: return null
    })
    val port = value.substringAfter(':').toIntOrNull() ?: return null
    if (!ip.isSiteLocalAddress || port !in 1024..65535) return null
    return InetSocketAddress(ip, port).takeIf { it.literal() == value }
}

internal fun onSubnet(local: InetAddress, prefix: Int, ip: InetAddress): Boolean {
    if (local !is Inet4Address || ip !is Inet4Address || !local.isSiteLocalAddress ||
        !ip.isSiteLocalAddress || prefix !in 1..32) return false
    val mask = -1 shl (32 - prefix)
    val address = ByteBuffer.wrap(ip.address).int
    if ((address and mask) != (ByteBuffer.wrap(local.address).int and mask)) return false
    val host = address and mask.inv()
    return prefix >= 31 || (host != 0 && host != mask.inv())
}

private fun interfaces() = Collections.list(NetworkInterface.getNetworkInterfaces()).filter {
    it.isUp && !it.isLoopback && !it.isPointToPoint
}.associateWith { network ->
    network.interfaceAddresses.filter { it.address is Inet4Address &&
        it.address.isSiteLocalAddress && it.networkPrefixLength in 1..32 }
}.filterValues { it.isNotEmpty() }

// Announcements are untrusted hints. No device name, token or timer is broadcast.
internal class Discovery(private val id: String, private val port: Int,
                         private val found: (String, InetSocketAddress) -> Unit) : AutoCloseable {
    private val group = InetSocketAddress(InetAddress.getByAddress(byteArrayOf(239.toByte(), 255.toByte(), 42, 78)), 42878)
    private val socket = runCatching {
        val udp = MulticastSocket(null)
        try {
            udp.reuseAddress = true
            udp.bind(InetSocketAddress(group.port))
            udp.timeToLive = 1
            udp
        } catch (e: Exception) { udp.close(); throw e }
    }.getOrNull()
    private var joined = emptySet<NetworkInterface>()
    @Volatile private var routes = emptyList<InterfaceAddress>()

    // Two private IPv4 endpoints fit a 128-character invitation. Prefer physical
    // interfaces and take one address per network before considering aliases.
    fun hints(): List<InetSocketAddress> {
        val networks = interfaces().entries.sortedWith(compareBy({ it.key.isVirtual }, { it.key.index }))
        return (networks.map { it.value.first() } + networks.flatMap { it.value.drop(1) })
            .map { InetSocketAddress(it.address, port) }.distinct().take(2)
    }
    fun local(ip: InetAddress) = routes.any { onSubnet(it.address, it.networkPrefixLength.toInt(), ip) }
    fun attached(ip: InetAddress) = interfaces().values.flatten().any {
        onSubnet(it.address, it.networkPrefixLength.toInt(), ip)
    }

    fun announce(): String {
        val available = runCatching { interfaces() }.getOrDefault(emptyMap())
        routes = available.values.flatten()
        if (routes.isEmpty()) {
            joined.forEach { runCatching { socket?.leaveGroup(group, it) } }
            joined = emptySet()
            return "Waiting for a private network"
        }
        val direct = "Discovery unavailable. Use a new code for a direct connection."
        val socket = socket ?: return direct
        val networks = available.keys.filter { it.supportsMulticast() }
        (joined - networks.toSet()).forEach { runCatching { socket.leaveGroup(group, it) } }
        joined = networks.filter { it in joined || runCatching { socket.joinGroup(group, it) }.isSuccess }.toSet()
        val message = "TL1 $id $port".toByteArray()
        var sent = false
        for (network in joined) runCatching {
            socket.networkInterface = network
            socket.send(DatagramPacket(message, message.size, group))
            sent = true
        }
        return if (sent) "Listening on the local network" else direct
    }

    fun listen() {
        val socket = socket ?: return
        while (!socket.isClosed) {
            val packet = DatagramPacket(ByteArray(96), 96)
            socket.receive(packet)
            if (!local(packet.address)) continue
            val parts = String(packet.data, 0, packet.length, Charsets.US_ASCII).split(' ')
            if (parts.size != 3 || parts[0] != "TL1" || parts[1] == id || parts[1].length != 43) continue
            val remote = parts[2].toIntOrNull()?.takeIf { it in 1024..65535 } ?: continue
            found(parts[1], InetSocketAddress(packet.address, remote))
        }
    }

    override fun close() { socket?.close() }
}
