package dev.calendarquiet

import android.app.usage.UsageEvents.Event
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.UsageItem
import dev.calendarquiet.usage.UsageWindow
import dev.calendarquiet.usage.UsageSnapshot
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// Synthetic transitions only. No real device history or installed packages required.
internal fun checkScreenUsage() {
    val usage = UsageWindow(100, 300)
    usage.accept(Event.SCREEN_INTERACTIVE, 80)
    usage.accept(Event.ACTIVITY_RESUMED, 90, "one")
    usage.accept(Event.ACTIVITY_RESUMED, 101, "one")
    usage.accept(Event.ACTIVITY_RESUMED, 115, "two")
    usage.accept(Event.ACTIVITY_PAUSED, 130, "two")
    usage.accept(Event.SCREEN_NON_INTERACTIVE, 140)
    usage.accept(Event.ACTIVITY_RESUMED, 150, "off")
    usage.accept(Event.ACTIVITY_PAUSED, 190, "off")
    usage.accept(Event.SCREEN_INTERACTIVE, 200)
    usage.accept(Event.ACTIVITY_RESUMED, 205, "one")
    usage.accept(Event.DEVICE_SHUTDOWN, 210)
    usage.accept(Event.DEVICE_STARTUP, 230)
    usage.accept(Event.SCREEN_INTERACTIVE, 240)
    usage.accept(Event.ACTIVITY_RESUMED, 295, "three")
    usage.accept(Event.ACTIVITY_PAUSED, 310, "three")
    val snapshot = usage.snapshot { if (it == "three") "" else "دفتر Notes" }
    check(snapshot.screen == 110L)
    check(snapshot.apps == listOf(
        UsageItem("one", "دفتر Notes", 45),
        UsageItem("two", "دفتر Notes", 15),
        UsageItem("three", "three", 5)
    ))

    val handoff = UsageWindow(10, 50)
    handoff.accept(Event.ACTIVITY_RESUMED, 10, "same")
    handoff.accept(Event.ACTIVITY_PAUSED, 15, "same")
    handoff.accept(Event.ACTIVITY_RESUMED, 20, "same")
    // The old activity may stop after its successor resumes in the same package.
    handoff.accept(Event.ACTIVITY_STOPPED, 25, "same")
    check(handoff.snapshot { it }.apps.single().ms == 35L)

    val missing = UsageWindow(10, 30)
    missing.accept(Event.ACTIVITY_PAUSED, 15, "missing")
    check(missing.snapshot { it } == UsageSnapshot(null, emptyList()))
    val partial = UsageWindow(10, 30)
    partial.accept(Event.ACTIVITY_RESUMED, 20, "app")
    check(partial.snapshot { it } == UsageSnapshot(null, listOf(UsageItem("app", "app", 10))))

    val saved = ScreenDay("device", "This device", LocalDate.of(2026, 3, 8), 110, snapshot.apps,
        emptyList(), 0, 0, 0, true)
    check(!UsageSnapshot(null, emptyList()).canUpdate(null))
    check(!UsageSnapshot(null, snapshot.apps).canUpdate(saved))
    check(!UsageSnapshot(110, emptyList()).canUpdate(saved))
    check(UsageSnapshot(null, snapshot.apps).canUpdate(null))
    check(UsageSnapshot(120, snapshot.apps).canUpdate(saved))

    val zone = ZoneId.of("America/New_York")
    for ((day, hours) in listOf(LocalDate.of(2026, 3, 8) to 23L, LocalDate.of(2026, 11, 1) to 25L)) {
        val window = UsageWindow.forDay(day, zone, Long.MAX_VALUE)
        check(window.end - window.start == ChronoUnit.HOURS.duration.toMillis() * hours)
        check(UsageWindow.forDay(day, zone, window.start + 10).end == window.start + 10)
    }
}
