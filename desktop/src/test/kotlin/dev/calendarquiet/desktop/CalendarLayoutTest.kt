package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import org.junit.Assert.*
import org.junit.Test
import java.awt.Font
import java.awt.image.BufferedImage
import java.time.LocalDate
import java.util.Random
import javax.swing.SwingUtilities

class CalendarLayoutTest {
    private val date = LocalDate.of(2026, 12, 14)

    private fun event(minute: Int, duration: Int) = Appointment(LOCAL, "Review · جلسه",
        date.midnight() + minute * MINUTE, date.midnight() + (minute + duration) * MINUTE)

    @Test fun everyOccurrenceHasOneDisjointTargetPerDayIncludingTheLastMinute() {
        val random = Random(412)
        val items = List(350) { event(random.nextInt(7 * 1440), 1 + random.nextInt(90)) } +
            listOf(event(-20, 25), event(1437, 2), event(1439, 3))
        val hour = ui(64)
        for (day in splitDays(items, date, 7)) {
            for (width in listOf(64, 124, 460, 960)) {
                val left = ui(57)
                val right = left + ui(width)
                val targets = calendarTargets(day, left, right, hour)
                assertEquals(day.map { it.event }, targets.flatMap { it.items })
                for ((i, target) in targets.withIndex()) {
                    val rect = target.bounds
                    assertTrue(rect.toString(), rect.width >= ui(32) && rect.height >= ui(32))
                    assertTrue(rect.toString(), rect.x >= left && rect.x + rect.width <= right)
                    assertTrue(rect.toString(), rect.y >= 0 && rect.y + rect.height <= hour * 24)
                    assertFalse(rect.toString(), targets.take(i).any { it.bounds.intersects(rect) })
                }
            }
        }
    }

    @Test fun aCrowdedGroupDoesNotSwallowTheFollowingAppointment() {
        val checks = List(4) { event(610 + it * 5, 5) }
        val review = event(645, 45)
        val day = splitDays(checks + review, date, 1).single()
        val targets = calendarTargets(day, 0, ui(116), ui(64))
        assertEquals(listOf(checks, listOf(review)), targets.map { it.items })
        assertEquals(645 * ui(64) / 60, targets.last().bounds.y)
    }

    @Test fun trimmingKeepsEmojiAndCombiningMarksIntactAndNeverShowsJustDots() {
        val g = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics()
        try {
            val metrics = g.getFontMetrics(Font(Font.SANS_SERIF, Font.BOLD, 14))
            val clusters = listOf("👩🏽‍💻", "e\u0301", "🇮🇹", "نِ", " ", "ط", "ر", "ح", "A", "B", "C")
            val text = clusters.joinToString("")
            val prefixes = clusters.indices.map { clusters.take(it).joinToString("").trimEnd() }
            for (space in 0..metrics.stringWidth(text)) {
                val shown = metrics.fitCalendarText(text, space)
                assertTrue("'$shown' spills out of $space pixels", metrics.stringWidth(shown) <= space)
                assertNotEquals("…", shown)
                if (shown != text) assertTrue(shown, shown.removeSuffix("…") in prefixes)
            }
            assertEquals(text, metrics.fitCalendarText(text, metrics.stringWidth(text)))
            assertEquals("", metrics.fitCalendarText("   Extra", metrics.stringWidth("   …")))
        } finally { g.dispose() }
    }

    @Test fun nowLineDoesNotPaintOverTextOrAccents() {
        val item = event(9 * 60, 60)
        val images = mutableListOf<IntArray>()
        SwingUtilities.invokeAndWait {
            val timeline = Timeline({}, {}, { _, _ -> }, {})
            timeline.setSize(ui(470), timeline.preferredSize.height)
            timeline.showDays(date, 1, listOf(item), emptyList())
            for (minute in listOf(12, 40)) {
                timeline.tick(item.start + minute * MINUTE)
                val image = BufferedImage(timeline.width, timeline.height, BufferedImage.TYPE_INT_RGB)
                val g = image.createGraphics()
                try { timeline.paint(g) } finally { g.dispose() }
                images += image.getRGB(ui(60), 9 * ui(64), ui(400), ui(58), null, 0, ui(400))
            }
        }
        assertTrue("The chip must contain visible text and an accent", images.first().distinct().size > 4)
        assertArrayEquals(images.first(), images.last())
    }
}
