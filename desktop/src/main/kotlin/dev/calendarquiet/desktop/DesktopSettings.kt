package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatClientProperties
import dev.calendarquiet.core.EventReminders
import dev.calendarquiet.core.MINUTE
import javax.swing.*

internal fun settingsGroup(columns: String = "[grow,fill][]", build: JPanel.() -> Unit) =
    panel("insets 12 16, fillx, gap 12 4, wrap 2", columns).apply {
        isOpaque = true
        background = paper
        putClientProperty(FlatClientProperties.STYLE, "arc: 22")
        build()
    }

internal class ReminderControls(initial: ReminderSettings) {
    private val enabled = JCheckBox("Event reminders", initial.enabled).apply {
        font = face(16, true)
        foreground = ink
        isOpaque = false
    }
    private val timing = JComboBox(EventReminders.leadOptions.map(EventReminders::leadLabel).toTypedArray()).apply {
        selectedItem = EventReminders.leadLabel(initial.leadMinutes)
        isEnabled = initial.enabled
    }
    private val sound = JCheckBox("Play sound for reminders and tests", initial.sound).apply { isOpaque = false }
    private var preview: EventReminderPopup? = null
    val selection get() = ReminderSettings(enabled.isSelected, EventReminders.leadOptions[timing.selectedIndex], sound.isSelected)

    val view = settingsGroup("[grow,fill][158!,fill]") {
        enabled.addActionListener { timing.isEnabled = enabled.isSelected }
        add(enabled, "h 36!")
        add(button("Test reminder") { test() }.quiet().withSymbol(Symbol.PLAY).apply {
            background = tint
            toolTipText = "Preview a sample without saving or enabling reminders"
        }, "h 36!")
        add(paragraph("Busy events on selected calendars, except all-day or declined events. " +
            "Reminders work while Time Left runs, even when hidden. System alerts hide event titles."),
            "span 2, growx, wmin 0")
        add(label("Reminder time").apply { labelFor = timing })
        add(timing, "h 36!")
        add(sound, "span 2, h 32!")
    }

    private fun test() {
        closePreview()
        val owner = SwingUtilities.getWindowAncestor(view) as JDialog
        val start = System.currentTimeMillis() + selection.leadMinutes * MINUTE
        val sample = EventReminderItem("TEST", "Test reminder", start, start + 30 * MINUTE)
        preview = EventReminderPopup(owner, { closePreview() }, null)
        preview?.update(listOf(sample), inApp = true, showTitles = true, sound = sound.isSelected)
    }

    fun closePreview() {
        preview?.update(emptyList(), inApp = true, showTitles = true, sound = false)
        preview = null
    }
}
