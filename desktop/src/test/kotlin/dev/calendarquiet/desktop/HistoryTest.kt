package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageItem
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

    @Test fun allRowsAreSortedAndAppAndSiteMarksUseDistinctKeys() {
        SwingUtilities.invokeAndWait {
            val edits = mutableListOf<Triple<String, Boolean, Boolean>>()
            val marks = setOf("id25")
            fun view(site: Boolean) = usageRows(day, site, { id, _ -> id in marks }) { id, web, value ->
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
            assertEquals("5 h 25 min", usageDuration(day.screenMs))
            assertEquals("25 min", usageDuration(day.distractingMs))
            assertEquals("9 min", usageDuration(day.distractingSiteMs))
            assertEquals("—", usageDuration(null))
        }
    }
}
