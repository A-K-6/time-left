package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import dev.calendarquiet.core.MINUTE
import java.awt.Dialog
import java.awt.Component
import java.awt.event.KeyEvent
import java.time.*
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

internal class EventEditor(
    private val parent: JComponent,
    private val model: ScheduleModel,
    private val original: Appointment?,
    private val draft: Appointment,
    private val idle: Boolean,
    private val timeEvent: (Appointment) -> Unit,
    private val copyOf: Appointment? = null,
) {
    private val canEdit = original?.editable != false
    private val title = JTextField(draft.title, 25).apply {
        putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Event title")
        font = textFace(text, 18, true)
        getAccessibleContext().accessibleName = "Event title"
    }
    private val allDay = JCheckBox("All day", draft.allDay)
    private val startDate = JTextField(local(draft.start).toLocalDate().toString(), 10)
    private val startTime = JTextField(time(draft.start), 5)
    private val endDate = JTextField(local(draft.end - if (draft.allDay) 1 else 0).toLocalDate().toString(), 10)
    private val endTime = JTextField(time(draft.end), 5)
    private var sources = model.sources.filter {
        if (original == null) it.writable && model.visible(it) else it.id == draft.calendar
    }
    private val calendar = object : JComboBox<CalendarSource>(sources.toTypedArray()) {
        override fun createToolTip() = CalendarToolTip(this)
    }
    private val message = label("", 13, danger)
    private val actions = panel("insets 0 24 20 24, fillx, gap 8, wrap 3", "[grow,left][][]")
    private val fields = column("insets 20 24 8 24, wrap 3, gap 12 10, fillx", "[76!][grow,fill][92!,fill]")
    private val dialog = JDialog(SwingUtilities.getWindowAncestor(parent), when {
        !canEdit -> "Event details"
        original != null -> "Edit event"
        copyOf != null -> "Duplicate event"
        else -> "New event"
    }, Dialog.ModalityType.APPLICATION_MODAL)
    private val cancel = button(if (canEdit) "Cancel" else "Close") { dialog.dispose() }
    private var submitted = false
    private var savedLocal: Appointment? = null

    fun showDialog(nextDay: Boolean = false): Appointment? {
        if (sources.isEmpty()) {
            JOptionPane.showMessageDialog(parent, "Select a writable calendar in the sidebar first.")
            dialog.dispose()
            return null
        }
        val save = button("Save") { submit() }.primary()
        val remove = button("Delete") {
            val text = if (draft.guests) "Delete this event and notify guests?" else "Delete this event?"
            if (JOptionPane.showConfirmDialog(dialog, text, "Delete event", JOptionPane.OK_CANCEL_OPTION,
                    JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION) persist(null)
        }.apply { foreground = danger }
        startTime.accessibleContext.accessibleName = "Start time"
        endTime.accessibleContext.accessibleName = "End time"
        val earlier = button("−15 min") { move(-15) }.quiet()
        val later = button("+15 min") { move(15) }.quiet()
        val format = label("", 12, muted)
        fun showOffsets() {
            val range = if (allDay.isSelected) null else inputTimes(report = false)
            val offsets = listOfNotNull(
                range?.first?.let(::repeatedHourOffset)?.let { "Start $it" },
                range?.second?.let(::repeatedHourOffset)?.let { "End $it" },
            )
            format.text = offsets.joinToString("  ·  ").ifEmpty { "YYYY-MM-DD     HH:mm" } + "    ·    " + ZoneId.systemDefault().id
        }
        val listener = object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = showOffsets()
            override fun removeUpdate(e: DocumentEvent) = showOffsets()
            override fun changedUpdate(e: DocumentEvent) = showOffsets()
        }
        listOf(startDate, startTime, endDate, endTime).forEach { it.document.addDocumentListener(listener) }
        fun times() {
            startTime.isEnabled = !allDay.isSelected && canEdit
            endTime.isEnabled = startTime.isEnabled
            earlier.isEnabled = startTime.isEnabled
            later.isEnabled = startTime.isEnabled
            showOffsets()
        }
        listOf(title, startDate, startTime, endDate, endTime, allDay).forEach { it.isEnabled = canEdit }
        calendar.isEnabled = original == null
        if (copyOf != null) calendar.selectedIndex = sources.indexOfFirst { it.id == draft.calendar }
        val destination = label("", 12, accent)
        fun showDestination() {
            val target = sources.getOrNull(calendar.selectedIndex)
            calendar.toolTipText = target?.name
            calendar.accessibleContext.accessibleDescription = target?.name
            if (target == null) {
                destination.text = "Choose where to save this copy"
                return
            }
            calendar.font = textFace(target.name, 14)
            val id = target.id
            destination.text = when {
                id == LOCAL -> "Saves only in Time Left on this computer"
                id.startsWith(SYSTEM) -> "Saves through Apple Calendar on this Mac"
                else -> "Saves directly to Google Calendar"
            }
        }
        calendar.addActionListener { showDestination() }
        showDestination()
        fun sourcesChanged(ids: Set<String>) {
            val origin = original ?: copyOf
            if (origin != null && origin.calendar !in ids) {
                calendar.hidePopup()
                calendar.dismissCalendarTip()
                dialog.dispose()
                return
            }
            val remaining = sources.filter { it.id in ids }
            if (remaining.size == sources.size) return
            calendar.hidePopup()
            calendar.dismissCalendarTip()
            // Keep unrelated drafts. Never silently redirect a save when the chosen calendar disappears.
            val selected = sources.getOrNull(calendar.selectedIndex)?.takeIf { it.id in ids }
            sources = remaining
            calendar.model = DefaultComboBoxModel(remaining.toTypedArray()).apply { selectedItem = selected }
            showDestination()
        }
        calendar.renderer = object : DefaultListCellRenderer() {
            private var fullName = ""
            init { putClientProperty("html.disable", true) }
            override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int,
                                                      selected: Boolean, focus: Boolean): Component {
                fullName = (value as? CalendarSource)?.name.orEmpty()
                super.getListCellRendererComponent(list, fullName, index, selected, focus)
                font = textFace(fullName, 14)
                getAccessibleContext().accessibleName = fullName
                return this
            }

            // The UI delegate reserves the arrow and padding before sizing the renderer.
            override fun setBounds(x: Int, y: Int, width: Int, height: Int) {
                super.setBounds(x, y, width, height)
                if (width > 0) text = getFontMetrics(font).fitCalendarText(fullName, width - insets.left - insets.right - ui(2))
            }
        }
        allDay.addActionListener { times() }
        times()
        fields.apply {
            background = surface
            isOpaque = true
            add(label(dialog.title, 21, strong = true).apply {
                icon = Symbol.CALENDAR
                iconTextGap = 9
            }, "span, gapbottom 4")
            add(if (canEdit) title else calendarTitleLabel(draft.title, 18, true), "span, growx, wmin 0, h 46!")
            add(label("Calendar").apply { labelFor = calendar })
            add(calendar, "span 2, growx, wmin 0, h 36!")
            if (canEdit) add(destination, "span, wmin 0")
            if (copyOf != null) {
                add(label("Independent copy · No guests or invitations", 13, muted), "span, split 2, growx")
                add(compactButton("Next day") { move(0, nextDay = true) })
            }
            add(JSeparator(), "span, growx, gapy 4")
            add(allDay, if (canEdit) "span, split 3, growx" else "span")
            if (canEdit) {
                add(earlier)
                add(later)
            }
            add(label("Starts").apply { labelFor = startDate })
            add(startDate, "h 36!, wmin 0")
            add(startTime, "h 36!")
            add(label("Ends").apply { labelFor = endDate })
            add(endDate, "h 36!, wmin 0")
            add(endTime, "h 36!")
            add(format, "span, wmin 0")
            if (!canEdit) add(label(if (mac && draft.calendar.startsWith(SYSTEM))
                "Read-only here. Manage this event in Apple Calendar." else "Read-only event", 13, muted), "span")
            if (draft.recurring) add(label("Changes apply to this occurrence only.", 13, muted), "span")
            if (draft.guests && canEdit) add(label("Changes will notify guests.", 13, muted), "span")
            if (original != null && !original.allDay && idle && (original.calendar == LOCAL || model.issue == null) &&
                original.start <= System.currentTimeMillis() &&
                System.currentTimeMillis() < original.end) {
                add(button("Time this event") {
                    if (!model.canTimeEvent(original, System.currentTimeMillis())) {
                        message.text = "Calendar changed. Refresh and reopen this event."
                    } else { dialog.dispose(); timeEvent(original) }
                }, "span, growx")
            }
        }
        actions.apply {
            add(message, "span, hmin 18, wmin 0, growx")
            add(remove.apply { isVisible = original?.deletable == true })
            add(cancel)
            if (canEdit) add(save, "w 112!, h 48!")
        }
        dialog.contentPane = panel("insets 0, wrap, gapy 0, fill", "[grow,fill]", "[grow,fill][]").apply {
            background = surface
            isOpaque = true
            add(verticalScroll(fields), "hmin 0, wmin 0")
            add(actions)
        }
        dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        dialog.rootPane.defaultButton = if (canEdit) save else cancel
        dialog.rootPane.registerKeyboardAction({ if (!model.working) dialog.dispose() },
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW)
        if (canEdit) {
            val mod = java.awt.Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
            for (key in listOf(KeyEvent.VK_ENTER, KeyEvent.VK_S)) {
                dialog.rootPane.registerKeyboardAction({ if (!model.working) submit() },
                    KeyStroke.getKeyStroke(key, mod), JComponent.WHEN_IN_FOCUSED_WINDOW)
            }
        }
        if (nextDay) move(0, nextDay = true)
        dialog.pack()
        val packedHeight = dialog.height
        dialog.fit(500, if (original != null || copyOf != null) 530 else 470, 440, 340)
        // Include the format and zone line, keeping the fields scrollable on a shorter display.
        if (packedHeight > dialog.height) dialog.setSize(dialog.width, minOf(packedHeight, dialog.usableBounds().height))
        dialog.setLocationRelativeTo(parent)
        SwingUtilities.invokeLater { title.requestFocusInWindow(); title.selectAll() }
        model.watchingSources(::sourcesChanged) { dialog.isVisible = true }
        return savedLocal
    }

    private fun timestamp(date: JTextField, clock: JTextField, end: Boolean, prior: Long): Long? {
        val day = LocalDate.parse(date.text.trim())
        if (allDay.isSelected) return (if (end) day.plusDays(1) else day).midnight()
        val value = day.atTime(LocalTime.parse(clock.text.trim()))
        if (local(prior).toLocalDateTime().withSecond(0).withNano(0) == value) return prior
        return value.gridTime(prior)
    }

    // Keep the exact instants, including the offset on the second occurrence of a repeated hour.
    private var priorStart = draft.start
    private var priorEnd = draft.end

    private fun inputTimes(report: Boolean = true): Pair<Long, Long>? {
        val problem = try {
            val from = timestamp(startDate, startTime, false, priorStart)
            val until = timestamp(endDate, endTime, true, priorEnd)
            when {
                from == null || until == null -> "This time does not exist. Choose another time."
                until <= from -> "Choose an end after the start."
                else -> return from to until
            }
        } catch (_: DateTimeException) {
            "Check your date and time (YYYY-MM-DD, HH:mm)."
        } catch (_: ArithmeticException) {
            "Choose a date in range."
        }
        if (report) message.text = problem
        return null
    }

    private fun move(minutes: Int, nextDay: Boolean = false) {
        if (allDay.isSelected && !nextDay || submitted || model.working) return
        val (from, until) = inputTimes() ?: return
        val start = if (!nextDay) from + minutes * MINUTE else {
            val next = local(from).toLocalDateTime().plusDays(1)
            if (allDay.isSelected) next.toLocalDate().midnight()
            else next.gridTime(from) ?: run {
                startDate.text = next.toLocalDate().toString()
                endDate.text = local(until).toLocalDate().plusDays(1).toString()
                message.text = "This time does not exist. Choose another start."
                return
            }
        }
        val end = if (allDay.isSelected) local(until).toLocalDate().plusDays(1).midnight()
            else start + (until - from)
        priorStart = start
        priorEnd = end
        startDate.text = local(start).toLocalDate().toString()
        startTime.text = time(start)
        endDate.text = local(if (allDay.isSelected) end - 1 else end).toLocalDate().toString()
        endTime.text = time(end)
        message.text = ""
    }

    private fun submit() {
        if (submitted || model.working || !dialog.isShowing) return
        val name = title.text.trim()
        if (name.isEmpty()) {
            message.text = "Enter an event title."
            title.requestFocusInWindow()
            return
        }
        val (start, end) = inputTimes() ?: return
        val target = sources.getOrNull(calendar.selectedIndex)
        if (target == null) {
            message.text = "Choose a calendar for this copy."
            return
        }
        persist(draft.copy(calendar = target.id, title = name,
            start = start, end = end, allDay = allDay.isSelected))
    }

    private fun persist(value: Appointment?) {
        if (submitted || model.working || !dialog.isShowing) return
        if (value != null) {
            val kind = when {
                original != null -> EditKind.SAVE
                copyOf != null -> EditKind.COPY
                else -> EditKind.CREATE
            }
            val change = CalendarChange(kind, listOfNotNull(original ?: copyOf), listOf(value))
            if (!reviewChange(dialog, model, change, sources[calendar.selectedIndex], fromEditor = true)) {
                SwingUtilities.invokeLater { title.requestFocus() }
                return
            }
        }
        submitted = true
        dialog.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        val controls = (fields.components + actions.components).filter { it.isEnabled && it !== message }
        controls.forEach { it.isEnabled = false }
        dialog.glassPane.isVisible = true
        message.text = "Saving…"
        model.edit(original, value) { error ->
            if (!dialog.isDisplayable) return@edit
            if (error == null) {
                // Only a local save persists this exact identity. Providers assign their own on read-back.
                savedLocal = value?.takeIf { it.calendar == LOCAL }
                dialog.dispose()
            } else {
                dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
                dialog.glassPane.isVisible = false
                val target = (value ?: draft).calendar
                if (model.unconfirmed(target)) {
                    // This draft stays retired even after a successful, potentially lagging read.
                    controls.filterIsInstance<JLabel>().forEach { it.isEnabled = true }
                    controls.filterIsInstance<JTextField>().forEach {
                        it.isEditable = false
                        it.isEnabled = true
                    }
                    cancel.text = "Close"
                    cancel.isEnabled = true
                    dialog.rootPane.defaultButton = cancel
                    val provider = if (target.startsWith(SYSTEM)) "Apple Calendar" else "Google Calendar"
                    message.text = "Save unconfirmed. Close and check $provider."
                } else {
                    submitted = false
                    controls.forEach { it.isEnabled = true }
                    message.text = error
                }
                message.toolTipText = error
            }
        }
    }
}

internal fun JOptionPane.reviewForSources(parent: Component, heading: String, model: ScheduleModel,
                                         required: Set<String>): Any? {
    val review = createDialog(parent, heading)
    model.watchingSources({ ids -> if (!ids.containsAll(required)) review.dispose() }) {
        try { review.isVisible = true } finally { review.dispose() }
    }
    return value
}

// Quick drops and full edits share exactly the same external write and conflict review.
internal fun reviewChange(parent: Component, model: ScheduleModel, change: CalendarChange,
                          source: CalendarSource, fromEditor: Boolean = false): Boolean {
    val event = change.items.first()
    val old = change.replaced.singleOrNull()
    val conflicts = change.conflicts(model.events)
    val covered = model.coversConflicts(change.items)
    val external = source.id != LOCAL
    val export = change.kind == EditKind.COPY && change.originals.any { it.calendar != source.id }
    if ((external && !fromEditor) || old?.guests == true || old?.recurring == true || export || conflicts.any || !covered) {
        val verb = change.kind.verb
        val content = panel("insets 4, wrap, gapy 7", "[grow,fill]").apply {
            add(calendarTitleLabel(if (change.items.size == 1) event.title else "${change.items.size} events", 16, true), "wmax 440")
            add(label(event.period()))
            add(label("To " + source.name, 14, accent, true), "wmax 440")
            if (change.kind == EditKind.COPY) add(label("Independent copy · No guests or invitations", 13, muted))
            if (old?.recurring == true) add(label("Only this occurrence will change."))
            if (old?.guests == true) add(label("Google will notify guests.", 14, warning, true))
            if (conflicts.timed > 0) add(label(if (conflicts.timed == 1) "Overlaps 1 busy event."
                else "Overlaps ${conflicts.timed} busy events.", 14, warning, true))
            if (conflicts.allDay > 0) add(label(if (conflicts.allDay == 1) "1 busy all-day event"
                else "${conflicts.allDay} busy all-day events", 14, muted))
            if (!covered) {
                val first = local(change.items.minOf { it.start }).toLocalDate()
                val last = local(change.items.maxOf { it.end } - 1).toLocalDate()
                val dates = if (first == last) "$first" else "$first – $last"
                add(label("Conflicts may be missing for $dates.", 14, warning, true))
            }
        }
        val confirm = if (old?.guests == true) "$verb and notify" else verb
        val heading = if (change.kind == EditKind.START || change.kind == EditKind.END) verb else "$verb event"
        val pane = JOptionPane(content, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION,
            null, arrayOf(confirm, "Cancel"), "Cancel")
        val required = change.originals.mapTo(mutableSetOf(source.id)) { it.calendar }
        if (pane.reviewForSources(parent, heading, model, required) != confirm) return false
    }
    // A modal confirmation can run a nested event loop and consume a fresh provider snapshot.
    if (source !in model.sources || !model.visible(source) || !model.events.containsAll(change.originals) ||
        change.kind == EditKind.COPY && (!model.canCopy(source.id) || change.originals.any { !model.canCopy(it.calendar) }) ||
        model.coversConflicts(change.items) != covered || change.conflicts(model.events) != conflicts) {
        JOptionPane.showMessageDialog(parent, "Calendar changed. Reopen the event before saving.")
        return false
    }
    return true
}
