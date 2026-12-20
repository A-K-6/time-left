package dev.calendarquiet.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.calendarquiet.core.*
import dev.calendarquiet.timer.finishLabel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun List<CalendarEvent>.agendaAt(now: Long, selected: Set<Long>?) =
    TimerSuggestions.from(filter { it.start < now + 7 * 24 * HOUR }, now, selected)

// Instances are already ordered by start. The tablet only needs the next few rows.
internal fun List<CalendarEvent>.laterToday(next: CalendarEvent, midnight: Long, selected: Set<Long>?) =
    asSequence().takeWhile { it.start < midnight }.filter {
        it.start >= next.start && it != next && it.end > it.start && it.busy && !it.declined && !it.allDay &&
            (selected == null || it.calendarId in selected)
    }.take(3).toList()

internal fun LazyListScope.agenda(
    suggestions: TimerSuggestions, now: Long, date: LocalDate, calendars: List<CalendarSource>,
    events: List<CalendarEvent>, selected: Set<Long>?, access: Boolean, loading: Boolean, error: String?,
    canStart: Boolean, wide: Boolean,
    onConnect: () -> Unit, onCalendar: () -> Unit, onRefresh: () -> Unit, onChoose: () -> Unit,
    onFocus: (Int) -> Unit, onEvent: (CalendarEvent) -> Unit, onFree: (Long) -> Unit,
) {
    val ready = !loading && error == null
    val showHeader = wide || !access || suggestions.next == null
    if (showHeader || !ready) item("agenda") {
        if (showHeader) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text("Agenda", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (access) TextButton(onClick = onCalendar) { Text("Open calendar") }
        }
        if (!access) {
            Text("Connect a calendar for focus suggestions between events.", style = MaterialTheme.typography.bodyMedium)
            FilledTonalButton(onClick = onConnect) { Text("Connect calendars") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
    if (!access) return

    val next = suggestions.next
    if (next != null) item("next") {
        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val source = calendars.firstOrNull { it.id == next.calendarId }?.name
                Text(listOfNotNull("Next", dayTime(next.start, date), source?.takeIf { it.isNotBlank() }).joinToString(" · "),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                Text(next.title.ifBlank { "Untitled event" }, style = MaterialTheme.typography.titleMedium)
                val until = suggestions.freeUntil
                if (until != null && ready && canStart) {
                    val fit = suggestions.focusFit(now)
                    val gap = (until - now) / MINUTE
                    if (fit != null) {
                        Text("$gap min free · Leaves ${gap - fit} min to prepare. This session only.",
                            style = MaterialTheme.typography.bodyMedium)
                        FilledTonalButton(onClick = { onFocus(fit) },
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surface),
                            shape = MaterialTheme.shapes.small) { Text("Focus for $fit minutes") }
                    } else if (gap < 60) {
                        Text(if (gap == 0L) "Starts in under a minute" else "$gap min free", style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(onClick = { onFree(until) }) { Text("Count down free time") }
                }
            }
        }
    }

    items(suggestions.current, key = { "event-${it.calendarId}-${it.id}-${it.start}" }) { event ->
        Surface(shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Now · ${(event.end - now + MINUTE - 1) / MINUTE} min left · ends ${dayTime(event.end, date)}",
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(event.title.ifBlank { "Current event" }, style = MaterialTheme.typography.titleMedium)
                calendars.firstOrNull { it.id == event.calendarId }?.let {
                    Text(it.description, style = MaterialTheme.typography.bodySmall)
                }
                if (canStart) OutlinedButton(onClick = { onEvent(event) }, enabled = ready) { Text("Count down this event") }
            }
        }
    }
    if (wide && ready && next != null) {
        val later = events.laterToday(next, date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), selected)
        if (later.isNotEmpty()) item("later") {
            Text("Later today", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            for (event in later) {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(finishLabel(event.start), Modifier.widthIn(min = 80.dp),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val accent = event.displayColor?.let { androidx.compose.ui.graphics.Color(it) } ?: MaterialTheme.colorScheme.primary
                    Spacer(Modifier.size(4.dp, 32.dp).background(accent, MaterialTheme.shapes.small))
                    Column(Modifier.weight(1f)) {
                        Text(event.title.ifBlank { "Untitled event" }, style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        calendars.firstOrNull { it.id == event.calendarId }?.let {
                            Text(it.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    if (ready && suggestions.current.isEmpty() && next == null) item {
        Text(if (selected?.isEmpty() == true) "Choose a calendar to see upcoming events."
            else "No busy events in the next 7 days.", style = MaterialTheme.typography.bodyMedium)
    }
    item {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (!showHeader) TextButton(onClick = onCalendar) { Text("Open calendar") }
            TextButton(onClick = onChoose) {
                Text(if (selected == null) "All visible calendars · Change" else "${selected.size} calendars selected · Change")
            }
            TextButton(onClick = onRefresh, enabled = !loading) { Text("Refresh") }
        }
    }
}

internal fun dayTime(at: Long, today: LocalDate): String {
    val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    return if (day == today) finishLabel(at)
    else "${day.format(DateTimeFormatter.ofPattern("EEE, MMM d"))} · ${finishLabel(at)}"
}
