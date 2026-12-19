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

// Run only on a worker. Calendar titles and identifiers never appear on a command line or in logs.
internal fun localOutput(command: List<String>, input: String, timeout: Long): String {
    val process = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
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
        check(process.waitFor(timeout, TimeUnit.SECONDS) && process.exitValue() == 0)
        return result.get(2, TimeUnit.SECONDS)
    } finally {
        process.destroyForcibly()
        result.cancel(true)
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

internal fun parseDeviceCalendars(json: String): DeviceData {
    val events = mutableListOf<Appointment>()
    val sources = JsonParser.parseString(json).asJsonArray.map { element ->
        val row = element.asJsonObject
        val id = SYSTEM + row["id"].asString
        for (item in row["events"].asJsonArray) {
            val value = item.asJsonObject
            val start = value["start"].asLong
            val end = value["end"].asLong
            if (end <= start) continue
            events.add(Appointment(id, value["title"].asString.ifBlank { "Busy" }, start, end,
                allDay = value["allDay"].asBoolean, busy = value["busy"].asBoolean, editable = false))
        }
        CalendarSource(id, row["name"].asString, 0x346DB0, false)
    }
    return DeviceData(sources, events.distinctBy { listOf(it.calendar, it.title, it.start, it.end, it.busy, it.allDay) })
}
