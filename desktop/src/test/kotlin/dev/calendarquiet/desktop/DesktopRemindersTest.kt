package dev.calendarquiet.desktop

import com.google.gson.Gson
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class DesktopRemindersTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = System.currentTimeMillis()
    private val options = ReminderSettings(enabled = true, sound = false)
    private val meeting = Appointment(LOCAL, "Private meeting", now + 10 * MINUTE, now + HOUR, "user@example.test")

    private fun schedule(vararg entries: Appointment): ScheduleModel {
        val directory = folder.root.toPath()
        savePrivate(directory.resolve("calendar.json"), Gson().toJson(mapOf("appointments" to entries)))
        return ScheduleModel(directory, null) { true }.apply { start() }
    }

    @Test fun dispatchesOnceAcrossRefreshLeadChangesAndRestartWithoutSavingCalendarText() {
        val store = StateStore(folder.root.toPath())
        val initial = DesktopState(eventReminders = options, reminderReceipts = mapOf("event:old" to now - 48 * HOUR))
        val model = schedule(meeting, meeting.copy(busy = false, id = "free"), meeting.copy(allDay = true, id = "day"))
        val shown = mutableListOf<List<EventReminderItem>>()
        val reminders = DesktopReminders(model, initial, { receipts ->
            assertEquals("Present before recording delivery", 1, shown.size)
            store.save(initial.copy(reminderReceipts = receipts))
        }) { items, inApp, sound ->
            assertFalse(inApp)
            assertFalse(sound)
            shown += items
        }
        try {
            reminders.update(options, now - 1, false)
            assertEquals(now, reminders.nextWake)
            assertTrue(shown.isEmpty())
            reminders.update(options, now, false)
            val key = meeting.reminderKey()
            assertEquals(key, reminders.singleKey)
            assertEquals(key, shown.single().single().key)
            assertEquals(meeting.end, reminders.nextWake)
            assertNull(reminders.dismiss("stale"))
            assertEquals(meeting, reminders.dismiss(key))
            reminders.update(options, now + 1, false)
            assertTrue(shown.last().isEmpty())
            model.refresh()
            reminders.invalidate()
            reminders.update(options, now + 2, false)
            reminders.update(options.copy(leadMinutes = 0), meeting.start, false)
            assertEquals(2, shown.size)
            assertNull(reminders.singleKey)
        } finally { model.close() }

        val restored = store.load()
        assertEquals(options, restored.eventReminders)
        assertTrue(restored.sound)
        assertEquals(mapOf(meeting.reminderKey() to meeting.start), restored.reminderReceipts)
        val snapshot = store.directory.resolve("timer.properties")
        val text = Files.readString(snapshot)
        assertFalse(text.contains(meeting.id) || text.contains(meeting.title))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(snapshot)))
        val earlier = meeting.copy(start = now - MINUTE, id = "earlier")
        val reopened = schedule(earlier, meeting.copy(title = "Renamed"))
        try {
            val next = DesktopReminders(reopened, restored, { fail("Unexpected receipt") }) { _, _, _ -> fail("Replayed") }
            next.update(restored.eventReminders, now + 3, true)
            assertNull(next.singleKey)
        } finally { reopened.close() }
    }

    @Test fun simultaneousRemindersFollowFocusExpireIndividuallyAndClearOnOptOut() {
        val other = meeting.copy(id = "another", end = meeting.end + HOUR)
        val model = schedule(meeting, other)
        var saved = 0
        val shown = mutableListOf<Pair<Int, Boolean>>()
        val reminders = DesktopReminders(model, DesktopState(), { saved++ }) { items, active, _ ->
            shown += items.size to active
        }
        try {
            reminders.update(ReminderSettings(), now, true)
            assertTrue(shown.isEmpty())
            reminders.update(options, now, true)
            assertNull("A single dismissal cannot stand for two meetings", reminders.singleKey)
            repeat(60) { reminders.update(options, now + it * 1000, true) }
            reminders.update(options, now + MINUTE, false)
            reminders.update(options, meeting.end, false)
            assertEquals(other.reminderKey(), reminders.singleKey)
            reminders.update(options.copy(enabled = false), meeting.end + 1, false)
            assertEquals(listOf(2 to true, 2 to false, 1 to false, 0 to false), shown)
            assertEquals(1, saved)
            assertNull(reminders.singleKey)
            assertEquals(Long.MAX_VALUE, reminders.nextWake)
        } finally { model.close() }
    }

    @Test fun disabledChoicePersistsAndARescheduledOccurrenceCanAlertAgain() {
        val store = StateStore(folder.root.toPath())
        val chosen = options.copy(enabled = false, leadMinutes = 15)
        val initial = DesktopState(eventReminders = chosen, reminderReceipts = mapOf(meeting.reminderKey() to meeting.start))
        store.save(initial)
        assertEquals(initial, store.load())
        val moved = meeting.copy(start = now + 15 * MINUTE)
        val model = schedule(moved)
        var active = emptyList<EventReminderItem>()
        try {
            val reminders = DesktopReminders(model, store.load(), {}) { items, _, _ -> active = items }
            reminders.update(chosen, now, true)
            assertTrue(active.isEmpty())
            reminders.update(chosen.copy(enabled = true), now, true)
            assertEquals(moved.reminderKey(), active.single().key)
            reminders.update(chosen.copy(enabled = true), moved.end, true)
            assertTrue(active.isEmpty())
        } finally { model.close() }
    }
}
