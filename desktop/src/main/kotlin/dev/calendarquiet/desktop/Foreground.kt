package dev.calendarquiet.desktop

import com.google.gson.JsonParser
import dev.calendarquiet.core.ScreenTime
import java.time.LocalDate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class AppIdentity(val id: String, val name: String) {
    override fun toString() = "AppIdentity"
}

// Only the previous sample is needed. A missing or late second sample earns nothing.
internal class ForegroundCounter(private val credit: (LocalDate, AppIdentity, Long) -> Unit) {
    private var previous: AppIdentity? = null
    private var start = 0L

    fun reset() { previous = null }

    fun sample(now: Long, app: AppIdentity?) {
        val last = previous
        if (app != null && last != null && now - start in 1..10_000L) {
            val date = local(start).toLocalDate()
            val boundary = date.plusDays(1).midnight()
            credit(date, last, minOf(now, boundary) - start)
            if (boundary < now) credit(local(now).toLocalDate(), last, now - boundary)
        }
        start = now
        previous = app
    }
}

internal fun parseForeground(json: String): AppIdentity? {
    val result = JsonParser.parseString(json).asJsonObject
    if (result.size() == 0) return null // Locked, inactive, idle or no focused app.
    val id = result.getAsJsonPrimitive("id").also { require(it.isString) }.asString
    val name = result.getAsJsonPrimitive("name").also { require(it.isString) }.asString
    require(id.isNotBlank() && id.length <= 255 && id.none { it.isISOControl() || it == '/' || it == '\\' })
    require(name.isNotBlank() && name.length <= 160 && name.none { it.isISOControl() })
    return AppIdentity(id, name)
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

    init { if (log.monitoring) schedule(0) }

    fun reports(day: LocalDate) = CompletableFuture.supplyAsync({ log.reports(day) }, io)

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
            val success = result.isSuccess && runCatching {
                counter.sample(System.currentTimeMillis(), result.getOrNull())
            }.isSuccess
            if (!success) counter.reset()
            status = when {
                result.isFailure -> "App recording unavailable"
                !success -> "Couldn’t save app time"
                result.getOrNull() == null -> "Waiting for activity"
                else -> "Recording app time"
            }
            if (!io.isShutdown) schedule(if (success) 5 else 60)
        }, delay, TimeUnit.SECONDS)
    }

    // DesktopModel drains this queue on its storage thread before releasing the profile lock.
    override fun close() {
        io.shutdown()
        io.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)
        log.close()
    }
}
