package dev.calendarquiet.core

import okhttp3.tls.HeldCertificate
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Properties

// Automatic links can only be used while their approving manual pairing still exists.
internal fun Properties.savedPeerKeys(links: DeviceLinks): List<String> = stringPropertyNames().filter { key ->
    key.startsWith("peer.") || (key.startsWith("linked.") && links.automatic &&
        links.via[key.removePrefix("linked.")]?.let { containsKey("peer.$it") } == true)
}

/**
 * Check saved approval on a worker thread before opening a background session.
 * Constructing Nearby also starts local reporting, and Identity can create a key.
 * Neither belongs in a preflight check.
 */
fun hasApprovedSync(directory: File): Boolean = runCatching {
    val settings = directory.resolve("nearby.properties")
    val key = directory.resolve("nearby.pem")
    if (!Files.isRegularFile(settings.toPath(), NOFOLLOW_LINKS) ||
        !Files.isRegularFile(key.toPath(), NOFOLLOW_LINKS)) return false

    val prefs = Properties().apply { settings.inputStream().use { load(it) } }
    if (!prefs.getProperty("enabled").toBoolean()) return false
    val links = DeviceLinks.load(prefs)
    val peers = prefs.savedPeerKeys(links)
    if (peers.none { it.startsWith("peer.") }) return false
    val ownId = digest(HeldCertificate.decode(key.readText()).certificate.encoded)
    // Never open a background session with contradictory trust records.
    peers.all {
        val id = it.substringAfter('.')
        id != ownId && validPin(id) && id !in links.revoked
    }
}.getOrDefault(false)
