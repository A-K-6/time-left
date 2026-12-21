package dev.calendarquiet.desktop

import com.google.gson.JsonParser
import dev.calendarquiet.core.ScreenTime
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

// An unsupported window should not delay sampling the next app.
private class InvalidAppIdentity : IllegalArgumentException()

internal data class AppIdentity(val id: String, val name: String) {
    init {
        // ScreenTime also rejects markup and directional controls in stored IDs.
        val invalidId = id.isBlank() || id.length > 255 || id.any {
            it.isISOControl() || it in "/\\<>" || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069'
        }
        if (invalidId || name.isBlank() || name.length > 160 || name.any { it.isISOControl() }) {
            throw InvalidAppIdentity()
        }
    }

    override fun toString() = "AppIdentity"
}

// Only the previous sample is needed. A missing or late second sample earns nothing.
internal class ForegroundCounter(private val credit: (LocalDate, AppIdentity, Long) -> Unit) {
    private data class Sample(val time: ZonedDateTime, val app: AppIdentity)
    private var previous: Sample? = null

    fun reset() { previous = null }

    fun sample(now: Long, app: AppIdentity?): Boolean {
        val last = previous
        val current = app?.let { Sample(local(now), it) }
        previous = current
        if (last == null || current == null || last.time.zone != current.time.zone) return false
        val start = last.time.toInstant().toEpochMilli()
        if (now - start !in 1..10_000L) return false
        val date = last.time.toLocalDate()
        val boundary = date.plusDays(1).midnight(last.time.zone)
        credit(date, last.app, minOf(now, boundary) - start)
        if (boundary < now) credit(current.time.toLocalDate(), last.app, now - boundary)
        return true
    }
}

internal fun parseForeground(json: String): AppIdentity? {
    val result = JsonParser.parseString(json).asJsonObject
    if (result.size() == 0) return null // Locked, inactive, idle or no focused app.
    fun field(key: String): String {
        val value = result.get(key)
        if (value == null || !value.isJsonPrimitive || !value.asJsonPrimitive.isString) throw InvalidAppIdentity()
        return value.asString
    }
    return AppIdentity(field("id"), field("name"))
}

private val linuxProbe by lazy {
    requireNotNull(AppIdentity::class.java.getResourceAsStream("/foreground.py")).bufferedReader().use { it.readText() }
}

internal val wayland get() = !mac && (System.getenv("XDG_SESSION_TYPE") == "wayland" ||
    !System.getenv("WAYLAND_DISPLAY").isNullOrEmpty())

private fun foreground(): AppIdentity? {
    val command = if (mac) listOf(requireNotNull(System.getProperty("timeleft.calendars")), "--foreground")
        else listOf("/usr/bin/python3", "-I", "-c", linuxProbe, if (wayland) "wayland" else "x11")
    return parseForeground(localOutput(command, "", 3))
}

// Serialize changes with samples so stop/delete cannot race an in-flight read.
// No timer, helper process or desktop query runs until recording is enabled.
internal class ForegroundRecorder(
    val log: ScreenTime,
    private val probe: () -> AppIdentity? = ::foreground,
) : AutoCloseable {
    private val io = ScheduledThreadPoolExecutor(1) { Thread(it, "Time Left screen time").apply { isDaemon = true } }
        .apply { setExecuteExistingDelayedTasksAfterShutdownPolicy(false) }
    private var pending: ScheduledFuture<*>? = null
    private val counter = ForegroundCounter { day, app, duration -> log.addApp(day, app.id, app.name, duration) }
    @Volatile var status = "App recording off"
        private set
    // Swing also receives Quit from outside the modal recording dialog.
    var savingSettings = false

    init { if (log.monitoring) schedule(0) }

    fun reports(day: LocalDate) = CompletableFuture.supplyAsync({ log.review(day) }, io)

    fun edit(work: ScreenTime.() -> Unit): CompletableFuture<Void> = CompletableFuture.runAsync({
        val before = log.monitoring
        try {
            log.work()
        } finally {
            if (before != log.monitoring) {
                counter.reset()
                pending?.cancel(false)
                if (log.monitoring) schedule(0) else status = "App recording off"
            }
        }
    }, io)

    private fun schedule(delay: Long) {
        if (delay == 0L) status = "Checking app access…"
        pending = io.schedule(poll@{
            if (!log.monitoring || io.isShutdown) return@poll
            val result = runCatching { probe() }
            val invalid = result.exceptionOrNull() is InvalidAppIdentity
            val app = result.getOrNull()
            val credited = runCatching { counter.sample(System.currentTimeMillis(), app) }
            if (credited.isFailure) counter.reset()
            status = when {
                invalid -> "Couldn’t identify app"
                result.isFailure -> "App recording unavailable"
                credited.isFailure -> "Couldn’t save app time"
                app == null -> "Waiting for activity"
                credited.getOrThrow() -> "Recording app time"
                else -> "Waiting for next sample"
            }
            val failed = (result.isFailure && !invalid) || credited.isFailure
            if (!io.isShutdown) schedule(if (failed) 60 else 5)
        }, delay, TimeUnit.SECONDS)
    }

    // DesktopModel drains this queue on its storage thread before releasing the profile lock.
    override fun close() {
        io.shutdown()
        io.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)
        log.close()
    }
}
