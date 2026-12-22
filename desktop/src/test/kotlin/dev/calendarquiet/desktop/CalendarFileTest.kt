package dev.calendarquiet.desktop

import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.TimerSuggestions
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class CalendarFileTest {
    private val now = Instant.parse("2026-10-29T12:00:00Z").toEpochMilli()
    private fun read(vararg events: String) = readCalendar(buildString {
        appendLine("BEGIN:VCALENDAR")
        appendLine("VERSION:2.0")
        for (event in events) {
            appendLine("BEGIN:VEVENT")
            appendLine(event.trimIndent())
            appendLine("END:VEVENT")
        }
        appendLine("END:VCALENDAR")
    }.byteInputStream(), now)

    @Test fun onlyTimedBusyEventsInWindowAffectSuggestions() {
        val events = read("""
            DTSTART:20261029T110000Z
            DTEND:20261029T130000Z
            SUMMARY:Current
        ""","""
            DTSTART:20261029T120000Z
            DURATION:PT30M
            SUMMARY:Overlapping
        ""","""
            DTSTART;VALUE=DATE:20261029
            DTEND;VALUE=DATE:20261030
        ""","""
            DTSTART:20261029T130000Z
            DURATION:PT1H
            TRANSP:TRANSPARENT
        ""","""
            DTSTART:20261029T130000Z
            DURATION:PT1H
            STATUS:CANCELLED
        ""","""
            DTSTART;TZID=Europe/Berlin:20261029T160000
            DTEND;TZID=Europe/Berlin:20261029T170000
            SUMMARY:Project\, review
        ""","""
            DTSTART:20261201T130000Z
            DURATION:PT1H
        """)
        val suggestions = TimerSuggestions.from(events, now)
        assertEquals(listOf("Overlapping", "Current"), suggestions.current.map { it.title })
        assertNull(suggestions.freeUntil)
        assertEquals(now + 3 * HOUR, TimerSuggestions.from(events, now + HOUR).freeUntil)
        assertEquals("Project, review", suggestions.next?.title)
        assertNull(TimerSuggestions.from(events, now + 4 * HOUR).next)
    }

    @Test fun recurrenceRespectsExceptionsAndCancelledAndMovedOccurrences() {
        val events = read("""
            UID:series
            DTSTART:20261025T130000Z
            DURATION:PT1H
            RRULE:FREQ=DAILY
            EXDATE:20261029T130000Z
        ""","""
            UID:series
            RECURRENCE-ID:20261030T130000Z
            STATUS:CANCELLED
        ""","""
            UID:series
            RECURRENCE-ID:20261031T130000Z
            DTSTART:20261031T140000Z
            DURATION:PT30M
        """)
        assertEquals(now + 50 * HOUR, events.first().start)
        assertEquals(5, events.size)
    }

    @Test fun invalidInputIsNotAnEmptyCalendar() {
        assertThrows(IllegalArgumentException::class.java) { readCalendar("garbage".byteInputStream(), now) }
        assertTrue(read().isEmpty())
    }

    @Test fun recurringAllDayOccurrencesKeepTheirCivilEndOnALongDay() {
        val previous = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York"))
            val day = java.time.LocalDate.of(2026, 11, 1)
            val series = """
                BEGIN:VCALENDAR
                VERSION:2.0
                BEGIN:VEVENT
                UID:days
                DTSTART;VALUE=DATE:20261031
                RRULE:FREQ=DAILY;COUNT=3
                SUMMARY:Studio
                END:VEVENT
                END:VCALENDAR
            """.trimIndent()
            val end = day.plusDays(1).midnight()
            val rows = fileEvents(series.byteInputStream(), day.midnight(), end)
            assertEquals(day.midnight(), rows.single().start)
            assertEquals(end, rows.single().end)
            assertEquals(rows, fileEvents(series.byteInputStream(), end - HOUR / 2, end))
            val short = java.time.LocalDate.of(2026, 3, 8)
            val spring = series.replace("20261031", "20260307").replace("RRULE:FREQ=DAILY;COUNT=3",
                "DTEND;VALUE=DATE:20260309\nRRULE:FREQ=WEEKLY;COUNT=2")
            val week = short.plusDays(6)
            val next = fileEvents(spring.byteInputStream(), week.midnight(), week.plusDays(2).midnight()).single()
            assertEquals(week.midnight(), next.start)
            assertEquals(week.plusDays(2).midnight(), next.end)
        } finally { java.util.TimeZone.setDefault(previous) }
    }

    @Test fun occurrenceKeysUseTheUidAndStartAcrossReorderingAndRenames() {
        fun occurrences(first: String, second: String) = fileEvents(buildString {
            appendLine("BEGIN:VCALENDAR")
            appendLine("VERSION:2.0")
            for (event in listOf(first, second)) {
                appendLine("BEGIN:VEVENT")
                appendLine(event)
                appendLine("DTSTART:20261029T130000Z")
                appendLine("DURATION:PT1H")
                appendLine("RRULE:FREQ=DAILY;COUNT=2")
                appendLine("END:VEVENT")
            }
            appendLine("END:VCALENDAR")
        }.byteInputStream(), now, now + 2 * 24 * HOUR)
        val first = "UID:foo@example.test\nSUMMARY:Meeting"
        val second = "UID:bar@example.test\nSUMMARY:Meeting"
        val rows = occurrences(first, second)
        val renamed = occurrences(second, first.replace("Meeting", "New title"))
        assertEquals(4, rows.map { it.reminderKey() }.distinct().size)
        assertEquals(rows.map { it.reminderKey() }.toSet(), renamed.map { it.reminderKey() }.toSet())
        val missing = "SUMMARY:Old export"
        assertEquals(occurrences(first, missing).last().reminderKey(), occurrences(missing, first)[2].reminderKey())
    }
}
