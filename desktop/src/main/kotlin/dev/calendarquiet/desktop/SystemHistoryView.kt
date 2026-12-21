package dev.calendarquiet.desktop

import dev.calendarquiet.core.UsageItem
import dev.calendarquiet.core.formatUsage
import java.awt.Point
import java.time.LocalDate
import java.util.concurrent.ExecutionException
import javax.swing.*

/** A private preview. Consent lasts only until the day review closes. */
internal class SystemHistoryView(
    private val source: SystemHistory,
    private val selectedDay: () -> LocalDate?,
    private val showApps: (() -> Unit)?,
) {
    private val apple = source.macVersion != null
    private val os = if (apple) "Mac" else "GNOME"
    private val initialAction = if (apple) "Read app usage" else "Read screen time"
    private val body = column("insets 0 0 4 0, wrap 2, gap 9 5, fillx", "[][grow,fill]")
    private val scroll = verticalScroll(body)
    private val notice = label(if (apple) "Times may differ from Apple’s report. Updates every minute."
        else "GNOME reports active session time only. Updates every minute.", 13, muted)
    private var optedIn = false
    private var worker: SwingWorker<List<UsageItem>, Unit>? = null
    private var records: List<UsageItem>? = null
    private var problem: HistoryIssue? = null
    private val read = button(initialAction) { optedIn = true; refresh() }.withSymbol(Symbol.CHART)
    private val access = button("About access") { explainAccess() }.quiet().apply { isVisible = false }
    private val settings = if (source.macVersion == 12) "System Preferences" else "System Settings"
    private val setup = when (source.macVersion) {
        null -> ""
        12 -> "If Screen Time is off, choose Options → Turn On."
        13 -> "Turn on Screen Time if needed."
        else -> {
            val control = if (source.macVersion >= 27) "Manage Screen Time" else "App & Website Activity"
            "If off, use $control → Turn On App & Website Activity."
        }
    }
    private val activity = if ((source.macVersion ?: 0) >= 14) "App & Website Activity" else "App Usage"

    val view = panel("insets 10 0 0 0, wrap, gapy 10, fill, hidemode 3", "[grow,fill]", "[][][grow,fill]").apply {
        add(panel("insets 0, gapx 8, hidemode 3, novisualpadding", "[][][]").apply {
            if (apple) {
                val open = externalButton("Open Screen Time", "Open $settings → Screen Time. $setup",
                    source.openScreenTime).withSymbol(Symbol.SETTINGS).choice()
                open.background = tint
                open.foreground = accent
                open.accessibleContext.accessibleDescription = "Open $settings → Screen Time. $setup"
                add(open)
            }
            add(read)
            if (apple) add(access)
        })
        add(notice, "wmin 0")
        add(scroll, "hmin 66, wmin 0")
        present(null, null)
    }

    private fun explainAccess() {
        JOptionPane.showMessageDialog(view, arrayOf(
            "Use Apps or Apple’s report without giving Time Left more access.",
            "",
            "macOS can protect app history even when Screen Time is on.",
            "Full Disk Access is optional. It allows access to other private files too.",
            "It cannot guarantee that Mac history is available.",
            "",
            "To review permissions, open $settings.",
            "Go to " + (if (source.macVersion == 12) "Security & Privacy → Privacy" else "Privacy & Security") +
                " → Full Disk Access.",
            "If you change access for Time Left, quit and reopen the app.",
        ), "Mac history access", JOptionPane.INFORMATION_MESSAGE)
    }

    /** Invalidate before cancelling. A cancelled worker can deliver done() on the same thread. */
    private fun cancelRead() {
        val old = worker
        worker = null
        old?.cancel(true)
    }

    fun clear() {
        cancelRead()
        read.isEnabled = true
        present(null, null)
    }

    fun refresh(periodic: Boolean = false) {
        if (!optedIn || !view.isShowing) return
        if (periodic && (worker != null || problem != null && problem != HistoryIssue.BUSY)) return
        val day = selectedDay() ?: return
        // A read started before the user returned from Settings can have the old permission.
        cancelRead()
        read.text = "Reading…"
        read.isEnabled = false
        worker = object : SwingWorker<List<UsageItem>, Unit>() {
            override fun doInBackground() = source.read(day)
            override fun done() {
                if (isCancelled || worker !== this) return
                worker = null
                read.isEnabled = true
                if (selectedDay() != day || !view.isShowing) return
                try {
                    present(get(), null)
                } catch (error: ExecutionException) {
                    present(null, historyIssue(error.cause))
                }
            }
        }.also { it.execute() }
    }

    private fun present(items: List<UsageItem>?, issue: HistoryIssue?) {
        read.text = when {
            issue != null -> "Retry"
            items != null -> "Refresh"
            else -> initialAction
        }
        read.icon = if (issue != null || items != null) Symbol.REFRESH else Symbol.CHART
        access.isVisible = apple && issue == HistoryIssue.ACCESS
        notice.isVisible = !items.isNullOrEmpty()
        if (body.componentCount > 0 && records == items && problem == issue) return
        val reset = records.isNullOrEmpty() || items.isNullOrEmpty()
        records = items
        problem = issue
        body.removeAll()
        if (apple && !items.isNullOrEmpty()) {
            val table = scroll.viewport.view as? UsageTable
            if (table == null) scroll.setViewportView(UsageTable(items)) else table.refresh(items)
            read.accessibleContext.accessibleDescription = notice.text
            return
        }
        if (scroll.viewport.view !== body) {
            scroll.setColumnHeaderView(null)
            scroll.setViewportView(body)
        }
        if (!items.isNullOrEmpty()) {
            read.accessibleContext.accessibleDescription = notice.text
            for (item in items) {
                body.add(label(item.name), "wmin 0")
                body.add(label(formatUsage(item.ms), strong = true), "align right, growx 0")
            }
        } else {
            val title = when (issue) {
                HistoryIssue.MISSING -> "No $os history file found"
                HistoryIssue.ACCESS -> "Can’t access $os history"
                HistoryIssue.BUSY -> "$os history is busy"
                HistoryIssue.FORMAT -> "Unrecognized $os history format"
                HistoryIssue.FAILED -> "Couldn’t read $os history"
                null -> when {
                    items != null -> "No records for this day"
                    apple -> "App history on this Mac"
                    else -> "GNOME session history"
                }
            }
            val hint = when {
                issue == HistoryIssue.BUSY -> "Retry in a moment. Time Left also checks every minute while this tab is open."
                !apple -> when {
                    issue == HistoryIssue.ACCESS -> "GNOME’s session history is protected. Check your account’s file permissions."
                    issue != null -> "This desktop may not keep GNOME Shell session history. Check your saved Apps instead."
                    items != null -> "Try another day. This tab checks every minute while open."
                    else -> "Read existing active time from GNOME Shell. This history has no per-app breakdown."
                }
                issue == HistoryIssue.ACCESS -> "macOS can protect these records even when Screen Time is on."
                issue == HistoryIssue.FORMAT -> "Check Apple’s report directly in Screen Time."
                issue == HistoryIssue.FAILED -> "Retry or open Screen Time to check Apple’s report."
                items != null -> "Earlier days may be empty if activity was off. Updates every minute."
                issue == HistoryIssue.MISSING -> "macOS may not have created a local history yet."
                showApps != null -> "Use Apps for time saved by Time Left. Apple’s report is optional."
                else -> "Check Apple’s report first. Earlier days may be empty if activity was off."
            }
            body.add(label(title, 16, if (issue == null) ink else warning, true), "span 2, wmin 0, gaptop 3")
            body.add(paragraph(hint), "span 2, growx, wmin 0, hmin pref")
            val instructions = if (!apple || issue == HistoryIssue.BUSY) emptyList() else listOf(
                "Open $settings → Screen Time.",
                setup,
                "View this Mac in $activity. Click ${read.text} here.",
            )
            for ((index, text) in instructions.withIndex()) {
                body.add(label("${index + 1}.", 13, accent, true), "aligny top")
                body.add(paragraph(text, ink), "wmin 0, hmin pref")
            }
            read.accessibleContext.accessibleDescription = "$title. $hint " + instructions.joinToString(" ")
            if (showApps != null && (items != null || issue != null)) {
                body.add(button("Go to Apps") { showApps.invoke() }.quiet(), "span 2, align left, growx 0")
            }
        }
        if (reset) scroll.viewport.viewPosition = Point()
        body.revalidate()
        body.repaint()
    }
}
