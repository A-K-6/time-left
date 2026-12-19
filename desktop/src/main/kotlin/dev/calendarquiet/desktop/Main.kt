package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatLightLaf
import com.formdev.flatlaf.fonts.inter.FlatInterFont
import dev.calendarquiet.core.TimerKind
import java.awt.*
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import javax.swing.*
import javax.swing.plaf.FontUIResource
import kotlin.concurrent.thread

internal val mac = System.getProperty("os.name").startsWith("Mac")

private fun stateDirectory(): Path {
    val home = Path.of(System.getProperty("user.home"))
    if (mac) return home.resolve("Library/Application Support/Time Left")
    val base = System.getenv("XDG_STATE_HOME")?.let { Path.of(it) }?.takeIf { it.isAbsolute }
    return (base ?: home.resolve(".local/state")).resolve("time-left")
}

fun main() {
    System.setProperty("apple.awt.application.name", "Time Left")
    val directory = stateDirectory()
    fun problem() = JOptionPane.showMessageDialog(null,
        "Time Left couldn’t read its saved data. Check file permissions and back up the folder before restoring it.\n$directory",
        "Time Left", JOptionPane.ERROR_MESSAGE)
    val model = try {
        Files.createDirectories(directory)
        val channel = FileChannel.open(directory.resolve("app.lock"), CREATE, WRITE)
        try {
            if (channel.tryLock() == null) {
                channel.close()
                SwingUtilities.invokeLater {
                    JOptionPane.showMessageDialog(null, "Time Left is already running. Check the taskbar or tray.")
                }
                return
            }
            DesktopModel(StateStore(directory)) { channel.close() }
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
            FlatLightLaf.setup()
            UIManager.put("defaultFont", FontUIResource(face(14)))
            UIManager.put("Component.borderColor", line)
            UIManager.put("Component.focusColor", green)
            UIManager.put("Button.default.background", green)
            UIManager.put("Button.default.foreground", white)
            UIManager.put("Button.default.focusedBackground", green)
            UIManager.put("Button.default.hoverBackground", green.darker())
            UIManager.put("Button.default.pressedBackground", ink)
            val window = TimerWindow(model)
            if (mac && Desktop.isDesktopSupported()) {
                Desktop.getDesktop().addAppEventListener(java.awt.desktop.AppReopenedListener {
                    window.showWindow()
                })
            }
            window.showWindow()
        } catch (_: Exception) {
            model.close()
            problem()
        }
    }
}

internal fun createTray(open: () -> Unit, quit: () -> Unit): TrayIcon? {
    if (!SystemTray.isSupported()) return null
    val menu = PopupMenu().apply {
        add(MenuItem("Show Time Left").apply { addActionListener { open() } })
        addSeparator()
        add(MenuItem("Quit").apply { addActionListener { quit() } })
    }
    val icon = TrayIcon(logo(64), "Time Left", menu).apply {
        isImageAutoSize = true
        addActionListener { open() }
    }
    return try {
        SystemTray.getSystemTray().add(icon)
        icon
    } catch (_: AWTException) {
        null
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
