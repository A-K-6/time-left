package dev.calendarquiet.desktop

import com.google.gson.Gson
import com.google.gson.JsonParser
import dev.calendarquiet.core.Platform
import dev.calendarquiet.core.ReleaseChecks
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.SwingWorker

// Keep release metadata independent of timer commits and calendar credentials.
internal class Updates(directory: Path, private val changed: () -> Unit) {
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

    fun setEnabled(enabled: Boolean) {
        if (enabled == checks.enabled) return
        val next = ReleaseChecks(enabled)
        if (enabled) savePrivate(file, Gson().toJson(next.properties())) else Files.deleteIfExists(file)
        close()
        checks = next
        changed()
    }

    fun refresh(now: Long) {
        if (worker != null || !checks.due(now)) return
        val before = checks
        worker = object : SwingWorker<ReleaseChecks, Unit>() {
            override fun doInBackground() = before.check(if (mac) Platform.MAC else Platform.LINUX, now)
            override fun done() {
                if (isCancelled || worker !== this) return
                worker = null
                checks = get()
                runCatching { savePrivate(file, Gson().toJson(checks.properties())) }
                changed()
            }
        }.also { it.execute() }
    }

    fun close() {
        worker?.cancel(true)
        worker = null
    }
}
