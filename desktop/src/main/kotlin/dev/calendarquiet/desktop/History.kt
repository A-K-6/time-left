package dev.calendarquiet.desktop

import com.google.gson.JsonParser
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.UsageHistory
import java.awt.Dimension
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.swing.*

internal fun gnomeUsage(json: String, from: Long, until: Long): Long? {
    val history = UsageHistory(from, until)
    var last = 0L
    for (element in JsonParser.parseString(json).asJsonArray) {
        val row = element.asJsonObject
        val time = Math.multiplyExact(row["wallTimeSecs"].asLong, 1000L)
        val state = row["newState"].asInt
        require(time >= last && state in 0..1 && row["oldState"].asInt == 1 - state)
        last = time
        history.transition("session", time, state == 1)
    }
    return history.totals()["session"]
}

private fun screenTime(day: LocalDate): List<Pair<String, Long>> {
    val start = day.midnight()
    val end = minOf(day.plusDays(1).midnight(), System.currentTimeMillis())
    val home = Path.of(System.getProperty("user.home"))
    if (!mac) {
        val base = System.getenv("XDG_DATA_HOME")?.let { Path.of(it) }?.takeIf { it.isAbsolute }
            ?: home.resolve(".local/share")
        val file = base.resolve("gnome-shell/session-active-history.json")
        if (!Files.isRegularFile(file)) return emptyList()
        require(Files.size(file) < 16 * 1024 * 1024)
        val duration = gnomeUsage(Files.readString(file), start, end) ?: return emptyList()
        return listOf("GNOME active time" to duration)
    }

    // Only read already accessible, local app intervals. No TCC changes, copies or raw exports.
    val db = home.resolve("Library/Application Support/Knowledge/knowledgeC.db")
    if (!Files.isReadable(db)) return emptyList()
    val from = start / 1000 - 978307200L
    val until = end / 1000 - 978307200L
    val query = """
        SELECT ZVALUESTRING AS app,
               CAST(SUM(MIN(ZENDDATE,$until) - MAX(ZSTARTDATE,$from)) * 1000 AS INTEGER) AS ms
        FROM ZOBJECT JOIN ZSOURCE ON ZOBJECT.ZSOURCE = ZSOURCE.Z_PK
        WHERE ZSTREAMNAME='/app/usage' AND ZVALUESTRING IS NOT NULL AND ZSOURCE.ZDEVICEID IS NULL
          AND ZENDDATE > $from AND ZSTARTDATE < $until AND ZENDDATE > ZSTARTDATE
        GROUP BY ZVALUESTRING ORDER BY ms DESC LIMIT 20
    """.trimIndent()
    val json = localOutput(listOf("/usr/bin/sqlite3", "-init", "/dev/null", "-readonly", "-json",
        db.toString(), query), "", 5)
    if (json.isBlank()) return emptyList()
    return JsonParser.parseString(json).asJsonArray.map { it.asJsonObject.let { row ->
        row["app"].asString to row["ms"].asLong
    } }
}

internal fun showHistory(
    parent: JFrame,
    usage: (LocalDate) -> List<Pair<String, Long>> = ::screenTime,
    completions: () -> List<Long>,
) {
    var today = LocalDate.now()
    var dates = (0L..29L).map { today.minusDays(it) }
    fun labels() = dates.map { it.format(DateTimeFormatter.ofPattern("EEE, d MMM")) }.toTypedArray()
    val picker = JComboBox(labels())
    val count = label("", 20, strong = true)
    val times = JTextArea(2, 25).apply {
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        isOpaque = false
        foreground = muted
    }
    val rows = panel("insets 0, wrap 2, gap 8, fillx", "[grow,fill][]")
    val read = button(if (mac) "Read app usage" else "Read screen time") {}
    fun selected() = dates[picker.selectedIndex]
    var optedIn = false
    var worker: SwingWorker<List<Pair<String, Long>>, Unit>? = null
    fun update() {
        val sessions = completions().filter { local(it).toLocalDate() == selected() }
        count.text = if (sessions.size == 1) "1 completed focus" else "${sessions.size} completed focuses"
        times.text = if (sessions.isEmpty()) "No saved sessions for this day."
            else "Finished at " + sessions.joinToString("   ", transform = ::time)
        if (!optedIn || worker != null) return
        val day = selected()
        read.isEnabled = false
        worker = object : SwingWorker<List<Pair<String, Long>>, Unit>() {
            override fun doInBackground() = usage(day)
            override fun done() {
                if (isCancelled || worker !== this) return
                worker = null
                if (day != selected()) return update()
                read.isEnabled = true
                rows.removeAll()
                val values = runCatching { get() }.getOrNull()
                if (values.isNullOrEmpty()) rows.add(label(if (mac) "No readable history. Check Mac Screen Time."
                    else "No readable GNOME history for this day.", 13, muted), "span 2")
                else for ((name, ms) in values) {
                    rows.add(label(name).apply { toolTipText = name }, "wmin 0")
                    rows.add(label(if (ms < MINUTE) "<1 min" else "${ms / MINUTE} min", strong = true))
                }
                rows.revalidate()
                rows.repaint()
            }
        }.also { it.execute() }
    }
    picker.addActionListener {
        rows.removeAll()
        rows.revalidate()
        rows.repaint()
        update()
    }
    read.addActionListener {
        optedIn = true
        read.text = "Refresh · updates every minute while open"
        update()
    }
    update()
    val view = panel("insets 10, wrap, gapy 10, fillx", "[grow,fill]").apply {
        add(picker)
        add(count)
        add(JScrollPane(times).apply { border = null; viewport.isOpaque = false }, "h 52!")
        add(JSeparator())
        add(label(if (mac) "Existing Mac app records may differ from Screen Time."
            else "GNOME records active time without per-app totals.", 13, muted))
        add(read)
        add(JScrollPane(rows).apply { border = null; preferredSize = Dimension(390, 175) })
    }
    val dialog = JOptionPane(view, JOptionPane.PLAIN_MESSAGE).createDialog(parent, "Time history")
    fun refresh() {
        if (!dialog.isShowing || parent.extendedState and JFrame.ICONIFIED != 0) return
        val now = LocalDate.now()
        if (today != now) {
            val day = if (selected() == today) now else selected()
            today = now
            dates = (0L..29L).map { today.minusDays(it) }
            picker.model = DefaultComboBoxModel(labels())
            picker.selectedIndex = dates.indexOf(day).coerceAtLeast(0)
        }
        update()
    }
    val timer = Timer(MINUTE.toInt()) { refresh() }
    dialog.addWindowListener(object : WindowAdapter() {
        override fun windowActivated(e: WindowEvent) = refresh()
    })
    timer.start()
    try {
        dialog.isVisible = true
    } finally {
        timer.stop()
        worker?.cancel(true)
        dialog.dispose()
    }
}
