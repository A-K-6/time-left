package dev.calendarquiet.desktop

import dev.calendarquiet.core.Countdown
import dev.calendarquiet.core.EventReminders
import dev.calendarquiet.core.FocusProgress
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.time.ZoneId
import java.util.Properties

// All desktop snapshots replace a private file on the same filesystem.
// Flush the contents before rename. A failed write never replaces the old file.
internal fun writePrivate(path: Path, write: (OutputStream) -> Unit) {
    val permissions = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
    val tmp = Files.createTempFile(path.parent, ".time-left-", ".tmp", permissions)
    try {
        FileChannel.open(tmp, WRITE).use { channel ->
            val output = Channels.newOutputStream(channel).buffered()
            write(output)
            output.flush()
            channel.force(true)
        }
        Files.move(tmp, path, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally { Files.deleteIfExists(tmp) }
}

internal fun savePrivate(path: Path, json: String) = writePrivate(path) { it.write(json.toByteArray()) }

internal class StateStore(val directory: Path) {
    private val file = directory.resolve("timer.properties")

    fun load(): DesktopState {
        if (Files.notExists(file)) return DesktopState()
        val values = Properties()
        Files.newInputStream(file).use { values.load(it) }
        fun read(key: String) = values.getProperty(key)
        // A missing preference can predate the feature. A damaged value cannot
        // safely be rewritten with a default, particularly a completion flag.
        fun number(key: String, default: Int, range: IntRange): Int {
            val saved = read(key) ?: return default
            return saved.toIntOrNull()?.takeIf { it in range } ?: throw IOException("Invalid $key")
        }
        fun flag(key: String, default: Boolean): Boolean {
            val saved = read(key) ?: return default
            return saved.toBooleanStrictOrNull() ?: throw IOException("Invalid $key")
        }
        val timer = read("kind")?.let {
            Countdown(read("id"), TimerKind.valueOf(it), read("title"),
                read("startedAt").toLong(), read("endsAt").toLong(), pausedRemaining = read("paused")?.toLong(),
                plannedBreakMinutes = read("plannedBreak")?.toInt())
        }
        val completed = flag("completed", false)
        if ((timer != null && read("completed") == null) ||
            (timer == null && (completed || read("id") != null || read("endsAt") != null)))
            throw IOException("Incomplete timer")
        val replica = read("replica")?.let {
            dev.calendarquiet.core.Replica.restore(it) ?: throw IOException("Unreadable sync history")
        }
        val history = read("history").orEmpty().split(',').filter { it.isNotEmpty() }.map { it.toLong() }
        val progress = (read("dailyGoal")?.toInt() ?: replica?.dailyGoal)?.let { goal ->
            val imported = FocusProgress.importHistory(history, System.currentTimeMillis(), ZoneId.systemDefault())
            val days = values.stringPropertyNames().filter { it.startsWith("day.") }.associate {
                java.time.LocalDate.parse(it.removePrefix("day.")) to read(it).toInt()
            }
            FocusProgress(read("trackedFrom")?.let(java.time.LocalDate::parse) ?: imported.trackedFrom,
                days.ifEmpty { imported.days }, goal)
        }
        val timers = TimerState(
            replica = replica,
            mirrored = replica != null && flag("mirrored", false),
            longBreakMinutes = number("longBreak", 15, 1..180),
            longBreakEvery = number("every", 4, 1..12),
            active = timer.takeUnless { completed },
            completed = timer.takeIf { completed },
            focusFinishedAt = history,
            progress = progress,
            focusesInCycle = number("cycle", 0, 0..12),
            focusMinutes = number("focus", 25, 1..180),
            breakMinutes = number("break", 5, 1..180),
        )
        val lead = number("eventLead", EventReminders.DEFAULT_LEAD_MINUTES, 0..30)
        if (lead !in EventReminders.leadOptions) throw IOException("Invalid eventLead")
        val receipts = values.stringPropertyNames().filter { it.startsWith("receipt.event:") }.associate {
            it.removePrefix("receipt.") to read(it).toLong()
        }
        return DesktopState(timers, sound = flag("sound", true), calendarPath = read("calendar"),
            dark = flag("dark", false),
            eventReminders = ReminderSettings(flag("eventReminders", false), lead, flag("eventSound", true)),
            reminderReceipts = receipts,
            panelMode = read("panelMode")?.let(PanelMode::valueOf) ?: PanelMode.TIMERS)
    }

    fun save(state: DesktopState) {
        val timers = state.timers
        val values = Properties().apply {
            timers.replica?.let { setProperty("replica", it.encode()) }
            setProperty("mirrored", timers.mirrored.toString())
            setProperty("longBreak", timers.longBreakMinutes.toString())
            setProperty("every", timers.longBreakEvery.toString())
            setProperty("focus", timers.focusMinutes.toString())
            setProperty("break", timers.breakMinutes.toString())
            setProperty("sound", state.sound.toString())
            setProperty("eventReminders", state.eventReminders.enabled.toString())
            setProperty("eventLead", state.eventReminders.leadMinutes.toString())
            setProperty("eventSound", state.eventReminders.sound.toString())
            state.reminderReceipts.forEach { (key, start) -> setProperty("receipt.$key", start.toString()) }
            setProperty("dark", state.dark.toString())
            setProperty("panelMode", state.panelMode.name)
            setProperty("history", timers.focusFinishedAt.joinToString(","))
            timers.progress?.let {
                setProperty("dailyGoal", it.dailyGoal.toString())
                setProperty("trackedFrom", it.trackedFrom.toString())
                it.days.forEach { (day, count) -> setProperty("day.$day", count.toString()) }
            }
            setProperty("cycle", timers.focusesInCycle.toString())
            state.calendarPath?.let { setProperty("calendar", it) }
            state.pausedMillis?.let { setProperty("paused", it.toString()) }
            (timers.active ?: timers.completed)?.let {
                setProperty("id", it.id)
                setProperty("kind", it.kind.name)
                setProperty("title", it.title)
                setProperty("startedAt", it.startedAt.toString())
                setProperty("endsAt", it.endsAt.toString())
                it.plannedBreakMinutes?.let { minutes -> setProperty("plannedBreak", minutes.toString()) }
                setProperty("completed", (timers.completed != null).toString())
            }
        }
        writePrivate(file) { values.store(it, "Time Left") }
    }
}
