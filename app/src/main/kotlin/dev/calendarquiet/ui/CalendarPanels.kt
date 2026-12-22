package dev.calendarquiet.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.calendarquiet.R
import dev.calendarquiet.core.*
import dev.calendarquiet.data.Occurrence
import dev.calendarquiet.quietApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.*
import java.time.format.DateTimeFormatter

@Composable
internal fun PlannedSlotMessage(slot: PlannedSlot, modifier: Modifier, onView: () -> Unit, onDismiss: () -> Unit) {
    val date = slot.date.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
    val time = if (slot.allDay) "" else " · ${LocalCalendarTime.current.calendarClock(slot.start, slot.zone)}"
    BoxWithConstraints(modifier.widthIn(max = 560.dp).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Snackbar(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            actionOnNewLine = maxWidth < 320.dp * LocalDensity.current.fontScale,
            action = {
                TextButton(onClick = onView, colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.inversePrimary)) {
                    Text(if (slot.allDay) "View day" else "View time")
                }
            },
            dismissAction = {
                IconButton(onClick = onDismiss) {
                    Icon(painterResource(R.drawable.ic_plus_outline), "Dismiss planned slot", Modifier.size(28.dp).rotate(45f))
                }
            }) {
            Text("Planned for $date$time")
        }
    }
}

@Composable
internal fun EventHeading(event: CalendarEvent, source: CalendarSource?, zone: ZoneId, collapsible: Boolean = false) {
    var expanded by remember(event) { mutableStateOf(false) }
    var overflow by remember(event) { mutableStateOf(false) }
    Column {
        Text(event.displayTitle, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            maxLines = if (collapsible && !expanded) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
            onTextLayout = if (collapsible && !expanded) { layout ->
                overflow = layout.isLineEllipsized(layout.lineCount - 1)
            } else null)
        if (overflow) TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text(if (expanded) "Collapse title" else "Show full title")
        }
    }
    Text(LocalCalendarTime.current.calendarPeriod(event.start, event.end, event.allDay, zone),
        style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading))
    if (source != null) {
        val label = listOf(source.displayName(), source.sourceLabel, source.account).filter { it.isNotBlank() }.distinct()
        Text(label.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun EventDetails(original: Occurrence, state: TimerState, available: List<CalendarEvent>?,
    current: Boolean, editable: Boolean, loading: Boolean, pending: Boolean, error: String?, wide: Boolean,
    onClose: () -> Unit, onCopy: () -> Unit, onEdit: () -> Unit, onStart: (EventFocus) -> Unit,
    onCountdown: () -> Unit, onViewTimer: () -> Unit, onRefresh: () -> Unit, rules: @Composable () -> Unit) {
    val event = original.event
    val enabled = current && !pending
    val active = state.active
    val now = if (active == null && current) detailClock().value else null
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (wide) TextButton(onClick = onClose, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Icon(painterResource(R.drawable.ic_earlier_outline), null, Modifier.size(20.dp))
            Text("Agenda")
        }
        EventHeading(event, original.source, original.zone, collapsible = true)
        if (current && !editable) Text("Read-only", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!event.busy) Text("Marked free", style = MaterialTheme.typography.labelMedium)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!current && !loading) Text("This event changed or is unavailable. Reopen it from the calendar.",
            color = MaterialTheme.colorScheme.error)
        if (error != null) ActionError(error, onRefresh)
        if (active != null) {
            ActiveTimerSummary(active, state.mirrored, onViewTimer)
        } else if (now != null) {
            FocusAction(original, available, state.focusMinutes, now, enabled, onStart)
        }
        PanelButtons(Arrangement.spacedBy(8.dp)) { secondary ->
            FilledTonalButton(onClick = onCopy, enabled = enabled, modifier = secondary.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) { Text("Copy to…") }
            if (editable) OutlinedButton(onClick = onEdit, enabled = enabled, modifier = secondary.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                Icon(painterResource(R.drawable.ic_edit_outline), null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Move or edit")
            }
        }
        if (now != null && !event.declined && !event.allDay && now in event.start until event.end) {
            TextButton(onClick = onCountdown, enabled = enabled) {
                Text("Count down to ${LocalCalendarTime.current.calendarClock(event.end, original.zone)}")
            }
        }
        HorizontalDivider()
        rules()
        if (!wide) TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End)) { Text("Close") }
    }
}

@Composable
private fun PanelButtons(arrangement: Arrangement.Horizontal, content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < 252.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = if (stack) Arrangement.Center else arrangement,
            itemVerticalAlignment = Alignment.CenterVertically, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            content(if (stack) Modifier.fillMaxWidth() else Modifier)
        }
    }
}

@Composable
private fun detailClock(): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(System.currentTimeMillis(), lifecycle) {
        lifecycle.withVisibleUi {
            while (true) { value = System.currentTimeMillis(); delay(1_000) }
        }
    }
}

@Composable
private fun ActiveTimerSummary(timer: Countdown, mirrored: Boolean, onView: () -> Unit) {
    val timers = LocalContext.current.quietApp.timers
    val scope = rememberCoroutineScope()
    var refreshFailed by remember(timer) { mutableStateOf(false) }
    val left by rememberRemaining(timer, timers.bootCount(), LocalLifecycleOwner.current.lifecycle, visible = true) {
        scope.launch {
            try { withContext(Dispatchers.IO) { timers.refresh() } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { refreshFailed = true }
        }
    }
    val kind = when (timer.kind) {
        TimerKind.FOCUS -> "Focus"
        TimerKind.LONG_BREAK -> "Long break"
        TimerKind.BREAK -> "Short break"
        TimerKind.EVENT -> "Calendar countdown"
        TimerKind.FREE_TIME -> "Free time"
    }
    val phase = listOfNotNull(kind, "paused".takeIf { timer.isPaused }, "synced".takeIf { mirrored })
    Text("${phase.joinToString(" · ")} · ${formatCountdown(left)}", style = MaterialTheme.typography.titleMedium)
    if (refreshFailed) Text("Couldn’t update the timer. Open Timer to retry.", color = MaterialTheme.colorScheme.error)
    Button(onClick = onView, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("View timer") }
}

@Composable
private fun FocusAction(original: Occurrence, available: List<CalendarEvent>?, preset: Int, now: Long,
    enabled: Boolean, onStart: (EventFocus) -> Unit) {
    if (available == null) {
        Text("Check calendar availability before starting focus.", style = MaterialTheme.typography.bodySmall)
        return
    }
    val offer = eventFocus(original.event, available, now, original.zone, preset)
    if (offer.minutes == 0) {
        Text(when (offer.timing) {
            FocusTiming.DECLINED -> "Focus is unavailable for a declined event."
            FocusTiming.ENDED -> "This event has ended."
            else -> "Less than one minute is available for focus."
        }, style = MaterialTheme.typography.bodyMedium)
        return
    }
    if (offer.busyNow) Text("Another busy event is in progress. Focus will overlap it.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    Button(onClick = { onStart(offer) }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Icon(painterResource(R.drawable.ic_start), null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Start focus · ${offer.minutes} min", style = MaterialTheme.typography.titleMedium,
            maxLines = 1, autoSize = TextAutoSize.StepBased(12.sp, 16.sp))
    }
    val whenText = if (offer.timing == FocusTiming.BEFORE) "Before this event" else "Starts now"
    val clock = LocalCalendarTime.current
    val end = clock.calendarClock(now + offer.minutes * MINUTE, original.zone)
    val limit = offer.limitingBusyStart?.let { "\nNext busy time at ${clock.calendarClock(it, original.zone)}" }.orEmpty()
    Text("$whenText · Ends $end$limit", style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading),
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ActionError(message: String, onRefresh: () -> Unit) {
    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    TextButton(onClick = onRefresh) { Text("Refresh calendar") }
}

@Composable
internal fun CopyPanel(original: Occurrence, target: CopyTarget, span: CopySpan?, conflicts: CopyConflicts?,
    enabled: Boolean, error: String?, grid: Boolean, modifier: Modifier, onChange: (CopyTarget) -> Unit,
    onCancel: () -> Unit, onReview: () -> Unit, onRefresh: () -> Unit) {
    val context = LocalContext.current
    val zone = original.zone
    val date = target.date
    val time = target.time
    val offsets = target.offsets(zone)
    val dayFormat = DateTimeFormatter.ofPattern("EEE, MMM d")
    val timeFormat = LocalCalendarTime.current
    val colors = MaterialTheme.colorScheme
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = if (grid) 12.dp else 6.dp),
        verticalArrangement = Arrangement.spacedBy(if (grid) 8.dp else 4.dp)) {
        Text("Copy ${original.event.displayTitle}", style = MaterialTheme.typography.titleMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                DatePickerDialog(context, { _, year, month, day ->
                    onChange(target.copy(date = LocalDate.of(year, month + 1, day), offset = null))
                }, date.year, date.monthValue - 1, date.dayOfMonth).show()
            }, modifier = Modifier.semantics { contentDescription = "Change copy date" },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                Icon(painterResource(R.drawable.ic_calendar_outline), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(date.format(dayFormat))
            }
            if (time != null) OutlinedButton(onClick = {
                TimePickerDialog(context, { _, hour, minute ->
                    onChange(target.copy(time = LocalTime.of(hour, minute), offset = null))
                }, time.hour, time.minute, DateFormat.is24HourFormat(context)).show()
            }, modifier = Modifier.semantics { contentDescription = "Change copy start time" },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                Icon(painterResource(R.drawable.ic_clock_outline), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(time.format(timeFormat))
            }
            if (span != null) {
                val end = Instant.ofEpochMilli(span.end).atZone(zone).toLocalDate()
                val summary = when {
                    span.allDay -> timeFormat.calendarPeriod(span.start, span.end, true, zone, date)
                    end != date -> "Ends ${end.format(dayFormat)} · ${timeFormat.calendarClock(span.end, zone)}"
                    else -> "Ends ${timeFormat.calendarClock(span.end, zone)}"
                }
                Text(summary, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (offsets.isEmpty()) Text("This time doesn’t exist on this date. Choose another start.",
            color = colors.error, style = MaterialTheme.typography.bodyMedium)
        if (offsets.size > 1) {
            Text("This hour occurs twice. Choose a start.", style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                offsets.forEachIndexed { index, offset ->
                    FilterChip(selected = target.offset == offset, onClick = { onChange(target.copy(offset = offset)) },
                        label = { Text("${if (index == 0) "First" else "Second"} · ${offset.gmtLabel}") })
                }
            }
        }
        if (conflicts != null && conflicts.timed > 0) {
            Text(if (conflicts.timed == 1) "Overlaps 1 busy event" else "Overlaps ${conflicts.timed} busy events",
                style = MaterialTheme.typography.labelLarge, color = colors.error)
        }
        if (conflicts != null && conflicts.allDay > 0) {
            Text(if (conflicts.allDay == 1) "1 busy all-day event" else "${conflicts.allDay} busy all-day events",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        val hint = if (grid && time != null) "Tap a time on the grid. " else ""
        Text("${hint}Choose a calendar at review. Guests aren’t copied.",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (error != null) ActionError(error, onRefresh)
        PanelButtons(Arrangement.SpaceBetween) { review ->
            TextButton(onClick = onCancel) { Text("Cancel") }
            Button(onClick = onReview, enabled = enabled && span != null, modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Review in calendar", review, textAlign = TextAlign.Center)
            }
        }
    }
}
