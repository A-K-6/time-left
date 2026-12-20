package dev.calendarquiet.desktop

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal const val BACKGROUND = "--background"
private const val APP_ID = "dev.calendarquiet.desktop"

internal data class LoginStatus(
    val selected: Boolean,
    val ready: Boolean = false,
    val canEnable: Boolean = false,
    val message: String? = null,
)

// The local choice and OS registration are independent. Never execute or
// silently repair a command that the user or desktop changed.
internal class LoginStartup(
    profile: Path,
    private val entry: Path,
    private val launcher: Path?,
    private val apple: Boolean,
    private val allowed: (Path) -> Boolean = { true },
) {
    private val marker = profile.resolve("start-at-login")

    companion object {
        @JvmStatic fun current(profile: Path): LoginStartup {
            val home = Path.of(System.getProperty("user.home"))
            val config = System.getenv("XDG_CONFIG_HOME")?.let { Path.of(it) }?.takeIf { it.isAbsolute }
                ?: home.resolve(".config")
            val entry = if (mac) home.resolve("Library/LaunchAgents/$APP_ID.plist")
                else config.resolve("autostart/$APP_ID.desktop")
            val property = if (mac) "timeleft.launcher" else "jpackage.app-path"
            val launcher = System.getProperty(property)?.let { Path.of(it) }
            return LoginStartup(profile, entry, launcher, mac) {
                !mac || localOutput(listOf(requireNotNull(System.getProperty("timeleft.calendars")),
                    "--login-status", it.toString()), "", 3).trim() == "allowed"
            }
        }
    }

    private fun registration(path: Path): String {
        val name = path.toString()
        require(path.isAbsolute && path == path.normalize() && name.none { it.isISOControl() })
        if (!apple) {
            // XDG forbids '=' in the executable and leaves field codes inside
            // quotes undefined. Escape for Exec, then for desktop string parsing.
            require(path.endsWith("bin/Time Left") && name.none { it in "%=" })
            val escaped = buildString {
                for (c in name) {
                    if (c in "\"\\`\$") append('\\')
                    append(c)
                }
            }.replace("\\", "\\\\")
            return """
                [Desktop Entry]
                Type=Application
                Name=Time Left
                Exec="$escaped" $BACKGROUND
                Terminal=false
            """.trimIndent() + "\n"
        }
        require(path.endsWith("Contents/MacOS/TimeLeft") && "/AppTranslocation/" !in name)
        val escaped = name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <plist version="1.0">
            <dict>
                <key>Label</key><string>$APP_ID</string>
                <key>AssociatedBundleIdentifiers</key><array><string>$APP_ID</string></array>
                <key>ProgramArguments</key><array><string>$escaped</string><string>$BACKGROUND</string></array>
                <key>LimitLoadToSessionType</key><string>Aqua</string>
                <key>RunAtLoad</key><true/>
            </dict>
            </plist>
        """.trimIndent() + "\n"
    }

    private fun read(path: Path): String? {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return null
        require(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(32769) }
        require(bytes.size <= 32768)
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    private enum class Entry { ABSENT, ENABLED, DISABLED }

    private fun entryState(saved: String?): Entry {
        require(entry.isAbsolute && !Files.isSymbolicLink(entry.parent))
        val actual = read(entry) ?: return Entry.ABSENT
        val path = saved?.let { Path.of(it) } ?: requireNotNull(launcher)
        val expected = registration(path)
        if (actual == expected) return Entry.ENABLED
        // A desktop may keep an explicit flag after a user re-enables startup.
        // Leave disabled entries and all other edits intact on opt-out.
        require(!apple)
        val (flags, fields) = actual.lines().partition {
            it == "Hidden=false" || it == "Hidden=true" ||
                it == "X-GNOME-Autostart-enabled=true" || it == "X-GNOME-Autostart-enabled=false"
        }
        require(fields == expected.lines() && flags.distinctBy { it.substringBefore('=') }.size == flags.size)
        return if ("Hidden=true" in flags || "X-GNOME-Autostart-enabled=false" in flags) Entry.DISABLED
            else Entry.ENABLED
    }

    fun status(): LoginStatus {
        val selected = !Files.notExists(marker, NOFOLLOW_LINKS)
        val settings = if (apple) "Login Items in System Settings" else "your desktop’s startup settings"
        return try {
            val saved = read(marker)
            val registration = entryState(saved)
            val path = launcher
            when {
                registration == Entry.DISABLED || registration == Entry.ENABLED && !allowed(entry) ->
                    LoginStatus(selected, message = "Allow Time Left in $settings.")
                path == null || !Files.isRegularFile(path, NOFOLLOW_LINKS) || !Files.isExecutable(path) ->
                    LoginStatus(selected, message = "Open your installed copy of Time Left to enable this setting.")
                runCatching { registration(path) }.isFailure -> LoginStatus(selected,
                    message = if (apple) "Move Time Left to Applications and reopen it."
                    else "Move Time Left to a path without %, = or control characters and reopen it.")
                !selected -> LoginStatus(false, canEnable = true)
                registration == Entry.ABSENT || saved != path.toString() ->
                    LoginStatus(true, canEnable = true, message = "Update startup to use this copy of Time Left.")
                else -> LoginStatus(true, ready = true)
            }
        } catch (_: Exception) {
            LoginStatus(selected, message = "Check permissions and $settings. If the startup entry was edited, remove it there and reopen Devices.")
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (!enabled) {
            // Revoke first, even if the entry was disabled, edited or became unwritable.
            val saved = runCatching { read(marker) }.getOrNull()
            if (!Files.notExists(marker, NOFOLLOW_LINKS)) {
                check(Files.isRegularFile(marker, NOFOLLOW_LINKS))
                Files.delete(marker)
            }
            if (saved != null && runCatching { entryState(saved) }.getOrNull() == Entry.ENABLED) Files.delete(entry)
            return
        }
        val state = status()
        if (state.ready) return
        check(state.canEnable)
        val path = requireNotNull(launcher)
        Files.createDirectories(entry.parent)
        val previous = read(marker)
        savePrivate(marker, path.toString())
        try {
            savePrivate(entry, registration(path))
        } catch (failure: Exception) {
            if (previous == null) Files.deleteIfExists(marker) else savePrivate(marker, previous)
            throw failure
        }
    }
}
