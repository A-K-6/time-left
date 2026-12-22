package dev.calendarquiet.desktop

import com.google.gson.Gson
import dev.calendarquiet.core.EventFocus
import dev.calendarquiet.core.FocusTiming
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

class CalendarFocusTest {
    @get:Rule val folder = TemporaryFolder()
    private val idle = DesktopState(timers = TimerState(focusMinutes = 23))

    private fun <T> edt(block: () -> T): T {
        val task = FutureTask { runCatching(block) }
        SwingUtilities.invokeLater(task)
        return task.get(5, TimeUnit.SECONDS).getOrThrow()
    }

    private fun await(ready: () -> Boolean) {
        repeat(150) {
            if (edt(ready)) return
            Thread.sleep(25)
        }
        fail("Calendar snapshot did not settle")
    }

    private fun localCalendar(items: List<Appointment>, test: (ScheduleModel) -> Unit) {
        val directory = folder.newFolder().toPath()
        savePrivate(directory.resolve("calendar.json"), Gson().toJson(mapOf("appointments" to items)))
        val model = ScheduleModel(directory, null) { true }
        try {
            edt { model.start() }
            test(model)
        } finally { edt { model.close() } }
    }

    @Test fun allDayMidnightsUseUtcDatesAcrossDstInBothDirections() {
        val previous = TimeZone.getDefault()
        try {
            for ((zone, day) in listOf("Europe/Berlin" to LocalDate.of(2026, 3, 29),
                    "America/New_York" to LocalDate.of(2026, 11, 1))) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                val item = Appointment(LOCAL, "Festival", day.midnight(), day.plusDays(2).midnight(), allDay = true)
                val row = item.forTimer(4)
                assertEquals(day.midnight(ZoneOffset.UTC), row.start)
                assertEquals(day.plusDays(2).midnight(ZoneOffset.UTC), row.end)
                localCalendar(listOf(item)) { model ->
                    val now = item.end - 9 * MINUTE - 20_000
                    val request = edt { requireNotNull(model.focusFor(model.events.single(), idle.timers, now)) }
                    assertEquals(EventFocus(FocusTiming.ALL_DAY, 9, false), request.proposal)
                    assertEquals(9 * MINUTE, request.start(idle, now).timers.active?.durationMillis)
                    assertEquals(EventFocus(FocusTiming.BEFORE, 3, false), edt {
                        model.focusFor(model.events.single(), idle.timers, item.start - 3 * MINUTE)?.proposal
                    })
                }
            }
        } finally { TimeZone.setDefault(previous) }
    }

    @Test fun localFocusSurvivesExternalRefreshIntervalsAndCannotReplaceARunningTimer() {
        val now = System.currentTimeMillis()
        val item = Appointment(LOCAL, "Review", now - MINUTE, now + 90 * MINUTE)
        localCalendar(listOf(item)) { model ->
            val request = edt { requireNotNull(model.focusFor(model.events.single(), idle.timers, now)) }
            val later = now + 2 * MINUTE
            edt {
                model.refreshVisible(later, returning = false)
                assertTrue(model.canCopy(LOCAL))
                assertFalse(model.loading)
            }
            val running = request.start(idle, later)
            assertEquals(later + 23 * MINUTE, running.timers.active?.endsAt)
            assertSame(running, request.start(running, later))
            assertNull(edt { model.focusFor(request.item, running.timers, later) })
        }
    }

    @Test fun onlyTheShownOfferCanStartAndTheCalendarNeverMovesARunningDeadline() {
        val now = System.currentTimeMillis()
        val selected = Appointment(LOCAL, "Private name", now - MINUTE, now + 20 * MINUTE)
        val busy = Appointment(LOCAL, "Next", now + 8 * MINUTE + 1234, now + 18 * MINUTE)
        localCalendar(listOf(selected, busy)) { model ->
            val request = edt { requireNotNull(model.focusFor(model.events.first(), idle.timers, now)) }
            assertEquals(EventFocus(FocusTiming.DURING, 8, false, limitingBusyStart = busy.start), request.proposal)
            assertEquals(now + 1235, request.nextUpdate())
            assertSame(idle, request.start(idle, now + 1235))
            val changed = idle.copy(timers = idle.timers.copy(focusMinutes = 40))
            assertSame(changed, request.start(changed, now))
            for (timer in listOf(idle.start(TimerKind.BREAK, now), idle.start(TimerKind.LONG_BREAK, now),
                    idle.start(TimerKind.FOCUS, now).togglePause(now),
                    idle.until(TimerKind.EVENT, "Existing", now + MINUTE, now),
                    idle.until(TimerKind.FREE_TIME, "Existing", now + MINUTE, now))) {
                assertSame(timer, request.start(timer, now))
                assertNull(edt { model.focusFor(model.events.first(), timer.timers, now) })
            }
            val running = request.start(idle, now + 100)
            assertEquals("Focus", running.timers.active?.title)
            assertEquals(23, running.timers.focusMinutes)
            assertEquals(8 * MINUTE, running.timers.active?.durationMillis)
            assertNull(running.timers.active?.plannedBreakMinutes)
            edt { model.refresh() }
            assertSame("The old request survived a new snapshot", idle, request.start(idle, now))
            assertEquals(now + 100 + 8 * MINUTE, running.tick(now + MINUTE).timers.active?.endsAt)
        }
    }

    @Test fun aRowIndexDisambiguatesCollidingCalendarsAndOnlyTheExactVisibleOccurrenceCanStart() {
        val first = CalendarSource(SYSTEM + "Aa", "Studio", 0x287AC9, false)
        val second = first.copy(id = SYSTEM + "BB", name = "Other")
        assertEquals(first.id.hashCode(), second.id.hashCode())
        val at = System.currentTimeMillis()
        val item = Appointment(first.id, "Review", at - MINUTE, at + 40 * MINUTE, id = "shared", editable = false)
        val other = item.copy(calendar = second.id)
        val declined = item.copy(id = "declined", start = at + 2 * MINUTE, declined = true)
        val later = item.copy(start = at + 12 * MINUTE + 30_000)
        val past = item.copy(id = "past", start = at - 5 * MINUTE, end = at - 2 * MINUTE)
        val allowed = AtomicBoolean(true)
        var notify: (() -> Unit)? = null
        val model = ScheduleModel(folder.root.toPath(), null, { _, hidden ->
            check(!SwingUtilities.isEventDispatchThread())
            if (!allowed.get()) throw SecurityException()
            DeviceData(listOf(first, second), listOf(past, item, other, declined, later)
                .filter { it.calendar.removePrefix(SYSTEM) !in hidden }.map { it.copy() })
        }, watchDevice = { listener -> notify = listener; AutoCloseable {} }) { true }
        fun settled() = !model.loading && !model.working
        fun request() = edt {
            requireNotNull(model.focusFor(model.events.single { it == item }, idle.timers, System.currentTimeMillis()))
        }
        try {
            edt { model.start(); model.useDevice(true) {} }
            await { settled() && model.events.size == 5 }
            val before = request()
            assertEquals(EventFocus(FocusTiming.DURING, 12, true, limitingBusyStart = later.start), before.proposal)
            edt {
                val now = System.currentTimeMillis()
                assertNull("A copied object is not a selected snapshot row", model.focusFor(item, idle.timers, now))
                assertNull(model.focusFor(before.item, idle.timers, now + MINUTE))
                assertEquals(FocusTiming.ENDED, model.focusFor(model.events.first(), idle.timers, now)?.proposal?.timing)
                val no = requireNotNull(model.focusFor(model.events.single { it.declined }, idle.timers, now))
                assertEquals(FocusTiming.DECLINED, no.proposal.timing)
                assertSame(idle, no.start(idle, now))
                model.toggle(second) {}
            }
            await { settled() && other !in model.events }
            assertSame(idle, before.start(idle, System.currentTimeMillis()))
            val filtered = request()
            assertFalse(filtered.proposal.busyNow)
            val signal = edt {
                model.onChange = { check(SwingUtilities.isEventDispatchThread()) { "Calendar UI changed off Swing" } }
                requireNotNull(notify)
            }
            // Hold the event queue while the native watcher reports a change on its own thread.
            val busy = CountDownLatch(1)
            val release = CountDownLatch(1)
            SwingUtilities.invokeLater {
                busy.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            try {
                assertTrue(busy.await(3, TimeUnit.SECONDS))
                signal()
                assertSame("The notification debounce left a valid request", idle,
                    filtered.start(idle, System.currentTimeMillis()))
            } finally { release.countDown() }
            assertNull(edt { model.focusFor(filtered.item, idle.timers, System.currentTimeMillis()) })
            await { settled() && model.events.none { it === filtered.item } }
            val current = request()
            allowed.set(false)
            edt { model.refresh() }
            await { settled() && model.issue != null }
            assertTrue(edt { model.events.isEmpty() })
            assertSame(idle, current.start(idle, System.currentTimeMillis()))
        } finally { edt { model.close() } }
    }
}
