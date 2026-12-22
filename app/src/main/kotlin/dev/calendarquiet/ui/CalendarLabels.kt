package dev.calendarquiet.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.CalendarSource
import dev.calendarquiet.core.calendarTitleText
import java.text.Bidi
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal val CalendarEvent.displayTitle get() = title.ifBlank { "Untitled event" }

// Directional isolates belong to the drawn text only. Accessibility keeps the original title.
@Composable
internal fun CalendarTitle(title: String, modifier: Modifier = Modifier, style: TextStyle,
    maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Clip,
    textDecoration: TextDecoration? = null, onTextLayout: ((TextLayoutResult) -> Unit)? = null) {
    val display = remember(title) { calendarTitleText(title) }
    val label = if (display == title) modifier else modifier.semantics { text = AnnotatedString(title) }
    Text(display, label, style = style, maxLines = maxLines, overflow = overflow,
        textDecoration = textDecoration, onTextLayout = onTextLayout)
}

// Mirror the controls but let each calendar label choose its own reading direction.
// Numeric clock ranges need a left-to-right fallback when there is no strong character.
@Composable
internal fun calendarTypography(): Typography {
    val type = MaterialTheme.typography
    return remember(type) {
        fun TextStyle.byContent() = copy(textDirection = TextDirection.ContentOrLtr)
        with(type) {
            copy(titleLarge = titleLarge.byContent(), titleMedium = titleMedium.byContent(),
                bodyLarge = bodyLarge.byContent(), bodyMedium = bodyMedium.byContent(), bodySmall = bodySmall.byContent(),
                labelLarge = labelLarge.byContent(), labelMedium = labelMedium.byContent(), labelSmall = labelSmall.byContent())
        }
    }
}

// A provider may supply conflicting versions of the same occurrence. They need distinct
// layout keys so the list can still render and the occurrence check can reject the action.
internal fun calendarRowKey(index: Int, event: CalendarEvent) =
    "${event.calendarId}:${event.id}:${event.start}:$index"

internal fun CalendarSource.displayName() = name.ifBlank { account.ifBlank { "Untitled calendar" } }

internal val ZoneOffset.gmtLabel get() = if (this == ZoneOffset.UTC) "GMT+00:00" else "GMT$this"

internal val LocalCalendarTime = compositionLocalOf { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }

internal fun DateTimeFormatter.calendarClock(at: Long, zone: ZoneId, gutter: Boolean = false): String =
    calendarClock(Instant.ofEpochMilli(at).atZone(zone), gutter)

private fun DateTimeFormatter.calendarClock(instant: ZonedDateTime, gutter: Boolean = false): String {
    val time = instant.format(this)
    val offsets = instant.zone.rules.getValidOffsets(instant.toLocalDateTime())
    if (offsets.size < 2) return time
    if (gutter) return if (instant.offset == offsets.first()) "$time\nFirst" else "$time\nSecond"
    return "$time ${instant.offset.gmtLabel}"
}

// A date or calendar name can set the paragraph direction on either side of the
// clocks. Keep the start and end together as one left-to-right run (LRI … PDI).
private fun String.clocksBeside(label: String?): String =
    if (label == null || Bidi(label, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight()) this
    else "\u2066$this\u2069"

internal fun DateTimeFormatter.calendarPeriod(start: Long, end: Long, allDay: Boolean, zone: ZoneId, day: LocalDate? = null): String {
    val local = if (allDay) ZoneOffset.UTC else zone
    val startAt = Instant.ofEpochMilli(start).atZone(local)
    val endAt = Instant.ofEpochMilli(if (allDay) end - 1 else end).atZone(local)
    val from = startAt.toLocalDate()
    val to = endAt.toLocalDate()
    if (from == day && to == day) return if (allDay) "All day" else "${calendarClock(startAt)} – ${calendarClock(endAt)}"
    val date = DateTimeFormatter.ofPattern(if (from.year != to.year) "MMM d, yyyy" else "EEE, MMM d", locale)
    val label = from.format(date)
    if (allDay) return if (from == to) "All day · $label" else "All day · $label – ${to.format(date)}"
    val first = calendarClock(startAt)
    val last = calendarClock(endAt)
    if (from != to) return "$label, $first – ${to.format(date)}, $last"
    // A wrapped heading should keep each clock and its day period on the same line.
    val range = "${first.replace(' ', '\u00a0')} – ${last.replace(' ', '\u00a0')}"
    return "$label · ${range.clocksBeside(label)}"
}

@Composable
internal fun CalendarRow(event: CalendarEvent, source: CalendarSource?, date: LocalDate, onSelect: () -> Unit) {
    Surface(onClick = onSelect, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp)) {
            val time = LocalCalendarTime.current.calendarPeriod(event.start, event.end, event.allDay, ZoneId.systemDefault(), date)
            val calendar = source?.displayName()
            val label = if (event.allDay) time else time.clocksBeside(calendar)
            Text(listOfNotNull(label, calendar).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            CalendarTitle(event.displayTitle, style = MaterialTheme.typography.bodyMedium)
            if (event.declined) Text("Declined", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun AllDayRow(events: List<CalendarEvent>, sources: Map<Long, CalendarSource>, selected: CalendarEvent?,
    zone: ZoneId, onEvent: (CalendarEvent) -> Unit, onOverflow: () -> Unit) {
    val clock = LocalCalendarTime.current
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val gap = 8.dp
    val ordered = remember(events, selected) {
        if (selected == null || selected !in events) events else listOf(selected) + (events - selected)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
        Text("All day", style = MaterialTheme.typography.labelMedium)
        BoxWithConstraints(Modifier.weight(1f)) {
            // Reserve overflow before each non-final chip. Stop measuring at the first one
            // that won't fit, even on calendars containing hundreds of all-day events.
            val widths = remember(ordered, maxWidth, style, measurer, density) {
                fun width(label: String) = with(density) {
                    // The two padding edges round independently at fractional densities.
                    (measurer.measure(label, style, softWrap = false, maxLines = 1).size.width + 1).toDp()
                }
                val more = (width("+${ordered.size}") + 16.dp).coerceAtLeast(64.dp)
                var left = maxWidth
                buildList {
                    for ((index, event) in ordered.withIndex()) {
                        val room = if (index == ordered.lastIndex) left else left - gap - more
                        val chip = (width(calendarTitleText(event.displayTitle)) + 24.dp).coerceIn(64.dp, 208.dp)
                        if (isNotEmpty() && chip > room) break
                        add(chip.coerceAtMost(room).coerceAtLeast(48.dp))
                        left -= chip + gap
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                widths.forEachIndexed { index, width ->
                    val event = ordered[index]
                    val source = sources[event.calendarId]?.displayName()
                    val time = clock.calendarPeriod(event.start, event.end, true, zone)
                    OutlinedButton(onClick = { onEvent(event) }, modifier = Modifier.width(width)
                        .semantics { contentDescription = listOfNotNull(source, time).joinToString(", ") },
                        border = if (selected == event) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                            else ButtonDefaults.outlinedButtonBorder(),
                        contentPadding = PaddingValues(horizontal = 12.dp)) {
                        CalendarTitle(event.displayTitle, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (widths.size < events.size) TextButton(onClick = onOverflow, modifier = Modifier.semantics {
                    contentDescription = "Show all ${events.size} all-day events"
                }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("+${events.size - widths.size}", style = style) }
            }
        }
    }
}
