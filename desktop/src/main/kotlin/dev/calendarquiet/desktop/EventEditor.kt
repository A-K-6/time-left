package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import dev.calendarquiet.core.MINUTE
import java.awt.Dialog
import java.awt.Component
import java.awt.event.KeyEvent
import java.time.*
import javax.swing.*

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
    private val sources = model.sources.filter {
        if (original == null) it.writable && model.visible(it) else it.id == draft.calendar
    }
    private val calendar = JComboBox(sources.toTypedArray())
    private val message = label("", 13, danger)
    private val actions = panel("insets 0 24 20 24, fillx, gap 8, wrap 3", "[grow,left][][]")
    private val fields = column("insets 20 24 8 24, wrap 3, gap 12 10, fillx", "[76!][grow,fill][92!,fill]")
    private val dialog = JDialog(SwingUtilities.getWindowAncestor(parent), when {
        !canEdit -> "Event details"
        original != null -> "Edit event"
        copyOf != null -> "Duplicate event"
        else -> "New event"
    }, Dialog.ModalityType.APPLICATION_MODAL)

    fun showDialog() {
        if (sources.isEmpty()) {
            JOptionPane.showMessageDialog(parent, "Select a writable calendar in the sidebar first.")
            dialog.dispose()
            return
        }
        val cancel = button(if (canEdit) "Cancel" else "Close") { dialog.dispose() }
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
        fun times() {
            startTime.isEnabled = !allDay.isSelected && canEdit
            endTime.isEnabled = startTime.isEnabled
            earlier.isEnabled = startTime.isEnabled
            later.isEnabled = startTime.isEnabled
        }
        listOf(title, startDate, startTime, endDate, endTime, allDay).forEach { it.isEnabled = canEdit }
        calendar.isEnabled = original == null
        if (copyOf != null) calendar.selectedIndex = sources.indexOfFirst { it.id == draft.calendar }
        val destination = label("", 12, accent)
        fun showDestination() {
            val target = sources.getOrNull(calendar.selectedIndex) ?: run {
                destination.text = "Choose where to save this copy"
                return
            }
            calendar.toolTipText = target.name
            val id = target.id
            destination.text = when {
                id == LOCAL -> "Saved only in Time Left on this computer"
                id.startsWith(SYSTEM) -> "Saved through Apple Calendar on this Mac"
                else -> "Saved directly to Google Calendar"
            }
        }
        calendar.addActionListener { showDestination() }
        showDestination()
        calendar.renderer = object : DefaultListCellRenderer() {
            init { putClientProperty("html.disable", true) }
            override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int,
                                                      selected: Boolean, focus: Boolean): Component =
                super.getListCellRendererComponent(list, (value as? CalendarSource)?.name, index, selected, focus)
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
            add(title, "span, growx, wmin 0, h 46!")
            add(label("Calendar").apply { labelFor = calendar })
            add(calendar, "span 2, growx, wmin 0, h 36!")
            if (canEdit) add(destination, "span, wmin 0")
            if (copyOf != null) add(label("Independent copy · No guests or invitations", 13, muted), "span")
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
            add(label("YYYY-MM-DD     HH:mm    ·    " + ZoneId.systemDefault().id, 12, muted), "span")
            if (!canEdit) add(label(if (mac && draft.calendar.startsWith(SYSTEM))
                "Read-only here. Manage this event in Apple Calendar." else "Read-only event", 13, muted), "span")
            if (draft.recurring) add(label("Changes apply to this occurrence only.", 13, muted), "span")
            if (draft.guests && canEdit) add(label("Changes will notify guests.", 13, muted), "span")
            if (original != null && !original.allDay && idle && (original.calendar == LOCAL || model.issue == null) &&
                original.start <= System.currentTimeMillis() &&
                System.currentTimeMillis() < original.end) {
                add(button("Time this event") {
                    if (original !in model.events || original.calendar != LOCAL &&
                        (model.loading || model.issue != null || model.awaitingDeviceRead)) {
                        message.text = "Calendar changed. Refresh and reopen this event."
                    } else { dialog.dispose(); timeEvent(original) }
                }, "span, growx")
            }
        }
        actions.apply {
            add(message, "span, hmin 18, wmin 0, growx")
            add(remove.apply { isVisible = original?.deletable == true })
            add(cancel)
            if (canEdit) add(save, "w 112!, h 44!")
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
        dialog.pack()
        dialog.fit(500, if (original != null || copyOf != null) 530 else 470, 440, 340)
        dialog.setLocationRelativeTo(parent)
        SwingUtilities.invokeLater { title.requestFocusInWindow(); title.selectAll() }
        dialog.isVisible = true
    }

    private fun timestamp(date: JTextField, clock: JTextField, end: Boolean, prior: Long): Long {
        val day = LocalDate.parse(date.text.trim())
        if (allDay.isSelected) return (if (end) day.plusDays(1) else day).midnight()
        val value = day.atTime(LocalTime.parse(clock.text.trim()))
        val zone = ZoneId.systemDefault()
        if (local(prior).toLocalDateTime().withSecond(0).withNano(0) == value) return prior
        if (zone.rules.getValidOffsets(value).isEmpty()) throw DateTimeException("Clock change")
        return value.atZone(zone).toInstant().toEpochMilli()
    }

    // Keep the exact instants, including the offset on the second occurrence of a repeated hour.
    private var priorStart = draft.start
    private var priorEnd = draft.end

    private fun move(minutes: Int) {
        if (allDay.isSelected || model.working) return
        try {
            val delta = minutes * MINUTE
            val start = timestamp(startDate, startTime, false, priorStart) + delta
            val end = timestamp(endDate, endTime, true, priorEnd) + delta
            if (end <= start) {
                message.text = "Choose an end after the start."
                return
            }
            priorStart = start
            priorEnd = end
            startDate.text = local(start).toLocalDate().toString()
            startTime.text = time(start)
            endDate.text = local(end).toLocalDate().toString()
            endTime.text = time(end)
            message.text = ""
        } catch (_: DateTimeException) {
            message.text = "Check your date and time (YYYY-MM-DD, HH:mm)."
        }
    }

    private fun submit() {
        val name = title.text.trim()
        if (name.isEmpty()) {
            message.text = "Enter an event title."
            title.requestFocusInWindow()
            return
        }
        try {
            val start = timestamp(startDate, startTime, false, priorStart)
            val end = timestamp(endDate, endTime, true, priorEnd)
            if (end <= start) {
                message.text = "Choose an end after the start."
                return
            }
            val target = sources.getOrNull(calendar.selectedIndex)
            if (target == null) {
                message.text = "Choose a calendar for this copy."
                return
            }
            persist(draft.copy(calendar = target.id, title = name,
                start = start, end = end, allDay = allDay.isSelected))
        } catch (_: DateTimeException) {
            message.text = "Check your date and time (YYYY-MM-DD, HH:mm)."
        }
    }

    private fun persist(value: Appointment?) {
        if (model.working) return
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
        dialog.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        val controls = (fields.components + actions.components).filter { it.isEnabled && it !== message }
        controls.forEach { it.isEnabled = false }
        dialog.glassPane.isVisible = true
        message.text = "Saving…"
        model.edit(original, value) { error ->
            if (error == null) dialog.dispose() else {
                dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
                dialog.glassPane.isVisible = false
                controls.forEach { it.isEnabled = true }
                message.text = error
                message.toolTipText = error
            }
        }
    }
}

// Quick drops and full edits share exactly the same external write and conflict review.
internal fun reviewChange(parent: Component, model: ScheduleModel, change: CalendarChange,
                          source: CalendarSource, fromEditor: Boolean = false): Boolean {
    val event = change.items.first()
    val old = change.replaced.singleOrNull()
    val conflicts = change.conflicts(model.events)
    val external = source.id != LOCAL
    val export = change.kind == EditKind.COPY && change.originals.any { it.calendar != source.id }
    if ((external && !fromEditor) || old?.guests == true || old?.recurring == true || export || conflicts > 0) {
        val verb = change.kind.verb
        val content = panel("insets 4, wrap, gapy 7", "[grow,fill]").apply {
            add(label(if (change.items.size == 1) event.title else "${change.items.size} events", 16, ink, true), "wmax 440")
            add(label(event.period()))
            add(label("To " + source.name, 14, accent, true), "wmax 440")
            if (change.kind == EditKind.COPY) add(label("Independent copy · No guests or invitations", 13, muted))
            if (old?.recurring == true) add(label("Only this occurrence will change."))
            if (old?.guests == true) add(label("Google will notify guests.", 14, warning, true))
            if (conflicts > 0) add(label("Overlaps $conflicts busy " + if (conflicts == 1) "event." else "events.",
                14, warning, true))
        }
        val confirm = if (old?.guests == true) "$verb and notify" else verb
        val heading = if (change.kind == EditKind.START || change.kind == EditKind.END) verb else "$verb event"
        if (JOptionPane.showOptionDialog(parent, content, heading, JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, arrayOf(confirm, "Cancel"), "Cancel") != 0) return false
    }
    // A modal confirmation can run a nested event loop and consume a fresh provider snapshot.
    if (source !in model.sources || !model.visible(source) || !model.events.containsAll(change.originals) ||
        change.conflicts(model.events) != conflicts) {
        JOptionPane.showMessageDialog(parent, "Calendar changed. Reopen the event before saving.")
        return false
    }
    return true
}
