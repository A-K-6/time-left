package dev.calendarquiet.desktop

import com.google.gson.Gson
import com.google.gson.JsonParser
import java.time.ZoneId
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal const val SYSTEM = "time-left:system:"
internal data class DeviceData(val sources: List<CalendarSource> = emptyList(),
                               val events: List<Appointment> = emptyList())
internal class HelperExit(val code: Int) : java.io.IOException()

// Run only on a worker. Calendar titles and identifiers never appear on a command line or in logs.
internal fun localOutput(
    command: List<String>, input: String, timeout: Long,
    failure: ((String) -> Exception)? = null,
): String {
    val builder = ProcessBuilder(command)
    if (failure == null) builder.redirectError(ProcessBuilder.Redirect.DISCARD)
    val process = builder.start()
    val result = FutureTask {
        process.outputStream.bufferedWriter().use { it.write(input) }
        process.inputStream.use { stream ->
            val limit = 16 * 1024 * 1024
            val bytes = stream.readNBytes(limit + 1)
            require(bytes.size <= limit)
            bytes.toString(Charsets.UTF_8)
        }
    }
    thread(isDaemon = true, name = "local-data-reader") { result.run() }
    try {
        check(process.waitFor(timeout, TimeUnit.SECONDS))
        if (process.exitValue() != 0) {
            if (failure == null) throw HelperExit(process.exitValue())
            // Only classify a failed command. Never append its output to the exception.
            throw failure(process.errorStream.use { it.readNBytes(4096).toString(Charsets.UTF_8) })
        }
        return result.get(2, TimeUnit.SECONDS)
    } finally {
        process.destroyForcibly()
        result.cancel(true)
    }
}

// Notification bytes carry no calendar data. Polling remains available if the
// helper is missing or exits, and the next successful read can restart it.
internal fun watchDeviceCalendars(changed: () -> Unit): AutoCloseable? {
    val executable = System.getProperty("timeleft.calendars") ?: return null
    return CalendarWatch(executable, changed)
}

internal class CalendarWatch(executable: String, changed: () -> Unit) : AutoCloseable {
    @Volatile private var closed = false
    @Volatile private var process: Process? = null
    val stopped get() = closed

    init {
        thread(isDaemon = true, name = "calendar-notifications") {
            try {
                val child = ProcessBuilder(executable, "--watch").redirectError(ProcessBuilder.Redirect.DISCARD).start()
                process = child
                child.inputStream.use { input ->
                    while (!closed && input.read() != -1) {
                        if (!closed) changed()
                    }
                }
            } catch (_: java.io.IOException) {
                // A failed observer must not disable normal calendar reads.
            } finally { close() }
        }
    }

    override fun close() {
        closed = true
        process?.destroy()
    }
}

internal fun readDeviceCalendars(ranges: List<DateRange>, hidden: List<String>): DeviceData {
    val command = if (mac) listOf(requireNotNull(System.getProperty("timeleft.calendars")))
    else {
        val script = requireNotNull(DeviceData::class.java.getResourceAsStream("/calendars.py"))
            .bufferedReader().use { it.readText() }
        listOf("/usr/bin/python3", "-I", "-c", script, ZoneId.systemDefault().id)
    }
    val request = Gson().toJson(mapOf("ranges" to ranges.map { listOf(it.startMillis, it.endMillis) },
        "hidden" to hidden))
    return parseDeviceCalendars(localOutput(command, request, 60))
}

internal fun saveDeviceEvent(old: Appointment?, next: Appointment) {
    check(mac && next.calendar.startsWith(SYSTEM))
    val change = mapOf("calendar" to next.calendar.removePrefix(SYSTEM),
        "id" to old?.id, "version" to old?.etag, "title" to next.title,
        "start" to next.start, "end" to next.end, "allDay" to next.allDay)
    val result = try {
        localOutput(listOf(requireNotNull(System.getProperty("timeleft.calendars"))),
            Gson().toJson(mapOf("ranges" to emptyList<Int>(), "hidden" to emptyList<String>(), "change" to change)), 60)
    } catch (exit: HelperExit) {
        // Only this no-argument helper invocation reports denied access before a save as exit 2.
        if (exit.code != 2) throw exit
        throw CalendarProblem("Allow calendar access in System Settings and refresh.",
            accessDenied = true, writeRejected = true)
    }
    when (result.trim()) {
        "saved" -> Unit
        "changed" -> throw CalendarProblem("Event changed. Reopen it before saving.", writeRejected = true)
        "readonly" -> throw CalendarProblem("This calendar no longer allows edits.", writeRejected = true)
        else -> throw CalendarProblem("Could not save. Check Apple Calendar.")
    }
}

internal fun parseDeviceCalendars(json: String): DeviceData {
    val events = mutableListOf<Appointment>()
    val sources = JsonParser.parseString(json).asJsonArray.map { element ->
        val row = element.asJsonObject
        val id = SYSTEM + row["id"].asString
        val writable = row["writable"]?.asBoolean == true
        for (item in row["events"].asJsonArray) {
            val value = item.asJsonObject
            val start = value["start"].asLong
            val end = value["end"].asLong
            if (end <= start || value["declined"]?.asBoolean == true) continue
            val eventId = value.string("id")?.takeIf { it.isNotBlank() }
            val version = value.string("version")?.takeIf { it.isNotBlank() }
            val editable = writable && eventId != null && version != null && value["editable"]?.asBoolean == true
            val title = value["title"].asString.ifBlank { "Busy" }
            events.add(Appointment(id, title, start, end,
                allDay = value["allDay"].asBoolean, busy = value["busy"].asBoolean, editable = editable,
                id = eventId ?: missingEventId(title, end), etag = version))
        }
        val color = row["color"]?.takeIf { it.isJsonPrimitive }?.asString
            ?.takeIf { it.length == 7 && it.startsWith('#') }
            ?.drop(1)?.toIntOrNull(16)?.takeIf { it in 0..0xffffff }
        CalendarSource(id, row["name"].asString, color ?: 0x346DB0, writable)
    }
    return DeviceData(sources, events.distinctBy { Triple(it.calendar, it.id, it.start) })
}
