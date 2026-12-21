package dev.calendarquiet.usage

import android.app.usage.UsageEvents.Event
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageItem
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Compare day assignment to direct interval intersection, independent of UsageWindow. */
class UsageDateCorrectionTest {
    private val tuesday = LocalDate.of(2026, 12, 15)
    private fun LocalDate.midnight(offset: ZoneOffset) = atStartOfDay().toInstant(offset).toEpochMilli()
    private fun visit(window: UsageWindow, at: Long, id: String) {
        window.accept(Event.SCREEN_INTERACTIVE, at)
        window.accept(Event.ACTIVITY_RESUMED, at + 2_000, id)
        window.accept(Event.ACTIVITY_PAUSED, at + 10_000, id)
        window.accept(Event.SCREEN_NON_INTERACTIVE, at + 11_000)
    }

    private fun day(date: LocalDate, screen: Long?, apps: List<UsageItem>) =
        ScreenDay("local", "Here", date, screen, apps, emptyList(), 0, 0, 0, true)

    @Test fun anEmptyDestinationReadCannotEraseAKnownVisit() {
        val old = tuesday.atStartOfDay().atOffset(ZoneOffset.UTC)
        val start = old.toInstant().toEpochMilli()
        val monday = tuesday.minusDays(1)
        val saved = UsageItem("reader", "reader", 8_000)
        val correction = UsageDateCorrection(old, tuesday, ZoneOffset.ofHours(1), start - 24 * HOUR, start + HOUR,
            { if (it == monday) day(it, 11_000, listOf(saved)) else day(it, null, emptyList()) },
            { window ->
                // The old interval is still readable. The destination query returned no events.
                if (window.end <= start) visit(window, start - 30_000, "reader")
                window.snapshot { it }
            })
        assertNull(correction.prepare())
    }

    @Test fun visitsStayOnExactlyOneDateAcrossHourFractionAndDateLineChanges() {
        val offsets = listOf("-12", "-09:30", "-05", "Z", "+01", "+05:45", "+12", "+12:45", "+14").map(ZoneOffset::of)
        val errors = mutableListOf<String>()
        for (old in offsets) for (zone in offsets - old) {
            val start = tuesday.midnight(old)
            val first = start - 24 * HOUR
            for (elapsed in listOf(30 * MINUTE, 12 * HOUR, 24 * HOUR - 10 * MINUTE)) {
                val now = start + elapsed
                val today = Instant.ofEpochMilli(now).atOffset(zone).toLocalDate()
                val since = first.coerceIn(today.minusDays(3).midnight(zone), today.minusDays(1).midnight(zone))
                val visits = listOf(first + 10_000, start - 30_000, start + 10_000)
                for (selection in 1..7) {
                    val times = visits.filterIndexed { index, _ -> selection and (1 shl index) != 0 }
                    fun expected(date: LocalDate, offset: ZoneOffset): List<UsageItem> = times.mapNotNull { at ->
                        val from = maxOf(at + 2_000, date.midnight(offset))
                        val to = minOf(at + 10_000, date.plusDays(1).midnight(offset))
                        val id = "app.${visits.indexOf(at)}"
                        if (from < to) UsageItem(id, id, to - from) else null
                    }
                    fun before(date: LocalDate): ScreenDay {
                        val apps = expected(date, old)
                        return day(date, (apps.size * 11_000L).takeIf { apps.isNotEmpty() }, apps)
                    }
                    val result = UsageDateCorrection(tuesday.atStartOfDay().atOffset(old), today, zone, since, now,
                        ::before, { window ->
                            times.forEach { visit(window, it, "app.${visits.indexOf(it)}") }
                            window.snapshot { it }
                        }).prepare()
                    val mismatch = result == null || (-3L..2L).any { d ->
                        val date = today.plusDays(d)
                        val actual = if (date in result) result[date]?.apps.orEmpty() else before(date).apps
                        val screen = if (date in result) result[date]?.screen else before(date).screenMs
                        val wanted = expected(date, zone)
                        actual != wanted || (screen ?: 0L) != wanted.size * 11_000L
                    }
                    if (mismatch) errors.add("$old → $zone at $elapsed ms, visits $selection")
                }
            }
        }
        assertTrue("${errors.size} movements differed. First examples ${errors.take(6)}", errors.isEmpty())
    }
}
