package dev.calendarquiet.usage

import dev.calendarquiet.core.AppCoverage
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

internal val ScreenDay.hasAppData get() = screenMs != null || apps.isNotEmpty()

/** Repartition only the hours we actually imported. A pause can leave gaps between those hours. */
internal class UsageDateCorrection(
    private val previousOffset: ZoneOffset, private val zone: ZoneId, private val now: Long,
    private val coverage: List<AppCoverage>, private val saved: (LocalDate) -> ScreenDay,
    private val read: (UsageWindow) -> UsageSnapshot
) {
    private val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    private val yesterday = today.minusDays(1)
    private fun midnight(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()

    data class Correction(val days: Map<LocalDate, UsageSnapshot?>, val coverage: List<AppCoverage>)
    private data class Piece(val source: LocalDate, val target: AppCoverage, val usage: UsageSnapshot)

    /** A null day retires that date's app totals. A null result keeps the whole prior report. */
    fun prepare(): Correction? {
        val first = midnight(yesterday)
        val prior = coverage.groupBy { it.date }.toMutableMap()
        // A pre-upgrade day has no saved query bounds. If the overlap reaches
        // it, verify the old date against the saved totals before adopting it.
        fun original(date: LocalDate) = date.atStartOfDay().toInstant(previousOffset).toEpochMilli()
        val legacy = (-3L..2L).map(today::plusDays).filter {
            it !in prior && original(it) < now && saved(it).let { day ->
                (day.screenMs ?: 0L) > 0L || day.apps.isNotEmpty()
            }
        }
        for (day in legacy) {
            prior[day] = listOf(AppCoverage(day, original(day), minOf(now, original(day.plusDays(1)))))
        }
        val moving = prior.filter { (date, windows) -> date >= yesterday || windows.any { it.end > first } }
        val pieces = mutableListOf<Piece>()
        fun add(source: LocalDate, target: AppCoverage) {
            pieces.add(Piece(source, target, read(UsageWindow(target.start, target.end))))
        }
        // Split each source at real local midnights. An older day that gains time
        // keeps the exact lower edge of its own saved interval, even on a second trip.
        for ((source, windows) in moving) for (window in windows) {
            if (window.end > now || window.start < midnight(today.minusDays(6))) return null
            var start = window.start
            while (start < window.end) {
                val date = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
                val end = minOf(window.end, midnight(date.plusDays(1)))
                add(source, AppCoverage(date, start, end))
                start = end
            }
        }
        val dates = linkedSetOf(today, yesterday)
        dates.addAll(moving.keys.filter { it > today })
        for (piece in pieces) if (piece.source != piece.target.date && piece.usage.hasTime) {
            dates.add(piece.source)
            dates.add(piece.target.date)
        }
        val days = mutableMapOf<LocalDate, UsageSnapshot?>()
        // An older report with no crossing activity need not be reconstructed.
        // Its events may already have expired. Keep only the non-overlapping bounds.
        val updated = coverage.filter { it.date !in dates && it.start < first }
            .mapTo(mutableListOf()) { it.copy(end = minOf(it.end, first)) }
        for (date in dates) {
            val before = saved(date)
            check(!before.unreadable)
            if (date !in moving) prior[date].orEmpty().forEach { add(date, it) }
            val assigned = pieces.filter { it.target.date == date }
            val target = assigned.map { it.usage }.combined()
            val ranges = when (date) {
                today, yesterday -> listOfNotNull(midnight(date).takeIf { it < now }?.let {
                    AppCoverage(date, it, minOf(now, midnight(date.plusDays(1))))
                })
                else -> assigned.map { it.target }.joined()
            }
            // Today and yesterday include newly available activity. Elsewhere,
            // never read the gap between a saved interval and an incoming one.
            val next = if (date == today || date == yesterday) {
                ranges.singleOrNull()?.let { read(UsageWindow(it.start, it.end)) }
            } else target
            if (!next.covers(target.screen, target.apps)) return null
            if (before.hasAppData) {
                val source = pieces.filter { it.source == date }.map { it.usage }.combined()
                if (date in legacy && !source.matches(before)) return null
                // Verify each original date independently. An incoming visit of
                // equal length must not mask a missing piece of the previous day.
                val proof = if (date in prior) source else next
                if (!proof.covers(before.screenMs, before.apps)) return null
            }
            if ((next?.screen ?: 0L) > 26 * HOUR || next?.apps?.any { it.ms > 26 * HOUR } == true) return null
            days[date] = next?.takeIf { it.screen != null || it.apps.isNotEmpty() }
            if (days[date] != null) updated.addAll(ranges)
        }
        return Correction(days, updated)
    }

    private val UsageSnapshot.hasTime get() = (screen ?: 0L) > 0L || apps.isNotEmpty()

    private fun UsageSnapshot.matches(day: ScreenDay) = screen == day.screenMs &&
        apps.associate { it.id to it.ms } == day.apps.associate { it.id to it.ms }

    private fun List<AppCoverage>.joined(): List<AppCoverage> {
        val result = mutableListOf<AppCoverage>()
        for (range in sortedBy { it.start }) {
            val last = result.lastOrNull()
            if (last == null || last.end < range.start) result.add(range)
            else {
                check(last.end == range.start)
                result[result.lastIndex] = last.copy(end = range.end)
            }
        }
        return result
    }

    private fun List<UsageSnapshot>.combined(): UsageSnapshot {
        val screens = mapNotNull { it.screen }
        val apps = flatMap { it.apps }.groupBy { it.id }.values.map { visits ->
            visits.first().copy(ms = visits.sumOf { it.ms })
        }.sortedWith(compareByDescending<UsageItem> { it.ms }.thenBy { it.id })
        return UsageSnapshot(screens.takeIf { it.isNotEmpty() }?.sum(), apps)
    }

    private fun UsageSnapshot?.covers(screen: Long?, apps: List<UsageItem>): Boolean {
        if ((this?.screen ?: 0L) < (screen ?: 0L)) return false
        val totals = this?.apps?.associate { it.id to it.ms }.orEmpty()
        return apps.all { (totals[it.id] ?: 0L) >= it.ms }
    }
}
