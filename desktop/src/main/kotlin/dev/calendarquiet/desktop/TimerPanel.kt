package dev.calendarquiet.desktop

import com.google.gson.Gson
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import dev.calendarquiet.core.formatCountdown
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.beans.PropertyChangeListener
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

internal enum class PanelMode(private val label: String) {
    TIMERS("During sessions"), ALWAYS("Always"), OFF("Off");
    override fun toString() = label
}

internal enum class PanelAction { NEXT, PLAN, PAUSE, RESUME, EXTEND, STOP, DONE, REMINDER_DONE, SHOW, MINI, OFF, QUIT }

// A closed set of public labels. Never serialize a TimerState or a personal session title.
internal data class PanelFrame(
    val token: Long, val label: String, val status: String, val actions: Map<PanelAction, String>,
) {
    fun action(input: String): PanelAction? = actions.keys.find { input == "$token $it" }
}

internal fun DesktopState.panelFrame(now: Long, token: Long, singleReminder: Boolean = false): PanelFrame? {
    val timer = timers.active
    val done = timers.completed != null
    if (panelMode == PanelMode.OFF || panelMode == PanelMode.TIMERS && timer == null && !done) return null
    val digits = formatCountdown(remaining(now))
    val label = when {
        timer?.isPaused == true -> "Ⅱ $digits"
        timer != null -> digits
        done -> "Done"
        else -> ""
    }
    val phase = when (timer?.kind ?: timers.completed?.kind) {
        TimerKind.FOCUS -> "Focus"
        TimerKind.BREAK -> "Break"
        TimerKind.LONG_BREAK -> "Long break"
        TimerKind.EVENT -> "Event"
        TimerKind.FREE_TIME -> "Free time"
        null -> "Time Left"
    }
    val status = when {
        timer?.isPaused == true -> "$phase paused · $digits"
        timer != null -> "$phase · $digits"
        done -> "$phase complete"
        else -> phase
    }
    val actions = buildMap {
        if (singleReminder) put(PanelAction.REMINDER_DONE, "Done with reminder")
        if (timer == null) {
            val next = when (timers.nextSessionKind) {
                TimerKind.LONG_BREAK -> "long break"
                TimerKind.BREAK -> "break"
                else -> "focus"
            }
            put(PanelAction.NEXT, "Start $next · ${timers.nextSessionMinutes} min")
            put(PanelAction.PLAN, "Focus ${timers.focusMinutes} + rest ${timers.longBreakMinutes} min")
            if (done) put(PanelAction.DONE, "Done for now")
        } else {
            if (timer.isPaused) put(PanelAction.RESUME, "Resume")
            else if (timer.canPause) put(PanelAction.PAUSE, "Pause")
            if (canExtend) put(PanelAction.EXTEND, "+1 min")
            put(PanelAction.STOP, "End session…")
        }
        put(PanelAction.SHOW, "Show Time Left")
        put(PanelAction.MINI, "Mini timer")
        put(PanelAction.OFF, if (mac) "Turn off menu bar timer" else "Turn off panel timer")
        put(PanelAction.QUIT, "Quit Time Left")
    }
    return PanelFrame(token, label, status, actions)
}

internal fun DesktopState.applyPanelAction(command: PanelAction, now: Long): DesktopState = when (command) {
    PanelAction.NEXT -> if (timers.active == null) start(timers.nextSessionKind, now, timers.nextSessionMinutes) else this
    PanelAction.PLAN -> if (timers.active == null) start(TimerKind.FOCUS, now, timers.focusMinutes, timers.longBreakMinutes) else this
    PanelAction.PAUSE -> if (timers.active?.isPaused == false) togglePause(now) else this
    PanelAction.RESUME -> if (timers.active?.isPaused == true) togglePause(now) else this
    PanelAction.EXTEND -> extend()
    PanelAction.DONE -> if (timers.completed != null) reset() else this
    else -> this // Window commands and early termination are handled by TimerWindow.
}

/** Owned by Swing. A helper only draws a status item and echoes a chosen, versioned action. */
internal class TimerPanel(
    private val perform: (PanelAction) -> Unit, private val lost: () -> Unit,
) : AutoCloseable {
    private var frame: PanelFrame? = null
    private var previous: TimerState? = null
    private var token = 0L
    // Keep the occurrence key inside the app. A menu from an older occurrence is stale
    // even if its action label and the running timer are unchanged.
    var reminderKey: String? = null
        private set
    private var helper: PanelHelper? = null
    private var tray: TrayIcon? = null
    private var trayOwner: SystemTray? = null
    private val trayChange = PropertyChangeListener { event ->
        if (event.source === trayOwner && event.newValue == null) {
            close()
            lost()
        }
    }
    private var statusItem: MenuItem? = null
    private var tried = false
    var available = false
        private set

    fun display(state: DesktopState, now: Long, singleReminderKey: String? = null) {
        if (previous != state.timers || reminderKey != singleReminderKey) {
            previous = state.timers
            reminderKey = singleReminderKey
            token++
        }
        val next = state.panelFrame(now, token, singleReminder = reminderKey != null)
        if (frame == next) return
        val old = frame
        frame = next
        if (next == null) {
            close()
            lost()
            return
        }
        if (!tried) {
            tried = true
            val process = PanelHelper { source, input ->
                if (source !== helper) return@PanelHelper
                when (input) {
                    null -> {
                        helper = null
                        available = false
                        frame?.let { renderTray(it, true) }
                        if (!available) lost()
                    }
                    "READY" -> available = true
                    else -> frame?.action(input)?.let(perform)
                }
            }
            helper = process
            process.start()
        }
        helper?.offer(next) ?: renderTray(next, old?.token != next.token)
    }

    private fun renderTray(snapshot: PanelFrame, rebuild: Boolean) {
        if (tray == null && (!rebuild || !SystemTray.isSupported())) return
        val icon = tray ?: runCatching {
            val owner = SystemTray.getSystemTray()
            TrayIcon(logo(64)).apply {
                isImageAutoSize = true
                addActionListener { perform(PanelAction.SHOW) }
                owner.add(this)
                trayOwner = owner
                owner.addPropertyChangeListener("systemTray", trayChange)
            }
        }.getOrNull()?.also { tray = it; available = true } ?: return
        if (rebuild) {
            icon.popupMenu = PopupMenu().apply {
                statusItem = MenuItem(snapshot.status).apply { isEnabled = false }
                add(statusItem)
                snapshot.actions.forEach { (command, label) ->
                    if (command == PanelAction.SHOW || command == PanelAction.OFF) addSeparator()
                    add(MenuItem(label).apply {
                        addActionListener { if (frame?.token == snapshot.token) perform(command) }
                    })
                }
            }
        }
        icon.toolTip = snapshot.status
        statusItem?.label = snapshot.status
    }

    override fun close() {
        frame = null
        token++
        available = false
        tried = false
        helper?.close()
        helper = null
        // After XEmbed host loss getSystemTray() can already throw UnsupportedOperationException.
        trayOwner?.let { owner ->
            owner.removePropertyChangeListener("systemTray", trayChange)
            tray?.let(owner::remove)
        }
        trayOwner = null
        tray = null
        statusItem = null
    }
}

/** Pipes are private to the child. Keep only the newest frame if a native menu stalls. */
private class PanelHelper(private val receive: (PanelHelper, String?) -> Unit) : AutoCloseable {
    private val updates = ArrayBlockingQueue<PanelFrame>(1)
    @Volatile private var closed = false
    @Volatile private var process: Process? = null
    @Volatile private var writer: Thread? = null

    fun offer(next: PanelFrame) {
        updates.poll()
        updates.offer(next)
    }

    private fun send(line: String?) = SwingUtilities.invokeLater { receive(this, line) }

    fun start() = thread(isDaemon = true, name = "Time Left panel") {
        try {
            val command = if (mac) listOf(System.getProperty("timeleft.panel") ?: return@thread)
            else {
                if (System.getenv("DBUS_SESSION_BUS_ADDRESS").isNullOrBlank()) return@thread
                val script = javaClass.getResourceAsStream("/panel.py")?.bufferedReader()?.use { it.readText() }
                    ?: return@thread
                listOf("/usr/bin/python3", "-I", "-c", script)
            }
            val child = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process = child
            if (closed) return@thread
            writer = thread(isDaemon = true, name = "Time Left panel updates") {
                val json = Gson()
                try {
                    child.outputStream.bufferedWriter(Charsets.UTF_8).use { out ->
                        while (!closed) {
                            out.write(json.toJson(updates.take()))
                            out.newLine()
                            out.flush()
                        }
                    }
                } catch (_: InterruptedException) {
                    // The panel is no longer needed.
                } catch (_: IOException) {
                    child.destroy()
                }
            }
            child.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines -> lines.forEach { send(it) } }
        } catch (_: IOException) {
            // Missing or unavailable desktop integration. Swing will try the system tray.
        } finally {
            close()
            send(null)
        }
    }

    override fun close() {
        closed = true
        writer?.interrupt()
        process?.destroy()
    }
}
