package dev.calendarquiet.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.dayTimeline
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun DayTimelineView(events: List<CalendarEvent>, date: LocalDate, zone: ZoneId, now: Long,
    dataReady: Boolean, scrollRequest: Int, reminderAt: Long?, onPositioned: () -> Unit, modifier: Modifier = Modifier,
    onAdd: (Long) -> Unit, onEvent: (CalendarEvent) -> Unit) {
    val timeline = remember(events, date, zone) { dayTimeline(events, date, zone) }
    val allDay = events.filter { it.allDay }
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val minuteHeight = 1.75f * density.fontScale.coerceIn(1f, 1.8f)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val addEvent by rememberUpdatedState(onAdd)
    var positioned by key(date.toEpochDay(), zone.id, scrollRequest) {
        rememberSaveable { mutableStateOf(false) }
    }
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val clock = remember(java.util.Locale.getDefault()) {
        DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
    }

    LaunchedEffect(date, dataReady, zone, scrollRequest) {
        if (dataReady && !positioned) {
            withFrameNanos { }
            // Opening an advance reminder scrolls to the meeting, leaving the live time marker alone.
            val anchor = reminderAt?.takeIf { it in timeline.start until timeline.end } ?: now
            val minute = if (anchor in timeline.start until timeline.end) (anchor - timeline.start).toFloat() / MINUTE
                else timeline.events.firstOrNull()?.startMinute ?: 8 * 60f
            val y = with(density) { (minute * minuteHeight).dp.roundToPx() }
            val before = minOf(scroll.viewportSize / 3, with(density) { (60 * minuteHeight).dp.roundToPx() })
            scroll.scrollTo((y - before).coerceAtLeast(0))
            positioned = true
            onPositioned()
        }
    }
    Column(modifier) {
        if (allDay.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text("All day", Modifier.width(58.dp).padding(top = 8.dp), style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(allDay, key = { "${it.calendarId}:${it.id}:${it.start}" }) { event ->
                        SuggestionChip(onClick = { onEvent(event) }, label = {
                            Text(event.title.ifBlank { "Untitled event" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 220.dp))
                        })
                    }
                }
            }
        }
        if (dataReady && events.isEmpty()) Text("Tap a time to add an event.",
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            BoxWithConstraints(Modifier.fillMaxWidth().height((timeline.minutes * minuteHeight + 48f).dp)) {
                val gutter = 64.dp * density.fontScale.coerceIn(1f, 1.8f)
                val areaWidth = (maxWidth - gutter - 8.dp).coerceAtLeast(1.dp)
                val ticks = (0..((timeline.end - timeline.start) / HOUR).toInt()).map { timeline.start + it * HOUR }
                Canvas(Modifier.matchParentSize().pointerInput(timeline, dataReady, gutter, rtl, minuteHeight) {
                    if (dataReady) detectTapGestures { point ->
                        val x = if (rtl) size.width - point.x else point.x
                        if (x >= gutter.toPx() && x < size.width - 8.dp.toPx()) {
                            val minute = (point.y.toDp().value - 12f) / minuteHeight
                            timeline.draftStart(minute)?.let(addEvent)
                        }
                    }
                }) {
                    val left = if (rtl) 8.dp.toPx() else gutter.toPx()
                    val right = if (rtl) size.width - gutter.toPx() else size.width - 8.dp.toPx()
                    ticks.forEach { at ->
                        val y = (12f + (at - timeline.start).toFloat() / MINUTE * minuteHeight).dp.toPx()
                        drawLine(colors.outlineVariant, Offset(left, y), Offset(right, y), 1.dp.toPx())
                        val half = y + (30 * minuteHeight).dp.toPx()
                        drawLine(colors.surfaceVariant, Offset(left, half), Offset(right, half), 1.dp.toPx())
                    }
                }
                val showingNow = now in timeline.start until timeline.end
                ticks.forEach { at ->
                    if (showingNow && kotlin.math.abs(at - now) < 14 * MINUTE) return@forEach
                    Text(Instant.ofEpochMilli(at).atZone(zone).format(clock),
                        Modifier.offset(y = (4f + (at - timeline.start).toFloat() / MINUTE * minuteHeight).dp)
                            .width(gutter - 6.dp), textAlign = TextAlign.End,
                        style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                if (showingNow) {
                    val y = 4f + (now - timeline.start).toFloat() / MINUTE * minuteHeight
                    Text(Instant.ofEpochMilli(now).atZone(zone).format(clock),
                        Modifier.offset(y = y.dp).width(gutter - 6.dp), textAlign = TextAlign.End,
                        color = colors.error, style = MaterialTheme.typography.labelSmall,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
                }
                // Draw the line beneath opaque events. The dot and a short tick stay in the gutter.
                Canvas(Modifier.matchParentSize()) {
                    if (showingNow) {
                        val left = if (rtl) 8.dp.toPx() else gutter.toPx()
                        val right = if (rtl) size.width - gutter.toPx() else size.width - 8.dp.toPx()
                        val y = (12f + (now - timeline.start).toFloat() / MINUTE * minuteHeight).dp.toPx()
                        drawLine(colors.error, Offset(left, y), Offset(right, y), 2.dp.toPx())
                    }
                }
                timeline.events.forEach { block ->
                    val event = block.event
                    val width = ((areaWidth - 3.dp * (block.columnCount - 1)) / block.columnCount).coerceAtLeast(1.dp)
                    val height = ((block.visualEndMinute - block.startMinute) * minuteHeight).dp
                    val blockTop = with(density) { (12f + block.startMinute * minuteHeight).dp.roundToPx() }
                    val titleLine = with(density) { MaterialTheme.typography.labelLarge.lineHeight.toDp() }
                    val timeLine = with(density) { MaterialTheme.typography.labelSmall.lineHeight.toDp() }
                    val titleLines = if (height >= titleLine * 2 + timeLine + 8.dp) 2 else 1
                    val showTime = height >= titleLine + timeLine + 8.dp
                    val labelHeight = titleLine * titleLines + (if (showTime) timeLine else 0.dp) + 8.dp
                    val maxLabelOffset = with(density) { (height - labelHeight).coerceAtLeast(0.dp).roundToPx() }
                    val accent = event.displayColor?.let { Color(it or 0xFF000000.toInt()) } ?: colors.primary
                    val background = lerp(colors.surface, accent, if (dark) .26f else .14f)
                    val startText = Instant.ofEpochMilli(event.start).atZone(zone).format(clock)
                    val endText = Instant.ofEpochMilli(event.end).atZone(zone).format(clock)
                    val description = "${event.title.ifBlank { "Untitled event" }}, $startText to $endText" +
                        if (event.declined) ", declined" else ""
                    Surface(onClick = { onEvent(event) }, color = background, contentColor = colors.onSurface,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                        modifier = Modifier.offset(x = gutter + (width + 3.dp) * block.column,
                            y = (12f + block.startMinute * minuteHeight).dp).width(width).height(height - 1.dp)
                            .semantics(mergeDescendants = true) { contentDescription = description }) {
                        Row(Modifier.clearAndSetSemantics {}) {
                            Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
                            Column(Modifier.offset {
                                IntOffset(0, (scroll.value - blockTop).coerceIn(0, maxLabelOffset))
                            }.padding(horizontal = 8.dp, vertical = 4.dp)) {
                                Text(event.title.ifBlank { "Untitled event" }, style = MaterialTheme.typography.labelLarge,
                                    maxLines = titleLines, overflow = TextOverflow.Ellipsis,
                                    textDecoration = if (event.declined) TextDecoration.LineThrough else null)
                                if (showTime) Text("$startText – $endText", style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if (showingNow) Canvas(Modifier.matchParentSize()) {
                    val x = if (rtl) size.width - gutter.toPx() else gutter.toPx()
                    val y = (12f + (now - timeline.start).toFloat() / MINUTE * minuteHeight).dp.toPx()
                    val edge = Offset(x, y)
                    drawLine(colors.error, edge, edge + Offset((if (rtl) -8.dp else 8.dp).toPx(), 0f), 2.dp.toPx())
                    drawCircle(colors.error, 3.dp.toPx(), edge)
                }
            }
        }
    }
}
