package dev.calendarquiet.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.util.Properties

internal const val MAX_PEERS = 16

/**
 * A manual pairing may introduce its other consenting manual pairings.
 * An automatically added device cannot introduce anyone else. Remember who
 * made each introduction so removing a sponsor withdraws its approvals too.
 */
internal data class DeviceLinks(
    val automatic: Boolean = false,
    val via: Map<String, String> = emptyMap(),
    val willing: Set<String> = emptySet(),
    val revoked: Set<String> = emptySet(),
) {
    fun mayIntroduce(id: String) = automatic && id !in via && id !in revoked

    fun receive(source: String, known: Set<String>, advertised: Set<String>?): DeviceLinks {
        if (source !in known || !mayIntroduce(source)) return this
        val offered = advertised.orEmpty()
        val keep = via.filter { (id, sponsor) -> sponsor != source || id in offered }.toMutableMap()
        val manualCount = known.size - via.size
        for (id in offered) {
            if (manualCount + keep.size >= MAX_PEERS) break
            if (id !in known && id !in revoked && validPin(id)) keep[id] = source
        }
        return copy(via = keep, willing = if (advertised == null) willing - source else willing + source)
    }

    fun disabled() = DeviceLinks(revoked = revoked)
    fun approve(id: String) = copy(revoked = revoked - id)
    fun revoke(id: String) = copy(via = via.filter { (peer, source) -> id != peer && id != source },
        willing = willing - id, revoked = revoked + id)

    fun save(data: Properties) {
        data["mesh"] = automatic.toString()
        via.forEach { (id, source) -> data["via.$id"] = source }
        willing.forEach { data["willing.$it"] = "true" }
        revoked.forEach { data["revoked.$it"] = "true" }
    }

    override fun toString() = "DeviceLinks(automatic=$automatic, introduced=${via.size})"

    companion object {
        fun load(prefs: Properties): DeviceLinks {
            fun ids(prefix: String) = prefs.stringPropertyNames().filter { it.startsWith(prefix) }
                .map { it.removePrefix(prefix) }.filter(::validPin).toSet()
            return DeviceLinks(prefs.getProperty("mesh").toBoolean(),
                ids("via.").associateWith { prefs.getProperty("via.$it") }, ids("willing."), ids("revoked."))
        }
    }
}

internal fun deviceName(value: String) = value.trim().also {
    require(it.length in 1..32 && it.none { c -> c.isISOControl() || c == '<' || c == '>' ||
        Character.getType(c) == Character.FORMAT.toInt() })
}

internal class Introduction(val id: String, val name: String, val address: InetSocketAddress?)

internal fun DataOutputStream.sendIntroductions(devices: List<Introduction>) {
    require(devices.size <= MAX_PEERS)
    writeByte(devices.size)
    devices.forEach {
        writeUTF(it.id)
        writeUTF(it.name)
        writeUTF(it.address?.literal().orEmpty())
    }
    flush()
}

internal fun DataInputStream.readIntroductions(self: String, source: String): List<Introduction> {
    val seen = mutableSetOf(self, source)
    return List(readUnsignedByte().also { require(it <= MAX_PEERS) }) {
        val id = readUTF().also { require(validPin(it) && seen.add(it)) }
        val name = deviceName(readUTF())
        val address = readUTF().takeIf { it.isNotEmpty() }?.let { requireNotNull(endpoint(it)) }
        Introduction(id, name, address)
    }
}
