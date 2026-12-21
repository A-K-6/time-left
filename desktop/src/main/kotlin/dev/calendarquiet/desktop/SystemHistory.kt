package dev.calendarquiet.desktop

import com.google.gson.Gson
import com.google.gson.JsonParser
import dev.calendarquiet.core.UsageHistory
import dev.calendarquiet.core.UsageItem
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDate
import java.time.ZoneId

/** Only a day review may initiate a read. No report store or sync service belongs here. */
internal class SystemHistory(
    val macVersion: Int? = if (mac) System.getProperty("os.version").substringBefore('.').toIntOrNull() ?: 13 else null,
    val read: (LocalDate) -> List<UsageItem> = { systemUsage(it, macVersion != null) },
    val openScreenTime: () -> Unit = {
        val pane = if (macVersion == 12) "com.apple.preference.screentime" else "com.apple.Screen-Time-Settings.extension"
        localOutput(listOf("/usr/bin/open", "x-apple.systempreferences:$pane"), "", 5)
    },
)

internal enum class HistoryIssue { MISSING, ACCESS, BUSY, FORMAT, FAILED }
internal class HistoryFailure(val issue: HistoryIssue, val checkClosedWal: Boolean = false) : IOException()

internal fun historyIssue(error: Throwable?): HistoryIssue = when (error) {
    is HistoryFailure -> error.issue
    is NoSuchFileException -> HistoryIssue.MISSING
    is AccessDeniedException, is SecurityException -> HistoryIssue.ACCESS
    else -> HistoryIssue.FAILED
}

private fun sourceSize(path: Path): Long = try {
    val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    if (!attributes.isRegularFile) throw HistoryFailure(HistoryIssue.FORMAT)
    // isReadable can succeed even when a macOS privacy check denies an actual open.
    Files.newByteChannel(path, NOFOLLOW_LINKS).use { it.size() }
} catch (_: NoSuchFileException) {
    throw HistoryFailure(HistoryIssue.MISSING)
} catch (_: FileSystemException) {
    throw HistoryFailure(HistoryIssue.ACCESS)
}

internal fun gnomeUsage(json: String, from: Long, until: Long): Long? {
    val history = UsageHistory(from, until)
    var last = 0L
    var previous: Int? = null
    var idleThroughout = false
    for (element in JsonParser.parseString(json).asJsonArray) {
        val row = element.asJsonObject
        val time = Math.multiplyExact(row["wallTimeSecs"].asLong, 1000L)
        val state = row["newState"].asInt
        require(time >= last && state in 0..1 && row["oldState"].asInt == 1 - state)
        // A later activation from idle proves the prior session ended, but
        // its end is missing. Keep only the visits with trustworthy bounds.
        if (previous == 1 && state == 1 && time > last) history.discardOpen()
        if (previous == 0 && state == 1 && last <= from && time >= until && from < until) idleThroughout = true
        previous = state
        last = time
        history.transition("session", minOf(time, until), state == 1)
    }
    return history.totals()["session"] ?: 0L.takeIf { idleThroughout }
}

internal fun appleSeconds(epochMs: Long) = epochMs / 1000.0 - 978307200L

private fun systemUsage(day: LocalDate, apple: Boolean): List<UsageItem> {
    val zone = ZoneId.systemDefault()
    val start = day.midnight(zone)
    val end = minOf(day.plusDays(1).midnight(zone), System.currentTimeMillis())
    if (start >= end) return emptyList()
    val home = Path.of(System.getProperty("user.home"))
    if (apple) {
        val db = home.resolve("Library/Application Support/Knowledge/knowledgeC.db")
        return macUsage(db, start, end)
    }
    val base = System.getenv("XDG_DATA_HOME")?.let { Path.of(it) }?.takeIf { it.isAbsolute }
        ?: home.resolve(".local/share")
    val file = base.resolve("gnome-shell/session-active-history.json")
    if (sourceSize(file) >= 16 * 1024 * 1024) throw HistoryFailure(HistoryIssue.FORMAT)
    val duration = gnomeUsage(Files.readString(file), start, end) ?: return emptyList()
    return listOf(UsageItem("session", "GNOME active time", duration))
}

private val macQuery by lazy {
    requireNotNull(SystemHistory::class.java.getResourceAsStream("/mac-usage.sql")).bufferedReader().use { it.readText() }
}

internal fun macReadFailure(message: String): HistoryFailure {
    // SQLite's CLI exits with 1 for unrelated failures. Its diagnostics may contain private paths.
    val issue = when {
        "database is locked" in message || "database table is locked" in message ||
            "database is busy" in message -> HistoryIssue.BUSY
        "no such table" in message || "no such column" in message || "not a database" in message ||
            "database disk image is malformed" in message -> HistoryIssue.FORMAT
        "unable to open database" in message || "authorization denied" in message || "readonly database" in message ||
            "permission denied" in message || "operation not permitted" in message -> HistoryIssue.ACCESS
        else -> HistoryIssue.FAILED
    }
    return HistoryFailure(issue, issue == HistoryIssue.ACCESS &&
        ("unable to open database file" in message || "attempt to write a readonly database" in message))
}

// Apple SQLite can fail a read-only open after the last writer checkpoints and
// removes its WAL. An immutable read on a live store would omit committed visits.
// Serialize opens here: on POSIX, closing another descriptor drops our file locks.
@Synchronized
private fun readMacDatabase(db: Path, query: (String) -> String): String {
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
    if (sourceSize(db) == 0L) throw HistoryFailure(HistoryIssue.FORMAT)
    val failure = try {
        return query(db.toString())
    } catch (error: HistoryFailure) {
        if (!error.checkClosedWal) throw error
        error
    }

    return readClosedDatabase(db, failure, query)
}

// Browser stores can be held exclusively, even when no journal is visible.
// Only read a stable checkpoint. Never copy a profile or create SQLite files in it.
@Synchronized
internal fun readClosedDatabase(db: Path, macFailure: HistoryFailure? = null, query: (String) -> String): String {
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
    fun attributes() = Files.readAttributes(db, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    fun noSidecars() = listOf("-wal", "-shm", "-journal").all {
        val file = db.resolveSibling("${db.fileName}$it")
        Files.notExists(file, NOFOLLOW_LINKS) || (macFailure == null &&
            Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) == 0L)
    }
    val before = attributes()
    val format = macFailure ?: HistoryFailure(HistoryIssue.FORMAT)
    if (!before.isRegularFile || before.fileKey() == null || Files.isSymbolicLink(db.parent)) throw format
    FileChannel.open(db, NOFOLLOW_LINKS).use { channel ->
        // SQLite's SHARED range prevents a writer from removing its WAL while
        // we check. A new writer can still start, so verify again before display.
        val lock = channel.tryLock(0x40000002L, 510L, true) ?: throw HistoryFailure(HistoryIssue.BUSY)
        lock.use {
            val header = ByteBuffer.allocate(20)
            if (!noSidecars()) throw macFailure ?: HistoryFailure(HistoryIssue.BUSY)
            if (channel.read(header) != header.capacity() ||
                !header.array().copyOf(16).contentEquals("SQLite format 3\u0000".toByteArray()) ||
                (macFailure != null && header.getShort(18).toInt() != 0x0202)) throw format
            try {
                return query(db.toUri().toASCIIString() + "?mode=ro&immutable=1")
            } finally {
                // A concurrent checkpoint can also make SQLite report a transient format error.
                val after = attributes()
                if (!noSidecars() || before.fileKey() != after.fileKey() || before.size() != after.size() ||
                    before.lastModifiedTime() != after.lastModifiedTime()) throw HistoryFailure(HistoryIssue.BUSY)
            }
        }
    }
}

// Resolve only the IDs in this report. Failure to resolve a name must not hide a measured duration.
private fun applicationNames(ids: List<String>): Map<String, String> {
    val helper = System.getProperty("timeleft.calendars") ?: return emptyMap()
    val json = localOutput(listOf(helper, "--app-names"), Gson().toJson(ids), 3)
    return JsonParser.parseString(json).asJsonObject.entrySet().associate { it.key to it.value.asString }
}

internal fun macUsage(
    db: Path, start: Long, end: Long,
    sqlite: String = "/usr/bin/sqlite3",
    names: (List<String>) -> Map<String, String> = ::applicationNames,
): List<UsageItem> {
    if (end <= start) return emptyList()
    val query = macQuery.replace("\$from", appleSeconds(start).toString())
        .replace("\$until", appleSeconds(end).toString())
    // Use normal read-only locking so committed WAL records are visible. Never copy the store,
    // execute user startup commands, write a report, or put app identifiers in process arguments.
    val json = readMacDatabase(db) { source ->
        localOutput(listOf(sqlite, "-init", "/dev/null", "-batch", "-bail", "-readonly", "-json",
            "-cmd", ".timeout 1200", source),
            "PRAGMA trusted_schema=OFF; PRAGMA temp_store=MEMORY; PRAGMA query_only=ON;\n$query", 5, ::macReadFailure)
    }
    if (json.isBlank()) return emptyList()
    val records = JsonParser.parseString(json).asJsonArray.map {
        val row = it.asJsonObject
        val id = row["app"].asString
        val duration = row["ms"].asLong
        require(duration in 1..end - start)
        UsageItem(id, id, duration)
    }
    if (records.isEmpty() || Thread.currentThread().isInterrupted) return records
    val labels = runCatching { names(records.map { it.id }) }.getOrDefault(emptyMap())
    return records.map { item ->
        val name = labels[item.id]?.takeIf { value ->
            value.isNotBlank() && value.length <= 160 && value.none {
                it.isISOControl() || it in "/\\<>" || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069'
            }
        }
        if (name == null) item else item.copy(name = name)
    }
}
