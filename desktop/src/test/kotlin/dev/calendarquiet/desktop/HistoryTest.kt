package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageItem
import dev.calendarquiet.core.formatUsage
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import javax.swing.*

class HistoryTest {
    private val today = LocalDate.now()
    private val apps = (1..25).map { UsageItem("id$it", "App $it", it * MINUTE) }
    private val sites = listOf(UsageItem("example.org", "example.org", 9 * MINUTE))
    private val day = ScreenDay("device", "This device", today, 325 * MINUTE, apps, sites,
        25 * MINUTE, 9 * MINUTE, 0, true)

    @Test fun shortSwitchesShowElapsedSecondsInBothTables() {
        val samples = listOf(999L, 5_000, 59_999, MINUTE, MINUTE + 15_000, 135 * MINUTE + 10_000)
        val rows = samples.mapIndexed { i, ms -> UsageItem("example$i.org", "example$i.org", ms) }
        val expected = listOf("2 h 15 min 10 s", "1 min 15 s", "1 min", "59 s", "5 s", "<1 s")
        SwingUtilities.invokeAndWait {
            for (site in listOf(false, true)) {
                val table = UsageTable(day.copy(apps = rows, sites = rows), site, { _, _ -> false }) { _, _, _ -> }
                assertEquals(expected, rows.indices.map { table.getValueAt(it, 1) })
            }
        }
    }

    @Test fun theMacHistoryCutoffKeepsTheFractionOfTheCurrentSecond() {
        assertEquals(800_000_000.9, appleSeconds(1_778_307_200_900), 0.000001)
    }

    @Test fun sqliteFailuresAreClassifiedWithoutRetainingPrivateDetails() {
        for ((message, expected) in listOf(
            "database is locked" to HistoryIssue.BUSY,
            "database disk image is malformed" to HistoryIssue.FORMAT,
            "no such column: ZSOURCE" to HistoryIssue.FORMAT,
            "attempt to write a readonly database" to HistoryIssue.ACCESS,
            "unable to open database file" to HistoryIssue.ACCESS,
            "unknown failure" to HistoryIssue.FAILED,
        )) {
            val error = macReadFailure("Error: /private/test: $message")
            assertEquals(message, expected, historyIssue(error))
            assertFalse("private" in error.stackTraceToString())
        }
    }

    @Test fun gnomeOnlyReportsZeroForAnInactiveIntervalCoveringTheWholeWindow() {
        val off = """{"wallTimeSecs":10,"oldState":1,"newState":0}"""
        val on = """{"wallTimeSecs":70,"oldState":0,"newState":1}"""
        assertEquals(0L, gnomeUsage("[$off,$on]", 20_000, 60_000))
        assertEquals(0L, gnomeUsage("[$off,$on]", 10_000, 70_000))
        assertNull(gnomeUsage("[$off]", 20_000, 60_000))
        assertNull(gnomeUsage("[$on]", 20_000, 60_000))
        assertNull(gnomeUsage("[]", 20_000, 60_000))
        assertEquals(5_000L, gnomeUsage("[$off,$on]", 20_000, 75_000))
    }

    @Test fun aLaterGnomeActivationProvesThatTheUnfinishedVisitEndedAtAnUnknownTime() {
        fun edge(time: Int, state: Int) =
            """{"wallTimeSecs":$time,"oldState":${1 - state},"newState":$state}"""
        val first = "${edge(1, 1)},${edge(4, 0)}"
        val events = "[$first,${edge(10, 1)},${edge(70, 1)},${edge(80, 0)}]"
        assertEquals(13_000L, gnomeUsage(events, 0, 90_000))
        assertNull(gnomeUsage(events, 20_000, 60_000))
        val duplicate = "[${edge(10, 1)},${edge(10, 1)},${edge(80, 0)}]"
        assertEquals(70_000L, gnomeUsage(duplicate, 0, 90_000))
    }

    @Test fun allRowsAreSortedAndAppAndSiteMarksUseDistinctKeys() {
        SwingUtilities.invokeAndWait {
            val edits = mutableListOf<Triple<String, Boolean, Boolean>>()
            val marks = setOf("id25")
            fun view(site: Boolean) = UsageTable(day, site, { id, _ -> id in marks }) { id, web, value ->
                edits.add(Triple(id, web, value))
            }
            val list = view(false)
            assertEquals(25, list.rowCount)
            assertEquals("App 25", list.getValueAt(0, 0))
            assertEquals("App 1", list.getValueAt(24, 0))
            assertEquals(true, list.getValueAt(0, 2))
            list.setValueAt(false, 0, 2)
            view(true).setValueAt(true, 0, 2)
            assertEquals(listOf(Triple("id25", false, false), Triple("example.org", true, true)), edits)
            assertEquals("5 h 25 min", formatUsage(day.screenMs))
            assertEquals("25 min", formatUsage(day.distractingMs))
            assertEquals("9 min", formatUsage(day.distractingSiteMs))
            assertEquals("—", formatUsage(null))
        }
    }
}
