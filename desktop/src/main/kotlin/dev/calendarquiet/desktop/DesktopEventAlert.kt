package dev.calendarquiet.desktop

import java.awt.Toolkit
import java.io.IOException
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal enum class ReminderAction { DONE, OPEN }

/** No occurrence identifier or calendar text is passed to the OS or its helper. */
internal object DesktopEventAlert {
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private fun startTime(start: Long) = local(start).format(clock)

    fun command(mac: Boolean, start: Long?): List<String> {
        val message = if (start == null) "Calendar reminders · Open Time Left for details"
            else "Calendar reminder · ${startTime(start)}"
        return if (mac)
            listOf("/usr/bin/osascript", "-e", "display notification \"$message\" with title \"Time Left\"")
        else
            listOf("notify-send", "--app-name=Time Left", "--hint=boolean:suppress-sound:true", "Time Left", message)
    }

    fun helperCommand(start: Long?): List<String> {
        val script = javaClass.getResourceAsStream("/reminder.py")?.bufferedReader()?.use { it.readText() }
            ?: throw IOException("Missing reminder helper")
        return listOf("/usr/bin/python3", "-I", "-c", script, start?.let(::startTime).orEmpty())
    }

    fun show(start: Long?, sound: Boolean, receive: (ReminderAction) -> Unit): AutoCloseable {
        if (sound) Toolkit.getDefaultToolkit().beep()
        val worker = thread(isDaemon = true, name = "calendar-reminder") {
            try {
                if (!mac && linuxNotification(start, receive)) return@thread
                if (Thread.currentThread().isInterrupted) return@thread
                val child = ProcessBuilder(command(mac, start)).redirectError(ProcessBuilder.Redirect.DISCARD)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                try { child.waitFor(8, TimeUnit.SECONDS) }
                finally { if (child.isAlive) child.destroyForcibly() }
            } catch (_: InterruptedException) {
                // Withdrawn by the owner.
            } catch (_: IOException) {
                // The in-app card is still available on return.
            }
        }
        return AutoCloseable { worker.interrupt() }
    }

    /** Only fall back if the helper couldn't start or explicitly reported no delivery attempt. */
    private fun linuxNotification(start: Long?, receive: (ReminderAction) -> Unit): Boolean {
        val child = try {
            ProcessBuilder(helperCommand(start)).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (_: IOException) { return false }
        try {
            val status = child.waitFor()
            if (status == 69) return false
            if (status == 0 && start != null) {
                when (child.inputStream.bufferedReader().use { it.readLine() }) {
                    "done" -> receive(ReminderAction.DONE)
                    "default" -> receive(ReminderAction.OPEN)
                }
            }
            return true
        } finally {
            // EOF asks the helper to withdraw its notification. Never wait for D-Bus on Swing.
            if (child.isAlive) {
                runCatching { child.outputStream.close() }
                try { child.waitFor(5, TimeUnit.SECONDS) }
                finally { if (child.isAlive) child.destroyForcibly() }
            }
        }
    }
}
