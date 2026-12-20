package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import com.google.gson.JsonParser
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageHistory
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
        GROUP BY ZVALUESTRING ORDER BY ms DESC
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
    recorder: ForegroundRecorder? = null,
    completions: () -> List<Long>,
) = DayReview(parent, usage, recorder, completions).open()

internal fun JDialog.showReview(width: Int, height: Int) {
    defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
    rootPane.registerKeyboardAction({ dispose() }, KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW)
    pack()
    fit(width, height, 540, 520)
    setLocationRelativeTo(owner)
    isVisible = true
}

private class DayReview(
    parent: JFrame,
    private val usage: (LocalDate) -> List<Pair<String, Long>>,
    private val recorder: ForegroundRecorder?,
    private val completions: () -> List<Long>,
) : JDialog(parent, "Day review", true) {
    private var today = LocalDate.now()
    private var dates = (0L..29L).map { today.minusDays(it) }
    private fun labels() = dates.mapIndexed { i, day ->
        val prefix = when (i) { 0 -> "Today · "; 1 -> "Yesterday · "; else -> "" }
        prefix + day.format(DateTimeFormatter.ofPattern(if (i < 2) "d MMM yyyy" else "EEE, d MMM yyyy"))
    }.toTypedArray()
    private val date = JComboBox(labels()).apply { accessibleContext.accessibleName = "Review date" }
    private val selected get() = dates[date.selectedIndex.coerceAtLeast(0)]
    private val device = JComboBox<String>().apply {
        isVisible = false
        accessibleContext.accessibleName = "Device"
        renderer = ListCellRenderer { _, value, _, selected, _ ->
            label(value.orEmpty()).apply {
                border = BorderFactory.createEmptyBorder(4, 8, 4, 8)
                background = if (selected) tint else surface
                isOpaque = true
            }
        }
    }
    private val status = paragraph("").apply {
        addPropertyChangeListener("text") { toolTipText = text }
    }
    private val guidance = label("", 13, muted)
    private val screen = label("—", 21, accent, true)
    private val distracting = label("—", 21, ink, true)
    private val distractingSites = label("—", 21, ink, true)
    private val focus = label("", 14, ink, true)
    private val times = JTextArea(2, 25).apply {
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        isOpaque = false
        font = face(13)
        foreground = muted
    }
    private val focusHistory = panel("insets 8 0 0 0, gapx 10, fillx", "[][0:0,grow,fill]").apply {
        border = BorderFactory.createMatteBorder(1, 0, 0, 0, line)
        add(focus.apply { icon = Symbol.CHART; iconTextGap = 8 })
        add(verticalScroll(times), "h 38!, wmin 0")
    }
    private val apps = verticalScroll(JPanel())
    private val sites = verticalScroll(JPanel())
    private val tabs = JTabbedPane().apply {
        background = surface
        foreground = muted
        font = face(14, true)
        putClientProperty(FlatClientProperties.TABBED_PANE_TAB_AREA_ALIGNMENT, "fill")
        putClientProperty(FlatClientProperties.TABBED_PANE_TAB_WIDTH_MODE, "equal")
        putClientProperty(FlatClientProperties.TABBED_PANE_SHOW_CONTENT_SEPARATOR, false)
        putClientProperty(FlatClientProperties.STYLE,
            "tabHeight: 40; tabArc: 22; tabSelectionHeight: 0; selectedInsets: 2,2,2,2; " +
            "selectedBackground: \$TimeLeft.TINT; selectedForeground: \$TimeLeft.ACCENT; " +
            "hoverColor: \$TimeLeft.HOVER; focusColor: \$TimeLeft.ACCENT; focusForeground: \$TimeLeft.SURFACE")
    }
    private val rows = column("insets 0, wrap 2, gap 8, fillx", "[grow,fill][]")
    private val read = button(if (mac) "Read app usage" else "Read screen time") { optedIn = true; readSystem() }
    private var optedIn = false
    private var worker: SwingWorker<List<Pair<String, Long>>, Unit>? = null
    private var reports = emptyList<ScreenDay>()
    private var current: ScreenDay? = null
    private var changing = false
    private var revision = 0
    private var deviceId: String? = null

    private fun settings() {
        recordingSettings(this, recorder ?: return)
        loadReports()
        date.requestFocusInWindow()
    }

    fun open() {
        val system = panel("insets 12 0 0 0, fill, wrap, gapy 8", "[grow,fill]", "[][][][grow,fill]").apply {
            add(label(if (mac) "Local app records may differ from Mac Screen Time."
                else "GNOME records active time without per-app totals.", 14, ink, true))
            add(paragraph("Read here only. Time Left never saves or shares these records."), "wmin 0, hmin 34")
            add(read, "align left")
            add(verticalScroll(rows))
        }
        val header = panel("insets 0, fillx, gap 8, wrap 2, hidemode 3", "[grow,fill][]").apply {
            add(label("Day review", 22, strong = true))
            add(date, "h 38!, wmin 0")
            if (recorder != null) add(device, "span, growx, h 36!, wmin 0")
        }
        val review = Column(net.miginfocom.swing.MigLayout("insets 18 22 0 22, fill, wrap, gapy 12, hidemode 3",
            "[grow,fill]", "[][][][grow,fill][]")).apply {
            background = surface
            isOpaque = true
            add(header, "wmin 0")
            if (recorder != null) {
                add(panel("insets 12 14, fillx, gap 12", "[grow,fill,sg]".repeat(3)).apply {
                    background = paper
                    isOpaque = true
                    putClientProperty(FlatClientProperties.STYLE, "arc: 24")
                    fun metric(title: String, value: JLabel) = panel("insets 0, wrap, gapy 3", "[grow,fill]").apply {
                        add(label(title, 13, muted, true), "wmin 0")
                        add(value, "hmin 30, wmin 0")
                    }
                    add(metric("Screen time", screen))
                    add(metric("Distracting apps", distracting))
                    add(metric("Distracting sites", distractingSites))
                })
                add(guidance, "wmin 0")
                tabs.addTab("Apps", apps)
                tabs.addTab("Sites", sites)
                tabs.addTab("System history", system)
                add(tabs, "h 230:230:, wmin 0")
            } else add(system, "cell 0 3, grow, hmin 80")
            add(focusHistory)
        }
        // On a short display keep Done and recording status reachable while the report scrolls.
        contentPane = panel("insets 0, fill, wrap, gapy 0", "[grow,fill]", "[grow,fill][]").apply {
            isOpaque = true
            background = surface
            add(verticalScroll(review), "hmin 0, wmin 0")
            add(panel("insets 8 22 14 22, fillx", "[][grow,fill][]").apply {
                if (recorder != null) add(button("Recording & privacy") { settings() }.quiet().withSymbol(Symbol.LOCK))
                add(status, "growx, wmin 0")
                add(button("Done") { dispose() })
            })
        }
        date.addActionListener {
            if (!changing) {
                rows.removeAll()
                rows.repaint()
                refresh()
            }
        }
        tabs.addChangeListener {
            updateGuidance()
            if (tabs.selectedIndex == 2 && optedIn) readSystem()
        }
        device.addActionListener {
            if (!changing) {
                val report = reports.getOrNull(device.selectedIndex)
                deviceId = report?.deviceId
                showReport(report)
            }
        }
        val timer = Timer(MINUTE.toInt()) { if (isShowing) refresh() }
        val activity = Timer(2000) {
            if (current?.local == true && recorder != null) status.text = recordingStatus(recorder)
        }
        addWindowListener(object : WindowAdapter() {
            override fun windowActivated(e: WindowEvent) { if (isShowing) refresh() }
        })
        refresh()
        timer.start()
        activity.start()
        try { showReview(720, 720) } finally {
            activity.stop()
            timer.stop()
            worker?.cancel(true)
            dispose()
        }
    }

    private fun refresh() {
        val now = LocalDate.now()
        if (today != now) {
            val day = if (selected == today) now else selected
            today = now
            dates = (0L..29L).map { today.minusDays(it) }
            changing = true
            date.model = DefaultComboBoxModel(labels())
            date.selectedIndex = dates.indexOf(day).coerceAtLeast(0)
            changing = false
        }
        val sessions = completions().filter { local(it).toLocalDate() == selected }
        focus.text = if (sessions.size == 1) "1 focus session completed" else "${sessions.size} focus sessions completed"
        times.text = if (sessions.isEmpty()) "No saved sessions for this day."
            else "Finished at " + sessions.joinToString("   ", transform = ::time)
        times.caretPosition = 0
        if (optedIn && (recorder == null || tabs.selectedIndex == 2)) readSystem()
        loadReports()
    }

    private fun loadReports() {
        val source = recorder ?: return
        val request = ++revision
        if (current?.date != selected) {
            status.text = "Loading…"
            device.isEnabled = false
            showReport(null)
        }
        source.reports(selected).whenComplete { values, error ->
            SwingUtilities.invokeLater {
                if (request != revision || !isDisplayable) return@invokeLater
                reports = values.orEmpty()
                val index = reports.indexOfFirst { it.deviceId == deviceId }.coerceAtLeast(0)
                val names = reports.map { it.deviceName }
                changing = true
                device.model = DefaultComboBoxModel(names.toTypedArray())
                if (names.isNotEmpty()) device.selectedIndex = index
                device.isVisible = names.size > 1 || reports.singleOrNull()?.local == false
                device.isEnabled = names.size > 1
                changing = false
                showReport(reports.getOrNull(index))
                if (error != null) status.text = "Couldn’t load screen time."
            }
        }
    }

    private fun updateGuidance() {
        val entries = if (tabs.selectedIndex == 0) current?.apps else current?.sites
        guidance.text = when {
            tabs.selectedIndex == 2 -> "System history is separate from the totals above."
            entries.isNullOrEmpty() -> "Site time overlaps browser time."
            else -> "Site time overlaps browser time. Mark distractions below."
        }
    }

    private fun showReport(day: ScreenDay?) {
        val source = recorder ?: return
        val keepPosition = current?.deviceId == day?.deviceId && current?.date == day?.date
        current = day
        updateGuidance()
        screen.text = usageDuration(day?.screenMs)
        distracting.text = usageDuration(day?.takeIf { it.apps.isNotEmpty() }?.distractingMs)
        distractingSites.text = usageDuration(day?.takeIf { it.sites.isNotEmpty() }?.distractingSiteMs)
        device.toolTipText = day?.deviceName
        val here = day?.local != false
        focusHistory.isVisible = here
        if (!here && tabs.selectedIndex == 2) tabs.selectedIndex = 0
        tabs.setEnabledAt(2, here)
        for ((i, scroll) in listOf(apps, sites).withIndex()) {
            val site = i == 1
            val entries = if (site) day?.sites else day?.apps
            val title = if (site) "Sites" else "Apps"
            tabs.setTitleAt(i, if (entries.isNullOrEmpty()) title else "$title  ·  ${entries.size}")
            val position = scroll.viewport.viewPosition
            val previous = scroll.viewport.view as? JTable
            val table = if (day == null || entries.isNullOrEmpty()) null else
                usageRows(day, site, source.log::isMarked) { id, web, value ->
                    source.edit { mark(id, web, value) }.whenComplete { _, failure ->
                        SwingUtilities.invokeLater {
                            if (!isDisplayable) return@invokeLater
                            loadReports()
                            if (failure != null) JOptionPane.showMessageDialog(this, "Couldn’t save this mark.")
                        }
                    }
                }
            scroll.setColumnHeaderView(table?.tableHeader)
            scroll.setViewportView(table ?: emptyListView(day, site))
            if (keepPosition) {
                if (table != null && previous?.hasFocus() == true && previous.selectedRow in 0 until table.rowCount) {
                    table.changeSelection(previous.selectedRow, previous.selectedColumn.coerceAtLeast(0), false, false)
                    table.requestFocusInWindow()
                }
                scroll.viewport.viewPosition = position
            }
        }
        if (day != null) status.text = if (here) {
            recordingStatus(source)
        } else "Device report · Updated " + local(day.updatedAt).format(DateTimeFormatter.ofPattern("d MMM, HH:mm"))
    }

    private fun recordingStatus(source: ForegroundRecorder) = source.status + "  ·  " + siteStatus(source.log)

    private fun emptyListView(day: ScreenDay?, site: Boolean): JPanel {
        val view = column("insets 10, wrap, gapy 6, fill, aligny center", "[grow,center]")
        val log = recorder?.log ?: return view
        if (day == null) return view
        val kind = if (site) "site" else "app"
        view.add(label("No $kind time for this day", 16, strong = true))
        if (day.local && day.date == today && !(if (site) log.sitesEnabled else log.monitoring)) {
            view.add(label(if (site) "Connect your browser to see daily time by domain."
                else "Record time by app while Time Left is running.", 13, muted))
            view.add(button("Set up $kind recording") { settings() })
        }
        return view
    }

    private fun readSystem() {
        if (worker != null || current?.local == false || recorder != null && tabs.selectedIndex != 2) return
        val day = selected
        read.isEnabled = false
        read.text = "Refresh · updates every minute while open"
        worker = object : SwingWorker<List<Pair<String, Long>>, Unit>() {
            override fun doInBackground() = usage(day)
            override fun done() {
                if (isCancelled || worker !== this) return
                worker = null
                read.isEnabled = true
                if (day != selected) return readSystem()
                rows.removeAll()
                val values = runCatching { get() }.getOrNull()
                if (values.isNullOrEmpty()) rows.add(label(if (mac) "No readable history. Check Mac Screen Time."
                    else "No readable GNOME history for this day.", 13, muted), "span 2")
                else for ((name, ms) in values) {
                    rows.add(label(name).apply { toolTipText = name }, "wmin 0")
                    rows.add(label(usageDuration(ms), strong = true))
                }
                rows.revalidate()
                rows.repaint()
            }
        }.also { it.execute() }
    }
}
