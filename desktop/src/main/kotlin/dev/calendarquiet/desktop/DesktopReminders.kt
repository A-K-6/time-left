package dev.calendarquiet.desktop

import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.EventReminders
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE

/** Swing owns the pending alerts. Only their opaque delivery receipts survive a restart. */
internal class DesktopReminders(
    private val schedule: ScheduleModel,
    initial: DesktopState,
    private val save: (Map<String, Long>) -> Unit,
    private val display: (List<EventReminderItem>, Boolean, Boolean) -> Unit,
) {
    private var delivered = initial.reminderReceipts
    private var settings = initial.eventReminders
    private val pending = linkedMapOf<String, Appointment>()
    private var shown = emptyList<EventReminderItem>()
    private var foreground = false
    val singleKey get() = pending.keys.singleOrNull()
    var nextWake = 0L
        private set

    fun invalidate() { nextWake = 0L }

    fun dismiss(key: String): Appointment? = pending.remove(key)?.also { invalidate() }

    // The timer may render every second. Only scan a new snapshot, a changed preference,
    // or a due boundary. A change of focus only needs to move the existing alerts.
    fun update(options: ReminderSettings, now: Long, inApp: Boolean) {
        if (settings == options && now < nextWake) {
            if (foreground != inApp && pending.isNotEmpty()) present(inApp)
            return
        }
        settings = options
        nextWake = Long.MAX_VALUE
        if (!options.enabled) {
            pending.clear()
            present(inApp)
            return
        }

        val events = schedule.events
        if (pending.isNotEmpty()) {
            val starts = pending.values.mapTo(hashSetOf()) { it.start }
            val current = events.asSequence().filter {
                it.start in starts && it.end > now && it.busy && !it.allDay &&
                    schedule.currentForReminder(it, pending = true)
            }.associateBy { it.reminderKey() }
            pending.keys.retainAll(current.keys)
            pending.replaceAll { key, _ -> current.getValue(key) }
        }

        var refresh = false
        val accepted = mutableMapOf<String, Long>()
        if (!schedule.working && !schedule.choosing) {
            // A timer row indexes this immutable snapshot only. Never persist its position.
            fun source(row: CalendarEvent) = events[row.id.toInt()]
            val plan = EventReminders.plan(schedule.timerEvents, options.leadMinutes, now, delivered.keys,
                keyOf = { source(it).reminderKey() })
            nextWake = plan.nextWake
            for ((row, key) in plan.due) {
                val item = source(row)
                if (!schedule.currentForReminder(item)) continue
                if (item.calendar != LOCAL) {
                    if (schedule.loading) continue
                    if (!schedule.checkedForReminder(item.start - options.leadMinutes * MINUTE, now)) {
                        refresh = true
                        continue
                    }
                }
                pending[key] = item
                accepted[key] = item.start
            }
        }
        for (item in pending.values) nextWake = minOf(nextWake, item.end)
        present(inApp)
        if (accepted.isNotEmpty()) {
            delivered = delivered.filterValues { it > now - 24 * HOUR } + accepted
            save(delivered)
        }
        // A provider read calls back through onChange, so request it last.
        if (refresh) schedule.refreshVisible(now, returning = true)
    }

    private fun present(inApp: Boolean) {
        val items = pending.map { (key, item) -> EventReminderItem(key, item.title, item.start, item.end) }
            .sortedBy { it.start }
        if (items != shown || (items.isNotEmpty() && foreground != inApp)) {
            display(items, inApp, settings.sound)
            shown = items
        }
        foreground = inApp
    }
}
