package dev.calendarquiet.core

import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL

enum class Platform { ANDROID, MAC, LINUX }

private const val VERSION = """[0-9]{1,6}\.[0-9]{1,6}\.[0-9]{1,6}"""
private val versionPattern = Regex(VERSION)
private val installedPattern = Regex("""($VERSION)(-rc\.[1-9][0-9]{0,5})?""")
private val tagPattern = Regex("(?:desktop-)?v$VERSION")
private val apk = Regex("""time-left-($VERSION)\.apk""")
private val deb = Regex("""time-left_($VERSION)-[0-9]+_amd64\.deb""")

private fun numericVersion(version: String): Long =
    version.split('.').fold(0L) { total, part -> total * 1_000_000 + part.toLong() }

data class Release(val tag: String, val version: String) {
    init { require(tagPattern.matches(tag) && versionPattern.matches(version)) }
    val page get() = "https://github.com/A-K-6/time-left/releases/tag/$tag"
    fun newerThan(installed: String): Boolean {
        val match = installedPattern.matchEntire(installed) ?: return false
        val order = numericVersion(version).compareTo(numericVersion(match.groupValues[1]))
        return order > 0 || (order == 0 && match.groups[2] != null)
    }
}

// Combined tags identify the Android build. Both desktop packages share the Debian version.
internal fun latestRelease(json: String, platform: Platform): Release? =
    JsonParser.parseString(json).asJsonArray.mapNotNull { item ->
        val entry = item.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        val tag = entry["tag_name"]?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
        if (!tagPattern.matches(tag) || listOf("draft", "prerelease").any { key ->
                entry[key]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean != false
            }) return@mapNotNull null
        val assets = entry["assets"]?.takeIf { it.isJsonArray }?.asJsonArray ?: return@mapNotNull null
        val names = assets.mapNotNull { asset ->
            asset.takeIf { it.isJsonObject }?.asJsonObject?.get("name")?.takeIf { it.isJsonPrimitive }?.asString
        }
        val pattern = if (platform == Platform.ANDROID) apk else deb
        val versions = names.mapNotNull { pattern.matchEntire(it)?.groupValues?.get(1) }.distinct()
        if (versions.size > 1) return@mapNotNull null
        val version = versions.singleOrNull()
        when (platform) {
            Platform.ANDROID -> if (tag != "v$version") return@mapNotNull null
            Platform.MAC -> if ("time-left-macos.pkg" !in names) return@mapNotNull null
            Platform.LINUX -> if (version == null && "time-left-linux-x86_64.tar.gz" !in names) return@mapNotNull null
        }
        val desktopTag = tag.takeIf { it.startsWith("desktop-v") }?.removePrefix("desktop-v")
        if (desktopTag != null && version != null && desktopTag != version) return@mapNotNull null
        Release(tag, version ?: desktopTag ?: return@mapNotNull null)
    }.maxByOrNull { numericVersion(it.version) }

private fun releaseFeed(): String {
    val connection = URL("https://api.github.com/repos/A-K-6/time-left/releases?per_page=30")
        .openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 5_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("User-Agent", "Time-Left")
        check(connection.responseCode == 200)
        val limit = 2 * 1024 * 1024
        val bytes = connection.inputStream.use { it.readNBytes(limit + 1) }
        check(bytes.size <= limit)
        return bytes.toString(Charsets.UTF_8)
    } finally {
        connection.disconnect()
    }
}

data class ReleaseChecks(
    val enabled: Boolean = false,
    val checkedAt: Long = 0,
    val latest: Release? = null,
    val failed: Boolean = false,
) {
    fun offerFor(installed: String) = latest?.takeIf { it.newerThan(installed) }

    fun due(now: Long) = enabled && (checkedAt <= 0 || now < checkedAt ||
        now - checkedAt >= if (failed) HOUR else 24 * HOUR)

    // Called off the UI thread. A failed request never removes an earlier offer.
    fun check(platform: Platform, now: Long, fetch: () -> String = ::releaseFeed): ReleaseChecks {
        if (!due(now)) return this
        return try {
            ReleaseChecks(true, now, requireNotNull(latestRelease(fetch(), platform)))
        } catch (_: Exception) {
            copy(checkedAt = now, failed = true)
        }
    }

    fun properties() = mapOf(
        "updates" to enabled.toString(), "checkedAt" to checkedAt.toString(),
        "releaseTag" to latest?.tag.orEmpty(), "releaseVersion" to latest?.version.orEmpty(),
        "checkFailed" to failed.toString(),
    )

    companion object {
        fun load(read: (String) -> String?): ReleaseChecks {
            if (read("updates") != "true") return ReleaseChecks()
            val release = runCatching { Release(read("releaseTag").orEmpty(), read("releaseVersion").orEmpty()) }.getOrNull()
            return ReleaseChecks(true, read("checkedAt")?.toLongOrNull() ?: 0, release, read("checkFailed") == "true")
        }
    }
}
