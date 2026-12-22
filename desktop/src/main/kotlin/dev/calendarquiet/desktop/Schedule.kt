package dev.calendarquiet.desktop

import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.EventReminders
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.PriorityQueue
import java.util.UUID

internal data class Appointment(
    val calendar: String,
    val title: String,
    val start: Long,
    val end: Long,
    val id: String = UUID.randomUUID().toString(),
    val allDay: Boolean = false,
    val busy: Boolean = true,
    val etag: String? = null,
    val editable: Boolean = true,
    val recurring: Boolean = false,
    val guests: Boolean = false,
    @Transient val declined: Boolean = false,
) {
    init { require(end > start) }

    val deletable get() = editable && !calendar.startsWith(SYSTEM)

    fun reminderKey() = EventReminders.key(calendar, id, start)

    fun forTimer(index: Int): CalendarEvent {
        // Desktop adapters use local midnights. The shared calendar encodes civil dates in UTC.
        fun boundary(value: Long) = if (allDay) local(value).toLocalDate().midnight(ZoneOffset.UTC) else value
        return CalendarEvent(index.toLong(), calendar.hashCode().toLong(), title, "",
            boundary(start), boundary(end), allDay = allDay, declined = declined, busy = busy)
    }
}

// Older read-only helpers and incomplete .ics exports may omit UID. The occurrence
// key already includes calendar and start, so distinguish simultaneous entries too.
internal fun missingEventId(title: String, end: Long) = "missing:" + EventReminders.key("", title, end)

internal fun LocalDate.midnight(zone: ZoneId = ZoneId.systemDefault()) = atStartOfDay(zone).toInstant().toEpochMilli()

internal data class Block(val event: Appointment, val from: Int, val to: Int, val lane: Int = 0, val lanes: Int = 1)

// Clip to visible civil days before assigning lanes. Each connected group shares its peak lane count.
internal fun layoutDays(events: List<Appointment>, first: LocalDate, count: Int,
                        zone: ZoneId = ZoneId.systemDefault()): List<List<Block>> {
    return splitDays(events, first, count, zone).map(::inLanes)
}

internal fun splitDays(events: List<Appointment>, first: LocalDate, count: Int,
                       zone: ZoneId = ZoneId.systemDefault()): List<List<Block>> {
    val edges = LongArray(count + 1) { first.plusDays(it.toLong()).midnight(zone) }
    fun minute(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalTime().toSecondOfDay() / 60
    return List(count) { day ->
        val start = edges[day]
        val end = edges[day + 1]
        events.mapNotNull { event ->
            if (event.allDay || event.start >= end || event.end <= start) return@mapNotNull null
            val from = if (event.start <= start) 0 else minute(event.start)
            val to = if (event.end >= end) 1440 else minute(event.end)
            Block(event, from, maxOf(to, from + 1))
        }.sortedWith(compareBy<Block> { it.from }.thenByDescending { it.to })
    }
}

internal fun inLanes(blocks: List<Block>): List<Block> {
    val result = mutableListOf<Block>()
    val active = PriorityQueue(compareBy<Block> { it.to })
    val available = PriorityQueue<Int>()
    var group = 0
    var width = 0
    fun finish() {
        for (i in group until result.size) result[i] = result[i].copy(lanes = width)
        group = result.size
        width = 0
        available.clear()
    }
    for (block in blocks) {
        while (active.isNotEmpty() && active.peek().to <= block.from) available.add(active.remove().lane)
        if (active.isEmpty()) finish()
        val placed = block.copy(lane = available.poll() ?: width++)
        result.add(placed)
        active.add(placed)
    }
    finish()
    return result
}

internal const val LOCAL = "time-left:local"
internal const val FILE = "time-left:file"

internal data class CalendarSource(
    val id: String,
    val name: String,
    val color: Int,
    val writable: Boolean,
    val selected: Boolean = true,
    val primary: Boolean = false,
)

internal data class DateRange(val first: LocalDate, val end: LocalDate) {
    val startMillis = first.midnight()
    val endMillis = end.midnight()
    fun contains(other: DateRange) = first <= other.first && end >= other.end
}

// A copy is a fresh personal event. Never carry the source's guests or remote edit credentials.
internal fun Appointment.duplicate(destination: String = LOCAL) = Appointment(destination, title, start, end, allDay = allDay)

internal fun Appointment.adjust(minutes: Int = 0, days: Long = 0, resize: Boolean = false,
                                resizeStart: Boolean = false): Appointment {
    if (!editable || (allDay && minutes != 0)) return this
    fun shift(value: Long) = local(value).toLocalDateTime().plusDays(days)
        .plusMinutes(minutes.toLong()).gridTime(value)
    val from = if (resize) start else shift(start) ?: return this
    val until = when {
        resizeStart -> end
        resize || allDay -> shift(end) ?: return this
        else -> from + (end - start)
    }
    if (until <= from) return this
    return copy(start = from, end = until)
}
