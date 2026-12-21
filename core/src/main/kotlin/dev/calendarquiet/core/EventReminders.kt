package dev.calendarquiet.core

data class EventReminder(val event: CalendarEvent, val key: String)
data class EventReminderPlan(val due: List<EventReminder>, val nextWake: Long)

/** Local calendar alerts. A receipt belongs to one occurrence, independent of title or lead time. */
object EventReminders {
    const val DEFAULT_LEAD_MINUTES = 10
    val leadOptions = listOf(0, 5, 10, 15, 30)
    fun leadLabel(minutes: Int) = if (minutes == 0) "At start" else "$minutes min before"

    fun key(event: CalendarEvent) = key(event.calendarId.toString(), event.id.toString(), event.start)

    // Provider IDs may include an account address. Persist only an opaque, unambiguous digest.
    fun key(calendarId: String, eventId: String, start: Long): String {
        val identity = "$start:${calendarId.length}:$calendarId$eventId"
        return "event:" + digest(identity.toByteArray())
    }

    /** null turns reminders off. Empty selections deliberately match nothing. The caller owns
     * provider refresh and retries, and records a receipt only after an alert is accepted. */
    fun plan(
        events: List<CalendarEvent>,
        leadMinutes: Int?,
        now: Long,
        delivered: Set<String> = emptySet(),
        selectedIds: Set<Long>? = null,
        customSessions: List<Session> = emptyList(),
        keyOf: (CalendarEvent) -> String = ::key,
    ): EventReminderPlan {
        if (leadMinutes == null || leadMinutes !in leadOptions)
            return EventReminderPlan(emptyList(), Long.MAX_VALUE)

        // Keep a deliberate custom message instead of also sending a generic alert at that instant.
        val custom = customSessions.asSequence().filter {
            it.rule.reminderLeadMinutes == leadMinutes && it.rule.reminderText.isNotBlank()
        }.map { keyOf(it.event) }.toSet()
        val due = mutableListOf<EventReminder>()
        var next = Long.MAX_VALUE
        for (event in events) {
            if (event.allDay || event.declined || !event.busy || event.end <= event.start || event.end <= now ||
                (selectedIds != null && event.calendarId !in selectedIds)) continue
            val at = event.start - leadMinutes * MINUTE
            if (at >= next || at <= now - 5 * MINUTE) continue
            val key = keyOf(event)
            if (key in delivered || key in custom) continue
            if (at > now) next = at else due.add(EventReminder(event, key))
        }
        return EventReminderPlan(due.distinctBy { it.key }.sortedBy { it.event.start }, next)
    }
}
