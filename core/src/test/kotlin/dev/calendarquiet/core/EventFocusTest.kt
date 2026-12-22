package dev.calendarquiet.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class EventFocusTest {
    private val utc = ZoneOffset.UTC
    private val eastern = ZoneId.of("America/New_York")
    private val now = millis("2026-12-22T23:57:00Z")
    private val live = CalendarEvent(1, 7, "Review", "", now - 10 * MINUTE, now + HOUR)

    private fun millis(time: String) = Instant.parse(time).toEpochMilli()
    private fun allDay(from: String, until: String) = live.copy(
        id = 2, allDay = true, start = millis("${from}T00:00:00Z"), end = millis("${until}T00:00:00Z"))

    @Test fun liveEventUsesSavedPresetEvenWhenOmittedFromTheSnapshot() {
        assertEquals(EventFocus(FocusTiming.DURING, 37, false), eventFocus(live, emptyList(), now, utc, 37))
    }

    @Test fun liveWindowStartsAtTheEventBoundaryAndUsesOnlyWholeMinutesLeft() {
        val selected = live.copy(start = now, end = now + 9 * MINUTE - 1)
        assertEquals(EventFocus(FocusTiming.DURING, 8, false), eventFocus(selected, listOf(selected), now, utc, 25))
    }

    @Test fun futureFocusStartsNowAndStopsBeforeTheSelectedStartEvenIfMarkedFree() {
        val future = live.copy(start = now + 12 * MINUTE - 1, busy = false)
        assertEquals(EventFocus(FocusTiming.BEFORE, 11, false), eventFocus(future, emptyList(), now, utc, 25))
        val earlier = live.copy(id = 3, start = now + 5 * MINUTE)
        assertEquals(EventFocus(FocusTiming.BEFORE, 5, false, earlier.start),
            eventFocus(future, listOf(earlier), now, utc, 25))
    }

    @Test fun declinedSelectionHasNoOffer() {
        assertEquals(EventFocus(FocusTiming.DECLINED, 0, false),
            eventFocus(live.copy(declined = true), emptyList(), now, utc, 25))
    }

    @Test fun invalidIntervalsCannotOfferOrLimitFocus() {
        val start = now + 5 * MINUTE
        val invalid = listOf(
            live.copy(id = 2, start = start, end = start),
            live.copy(id = 3, start = start, end = start - MINUTE),
            // Both all-day boundaries encode the same UTC date.
            live.copy(id = 4, start = start, end = start + HOUR, allDay = true),
        )
        for (row in invalid) assertEquals(0, eventFocus(row, emptyList(), now, utc, 25).minutes)
        assertEquals(EventFocus(FocusTiming.DURING, 25, false), eventFocus(live, invalid, now, utc, 25))
    }

    @Test fun rejectInvalidPresetsAndAllowBothTimerLimits() {
        val longEvent = live.copy(end = now + 4 * HOUR)
        for (preset in listOf(-1, 0, 181)) {
            assertEquals(0, eventFocus(longEvent, emptyList(), now, utc, preset).minutes)
        }
        for (preset in listOf(1, 180)) {
            assertEquals(preset, eventFocus(longEvent, emptyList(), now, utc, preset).minutes)
        }
    }

    @Test fun endIsExclusive() {
        assertEquals(EventFocus(FocusTiming.ENDED, 0, false),
            eventFocus(live.copy(end = now), emptyList(), now, utc, 25))
    }

    @Test fun oneWholeMinuteIsEnoughButAnyShorterBoundaryRemovesTheOffer() {
        val short = EventFocus(FocusTiming.TOO_SHORT, 0, false)
        val lastMinute = live.copy(end = now + MINUTE)
        assertEquals(short, eventFocus(lastMinute, emptyList(), now + 1, utc, 25))
        val soon = live.copy(start = now + MINUTE - 1)
        assertEquals(short, eventFocus(soon, emptyList(), now, utc, 25))
        assertEquals(short, eventFocus(live, listOf(soon), now, utc, 25))
        assertEquals(EventFocus(FocusTiming.DURING, 1, false), eventFocus(lastMinute, emptyList(), now, utc, 25))
    }

    @Test fun onlyTheSameCalendarIdEventIdAndOccurrenceStartAreExcluded() {
        val refreshed = live.copy(title = "Renamed", end = live.end + MINUTE)
        assertEquals(EventFocus(FocusTiming.DURING, 25, false), eventFocus(live, listOf(refreshed), now, utc, 25))
        for (other in listOf(live.copy(calendarId = 8), live.copy(id = 2), live.copy(start = now))) {
            assertEquals(EventFocus(FocusTiming.DURING, 25, true), eventFocus(live, listOf(other), now, utc, 25))
        }
    }

    @Test fun refreshedCommitmentsChangeTheEarliestCapAndWarnWithoutBlockingAnIntentionalStart() {
        val later = live.copy(id = 2, start = now + 18 * MINUTE)
        val earlier = live.copy(start = now + 7 * MINUTE - 1)
        val ongoing = live.copy(id = 3, end = now + 2 * MINUTE)
        assertEquals(EventFocus(FocusTiming.DURING, 18, false, later.start), eventFocus(live, listOf(later), now, utc, 25))
        assertEquals(EventFocus(FocusTiming.DURING, 6, true, earlier.start),
            eventFocus(live, listOf(later, ongoing, earlier, live), now, utc, 25))
    }

    @Test fun earlierBusyStartReplacesSelectedEndWithinTheSameMinuteEvenWhileBusy() {
        val selected = live.copy(end = now + 19 * MINUTE + 50_000)
        val ongoing = live.copy(id = 2, end = now + 5 * MINUTE)
        val next = live.copy(id = 3, start = selected.end - 20_000)
        val original = eventFocus(selected, listOf(ongoing), now, utc, 25)
        val capped = eventFocus(selected, listOf(next, ongoing), now, utc, 25)
        assertEquals(EventFocus(FocusTiming.DURING, 19, true), original)
        assertEquals(original.copy(limitingBusyStart = next.start), capped)
        assertNotEquals(original, capped)
    }

    @Test fun movingTheLimitingBusyStartBySecondsChangesTheOfferBeforeADistantEvent() {
        val start = now + 5 * 24 * HOUR
        val selected = live.copy(start = start, end = start + HOUR)
        val next = live.copy(id = 2, start = now + 19 * MINUTE + 10_000)
        val moved = next.copy(start = next.start + 25_000)
        val original = eventFocus(selected, listOf(next), now, utc, 25)
        val refreshed = eventFocus(selected, listOf(moved), now, utc, 25)
        assertEquals(EventFocus(FocusTiming.BEFORE, 19, false, next.start), original)
        assertEquals(original.copy(limitingBusyStart = moved.start), refreshed)
        assertNotEquals(original, refreshed)
        assertEquals(original, eventFocus(selected, listOf(next), now + 1_000, utc, 25))
    }

    @Test fun tiedLaterOrIneligibleRowsLeaveTheSelectedStartAsTheLimit() {
        val selected = live.copy(start = now + 19 * MINUTE + 30_000)
        val tied = live.copy(id = 2, start = selected.start)
        val earlier = live.copy(id = 3, start = selected.start - 10_000)
        val rows = listOf(
            tied, tied.copy(id = 4, start = tied.start + 1),
            earlier.copy(end = earlier.start), earlier.copy(id = 5, busy = false),
            earlier.copy(id = 6, declined = true), allDay("2026-12-23", "2026-12-24"),
        )
        assertEquals(eventFocus(selected, emptyList(), now, utc, 25), eventFocus(selected, rows, now, utc, 25))
    }

    @Test fun onlyTheEarliestBusyTimeMattersAcrossReorderedOrReplacedRows() {
        val next = live.copy(id = 2, start = now + 19 * MINUTE + 10_000)
        val later = next.copy(id = 3, start = next.start + 15_000)
        val replacement = next.copy(calendarId = 8, id = 4, title = "Another event")
        val original = eventFocus(live, listOf(next, later), now, utc, 25)
        assertEquals(EventFocus(FocusTiming.DURING, 19, false, next.start), original)
        assertEquals(original, eventFocus(live, listOf(later.copy(start = later.start + 1), replacement), now, utc, 25))
    }

    @Test fun noBusyLimitIsAttachedToAFullPresetOrAnUnusableWindow() {
        val preset = eventFocus(live, emptyList(), now, utc, 25)
        val atLimit = live.copy(id = 2, start = now + 25 * MINUTE)
        assertEquals(preset, eventFocus(live, listOf(atLimit), now, utc, 25))
        assertEquals(preset, eventFocus(live, listOf(atLimit.copy(start = atLimit.start + 1)), now, utc, 25))
        val tooSoon = atLimit.copy(start = now + MINUTE - 1)
        assertEquals(EventFocus(FocusTiming.TOO_SHORT, 0, false), eventFocus(live, listOf(tooSoon), now, utc, 25))
    }

    @Test fun competingStartIsPreservedEvenWhenThePresetDeadlineWouldOverflow() {
        val at = Long.MAX_VALUE - 20 * MINUTE
        val selected = live.copy(start = at, end = Long.MAX_VALUE)
        val next = selected.copy(id = 2, start = at + 19 * MINUTE + 1)
        assertEquals(EventFocus(FocusTiming.DURING, 19, false, next.start),
            eventFocus(selected, listOf(next), at, utc, 25))
    }

    @Test fun endedFreeDeclinedAndAllDayRowsNeitherWarnNorShortenFocus() {
        val next = live.copy(id = 3, start = now + MINUTE)
        val events = listOf(
            live.copy(id = 4, end = now), live.copy(id = 5, busy = false), live.copy(id = 6, declined = true),
            next.copy(busy = false), next.copy(id = 7, declined = true),
            allDay("2026-12-22", "2026-12-23"), allDay("2026-12-23", "2026-12-24"),
        )
        assertEquals(EventFocus(FocusTiming.DURING, 25, false), eventFocus(live, events, now, utc, 25))
    }

    @Test fun futureAllDayDatesBeginAtLocalMidnightOnBothSidesOfUtc() {
        val selected = allDay("2026-12-23", "2026-12-24")
        for ((zone, midnight) in listOf(
            "America/Los_Angeles" to "2026-12-23T08:00:00Z",
            "Asia/Tehran" to "2026-12-22T20:30:00Z",
        )) {
            val start = millis(midnight)
            assertEquals(zone, EventFocus(FocusTiming.BEFORE, 9, false),
                eventFocus(selected, emptyList(), start - 9 * MINUTE, ZoneId.of(zone), 25))
            assertEquals(zone, EventFocus(FocusTiming.ALL_DAY, 25, false),
                eventFocus(selected, emptyList(), start, ZoneId.of(zone), 25))
        }
    }

    @Test fun multiDaySelectionContinuesAcrossMidnightButStillRespectsTimedCommitments() {
        val selected = allDay("2026-12-22", "2026-12-24")
        assertEquals(EventFocus(FocusTiming.ALL_DAY, 25, false), eventFocus(selected, emptyList(), now, utc, 25))
        val meeting = live.copy(start = now + 6 * MINUTE)
        assertEquals(EventFocus(FocusTiming.ALL_DAY, 6, false, meeting.start),
            eventFocus(selected, listOf(meeting), now, utc, 25))
    }

    @Test fun allDayExclusiveEndTracksTheLocalMidnightAfterBothDstChanges() {
        for ((selected, midnight) in listOf(
            allDay("2026-03-08", "2026-03-09") to "2026-03-09T04:00:00Z",
            allDay("2026-11-01", "2026-11-02") to "2026-11-02T05:00:00Z",
        )) {
            val end = millis(midnight)
            assertEquals(midnight, EventFocus(FocusTiming.ALL_DAY, 4, false),
                eventFocus(selected, emptyList(), end - 5 * MINUTE + 1, eastern, 25))
            assertEquals(midnight, EventFocus(FocusTiming.ENDED, 0, false),
                eventFocus(selected, emptyList(), end, eastern, 25))
        }
    }

    @Test fun timedFocusCountsRealMinutesAcrossTheRepeatedHour() {
        val start = millis("2026-11-01T05:55:00Z") // 01:55 EDT
        val selected = live.copy(start = start, end = millis("2026-11-01T06:05:00Z")) // 01:05 EST
        assertEquals(EventFocus(FocusTiming.DURING, 10, false), eventFocus(selected, emptyList(), start, eastern, 25))
    }
}
