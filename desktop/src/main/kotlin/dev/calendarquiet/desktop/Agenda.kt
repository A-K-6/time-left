package dev.calendarquiet.desktop

import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerSuggestions
import java.awt.Component
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.*
import javax.swing.filechooser.FileNameExtensionFilter

internal fun local(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
internal fun time(millis: Long): String = local(millis).format(DateTimeFormatter.ofPattern("HH:mm"))

internal class Agenda(
    private val parent: Component,
    private val state: () -> DesktopState,
    private val savePath: (String?) -> Unit,
    private val until: (TimerKind, String, Long) -> Unit,
    private val shortFocus: (Long) -> Unit,
) {
    private val heading = label("Calendar", 18, strong = true)
    private val open = button("Open .ics") { choose() }
    private val refresh = button("Reload") { load(state().calendarPath) }
    private val remove = button("Remove") { load(null) }
    private val list = panel("insets 0, wrap 1, gapy 8, fillx", "[grow,fill]")
    private val scroll = JScrollPane(list).apply {
        border = null
        viewport.background = white
        verticalScrollBar.unitIncrement = 18
        horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
    }
    val view = panel("insets 0, fill, wrap 1, gapy 10", "[grow,fill]", "[][][grow,fill]").apply {
        add(heading, "split 2, growx")
        add(open)
        add(refresh, "split 2, hidemode 3")
        add(remove, "hidemode 3")
        add(scroll, "wmin 0")
    }

    private var events = emptyList<CalendarEvent>()
    private var loading = false
    private var error = false
    private var reloadAt = Long.MAX_VALUE
    private var rendered: TimerSuggestions? = null
    private var enabled = true
    private var gap = 0
    private var lastDay: java.time.LocalDate? = null

    private fun choose() {
        val picker = JFileChooser().apply {
            dialogTitle = "Choose a local calendar"
            fileFilter = FileNameExtensionFilter("iCalendar (*.ics)", "ics")
            isAcceptAllFileFilterUsed = false
        }
        if (picker.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) load(picker.selectedFile.absolutePath)
    }

    fun load(path: String?) {
        if (loading) return
        val now = System.currentTimeMillis()
        error = false
        events = emptyList()
        rendered = null
        reloadAt = Long.MAX_VALUE
        if (path == null) {
            if (state().calendarPath != null) savePath(null)
            update(now)
            return
        }
        loading = true
        update(now)
        object : SwingWorker<List<CalendarEvent>, Unit>() {
            override fun doInBackground(): List<CalendarEvent> {
                val file = File(path)
                require(file.isFile && file.length() <= 16L * 1024 * 1024)
                return file.inputStream().buffered().use { readCalendar(it, now) }
            }

            override fun done() {
                if (!parent.isDisplayable) return
                val read = runCatching { get() }
                loading = false
                val current = state().calendarPath
                if (read.isSuccess) {
                    if (path != current) savePath(path)
                    if (path == state().calendarPath) events = read.getOrThrow()
                } else if (path != current) {
                    JOptionPane.showMessageDialog(parent, "Choose a readable .ics file up to 16 MB.",
                        "Could not open calendar", JOptionPane.WARNING_MESSAGE)
                    load(current)
                    return
                } else {
                    error = true
                }
                reloadAt = System.currentTimeMillis() + 15 * MINUTE
                rendered = null
                update(System.currentTimeMillis())
            }
        }.execute()
    }

    fun delayUntilChange(now: Long): Long {
        val next = rendered?.next?.start ?: Long.MAX_VALUE
        val currentEnd = rendered?.current?.firstOrNull()?.end ?: Long.MAX_VALUE
        return minOf(next, currentEnd, reloadAt) - now
    }

    fun update(now: Long) {
        val state = state()
        if (now >= reloadAt && !loading) return load(state.calendarPath)
        val canStart = state.timers.active == null
        val today = local(now).toLocalDate()
        if (!canStart && !enabled && rendered != null && delayUntilChange(now) > 0 && today == lastDay) return
        val suggestions = TimerSuggestions.from(events, now)
        val minutes = ((suggestions.freeUntil ?: now) - now).div(MINUTE).toInt()
            .takeIf { canStart && it in 1 until state.timers.focusMinutes } ?: 0
        if (rendered == suggestions && enabled == canStart && gap == minutes && today == lastDay) return
        lastDay = today
        rendered = suggestions
        enabled = canStart
        gap = minutes
        val path = state.calendarPath
        open.isEnabled = !loading
        refresh.isVisible = path != null
        remove.isVisible = path != null
        refresh.isEnabled = !loading
        remove.isEnabled = !loading
        list.removeAll()
        fun note(text: String) = list.add(label(text, 13, muted), "wmin 0")
        when {
            loading -> note("Reading calendar…")
            path == null -> {
                list.add(label("Time between meetings", 15, strong = true), "gaptop 10")
                note("Open a local .ics file to time a meeting")
                note("or focus until your next one.")
            }
            else -> {
                note(File(path).name)
                if (error) note("File unavailable. Reload or choose a file.")
                else if (suggestions.next == null && suggestions.current.isEmpty()) note("No busy events in the next 7 days.")
                fun eventAction(text: String, action: () -> Unit) {
                    list.add(button(text) { action() }.apply { isEnabled = canStart }, "wmin 0")
                }
                for (event in suggestions.current) {
                    list.add(label(event.title, 15, strong = true), "wmin 0")
                    eventAction("Time event until " + endLabel(event.end, now)) {
                        until(TimerKind.EVENT, event.title, event.end)
                    }
                }
                suggestions.next?.let { next ->
                    note("Next · " + endLabel(next.start, now))
                    list.add(label(next.title, 15, strong = true), "wmin 0")
                    if (suggestions.freeUntil != null) {
                        eventAction("Free until " + endLabel(next.start, now)) {
                            until(TimerKind.FREE_TIME, "Free time", next.start)
                        }
                        if (minutes > 0) eventAction("Fit a $minutes min focus") { shortFocus(next.start) }
                    }
                }
            }
        }
        view.revalidate()
        view.repaint()
    }

    private fun endLabel(end: Long, now: Long) = if (local(end).toLocalDate() == local(now).toLocalDate())
        time(end) else local(end).format(DateTimeFormatter.ofPattern("EEE d MMM, HH:mm"))
}
