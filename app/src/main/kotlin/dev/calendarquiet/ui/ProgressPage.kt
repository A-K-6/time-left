package dev.calendarquiet.ui

import android.content.Context
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.calendarquiet.core.FocusProgress
import dev.calendarquiet.quietApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProgressPage(context: Context, revision: Int, modifier: Modifier, onOpenTimer: () -> Unit) {
    val timers = context.quietApp.timers
    val state by timers.state.collectAsState()
    val lifecycle = context.uiLifecycle()
    var today by remember { mutableStateOf(LocalDate.now()) }
    // A null selection follows Today, even if Android restores the screen after midnight.
    var selectedIso by rememberSaveable { mutableStateOf<String?>(null) }
    fun selectDay(day: LocalDate) { selectedIso = day.takeUnless { it == today }?.toString() }
    LaunchedEffect(revision) {
        lifecycle.withVisibleUi {
            while (true) {
                val now = LocalDate.now()
                today = now
                val midnight = today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                delay((midnight - System.currentTimeMillis()).coerceAtLeast(1000))
            }
        }
    }
    val progress = remember(state.progress, state.focusFinishedAt, today) {
        state.progress ?: FocusProgress.importHistory(state.focusFinishedAt, System.currentTimeMillis(), ZoneId.systemDefault())
    }
    val summary = remember(progress, today) { progress.summary(today) }
    val selected = selectedIso?.let(LocalDate::parse)?.coerceIn(today.minusDays(364), today) ?: today
    var goalDialog by remember { mutableStateOf(false) }
    var rulesDialog by remember { mutableStateOf(false) }
    var dateDialog by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val formatter = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    fun chooseDay() { dateDialog = true }
    val milestones = remember(summary) { listOf(
        ProgressMilestone("First light", "Complete your first focus", summary.totalFocuses, 1),
        ProgressMilestone("Finding a rhythm", "Complete 10 focuses", summary.totalFocuses, 10),
        ProgressMilestone("Three in a row", "Focus on 3 consecutive days", summary.bestStreak.toLong(), 3),
        ProgressMilestone("A week of focus", "Focus on 7 consecutive days", summary.bestStreak.toLong(), 7),
        ProgressMilestone("Making room", "Complete 50 focuses", summary.totalFocuses, 50),
        ProgressMilestone("One hundred moments", "Complete 100 focuses", summary.totalFocuses, 100)) }
    fun LazyListScope.goal() {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Today’s goal", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { goalDialog = true }) { Text("Edit goal") }
            }
        }
        item {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${summary.todayFocuses} of ${progress.dailyGoal} focus ${if (progress.dailyGoal == 1) "session" else "sessions"}",
                        style = MaterialTheme.typography.headlineSmall)
                    GoalTrack(summary.todayFocuses, progress.dailyGoal)
                    if (summary.todayFocuses >= progress.dailyGoal) Text("Goal reached today", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onOpenTimer, contentPadding = PaddingValues(horizontal = 0.dp)) {
                        Text("Back to timer", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    fun LazyListScope.history() {
        item {
            Surface(shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Focus history", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = ::chooseDay) { Text("Choose day") }
                    }
                    FocusHeatmap(progress, today, selected, ::selectDay, ::chooseDay)
                    HorizontalDivider()
                    val count = progress.days[selected] ?: 0
                    Text(if (selected == today) "Today" else selected.format(formatter),
                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text(if (count == 0 && selected < progress.trackedFrom) "No saved history for this day"
                        else "$count completed focus${if (count == 1) "" else "es"} · ${count * 10L} XP")
                    Text("Tracking since ${progress.trackedFrom.format(formatter)}. Earlier days may be incomplete.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    // Both layouts own the same report. Moving it to another list must not dismiss Manage.
    val reportState = rememberUsageView()
    fun LazyListScope.reports() {
        item("screen-time") {
            DeviceUsage(context, selected, today, revision, reportState, ::chooseDay, ::selectDay)
        }
    }
    fun LazyListScope.rewards() {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Level ${summary.level}", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Text("${summary.xp} XP", fontWeight = FontWeight.Medium)
            }
            LinearProgressIndicator(progress = { summary.levelXp / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                drawStopIndicator = {}, trackColor = MaterialTheme.colorScheme.outlineVariant)
            Text("${100 - summary.levelXp} XP to the next level", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProgressStat("Day streak", summary.currentStreak.toString(), Modifier.weight(1f))
                ProgressStat("Best streak", summary.bestStreak.toString(), Modifier.weight(1f))
                ProgressStat("Focuses", summary.totalFocuses.toString(), Modifier.weight(1f))
            }
            if (summary.currentStreak > 0 && summary.todayFocuses == 0) Text("Complete a focus today to continue your streak.",
                Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Text("Milestones", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text("Earned from the history saved on this device.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(milestones, key = { it.title }) { milestone ->
            val earned = milestone.count >= milestone.target
            Surface(shape = MaterialTheme.shapes.large) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Surface(shape = RoundedCornerShape(12.dp), color = if (earned) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                        Text(if (earned) "✓" else "○", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleLarge)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(milestone.title, style = MaterialTheme.typography.titleMedium)
                        Text(milestone.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (earned) "Earned" else "${milestone.count.coerceAtMost(milestone.target)} / ${milestone.target}",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        item { TextButton(onClick = { rulesDialog = true }) { Text("How progress works") } }
    }
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 740.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val spacing = Arrangement.spacedBy(16.dp)
        val padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
        if (wide) {
            Row(Modifier.widthIn(max = 1180.dp).fillMaxSize()) {
                LazyColumn(Modifier.weight(1.1f), contentPadding = padding, verticalArrangement = spacing) { goal(); history() }
                LazyColumn(Modifier.weight(1f), contentPadding = padding, verticalArrangement = spacing) {
                    reports()
                    rewards()
                }
            }
        } else LazyColumn(Modifier.widthIn(max = 680.dp).fillMaxSize(), contentPadding = padding, verticalArrangement = spacing) {
            goal()
            reports()
            history()
            rewards()
        }
    }
    if (dateDialog) {
        val window = LocalWindowInfo.current.containerSize
        val density = LocalDensity.current
        val compactPicker = with(density) { window.width.toDp() < 360.dp || window.height.toDp() < 600.dp } || density.fontScale > 1.4f
        val pickerColors = DatePickerDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = selected.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli(),
            initialDisplayMode = if (compactPicker) DisplayMode.Input else DisplayMode.Picker,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    val day = java.time.Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneId.of("UTC")).toLocalDate()
                    return day in today.minusDays(364)..today
                }
                override fun isSelectableYear(year: Int): Boolean = year in today.minusDays(364).year..today.year
            })
        DatePickerDialog(onDismissRequest = { dateDialog = false }, colors = pickerColors,
            confirmButton = { TextButton(enabled = picker.selectedDateMillis != null, onClick = {
                picker.selectedDateMillis?.let { selectDay(java.time.Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate()) }
                dateDialog = false
            }) { Text("Use date") } },
            dismissButton = { TextButton(onClick = { dateDialog = false }) { Text("Cancel") } }) {
            DatePicker(state = picker, colors = pickerColors, showModeToggle = !compactPicker,
                modifier = Modifier.verticalScroll(rememberScrollState()))
        }
    }
    if (goalDialog) {
        var goal by remember { mutableIntStateOf(progress.dailyGoal) }
        AlertDialog(onDismissRequest = { if (!saving) goalDialog = false }, containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Daily focus target") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("$goal completed focus${if (goal == 1) "" else "es"} per day", style = MaterialTheme.typography.titleMedium)
                Slider(value = goal.toFloat(), onValueChange = { goal = it.toInt() }, valueRange = 1f..12f, steps = 10, enabled = !saving)
                Text("Your target changes the heatmap shading. Earned XP and streaks stay the same.")
            } }, confirmButton = { TextButton(enabled = !saving, onClick = {
                saving = true
                scope.launch {
                    try { withContext(Dispatchers.IO) { timers.saveDailyGoal(goal) }; goalDialog = false }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Could not save your target." }
                    finally { saving = false }
                }
            }) { Text("Save target") } }, dismissButton = { TextButton(enabled = !saving, onClick = { goalDialog = false }) { Text("Cancel") } })
    }
    if (rulesDialog) AlertDialog(onDismissRequest = { rulesDialog = false }, containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("How progress works") },
        text = { Text("Each completed Focus timer earns 10 XP, whatever its length. Every 100 XP reaches the next level. Breaks, calendar countdowns and stopped sessions don't earn XP.\n\nA streak counts consecutive days with at least one completed focus. You have today to continue yesterday's streak.\n\nDays use the local date at completion. Your history and rewards are kept on this device.", Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { rulesDialog = false }) { Text("Got it") } })
    error?.let { message -> AlertDialog(onDismissRequest = { error = null }, title = { Text("Progress") }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } }) }
}

private data class HeatmapCell(val day: LocalDate, val week: Int, val row: Int, val count: Int, val intensity: Int)

private data class ProgressMilestone(val title: String, val detail: String, val count: Long, val target: Long)

@Composable
private fun ProgressStat(label: String, value: String, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) { }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FocusHeatmap(progress: FocusProgress, today: LocalDate, selected: LocalDate,
    onSelect: (LocalDate) -> Unit, onChooseDate: () -> Unit) {
    val start = remember(today) { today.minusDays(364).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
    val weeks = (ChronoUnit.DAYS.between(start, today) / 7 + 1).toInt()
    val scroll = rememberScrollState()
    var positioned by remember { mutableStateOf(false) }
    LaunchedEffect(scroll.maxValue) { if (!positioned && scroll.maxValue > 0) { scroll.scrollTo(scroll.maxValue); positioned = true } }
    val density = LocalDensity.current
    val pitchDp = maxOf(16f, density.fontScale * 12f).dp
    val topDp = maxOf(22f, density.fontScale * 11f + 8f).dp
    val pitch = with(density) { pitchDp.toPx() }
    val cell = with(density) { (pitchDp - 4.dp).toPx() }
    val top = with(density) { topDp.toPx() }
    val cells = remember(progress, today, start, weeks) { (0 until weeks * 7).map { index ->
        val day = start.plusDays(index.toLong())
        val count = progress.days[day] ?: 0
        HeatmapCell(day, index / 7, index % 7, count,
            if (count == 0) 0 else ((count.toFloat() / progress.dailyGoal * 4).toInt()).coerceIn(1, 4))
    } }
    val months = remember(start, weeks, Locale.getDefault()) { (0 until weeks).mapNotNull { week ->
        val monday = start.plusWeeks(week.toLong())
        if (week == 0 || monday.month != monday.minusWeeks(1).month)
            week to monday.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()) else null
    } }
    val primary = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.surfaceVariant
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val border = MaterialTheme.colorScheme.outlineVariant
    val palette = listOf(empty, primary.copy(alpha = .22f), primary.copy(alpha = .44f), primary.copy(alpha = .7f), primary)
    val paint = remember(density, muted) { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = muted.toArgb(); textSize = with(density) { 11.sp.toPx() } } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (scroll.maxValue > 0) Text("Swipe to explore the past year", style = MaterialTheme.typography.bodySmall, color = muted)
        Row {
            Column(Modifier.width(30.dp).padding(top = topDp)) {
                repeat(7) { row -> Text(if (row in listOf(0, 2, 4)) listOf("M", "T", "W", "T", "F", "S", "S")[row] else "",
                    Modifier.height(pitchDp), fontSize = 11.sp, lineHeight = 11.sp, color = muted) }
            }
            Box(Modifier.weight(1f).horizontalScroll(scroll)) {
                Canvas(Modifier.width(pitchDp * weeks).height(topDp + pitchDp * 7 + 4.dp)
                    .semantics {
                        contentDescription = "Focus heatmap for the past year. Choose day to inspect a date."
                        customActions = listOf(CustomAccessibilityAction("Choose day") { onChooseDate(); true })
                    }.pointerInput(start, today, pitch, top) {
                        detectTapGestures { offset ->
                            val week = (offset.x / pitch).toInt(); val row = ((offset.y - top) / pitch).toInt()
                            if (offset.y >= top && week in 0 until weeks && row in 0..6) {
                                val day = start.plusDays((week * 7 + row).toLong())
                                if (day in today.minusDays(364)..today) onSelect(day)
                            }
                        }
                    }) {
                    months.forEach { (week, label) -> drawContext.canvas.nativeCanvas.drawText(label, week * pitch, paint.textSize, paint) }
                    cells.forEach { entry ->
                        val day = entry.day
                        if (day <= today && day >= today.minusDays(364)) {
                            val at = Offset(entry.week * pitch, top + entry.row * pitch)
                            drawRoundRect(palette[entry.intensity], at, Size(cell, cell), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                            if (entry.count == 0 && day < progress.trackedFrom) drawLine(border, at + Offset(2.dp.toPx(), cell - 2.dp.toPx()),
                                at + Offset(cell - 2.dp.toPx(), 2.dp.toPx()), 1.dp.toPx())
                            if (day == selected) drawRoundRect(primary, at - Offset(1.dp.toPx(), 1.dp.toPx()),
                                Size(cell + 2.dp.toPx(), cell + 2.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Text("Less", style = MaterialTheme.typography.bodySmall, color = muted)
            palette.forEach { color -> Canvas(Modifier.padding(start = 4.dp).size(10.dp)) { drawRoundRect(color, cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())) } }
            Text("  Target", style = MaterialTheme.typography.bodySmall, color = muted)
        }
        Text("Slashed cells have incomplete older history.", style = MaterialTheme.typography.bodySmall, color = muted)
    }
}
