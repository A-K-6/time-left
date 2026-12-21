package dev.calendarquiet.desktop

import com.google.gson.JsonParser
import dev.calendarquiet.core.UsageItem
import dev.calendarquiet.core.validSiteHost
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal class BrowserProfile(
    val key: String, val browser: String, val file: Path, val firefox: Boolean,
) {
    override fun toString() = "$browser · ${file.parent.fileName}"
}

/** Locate standard profile directories only when choosing a source. A saved key
 * is matched to a known root and a single directory name, never used as a path. */
internal class BrowserHistory(
    home: Path = Path.of(System.getProperty("user.home")),
    config: Path = System.getenv("XDG_CONFIG_HOME")?.let { Path.of(it) }?.takeIf { it.isAbsolute }
        ?: home.resolve(".config"),
    private val apple: Boolean = mac,
) {
    private class Root(val id: String, val browser: String, val base: Path, val firefox: Boolean = false) {
        fun profile(dir: Path): BrowserProfile? {
            val name = dir.fileName.toString()
            if (firefox) {
                if (!name.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9 ._-]{0,127}"))) return null
            } else if (name != "Default" && !name.matches(Regex("Profile [0-9]+"))) return null
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return null
            val file = dir.resolve(if (firefox) "places.sqlite" else "History")
            if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) return null
            // Reinstalling a browser or changing XDG_CONFIG_HOME must not
            // silently opt in a different directory with the same name.
            val identity = Files.readAttributes(dir, BasicFileAttributes::class.java, NOFOLLOW_LINKS).fileKey()
                ?: return null
            val directory = UUID.nameUUIDFromBytes("${dir.toRealPath()}|$identity".toByteArray())
            return BrowserProfile("$id:$directory:$name", browser, file, firefox)
        }
    }

    private val roots = buildList {
        val base = if (apple) home.resolve("Library/Application Support") else config
        add(Root("chrome", "Chrome", base.resolve(if (apple) "Google/Chrome" else "google-chrome")))
        add(Root("chromium", "Chromium", base.resolve(if (apple) "Chromium" else "chromium")))
        add(Root("brave", "Brave", base.resolve("BraveSoftware/Brave-Browser")))
        add(Root("edge", "Edge", base.resolve(if (apple) "Microsoft Edge" else "microsoft-edge")))
        add(Root("firefox", "Firefox", base.resolve(if (apple) "Firefox/Profiles" else "mozilla/firefox"), true))
        if (!apple) {
            add(Root("legacy-firefox", "Firefox", home.resolve(".mozilla/firefox"), true))
            add(Root("snap-firefox", "Firefox (Snap)", home.resolve("snap/firefox/common/.mozilla/firefox"), true))
            add(Root("snap-chromium", "Chromium (Snap)", home.resolve("snap/chromium/common/chromium")))
            add(Root("flatpak-firefox", "Firefox (Flatpak)", home.resolve(".var/app/org.mozilla.firefox/.mozilla/firefox"), true))
        }
    }

    fun profiles(): List<BrowserProfile> = roots.flatMap { root ->
        if (!Files.isDirectory(root.base, NOFOLLOW_LINKS)) return@flatMap emptyList()
        runCatching {
            Files.newDirectoryStream(root.base).use { dirs -> dirs.mapNotNull(root::profile).sortedBy { it.file.parent.fileName.toString() } }
        }.getOrDefault(emptyList())
    }

    fun find(key: String): BrowserProfile? {
        val root = roots.singleOrNull { it.id == key.substringBefore(':') } ?: return null
        val name = key.substringAfterLast(':', "")
        if (name.isBlank() || name in listOf(".", "..") || name.any { it in "/\\" || it.isISOControl() }) return null
        if (!Files.isDirectory(root.base, NOFOLLOW_LINKS)) return null
        return root.profile(root.base.resolve(name))?.takeIf { it.key == key }
    }

    fun read(profile: BrowserProfile): Map<LocalDate, List<UsageItem>> {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = local(now).toLocalDate()
        val days = (0L..29L).map(today::minusDays)
        val ranges = days.mapIndexed { i, day ->
            "($i,${day.midnight(zone)},${minOf(day.plusDays(1).midnight(zone), now)})"
        }.joinToString(",")
        val engine = if (profile.firefox) "firefox" else "chromium"
        val sql = requireNotNull(javaClass.getResourceAsStream("/$engine-usage.sql"))
            .bufferedReader().use { it.readText() }.replace("\$days", ranges)
        val result = readClosedDatabase(profile.file) { source ->
            if (apple) {
                localOutput(listOf("/usr/bin/sqlite3", "-init", "/dev/null", "-batch", "-bail", "-readonly",
                    "-json", source), "PRAGMA trusted_schema=OFF; PRAGMA temp_store=MEMORY; PRAGMA query_only=ON;\n$sql",
                    5, ::macReadFailure)
            } else {
                localOutput(listOf("/usr/bin/python3", "-I", "-c", linuxReader), "$source\n$sql", 5, ::macReadFailure)
            }
        }
        if (result.isBlank()) return emptyMap()
        val totals = mutableMapOf<LocalDate, MutableList<UsageItem>>()
        for (row in JsonParser.parseString(result).asJsonArray) {
            val value = row.asJsonObject
            val host = value["host"].asString
            if (!validSiteHost(host)) continue
            val day = days[value["day"].asInt]
            val ms = value["ms"].asLong
            if (ms in 1..day.plusDays(1).midnight(zone) - day.midnight(zone)) {
                totals.getOrPut(day) { mutableListOf() }.add(UsageItem(host, host, ms))
            }
        }
        return totals
    }
}

// Use the Python runtime already required by the Linux build. The helper emits
// aggregated domains and milliseconds. Paths, page titles and queries stay out.
private val linuxReader = """
    import json, sqlite3, sys
    db = sqlite3.connect(sys.stdin.readline().rstrip(), uri=True, timeout=0)
    db.executescript('PRAGMA trusted_schema=OFF; PRAGMA temp_store=MEMORY; PRAGMA query_only=ON;')
    db.row_factory = sqlite3.Row
    print(json.dumps([dict(row) for row in db.execute(sys.stdin.read())]))
""".trimIndent()
