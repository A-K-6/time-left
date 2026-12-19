package dev.calendarquiet.desktop

import dev.calendarquiet.core.Countdown
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Properties

internal class StateStore(val directory: Path) {
    private val file = directory.resolve("timer.properties")

    fun load(): DesktopState {
        if (Files.notExists(file)) return DesktopState()
        val values = Properties()
        Files.newInputStream(file).use { values.load(it) }
        fun read(key: String) = values.getProperty(key)
        val timer = read("kind")?.let {
            Countdown(read("id"), TimerKind.valueOf(it), read("title"),
                read("startedAt").toLong(), read("endsAt").toLong(), pausedRemaining = read("paused")?.toLong())
        }
        val completed = read("completed").toBoolean()
        val replica = dev.calendarquiet.core.Replica.restore(read("replica"))
        val timers = TimerState(
            replica = replica,
            mirrored = replica != null && read("mirrored").toBoolean(),
            longBreakMinutes = read("longBreak")?.toIntOrNull() ?: 15,
            longBreakEvery = read("every")?.toIntOrNull() ?: 4,
            active = timer.takeUnless { completed },
            completed = timer.takeIf { completed },
            focusFinishedAt = read("history").orEmpty().split(',').mapNotNull { it.toLongOrNull() },
            focusMinutes = read("focus")?.toInt()?.coerceIn(1, 180) ?: 25,
            breakMinutes = read("break")?.toInt()?.coerceIn(1, 180) ?: 5,
        )
        return DesktopState(timers, sound = read("sound") != "false", calendarPath = read("calendar"))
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
            setProperty("history", timers.focusFinishedAt.joinToString(","))
            state.calendarPath?.let { setProperty("calendar", it) }
            state.pausedMillis?.let { setProperty("paused", it.toString()) }
            (timers.active ?: timers.completed)?.let {
                setProperty("id", it.id)
                setProperty("kind", it.kind.name)
                setProperty("title", it.title)
                setProperty("startedAt", it.startedAt.toString())
                setProperty("endsAt", it.endsAt.toString())
                setProperty("completed", (timers.completed != null).toString())
            }
        }
        val tmp = Files.createTempFile(directory, "timer-", ".tmp")
        try {
            Files.newOutputStream(tmp).use { values.store(it, "Time Left") }
            Files.move(tmp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }
}
