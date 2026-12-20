package dev.calendarquiet.desktop

import com.formdev.flatlaf.fonts.inter.FlatInterFont
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.hasApprovedSync
import java.awt.*
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.FileChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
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

// A manual launcher click can reach a window even without a panel. This local
// socket accepts no payload or commands. The existing profile lock still owns storage.
private class Launcher(directory: Path) : AutoCloseable {
    private var server: ServerSocketChannel? = null
    private var inode: Any? = null
    // Leave an unrelated file or symlink alone, including during activation.
    private val path by lazy {
        val primary = directory.resolve("activate.sock")
        if (Files.exists(primary, NOFOLLOW_LINKS) && !isSocket(primary)) directory.resolve("activate-1.sock")
        else primary
    }

    private fun isSocket(file: Path) =
        (Files.getAttribute(file, "unix:mode", NOFOLLOW_LINKS) as Int) and 0xF000 == 0xC000

    // macOS and Linux bound sockaddr_un to about 100 bytes. A temporary private
    // alias shortens the lookup only. The socket itself stays in the profile.
    private fun <T> address(use: (UnixDomainSocketAddress) -> T): T {
        if (path.toString().toByteArray().size < 100) return use(UnixDomainSocketAddress.of(path))
        val temp = Files.createTempDirectory(Path.of("/tmp"), "time-left-")
        val alias = temp.resolve("p")
        try {
            Files.createSymbolicLink(alias, path.parent)
            return use(UnixDomainSocketAddress.of(alias.resolve(path.fileName)))
        } finally {
            Files.deleteIfExists(alias)
            Files.delete(temp)
        }
    }

    fun reopen() = runCatching {
        if (!isSocket(path)) return@runCatching false
        val owner = Files.getAttribute(path, "unix:ino", NOFOLLOW_LINKS)
        // A connect can enter the queue before the owner has finished loading.
        // Wait for it to close the connection, as earlier versions also do.
        // If it removed the listener instead, retry ownership of the profile.
        address { endpoint ->
            SocketChannel.open(endpoint).use { client ->
                client.configureBlocking(false)
                Selector.open().use { selector ->
                    client.register(selector, SelectionKey.OP_READ)
                    selector.select(2000) > 0 && owner == Files.getAttribute(path, "unix:ino", NOFOLLOW_LINKS)
                }
            }
        }
    }.getOrDefault(false)

    fun bind(): Boolean {
        return try {
            // A crash can leave a stale socket. Never remove another type of file.
            if (Files.exists(path, NOFOLLOW_LINKS)) {
                if (!isSocket(path)) return false
                Files.delete(path)
            }
            val listener = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
            server = listener
            address { listener.bind(it) }
            inode = Files.getAttribute(path, "unix:ino", NOFOLLOW_LINKS)
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
            true
        } catch (_: Exception) {
            close()
            false
        }
    }

    fun listen(window: TimerWindow) {
        val listener = server ?: return
        thread(isDaemon = true, name = "Time Left launcher") {
            try {
                while (listener.isOpen) {
                    val client = listener.accept()
                    SwingUtilities.invokeLater {
                        try {
                            if (window.isDisplayable) window.showWindow() else close()
                        } finally { runCatching { client.close() } }
                    }
                }
            } catch (_: java.io.IOException) { /* Closed with the profile. */ }
        }
    }

    @Synchronized override fun close() {
        server?.let {
            runCatching {
                if (inode != null && inode == Files.getAttribute(path, "unix:ino", NOFOLLOW_LINKS)) Files.delete(path)
            }
            runCatching { it.close() }
            server = null
            inode = null
        }
    }
}

fun main(args: Array<String>) {
    val background = args.contentEquals(arrayOf(BACKGROUND))
    // Finder may supply a process serial number. Never turn malformed login
    // arguments into a manual launch or an activation of the current owner.
    if (!background && args.isNotEmpty() && !(mac && args.singleOrNull()?.startsWith("-psn_") == true)) return
    System.setProperty("apple.awt.application.name", "Time Left")
    if (mac && background) System.setProperty("apple.awt.UIElement", "true")
    val directory = stateDirectory()
    val launcher = Launcher(directory)
    fun problem() = JOptionPane.showMessageDialog(null,
        "Time Left couldn’t read its saved data. Check file permissions and back up the folder before restoring it.\n$directory",
        "Time Left", JOptionPane.ERROR_MESSAGE)
    val model = try {
        if (background && !Files.isDirectory(directory)) return
        Files.createDirectories(directory)
        val channel = FileChannel.open(directory.resolve("app.lock"), CREATE, WRITE, NOFOLLOW_LINKS)
        try {
            // A manual click may arrive while login is still loading the profile.
            // Retry both activation and ownership in case the quiet launch exits.
            val started = System.nanoTime()
            while (channel.tryLock() == null) {
                if (background || launcher.reopen()) return channel.close()
                if (System.nanoTime() - started >= 6_000_000_000L) {
                    SwingUtilities.invokeLater {
                        JOptionPane.showMessageDialog(null, "Time Left is already running. Check the taskbar or tray.")
                    }
                    return channel.close()
                }
                Thread.sleep(60)
            }
            if (background && (!LoginStartup.current(directory).status().ready ||
                    !hasApprovedSync(directory.toFile()))) return channel.close()
            // A manual open can queue while the desktop loads. A hidden session
            // must be reachable before it starts a panel, recording or sync.
            if (!launcher.bind() && background) return channel.close()
            DesktopModel(StateStore(directory)) { launcher.close(); channel.close() }
        } catch (e: Exception) {
            launcher.close()
            channel.close()
            throw e
        }
    } catch (_: Exception) {
        if (!background) SwingUtilities.invokeLater { problem() }
        return
    }
    SwingUtilities.invokeLater {
        try {
            FlatInterFont.installBasic()
            FlatInterFont.installSemiBold()
            installAppearance(model.initial.dark)
            val window = TimerWindow(model, enablePanel = true, background = background)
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
            // Keep the frame displayable for AWT and launcher activation without mapping it.
            if (background) window.addNotify() else window.showWindow()
            launcher.listen(window)
        } catch (_: Exception) {
            model.close()
            if (!background) problem()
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
