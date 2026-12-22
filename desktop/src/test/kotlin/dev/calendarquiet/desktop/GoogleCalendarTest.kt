package dev.calendarquiet.desktop

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Base64
import java.util.Optional
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLSession

// Exercise the real request and response adapters without credentials, sockets or a loopback server.
internal fun offlineGoogle(status: (HttpRequest) -> Int = { 200 }, reply: (HttpRequest) -> String) =
    GoogleCalendar({ "offline" }, "https://calendar.test", exchange = { request ->
        val result = reply(request)
        val code = status(request)
        object : HttpResponse<String> {
            override fun statusCode() = code
            override fun body() = result
            override fun request() = request
            override fun uri() = request.uri()
            override fun headers() = request.headers()
            override fun previousResponse() = Optional.empty<HttpResponse<String>>()
            override fun sslSession() = Optional.empty<SSLSession>()
            override fun version() = HttpClient.Version.HTTP_1_1
        }
    })

class GoogleCalendarTest {
    @get:Rule val folder = TemporaryFolder()

    private fun query(url: URI) = url.rawQuery.split("&").associate {
        it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), UTF_8)
    }

    @Test fun loopbackRequiresStateAndBindsAuthorizationToTheVerifier() {
        var challenge = ""
        val fields = authorize("test.apps.googleusercontent.com") { uri ->
            val values = query(uri)
            assertEquals("accounts.google.com", uri.host)
            assertEquals(CALENDAR_SCOPES, values["scope"])
            assertEquals("S256", values["code_challenge_method"])
            challenge = values.getValue("code_challenge")
            val target = values.getValue("redirect_uri")
            assertEquals("127.0.0.1", URI(target).host)
            fun send(state: String): Int {
                val conn = URI(target + "?code=a%2Bb&state=" + state).toURL().openConnection() as HttpURLConnection
                return conn.responseCode.also { conn.disconnect() }
            }
            assertEquals(400, send("mismatch"))
            assertEquals(200, send(values.getValue("state")))
        }
        assertEquals("a+b", fields["code"])
        val hash = MessageDigest.getInstance("SHA-256").digest(fields.getValue("code_verifier").toByteArray())
        assertEquals(challenge, Base64.getUrlEncoder().withoutPadding().encodeToString(hash))
    }

    @Test fun accountFilesArePrivateAndNonDesktopClientsAreRejected() {
        val account = folder.root.toPath().resolve("google-account.json")
        val bad = folder.newFile("web.json").toPath()
        Files.writeString(bad, """{"web":{"client_id":"test"}}""")
        assertThrows(CalendarProblem::class.java) { GoogleLogin.connect(bad, account) }
        assertFalse(Files.exists(account))
        savePrivate(account, "{}")
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(account)))
    }

    private val source = CalendarSource("team+one@example.test", "Team", 0x008800, true)
    private val week = LocalDate.of(2026, 12, 14)
    private val occurrence = """{"id":"abc_20261214T100000Z","summary":"Planning","etag":"v1",
        "start":{"dateTime":"2026-12-14T11:00:00+01:00"},"end":{"dateTime":"2026-12-14T12:00:00+01:00"},
        "recurringEventId":"abc"}"""

    @Test fun expiredAuthorizationCanRefreshAReadWithoutReplayingAWrite() {
        val calls = mutableListOf<String>()
        val api = offlineGoogle(status = { if (calls == listOf("GET", "GET")) 200 else 401 }) {
            calls += it.method()
            """{"items":[]}"""
        }
        assertTrue(api.calendars().isEmpty())
        val item = Appointment(source.id, "Review", week.midnight(), week.plusDays(1).midnight(), allDay = true)
        assertThrows(CalendarProblem::class.java) { api.save(source, null, item) }
        assertEquals(listOf("GET", "GET", "POST"), calls)
    }

    @Test fun declinedByMeAndFreeHaveDifferentFocusEligibility() {
        fun parse(guests: String, visibility: String = "opaque"): Appointment {
            val item = JsonParser.parseString(occurrence).asJsonObject
            item.add("attendees", JsonParser.parseString(guests))
            item.addProperty("transparency", visibility)
            val api = offlineGoogle { """{"items":[$item]}""" }
            return api.events(source, DateRange(week, week.plusDays(7))).single()
        }
        val declined = parse("""[{"self":true,"responseStatus":"declined"}]""")
        val guest = parse("""[{"self":false,"responseStatus":"declined"}]""")
        val free = parse("[]", "transparent")
        assertTrue(declined.forTimer(0).declined)
        assertFalse(declined.busy)
        assertFalse(guest.forTimer(1).declined)
        assertTrue(guest.busy)
        assertFalse(free.forTimer(2).declined)
        assertFalse(free.busy)
        assertFalse(declined.duplicate().declined)
    }

    private data class Call(val uri: URI, val method: String, val body: String, val match: String?, val auth: String?)
    private fun fake(responses: List<Pair<Int, String>>, test: (GoogleCalendar, List<Call>) -> Unit) {
        val calls = CopyOnWriteArrayList<Call>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val response = responses.getOrNull(calls.size) ?: (500 to "")
                calls.add(Call(it.requestURI, it.requestMethod, it.requestBody.reader().readText(),
                    it.requestHeaders.getFirst("If-Match"), it.requestHeaders.getFirst("Authorization")))
                val bytes = response.second.toByteArray()
                it.sendResponseHeaders(response.first, if (response.first == 204) -1 else bytes.size.toLong())
                if (bytes.isNotEmpty()) it.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            test(GoogleCalendar({ if (it == null) "first" else "new" }, "http://127.0.0.1:" + server.address.port), calls)
        } finally { server.stop(0) }
    }

    @Test fun readsEveryPageRefreshesAuthAndKeepsReadOnlyAndAllDayEventsOutOfWrites() {
        fake(listOf(
            401 to "{}",
            200 to """{"nextPageToken":"a+b","items":[{"id":"r","summary":"Read","accessRole":"reader"}]}""",
            200 to """{"items":[{"id":"w","summary":"Main","accessRole":"owner","primary":true}]}""",
            200 to """{"nextPageToken":"more","items":[$occurrence,{"status":"cancelled"}]}""",
            200 to """{"items":[{"id":"day","start":{"date":"2026-12-14"},"end":{"date":"2026-12-15"}},
              {"id":"d","attendees":[{"self":true,"responseStatus":"declined"}],
              "start":{"dateTime":"2026-12-14T10:00:00Z"},"end":{"dateTime":"2026-12-14T12:00:00Z"}}]}"""
        )) { api, calls ->
            val calendars = api.calendars()
            assertEquals(listOf("w", "r"), calendars.map { it.id })
            assertEquals("Bearer new", calls[1].auth)
            assertEquals("a+b", query(calls[2].uri)["pageToken"])
            val events = api.events(calendars.last(), DateRange(week, week.plusDays(7)))
            assertEquals("true", query(calls[3].uri)["singleEvents"])
            assertEquals("more", query(calls[4].uri)["pageToken"])
            assertEquals(3, events.size)
            assertFalse(events.first().editable)
            assertTrue(events.first().recurring)
            assertTrue(events[1].allDay)
            assertEquals(week.midnight(), events[1].start)
            assertFalse(events[2].busy)
            assertThrows(IllegalArgumentException::class.java) { api.delete(calendars.last(), events.first()) }
            assertEquals(5, calls.size)
        }
    }

    @Test fun createPatchOneOccurrenceAndDeleteUseCorrectCalendarAndVersion() {
        fake(listOf(200 to occurrence, 200 to occurrence, 204 to "", 412 to "{}")) { api, calls ->
            val event = api.save(source, null, Appointment(source.id, "All day", week.midnight(),
                week.plusDays(1).midnight(), allDay = true))
            val created = JsonParser.parseString(calls[0].body).asJsonObject
            assertEquals("2026-12-15", created.getAsJsonObject("end").string("date"))
            assertEquals("/calendars/team%2Bone%40example.test/events", calls[0].uri.rawPath)
            api.save(source, event, event.copy(title = "Changed"))
            assertEquals("""{"summary":"Changed"}""", calls[1].body)
            assertTrue(calls[1].uri.path.endsWith("/abc_20261214T100000Z"))
            api.delete(source, event)
            assertThrows(CalendarProblem::class.java) { api.delete(source, event) }
            assertEquals(listOf("POST", "PATCH", "DELETE", "DELETE"), calls.map { it.method })
            assertTrue(calls.drop(1).all { it.match == "v1" })
        }
    }
}
