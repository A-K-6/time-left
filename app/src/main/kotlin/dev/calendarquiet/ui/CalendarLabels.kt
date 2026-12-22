package dev.calendarquiet.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.CalendarSource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal val CalendarEvent.displayTitle get() = title.ifBlank { "Untitled event" }

// A provider may supply conflicting versions of the same occurrence. They need distinct
// layout keys so the list can still render and the occurrence check can reject the action.
internal fun calendarRowKey(index: Int, event: CalendarEvent) =
    "${event.calendarId}:${event.id}:${event.start}:$index"

internal fun CalendarSource.displayName() = name.ifBlank { account.ifBlank { "Untitled calendar" } }

internal val ZoneOffset.gmtLabel get() = if (this == ZoneOffset.UTC) "GMT+00:00" else "GMT$this"

internal fun calendarClock(at: Long, zone: ZoneId, gutter: Boolean = false): String {
    val instant = Instant.ofEpochMilli(at).atZone(zone)
    val time = instant.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    val offsets = zone.rules.getValidOffsets(instant.toLocalDateTime())
    if (offsets.size < 2) return time
    if (gutter) return if (instant.offset == offsets.first()) "$time\nFirst" else "$time\nSecond"
    return "$time ${instant.offset.gmtLabel}"
}

internal fun calendarPeriod(start: Long, end: Long, allDay: Boolean, zone: ZoneId, day: LocalDate? = null): String {
    val local = if (allDay) ZoneOffset.UTC else zone
    val from = Instant.ofEpochMilli(start).atZone(local).toLocalDate()
    val to = Instant.ofEpochMilli(if (allDay) end - 1 else end).atZone(local).toLocalDate()
    val date = DateTimeFormatter.ofPattern(if (from.year != to.year) "MMM d, yyyy" else "EEE, MMM d")
    if (allDay) return when {
        from != to -> "All day · ${from.format(date)} – ${to.format(date)}"
        from != day -> "All day · ${from.format(date)}"
        else -> "All day"
    }
    val first = calendarClock(start, zone)
    val last = calendarClock(end, zone)
    return when {
        from != to -> "${from.format(date)}, $first – ${to.format(date)}, $last"
        from != day -> "${from.format(date)} · $first – $last"
        else -> "$first – $last"
    }
}

@Composable
internal fun CalendarRow(event: CalendarEvent, source: CalendarSource?, date: LocalDate, onSelect: () -> Unit) {
    Surface(onClick = onSelect, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp)) {
            val time = calendarPeriod(event.start, event.end, event.allDay, ZoneId.systemDefault(), date)
            Text(listOfNotNull(time, source?.displayName()).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(event.displayTitle, style = MaterialTheme.typography.bodyMedium)
            if (event.declined) Text("Declined", style = MaterialTheme.typography.bodySmall)
        }
    }
}
