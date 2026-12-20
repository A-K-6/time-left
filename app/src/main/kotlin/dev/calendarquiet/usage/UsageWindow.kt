package dev.calendarquiet.usage

import android.app.usage.UsageEvents.Event
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageHistory
import dev.calendarquiet.core.UsageItem
import java.time.LocalDate
import java.time.ZoneId

internal data class UsageSnapshot(val screen: Long?, val apps: List<UsageItem>) {
    // A missing source must not erase a better saved snapshot.
    fun canUpdate(saved: ScreenDay?): Boolean =
        (screen != null || apps.isNotEmpty()) &&
            (screen != null || saved?.screenMs == null) &&
            (apps.isNotEmpty() || saved?.apps.isNullOrEmpty())
}

/** Include transitions before midnight, but only credit their intersection with this civil day. */
internal class UsageWindow(val start: Long, val end: Long) {
    private val screen = UsageHistory(start, end)
    private val apps = UsageHistory(start, end)
    // A truncated event stream may start mid-session. Never invent screen-on time.
    private var screenOff = false
    private val waiting = mutableSetOf<String>()

    fun accept(type: Int, at: Long, id: String? = null) {
        if (at > end) return
        when (type) {
            Event.SCREEN_INTERACTIVE -> {
                screenOff = false
                screen.transition("screen", at, true)
                // Android can report the unlocking activity before the screen-on event.
                waiting.forEach { apps.transition(it, at, true) }
                waiting.clear()
            }
            Event.SCREEN_NON_INTERACTIVE, Event.DEVICE_SHUTDOWN, Event.DEVICE_STARTUP -> {
                screenOff = true
                waiting.clear()
                screen.closeAll(at)
                apps.closeAll(at)
            }
            Event.ACTIVITY_RESUMED -> if (!id.isNullOrBlank()) {
                if (screenOff) waiting.add(id) else apps.transition(id, at, true)
            }
            Event.ACTIVITY_PAUSED -> if (!id.isNullOrBlank()) {
                waiting.remove(id)
                apps.transition(id, at, false)
            }
        }
    }

    fun snapshot(label: (String) -> String) = UsageSnapshot(
        screen.totals()["screen"],
        apps.totals().map { (id, ms) -> UsageItem(id, label(id).trim().ifBlank { id }, ms) }
            .sortedByDescending { it.ms }
    )

    companion object {
        fun forDay(day: LocalDate, zone: ZoneId, now: Long): UsageWindow {
            fun midnight(date: LocalDate) = date.atStartOfDay(zone).toInstant().toEpochMilli()
            return UsageWindow(midnight(day), minOf(now, midnight(day.plusDays(1))))
        }
    }
}
