package dev.calendarquiet.usage

import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageItem
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.abs

internal val ScreenDay.hasAppData get() = screenMs != null || apps.isNotEmpty()

/** Assign recent Android visits to their new calendar dates. Read every affected date before saving. */
internal class UsageDateCorrection(
    private val previous: OffsetDateTime, private val today: LocalDate, private val zone: ZoneId,
    private val since: Long, private val now: Long, private val saved: (LocalDate) -> ScreenDay,
    private val read: (UsageWindow) -> UsageSnapshot
) {
    private val yesterday = today.minusDays(1)
    private fun midnight(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun original(day: LocalDate) = day.atStartOfDay().toInstant(previous.offset).toEpochMilli()

    /** A null value retires that date's app totals. A null result keeps the whole prior report. */
    fun prepare(): Map<LocalDate, UsageSnapshot?>? {
        val dates = linkedSetOf(today, yesterday)
        // Moving west before midnight can leave a report on a date that is now in the future.
        for (i in 1L..2L) if (today.plusDays(i) <= previous.toLocalDate()) dates.add(today.plusDays(i))

        // Only visit older history if activity crossed the edge of the normal two-day import.
        // Keep the far edge fixed. Moving that edge would require re-reading still older days.
        val oldStart = original(yesterday)
        val newStart = midnight(yesterday)
        val overlap = UsageWindow(maxOf(since, minOf(oldStart, newStart)), maxOf(oldStart, newStart))
        val crossesWholeDay = abs(oldStart - newStart) > 86_400_000L
        val oldest = today.minusDays(if (crossesWholeDay) 3 else 2)
        val previousFirst = previous.toLocalDate().minusDays(1)
        val coveredFrom = maxOf(since, original(previousFirst))
        if (crossesWholeDay || (overlap.start < overlap.end && read(overlap).hasTime)) {
            val known = saved(previousFirst).hasAppData || saved(previous.toLocalDate()).hasAppData
            var date = yesterday.minusDays(1)
            while (date >= oldest) {
                if (saved(date).hasAppData || (known && midnight(date.plusDays(1)) > coveredFrom)) dates.add(date)
                date = date.minusDays(1)
            }
        }

        val result = mutableMapOf<LocalDate, UsageSnapshot?>()
        val reduced = mutableListOf<ScreenDay>()
        for (date in dates) {
            val before = saved(date)
            check(!before.unreadable)
            val from = when {
                date >= yesterday -> midnight(date)
                !before.hasAppData -> maxOf(coveredFrom, midnight(date))
                date == oldest -> maxOf(since, original(date))
                else -> maxOf(since, midnight(date))
            }
            val end = minOf(now, midnight(date.plusDays(1)))
            val next = if (from < end) {
                read(UsageWindow(from, end)).takeIf { it.screen != null || it.apps.isNotEmpty() }
            } else null
            if (next != null && !next.canUpdate(before, moved = true)) return null
            // A retry can see both an already-written destination and the old
            // source. Verify a reduction against the original OS interval for
            // that date to avoid double counting.
            if (before.hasAppData && !next.covers(before)) {
                val prior = UsageWindow(maxOf(since, original(date)), minOf(now, original(date.plusDays(1))))
                if (prior.start >= prior.end || !read(prior).covers(before)) return null
                reduced.add(before)
            }
            result[date] = next
        }
        // A successful but empty destination read cannot justify erasing a
        // known visit. Count the sources that would actually be reduced.
        val after = result.values.filterNotNull()
        if (reduced.sumOf { it.screenMs ?: 0L } > after.sumOf { it.screen ?: 0L }) return null
        fun totals(rows: List<UsageItem>) = rows.groupingBy { it.id }.fold(0L) { total, row -> total + row.ms }
        val remaining = totals(after.flatMap { it.apps })
        if (totals(reduced.flatMap { it.apps }).any { (id, ms) -> (remaining[id] ?: 0L) < ms }) return null
        return result
    }

    private val UsageSnapshot.hasTime get() = (screen ?: 0L) > 0L || apps.isNotEmpty()

    private fun UsageSnapshot?.covers(day: ScreenDay): Boolean {
        if ((this?.screen ?: 0L) < (day.screenMs ?: 0L)) return false
        val totals = this?.apps?.associate { it.id to it.ms }.orEmpty()
        return day.apps.all { (totals[it.id] ?: 0L) >= it.ms }
    }
}
