package dev.calendarquiet.usage

import android.app.usage.UsageEvents.Event
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageHistory
import dev.calendarquiet.core.UsageItem
import java.time.LocalDate
import java.time.ZoneId

internal data class UsageSnapshot(val screen: Long?, val apps: List<UsageItem>) {
    fun canUpdate(saved: ScreenDay?, moved: Boolean = false): Boolean {
        if (screen == null) return apps.isNotEmpty() && saved?.screenMs == null
        // A zone change can leave only lock-screen time or a known inactive day.
        // Otherwise an isolated screen event must not erase known activity.
        if (moved || apps.isNotEmpty()) return true
        return saved?.apps.isNullOrEmpty() && (screen != 0L || (saved?.screenMs ?: 0) == 0L)
    }
}

/** Include transitions before midnight, but only credit their intersection with this civil day. */
internal class UsageWindow(val start: Long, val end: Long) {
    private val screen = UsageHistory(start, end)
    private val apps = UsageHistory(start, end)
    // Activity identity is transient. Only the union of each package's visits is reported.
    private val resumed = mutableMapOf<String, MutableSet<String?>>()
    private var screenOff = false
    private var offAllDay = false
    private var locked = false
    private val blocked get() = screenOff || locked

    fun accept(type: Int, at: Long, id: String? = null, className: String? = null) {
        if (at >= end) return
        when (type) {
            Event.SCREEN_INTERACTIVE, Event.KEYGUARD_HIDDEN -> {
                if (type == Event.SCREEN_INTERACTIVE) {
                    screenOff = false
                    offAllDay = false
                    screen.transition("screen", at, true)
                } else {
                    locked = false
                    // An unlock contradicts an uninterrupted off interval,
                    // even if Android omitted the corresponding screen-on.
                    offAllDay = false
                }
                // A resume can precede either the screen-on event or the unlock event.
                if (!blocked) resumed.keys.forEach { apps.transition(it, at, true) }
            }
            Event.SCREEN_NON_INTERACTIVE, Event.KEYGUARD_SHOWN -> {
                if (!blocked) apps.closeAll(at)
                if (type == Event.SCREEN_NON_INTERACTIVE) {
                    // A keyguard overlay can disappear without a second resume.
                    // A screen-off event ends the previous active session.
                    if (!screenOff) resumed.clear()
                    screen.closeAll(at)
                    screenOff = true
                    if (at <= start) offAllDay = true
                } else locked = true
            }
            Event.DEVICE_SHUTDOWN, Event.DEVICE_STARTUP -> {
                if (type == Event.DEVICE_SHUTDOWN) {
                    screen.closeAll(at)
                    apps.closeAll(at)
                } else {
                    // A boot proves a gap, but gives no end time for pre-boot visits.
                    screen.discardOpen()
                    apps.discardOpen()
                }
                resumed.clear()
                locked = false
                offAllDay = false
                // After boot an app resume is evidence for that app, even without screen events.
                screenOff = type == Event.DEVICE_SHUTDOWN
            }
            Event.ACTIVITY_RESUMED -> if (!id.isNullOrBlank()) {
                offAllDay = false
                val classes = resumed.getOrPut(id) { mutableSetOf() }
                classes.add(className)
                if (!blocked && classes.size == 1) apps.transition(id, at, true)
            }
            Event.ACTIVITY_PAUSED, Event.ACTIVITY_STOPPED -> {
                if (id.isNullOrBlank()) return
                // An anonymous STOPPED can belong to a predecessor that already paused.
                if (type == Event.ACTIVITY_STOPPED && className.isNullOrBlank()) return
                val classes = resumed[id] ?: return
                if (!classes.remove(className) && type == Event.ACTIVITY_PAUSED &&
                    classes.size == 1 && (className == null || classes.first() == null)) {
                    // Some event streams omit the class on just one edge.
                    classes.clear()
                }
                if (classes.isEmpty()) {
                    resumed.remove(id)
                    apps.transition(id, at, false)
                }
            }
        }
    }

    fun snapshot(label: (String) -> String) = UsageSnapshot(
        screen.totals()["screen"] ?: 0L.takeIf { offAllDay && end > start },
        apps.totals().map { (id, ms) -> UsageItem(id, label(id).trim().ifBlank { id }, ms) }
            .sortedWith(compareByDescending<UsageItem> { it.ms }.thenBy { it.id })
    )

    companion object {
        fun forDay(day: LocalDate, zone: ZoneId, now: Long): UsageWindow {
            fun midnight(date: LocalDate) = date.atStartOfDay(zone).toInstant().toEpochMilli()
            return UsageWindow(midnight(day), minOf(now, midnight(day.plusDays(1))))
        }
    }
}
