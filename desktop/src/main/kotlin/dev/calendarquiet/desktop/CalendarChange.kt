package dev.calendarquiet.desktop

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class EditKind(val verb: String) {
    SAVE("Save"), CREATE("Create"), MOVE("Move"), START("Change start"), END("Change end"), COPY("Copy")
}

internal data class CalendarConflicts(val timed: Int, val allDay: Int) {
    val any get() = timed > 0 || allDay > 0
}

internal data class CalendarChange(
    val kind: EditKind,
    val originals: List<Appointment>,
    val items: List<Appointment>,
) {
    val replaced get() = if (kind == EditKind.COPY) emptyList() else originals

    fun conflicts(events: List<Appointment>): CalendarConflicts {
        var timed = 0
        var allDay = 0
        for (other in events) {
            if (!other.busy || other.declined || other in replaced) continue
            if (items.none { it.start < other.end && it.end > other.start }) continue
            if (other.allDay) allDay++ else timed++
        }
        return CalendarConflicts(timed, allDay)
    }
}

internal fun repeatedHourOffset(millis: Long): String? {
    val value = local(millis)
    if (value.zone.rules.getValidOffsets(value.toLocalDateTime()).size < 2) return null
    return if (value.offset.totalSeconds == 0) "UTC" else "UTC" + value.offset.id
}

internal fun calendarTime(millis: Long) = time(millis) + (repeatedHourOffset(millis)?.let { " $it" } ?: "")

internal fun Appointment.period(): String {
    val from = local(start)
    val until = local(if (allDay) end - 1 else end)
    val date = DateTimeFormatter.ofPattern("EEE d MMM")
    val same = from.toLocalDate() == until.toLocalDate()
    if (allDay) return from.format(date) + (if (same) "" else " – " + until.format(date)) + " · All day"
    return from.format(date) + "  " + calendarTime(start) + " – " +
        (if (same) "" else until.format(date) + "  ") + calendarTime(end)
}

// A wall-clock grid has no separate rows for the two occurrences of a repeated hour.
// Reject nonexistent times and preserve the original offset when it is still valid.
internal fun LocalDateTime.gridTime(prior: Long? = null, zone: ZoneId = ZoneId.systemDefault()): Long? {
    val offsets = zone.rules.getValidOffsets(this)
    val offset = prior?.let { zone.rules.getOffset(java.time.Instant.ofEpochMilli(it)) }
    val chosen = offsets.firstOrNull { it == offset } ?: offsets.firstOrNull() ?: return null
    return toInstant(chosen).toEpochMilli()
}

// Keep the grabbed event first. Moving a group by one elapsed delta preserves the gaps.
internal fun shiftBlocks(
    originals: List<Appointment>, kind: EditKind, minutes: Long, destination: String? = null,
): CalendarChange? {
    val first = originals.firstOrNull() ?: return null
    val copying = kind == EditKind.COPY
    val resizing = kind == EditKind.START || kind == EditKind.END
    if (minutes == 0L || kind == EditKind.CREATE || kind == EditKind.SAVE || (copying && destination == null)) return null
    if (!copying && originals.any { !it.editable || it.allDay }) return null
    if (minutes % 1440L != 0L && originals.any { it.allDay }) return null
    if (originals.size > 1 && (resizing || originals.any { it.calendar != LOCAL } ||
            (copying && destination != LOCAL))) return null
    fun prepare(old: Appointment) = if (copying) old.duplicate(requireNotNull(destination)) else old
    val anchor = prepare(first)
    val adjusted = anchor.adjust((minutes % 1440).toInt(), minutes / 1440,
        resize = kind == EditKind.END, resizeStart = kind == EditKind.START)
    if (adjusted == anchor) return null
    val delta = adjusted.start - anchor.start
    val items = listOf(adjusted) + originals.drop(1).map { old ->
        prepare(old).copy(start = old.start + delta, end = old.end + delta)
    }
    return CalendarChange(kind, originals, items)
}

internal val copyKey get() = if (mac) "Option" else "Alt"

// An empty destination requires an explicit choice in the editor.
internal fun List<CalendarSource>.copyTarget(event: Appointment): String =
    singleOrNull { it.id == event.calendar && it.writable }?.id ?: ""
