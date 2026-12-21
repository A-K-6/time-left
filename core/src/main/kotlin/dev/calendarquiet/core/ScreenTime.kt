package dev.calendarquiet.core

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Properties
import java.util.UUID

/** Format the final total, never round individual visits before adding them. */
fun formatUsage(ms: Long?): String {
    if (ms == null) return "—"
    if (ms == 0L) return "0 s"
    if (ms < 1000) return "<1 s"
    return listOfNotNull(
        (ms / HOUR).takeIf { it > 0 }?.let { "$it h" },
        (ms / MINUTE % 60).takeIf { it > 0 }?.let { "$it min" },
        (ms / 1000 % 60).takeIf { it > 0 }?.let { "$it s" },
    ).joinToString(" ")
}

/** An identifier is a package, an application ID or a host. Never a URL or a window title. */
data class UsageItem(val id: String, val name: String, val ms: Long) {
    override fun toString() = "UsageItem(ms=$ms)"
}

/** Bounds of an Android history query, never of an individual visit. Local settings only. */
data class AppCoverage(val date: LocalDate, val start: Long, val end: Long) {
    init { require(start < end) }

    // At either end of the date line two days of elapsed time can span
    // four date changes. A return trip may still reach that first date.
    fun recent(today: LocalDate) = date in today.minusDays(4)..today
}

data class AppDay(val date: LocalDate, val screen: Long?, val apps: List<UsageItem>)

data class ScreenDay @JvmOverloads constructor(
    val deviceId: String, val deviceName: String, val date: LocalDate,
    val screenMs: Long?, val apps: List<UsageItem>, val sites: List<UsageItem>,
    val distractingMs: Long, val distractingSiteMs: Long, val updatedAt: Long, val local: Boolean,
    val unreadable: Boolean = false, val availableDates: List<LocalDate> = emptyList(),
) {
    override fun toString() = "ScreenDay(date=$date, local=$local, apps=${apps.size}, sites=${sites.size})"
}

private const val MAX_ITEMS = 512
private const val MAX_TIME = 26 * HOUR // Includes an autumn clock change.
private const val MAX_DAY = 1024 * 1024
internal const val MAX_REPORT = 7 * MAX_DAY + 64
// A wire report starts with a count from 0 to 7. Only the local peer file can
// prefix that count with a date allowance for a sender behind local midnight.
private const val PEER_DATE_OFFSET = 255
private val interruptedWrite = Regex("nearby[0-9]+\\.tmp")
private val browserDay = Regex("browser\\.\\d{4}-\\d{2}-\\d{2}")
private val timedDay = Regex("timed\\.\\d{4}-\\d{2}-\\d{2}")
private fun Properties.movingDates(): List<LocalDate> = getProperty("appMove")
    ?.split(' ')?.map(LocalDate::parse).orEmpty()
private val siteCode = Regex("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")

private data class Totals(
    val day: LocalDate, val updated: Long = 0, val screen: Long? = null,
    val apps: List<UsageItem> = emptyList(), val sites: List<UsageItem> = emptyList(),
    val receipts: List<String> = emptyList(),
) {
    // Receipts hold a random ID and, only at midnight, the amount already saved.
    // They contain no host or event time. Save them atomically
    // with local totals and keep the original version 1 format for all linked devices.
    fun encode(local: Boolean = false): ByteArray {
        val includeReceipts = local && receipts.isNotEmpty()
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(if (includeReceipts) 2 else 1)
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
            if (includeReceipts) {
                out.writeShort(receipts.size)
                receipts.forEach(out::writeUTF)
            }
        }
        return bytes.toByteArray().also { require(it.size <= MAX_DAY) }
    }
}

private fun validLabel(value: String) = value.isNotBlank() && value.length <= 255 &&
    value.none { it.isISOControl() || it == '<' || it == '>' || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }

private fun decodeDay(bytes: ByteArray, local: Boolean = false): Totals = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
    val version = input.readUnsignedByte()
    require(bytes.size <= MAX_DAY && (version == 1 || local && version == 2))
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
    val apps = rows(false)
    val sites = rows(true)
    val receipts = if (version == 1) emptyList() else List(input.readUnsignedShort().also {
        require(it <= SiteBridge.RECEIPTS)
    }) { input.readUTF().also { require(SiteBridge.validReceipt(it)) } }
    require(input.available() == 0)
    Totals(day, updated, screen, apps, sites, receipts)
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

private fun List<UsageItem>.normalized() = filter { it.ms in 1..MAX_TIME && validLabel(it.id) }
    .map { if (validLabel(it.name)) it else it.copy(name = it.id) }.distinctBy { it.id }.ranked()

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
            // A partial date list could expose old and new copies of one visit.
            movingDates()
        }
    }
    private var controls = loaded.getOrDefault(Properties())
    private var loadFailed = loaded.isFailure
    private var pruned: LocalDate? = null
    private var cached: Pair<LocalDate, ByteArray>? = null
    private var bridge: SiteBridge? = null
    private var approvals: Map<String, String>? = null
    private val withdrawn = mutableSetOf<String>()
    @Volatile internal var consentRevision = 0L
        private set

    // A revoked cache is never displayed, even after a crash between committing
    // the trust file and deleting the report. Avoid acquiring the Nearby lock here.
    @Synchronized internal fun trustOnly(peers: Map<String, Device>, removeUnknown: Boolean = true) {
        approvals = peers.mapValues { it.value.name }
        if (!removeUnknown) return
        files().filter { it.name.startsWith("peer.") && it.name.removePrefix("peer.") !in peers }
            .forEach { file -> runCatching { forget(file.name.removePrefix("peer.")) } }
    }

    @get:Synchronized val monitoring get() = controls.getProperty("monitoring").toBoolean()
    @get:Synchronized val windowState get() = controls.getProperty("windowState").toBoolean()
    @get:Synchronized val browserProfile: String? get() = controls.getProperty("browserProfile")
    @get:Synchronized val browserCheckedAt get() = controls.getProperty("browserCheckedAt")?.toLongOrNull()
    // Recent Android imports can have gaps. These bounds never enter a report.
    @get:Synchronized val appDayBoundary: OffsetDateTime? get() =
        controls.getProperty("appDayBoundary")?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
    @get:Synchronized val appCoverage: List<AppCoverage> get() = controls.getProperty("appCoverage")
        ?.split(' ')?.mapNotNull { item ->
            runCatching {
                val (day, start, end) = item.split(',')
                AppCoverage(LocalDate.parse(day), start.toLong(), end.toLong())
            }.getOrNull()
        }.orEmpty()
    private val appMove get() = controls.movingDates()
    @get:Synchronized val settingsAvailable get() = !loadFailed
    @get:Synchronized val sharing get() = controls.getProperty("sharing").toBoolean()
    @get:Synchronized val siteToken get() = controls.getProperty("siteToken")?.takeIf(siteCode::matches).orEmpty()
    @get:Synchronized val sitesEnabled get() = siteToken.isNotEmpty()
    @get:Synchronized val sitesListening get() = bridge?.listening == true
    // A queued observation must not survive stop, deletion or a later opt-in.
    @get:Synchronized val siteTimingSession: String? get() =
        controls.getProperty("siteTiming")?.takeIf { siteCode.matches(it) && !sitesEnabled && browserProfile == null }
    @get:Synchronized var siteTimingStopPending = false
        private set

    init {
        runCatching { finishAppMove() }
        if (folder.exists()) prune()
        if (sitesEnabled) runCatching { listen() }
    }

    private fun listen() {
        val token = siteToken
        // The largest civil-date shift across the date line is two days.
        val now = today()
        val saved = (-2L..2L).flatMap { offset ->
            runCatching { local(now.plusDays(offset)).receipts }.getOrDefault(emptyList())
        }
        bridge = SiteBridge(token, saved = saved) { day, host, ms, receipt ->
            synchronized(this) {
                if (siteToken != token || !sitesListening) throw IOException("Site recording stopped")
                update(day) {
                    if (receipt in it.receipts) it else it.copy(
                        sites = it.sites.add(host, host, ms),
                        receipts = (it.receipts + receipt).takeLast(SiteBridge.RECEIPTS)
                    )
                }
            }
        }
    }

    private fun change(key: String, value: String?) = editSettings {
        if (value == null) remove(key) else setProperty(key, value)
    }

    private fun editSettings(edit: Properties.() -> Unit) {
        if (loadFailed) throw IOException("Screen time settings unavailable")
        val next = Properties().apply { putAll(controls) }.apply(edit)
        folder.mkdirs()
        settings.atomicPrivateWrite { next.store(it, null) }
        controls = next
        siteTimingStopPending = false
    }

    @Synchronized fun enableMonitoring(enabled: Boolean) = change("monitoring", enabled.toString())

    // Older Wayland installs opted in to a Shell extension only.
    @Synchronized fun enableWindowState(enabled: Boolean, useExtension: Boolean = false) = editSettings {
        setProperty("monitoring", enabled.toString())
        setProperty("windowState", (enabled && !useExtension).toString())
    }

    /** A local selection, never a path supplied to a reader or sent to a linked device. */
    @Synchronized fun chooseBrowser(profile: String?) {
        if (profile == browserProfile) return
        require(profile == null || (!sitesEnabled && siteTimingSession == null &&
            validLabel(profile) && '/' !in profile && '\\' !in profile))
        fun select() = editSettings {
            if (profile == null) remove("browserProfile") else setProperty("browserProfile", profile)
            remove("browserCheckedAt")
        }
        // Stop reads before attempting cleanup. On a switch, do not expose an
        // earlier profile's cache if any of the deletes failed.
        if (profile == null) select()
        deleteFiles { browserDay.matches(it.name) }
        if (profile != null) select()
    }

    @Synchronized fun pruneBrowserDays() {
        if (browserProfile != null) prune()
    }

    /** Replace a complete snapshot. A failed or busy read must never call this method. */
    @Synchronized fun saveBrowserDays(profile: String, days: Map<LocalDate, List<UsageItem>>) {
        if (browserProfile != profile) return
        prune()
        val now = today()
        val checked = System.currentTimeMillis()
        val snapshots = days.mapValues { (date, rows) ->
            require(date in now.minusDays(29)..now && rows.all { validSiteHost(it.id) && it.ms in 1..MAX_TIME })
            require(rows.distinctBy { it.id }.size == rows.size)
            Totals(date, checked, sites = rows.ranked()).encode()
        }
        for (offset in 0L..29L) {
            val date = now.minusDays(offset)
            val file = folder.resolve("browser.$date")
            val snapshot = snapshots[date]
            if (snapshot == null) Files.deleteIfExists(file.toPath())
            else file.atomicPrivateWrite { it.write(snapshot) }
        }
        change("browserCheckedAt", checked.toString())
    }

    @Synchronized fun rememberAppBoundary(start: OffsetDateTime, coverage: List<AppCoverage>) {
        if (monitoring) commitAppHistory(start, coverage, emptyList())
    }

    private fun commitAppHistory(start: OffsetDateTime, coverage: List<AppCoverage>, moved: List<LocalDate>) {
        val today = start.toLocalDate()
        val recent = coverage.filter { it.recent(today) }
            .sortedBy { it.start }.joinToString(" ") { "${it.date},${it.start},${it.end}" }
        if (moved.isNotEmpty() || start != appDayBoundary || recent != controls.getProperty("appCoverage")) editSettings {
            setProperty("appDayBoundary", start.toString())
            setProperty("appCoverage", recent)
            if (moved.isNotEmpty()) setProperty("appMove", moved.joinToString(" "))
        }
    }

    @Synchronized fun enableSharing(enabled: Boolean) {
        if (enabled == sharing) return
        if (enabled) forgetAllPeers()
        change("sharing", enabled.toString())
        consentRevision++
        cached = null
        if (!enabled) forgetAllPeers()
    }

    @Synchronized fun enableSites(enabled: Boolean) {
        require(!enabled || (browserProfile == null && siteTimingSession == null))
        if (!enabled) {
            change("siteToken", null)
            close()
        } else {
            if (!sitesEnabled) change("siteToken", UUID.randomUUID().toString())
            if (!sitesListening) listen()
        }
    }

    @Synchronized fun enableSiteTiming(enabled: Boolean) {
        require(!enabled || (!sitesEnabled && browserProfile == null))
        if (enabled && siteTimingSession == null) change("siteTiming", UUID.randomUUID().toString())
        if (!enabled) {
            revokeSiteTiming()
            if (siteTimingStopPending) change("siteTiming", null)
        }
    }

    // Withdraw permission in memory first, even if the device cannot persist the change.
    // Any later successful controls write completes the removal. Leave Stop available for retry.
    private fun revokeSiteTiming() {
        if (controls.remove("siteTiming") != null) siteTimingStopPending = true
    }

    @Synchronized fun clearTimedSites() {
        enableSiteTiming(false)
        deleteFiles { timedDay.matches(it.name) }
    }

    @Synchronized fun hasTimedSites() = files().any { timedDay.matches(it.name) }

    @Synchronized override fun close() {
        val previous = bridge
        bridge = null
        previous?.close()
    }

    @Synchronized fun clear() {
        // Disable all collectors before deleting data, including queued samples.
        revokeSiteTiming()
        Files.deleteIfExists(settings.toPath())
        controls = Properties()
        siteTimingStopPending = false
        consentRevision++
        loadFailed = false
        close()
        cached = null
        deleteReports(includeLocal = true)
    }

    private fun deleteReports(includeLocal: Boolean) {
        deleteFiles { includeLocal || !(it.name.startsWith("day.") || browserDay.matches(it.name) || timedDay.matches(it.name)) }
        withdrawn.clear()
    }

    private fun deleteFiles(matches: (File) -> Boolean) {
        var failure: IOException? = null
        for (file in files(required = true)) {
            if (!matches(file)) continue
            try {
                Files.deleteIfExists(file.toPath())
            } catch (e: IOException) {
                // Still remove every other report. Leave the failure visible so the user can retry.
                if (failure == null) failure = e
            }
        }
        failure?.let { throw it }
    }

    @Synchronized fun mark(id: String, site: Boolean, distracting: Boolean) {
        require(if (site) validSiteHost(id) else validLabel(id))
        change((if (site) "site." else "app.") + id, "true".takeIf { distracting })
    }

    @Synchronized fun isMarked(id: String, site: Boolean): Boolean =
        controls.containsKey((if (site) "site." else "app.") + id)

    private fun files(required: Boolean = false): Array<File> {
        val owned = folder.listFiles { file ->
            file.name.startsWith("day.") || file.name.startsWith("peer.") ||
                browserDay.matches(file.name) || timedDay.matches(file.name) || interruptedWrite.matches(file.name)
        }
        if (required && owned == null && !Files.notExists(folder.toPath()))
            throw IOException("Screen time directory unavailable")
        return owned ?: emptyArray()
    }

    private fun prune() {
        val now = today()
        if (now == pruned) return
        val oldest = now.minusDays(29)
        if (appDayBoundary?.toLocalDate()?.isBefore(oldest) == true) runCatching {
            editSettings {
                remove("appDayBoundary")
                remove("appCoverage")
            }
        }
        files().forEach { file ->
            if (timedDay.matches(file.name)) {
                if (file.name < "timed.$oldest") file.delete()
            } else if (browserDay.matches(file.name)) {
                if (file.name < "browser.$oldest" || (!loadFailed && browserProfile == null)) file.delete()
            } else if (file.name.startsWith("day.")) {
                val name = file.name.removePrefix("day.")
                val date = runCatching { LocalDate.parse(name.removeSuffix(".next")) }.getOrNull()
                val abandoned = name.endsWith(".next") && !loadFailed && date !in appMove
                if (date != null && (date < oldest || abandoned)) file.delete()
            } else if (interruptedWrite.matches(file.name) || (!loadFailed && !sharing) ||
                file.lastModified() < System.currentTimeMillis() - 7 * 24 * HOUR) file.delete()
        }
        pruned = now
    }

    private fun dayFile(day: LocalDate): File {
        if (loadFailed || day in appMove) {
            val staged = folder.resolve("day.$day.next")
            if (!Files.notExists(staged.toPath())) {
                if (loadFailed) throw IOException("Uncertain screen time correction")
                return staged
            }
        }
        return folder.resolve("day.$day")
    }

    private fun local(day: LocalDate) = readDay(day, dayFile(day), local = true)

    private fun readDay(day: LocalDate, file: File, local: Boolean = false): Totals {
        if (Files.notExists(file.toPath())) return Totals(day)
        require(file.length() in 1..MAX_DAY.toLong())
        return decodeDay(file.readBytes(), local).also { require(it.day == day) }
    }

    private fun update(day: LocalDate, edit: (Totals) -> Totals) {
        prune()
        if (day !in today().minusDays(29)..today()) return
        val before = local(day)
        val next = edit(before)
        if (before == next) return
        saveDay(next)
    }

    private fun saveDay(next: Totals) {
        val bytes = next.copy(updated = System.currentTimeMillis()).encode(local = true)
        folder.mkdirs()
        dayFile(next.day).atomicPrivateWrite { it.write(bytes) }
        cached = null
    }

    /** Stage all changed dates first. The atomic settings write makes them visible together. */
    @Synchronized fun correctAppDays(start: OffsetDateTime, coverage: List<AppCoverage>, days: List<AppDay>) {
        if (!monitoring) return
        finishAppMove()
        val staged = mutableListOf<LocalDate>()
        try {
            for ((day, screen, apps) in days) {
                require(day in start.toLocalDate().minusDays(4)..start.toLocalDate().plusDays(2))
                require(screen == null || screen in 0..MAX_TIME)
                require(apps.all { it.ms in 1..MAX_TIME })
                val saved = local(day)
                val next = saved.copy(screen = screen, apps = apps.normalized())
                // Refuse to retire a source if the destination cannot hold all of its rows.
                require(next.apps.size == apps.size)
                if (next == saved) continue
                // A zero update time omits a retired app-only day from outgoing reports.
                val empty = screen == null && next.apps.isEmpty() && next.sites.isEmpty() && next.receipts.isEmpty()
                val bytes = next.copy(updated = if (empty) 0 else System.currentTimeMillis()).encode(local = true)
                folder.resolve("day.$day.next").atomicPrivateWrite { it.write(bytes) }
                staged.add(day)
            }
            commitAppHistory(start, coverage, staged)
        } catch (e: Exception) {
            staged.forEach { folder.resolve("day.$it.next").delete() }
            throw e
        }
        cached = null
        // A crash or failed rename leaves dayFile() reading the committed staged copy.
        runCatching { finishAppMove() }
    }

    private fun finishAppMove() {
        val dates = appMove
        if (dates.isEmpty()) return
        for (day in dates) {
            val staged = folder.resolve("day.$day.next").toPath()
            if (!Files.notExists(staged))
                Files.move(staged, folder.resolve("day.$day").toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        }
        change("appMove", null)
    }

    /** Android provides a snapshot for the day, never a delta. */
    @Synchronized fun replaceApps(day: LocalDate, screenMs: Long?, apps: List<UsageItem>) {
        if (!monitoring) return
        val valid = apps.normalized()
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

    /** Live browser samples never go through dayFile(), even when sharing is already on. */
    @Synchronized fun addTimedSite(session: String, day: LocalDate, host: String, ms: Long) {
        if (session != siteTimingSession || !validSiteHost(host) || ms !in 1..15_000L) return
        prune()
        val now = today()
        if (day !in now.minusDays(1)..now) return
        val file = folder.resolve("timed.$day")
        val sites = readDay(day, file).sites.add(host, host, ms)
        val bytes = Totals(day, System.currentTimeMillis(), sites = sites).encode()
        file.atomicPrivateWrite { it.write(bytes) }
    }

    /** Read this local source separately so it cannot hide app data or overwrite companion visits. */
    @Synchronized fun timedSites(date: LocalDate): ScreenDay {
        prune()
        val saved = runCatching {
            if (date < today().minusDays(29)) Totals(date) else readDay(date, folder.resolve("timed.$date"))
        }
        return saved.getOrDefault(Totals(date)).report("local", "This device", true)
            .copy(unreadable = saved.isFailure)
    }

    /** Android preview uses the same labels, ranking, limits and local marks as a saved day. */
    @Synchronized fun preview(day: ScreenDay, screenMs: Long?, apps: List<UsageItem>): ScreenDay {
        require(day.local)
        val rows = apps.normalized()
        return day.copy(screenMs = screenMs, apps = rows,
            distractingMs = rows.filter { isMarked(it.id, false) }.sumOf { it.ms })
    }

    fun reports(date: LocalDate) = review(date).filter { it.local || date in it.availableDates }

    private fun Totals.report(id: String, name: String, local: Boolean) = ScreenDay(
        id, name, day, screen, apps, sites,
        apps.filter { isMarked(it.id, false) }.sumOf { it.ms },
        sites.filter { isMarked(it.id, true) }.sumOf { it.ms }, updated, local)

    /** A local import does not need to open and decode linked devices' histories. */
    @Synchronized fun localDay(date: LocalDate): ScreenDay {
        prune()
        val saved = runCatching {
            if (date < today().minusDays(29)) return@runCatching Totals(date)
            val recorded = local(date)
            // Browser history stays out of saved extension totals and outgoing reports.
            if (browserProfile == null) return@runCatching recorded
            recorded.copy(sites = readDay(date, folder.resolve("browser.$date")).sites)
        }
        return saved.getOrDefault(Totals(date)).report("local", "This device", true)
            .copy(unreadable = saved.isFailure)
    }

    /** Include a device even when the chosen date is missing. Keep its own civil dates for navigation. */
    @Synchronized fun review(date: LocalDate): List<ScreenDay> {
        val self = localDay(date)
        if (!sharing) return listOf(self)
        val now = today()
        val others = files().filter { it.name.startsWith("peer.") }.mapNotNull { file ->
            val id = file.name.removePrefix("peer.")
            if (!validPin(id) || id in withdrawn || approvals?.containsKey(id) == false) return@mapNotNull null
            val approvedName = approvals?.get(id)?.takeIf(::validLabel)
            runCatching {
                require(file.length() in 1L..(MAX_REPORT + 256).toLong())
                DataInputStream(file.inputStream().buffered()).use { input ->
                    val storedName = input.readUTF().also { require(validLabel(it)) }
                    val name = approvedName ?: storedName
                    input.mark(1)
                    val lag = if (input.readUnsignedByte() == PEER_DATE_OFFSET)
                        input.readUnsignedByte().also { require(it in 1..2) }
                    else { input.reset(); 0 }
                    val range = now.minusDays(6L + lag)..now.plusDays(2)
                    val days = decodeReport(input.readBytes()).filter { it.day in range }
                    val totals = days.firstOrNull { it.day == date } ?: Totals(date)
                    totals.report(id, "$name · ${id.take(6)}", false)
                        .copy(availableDates = days.map { it.day }.sortedDescending())
                }
            }.getOrElse {
                // Never use a damaged file to identify a device or supply partial totals.
                approvedName?.let { name ->
                    Totals(date).report(id, "$name · ${id.take(6)}", false).copy(unreadable = true)
                }
            }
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
        var complete = true
        val days = (0L..6L).mapNotNull { offset ->
            runCatching { local(now.minusDays(offset)) }.onFailure { complete = false }
                .getOrNull()?.takeIf { it.updated > 0 }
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
        return buffer.toByteArray().also { if (complete) cached = now to it }
    }

    @Synchronized internal fun receive(id: String, name: String, bytes: ByteArray, consent: Long = consentRevision) {
        if (!sharing || consent != consentRevision || approvals?.containsKey(id) == false) return
        require(validPin(id) && name.length <= 32 && validLabel(name))
        val now = today()
        val days = decodeReport(bytes, now)
        // Keep all seven dates at receipt even across the date line. Freeze the
        // allowance at receipt so a disconnected snapshot ages out normally.
        val oldest = days.minOfOrNull { it.day } ?: now
        val lag = (now.minusDays(6).toEpochDay() - oldest.toEpochDay()).coerceAtLeast(0).toInt()
        folder.mkdirs()
        folder.resolve("peer.$id").atomicPrivateWrite {
            DataOutputStream(it).apply {
                writeUTF(name)
                if (lag > 0) {
                    writeByte(PEER_DATE_OFFSET)
                    writeByte(lag)
                }
                write(bytes)
            }
        }
        withdrawn.remove(id)
    }

    @Synchronized internal fun forget(id: String) {
        if (!validPin(id)) return
        // A transient filesystem error must not keep the withdrawn copy on screen.
        withdrawn.add(id)
        Files.deleteIfExists(folder.resolve("peer.$id").toPath())
        withdrawn.remove(id)
    }

    @Synchronized internal fun forgetAllPeers() = deleteReports(includeLocal = false)
}
