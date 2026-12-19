package dev.calendarquiet.desktop

import com.google.gson.Gson
import com.google.gson.JsonParser
import dev.calendarquiet.core.Platform
import dev.calendarquiet.core.ReleaseChecks
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import javax.swing.SwingUtilities
import javax.swing.SwingWorker

// Keep release metadata independent of timer commits and calendar credentials.
internal class Updates(directory: Path, private val storage: Executor, private val changed: () -> Unit) {
    val version = requireNotNull(javaClass.getResourceAsStream("/time-left-version.txt"))
        .bufferedReader().use { it.readText().trim() }
    private val file = directory.resolve("updates.json")
    var checks = runCatching {
        val json = JsonParser.parseString(Files.readString(file)).asJsonObject
        ReleaseChecks.load { json[it]?.asString }
    }.getOrDefault(ReleaseChecks())
        private set
    val offer get() = checks.latest?.takeIf { it.newerThan(version) }
    private var worker: SwingWorker<ReleaseChecks, Unit>? = null

    private var closed = false
    var saving = false
        private set

    fun setEnabled(enabled: Boolean): CompletableFuture<Void> {
        check(!closed && !saving)
        if (enabled == checks.enabled) return CompletableFuture.completedFuture(null)
        worker?.cancel(true)
        worker = null
        saving = true
        val next = ReleaseChecks(enabled)
        return CompletableFuture.runAsync({
            if (enabled) savePrivate(file, Gson().toJson(next.properties())) else Files.deleteIfExists(file)
        }, storage).whenCompleteAsync({ _, error ->
            saving = false
            if (error == null) checks = next
            if (!closed) changed()
        }, SwingUtilities::invokeLater)
    }

    fun refresh(now: Long) {
        if (closed || saving || worker != null || !checks.due(now)) return
        val before = checks
        worker = object : SwingWorker<ReleaseChecks, Unit>() {
            override fun doInBackground() = before.check(if (mac) Platform.MAC else Platform.LINUX, now)
            override fun done() {
                if (isCancelled || worker !== this) return
                worker = null
                val next = get()
                checks = next
                // Queue before any later opt-out. A failed cache write only causes a recheck on restart.
                storage.execute { runCatching { savePrivate(file, Gson().toJson(next.properties())) } }
                changed()
            }
        }.also { it.execute() }
    }

    fun close() {
        closed = true
        worker?.cancel(true)
        worker = null
    }
}
