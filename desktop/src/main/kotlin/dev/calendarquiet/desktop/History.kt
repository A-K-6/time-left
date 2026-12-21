package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.formatUsage
import java.awt.Dimension
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.swing.*

internal fun showHistory(
    parent: JFrame,
    usage: SystemHistory = SystemHistory(),
    recorder: ForegroundRecorder? = null,
    completions: () -> List<Long>,
) = DayReview(parent, usage, recorder, completions).open()

internal fun JDialog.showReview(width: Int, height: Int, canClose: () -> Boolean = { true }) {
    defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
    fun dismiss() { if (canClose()) dispose() }
    addWindowListener(object : WindowAdapter() {
        override fun windowClosing(e: WindowEvent) = dismiss()
    })
    rootPane.registerKeyboardAction({ dismiss() }, KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW)
    pack()
    fit(width, height, 540, 520)
    setLocationRelativeTo(owner)
    isVisible = true
}

private class DayReview(
    parent: JFrame,
    usage: SystemHistory,
    private val recorder: ForegroundRecorder?,
    private val completions: () -> List<Long>,
) : JDialog(parent, "Day review", true) {
    private data class DeviceChoice(val id: String?, val name: String) {
        override fun toString() = name
    }
    private data class EmptyReport(val title: String, val setupHint: String? = null, val latest: LocalDate? = null)

    private val fullDate = DateTimeFormatter.ofPattern("EEE, d MMM yyyy")
    private val shortDate = DateTimeFormatter.ofPattern("d MMM yyyy")
    private var today = LocalDate.now()
    private var selected = today
    private var dates = emptyList<LocalDate>()
    private val date = JComboBox<String>().apply { accessibleContext.accessibleName = "Review date" }
    private val device = JComboBox<DeviceChoice>().apply {
        isVisible = false
        accessibleContext.accessibleName = "Device"
        renderer = ListCellRenderer { _, value, _, selected, _ ->
            label(value?.name ?: "Choose a device").apply {
                border = BorderFactory.createEmptyBorder(4, 8, 4, 8)
                background = if (selected) tint else surface
                isOpaque = true
            }
        }
    }
    private val status = paragraph("").apply {
        addPropertyChangeListener("text") { toolTipText = text }
    }
    private val guidance = paragraph("")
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
    private val emptyReports = mutableMapOf<JScrollPane, EmptyReport>()
    private val tabs = JTabbedPane().apply {
        minimumSize = Dimension(0, ui(188))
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
    private var reports = emptyList<ScreenDay>()
    private var current: ScreenDay? = null
    private var changing = false
    private var revision = 0
    private var loading = false
    // Null means the user chose this computer. An absent peer stays selected until they switch.
    private var deviceId: String? = null
    private val system = SystemHistoryView(usage,
        { selected.takeIf { deviceId == null && (recorder == null || tabs.selectedIndex == 2) } },
        if (recorder == null) null else ({ tabs.selectedIndex = 0 }),
    )

    private fun settings() {
        recordingSettings(this, recorder ?: return)
        if (!isDisplayable) return
        loadReports()
        date.requestFocusInWindow()
    }

    private fun selectBrowser() {
        val source = recorder ?: return
        val chosen = chooseBrowser(this, source) ?: return
        source.edit { chooseBrowser(chosen.key) }.whenComplete { _, failure ->
            SwingUtilities.invokeLater {
                if (!isDisplayable) return@invokeLater
                if (failure != null) JOptionPane.showMessageDialog(this, "Couldn’t save this browser choice.")
                loadReports()
            }
        }
    }

    fun open() {
        updateDates()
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
                        fun fitValue() {
                            val large = face(21, true)
                            value.font = if (value.getFontMetrics(large).stringWidth(value.text) <= value.width)
                                large else face(16, true)
                        }
                        value.addComponentListener(object : ComponentAdapter() {
                            override fun componentResized(e: ComponentEvent) = fitValue()
                        })
                        value.addPropertyChangeListener("text") { fitValue() }
                        add(label(title, 13, muted, true).apply { labelFor = value }, "wmin 0")
                        add(value, "hmin 30, wmin 0")
                    }
                    add(metric("Screen time", screen))
                    add(metric("Distracting apps", distracting))
                    add(metric("Distracting sites", distractingSites))
                })
                add(guidance, "wmin 0")
                tabs.addTab("Apps", apps)
                tabs.addTab("Sites", sites)
                tabs.addTab("System history", system.view)
                add(tabs, "h min:min:, wmin 0")
            } else {
                add(paragraph("Time Left never saves or shares system history."), "wmin 0")
                add(system.view, "cell 0 3, grow, hmin 120")
            }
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
                selected = dates.getOrNull(date.selectedIndex) ?: return@addActionListener
                system.clear()
                refresh()
            }
        }
        tabs.addChangeListener {
            // On short displays scroll the review, keeping the setup instructions together.
            tabs.minimumSize = Dimension(0, ui(if (tabs.selectedIndex == 2) 268 else 188))
            updateGuidance()
            if (tabs.selectedIndex == 2) system.refresh() else system.clear()
        }
        device.addActionListener {
            if (!changing) {
                val choice = device.selectedItem as? DeviceChoice ?: return@addActionListener
                deviceId = choice.id
                updateDates()
                system.clear()
                showReport(selectedReport())
                refresh()
            }
        }
        val timer = Timer(MINUTE.toInt()) { if (isShowing) refresh(periodic = true) }
        val activity = Timer(2_000) {
            if (isShowing && !loading) {
                if (today != LocalDate.now() && !date.isPopupVisible) refresh()
                else loadReports(live = true)
            }
        }
        addWindowListener(object : WindowAdapter() {
            override fun windowActivated(e: WindowEvent) { if (isShowing) refresh() }
        })
        refresh()
        timer.start()
        if (recorder != null) activity.start()
        try { showReview(720, 720) } finally {
            activity.stop()
            timer.stop()
            system.clear()
            dispose()
        }
    }

    private fun selectedReport() = reports.firstOrNull {
        it.date == selected && if (deviceId == null) it.local else it.deviceId == deviceId
    }

    private inline fun <reified T> JComboBox<T>.options(values: List<T>, index: Int) {
        // Replacing an open combo model resets the user's highlighted row.
        if (isPopupVisible) return
        changing = true
        try {
            if (itemCount != values.size || values.indices.any { getItemAt(it) != values[it] }) {
                model = DefaultComboBoxModel(values.toTypedArray())
            }
            if (selectedIndex != index) selectedIndex = index
        } finally {
            changing = false
        }
    }

    private fun updateDates() {
        if (date.isPopupVisible) return
        val recent = (0L..29L).map { today.minusDays(it) }
        val saved = selectedReport()?.availableDates.orEmpty()
        if (deviceId == null) selected = selected.coerceIn(recent.last(), today)
        dates = if (deviceId == null) recent else (recent + saved + selected).distinct().sortedDescending()
        val labels = dates.map { day ->
            when {
                deviceId != null -> day.format(fullDate) + if (day in saved) " · Saved" else ""
                day == today -> "Today · " + day.format(shortDate)
                day == today.minusDays(1) -> "Yesterday · " + day.format(shortDate)
                else -> day.format(fullDate)
            }
        }
        date.options(labels, dates.indexOf(selected))
    }

    private fun refresh(periodic: Boolean = false) {
        val now = LocalDate.now()
        if (today != now && !date.isPopupVisible) {
            if (deviceId == null && selected == today) selected = now
            today = now
            updateDates()
            system.clear()
        }
        if (deviceId == null) {
            val sessions = completions().filter { local(it).toLocalDate() == selected }
            focus.text = if (sessions.size == 1) "1 focus session completed" else "${sessions.size} focus sessions completed"
            val text = if (sessions.isEmpty()) "No saved sessions for this day."
                else "Finished at " + sessions.joinToString("   ", transform = ::time)
            if (times.text != text) {
                times.text = text
                times.caretPosition = 0
            }
            system.refresh(periodic)
        }
        loadReports()
    }

    private fun loadReports(live: Boolean = false) {
        val source = recorder ?: return
        val request = ++revision
        loading = true
        if (!live && current?.date != selected) showReport(null)
        source.reports(selected).whenComplete { values, error ->
            SwingUtilities.invokeLater {
                if (request != revision || !isDisplayable) return@invokeLater
                loading = false
                if (error != null) {
                    if (deviceId != null) showReport(null)
                    status.text = "Couldn’t load screen time."
                    return@invokeLater
                }
                reports = values
                val choices = reports.map { DeviceChoice(if (it.local) null else it.deviceId, it.deviceName) }
                device.options(choices, choices.indexOfFirst { it.id == deviceId })
                device.isVisible = choices.size > 1 || deviceId != null
                updateDates()
                showReport(selectedReport(), live)
            }
        }
    }

    private fun updateGuidance() {
        guidance.text = when (tabs.selectedIndex) {
            2 -> "Totals above exclude this preview. Time Left never saves or shares it."
            1 -> if (deviceId == null && recorder?.log?.browserProfile != null) {
                recorder.log.browserReadTime() + " · Browser totals stay local and can overlap app time."
            } else "Site time can overlap browser time. Marked sites have a separate total."
            else -> "When apps share the screen, their total can exceed screen time."
        }
    }

    private fun showReport(day: ScreenDay?, live: Boolean = false) {
        val source = recorder ?: return
        val here = deviceId == null
        val message = when {
            day == null && loading -> "Loading…"
            day == null -> "Report unavailable. Choose a device."
            !source.log.settingsAvailable -> "Recording settings unavailable"
            day.unreadable -> "Report unavailable"
            here -> source.status + "  ·  " + source.siteStatus()
            day.updatedAt == 0L -> "No saved report for this date"
            else -> "Device report · Updated " + local(day.updatedAt).format(DateTimeFormatter.ofPattern("d MMM, HH:mm"))
        }
        if (live && current == day && status.text == message) {
            if (here && tabs.selectedIndex == 1 && source.log.browserProfile != null) updateGuidance()
            return
        }
        val sameDay = day != null && current?.deviceId == day.deviceId && current?.date == day.date
        if (live && sameDay && listOf(apps, sites).any { (it.viewport.view as? UsageTable)?.isEditing == true }) return
        current = day
        status.text = message
        updateGuidance()
        val canMark = source.log.settingsAvailable
        screen.text = formatUsage(day?.screenMs)
        distracting.text = formatUsage(day?.takeIf { canMark && it.apps.isNotEmpty() }?.distractingMs)
        distractingSites.text = formatUsage(day?.takeIf { canMark && it.sites.isNotEmpty() }?.distractingSiteMs)
        device.toolTipText = day?.deviceName
        focusHistory.isVisible = here
        if (!here && tabs.selectedIndex == 2) tabs.selectedIndex = 0
        tabs.setEnabledAt(2, here)
        for ((i, scroll) in listOf(apps, sites).withIndex()) {
            val site = i == 1
            val entries = if (site) day?.sites else day?.apps
            val title = if (site) "Sites" else "Apps"
            tabs.setTitleAt(i, if (entries.isNullOrEmpty()) title else "$title  ·  ${entries.size}")
            val previous = scroll.viewport.view as? UsageTable
            if (day == null || entries.isNullOrEmpty()) {
                showEmpty(scroll, day, site)
            } else if (sameDay && previous != null) {
                previous.isEnabled = canMark
                previous.refresh(day)
            } else {
                emptyReports.remove(scroll)
                val table = UsageTable(day, site, source.log::isMarked) { id, web, value ->
                    source.edit { mark(id, web, value) }.whenComplete { _, failure ->
                        SwingUtilities.invokeLater {
                            if (!isDisplayable) return@invokeLater
                            loadReports()
                            if (failure != null) JOptionPane.showMessageDialog(this, "Couldn’t save this mark.")
                        }
                    }
                }
                table.isEnabled = canMark
                scroll.setColumnHeaderView(table.tableHeader)
                scroll.setViewportView(table)
            }
        }
    }

    private fun showEmpty(scroll: JScrollPane, day: ScreenDay?, site: Boolean) {
        val log = recorder?.log ?: return
        val kind = if (site) "site" else "app"
        val empty = when {
            day == null -> EmptyReport(if (loading) "" else "Choose a device to see its report")
            day.unreadable -> EmptyReport("Couldn’t read this day’s report")
            !day.local && day.updatedAt == 0L -> EmptyReport("No report from this device on this date",
                latest = day.availableDates.firstOrNull())
            !log.settingsAvailable -> EmptyReport("Couldn’t read recording settings")
            else -> {
                val hint = when {
                    !day.local -> null
                    site && log.browserProfile != null -> null
                    site && !log.sitesEnabled -> "Use the time your browser recorded for each site."
                    day.date != today -> null
                    site && !log.sitesListening -> "Check the extension connection in Recording & privacy."
                    !site && !log.monitoring -> "Record time by app while Time Left is running."
                    else -> null
                }
                val title = when {
                    day.local && site && log.browserProfile != null -> "No measured site time for this day"
                    day.local && site && !log.sitesEnabled -> "Website time without an extension"
                    else -> "No $kind time for this day"
                }
                EmptyReport(title, hint)
            }
        }
        // A sample on the other tab must not replace the focused setup button.
        if (emptyReports.put(scroll, empty) == empty) return
        val view = column("insets 10, wrap, gapy 6, fillx, aligny center", "[grow,center]")
        view.add(label(empty.title, 16, strong = true))
        empty.latest?.let { latest ->
            view.add(button("View latest · " + latest.format(shortDate)) { date.selectedIndex = dates.indexOf(latest) })
        }
        empty.setupHint?.let {
            view.add(label(it, 13, muted))
            if (site && !log.sitesEnabled) {
                view.add(button("Choose browser…") { selectBrowser() }.primary(), "h 38!")
            } else {
                view.add(button("Set up $kind recording") { settings() })
            }
        }
        scroll.setColumnHeaderView(null)
        scroll.setViewportView(view)
    }
}
