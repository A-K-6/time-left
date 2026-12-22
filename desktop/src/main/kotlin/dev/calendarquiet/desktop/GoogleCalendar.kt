package dev.calendarquiet.desktop

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal class GoogleCalendar(
    private val token: (String?) -> String,
    private val base: String = "https://www.googleapis.com/calendar/v3",
    private val exchange: (HttpRequest) -> HttpResponse<String> = { googleHttp.send(it, HttpResponse.BodyHandlers.ofString()) },
) {
    private fun request(path: String, verb: String = "GET", data: JsonObject? = null, etag: String? = null): JsonObject {
        fun send(bearer: String): HttpResponse<String> {
            val builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(25))
                .header("Authorization", "Bearer " + bearer)
            if (etag != null) builder.header("If-Match", etag)
            if (data != null) builder.header("Content-Type", "application/json; charset=utf-8")
            val body = data?.let { HttpRequest.BodyPublishers.ofString(it.toString()) }
                ?: HttpRequest.BodyPublishers.noBody()
            return exchange(builder.method(verb, body).build())
        }
        val access = token(null)
        var response = send(access)
        val writing = verb != "GET"
        if (!writing && response.statusCode() == 401) response = send(token(access))
        return when (response.statusCode()) {
            204 -> JsonObject()
            in 200..299 -> JsonParser.parseString(response.body()).asJsonObject
            401 -> throw CalendarProblem("Sign in to Google again.", accessDenied = true, writeRejected = writing)
            403 -> throw CalendarProblem("Google denied the request (403). Check access or limits.",
                accessDenied = true, writeRejected = writing)
            404, 410, 412 -> throw CalendarProblem("This item changed in Google. Refresh and try again.",
                writeRejected = writing && response.statusCode() == 412)
            429 -> throw CalendarProblem("Google is busy. Wait a minute before refreshing.")
            else -> throw CalendarProblem("Google Calendar returned " + response.statusCode() + ". Refresh before retrying.")
        }
    }

    private fun pages(path: String, params: Map<String, String>): List<JsonObject> = buildList {
        var query = params
        do {
            val response = request(path + "?" + form(query))
            response.getAsJsonArray("items")?.forEach { add(it.asJsonObject) }
            val next = response.string("nextPageToken") ?: break
            if (size >= 20000 || Thread.currentThread().isInterrupted) throw CalendarProblem("Too many calendar entries.")
            query = params + ("pageToken" to next)
        } while (true)
    }

    fun calendars(): List<CalendarSource> = pages("/users/me/calendarList", mapOf(
        "minAccessRole" to "reader", "maxResults" to "250",
        "fields" to "nextPageToken,items(id,summary,summaryOverride,backgroundColor,accessRole,selected,primary)"
    )).map {
        val primary = it.string("primary") == "true"
        CalendarSource(it["id"].asString, it.string("summaryOverride") ?: it["summary"].asString,
            it.string("backgroundColor")?.removePrefix("#")?.toIntOrNull(16) ?: 0x2977CE,
            it.string("accessRole") in setOf("owner", "writer"), primary || it.string("selected") == "true", primary)
    }.sortedByDescending { it.primary }

    private fun path(id: String) = "/calendars/" + encode(id) + "/events"

    fun events(calendar: CalendarSource, range: DateRange): List<Appointment> =
        pages(path(calendar.id), mapOf(
            "timeMin" to Instant.ofEpochMilli(range.startMillis).toString(),
            "timeMax" to Instant.ofEpochMilli(range.endMillis).toString(),
            "singleEvents" to "true", "maxResults" to "2500", "showDeleted" to "false",
            "fields" to "nextPageToken,items(id,etag,summary,start,end,status,transparency,eventType," +
                "recurringEventId,locked,attendees(self,responseStatus),organizer(self))"
        )).mapNotNull { appointment(calendar, it) }

    private fun appointment(source: CalendarSource, item: JsonObject): Appointment? {
        if (item.string("status") == "cancelled") return null
        val guests = item.getAsJsonArray("attendees")
        val declined = guests?.any {
            it.asJsonObject.string("self") == "true" && it.asJsonObject.string("responseStatus") == "declined"
        } == true
        fun millis(key: String): Long {
            val time = item[key].asJsonObject
            return time.string("date")?.let { LocalDate.parse(it).midnight() }
                ?: Instant.parse(time["dateTime"].asString).toEpochMilli()
        }
        val start = millis("start")
        val end = millis("end")
        if (end <= start) return null
        val invited = guests?.any { it.asJsonObject.string("self") != "true" } == true
        return Appointment(source.id, item.string("summary")?.takeIf { it.isNotBlank() } ?: "Busy",
            start, end, item["id"].asString, item["start"].asJsonObject.has("date"),
            !declined && item.string("transparency") != "transparent",
            etag = item.string("etag"), recurring = item.has("recurringEventId"), guests = invited, declined = declined,
            editable = source.writable && item.has("etag") && item.string("locked") != "true" &&
                (item.string("eventType") ?: "default") == "default" &&
                (!invited || item.getAsJsonObject("organizer")?.string("self") == "true"))
    }

    // Only send changed fields. A recurring occurrence has its own ID and ETag.
    fun save(calendar: CalendarSource, old: Appointment?, event: Appointment): Appointment {
        require(calendar.writable && calendar.id == event.calendar)
        val data = JsonObject()
        if (old?.title != event.title) data.addProperty("summary", event.title)
        if (old == null || old.start != event.start || old.end != event.end || old.allDay != event.allDay) {
            fun stamp(value: Long) = JsonObject().apply {
                if (event.allDay) {
                    addProperty("date", local(value).toLocalDate().toString())
                } else {
                    addProperty("dateTime", Instant.ofEpochMilli(value).toString())
                    addProperty("timeZone", ZoneId.systemDefault().id)
                }
            }
            data.add("start", stamp(event.start))
            data.add("end", stamp(event.end))
        }
        val response = if (old == null) {
            data.addProperty("id", event.id.replace("-", ""))
            request(path(calendar.id), "POST", data)
        } else {
            require(old.editable && old.calendar == event.calendar && old.id == event.id)
            if (data.size() == 0) return old
            request(path(calendar.id) + "/" + encode(old.id) + "?sendUpdates=all",
                "PATCH", data, requireNotNull(old.etag))
        }
        return requireNotNull(appointment(calendar, response))
    }

    fun delete(calendar: CalendarSource, event: Appointment) {
        require(calendar.writable && event.editable && event.calendar == calendar.id)
        request(path(calendar.id) + "/" + encode(event.id) + "?sendUpdates=all",
            "DELETE", etag = requireNotNull(event.etag))
    }
}
