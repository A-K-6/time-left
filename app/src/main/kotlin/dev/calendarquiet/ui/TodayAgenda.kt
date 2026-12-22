package dev.calendarquiet.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.painterResource
import dev.calendarquiet.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.calendarquiet.core.*
import dev.calendarquiet.data.isUniqueIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal fun List<CalendarEvent>.agendaAt(now: Long, selected: Set<Long>?) =
    TimerSuggestions.from(filter { it.start < now + 7 * 24 * HOUR }, now, selected)

@Composable
private fun AgendaHeading(event: CalendarEvent, whenText: String, ready: Boolean, editable: Boolean,
    edit: (CalendarEvent) -> Unit) {
    val title = event.title.ifBlank { "Untitled event" }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val accent = event.displayColor?.let { androidx.compose.ui.graphics.Color(it or 0xFF000000.toInt()) }
            ?: MaterialTheme.colorScheme.primary
        Spacer(Modifier.size(4.dp, 40.dp).background(accent, MaterialTheme.shapes.small))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(whenText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (ready && !editable) Text("Read-only", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (editable) IconButton(onClick = { edit(event) }, enabled = ready) {
            Icon(painterResource(R.drawable.ic_edit_outline), "Move or edit $title in calendar app", Modifier.size(20.dp))
        }
    }
}

internal fun LazyListScope.agenda(
    suggestions: TimerSuggestions, now: Long, date: LocalDate, calendars: List<CalendarSource>,
    events: List<CalendarEvent>, selected: Set<Long>?, access: Boolean, loading: Boolean, error: String?,
    canStart: Boolean, wide: Boolean, editableIds: Set<Long>, suggestFocus: Boolean,
    onConnect: () -> Unit, onCalendar: () -> Unit, onNewEvent: () -> Unit, onRefresh: () -> Unit, onChoose: () -> Unit,
    onEdit: (CalendarEvent) -> Unit, onFocus: (Int) -> Unit, onEvent: (CalendarEvent) -> Unit, onFree: (Long) -> Unit,
) {
    val ready = !loading && error == null
    val showHeader = wide || !access || suggestions.next == null
    if (showHeader || !ready) item("agenda") {
        if (showHeader) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text("Agenda", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Row {
                TextButton(onClick = onNewEvent) { Text("+ Event") }
                if (access) TextButton(onClick = onCalendar) { Text("Open calendar") }
            }
        }
        if (!access) {
            Surface(shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.ic_calendar_outline), null, tint = MaterialTheme.colorScheme.primary)
                    Text("Connect a calendar for focus suggestions between events.", style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(onClick = onConnect) { Text("Connect calendars") }
                }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
    }
    if (!access) return

    itemsIndexed(suggestions.current, key = ::calendarRowKey) { _, event ->
        val actionable = ready && remember(events, event) { event.isUniqueIn(events) }
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AgendaHeading(event, "Now · ${(event.end - now + MINUTE - 1) / MINUTE} min left · ends ${dayTime(event.end, date)}",
                    actionable, event.calendarId in editableIds, onEdit)
                calendars.firstOrNull { it.id == event.calendarId }?.let {
                    Text(it.description, style = MaterialTheme.typography.bodySmall)
                }
                if (canStart) OutlinedButton(onClick = { onEvent(event) }, enabled = actionable) { Text("Count down this event") }
            }
        }
    }
    val next = suggestions.next
    if (next != null) item("next") {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val source = calendars.firstOrNull { it.id == next.calendarId }?.name
                val whenText = listOfNotNull("Next", dayTime(next.start, date), source?.takeIf { it.isNotBlank() }).joinToString(" · ")
                val actionable = ready && remember(events, next) { next.isUniqueIn(events) }
                AgendaHeading(next, whenText, actionable, next.calendarId in editableIds, onEdit)
                val until = suggestions.freeUntil
                if (until != null && actionable && canStart) {
                    val fit = suggestions.focusFit(now).takeIf { suggestFocus }
                    val gap = (until - now) / MINUTE
                    if (fit != null) {
                        FilledTonalButton(onClick = { onFocus(fit) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                                itemVerticalAlignment = Alignment.CenterVertically) {
                                Text("Focus for $fit minutes", style = MaterialTheme.typography.labelLarge)
                                Text("Leaves ${gap - fit} min to prepare", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    } else if (gap < 60) {
                        Text(if (gap == 0L) "Starts in under a minute" else "$gap min free", style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(onClick = { onFree(until) }, modifier = Modifier.fillMaxWidth()) { Text("Count down free time") }
                }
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
            if (!showHeader) {
                TextButton(onClick = onNewEvent) { Text("+ Event") }
                TextButton(onClick = onCalendar) { Text("Open calendar") }
            }
            TextButton(onClick = onChoose) {
                Text(if (selected == null) "All visible calendars · Change" else "${calendarSelectionLabel(selected.size)} · Change")
            }
            TextButton(onClick = onRefresh, enabled = !loading) { Text("Refresh") }
        }
    }
}

private fun finishLabel(at: Long): String = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

internal fun dayTime(at: Long, today: LocalDate): String {
    val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    return if (day == today) finishLabel(at)
    else "${day.format(DateTimeFormatter.ofPattern("EEE, MMM d"))} · ${finishLabel(at)}"
}
