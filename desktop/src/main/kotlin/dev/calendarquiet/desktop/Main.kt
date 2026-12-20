package dev.calendarquiet.desktop

import com.formdev.flatlaf.fonts.inter.FlatInterFont
import dev.calendarquiet.core.TimerKind
import java.awt.*
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.FileChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.PosixFilePermissions
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import javax.swing.*
import kotlin.concurrent.thread

internal val mac = System.getProperty("os.name").startsWith("Mac")

private fun stateDirectory(): Path {
    val home = Path.of(System.getProperty("user.home"))
    if (mac) return home.resolve("Library/Application Support/Time Left")
    val base = System.getenv("XDG_STATE_HOME")?.let { Path.of(it) }?.takeIf { it.isAbsolute }
    return (base ?: home.resolve(".local/state")).resolve("time-left")
}

// A second Linux launcher click can reach a window hidden in the panel. This local
// socket accepts no payload or commands. The existing profile lock still owns storage.
private class Launcher(private val path: Path) : AutoCloseable {
    private var server: ServerSocketChannel? = null
    private var inode: Any? = null

    fun reopen() = runCatching {
        SocketChannel.open(UnixDomainSocketAddress.of(path)).use { true }
    }.getOrDefault(false)

    fun listen(window: TimerWindow) {
        try {
            // A crash can leave a stale socket. Never remove another type of file.
            if (Files.exists(path, NOFOLLOW_LINKS)) {
                val mode = Files.getAttribute(path, "unix:mode", NOFOLLOW_LINKS) as Int
                if (mode and 0xF000 != 0xC000) return
                Files.delete(path)
            }
            val listener = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
            server = listener
            listener.bind(UnixDomainSocketAddress.of(path))
            inode = Files.getAttribute(path, "unix:ino", NOFOLLOW_LINKS)
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
            thread(isDaemon = true, name = "Time Left launcher") {
                try {
                    while (listener.isOpen) {
                        listener.accept().close()
                        SwingUtilities.invokeLater { if (window.isDisplayable) window.showWindow() }
                    }
                } catch (_: java.io.IOException) { /* Closed with the profile. */ }
            }
        } catch (_: Exception) {
            // Filesystems without local sockets and unusually long paths still support the panel.
            close()
        }
    }

    override fun close() {
        server?.let {
            runCatching { it.close() }
            runCatching {
                if (inode != null && inode == Files.getAttribute(path, "unix:ino", NOFOLLOW_LINKS)) Files.delete(path)
            }
            server = null
            inode = null
        }
    }
}

fun main() {
    System.setProperty("apple.awt.application.name", "Time Left")
    val directory = stateDirectory()
    val launcher = if (mac) null else Launcher(directory.resolve("activate.sock"))
    fun problem() = JOptionPane.showMessageDialog(null,
        "Time Left couldn’t read its saved data. Check file permissions and back up the folder before restoring it.\n$directory",
        "Time Left", JOptionPane.ERROR_MESSAGE)
    val model = try {
        Files.createDirectories(directory)
        val channel = FileChannel.open(directory.resolve("app.lock"), CREATE, WRITE)
        try {
            if (channel.tryLock() == null) {
                channel.close()
                if (launcher?.reopen() == true) return
                SwingUtilities.invokeLater {
                    JOptionPane.showMessageDialog(null, "Time Left is already running. Check the taskbar or tray.")
                }
                return
            }
            DesktopModel(StateStore(directory)) { launcher?.close(); channel.close() }
        } catch (e: Exception) {
            channel.close()
            throw e
        }
    } catch (_: Exception) {
        SwingUtilities.invokeLater { problem() }
        return
    }
    SwingUtilities.invokeLater {
        try {
            FlatInterFont.installBasic()
            FlatInterFont.installSemiBold()
            installAppearance(model.initial.dark)
            val window = TimerWindow(model, enablePanel = true)
            if (mac && Desktop.isDesktopSupported()) {
                val desktop = Desktop.getDesktop()
                desktop.addAppEventListener(java.awt.desktop.AppReopenedListener {
                    window.showWindow()
                })
                if (desktop.isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
                    desktop.setQuitHandler { _, response ->
                        if (window.quit()) response.performQuit() else response.cancelQuit()
                    }
                }
            }
            launcher?.listen(window)
            window.showWindow()
        } catch (_: Exception) {
            model.close()
            problem()
        }
    }
}

internal fun notifyFinished(kind: TimerKind, sound: Boolean) {
    if (sound) Toolkit.getDefaultToolkit().beep()
    val message = when (kind) {
        TimerKind.FOCUS -> "Focus complete. Time for a break."
        TimerKind.BREAK, TimerKind.LONG_BREAK -> "Break complete."
        TimerKind.EVENT -> "Your event has ended."
        TimerKind.FREE_TIME -> "Your free time has ended."
    }
    // Only fixed messages cross the OS notification boundary, never calendar text.
    val command = if (mac) listOf("/usr/bin/osascript", "-e", "display notification \"$message\" with title \"Time Left\"")
        else listOf("notify-send", "--app-name=Time Left", "--hint=boolean:suppress-sound:true", "Time Left", message)
    thread(isDaemon = true) {
        runCatching { ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start() }
    }
}
