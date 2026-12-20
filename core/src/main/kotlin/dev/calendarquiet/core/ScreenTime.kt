package dev.calendarquiet.core

import java.io.*
import java.nio.file.Files
import java.time.LocalDate
import java.util.Properties
import java.util.UUID

/** An identifier is a package, an application ID or a host. Never a URL or a window title. */
data class UsageItem(val id: String, val name: String, val ms: Long) {
    override fun toString() = "UsageItem(ms=$ms)"
}

data class ScreenDay(
    val deviceId: String, val deviceName: String, val date: LocalDate,
    val screenMs: Long?, val apps: List<UsageItem>, val sites: List<UsageItem>,
    val distractingMs: Long, val distractingSiteMs: Long, val updatedAt: Long, val local: Boolean,
) {
    override fun toString() = "ScreenDay(date=$date, local=$local, apps=${apps.size}, sites=${sites.size})"
}

private const val MAX_ITEMS = 512
private const val MAX_TIME = 26 * HOUR // Includes an autumn clock change.
private const val MAX_DAY = 1024 * 1024
internal const val MAX_REPORT = 7 * MAX_DAY + 64

private data class Totals(
    val day: LocalDate, val updated: Long = 0, val screen: Long? = null,
    val apps: List<UsageItem> = emptyList(), val sites: List<UsageItem> = emptyList(),
) {
    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(1)
            out.writeLong(day.toEpochDay())
            out.writeLong(updated)
            out.writeLong(screen ?: -1)
            out.writeShort(apps.size)
            for (row in apps) {
                out.writeUTF(row.id)
                out.writeUTF(row.name)
                out.writeLong(row.ms)
            }
            out.writeShort(sites.size)
            for (row in sites) {
                out.writeUTF(row.id)
                out.writeLong(row.ms)
            }
        }
        return bytes.toByteArray().also { require(it.size <= MAX_DAY) }
    }
}

private fun validLabel(value: String) = value.isNotBlank() && value.length <= 255 &&
    value.none { it.isISOControl() || it == '<' || it == '>' || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }

private fun decodeDay(bytes: ByteArray): Totals = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
    require(bytes.size <= MAX_DAY && input.readUnsignedByte() == 1)
    val day = LocalDate.ofEpochDay(input.readLong())
    val updated = input.readLong().also { require(it >= 0) }
    val screen = input.readLong().also { require(it in -1L..MAX_TIME) }.takeUnless { it == -1L }
    fun rows(site: Boolean): List<UsageItem> {
        val keys = mutableSetOf<String>()
        return List(input.readUnsignedShort().also { require(it <= MAX_ITEMS) }) {
            val id = input.readUTF()
            require(keys.add(id) && if (site) validSiteHost(id) else validLabel(id))
            val name = if (site) id else input.readUTF().also { require(validLabel(it)) }
            UsageItem(id, name, input.readLong().also { require(it in 1..MAX_TIME) })
        }
    }
    Totals(day, updated, screen, rows(false), rows(true)).also { require(input.available() == 0) }
}

private fun decodeReport(bytes: ByteArray, today: LocalDate? = null): List<Totals> {
    require(bytes.size in 1..MAX_REPORT)
    val input = DataInputStream(ByteArrayInputStream(bytes))
    val days = List(input.readUnsignedByte().also { require(it <= 7) }) {
        val size = input.readInt().also { require(it in 1..MAX_DAY && it <= input.available()) }
        decodeDay(ByteArray(size).also(input::readFully))
    }
    require(input.available() == 0 && days.distinctBy { it.day }.size == days.size)
    // Keep the sender's calendar date, including across adjacent time zones.
    if (today != null) require(days.all { it.day in today.minusDays(8)..today.plusDays(2) })
    return days
}

private fun List<UsageItem>.ranked() =
    sortedWith(compareByDescending<UsageItem> { it.ms }.thenBy { it.id }).take(MAX_ITEMS)

private fun List<UsageItem>.add(id: String, name: String, ms: Long): List<UsageItem> {
    val total = (firstOrNull { it.id == id }?.ms ?: 0L) + ms
    return (filterNot { it.id == id } + UsageItem(id, name, total.coerceAtMost(MAX_TIME))).ranked()
}

/**
 * Each local date is replaced atomically. Peers have separate files so reconnecting
 * can replace a snapshot without double counting or forwarding another device's data.
 */
class ScreenTime(directory: File, private val today: () -> LocalDate = { LocalDate.now() }) : AutoCloseable {
    private val folder = directory.resolve("screen-time")
    private val settings = folder.resolve("controls.properties")
    private val loaded = runCatching {
        Properties().apply {
            if (!Files.notExists(settings.toPath())) settings.inputStream().use { load(it) }
        }
    }
    private var controls = loaded.getOrDefault(Properties())
    private var loadFailed = loaded.isFailure
    private var pruned: LocalDate? = null
    private var cached: Pair<LocalDate, ByteArray>? = null
    private var bridge: SiteBridge? = null
    private var approvals: Set<String>? = null
    @Volatile internal var consentRevision = 0L
        private set

    // A revoked cache is never displayed, even after a crash between committing
    // the trust file and deleting the report. Avoid acquiring the Nearby lock here.
    @Synchronized internal fun trustOnly(ids: Set<String>) {
        approvals = ids.toSet()
        files().filter { it.name.startsWith("peer.") && it.name.removePrefix("peer.") !in ids }
            .forEach { it.delete() }
    }

    @get:Synchronized val monitoring get() = controls.getProperty("monitoring").toBoolean()
    @get:Synchronized val sharing get() = controls.getProperty("sharing").toBoolean()
    @get:Synchronized val siteToken get() = controls.getProperty("siteToken").orEmpty()
    @get:Synchronized val sitesEnabled get() = siteToken.isNotEmpty()
    @get:Synchronized val sitesListening get() = bridge != null

    init {
        if (folder.exists()) prune()
        if (sitesEnabled) runCatching { listen() }
    }

    private fun listen() {
        val token = siteToken
        bridge = SiteBridge(token) { day, host, ms ->
            synchronized(this) {
                if (siteToken == token && bridge != null) addSite(day, host, ms)
            }
        }
    }

    private fun change(key: String, value: String?) {
        if (loadFailed) throw IOException("Screen time settings unavailable")
        val next = Properties().apply { putAll(controls) }
        if (value == null) next.remove(key) else next[key] = value
        folder.mkdirs()
        settings.atomicPrivateWrite { next.store(it, null) }
        controls = next
    }

    @Synchronized fun enableMonitoring(enabled: Boolean) = change("monitoring", enabled.toString())

    @Synchronized fun enableSharing(enabled: Boolean) {
        if (enabled == sharing) return
        if (enabled) forgetAllPeers()
        change("sharing", enabled.toString())
        consentRevision++
        cached = null
        if (!enabled) forgetAllPeers()
    }

    @Synchronized fun enableSites(enabled: Boolean) {
        if (!enabled) {
            change("siteToken", null)
            close()
        } else {
            if (!sitesEnabled) change("siteToken", UUID.randomUUID().toString())
            if (bridge == null) listen()
        }
    }

    @Synchronized override fun close() {
        val previous = bridge
        bridge = null
        previous?.close()
    }

    @Synchronized fun clear() {
        // Disable all collectors before deleting data, including queued samples.
        if (settings.exists()) Files.delete(settings.toPath())
        controls = Properties()
        consentRevision++
        loadFailed = false
        close()
        cached = null
        files().forEach { Files.deleteIfExists(it.toPath()) }
    }

    @Synchronized fun mark(id: String, site: Boolean, distracting: Boolean) {
        require(if (site) validSiteHost(id) else validLabel(id))
        change((if (site) "site." else "app.") + id, "true".takeIf { distracting })
    }

    @Synchronized fun isMarked(id: String, site: Boolean): Boolean =
        controls.containsKey((if (site) "site." else "app.") + id)

    private fun files() = folder.listFiles { file ->
        file.name.startsWith("day.") || file.name.startsWith("peer.")
    }.orEmpty()

    private fun prune() {
        val now = today()
        if (now == pruned) return
        val oldest = now.minusDays(29)
        files().forEach { file ->
            if (file.name.startsWith("day.")) {
                val date = runCatching { LocalDate.parse(file.name.removePrefix("day.")) }.getOrNull()
                if (date != null && date < oldest) file.delete()
            } else if (!sharing || file.lastModified() < System.currentTimeMillis() - 7 * 24 * HOUR) file.delete()
        }
        pruned = now
    }

    private fun local(day: LocalDate): Totals {
        val file = folder.resolve("day.$day")
        if (Files.notExists(file.toPath())) return Totals(day)
        require(file.length() in 1..MAX_DAY.toLong())
        return decodeDay(file.readBytes()).also { require(it.day == day) }
    }

    private fun update(day: LocalDate, edit: (Totals) -> Totals) {
        prune()
        if (day !in today().minusDays(29)..today()) return
        val before = local(day)
        val next = edit(before)
        if (before == next) return
        val bytes = next.copy(updated = System.currentTimeMillis()).encode()
        folder.mkdirs()
        folder.resolve("day.$day").atomicPrivateWrite { it.write(bytes) }
        cached = null
    }

    /** Android provides a snapshot for the day, never a delta. */
    @Synchronized fun replaceApps(day: LocalDate, screenMs: Long?, apps: List<UsageItem>) {
        if (!monitoring) return
        val valid = apps.filter { it.ms in 1..MAX_TIME && validLabel(it.id) }
            .map { if (validLabel(it.name)) it else it.copy(name = it.id) }.distinctBy { it.id }.ranked()
        require(screenMs == null || screenMs in 0..MAX_TIME)
        if (valid.isEmpty() && screenMs == null) return
        update(day) { it.copy(screen = screenMs, apps = valid) }
    }

    @Synchronized fun addApp(day: LocalDate, id: String, name: String, ms: Long) {
        if (!monitoring || !validLabel(id) || ms !in 1..MAX_TIME) return
        update(day) {
            it.copy(screen = ((it.screen ?: 0) + ms).coerceAtMost(MAX_TIME),
                apps = it.apps.add(id, name.takeIf(::validLabel) ?: id, ms))
        }
    }

    @Synchronized fun addSite(day: LocalDate, host: String, ms: Long) {
        if (!sitesEnabled || !validSiteHost(host) || ms !in 1..MAX_TIME) return
        update(day) { it.copy(sites = it.sites.add(host, host, ms)) }
    }

    @Synchronized fun reports(date: LocalDate): List<ScreenDay> {
        prune()
        fun Totals.report(id: String, name: String, local: Boolean) = ScreenDay(
            id, name, day, screen, apps, sites,
            apps.filter { isMarked(it.id, false) }.sumOf { it.ms },
            sites.filter { isMarked(it.id, true) }.sumOf { it.ms }, updated, local)
        val self = local(date).report("local", "This device", true)
        if (!sharing || date !in today().minusDays(6)..today().plusDays(2)) return listOf(self)
        val others = files().filter { it.name.startsWith("peer.") }.mapNotNull { file ->
            runCatching {
                val id = file.name.removePrefix("peer.")
                if (!validPin(id) || approvals?.contains(id) == false) return@mapNotNull null
                require(file.length() in 1L..(MAX_REPORT + 256).toLong())
                DataInputStream(file.inputStream().buffered()).use { input ->
                    val name = input.readUTF().also { require(validLabel(it)) }
                    decodeReport(input.readBytes()).firstOrNull { it.day == date }
                        ?.report(id, "$name · ${id.take(6)}", false)
                }
            }.getOrNull()
        }
        return listOf(self) + others.sortedBy { it.deviceName }
    }

    /** Only this device's aggregates, without marks, settings or browser credentials. */
    @Synchronized internal fun outgoing(): ByteArray? {
        if (!sharing) return null
        prune()
        val now = today()
        cached?.let { if (it.first == now) return it.second }
        // An unavailable activity file must not interrupt shared timer traffic.
        val days = (0L..6L).mapNotNull { offset ->
            runCatching { local(now.minusDays(offset)) }.getOrNull()?.takeIf { it.updated > 0 }
        }
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { output ->
            output.writeByte(days.size)
            days.forEach {
                val bytes = it.encode()
                output.writeInt(bytes.size)
                output.write(bytes)
            }
        }
        return buffer.toByteArray().also { cached = now to it }
    }

    @Synchronized internal fun receive(id: String, name: String, bytes: ByteArray, consent: Long = consentRevision) {
        if (!sharing || consent != consentRevision || approvals?.contains(id) == false) return
        require(validPin(id) && name.length <= 32 && validLabel(name))
        decodeReport(bytes, today())
        folder.mkdirs()
        folder.resolve("peer.$id").atomicPrivateWrite {
            DataOutputStream(it).apply { writeUTF(name); write(bytes) }
        }
    }

    @Synchronized internal fun forget(id: String) {
        if (validPin(id)) Files.deleteIfExists(folder.resolve("peer.$id").toPath())
    }

    @Synchronized internal fun forgetAllPeers() {
        files().filter { it.name.startsWith("peer.") }.forEach { Files.deleteIfExists(it.toPath()) }
    }
}
