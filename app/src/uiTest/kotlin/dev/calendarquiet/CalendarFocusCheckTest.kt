package dev.calendarquiet

import android.Manifest
import android.os.Looper
import android.provider.CalendarContract
import dev.calendarquiet.core.*
import dev.calendarquiet.data.Occurrence
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CalendarFocusCheckTest {
    private val app get() = RuntimeEnvironment.getApplication().quietApp
    private val timers get() = app.timers
    private val cache get() = app.uiCalendars
    private lateinit var provider: ReminderCalendars
    private lateinit var selected: Occurrence
    private lateinit var proposal: EventFocus
    private var revision = 0L
    private var token = 0L
    private val now = System.currentTimeMillis()
    private val event = CalendarEvent(45, 1, "Private review", "Private notes", now - MINUTE, now + 60 * MINUTE)

    @Before fun init() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        provider = Robolectric.setupContentProvider(ReminderCalendars::class.java, CalendarContract.AUTHORITY)
        provider.events = listOf(event)
        timers.refresh() // Complete the app's initial history import before comparing timer snapshots.
        timers.saveSettings(35, null, null, null)
        revision = timers.state.value.revision
        selected = Occurrence(event, cache.sources().first(), null, ZoneId.systemDefault())
        token = cache.generation()
        proposal = eventFocus(event, provider.events, now, selected.zone, 35)
    }

    private suspend fun start(isSelected: Boolean = true) =
        timers.startEventFocus(selected, proposal, revision, cache, token) { isSelected }

    private suspend fun reject(isSelected: Boolean = true) {
        val before = timers.state.value
        assertTrue(runCatching { start(isSelected) }.exceptionOrNull() is IllegalStateException)
        assertEquals(before, timers.state.value)
    }

    @Test fun liveEventAndBusyWindowComeFromTheSameProviderRead() = runBlocking {
        val before = provider.reads
        start()
        assertEquals("The approved live occurrence and conflicts must share a snapshot", 1, provider.reads - before)
    }

    @Test fun aMovedBusyStartRejectsApprovalEvenWithinTheSameWholeMinute() = runBlocking {
        val next = event.copy(id = 46, start = now + 19 * MINUTE + 45_000)
        proposal = eventFocus(event, listOf(event, next), now, selected.zone, 35)
        assertEquals(next.start, proposal.limitingBusyStart)
        provider.events = listOf(event, next.copy(start = next.start + 1_000))
        val current = eventFocus(event, provider.events, now, selected.zone, 35)
        assertEquals(proposal.minutes, current.minutes)
        assertEquals(next.start + 1_000, current.limitingBusyStart)
        reject()
    }

    @Test @Config(sdk = [33, 35])
    fun editingExistingEventsRequiresAnExplicitProviderGrant() = runBlocking {
        val grants = setOf(CalendarContract.Calendars.CAL_ACCESS_EDITOR, CalendarContract.Calendars.CAL_ACCESS_OWNER,
            CalendarContract.Calendars.CAL_ACCESS_ROOT)
        val denied = listOf(null, CalendarContract.Calendars.CAL_ACCESS_READ, CalendarContract.Calendars.CAL_ACCESS_RESPOND,
            CalendarContract.Calendars.CAL_ACCESS_OVERRIDE, CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR, 999)
        for (access in denied + grants) {
            provider.workAccess = access
            cache.invalidate()
            assertTrue(cache.editableIds.value.isEmpty())
            cache.sources()
            val result = runCatching { cache.verify(selected, cache.generation(), requireEdit = true) }
            assertEquals("Calendar access $access", access in grants, result.isSuccess)
            assertEquals(access in grants, event.calendarId in cache.editableIds.value)
        }
    }

    @Test fun oneSourceAndOneInstanceQueryLoadALargeReadOnlyCalendarOffTheMainThread() = runBlocking {
        cache.invalidate()
        provider.workAccess = CalendarContract.Calendars.CAL_ACCESS_READ
        provider.events = (1L..100L).map { event.copy(id = it) }
        var queries = 0
        provider.onRead = {
            assertNotSame(Looper.getMainLooper(), Looper.myLooper())
            queries++
        }
        val window = CalendarWindow(now - HOUR, now + 2 * HOUR, null)
        assertEquals(100, cache.events(window).size)
        assertEquals(100, cache.events(window).size)
        assertEquals(2, queries)
        assertFalse(event.calendarId in cache.editableIds.value)
    }

    @Test fun aSlowProviderCannotBlockOrReplaceAnIndependentManualTimer() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        provider.onRead = {
            reading.complete(Unit)
            check(release.await(5, TimeUnit.SECONDS))
        }
        val attempt = async(Dispatchers.IO) { runCatching { start() } }
        try {
            withTimeout(3_000) {
                reading.await()
                timers.startDuration(TimerKind.BREAK, 5)
            }
        } finally { release.countDown() }
        assertTrue(attempt.await().exceptionOrNull() is IllegalStateException)
        assertEquals(TimerKind.BREAK, timers.state.value.active!!.kind)
    }

    @Test fun replacementSourceOccurrenceAndDuplicateIdentityCannotInheritApproval() = runBlocking {
        for (replacement in listOf(event.copy(calendarId = 2), event.copy(start = now), event.copy(id = 43),
            event.copy(end = event.end + 1), event.copy(title = "Other"), event.copy(declined = true))) {
            provider.events = listOf(replacement)
            reject()
        }
        provider.events = listOf(event, event.copy(title = "Other"))
        reject()
        provider.events = listOf(event)
        provider.workName = "Replacement calendar"
        reject()
    }

    @Test fun lostSelectionNewPresetChangedBusyWindowOrProviderFailureRejectTheOriginalTap() = runBlocking {
        reject(isSelected = false)
        provider.events = listOf(event, event.copy(calendarId = 2))
        reject()
        provider.events = listOf(event, event.copy(start = now + 10 * MINUTE))
        reject()
        provider.events = listOf(event)
        provider.unavailable = true
        reject()
        provider.unavailable = false
        timers.selectCalendars(setOf(1))
        reject()
        timers.selectCalendars(null)
        timers.saveSettings(10, null, null, null)
        reject()
    }

    @Test fun revokedPermissionAndInvalidationDuringReadFailClosed() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        reject()
        assertTrue(cache.generation() > token)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        // Start the second attempt against a fresh snapshot so it reaches the provider.
        selected = selected.copy(source = cache.sources().first())
        token = cache.generation()
        provider.onRead = { cache.invalidate() }
        reject()
        assertTrue(cache.generation() > token)
    }

    @Test fun cannotReplaceAPausedBreakFixedTimerOrAFocusStartedByAnotherTap() = runBlocking {
        timers.startDuration(TimerKind.BREAK, 5)
        timers.pauseOrResume(timers.state.value.active!!.id)
        reject()
        timers.clear()
        timers.startUntil(TimerKind.EVENT, "Event", now + 15 * MINUTE)
        reject()
        timers.clear()
        revision = timers.state.value.revision
        start()
        reject()
        val active = timers.state.value.active!!
        assertEquals("Focus", active.title)
        assertEquals(TimerKind.FOCUS, active.kind)
        assertEquals(35 * MINUTE, active.durationMillis)
        assertTrue(active.canPause)
        assertNull(active.plannedBreakMinutes)
    }
}
