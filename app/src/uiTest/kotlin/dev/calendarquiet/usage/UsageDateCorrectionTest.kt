package dev.calendarquiet.usage

import android.app.usage.UsageEvents.Event
import dev.calendarquiet.core.AppCoverage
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
    private val offsets = listOf("-12", "-09:30", "-05", "Z", "+01", "+05:45", "+12", "+12:45", "+14")
        .map(ZoneOffset::of)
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
        val correction = UsageDateCorrection(old.offset, ZoneOffset.ofHours(1), start + HOUR,
            listOf(AppCoverage(monday, start - 24 * HOUR, start)),
            { if (it == monday) day(it, 11_000, listOf(saved)) else day(it, null, emptyList()) },
            { window ->
                // The old interval is still readable. The destination query returned no events.
                if (window.end <= start) visit(window, start - 30_000, "reader")
                window.snapshot { it }
            })
        assertNull(correction.prepare())
    }

    @Test fun aSeparateVisitToTheSameAppCannotCoverAnEmptyDestinationRead() {
        assertMissingVisitIsDetected(HOUR + 10_000)
    }

    @Test fun anEqualIncomingVisitCannotMaskTheMissingOneOnTheSourceDate() {
        assertMissingVisitIsDetected(10_000)
    }

    private fun assertMissingVisitIsDetected(secondVisit: Long) {
        val old = tuesday.atStartOfDay().atOffset(ZoneOffset.UTC)
        val start = old.toInstant().toEpochMilli()
        val monday = tuesday.minusDays(1)
        val saved = UsageItem("reader", "reader", 8_000)
        val correction = UsageDateCorrection(old.offset, ZoneOffset.ofHours(-1), start + 2 * HOUR,
            listOf(AppCoverage(monday, start - 24 * HOUR, start), AppCoverage(tuesday, start, start + 2 * HOUR)),
            { if (it == monday || it == tuesday) day(it, 11_000, listOf(saved)) else day(it, null, emptyList()) },
            { window ->
                // Only the destination read omits the Monday visit. Tuesday has an unrelated visit.
                if (window.end > start - 23 * HOUR) visit(window, start - 24 * HOUR + 10_000, "reader")
                visit(window, start + secondVisit, "reader")
                window.snapshot { it }
            })
        assertNull(correction.prepare())
    }

    @Test fun visitsStayOnExactlyOneDateAcrossHourFractionAndDateLineChanges() {
        val errors = mutableListOf<String>()
        for (old in offsets) for (zone in offsets - old) {
            val start = tuesday.midnight(old)
            val first = start - 24 * HOUR
            for (elapsed in listOf(30 * MINUTE, 12 * HOUR, 24 * HOUR - 10 * MINUTE)) {
                val now = start + elapsed
                val today = Instant.ofEpochMilli(now).atOffset(zone).toLocalDate()
                val ranges = listOf(AppCoverage(tuesday.minusDays(1), first, start), AppCoverage(tuesday, start, now))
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
                    // Also exercise saved reports from before import bounds were recorded.
                    for (coverage in listOf(ranges, emptyList())) {
                        val result = UsageDateCorrection(old, zone, now, coverage,
                            ::before, { window ->
                                times.forEach { visit(window, it, "app.${visits.indexOf(it)}") }
                                window.snapshot { it }
                            }).prepare()?.days
                        val mismatch = result == null || (-3L..2L).any { d ->
                            val date = today.plusDays(d)
                            val actual = if (date in result) result[date]?.apps.orEmpty() else before(date).apps
                            val screen = if (date in result) result[date]?.screen else before(date).screenMs
                            val wanted = expected(date, zone)
                            actual != wanted || (screen ?: 0L) != wanted.size * 11_000L
                        }
                        if (mismatch) errors.add("$old → $zone at $elapsed ms, visits $selection, bounds ${coverage.size}")
                    }
                }
            }
        }
        assertTrue("${errors.size} movements differed. First examples ${errors.take(6)}", errors.isEmpty())
    }

    @Test fun changingZonesTwiceThenReturningKeepsEveryMillisecondOnce() {
        val errors = mutableListOf<String>()
        for (home in offsets) for (a in offsets - home) for (b in offsets - a) {
            val start = tuesday.midnight(home)
            for (elapsed in listOf(30 * MINUTE, 12 * HOUR, 24 * HOUR - MINUTE)) {
                val now = start + elapsed
                // One visit straddles midnight. The same package appears on both sides.
                val visits = listOf(start - 24 * HOUR + 10_000, start - 5_000, start + 10_000)
                fun direct(day: LocalDate, zone: ZoneOffset): ScreenDay {
                    fun overlap(from: Long, until: Long) = (minOf(until, day.plusDays(1).midnight(zone)) -
                        maxOf(from, day.midnight(zone))).coerceAtLeast(0)
                    val screen = visits.sumOf { overlap(it, it + 11_000) }
                    val app = visits.sumOf { overlap(it + 2_000, it + 10_000) }
                    val apps = if (app > 0) listOf(UsageItem("notes", "notes", app)) else emptyList()
                    return day(day, screen.takeIf { it > 0 }, apps)
                }
                var coverage = listOf(AppCoverage(tuesday.minusDays(1), start - 24 * HOUR, start),
                    AppCoverage(tuesday, start, now))
                val reports = coverage.associate { it.date to direct(it.date, home) }.toMutableMap()
                var previous = home
                for (zone in listOf(a, b, home)) {
                    val today = Instant.ofEpochMilli(now).atOffset(zone).toLocalDate()
                    val result = UsageDateCorrection(previous, zone, now, coverage,
                        { reports[it] ?: day(it, null, emptyList()) },
                        { window ->
                            visits.forEach { visit(window, it, "notes") }
                            window.snapshot { it }
                        }).prepare()
                    result?.days?.forEach { (date, next) -> reports[date] = day(date, next?.screen, next?.apps.orEmpty()) }
                    val matches = listOf(today, today.minusDays(1)).all { date ->
                        val wanted = direct(date, zone)
                        val actual = reports[date]
                        (actual?.screenMs ?: 0L) == (wanted.screenMs ?: 0L) && actual?.apps.orEmpty() == wanted.apps
                    }
                    if (result == null || !matches || reports.values.sumOf { it.screenMs ?: 0L } != 33_000L ||
                        reports.values.flatMap { it.apps }.sumOf { it.ms } != 24_000L) {
                        errors.add("$home → $a → $b → $home at $elapsed ms, failed in $zone")
                        break
                    }
                    previous = zone
                    coverage = result.coverage.filter { it.recent(today) }
                }
            }
        }
        assertTrue("${errors.size} trips differed. First examples ${errors.take(6)}", errors.isEmpty())
    }
}
