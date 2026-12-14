package dev.calendarquiet.desktop

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import java.awt.Desktop
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.*
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal class CalendarProblem(message: String) : IOException(message)

internal fun JsonObject.string(key: String) = get(key)?.takeUnless { it.isJsonNull }?.asString
internal fun encode(value: String): String = URLEncoder.encode(value, UTF_8).replace("+", "%20")
internal fun form(fields: Map<String, String>): String = fields.entries.joinToString("&") {
    encode(it.key) + "=" + encode(it.value)
}

internal fun savePrivate(path: Path, json: String) {
    val permissions = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
    val tmp = Files.createTempFile(path.parent, ".calendar-", ".tmp", permissions)
    try {
        Files.writeString(tmp, json)
        Files.move(tmp, path, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(tmp)
    }
}

internal val googleHttp: HttpClient by lazy {
    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
}

internal const val CALENDAR_SCOPES = "https://www.googleapis.com/auth/calendar.calendarlist.readonly " +
    "https://www.googleapis.com/auth/calendar.events"

internal fun openBrowser(uri: URI) {
    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
        Desktop.getDesktop().browse(uri)
    } else {
        val command = if (System.getProperty("os.name").startsWith("Mac")) "/usr/bin/open" else "xdg-open"
        ProcessBuilder(command, uri.toString()).start()
    }
}

private fun base64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
private fun nonce() = base64(ByteArray(32).also { SecureRandom().nextBytes(it) })

// Bind only to a random port on this computer. Never use endpoints from an imported JSON file.
internal fun authorize(clientId: String, open: (URI) -> Unit): Map<String, String> {
    val verifier = nonce()
    val challenge = base64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(UTF_8)))
    val state = nonce()
    val result = CompletableFuture<String>()
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val redirect = "http://127.0.0.1:" + server.address.port + "/"
    server.createContext("/") { exchange ->
        exchange.use {
            val query = it.requestURI.rawQuery.orEmpty().split('&').associate { field ->
                field.substringBefore('=') to URLDecoder.decode(field.substringAfter('=', ""), UTF_8)
            }
            val valid = it.requestMethod == "GET" && it.requestURI.path == "/" && query["state"] == state
            val code = query["code"].orEmpty()
            val message = when {
                !valid -> "Invalid request."
                code.isBlank() -> "Sign-in cancelled. Return to Time Left."
                else -> "Return to Time Left to finish connecting Google Calendar. You can close this tab."
            }.toByteArray(UTF_8)
            it.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
            it.responseHeaders.add("Cache-Control", "no-store")
            it.sendResponseHeaders(if (valid) 200 else 400, message.size.toLong())
            it.responseBody.use { stream -> stream.write(message) }
            if (valid) result.complete(code)
        }
    }
    try {
        server.start()
        open(URI.create("https://accounts.google.com/o/oauth2/v2/auth?" + form(mapOf(
            "client_id" to clientId, "redirect_uri" to redirect, "response_type" to "code",
            "access_type" to "offline", "scope" to CALENDAR_SCOPES, "state" to state,
            "code_challenge" to challenge, "code_challenge_method" to "S256", "prompt" to "consent"
        ))))
        val code = result.get(3, TimeUnit.MINUTES)
        if (code.isBlank()) throw CalendarProblem("Google sign-in cancelled.")
        return mapOf("grant_type" to "authorization_code", "redirect_uri" to redirect,
            "code_verifier" to verifier, "code" to code)
    } catch (_: TimeoutException) {
        throw CalendarProblem("Google sign-in timed out. Connect again to retry.")
    } finally {
        server.stop(0)
    }
}

internal class GoogleLogin private constructor(private val config: JsonObject) {
    private var access = ""
    private var expires = 0L

    @Synchronized fun token(invalid: String? = null): String {
        if (System.currentTimeMillis() >= expires || access == invalid) {
            exchange(mapOf("grant_type" to "refresh_token", "refresh_token" to config["refresh_token"].asString))
        }
        return access
    }

    private fun exchange(grant: Map<String, String>) {
        val fields = grant + config.entrySet().filter { it.key in listOf("client_id", "client_secret") }
            .associate { it.key to it.value.asString }
        val request = HttpRequest.newBuilder(URI.create("https://oauth2.googleapis.com/token"))
            .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form(fields))).build()
        val response = googleHttp.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != 200) throw CalendarProblem("Google sign-in expired or failed. Reconnect Google.")
        val body = JsonParser.parseString(response.body()).asJsonObject
        val granted = body.string("scope")?.split(" ")
        if (granted != null && !granted.containsAll(CALENDAR_SCOPES.split(" "))) {
            throw CalendarProblem("Allow both calendar permissions to connect.")
        }
        access = body["access_token"].asString
        expires = System.currentTimeMillis() + (body["expires_in"].asLong - 60) * 1000
        body.string("refresh_token")?.let { config.addProperty("refresh_token", it) }
    }

    companion object {
        fun restore(path: Path): GoogleLogin? = if (Files.notExists(path)) null
            else GoogleLogin(JsonParser.parseString(Files.readString(path)).asJsonObject)

        fun connect(client: Path?, path: Path): GoogleLogin {
            val config = runCatching {
                val file = client ?: path
                require(Files.isRegularFile(file) && Files.size(file) <= 64 * 1024)
                val json = JsonParser.parseString(Files.readString(file)).asJsonObject
                val installed = if (client == null) json else json["installed"].asJsonObject
                val id = installed["client_id"].asString
                require(id.endsWith(".apps.googleusercontent.com"))
                JsonObject().apply {
                    addProperty("client_id", id)
                    addProperty("client_secret", installed["client_secret"].asString)
                }
            }.getOrElse { throw CalendarProblem("Choose the Desktop app OAuth JSON downloaded from Google Cloud.") }
            val login = GoogleLogin(config)
            login.exchange(authorize(config["client_id"].asString, ::openBrowser))
            if (!config.has("refresh_token")) throw CalendarProblem("Google did not grant offline access. Try again.")
            savePrivate(path, config.toString())
            return login
        }
    }
}
