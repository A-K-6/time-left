package dev.calendarquiet.usage

import android.app.usage.UsageEvents.Event
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.UsageItem
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class UsageCollectorWindowTest {
    @Test fun startupClearsEarlierLockAndScreenStateWithoutInventingScreenTime() {
        val window = UsageWindow(10, 100)
        window.accept(Event.SCREEN_NON_INTERACTIVE, 1)
        window.accept(Event.KEYGUARD_SHOWN, 2)
        window.accept(Event.ACTIVITY_RESUMED, 5, "old")
        window.accept(Event.DEVICE_STARTUP, 20)
        window.accept(Event.ACTIVITY_RESUMED, 25, "notes")
        window.accept(Event.ACTIVITY_PAUSED, 32, "notes")
        assertEquals(UsageSnapshot(null, listOf(UsageItem("notes", "notes", 7))), window.snapshot { it })
    }

    @Test fun onlyAnOffIntervalCoveringTheWholeWindowProvesZero() {
        val missingStart = UsageWindow(10, 100)
        missingStart.accept(Event.SCREEN_NON_INTERACTIVE, 11)
        assertNull(missingStart.snapshot { it }.screen)
        val inactive = UsageWindow(10, 100)
        inactive.accept(Event.SCREEN_NON_INTERACTIVE, 8)
        inactive.accept(Event.SCREEN_NON_INTERACTIVE, 20)
        inactive.accept(Event.SCREEN_INTERACTIVE, 100)
        assertEquals(UsageSnapshot(0, emptyList()), inactive.snapshot { it })
    }

    @Test fun anOffEventBeforeMidnightCannotProveZeroAcrossAnUnexplainedUnlockOrResume() {
        for (signal in listOf(Event.KEYGUARD_HIDDEN, Event.ACTIVITY_RESUMED)) {
            val window = UsageWindow(100, 1_000)
            window.accept(Event.SCREEN_NON_INTERACTIVE, 10)
            window.accept(signal, 110, "reader")
            window.accept(Event.ACTIVITY_PAUSED, 115, "reader")
            window.accept(Event.SCREEN_NON_INTERACTIVE, 120)
            assertEquals(UsageSnapshot(null, emptyList()), window.snapshot { it })
        }
    }

    @Test fun startupWithoutShutdownDiscardsUnfinishedIntervalsAcrossTheReboot() {
        val window = UsageWindow(0, 10_000)
        with(window) {
            accept(Event.SCREEN_INTERACTIVE, 10)
            accept(Event.ACTIVITY_RESUMED, 11, "notes")
            accept(Event.ACTIVITY_PAUSED, 15, "notes")
            accept(Event.SCREEN_NON_INTERACTIVE, 16)
            accept(Event.SCREEN_INTERACTIVE, 20)
            accept(Event.ACTIVITY_RESUMED, 20, "notes")
            // No evidence of how long the device was off.
            accept(Event.DEVICE_STARTUP, 9_000)
            accept(Event.SCREEN_INTERACTIVE, 9_001)
            accept(Event.ACTIVITY_RESUMED, 9_002, "notes")
            accept(Event.DEVICE_SHUTDOWN, 9_005)
        }
        assertEquals(UsageSnapshot(10, listOf(UsageItem("notes", "notes", 7))), window.snapshot { it })
    }

    @Test fun anOldStopWithoutClassInformationCannotEndTheNextVisit() {
        val window = UsageWindow(10, 50)
        window.accept(Event.ACTIVITY_RESUMED, 10, "notes")
        window.accept(Event.ACTIVITY_PAUSED, 15, "notes")
        window.accept(Event.ACTIVITY_RESUMED, 20, "notes")
        window.accept(Event.ACTIVITY_STOPPED, 25, "notes")
        assertEquals(UsageSnapshot(null, listOf(UsageItem("notes", "notes", 35))), window.snapshot { it })
    }

    @Test fun aResumeWhileLockedWaitsForBothUnlockAndScreenOnInEitherOrder() {
        val unlock = Event.KEYGUARD_HIDDEN
        val screenOn = Event.SCREEN_INTERACTIVE
        for ((first, second) in listOf(unlock to screenOn, screenOn to unlock)) {
            val window = UsageWindow(0, 100)
            window.accept(Event.SCREEN_NON_INTERACTIVE, 10)
            window.accept(Event.KEYGUARD_SHOWN, 11)
            window.accept(Event.ACTIVITY_RESUMED, 12, "notes")
            window.accept(first, 20)
            window.accept(second, 30)
            window.accept(Event.ACTIVITY_PAUSED, 32, "notes")
            assertEquals("First event $first", 2L, window.snapshot { it }.apps.single().ms)
        }
    }

    @Test fun aPauseWhileLockedCancelsAnEarlyResumeAndLockCutsOffActiveTime() {
        val window = UsageWindow(0, 100)
        window.accept(Event.SCREEN_INTERACTIVE, 1)
        window.accept(Event.ACTIVITY_RESUMED, 2, "notes")
        window.accept(Event.KEYGUARD_SHOWN, 6)
        window.accept(Event.ACTIVITY_PAUSED, 8, "notes")
        window.accept(Event.ACTIVITY_RESUMED, 9, "other")
        window.accept(Event.ACTIVITY_PAUSED, 11, "other")
        window.accept(Event.KEYGUARD_HIDDEN, 20)
        assertEquals(listOf(UsageItem("notes", "notes", 4)), window.snapshot { it }.apps)
    }

    @Test fun anInteractiveKeyguardOverlaySuspendsAnOtherwiseResumedActivity() {
        val window = UsageWindow(0, 20_000)
        window.accept(Event.SCREEN_INTERACTIVE, 0)
        window.accept(Event.ACTIVITY_RESUMED, 0, "notes", "Main")
        window.accept(Event.KEYGUARD_SHOWN, 5_000)
        window.accept(Event.KEYGUARD_HIDDEN, 15_000)
        window.accept(Event.ACTIVITY_PAUSED, 20_000, "notes", "Main")
        assertEquals(UsageSnapshot(20_000, listOf(UsageItem("notes", "notes", 10_000))), window.snapshot { it })
    }

    @Test fun aPackagePauseWithMissingClassInformationClosesTheOnlyResumedActivity() {
        for ((start, end) in listOf("Main" to null, null to "Main")) {
            val window = UsageWindow(0, 20_000)
            window.accept(Event.ACTIVITY_RESUMED, 1_000, "notes", start)
            window.accept(Event.ACTIVITY_PAUSED, 7_000, "notes", end)
            assertEquals(6_000L, window.snapshot { it }.apps.single().ms)
        }
    }

    @Test fun daylightSavingDaysClipOpenAppsAndScreenAtTheNextLocalMidnightOrNow() {
        val zone = ZoneId.of("America/New_York")
        for ((day, hours) in listOf(LocalDate.of(2026, 3, 8) to 23L, LocalDate.of(2026, 11, 1) to 25L)) {
            val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
            for ((now, elapsed) in listOf(start + 11 to 11L, Long.MAX_VALUE to hours * HOUR)) {
                val window = UsageWindow.forDay(day, zone, now)
                window.accept(Event.SCREEN_INTERACTIVE, start - 60)
                window.accept(Event.ACTIVITY_RESUMED, start - 30, "notes")
                window.accept(Event.ACTIVITY_RESUMED, start + 1, "notes")
                window.accept(Event.ACTIVITY_PAUSED, start + elapsed + 1, "notes")
                assertEquals(UsageSnapshot(elapsed, listOf(UsageItem("notes", "notes", elapsed))),
                    window.snapshot { it })
            }
        }
    }
}
