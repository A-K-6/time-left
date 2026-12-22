package dev.calendarquiet.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.TimePickerDialog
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.sp
import dev.calendarquiet.R
import dev.calendarquiet.core.*
import dev.calendarquiet.data.Occurrence
import dev.calendarquiet.quietApp
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime

@Composable
internal fun TimerPage(context: Context, revision: Int, calendarRevision: Int, revokedAt: Long, calendars: List<CalendarSource>,
    modifier: Modifier, requestAccess: (String) -> Unit, onChooseCalendars: () -> Unit, onRefreshCalendars: () -> Unit,
    onProgress: () -> Unit, onCalendar: () -> Unit, syncEnabled: Boolean,
    revealTimer: Boolean, onRevealed: () -> Unit) {
    val timers = context.quietApp.timers
    val calendarCache = context.quietApp.uiCalendars
    val editableIds by calendarCache.editableIds.collectAsState()
    val state by timers.state.collectAsState()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val boot = remember { timers.bootCount() }
    val foreground = rememberUiStarted(context)
    val lifecycle = context.uiLifecycle()
    val agendaState = rememberLazyListState()
    var focusTitle by rememberSaveable { mutableStateOf("") }
    val editors = rememberSaveableStateHolder()
    var showPomodoroSettings by rememberSaveable { mutableStateOf(false) }
    var fullScreenId by rememberSaveable { mutableStateOf<String?>(null) }
    // A trip to Calendar should preserve the draft. A widget or peer may have replaced it meanwhile.
    // Changing the cycle can change the next phase without replacing the completed focus.
    var chosenKind by key(state.completed?.id, state.nextSessionKind) {
        rememberSaveable { mutableStateOf(state.nextSessionKind) }
    }
    var selectedLength by key(chosenKind, state.revision) { rememberSaveable { mutableStateOf<Int?>(null) } }
    var plannedRest by key(state.revision) { rememberSaveable { mutableStateOf<Int?>(null) } }
    var customLength by rememberSaveable(state.active?.id) { mutableStateOf(false) }
    var showLabel by rememberSaveable { mutableStateOf(false) }
    var confirmStop by remember(state.active?.id) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var calendarError by remember { mutableStateOf<String?>(null) }
    val selected by timers.calendarSelection.collectAsState()
    var showSoundSettings by rememberSaveable { mutableStateOf(false) }
    var showOutside by rememberSaveable { mutableStateOf(false) }
    val calendarAccess = remember(revision, revokedAt) {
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
    var events by remember(calendarWindow, revokedAt) { mutableStateOf(calendarCache.peekEvents(calendarWindow).orEmpty()) }
    var loading by remember(calendarWindow, calendarAccess, revision, calendarRevision, revokedAt) { mutableStateOf(calendarAccess && calendarCache.peekEvents(calendarWindow) == null) }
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
    val displayedGeneration = calendarCache.generation()
    fun calendarAction(start: suspend (TimerSuggestions) -> Unit) {
        val displayed = events
        perform {
            // An observer can invalidate the cache before Compose disables the old button.
            check(calendarCache.isCurrent(displayedGeneration) && timers.calendarSelection.value == calendarWindow.selectedIds &&
                calendarCache.peekEvents(calendarWindow) == displayed) { "Calendar changed. Refresh and try again." }
            start(displayed.agendaAt(System.currentTimeMillis(), calendarWindow.selectedIds))
        }
    }

    // Calendar suggestions need minute/event boundaries, not one-second page updates.
    // The active clock owns the one-second ticker.
    LaunchedEffect(events, revision, calendarRevision, selected, state.active) {
        lifecycle.withVisibleUi {
            while (true) {
                val at = System.currentTimeMillis()
                now = at
                val midnight = ZonedDateTime.now().toLocalDate().plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                val boundary = events.asSequence().flatMap { sequenceOf(it.start, it.end) }.filter { it > at }.minOrNull() ?: midnight
                val planUpdate = events.agendaAt(at, selected).nextPlanUpdate(at, state.active)
                val minute = at + MINUTE - at.mod(MINUTE)
                delay((minOf(midnight, minute, boundary, planUpdate) - at).coerceAtLeast(250))
            }
        }
    }
    LaunchedEffect(revision, calendarAccess, calendarRevision, calendarWindow, revokedAt) {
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

    val defaultLength = if (chosenKind == state.nextSessionKind) state.nextSessionMinutes else state.minutesFor(chosenKind)
    val minutes = selectedLength ?: defaultLength
    val available = suggestions.takeIf { calendarAccess && !loading && calendarError == null }
    val plan = when {
        active != null -> available.activePlan(now, active)
        chosenKind == TimerKind.FOCUS -> available.previewFocus(now, minutes, plannedRest)
        else -> available.previewBreak(now, minutes)
    }
    LaunchedEffect(active?.id, state.completed?.id) {
        if (!fullScreen) fullScreenId = null
        if (active != null || state.completed != null) listState.animateScrollToItem(0)
    }

    LaunchedEffect(revealTimer) {
        if (revealTimer) {
            // A widget can interrupt an editor. Return to the clock without applying or losing its draft.
            customLength = false
            showPomodoroSettings = false
            showOutside = false
            showSoundSettings = false
            confirmStop = null
            switchTo = null
            listState.scrollToItem(0)
            onRevealed()
        }
    }

    fun LazyListScope.progress(shortLabel: Boolean, inlineName: Boolean = false) {
        item("today") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Surface(onClick = onProgress, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    color = androidx.compose.ui.graphics.Color.Transparent, shape = MaterialTheme.shapes.small) {
                    Column(Modifier.padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
                        val description = "$completed of $goal ${if (goal == 1) "session" else "sessions"} today"
                        Text(if (shortLabel) "$completed/$goal today" else description,
                            Modifier.semantics { contentDescription = description }, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        GoalTrack(completed, goal)
                    }
                }
                if (inlineName && active == null && chosenKind == TimerKind.FOCUS && !showLabel && focusTitle.isEmpty()) {
                    TextButton(onClick = { showLabel = true }, modifier = Modifier.semantics {
                        contentDescription = "+ Give this focus a name"
                    }) {
                        Icon(painterResource(R.drawable.ic_edit_outline), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Name")
                    }
                }
                IconButton(onClick = { showSoundSettings = true }) {
                    Icon(painterResource(R.drawable.ic_sound_outline), "Sounds & vibration", Modifier.size(22.dp))
                }
                TextButton(onClick = { showPomodoroSettings = true },
                    modifier = Modifier.semantics { contentDescription = "Customize Pomodoro" }) {
                    Text("Defaults")
                }
            }
        }
        if (active != null && syncEnabled) item("alert-owner") {
            Text(
                if (state.mirrored) "Finish alert on the device that started this timer"
                else if (notificationAccess) "Finish alert on this device" else "Notifications are off on this device",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    fun LazyListScope.phases() {
        if (active == null || active.canPause) item("phases") {
            val selectedKind = active?.kind ?: chosenKind
            val kinds = listOf(TimerKind.FOCUS, TimerKind.BREAK, TimerKind.LONG_BREAK)
            Segments(listOf("Focus", "Break", "Long break"), kinds.indexOf(selectedKind),
                Modifier.fillMaxWidth(), enabled = !busy,
                accent = if (selectedKind == TimerKind.FOCUS) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary) {
                val kind = kinds[it]
                if (active == null) chosenKind = kind
                else if (selectedKind != kind) switchTo = kind
            }
        }
    }

    fun LazyListScope.clock(clockWidth: Dp, compact: Boolean) {
        item("clock") {
            if (active != null) {
                val left = rememberRemaining(active, boot, lifecycle, !fullScreen) { perform { timers.refresh() } }
                val end = active.finishTime(System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot)
                val heading = if (compact && active.canPause) "" else active.title
                SessionClock({ left.longValue }, active.durationMillis, heading,
                    if (active.isPaused) "Paused" else "Ends at ${dayTime(end, date)}",
                    active.kind == TimerKind.BREAK || active.kind == TimerKind.LONG_BREAK, clockWidth,
                    plan = plan?.takeIf { it.free != null || it.rest != null })
            } else {
                val duration = minutes * MINUTE
                val phase = when (chosenKind) {
                    TimerKind.BREAK -> "Break"
                    TimerKind.LONG_BREAK -> "Long break"
                    else -> "Focus"
                }
                val heading = when (state.completed?.kind) {
                    null -> plan?.idleHeading ?: phase
                    TimerKind.FOCUS -> "Focus complete"
                    TimerKind.BREAK, TimerKind.LONG_BREAK -> "Break complete"
                    else -> "Countdown complete"
                }
                SessionClock({ duration }, duration, if (compact && state.completed == null) "" else heading,
                    when {
                        state.completed != null -> "Up next · $phase"
                        plan?.rest != null -> "Focus ends at ${dayTime(now + duration, date)}"
                        else -> "Ends at ${dayTime(now + duration, date)}"
                    }, chosenKind != TimerKind.FOCUS, clockWidth, plan?.takeIf { it.free != null || it.rest != null })
            }
        }
    }

    fun LazyListScope.controls(choiceCount: Int, stacked: Boolean, compact: Boolean, inlineName: Boolean = false) {
        item("controls") {
            val colors = MaterialTheme.colorScheme
            val restPhase = (active?.kind ?: chosenKind) != TimerKind.FOCUS
            val accent = if (restPhase) colors.tertiary else colors.primary
            val ink = if (restPhase) colors.onTertiary else colors.onPrimary
            if (active != null) {
                if (active.canPause) {
                    PhaseAction(if (active.isPaused) "Resume" else "Pause", !busy,
                        Modifier.fillMaxWidth(), showPause = !active.isPaused, accent = accent, ink = ink) {
                        perform { timers.pauseOrResume(active.id) }
                    }
                }
                FlowRow(Modifier.fillMaxWidth().padding(top = if (active.canPause) 6.dp else 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    if (active.canPause) {
                        TextButton(onClick = { perform { timers.extend(active.id, 1) } },
                            enabled = !busy && active.canExtendBy(1),
                            contentPadding = PaddingValues(horizontal = 8.dp)) { Text("+1 min") }
                    } else {
                        OutlinedButton(onClick = { confirmStop = active.id }, modifier = Modifier.weight(1f)) { Text("Stop countdown") }
                    }
                    IconButton(onClick = { fullScreenId = active.id }, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_expand_outline), "Full screen", Modifier.size(20.dp))
                    }
                    if (active.canPause) TextButton(onClick = { confirmStop = active.id }, enabled = !busy) {
                        Text("End session", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                val label = when {
                    chosenKind == TimerKind.FOCUS -> "Start focus"
                    chosenKind == state.nextSessionKind && minutes == state.completed?.plannedBreakMinutes -> "Start $minutes min rest"
                    chosenKind == TimerKind.LONG_BREAK -> "Start long break"
                    else -> "Start short break"
                }
                PhaseAction(label, canStart, Modifier.fillMaxWidth(), accent = accent, ink = ink) {
                    val kind = chosenKind
                    val title = if (kind == TimerKind.FOCUS) focusTitle else null
                    val rest = plan?.rest
                    perform { timers.startDuration(kind, minutes, rememberDuration = false, title = title, plannedBreak = rest) }
                }
                state.completed?.let { completedTimer ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        TextButton(onClick = { perform { timers.dismissCompletion(completedTimer.id) } }, enabled = canStart) {
                            Text("Done for now")
                        }
                    }
                }
            }
        }
        if (compact && active?.kind == TimerKind.FOCUS && active.title != "Focus") {
            item("focus-name") {
                Text(active.title, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
        }
        if (conflict != null) item("overlap") {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("Starts before your focus ends · ${dayTime(conflict.start, date)}", style = MaterialTheme.typography.labelLarge)
                    CalendarTitle(conflict.title.ifBlank { "Upcoming event" }, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (active == null) item("plan") {
            val options = chosenKind.durationChoices(defaultLength, choiceCount)
            val values = options + listOf<Int?>(null)
            for (row in values.chunked(if (stacked) 2 else values.size)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (value in row) {
                        if (value == null) TimerChoice("Custom", minutes !in options, canStart) { customLength = true }
                        else TimerChoice("$value min", minutes == value, canStart, rest = chosenKind != TimerKind.FOCUS) { selectedLength = value }
                    }
                }
            }
            if (chosenKind == TimerKind.FOCUS) {
                HorizontalDivider(Modifier.padding(vertical = 3.dp))
                val rests = state.restChoices()
                if (stacked) Text("Rest after focus", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!stacked) Text(if (choiceCount == 3) "Rest" else "After focus", Modifier.weight(1.3f), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TimerChoice("Later", plannedRest == null, canStart) { plannedRest = null }
                    for (rest in rests) TimerChoice(if (choiceCount == 3) "${rest}m" else "$rest min rest",
                        plannedRest == rest, enabled = canStart, spoken = "$rest min rest", rest = true) { plannedRest = rest }
                }
            }
        }
        if (active == null && chosenKind == TimerKind.FOCUS && (!inlineName || showLabel || focusTitle.isNotEmpty())) item("title") {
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
    }

    val displayedRevision = state.revision
    fun current(event: CalendarEvent) = calendarCache.isCurrent(displayedGeneration) && zone == java.time.ZoneId.systemDefault() &&
        timers.calendarSelection.value == calendarWindow.selectedIds && calendarCache.peekEvents(calendarWindow)?.contains(event) == true

    suspend fun verify(event: CalendarEvent, requireEdit: Boolean) {
        check(current(event))
        val source = calendars.single { it.id == event.calendarId }
        val original = Occurrence(event, source, calendarWindow.selectedIds, zone)
        calendarCache.verify(original, displayedGeneration, requireEdit = requireEdit)
    }

    fun edit(event: CalendarEvent) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                verify(event, requireEdit = true)
                check(current(event))
                context.launchCalendarEditor(date, event)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "Calendar changed. Refresh and try again."
            } finally { busy = false }
        }
    }

    fun LazyListScope.schedule(wide: Boolean) {
        agenda(suggestions, now, date, calendars, events, selected, calendarAccess, loading, calendarError, canStart, wide,
            editableIds = editableIds,
            suggestFocus = chosenKind == TimerKind.FOCUS && state.completed == null && plannedRest == null,
            onConnect = { requestAccess("calendar") }, onCalendar, onNewEvent = { context.launchCalendarEditor(LocalDate.now()) },
            onRefreshCalendars, onChooseCalendars,
            onEdit = ::edit,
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
                    try {
                        verify(event, requireEdit = false)
                        timers.startUntil(TimerKind.EVENT, event.title.ifBlank { "Event" }, event.end) {
                            current(event) && timers.state.value.revision == displayedRevision &&
                                System.currentTimeMillis() in event.start until event.end
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        error("Calendar or timer changed. Refresh and try again.")
                    }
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
            Surface(shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Timer alerts", style = MaterialTheme.typography.titleMedium)
                    if (!notificationAccess) {
                        Text("See your timer and hear finish alerts outside the app.", style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { requestAccess("reminders") }) { Text("Allow notifications") }
                    }
                    if (!exactAccess) {
                        Text("Android may delay alerts and widget updates without precise timing.", style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { requestAccess("timing") }) { Text("Enable precise timing") }
                    }
                }
            }
        }
        item {
            TextButton(onClick = { showOutside = true },
                modifier = Modifier.semantics { contentDescription = "Widgets and notifications" }) {
                Icon(painterResource(R.drawable.ic_widgets_outline), null, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("Widgets and notifications")
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val scale = LocalDensity.current.fontScale
        val short = maxHeight < 410.dp && maxWidth >= 560.dp
        val wide = !short && maxWidth >= 720.dp + 240.dp * (scale - 1f).coerceAtLeast(0f)
        val column = if (wide || short) maxWidth / 2 else maxWidth
        val choiceCount = if (column >= (if (wide) 396.dp else 366.dp) * scale) 4 else 3
        // Four duration choices need space for "Custom" even at intermediate font scales.
        val stacked = column < 260.dp * scale || column < 290.dp
        val dial = (maxHeight * .46f).coerceIn(248.dp, if (wide) 376.dp else 284.dp)
        val compact = !short && (stacked || maxHeight < 414.dp || !dial.fitsDial(scale))
        val clockWidth = when {
            short -> 224.dp
            compact -> 210.dp
            else -> dial
        }
        val spacing = Arrangement.spacedBy(when {
            short -> 4.dp
            compact || !wide || maxHeight < 640.dp -> 8.dp
            else -> 12.dp
        })
        val inset = if (short) 12.dp else if (wide) 24.dp else 16.dp
        val padding = PaddingValues(start = inset, end = inset, top = if (short) 4.dp else 8.dp, bottom = 24.dp)
        fun LazyListScope.timer() {
            val inlineName = !wide && column >= 352.dp * scale
            phases()
            clock(clockWidth, compact)
            controls(choiceCount, stacked, compact, inlineName)
            progress(choiceCount == 3 || inlineName, inlineName)
        }
        if (wide || short) {
            Row(Modifier.widthIn(max = 1160.dp).fillMaxSize().imePadding().padding(horizontal = if (short) 0.dp else 16.dp)) {
                LazyColumn(Modifier.weight(if (short) 1f else 1.12f)
                    .then(if (short) Modifier else Modifier.background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.large)), state = listState, contentPadding = padding, verticalArrangement = spacing) {
                    if (short) {
                        clock(clockWidth, true)
                        progress(true)
                        schedule(false)
                    } else {
                        timer()
                        extras()
                    }
                }
                Spacer(Modifier.width(if (short) 8.dp else 16.dp))
                val side = if (short) rememberLazyListState() else agendaState
                if (short) LaunchedEffect(active?.id, state.completed?.id) { side.scrollToItem(0) }
                LazyColumn(Modifier.weight(1f), state = side, contentPadding = padding, verticalArrangement = spacing) {
                    if (short) {
                        phases()
                        controls(choiceCount, stacked, compact = true)
                        extras()
                    } else schedule(true)
                    setup()
                }
            }
        } else {
            LazyColumn(Modifier.widthIn(max = 600.dp).fillMaxSize().imePadding(), state = listState,
                contentPadding = padding, verticalArrangement = spacing) {
                timer()
                schedule(false)
                extras()
                setup()
            }
        }
    }
    if (customLength) editors.SaveableStateProvider("duration") {
        var input by key(chosenKind, state.revision, minutes) {
            rememberSaveable { mutableStateOf(minutes.toString()) }
        }
        fun closeDuration() {
            editors.removeState("duration")
            customLength = false
        }
        val value = input.toIntOrNull()
        AlertDialog(onDismissRequest = ::closeDuration, title = { Text("This session only") },
            text = {
                OutlinedTextField(input, { input = it.filter(Char::isDigit).take(3) }, Modifier.width(240.dp),
                    label = { Text("Minutes (1–180)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }, confirmButton = {
                Button(enabled = value != null && value in 1..180, onClick = {
                    selectedLength = value
                    closeDuration()
                }) { Text("Set duration") }
            }, dismissButton = { TextButton(onClick = ::closeDuration) { Text("Cancel") } })
    }
    if (showPomodoroSettings) editors.SaveableStateProvider("defaults") {
        fun closeDefaults() {
            editors.removeState("defaults")
            showPomodoroSettings = false
        }
        PomodoroSettingsDialog(state, onDismiss = ::closeDefaults) { focus, short, long, every ->
            perform { timers.saveSettings(focus, short, long, every) }
            closeDefaults()
        }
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
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Switching ends this session without counting it. Your usual duration stays the same.")
                        OutlinedTextField(length, { length = it.filter(Char::isDigit).take(3) }, Modifier.width(240.dp),
                            label = { Text("Minutes (1–180)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                },
                confirmButton = {
                    Button(enabled = !busy && minutes != null && minutes in 1..180, onClick = {
                        if (minutes != null) perform { timers.switchDuration(active.id, kind, minutes) }
                        switchTo = null
                    }) { Text("Switch and start") }
                },
                dismissButton = { TextButton(onClick = { switchTo = null }) { Text("Cancel") } })
        }
    }
    confirmStop?.let { id ->
        AlertDialog(onDismissRequest = { confirmStop = null }, title = { Text("Stop this timer?") },
            text = { Text("This session will not count as completed. Your finished sessions are kept.", Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { perform { timers.clear(id) }; confirmStop = null }) { Text("Stop timer", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmStop = null }) { Text("Keep going") } })
    }
    if (fullScreen) CountdownFullScreen(active, boot, foreground, busy, revision, lifecycle, plan,
        onClose = { fullScreenId = null }, onPauseResume = { perform { timers.pauseOrResume(active.id) } },
        onExtend = { perform { timers.extend(active.id, 1) } }, onStop = { perform { timers.clear(active.id) } },
        onExpired = { perform { timers.refresh() } })
    if (showOutside) {
        val ongoing by timers.showOngoing.collectAsState()
        TimerSurfacesDialog(context, ongoing, notificationAccess, busy, syncEnabled, revision,
            onSet = { show -> perform { timers.setShowOngoing(show) } },
            onRequest = requestAccess, onDismiss = { showOutside = false })
    }
    if (showSoundSettings) TimerSoundDialog(context, revision, requestAccess) { showSoundSettings = false }
    error?.let { message -> AlertDialog(onDismissRequest = { error = null }, title = { Text("Timer") }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } }) }
}

// Use the deadline's second boundaries on both surfaces. A platform Chronometer
// can tick on its own phase and trail the clock by a displayed second.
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
private fun RowScope.TimerChoice(label: String, chosen: Boolean, enabled: Boolean, spoken: String? = null, rest: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = if (rest) colors.tertiary else colors.primary
    TextButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics {
            selected = chosen
            if (spoken != null && spoken != label) contentDescription = spoken
        },
        contentPadding = PaddingValues(horizontal = 3.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.small,
        border = if (chosen) androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = .48f)) else null,
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (!chosen) androidx.compose.ui.graphics.Color.Transparent
                else if (rest) colors.tertiaryContainer else colors.primaryContainer,
            contentColor = if (chosen) accent else colors.onSurfaceVariant)) {
        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
            maxLines = if (' ' in label) 2 else 1, autoSize = TextAutoSize.StepBased(12.sp, 14.sp))
    }
}

@Composable
private fun SessionClock(left: () -> Long, total: Long, heading: String, detail: String,
    rest: Boolean, width: Dp, plan: SessionPlan? = null) {
    val colors = MaterialTheme.colorScheme
    val phase = if (rest) colors.tertiary else colors.primary
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        SessionDial(left, total, heading, detail, width, phase, colors)
        if (plan != null || !width.fitsDial(LocalDensity.current.fontScale)) {
            Spacer(Modifier.height(12.dp))
            SessionRail(left, total, plan, phase, colors)
        }
        if (plan != null) {
            val warning = (plan.spare ?: 0) < 0
            val caption = if (warning) colors.tertiary else colors.onSurfaceVariant
            if (LocalDensity.current.fontScale > 1.15f && plan.labels().size > 1) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)
                    .clearAndSetSemantics { text = AnnotatedString(plan.summary) }) {
                    for (part in plan.labels(twoLines = true)) {
                        Text(part, Modifier.weight(1f), textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium, color = caption)
                    }
                }
            } else {
                Text(plan.summary, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium,
                    color = caption, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun SessionRail(left: () -> Long, total: Long, plan: SessionPlan?,
    phase: androidx.compose.ui.graphics.Color, colors: ColorScheme) {
    if (plan != null) {
        Row(Modifier.fillMaxWidth().height(7.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val track = if (plan.isBreak) colors.tertiaryContainer else colors.primaryContainer
            DurationBar(left, total, phase, track, Modifier.weight(plan.minutes.toFloat()))
            for ((minutes, color) in listOf(plan.rest to colors.tertiary, plan.spare to colors.outlineVariant)) {
                if (minutes != null && minutes > 0) Spacer(Modifier.weight(minutes.toFloat())
                    .fillMaxHeight().background(color, MaterialTheme.shapes.small))
            }
        }
    } else {
        DurationBar(left, total, phase, colors.outlineVariant, Modifier.fillMaxWidth().height(8.dp))
    }
}

// Only the drawing phase reads the ticking duration. The trailing segments keep their width.
@Composable
private fun DurationBar(left: () -> Long, total: Long, phase: androidx.compose.ui.graphics.Color,
    track: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier.fillMaxHeight()) {
        val corner = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = corner)
        val width = size.width * (left().toFloat() / total).coerceIn(0f, 1f)
        val start = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr) size.width - width else 0f
        drawRoundRect(phase, topLeft = androidx.compose.ui.geometry.Offset(start, 0f),
            size = size.copy(width = width), cornerRadius = corner)
    }
}

@Composable
internal fun CountdownDigits(left: () -> Long, ink: androidx.compose.ui.graphics.Color, width: Dp) {
    val clock = formatCountdown(left())
    // Fit tabular digits without repeating a text auto-size search every second.
    val size = with(LocalDensity.current) { (width / (clock.length * .55f)).toSp() }
    Text(clock, color = ink, maxLines = 1, style = TextStyle(fontSize = size,
        fontWeight = FontWeight.Medium, letterSpacing = (-1).sp, textDirection = TextDirection.Ltr, fontFeatureSettings = "tnum"))
}

@Composable
private fun PomodoroSettingsDialog(state: TimerState, onDismiss: () -> Unit, onSave: (Int?, Int?, Int?, Int?) -> Unit) {
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    var short by rememberSaveable { mutableStateOf<String?>(null) }
    var long by rememberSaveable { mutableStateOf<String?>(null) }
    var every by rememberSaveable { mutableStateOf<String?>(null) }
    fun validEdit(text: String?, max: Int) = text == null || text.toIntOrNull()?.let { it in 1..max } == true
    val valid = validEdit(focus, 180) && validEdit(short, 180) && validEdit(long, 180) && validEdit(every, 12)
    SettingsPanel("Pomodoro defaults", onDismiss, closeLabel = "Cancel") {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("These apply to new sessions in the app and widgets.")
            listOf(Triple("Focus · minutes", focus ?: state.focusMinutes.toString(), { v: String -> focus = v.take(3) }),
                Triple("Short break · minutes", short ?: state.breakMinutes.toString(), { v: String -> short = v.take(3) }),
                Triple("Long break · minutes", long ?: state.longBreakMinutes.toString(), { v: String -> long = v.take(3) }),
                Triple("Sessions per long break", every ?: state.longBreakEvery.toString(), { v: String -> every = v.take(2) })).forEach { (label, value, change) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(value, { change(it.filter(Char::isDigit)) },
                        Modifier.fillMaxWidth().semantics { contentDescription = label }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
            }
            Text("Choose 1–180 minutes per session and a long break every 1–12 sessions. Breaks start when you’re ready.")
        }
        HorizontalDivider()
        Button(enabled = valid, onClick = {
            onSave(focus?.toInt(), short?.toInt(), long?.toInt(), every?.toInt())
        }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 48.dp),
            shape = MaterialTheme.shapes.medium) { Text("Save") }
    }
}
