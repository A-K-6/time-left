package dev.calendarquiet.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.view.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import dev.calendarquiet.R
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.calendarquiet.automation.AutomationStatus
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.CalendarSource
import dev.calendarquiet.core.Rule
import dev.calendarquiet.core.MAX_SNOOZE_MINUTES
import dev.calendarquiet.core.RuleEngine
import dev.calendarquiet.core.Session
import dev.calendarquiet.core.calendarMonth
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.quietApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

// The system editor owns the draft and the save. Reading a calendar never grants write authority.
internal fun Context.launchCalendarEditor(date: LocalDate, event: CalendarEvent? = null, at: Long? = null): Boolean {
    val zone = ZoneId.systemDefault()
    val intent = if (event != null) {
        Intent(Intent.ACTION_EDIT, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.end)
    } else {
        val current = Instant.now().atZone(zone)
        val start = when {
            at != null -> Instant.ofEpochMilli(at).atZone(zone)
            date == current.toLocalDate() -> current.plusMinutes(15L - current.minute % 15)
                .withSecond(0).withNano(0)
            else -> date.atTime(9, 0).atZone(zone)
        }
        Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.toInstant().toEpochMilli())
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start.plusMinutes(30).toInstant().toEpochMilli())
    }
    try {
        startActivity(intent)
        return true
    } catch (_: android.content.ActivityNotFoundException) {
        android.widget.Toast.makeText(this, "No calendar editor is available.", android.widget.Toast.LENGTH_LONG).show()
    } catch (_: SecurityException) {
        android.widget.Toast.makeText(this, "Your calendar app can’t edit this event.", android.widget.Toast.LENGTH_LONG).show()
    }
    return false
}

@Composable
internal fun CalendarPage(
    context: Context, revision: Int, calendarRevision: Int, rules: List<Rule>, enabled: Boolean,
    status: AutomationStatus, hasAccess: Boolean, snoozeAccess: Boolean,
    reminderAccess: Boolean, calendars: List<CalendarSource>,
    modifier: Modifier, onRequestAccess: () -> Unit, onEditRule: (Rule) -> Unit, onOpenTimer: () -> Unit,
    onChooseCalendars: () -> Unit, onRefreshCalendars: () -> Unit,
    openCalendarAt: Long?, onCalendarOpened: () -> Unit,
) {
    var selectedDay by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var view by rememberSaveable { mutableStateOf("day") }
    var timerError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val lifecycle = context.uiLifecycle()
    val timerState by context.quietApp.timers.state.collectAsState()
    val selectedCalendars by context.quietApp.timers.calendarSelection.collectAsState()
    val date = LocalDate.parse(selectedDay)
    val month = YearMonth.from(date)
    val zone = ZoneId.systemDefault()
    val locale = Locale.getDefault()
    val calendarCache = context.quietApp.uiCalendars
    val calendarWindow = remember(month, zone, selectedCalendars) { dev.calendarquiet.core.CalendarWindow(
        month.atDay(1).minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
        month.plusMonths(1).atDay(1).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), selectedCalendars?.toSet()) }
    var selectedEvent by remember(date, hasAccess, selectedCalendars) { mutableStateOf<CalendarEvent?>(null) }
    var eventsByDay by remember(calendarWindow, hasAccess) {
        mutableStateOf(emptyMap<LocalDate, List<CalendarEvent>>())
    }
    var loading by remember(calendarWindow, hasAccess, revision, calendarRevision) { mutableStateOf(hasAccess) }
    androidx.activity.compose.ReportDrawnWhen { !loading }
    var error by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(lifecycle) {
        lifecycle.withVisibleUi {
            while (true) { now = System.currentTimeMillis(); delay(30_000) }
        }
    }
    LaunchedEffect(calendarWindow, revision, hasAccess, calendarRevision) {
        lifecycle.withVisibleUi {
            error = null
            if (!hasAccess) return@withVisibleUi
            loading = true
            try {
                if (calendarCache.peekEvents(calendarWindow) == null) withFrameNanos { }
                val events = calendarCache.events(calendarWindow)
                eventsByDay = withContext(Dispatchers.Default) { calendarMonth(events, month, zone) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                error = exception.message ?: "Could not load calendar events."
            }
            loading = false
        }
    }
    val dayEvents = eventsByDay[date].orEmpty()
    var scrollRequest by rememberSaveable { mutableIntStateOf(0) }
    var reminderAt by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(openCalendarAt) {
        if (openCalendarAt != null) {
            selectedEvent = null
            timerError = null
            selectedDay = Instant.ofEpochMilli(openCalendarAt).atZone(zone).toLocalDate().toString()
            view = "day"
            reminderAt = openCalendarAt
            scrollRequest++
            onCalendarOpened()
        }
    }
    fun goToNow() {
        now = System.currentTimeMillis()
        selectedDay = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()
        view = "day"
        reminderAt = null
        scrollRequest++
    }
    fun openCalendarEditor(event: CalendarEvent? = null, at: Long? = null) {
        if (event != null && calendarCache.peekEvents(calendarWindow)?.contains(event) != true) {
            timerError = "This event changed. Check the latest calendar."
            return
        }
        if (context.launchCalendarEditor(date, event, at)) selectedEvent = null
    }
    Column(modifier.fillMaxSize().onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0 || !event.hasNoModifiers())
            return@onPreviewKeyEvent false
        when (event.keyCode) {
            KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_N -> openCalendarEditor()
            KeyEvent.KEYCODE_T -> goToNow()
            KeyEvent.KEYCODE_D -> view = "day"
            KeyEvent.KEYCODE_M -> view = "month"
            else -> return@onPreviewKeyEvent false
        }
        true
    }) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            val showEventLabel = maxWidth >= 356.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val short = maxHeight < 410.dp && maxWidth >= 520.dp
            val wide = short || maxWidth >= 720.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            @Composable fun sources(modifier: Modifier) {
                if (hasAccess) Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onChooseCalendars, modifier = Modifier.weight(1f, fill = !wide)) {
                        Text(if (short || LocalDensity.current.fontScale > 1.4f) "Calendars" else if (selectedCalendars == null) "All visible calendars · Change" else "${calendarSelectionLabel(selectedCalendars!!.size)} · Change",
                            modifier = if (wide) Modifier else Modifier.fillMaxWidth())
                    }
                    IconButton(onClick = onRefreshCalendars, enabled = !loading) {
                        Icon(painterResource(R.drawable.ic_refresh_outline), "Refresh calendar")
                    }
                }
            }
            Column {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Segments(listOf("Day", "Month"), if (view == "day") 0 else 1,
                        Modifier.width(if (showEventLabel) 184.dp else 164.dp)) {
                        view = if (it == 0) "day" else "month"
                    }
                    if (wide) sources(Modifier.widthIn(max = if (short) 172.dp else 360.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = ::goToNow, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text(if (view == "day" && date == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) "Now" else "Today")
                        }
                        if (showEventLabel) {
                            Button(onClick = { openCalendarEditor() },
                                modifier = Modifier.semantics { contentDescription = "New event in calendar app" },
                                contentPadding = PaddingValues(horizontal = 12.dp)) {
                                Icon(painterResource(R.drawable.ic_plus_outline), null, Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Event")
                            }
                        } else FilledIconButton(onClick = { openCalendarEditor() }) {
                            Icon(painterResource(R.drawable.ic_plus_outline), "New event in calendar app")
                        }
                    }
                }
                if (!wide) sources(Modifier.fillMaxWidth())
            }
        }
        Row(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { selectedDay = (if (view == "day") date.minusDays(1) else month.minusMonths(1).atDay(1)).toString() }) {
                Icon(painterResource(R.drawable.ic_earlier_outline), if (view == "day") "Previous day" else "Previous month", Modifier.size(24.dp))
            }
            Text(if (view == "day") date.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", locale))
                else month.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)), Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton(onClick = { selectedDay = (if (view == "day") date.plusDays(1) else month.plusMonths(1).atDay(1)).toString() }) {
                Icon(painterResource(R.drawable.ic_later_outline), if (view == "day") "Next day" else "Next month", Modifier.size(24.dp))
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        if (!hasAccess) {
            Column(Modifier.weight(1f).align(Alignment.CenterHorizontally).widthIn(max = 480.dp)
                .verticalScroll(rememberScrollState()).padding(20.dp)) {
                Surface(shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Icon(painterResource(R.drawable.ic_calendar_outline), null, tint = MaterialTheme.colorScheme.primary)
                        Text("See your day", style = MaterialTheme.typography.titleLarge)
                        Text("Show events from calendars on this device and see how much time you have between them.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = onRequestAccess) { Text("Allow calendar access") }
                    }
                }
            }
        } else if (view == "day") {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val wide = maxWidth >= 840.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                Row(Modifier.fillMaxSize()) {
                    if (wide) {
                        LazyColumn(Modifier.width(398.dp).fillMaxHeight(), contentPadding = PaddingValues(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            item {
                                Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)),
                                    style = MaterialTheme.typography.titleLarge)
                                MonthGrid(month, date, eventsByDay, locale) { selectedDay = it.toString() }
                            }
                            if (dayEvents.isNotEmpty()) item {
                                Text("Agenda", style = MaterialTheme.typography.titleMedium)
                            }
                            items(dayEvents, key = { "${it.calendarId}:${it.id}:${it.start}" }) { event ->
                                Surface(onClick = { selectedEvent = event }, shape = MaterialTheme.shapes.medium) {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                                        val source = calendars.firstOrNull { it.id == event.calendarId }?.name
                                        val time = if (event.allDay) "All day" else dayTime(event.start, date)
                                        Text(listOfNotNull(time, source).joinToString(" · "),
                                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        Text(event.title.ifBlank { "Untitled event" }, style = MaterialTheme.typography.bodyMedium)
                                        if (event.declined) Text("Declined", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        VerticalDivider()
                    }
                    DayTimelineView(dayEvents, date, zone, now, !loading && error == null,
                        scrollRequest = scrollRequest, reminderAt = reminderAt, onPositioned = { reminderAt = null },
                        modifier = Modifier.weight(1f).background(MaterialTheme.colorScheme.surface),
                        onAdd = { openCalendarEditor(at = it) }, onEvent = { selectedEvent = it })
                }
            }
        } else {
            LazyColumn(Modifier.align(Alignment.CenterHorizontally).weight(1f).widthIn(max = 720.dp),
                contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { MonthGrid(month, date, eventsByDay, locale) { selectedDay = it.toString(); view = "day" } }
                if (!enabled) item { Text("Quiet automation is paused", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (enabled) item { Text(status.message, style = MaterialTheme.typography.bodySmall) }
                item {
                    HorizontalDivider()
                    Text(date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", locale)),
                        Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                }
                if (!loading && error == null && dayEvents.isEmpty()) item { Text("No events on this day") }
                items(dayEvents, key = { "${it.calendarId}:${it.id}:${it.start}" }) { event ->
                    EventAgenda(event, calendars.firstOrNull { it.id == event.calendarId },
                        rules, enabled, status, now, zone, snoozeAccess, reminderAccess, onEditRule)
                    TextButton(onClick = { selectedEvent = event }) { Text("Event details") }
                    HorizontalDivider(Modifier.padding(top = 12.dp))
                }
            }
        }
    }
    selectedEvent?.let { event ->
        val current = !loading && error == null && event in dayEvents
        val canCountDown = current && !event.allDay && !event.declined && event.start <= now && event.end > now
        AlertDialog(onDismissRequest = { selectedEvent = null }, title = { Text("Event details") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EventAgenda(event, calendars.firstOrNull { it.id == event.calendarId },
                        rules, enabled, status, now, zone, snoozeAccess, reminderAccess, onEditRule)
                    if (!loading && !current) Text("This event changed or is unavailable. Reopen it from the calendar.")
                    FilledTonalButton(onClick = { openCalendarEditor(event) }, enabled = current, shape = MaterialTheme.shapes.medium) {
                        Icon(painterResource(R.drawable.ic_edit_outline), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Move or edit in calendar app")
                    }
                    if (!event.busy) Text("Marked free", style = MaterialTheme.typography.bodySmall)
                    if (canCountDown && timerState.active != null) Text("A timer is already running.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                if (canCountDown && timerState.active == null) TextButton(onClick = {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                check(calendarCache.peekEvents(calendarWindow)?.contains(event) == true) {
                                    "This event changed. Check the latest calendar."
                                }
                                context.quietApp.timers.startUntil(TimerKind.EVENT, event.title.ifBlank { "Event" }, event.end)
                            }
                            selectedEvent = null
                            onOpenTimer()
                        } catch (exception: CancellationException) { throw exception }
                        catch (exception: Exception) { timerError = exception.message ?: "Could not start timer." }
                    }
                }) { Text("Count down event") }
                else TextButton(onClick = { selectedEvent = null }) { Text("Done") }
            }, dismissButton = {
                if (canCountDown && timerState.active == null) TextButton(onClick = { selectedEvent = null }) { Text("Close") }
            })
    }
    timerError?.let { message -> AlertDialog(onDismissRequest = { timerError = null }, title = { Text("Timer") },
        text = { Text(message) }, confirmButton = { TextButton(onClick = { timerError = null }) { Text("OK") } }) }
}

@Composable
private fun MonthGrid(month: YearMonth, selected: LocalDate,
    events: Map<LocalDate, List<CalendarEvent>>, locale: Locale, onSelect: (LocalDate) -> Unit) {
    val firstWeekday = WeekFields.of(locale).firstDayOfWeek
    val offset = (month.atDay(1).dayOfWeek.value - firstWeekday.value + 7) % 7
    Column {
        Row {
            repeat(7) { index ->
                Box(Modifier.weight(1f).height(32.dp), contentAlignment = Alignment.Center) {
                    Text(firstWeekday.plus(index.toLong()).getDisplayName(TextStyle.NARROW, locale),
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        repeat((offset + month.lengthOfMonth() + 6) / 7) { week ->
            Row {
                repeat(7) { weekday ->
                    val day = week * 7 + weekday - offset + 1
                    if (day !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f).height(52.dp))
                    else {
                        val date = month.atDay(day)
                        val count = events[date].orEmpty().size
                        val chosen = date == selected
                        Surface(onClick = { onSelect(date) }, modifier = Modifier.weight(1f).height(52.dp)
                            .semantics { contentDescription = "$date, $count ${if (count == 1) "event" else "events"}" },
                            color = if (chosen) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                            contentColor = if (chosen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            shape = MaterialTheme.shapes.medium) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(day.toString(), maxLines = 1, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                                    12.sp, 16.sp),
                                    fontWeight = if (date == LocalDate.now() || chosen) FontWeight.Bold else FontWeight.Normal)
                                Box(Modifier.height(6.dp).width(6.dp).background(
                                    if (count == 0) androidx.compose.ui.graphics.Color.Transparent else if (chosen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                                    androidx.compose.foundation.shape.CircleShape))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EventAgenda(event: CalendarEvent, calendar: CalendarSource?, rules: List<Rule>, enabled: Boolean,
    status: AutomationStatus, now: Long, zone: ZoneId, snoozeAccess: Boolean,
    reminderAccess: Boolean, onEditRule: (Rule) -> Unit) {
    val quietAvailable = calendar?.includedByDefault != false
    val matching = if (quietAvailable) rules.filter { RuleEngine.matches(it, event, includeDisabled = true) } else emptyList()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(event.title.ifBlank { "Untitled event" }, style = MaterialTheme.typography.titleMedium)
        val formatter = DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.SHORT).withZone(zone)
        Text(if (event.allDay) "All day" else "${formatter.format(Instant.ofEpochMilli(event.start))} - ${formatter.format(Instant.ofEpochMilli(event.end))}",
            style = MaterialTheme.typography.bodyMedium)
        calendar?.let { Text(it.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (matching.isEmpty()) {
            Text(when { event.declined -> "Declined - quiet rules do not run"
                event.allDay -> "All-day event - quiet rules do not run"
                !quietAvailable -> "Hidden or sync-disabled calendar - quiet rules do not run"
                else -> "No quiet rule" }, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        matching.forEach { rule ->
            val session = Session(rule, event)
            val label = when {
                !rule.enabled -> "Disabled"
                !enabled -> "Paused"
                now >= session.end -> "Ended"
                status.active.any { it.reminderKey == session.reminderKey } && now >= session.start -> "Rule active now"
                now >= session.start -> "Awaiting automation"
                else -> "Scheduled"
            }
            TextButton(onClick = { onEditRule(rule) }) { Text("${rule.name} - $label") }
            val actions = buildList {
                if (!rule.hasActions) add("Set a reminder or choose apps to snooze")
                if (rule.hiddenPackages.isNotEmpty()) add("Snooze ${rule.hiddenPackages.size} app(s)")
                if (rule.reminderText.isNotBlank()) add("Reminder ${rule.reminderLeadMinutes} min before")
            }
            Text(actions.joinToString(" / "), style = MaterialTheme.typography.bodySmall)
            val missing = buildList {
                if (rule.hiddenPackages.isNotEmpty() && !snoozeAccess) add("notification snoozing")
                if (rule.reminderText.isNotBlank() && !reminderAccess) add("reminders")
            }
            if (missing.isNotEmpty()) Text("Access needed: ${missing.joinToString(", ")}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (rule.hiddenPackages.isNotEmpty()) {
                Text("Scheduled snooze start: ${formatter.format(Instant.ofEpochMilli(session.start))} · up to ${rule.hideMinutes ?: MAX_SNOOZE_MINUTES} min",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
