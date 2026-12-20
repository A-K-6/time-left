package dev.calendarquiet.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextDirection
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.sp
import dev.calendarquiet.R
import kotlin.math.cos
import kotlin.math.sin
import dev.calendarquiet.timer.FocusWidget
import dev.calendarquiet.core.*
import dev.calendarquiet.quietApp
import dev.calendarquiet.timer.TimerWidget
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime

@Composable
internal fun TimerPage(context: Context, revision: Int, calendarRevision: Int, calendars: List<CalendarSource>,
    modifier: Modifier, requestAccess: (String) -> Unit, onChooseCalendars: () -> Unit, onRefreshCalendars: () -> Unit,
    onProgress: () -> Unit, onCalendar: () -> Unit, syncEnabled: Boolean) {
    val timers = context.quietApp.timers
    val calendarCache = context.quietApp.uiCalendars
    val state by timers.state.collectAsState()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val boot = remember { timers.bootCount() }
    val foreground = rememberUiStarted(context)
    val lifecycle = context.uiLifecycle()
    val agendaState = rememberLazyListState()
    var focusTitle by rememberSaveable { mutableStateOf("") }
    var showPomodoroSettings by rememberSaveable { mutableStateOf(false) }
    var fullScreenId by rememberSaveable { mutableStateOf<String?>(null) }
    var chosenKind by rememberSaveable { mutableStateOf(TimerKind.FOCUS) }
    var showLabel by rememberSaveable { mutableStateOf(false) }
    var confirmStop by remember(state.active?.id) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var calendarError by remember { mutableStateOf<String?>(null) }
    val selected by timers.calendarSelection.collectAsState()
    var showSoundSettings by rememberSaveable { mutableStateOf(false) }
    val calendarAccess = remember(revision) {
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    }
    val notificationAccess = remember(revision) {
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }
    val exactAccess = remember(revision) { context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }
    val zone = java.time.ZoneId.systemDefault()
    val date = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val calendarWindow = remember(date, zone, selected) { CalendarWindow(
        date.atStartOfDay(zone).toInstant().toEpochMilli(),
        date.plusDays(8).atStartOfDay(zone).toInstant().toEpochMilli(), selected?.toSet()) }
    var events by remember(calendarWindow) { mutableStateOf(calendarCache.peekEvents(calendarWindow).orEmpty()) }
    var loading by remember(calendarWindow, calendarAccess, revision, calendarRevision) { mutableStateOf(calendarAccess && calendarCache.peekEvents(calendarWindow) == null) }
    androidx.activity.compose.ReportDrawnWhen { !loading }

    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { withContext(Dispatchers.IO) { action() } }
            catch (exception: CancellationException) { throw exception }
            catch (exception: Exception) { error = exception.message ?: "Could not update the timer." }
            finally { busy = false }
        }
    }
    fun calendarAction(start: suspend (TimerSuggestions) -> Unit) {
        val displayed = events
        perform {
            // An observer can invalidate the cache before Compose disables the old button.
            check(timers.calendarSelection.value == calendarWindow.selectedIds &&
                calendarCache.peekEvents(calendarWindow) == displayed) { "Calendar changed. Refresh and try again." }
            start(displayed.agendaAt(System.currentTimeMillis(), calendarWindow.selectedIds))
        }
    }

    // Calendar suggestions need minute/event boundaries, not one-second page updates.
    // The active dial owns the one-second ticker.
    LaunchedEffect(events, revision, calendarRevision) {
        lifecycle.withVisibleUi {
            while (true) {
                val at = System.currentTimeMillis()
                now = at
                val midnight = ZonedDateTime.now().toLocalDate().plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                val boundary = events.asSequence().flatMap { sequenceOf(it.start, it.end) }.filter { it > at }.minOrNull() ?: midnight
                // Recheck the fit as each whole minute drops away, even for events with seconds.
                val minute = if (events.isEmpty()) midnight else at + (boundary - at) % MINUTE + 1
                delay((minOf(midnight, minute, boundary) - at).coerceAtLeast(250))
            }
        }
    }
    LaunchedEffect(revision, calendarAccess, calendarRevision, calendarWindow) {
        lifecycle.withVisibleUi {
            calendarError = null
            if (!calendarAccess) { events = emptyList(); loading = false; return@withVisibleUi }
            val cached = calendarCache.peekEvents(calendarWindow)
            if (cached != null) events = cached
            loading = cached == null
            try {
                if (cached == null) withFrameNanos { }
                events = calendarCache.events(calendarWindow)
            } catch (exception: CancellationException) { throw exception }
            catch (_: Exception) { calendarError = "Could not read your calendar. Tap Refresh to try again." }
            // Cancelled reads must not clear a newer request's loading state.
            loading = false
        }
    }
    val suggestions = remember(events, now, selected) {
        events.agendaAt(now, selected)
    }
    val active = state.active
    val fullScreen = active != null && fullScreenId == active.id
    val conflict = if (calendarAccess && !loading && calendarError == null) suggestions.overlap(active, now) else null
    val goal = state.progress?.dailyGoal ?: FocusProgress(date).dailyGoal
    val completed = remember(state.progress, state.focusFinishedAt, date, zone) { state.completedToday(now, zone) }
    var switchTo by remember(active?.id) { mutableStateOf<TimerKind?>(null) }
    val canStart = active == null && !busy

    LaunchedEffect(state.completed?.id) {
        if (state.completed != null) chosenKind = state.nextSessionKind
    }
    LaunchedEffect(active?.id, state.completed?.id) {
        if (!fullScreen) fullScreenId = null
        if (active != null || state.completed != null) listState.animateScrollToItem(0)
    }

    fun LazyListScope.focus(diameter: Dp) {
        item("today") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Surface(onClick = onProgress, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    color = MaterialTheme.colorScheme.background, shape = MaterialTheme.shapes.small) {
                    Column(Modifier.padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(date.format(DateTimeFormatter.ofPattern("EEEE, MMM d")), style = MaterialTheme.typography.titleMedium)
                        Text("$completed of $goal focus ${if (goal == 1) "session" else "sessions"}", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(progress = { (completed.toFloat() / goal).coerceAtMost(1f) },
                            modifier = Modifier.widthIn(max = 224.dp).fillMaxWidth(), trackColor = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                IconButton(onClick = { showSoundSettings = true }) {
                    Icon(painterResource(R.drawable.ic_sound_outline), "Sounds & vibration", Modifier.size(22.dp))
                }
                IconButton(onClick = { showPomodoroSettings = true }) {
                    Icon(painterResource(R.drawable.ic_settings_outline), "Customize Pomodoro", Modifier.size(22.dp))
                }
            }
        }
        if (active != null || state.completed != null) item("title") {
            Text(active?.title ?: if (state.completed?.kind == TimerKind.FOCUS) "Focus complete" else "Session complete",
                style = MaterialTheme.typography.titleLarge)
            if (active != null && syncEnabled) Text(
                if (state.mirrored) "Finish alert on the device that started this timer"
                else if (notificationAccess) "Finish alert on this device" else "Notifications are off on this device",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (active == null || active.canPause) item {
            val selectedKind = active?.kind ?: chosenKind
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
                Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(TimerKind.FOCUS to "Focus", TimerKind.BREAK to "Short break", TimerKind.LONG_BREAK to "Long break").forEach { (kind, label) ->
                        val selectedPhase = selectedKind == kind
                        TextButton(onClick = {
                            if (active == null) chosenKind = kind
                            else if (!selectedPhase) switchTo = kind
                        }, enabled = !busy,
                            modifier = Modifier.weight(1f).semantics { this.selected = selectedPhase }, shape = MaterialTheme.shapes.small, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                            colors = ButtonDefaults.textButtonColors(containerColor = if (selectedPhase) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                                contentColor = if (selectedPhase) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                disabledContainerColor = if (selectedPhase) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                                disabledContentColor = if (selectedPhase) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)) {
                            Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
        item("dial") {
            if (active != null) {
                ActiveTimerDial(active, boot, lifecycle, !fullScreen, diameter, date) { perform { timers.refresh() } }
            } else {
                val duration = state.minutesFor(chosenKind) * MINUTE
                FocusDial({ duration }, duration, "READY", null, chosenKind != TimerKind.FOCUS, diameter)
            }
        }
        if (conflict != null) item("overlap") {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("Starts before your focus ends · ${dayTime(conflict.start, date)}", style = MaterialTheme.typography.labelLarge)
                    Text(conflict.title.ifBlank { "Upcoming event" }, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item("controls") {
            if (active != null) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    if (active.canPause) {
                        Button(onClick = { perform { timers.pauseOrResume(active.id) } }, enabled = !busy,
                            modifier = Modifier.weight(1f).widthIn(min = 112.dp).heightIn(min = 52.dp), shape = MaterialTheme.shapes.medium) {
                            Text(if (active.isPaused) "Resume" else "Pause", style = MaterialTheme.typography.labelLarge)
                        }
                        OutlinedButton(onClick = { perform { timers.extend(active.id, 1) } },
                            enabled = !busy && active.durationMillis + MINUTE <= 180 * MINUTE,
                            shape = MaterialTheme.shapes.medium, modifier = Modifier.heightIn(min = 52.dp), contentPadding = PaddingValues(horizontal = 16.dp)) { Text("+1 min") }
                        IconButton(onClick = { fullScreenId = active.id }, modifier = Modifier.size(48.dp)) {
                            Icon(painterResource(R.drawable.ic_expand_outline), "Full screen", Modifier.size(20.dp))
                        }
                    } else {
                        OutlinedButton(onClick = { confirmStop = active.id }, modifier = Modifier.weight(1f)) { Text("Stop countdown") }
                        IconButton(onClick = { fullScreenId = active.id }) { Icon(painterResource(R.drawable.ic_expand_outline), "Full screen") }
                    }
                }
                if (active.canPause) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    TextButton(onClick = { confirmStop = active.id }, enabled = !busy) {
                        Text("End session", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                val label = when (chosenKind) { TimerKind.BREAK -> "Start short break"; TimerKind.LONG_BREAK -> "Start long break"; else -> "Start focus" }
                Button(onClick = {
                    val kind = chosenKind
                    val title = if (kind == TimerKind.FOCUS) focusTitle else null
                    perform { timers.startDuration(kind, state.minutesFor(kind), rememberDuration = false, title = title) }
                }, enabled = canStart,
                    shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Icon(painterResource(R.drawable.ic_play_outline), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(label, style = MaterialTheme.typography.labelLarge)
                }
                if (chosenKind == TimerKind.FOCUS) {
                    if (showLabel || focusTitle.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(focusTitle, { focusTitle = it.take(120) }, Modifier.fillMaxWidth(),
                            label = { Text("Name this focus · optional") }, shape = MaterialTheme.shapes.medium, singleLine = true, enabled = canStart)
                    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        TextButton(onClick = { showLabel = true }) { Text("+ Give this focus a name", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }

    fun LazyListScope.extras() {
        item {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            FlowRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (state.focusesInCycle >= state.longBreakEvery) "Long break ready" else "Break cycle · ${state.focusesInCycle} of ${state.longBreakEvery}", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        repeat(state.longBreakEvery) { index ->
                            Box(Modifier.size(6.dp).background(if (index < state.focusesInCycle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape))
                        }
                    }
                }
                Text("${state.longBreakMinutes} min long break", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (active == null) item {
            Text("QUICK FOCUS", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(15, 25, 50).forEach { minutes ->
                    FilledTonalButton(onClick = { perform { timers.startDuration(TimerKind.FOCUS, minutes, rememberDuration = false, title = focusTitle) } },
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp), enabled = canStart, shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 8.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface)) {
                        Text("$minutes min", style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }

    fun LazyListScope.schedule(wide: Boolean) {
        agenda(suggestions, now, date, calendars, events, selected, calendarAccess, loading, calendarError, canStart, wide,
            onConnect = { requestAccess("calendar") }, onCalendar, onRefreshCalendars, onChooseCalendars,
            onFocus = { minutes ->
                val title = focusTitle
                calendarAction { fresh ->
                    check(fresh.next == suggestions.next) { "The next event changed. Check the latest suggestion." }
                    timers.startSuggestedFocus(fresh, minutes, title)
                }
            },
            onEvent = { event ->
                calendarAction { fresh ->
                    check(event in fresh.current) { "This event is no longer in progress." }
                    timers.startUntil(TimerKind.EVENT, event.title.ifBlank { "Event" }, event.end)
                }
            },
            onFree = { deadline ->
                calendarAction { fresh ->
                    check(fresh.freeUntil == deadline) { "The free time changed. Check the latest agenda." }
                    timers.startUntil(TimerKind.FREE_TIME, "Free time", deadline)
                }
            })
        item {
            OutlinedButton(onClick = {
                val current = ZonedDateTime.now()
                TimePickerDialog(context, { _, hour, minute ->
                    var until = ZonedDateTime.now().withHour(hour).withMinute(minute).withSecond(0).withNano(0)
                    if (!until.isAfter(ZonedDateTime.now())) until = until.plusDays(1)
                    perform { timers.startUntil(TimerKind.FREE_TIME, "Free time", until.toInstant().toEpochMilli()) }
                }, current.hour, current.minute, DateFormat.is24HourFormat(context)).show()
            }, enabled = canStart) { Text("Choose a free-time end…") }
        }
    }

    fun LazyListScope.setup() {
        if (!notificationAccess || !exactAccess) item {
            OutlinedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!notificationAccess) {
                        Text("See your timer and hear finish alerts outside the app.")
                        TextButton(onClick = { requestAccess("reminders") }) { Text("Allow notifications") }
                    }
                    if (!exactAccess) {
                        Text("Android may delay alerts and widget updates without precise timing.")
                        TextButton(onClick = { requestAccess("timing") }) { Text("Enable precise timing") }
                    }
                }
            }
        }
        item {
            val widgets = AppWidgetManager.getInstance(context)
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Text("Home screen", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (widgets.isRequestPinAppWidgetSupported) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = { widgets.requestPinAppWidget(ComponentName(context, TimerWidget::class.java), null, null) }) {
                        Text("Timer controls widget")
                    }
                    OutlinedButton(onClick = { widgets.requestPinAppWidget(ComponentName(context, FocusWidget::class.java), null, null) }) {
                        Text("Quick focus widget")
                    }
                }
            } else Text("Add the Time Left widget from your home screen’s widget picker.", style = MaterialTheme.typography.bodySmall)
        }
    }
    BoxWithConstraints(modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        val scale = LocalDensity.current.fontScale
        val wide = maxWidth >= 720.dp + 240.dp * (scale - 1f).coerceAtLeast(0f)
        val diameter = (maxHeight * .36f).coerceIn(168.dp, if (wide) 268.dp else 228.dp)
        val spacing = Arrangement.spacedBy(if (maxHeight < 560.dp || wide && maxHeight < 640.dp) 8.dp else 12.dp)
        val padding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp)
        if (wide) {
            Row(Modifier.widthIn(max = 1160.dp).fillMaxSize()) {
                LazyColumn(Modifier.weight(1f), state = listState, contentPadding = padding, verticalArrangement = spacing) {
                    focus(diameter)
                    extras()
                }
                VerticalDivider()
                LazyColumn(Modifier.weight(1f), state = agendaState, contentPadding = padding, verticalArrangement = spacing) {
                    schedule(wide)
                    setup()
                }
            }
        } else {
            LazyColumn(Modifier.widthIn(max = 600.dp).fillMaxSize(), state = listState,
                contentPadding = padding, verticalArrangement = spacing) {
                focus(diameter)
                schedule(wide)
                extras()
                setup()
            }
        }
    }
    if (showPomodoroSettings) PomodoroSettingsDialog(state, onDismiss = { showPomodoroSettings = false }) { focus, short, long, every ->
        perform { timers.saveSettings(focus, short, long, every) }
        showPomodoroSettings = false
    }
    switchTo?.let { kind ->
        if (active != null) {
            val label = when (kind) {
                TimerKind.BREAK -> "short break"
                TimerKind.LONG_BREAK -> "long break"
                else -> "focus"
            }
            var length by remember(kind) { mutableStateOf(state.minutesFor(kind).toString()) }
            val minutes = length.toIntOrNull()
            AlertDialog(onDismissRequest = { switchTo = null }, title = { Text("Switch to $label?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Switching ends this session without counting it. Your usual duration stays the same.")
                        OutlinedTextField(length, { length = it.filter(Char::isDigit).take(3) },
                            label = { Text("Minutes (1–180)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                },
                confirmButton = {
                    TextButton(enabled = !busy && minutes != null && minutes in 1..180, onClick = {
                        if (minutes != null) perform { timers.switchDuration(active.id, kind, minutes) }
                        switchTo = null
                    }) { Text("Switch and start") }
                },
                dismissButton = { TextButton(onClick = { switchTo = null }) { Text("Cancel") } })
        }
    }
    confirmStop?.let { id ->
        AlertDialog(onDismissRequest = { confirmStop = null }, title = { Text("Stop this timer?") },
            text = { Text("This session will not count as completed. Your finished sessions are kept.") },
            confirmButton = { TextButton(onClick = { perform { timers.clear(id) }; confirmStop = null }) { Text("Stop timer") } },
            dismissButton = { TextButton(onClick = { confirmStop = null }) { Text("Keep going") } })
    }
    if (fullScreen) CountdownFullScreen(active, boot, foreground, busy, revision, lifecycle,
        onClose = { fullScreenId = null }, onPauseResume = { perform { timers.pauseOrResume(active.id) } },
        onExtend = { perform { timers.extend(active.id, 1) } }, onStop = { perform { timers.clear(active.id) } },
        onExpired = { perform { timers.refresh() } })
    if (showSoundSettings) TimerSoundDialog(context, revision, requestAccess) { showSoundSettings = false }
    error?.let { message -> AlertDialog(onDismissRequest = { error = null }, title = { Text("Timer") }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } }) }
}

// Use the deadline's second boundaries on both surfaces. A platform Chronometer
// can tick on its own phase and trail the dial by a displayed second.
@Composable
internal fun rememberRemaining(timer: Countdown, boot: Int, lifecycle: androidx.lifecycle.Lifecycle,
    visible: Boolean, onExpired: () -> Unit): LongState {
    val left = remember(timer, boot) { mutableLongStateOf(timer.remaining(System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot).coerceAtLeast(0)) }
    val expired by rememberUpdatedState(onExpired)
    LaunchedEffect(timer, boot, visible, lifecycle) {
        if (!visible || timer.isPaused) return@LaunchedEffect
        lifecycle.withVisibleUi {
            while (true) {
                left.longValue = timer.remaining(System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot).coerceAtLeast(0)
                if (left.longValue == 0L) { expired(); break }
                delay(nextCountdownUpdate(left.longValue))
            }
        }
    }
    return left
}

@Composable
private fun ActiveTimerDial(timer: Countdown, boot: Int, lifecycle: androidx.lifecycle.Lifecycle, visible: Boolean,
    diameter: Dp, date: LocalDate, onExpired: () -> Unit) {
    val left = rememberRemaining(timer, boot, lifecycle, visible, onExpired)
    FocusDial({ left.longValue }, timer.durationMillis, if (timer.isPaused) "PAUSED" else "TIME REMAINING",
        if (timer.isPaused) "Your time is saved" else "Until ${dayTime(timer.finishTime(System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot), date)}",
        timer.kind == TimerKind.BREAK || timer.kind == TimerKind.LONG_BREAK, diameter)
}

@Composable
private fun FocusDial(left: () -> Long, total: Long, label: String, caption: String?, rest: Boolean, diameter: Dp) {
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = if (rest) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outlineVariant
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.sizeIn(maxWidth = diameter).fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().drawWithCache {
                val center = Offset(size.width / 2, size.height / 2)
                val radius = size.minDimension / 2 - 14.dp.toPx()
                val ticks = Path().apply {
                    repeat(48) { i ->
                        val angle = (i * 7.5 - 90) * Math.PI / 180
                        val outer = radius + 11.dp.toPx()
                        val inner = outer - (if (i % 4 == 0) 4.dp.toPx() else 2.dp.toPx())
                        moveTo(center.x + cos(angle).toFloat() * inner, center.y + sin(angle).toFloat() * inner)
                        lineTo(center.x + cos(angle).toFloat() * outer, center.y + sin(angle).toFloat() * outer)
                    }
                }
                val tickStroke = Stroke(1.dp.toPx())
                val trackStroke = Stroke(2.dp.toPx())
                val progressStroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                onDrawBehind {
                    drawPath(ticks, track, style = tickStroke)
                    drawCircle(track, radius, center, style = trackStroke)
                    // The rapidly changing value is read in drawing, not by the page or dial layout.
                    val fraction = (left().toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
                    drawArc(accent, -90f, 360f * fraction, false,
                        topLeft = Offset(center.x - radius, center.y - radius), size = androidx.compose.ui.geometry.Size(radius * 2, radius * 2),
                        style = progressStroke)
                    val angle = (fraction * 360 - 90) * Math.PI / 180
                    drawCircle(accent, 5.dp.toPx(), Offset(center.x + cos(angle).toFloat() * radius, center.y + sin(angle).toFloat() * radius))
                }
            })
            BoxWithConstraints(Modifier.fillMaxWidth(.76f)) {
                val width = maxWidth
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    CountdownDigits(left, ink, width)
                    Text(label, color = muted, style = MaterialTheme.typography.labelMedium, letterSpacing = .5.sp,
                        maxLines = 1, autoSize = TextAutoSize.StepBased(6.sp, 14.sp))
                }
            }
        }
        if (caption != null) Text(caption, style = MaterialTheme.typography.bodyMedium, color = muted)
    }
}

@Composable
internal fun CountdownDigits(left: () -> Long, ink: androidx.compose.ui.graphics.Color, width: Dp) {
    val clock = formatCountdown(left())
    // Fit tabular digits without repeating a text auto-size search every second.
    val size = with(LocalDensity.current) { (width / (clock.length * .55f)).toSp() }
    Text(clock, color = ink, maxLines = 1, style = TextStyle(fontSize = size,
        fontWeight = FontWeight.Light, textDirection = TextDirection.Ltr, fontFeatureSettings = "tnum"))
}

@Composable
private fun PomodoroSettingsDialog(state: TimerState, onDismiss: () -> Unit, onSave: (Int?, Int?, Int?, Int?) -> Unit) {
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    var short by rememberSaveable { mutableStateOf<String?>(null) }
    var long by rememberSaveable { mutableStateOf<String?>(null) }
    var every by rememberSaveable { mutableStateOf<String?>(null) }
    fun validEdit(text: String?, max: Int) = text == null || text.toIntOrNull()?.let { it in 1..max } == true
    val valid = validEdit(focus, 180) && validEdit(short, 180) && validEdit(long, 180) && validEdit(every, 12)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Your Pomodoro rhythm") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Saved for the app and both widgets. A running session keeps its current length.")
            listOf(Triple("Focus · minutes", focus ?: state.focusMinutes.toString(), { v: String -> focus = v.take(3) }),
                Triple("Short break · minutes", short ?: state.breakMinutes.toString(), { v: String -> short = v.take(3) }),
                Triple("Long break · minutes", long ?: state.longBreakMinutes.toString(), { v: String -> long = v.take(3) }),
                Triple("Long break every · focuses", every ?: state.longBreakEvery.toString(), { v: String -> every = v.take(2) })).forEach { (label, value, change) ->
                OutlinedTextField(value, change, label = { Text(label) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            Text("Sessions: 1–180 minutes. Long break: every 1–12 focuses. Nothing starts automatically.")
        }
    }, confirmButton = { TextButton(onClick = { if (valid) onSave(
        focus?.toInt(), short?.toInt(), long?.toInt(), every?.toInt()) }, enabled = valid) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
