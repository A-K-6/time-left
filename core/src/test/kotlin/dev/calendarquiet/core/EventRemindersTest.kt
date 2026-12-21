package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test

class EventRemindersTest {
    private val start = 100 * HOUR
    private val event = CalendarEvent(41, 5, "Planning", "", start, start + HOUR)
    private val due = start - 10 * MINUTE

    @Test fun noRuleOrMarkerIsNeededAndAnEarlyCheckSchedulesTheBoundary() {
        val early = EventReminders.plan(listOf(event), 10, due - 1)
        assertTrue(early.due.isEmpty())
        assertEquals(due, early.nextWake)
        val ready = EventReminders.plan(listOf(event), 10, due)
        assertEquals(listOf(event), ready.due.map { it.event })
        assertEquals(Long.MAX_VALUE, ready.nextWake)
        assertTrue(EventReminders.plan(listOf(event), 10, due + 5 * MINUTE).due.isEmpty())
    }

    @Test fun onlyTimedBusyEventsInTheSelectionCanAlert() {
        val ineligible = listOf(event.copy(allDay = true), event.copy(busy = false),
            event.copy(declined = true), event.copy(end = start), event.copy(end = start - 1))
        for (now in listOf(due - 1, due)) {
            val result = EventReminders.plan(ineligible, 10, now)
            assertTrue(result.due.isEmpty())
            assertEquals(Long.MAX_VALUE, result.nextWake)
            assertEquals(Long.MAX_VALUE, EventReminders.plan(listOf(event), null, now).nextWake)
        }
        assertTrue(EventReminders.plan(listOf(event), null, due).due.isEmpty())
        assertTrue(EventReminders.plan(listOf(event), 10, due, selectedIds = emptySet()).due.isEmpty())
        val rows = listOf(event, event.copy(calendarId = 6))
        assertEquals(listOf(event), EventReminders.plan(rows, 10, due, selectedIds = setOf(5)).due.map { it.event })
    }

    @Test fun everyPresetHonorsTheClockAndAnEndedEventNeverAlerts() {
        for (minutes in listOf(0, 5, 10, 15, 30)) {
            val at = start - minutes * MINUTE
            assertEquals(at, EventReminders.plan(listOf(event), minutes, at - 1).nextWake)
            assertEquals(event, EventReminders.plan(listOf(event), minutes, at).due.single().event)
        }
        val brief = event.copy(end = start + 1)
        assertTrue(EventReminders.plan(listOf(brief), 0, start + 1).due.isEmpty())
        assertTrue(EventReminders.plan(listOf(event), 0, start + 5 * MINUTE - 1).due.isNotEmpty())
    }

    @Test fun aReceiptCoversOneOccurrenceEvenAfterARefreshOrPreferenceChange() {
        val first = EventReminders.plan(listOf(event, event), 10, due).due.single()
        val renamed = event.copy(title = "Other", end = start + 2 * HOUR)
        val next = event.copy(start = start + 24 * HOUR, end = start + 25 * HOUR)
        val different = event.copy(id = 9)
        val secondCalendar = event.copy(calendarId = 6)
        val plan = EventReminders.plan(listOf(next, renamed, different, secondCalendar), 5,
            start - 5 * MINUTE, delivered = setOf(first.key))
        assertEquals(listOf(different, secondCalendar), plan.due.map { it.event })
        assertEquals(next.start - 5 * MINUTE, plan.nextWake)
        assertEquals(2, plan.due.map { it.key }.distinct().size)
        assertNotEquals(first.key, EventReminders.key(next))
        assertTrue(EventReminders.plan(listOf(renamed), 0, start - 1, setOf(first.key)).nextWake == Long.MAX_VALUE)
    }

    @Test fun customReminderAtTheSameTimeTakesPrecedenceButSnoozingDoesNot() {
        val rule = Rule(name = "Focus", marker = "#focus", reminderLeadMinutes = 10, reminderText = "Get ready")
        val meeting = event.copy(description = "#focus")
        fun reminders(custom: Rule) = EventReminders.plan(listOf(meeting), 10, due,
            customSessions = RuleEngine.sessions(listOf(custom), listOf(meeting))).due
        assertTrue(reminders(rule).isEmpty())
        assertEquals(1, reminders(rule.copy(reminderLeadMinutes = 15)).size)
        assertEquals(1, reminders(rule.copy(enabled = false)).size)
        assertEquals(1, reminders(rule.copy(reminderText = "", hiddenPackages = setOf("chat"))).size)
    }

    @Test fun providerIdentityIsIndependentOfListOrderAndDoesNotPersistAccountOrEventText() {
        val key = EventReminders.key("a@example.org", "event:1", start)
        val moved = event.copy(id = 2000)
        val plan = EventReminders.plan(listOf(moved), 10, due, delivered = setOf(key)) {
            EventReminders.key("a@example.org", "event:1", it.start)
        }
        assertTrue(plan.due.isEmpty())
        assertFalse(key.contains("example.org"))
        assertFalse(key.contains("event:1"))
        assertNotEquals(EventReminders.key("a:b", "c", start), EventReminders.key("a", "b:c", start))
    }
}
