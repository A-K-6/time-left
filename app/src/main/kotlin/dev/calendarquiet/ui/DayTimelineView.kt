package dev.calendarquiet.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.CalendarSource
import dev.calendarquiet.core.DayEventPlacement
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.dayTimeline
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

private val Density.minuteHeight get() = 1.75f * fontScale.coerceIn(1f, 1.8f)

/** A saved pixel offset points at a different hour after a display or font-size change. */
@Composable
internal fun rememberDayScroll(): ScrollState {
    val px = with(LocalDensity.current) { minuteHeight * density }
    return rememberSaveable(saver = Saver<ScrollState, Float>(
        save = { it.value / px }, restore = { ScrollState((it * px).roundToInt()) }
    )) { ScrollState(0) }
}

private data class Tile(val block: DayEventPlacement, val group: List<CalendarEvent> = emptyList())

// Once a cluster is too narrow, expanding each lane's touch target would select its neighbors.
private fun tiles(blocks: List<DayEventPlacement>, available: Dp, minimum: Dp): List<Tile> = buildList {
    var i = 0
    while (i < blocks.size) {
        val first = blocks[i++]
        if (first.columnCount == 1 || available + 3.dp >= (minimum + 3.dp) * first.columnCount) {
            add(Tile(first))
            continue
        }
        var end = first.visualEndMinute
        val group = mutableListOf(first.event)
        while (i < blocks.size && blocks[i].startMinute < end) {
            val next = blocks[i++]
            group += next.event
            end = maxOf(end, next.visualEndMinute)
        }
        add(Tile(first.copy(column = 0, columnCount = 1, visualEndMinute = end), group))
    }
}

@Composable
internal fun DayTimelineView(events: List<CalendarEvent>, date: LocalDate, zone: ZoneId, now: Long,
    dataReady: Boolean, scroll: ScrollState, positioned: Boolean, anchorAt: Long?, onPositioned: () -> Unit,
    copying: Boolean, preview: CopySpan?, modifier: Modifier = Modifier,
    calendars: List<CalendarSource>, selected: CalendarEvent?, onAdd: (Long) -> Unit, onEvent: (CalendarEvent) -> Unit) {
    val density = LocalDensity.current
    val clock = LocalCalendarTime.current
    val scale = density.fontScale.coerceIn(1f, 1.8f)
    val minuteHeight = density.minuteHeight
    // Hit geometry is separate from the occurrence times shown and sent to editors.
    val timeline = remember(events, date, zone, minuteHeight) { dayTimeline(events, date, zone, 50f / minuteHeight) }
    val allDay = remember(events) { events.filter { it.allDay } }
    val sources = remember(calendars) { calendars.associateBy { it.id } }
    var group by remember(events, date) { mutableStateOf(emptyList<CalendarEvent>()) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val addEvent by rememberUpdatedState(onAdd)
    val colors = MaterialTheme.colorScheme
    // Keep the minute at the reading position, including after a manual scroll. The
    // space above it can shrink to zero when a phone rotates below a tall all-day row.
    var leadMinutes by rememberSaveable { mutableStateOf<Float?>(null) }
    LaunchedEffect(date, dataReady, zone, positioned, anchorAt, copying, preview, scroll.viewportSize) {
        if (!dataReady || scroll.viewportSize == 0) return@LaunchedEffect
        withFrameNanos { }
        val px = minuteHeight * density.density
        val before = minOf(scroll.viewportSize / 3, (60 * px).roundToInt(),
            with(density) { (scroll.viewportSize - 60.dp.roundToPx()).coerceAtLeast(-12.dp.roundToPx()) })
        if (copying || !positioned) {
            val anchor = if (copying) preview?.start ?: now else anchorAt ?: now
            val minute = if (anchor in timeline.start until timeline.end) (anchor - timeline.start).toFloat() / MINUTE
                else timeline.events.firstOrNull()?.startMinute ?: 8 * 60f
            val y = (minute * px).roundToInt()
            val visible = y in scroll.value..(scroll.value + scroll.viewportSize - with(density) { 56.dp.roundToPx() })
            if (!copying || !visible) scroll.scrollTo((y - before).coerceAtLeast(0))
            if (!copying) onPositioned()
        } else if (scroll.value > 0) {
            val previous = leadMinutes?.let { (it * px).roundToInt() } ?: before
            if (previous != before) scroll.scrollTo((scroll.value + previous - before).coerceAtLeast(0))
        }
        if (!copying) leadMinutes = before / px
    }
    Column(modifier) {
        if (preview?.allDay == true) {
            Text("Copy · ${clock.calendarPeriod(preview.start, preview.end, true, zone, date)}",
                Modifier.fillMaxWidth().background(colors.primaryContainer).padding(12.dp),
                style = MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
        }
        if (allDay.isNotEmpty() && !copying) {
            AllDayRow(allDay, sources, selected, zone, onEvent) { group = allDay }
        }
        if (!copying && dataReady && events.isEmpty()) Text("Tap a time to add an event.",
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            BoxWithConstraints(Modifier.fillMaxWidth().height((timeline.minutes * minuteHeight + 54f).dp)) {
                val gutter = 64.dp * scale
                val areaWidth = (maxWidth - gutter - 8.dp).coerceAtLeast(1.dp)
                val alongside = remember(timeline, preview) {
                    if (preview == null || preview.allDay) false else {
                        val begin = (preview.start - timeline.start).toFloat() / MINUTE
                        val end = maxOf((preview.end - timeline.start).toFloat() / MINUTE, begin + 50f / minuteHeight)
                        timeline.events.any { it.visualEndMinute > begin && it.startMinute < end }
                    }
                }
                val lane = if (alongside) ((areaWidth - 4.dp) / 2).coerceAtLeast(1.dp) else areaWidth
                val tiles = remember(timeline, lane, scale) {
                    tiles(timeline.events, lane, 80.dp * scale.coerceAtMost(1.35f))
                }
                val ticks = remember(timeline.start, timeline.end, clock, zone) {
                    (0..((timeline.end - timeline.start) / HOUR).toInt()).map {
                        val at = timeline.start + it * HOUR
                        at to clock.calendarClock(at, zone, gutter = true)
                    }
                }
                val showingNow = now in timeline.start until timeline.end
                val slotInput = Modifier.pointerInput(timeline, dataReady, gutter, rtl, minuteHeight, copying) {
                    if (dataReady) detectTapGestures { point ->
                        val x = if (rtl) size.width - point.x else point.x
                        if (x >= gutter.toPx() && x < size.width - 8.dp.toPx()) {
                            val minute = (point.y.toDp().value - 12f) / minuteHeight
                            timeline.draftStart(minute)?.let(addEvent)
                        }
                    }
                }
                Canvas(Modifier.matchParentSize().then(if (copying) Modifier else slotInput)) {
                    val left = if (rtl) 8.dp.toPx() else gutter.toPx()
                    val right = if (rtl) size.width - gutter.toPx() else size.width - 8.dp.toPx()
                    ticks.forEach { (at, _) ->
                        val y = (12f + (at - timeline.start).toFloat() / MINUTE * minuteHeight).dp.toPx()
                        drawLine(colors.outlineVariant, Offset(left, y), Offset(right, y), 1.dp.toPx())
                        val half = y + (30 * minuteHeight).dp.toPx()
                        drawLine(colors.surfaceVariant, Offset(left, half), Offset(right, half), 1.dp.toPx())
                    }
                    if (showingNow) {
                        val y = (12f + (now - timeline.start).toFloat() / MINUTE * minuteHeight).dp.toPx()
                        drawLine(colors.error, Offset(left, y), Offset(right, y), 2.dp.toPx())
                        drawCircle(colors.error, 3.dp.toPx(), Offset(if (rtl) right else left, y))
                    }
                }
                val tickStyle = MaterialTheme.typography.labelSmall
                val tickAlign = if (rtl) TextAlign.Left else TextAlign.Right
                for ((at, label) in ticks) {
                    if (showingNow && kotlin.math.abs(at - now) < 18 * MINUTE) continue
                    val y = (12f + (at - timeline.start).toFloat() / MINUTE * minuteHeight).dp
                    val position = remember(scroll, y, gutter) { Modifier.gutterLabel(scroll, y).width(gutter - 6.dp) }
                    Text(label, position, textAlign = tickAlign, style = tickStyle, color = colors.onSurfaceVariant)
                }
                if (showingNow) {
                    val y = 12f + (now - timeline.start).toFloat() / MINUTE * minuteHeight
                    Text(clock.calendarClock(now, zone, gutter = true),
                        Modifier.gutterLabel(scroll, y.dp).width(gutter - 6.dp), textAlign = tickAlign,
                        color = colors.error, style = tickStyle,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                }
                VisibleCards(tiles, sources, date, zone, scroll, gutter, lane, selected, !copying) { tile ->
                    if (tile.group.isEmpty()) onEvent(tile.block.event) else group = tile.group
                }
                if (copying && preview?.allDay != true) {
                    if (preview != null) {
                        val top = (12f + (preview.start - timeline.start).toFloat() / MINUTE * minuteHeight).dp
                        val duration = (minOf(preview.end, timeline.end) - preview.start).toFloat() / MINUTE
                        val period = clock.calendarPeriod(preview.start, preview.end, false, zone, date)
                        CopyPreview(period, lane, (duration * minuteHeight).dp.coerceAtLeast(48.dp),
                            Modifier.offset(x = gutter + areaWidth - lane, y = top))
                    }
                    // This overlay also lets a tap place a draft on top of a busy occurrence.
                    Box(Modifier.matchParentSize().then(slotInput))
                }
            }
        }
    }
    if (group.isNotEmpty()) SettingsPanel("${group.size} events", { group = emptyList() }, "Close") {
        LazyColumn(contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(group, key = ::calendarRowKey) { _, event ->
                CalendarRow(event, sources[event.calendarId], date) { group = emptyList(); onEvent(event) }
            }
        }
    }
}

// Scrolling changes card membership only at the two one-hour overscan edges.
// Starts are ordered. Ends can arrive out of order when a long event spans several short ones.
@Composable
private fun VisibleCards(tiles: List<Tile>, sources: Map<Long, CalendarSource>, date: LocalDate, zone: ZoneId,
    scroll: ScrollState, gutter: Dp, lane: Dp, selected: CalendarEvent?, enabled: Boolean, onClick: (Tile) -> Unit) {
    if (tiles.isEmpty()) return
    val px = with(LocalDensity.current) { minuteHeight * density }
    val firstEnd = remember(tiles, scroll, px) {
        val ends = FloatArray(tiles.size) { tiles[it].block.visualEndMinute }.apply { sort() }
        derivedStateOf {
            val index = ends.binarySearch(scroll.value / px - 60)
            ends.getOrNull(if (index >= 0) index else index.inv()) ?: Float.POSITIVE_INFINITY
        }
    }.value
    val lastStart = remember(tiles, scroll, px) {
        val starts = FloatArray(tiles.size) { tiles[it].block.startMinute }
        derivedStateOf {
            val index = starts.binarySearch((scroll.value + scroll.viewportSize) / px + 60)
            starts.getOrNull(if (index >= 0) index else index.inv() - 1) ?: Float.NEGATIVE_INFINITY
        }
    }.value
    val measurer = rememberTextMeasurer()
    for (tile in tiles) {
        val block = tile.block
        if (block.startMinute > lastStart) break
        if (block.visualEndMinute < firstEnd) continue
        val event = block.event
        key(event.calendarId, event.id, event.start, block.column) {
            val active = if (tile.group.isEmpty()) selected == event else selected in tile.group
            TimelineCard(tile, sources[event.calendarId], date, zone, scroll, gutter, lane, measurer, active, enabled, onClick)
        }
    }
}

// While a tick is visible, keep its whole label inside the viewport. Only placement changes on scroll.
private fun Modifier.gutterLabel(scroll: ScrollState, tick: Dp) = layout { measurable, constraints ->
    val label = measurable.measure(constraints)
    val y = tick.roundToPx()
    layout(label.width, label.height) {
        val top = scroll.value
        val bottom = top + scroll.viewportSize
        if (y in top until bottom && label.height <= scroll.viewportSize) {
            label.placeRelative(0, (y - label.height / 2).coerceIn(top, bottom - label.height))
        }
    }
}

@Composable
private fun CopyPreview(period: String, width: Dp, height: Dp, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val title = MaterialTheme.typography.labelLarge
    val time = MaterialTheme.typography.labelSmall
    val label = "Copy · $period"
    val measurer = rememberTextMeasurer()
    val line = measurer.measure(label, title, softWrap = false).size
    val clock = measurer.measure(period, time, softWrap = false).size
    val available = with(LocalDensity.current) { (width - 20.dp).roundToPx() }
    val stacked = with(LocalDensity.current) { line.height + clock.height <= (height - 12.dp).roundToPx() }
    Surface(modifier.size(width, height).semantics { contentDescription = "Copy preview, $period" },
        shape = MaterialTheme.shapes.small, color = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
        border = BorderStroke(2.dp, colors.primary)) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            if (line.width <= available) Text(label, style = title, softWrap = false)
            else {
                Text("Copy", style = title, maxLines = 1)
                if (stacked && clock.width <= available) Text(period, style = time, softWrap = false)
            }
        }
    }
}

@Composable
private fun TimelineCard(tile: Tile, source: CalendarSource?, date: LocalDate, zone: ZoneId, scroll: ScrollState,
    gutter: Dp, lane: Dp, measurer: TextMeasurer, active: Boolean, enabled: Boolean, onClick: (Tile) -> Unit) {
    val density = LocalDensity.current
    val block = tile.block
    val width = (lane - 3.dp * (block.columnCount - 1)) / block.columnCount
    val height = ((block.visualEndMinute - block.startMinute) * density.minuteHeight - 1).dp
    val top = (12f + block.startMinute * density.minuteHeight).dp
    val modifier = Modifier.offset(x = gutter + (width + 3.dp) * block.column, y = top).size(width, height)
    val colors = MaterialTheme.colorScheme
    val event = block.event
    val grouped = tile.group.isNotEmpty()
    val accent = if (grouped) colors.primary else event.displayColor?.let { Color(it or 0xFF000000.toInt()) } ?: colors.primary
    val background = lerp(colors.surface, accent, if (isSystemInDarkTheme()) .26f else .14f)
    val title = if (grouped) "${tile.group.size} events" else event.displayTitle
    val format = LocalCalendarTime.current
    val period = remember(tile, zone, date, format) {
        format.calendarPeriod(event.start, tile.group.maxOfOrNull { it.end } ?: event.end, false, zone, date)
    }
    val titleStyle = MaterialTheme.typography.labelLarge
    val timeStyle = MaterialTheme.typography.labelSmall
    val room = with(density) { (width - 20.dp).roundToPx() }
    val viewWidth = if (grouped && enabled)
        measurer.measure("View", titleStyle).size.width + with(density) { 14.dp.roundToPx() } else 0
    val showView = viewWidth > 0 && measurer.measure(title, titleStyle).size.width + viewWidth <= room
    val available = if (showView) room - viewWidth else room
    val clock = remember(measurer, period, timeStyle) {
        measurer.measure(period, timeStyle, softWrap = false, maxLines = 1).size
    }
    val heading = remember(measurer, title, titleStyle, available) {
        measurer.measure(title, titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = available.coerceAtLeast(1))).size
    }
    val titleLine = with(density) { heading.height.toDp() }
    val timeLine = with(density) { clock.height.toDp() }
    // The automatic scroll leaves up to a third of the screen and the top inset before the event.
    val labelRoom = minOf(height, with(density) { (scroll.viewportSize * 2 / 3).toDp() - 12.dp })
    val showTime = clock.width <= available && labelRoom >= titleLine + timeLine + 8.dp
    val titleLines = if (labelRoom >= titleLine * 2 + (if (showTime) timeLine else 0.dp) + 8.dp) 2 else 1
    val labelHeight = titleLine * titleLines + (if (showTime) timeLine else 0.dp) + 8.dp
    val maxOffset = with(density) { (height - labelHeight).coerceAtLeast(0.dp).roundToPx() }
    val topPx = with(density) { top.roundToPx() }
    val semantics = if (grouped) modifier else modifier.semantics(mergeDescendants = true) {
        contentDescription = listOfNotNull(title, source?.displayName(), period,
            "declined".takeIf { event.declined }).joinToString(", ")
    }
    Surface(onClick = { onClick(tile) }, enabled = enabled, color = background, contentColor = colors.onSurface, modifier = semantics,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
        border = if (active) BorderStroke(2.dp, colors.primary) else null) {
        Row(if (grouped) Modifier else Modifier.clearAndSetSemantics {}) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
            val label = Modifier.offset { IntOffset(0, (scroll.value - topPx).coerceIn(0, maxOffset)) }
            Column(label.weight(1f).padding(horizontal = 8.dp, vertical = 4.dp)) {
                if (grouped) Text(title, style = titleStyle, maxLines = titleLines, overflow = TextOverflow.Ellipsis)
                else CalendarTitle(title, style = titleStyle, maxLines = titleLines, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (event.declined) TextDecoration.LineThrough else null)
                if (showTime) Text(period, style = timeStyle, maxLines = 1)
            }
            if (showView) Text("View", label.padding(top = 4.dp, end = 14.dp),
                style = titleStyle, color = colors.primary)
        }
    }
}
