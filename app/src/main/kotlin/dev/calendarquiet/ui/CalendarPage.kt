package dev.calendarquiet.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import dev.calendarquiet.R
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import dev.calendarquiet.automation.AutomationStatus
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.CalendarSource
import dev.calendarquiet.core.Rule
import dev.calendarquiet.core.MAX_SNOOZE_MINUTES
import dev.calendarquiet.core.RuleEngine
import dev.calendarquiet.core.Session
import dev.calendarquiet.core.calendarMonth
import dev.calendarquiet.core.CalendarWindow
import dev.calendarquiet.core.EventFocus
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.data.Occurrence
import dev.calendarquiet.data.isUniqueIn
import dev.calendarquiet.data.sameIdentity
import dev.calendarquiet.ui.CalendarActions.Action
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
import kotlin.math.roundToInt

// The system editor owns the draft and the save. Reading a calendar never grants write authority.
internal fun Context.launchCalendarEditor(date: LocalDate, event: CalendarEvent? = null, at: Long? = null): Boolean {
    val zone = ZoneId.systemDefault()
    val intent = if (event != null) {
        Intent(Intent.ACTION_EDIT, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id))
            .putExtra("editMode", true) // AOSP-compatible editors otherwise open the event in view mode.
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
    context: Context, revision: Int, calendarRevision: Int, revokedAt: Long, rules: List<Rule>, enabled: Boolean,
    status: AutomationStatus, hasAccess: Boolean, snoozeAccess: Boolean,
    reminderAccess: Boolean, calendars: List<CalendarSource>,
    modifier: Modifier, onRequestAccess: () -> Unit, onEditRule: (Rule) -> Unit, onOpenTimer: () -> Unit,
    onChooseCalendars: () -> Unit, onRefreshCalendars: () -> Unit,
    openCalendarAt: Long?, onCalendarOpened: () -> Unit,
) = MaterialTheme(typography = calendarTypography()) {
    var selectedDay by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var view by rememberSaveable { mutableStateOf("day") }
    val activity = context as ComponentActivity
    val actions = remember(activity) { ViewModelProvider(activity)[CalendarActions::class.java] }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { actions.editorReturned() }
    DisposableEffect(activity) {
        onDispose { if (!activity.isChangingConfigurations) actions.dismissPlan() }
    }
    val scope = rememberCoroutineScope()
    val lifecycle = context.uiLifecycle()
    val timers = context.quietApp.timers
    val timerState = timers.state.collectAsState().value
    val selectedCalendars by timers.calendarSelection.collectAsState()
    // Calendar stays visible while details are closed or replaced by a draft.
    // Keep one deadline observer here. Only the summary reads its ticking value.
    var timerError by remember(timerState.active) { mutableStateOf<String?>(null) }
    val remaining = timerState.active?.let { timer ->
        rememberRemaining(timer, timers.bootCount(), lifecycle, visible = true) {
            scope.launch {
                try { withContext(Dispatchers.IO) { timers.refresh() } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { timerError = "Couldn’t update the timer. Open Timer to retry." }
            }
        }
    }
    val zone = ZoneId.systemDefault()
    val selected = actions.selected?.takeIf { hasAccess && it.selectedIds == selectedCalendars && it.zone == zone }
    val planned = actions.planned?.takeIf { hasAccess && it.selectedIds == selectedCalendars && it.zone == zone }
    LaunchedEffect(hasAccess, selectedCalendars, zone) {
        if (selected == null && planned == null) actions.select(null)
    }
    val target = selected?.let { actions.target }
    val span = selected?.let { target?.resolve(it.event, zone) }
    val date = target?.date ?: remember(selectedDay) { LocalDate.parse(selectedDay) }
    val dayView = view == "day" || target != null
    val month = remember(date) { YearMonth.from(date) }
    val locale = Locale.getDefault()
    val calendarCache = context.quietApp.uiCalendars
    val editableIds by calendarCache.editableIds.collectAsState()
    // Keep the widest successful read while moving within a month. Extend only through
    // the last occupied day, bounded to one extra month even for multi-year events.
    var loadedThrough by remember(month, zone, selectedCalendars, revision, calendarRevision, hasAccess) {
        mutableStateOf(month.plusMonths(1).atDay(1))
    }
    val through = remember(loadedThrough, span, zone) {
        span?.lastDay(zone)?.coerceIn(loadedThrough, month.plusMonths(1).atEndOfMonth()) ?: loadedThrough
    }
    val calendarWindow = remember(month, through, zone, selectedCalendars) { CalendarWindow(
        month.atDay(1).minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
        through.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), selectedCalendars?.toSet()) }
    var monthEvents by remember(calendarWindow, hasAccess, revokedAt) { mutableStateOf(emptyList<CalendarEvent>()) }
    var generation by remember(calendarWindow, hasAccess, revokedAt) { mutableLongStateOf(-1L) }
    var eventsByDay by remember(calendarWindow, hasAccess, revision, calendarRevision, revokedAt) {
        mutableStateOf(emptyMap<LocalDate, List<CalendarEvent>>())
    }
    var loading by remember(calendarWindow, hasAccess, revision, calendarRevision, revokedAt) { mutableStateOf(hasAccess) }
    androidx.activity.compose.ReportDrawnWhen { !loading }
    var error by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val todayDate by remember(zone) { derivedStateOf { Instant.ofEpochMilli(now).atZone(zone).toLocalDate() } }

    LaunchedEffect(lifecycle) {
        lifecycle.withVisibleUi {
            while (true) { now = System.currentTimeMillis(); delay(30_000) }
        }
    }
    LaunchedEffect(calendarWindow, revision, hasAccess, calendarRevision, revokedAt) {
        lifecycle.withVisibleUi {
            error = null
            if (!hasAccess) return@withVisibleUi
            loading = true
            try {
                if (calendarCache.peekEvents(calendarWindow) == null) withFrameNanos { }
                val token = calendarCache.generation()
                if (actions.selected != null) actions.refreshSources(calendarCache.sources())
                val events = calendarCache.events(calendarWindow)
                eventsByDay = withContext(Dispatchers.Default) { calendarMonth(events, month, zone) }
                monthEvents = events
                loadedThrough = through
                generation = token
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                error = "Could not load calendar events. Refresh to try again."
            }
            loading = false
        }
    }
    val dayEvents = eventsByDay[date].orEmpty()
    var scrollRequest by rememberSaveable { mutableIntStateOf(0) }
    var anchorAt by rememberSaveable { mutableStateOf<Long?>(null) }
    fun openDay(day: LocalDate, at: Long?) {
        actions.select(null)
        selectedDay = day.toString()
        view = "day"
        anchorAt = at
        scrollRequest++
    }
    LaunchedEffect(openCalendarAt) {
        if (openCalendarAt != null) {
            openDay(Instant.ofEpochMilli(openCalendarAt).atZone(zone).toLocalDate(), openCalendarAt)
            onCalendarOpened()
        }
    }
    fun goToNow() {
        now = System.currentTimeMillis()
        openDay(todayDate, null)
    }
    val ready = !loading && error == null && calendarCache.isCurrent(generation)
    val originalScroll = rememberDayScroll()
    val copyScroll = rememberDayScroll()
    var positioned by rememberSaveable { mutableStateOf<String?>(null) }
    val positionKey = "$date/$zone/$scrollRequest"
    val agendaScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val monthScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    var revealMonthSelection by remember { mutableStateOf(false) }
    // Validate the snapshot that produced the visible controls, even if a newer value arrives during a tap.
    val displayedGeneration = generation
    val displayedRevision = timerState.revision
    fun select(event: CalendarEvent) {
        val source = calendars.singleOrNull { it.id == event.calendarId } ?: return
        if (ready && target == null) actions.select(Occurrence(event, source, selectedCalendars, zone))
    }
    fun step(by: Long) {
        if (target != null) actions.place(target.copy(date = date.plusDays(by), offset = null))
        else {
            actions.select(null)
            if (!dayView) monthScroll.requestScrollToItem(0)
            selectedDay = (if (dayView) date.plusDays(by) else month.plusMonths(by).atDay(1)).toString()
        }
    }
    fun changeView(value: String) {
        actions.select(null)
        if (view == "day" && value == "month") {
            // The previous agenda may have scrolled the entire grid out of composition.
            if (monthScroll.firstVisibleItemIndex != 0) monthScroll.requestScrollToItem(0)
            revealMonthSelection = true
        }
        view = value
    }
    fun refresh() { actions.place(target); onRefreshCalendars() }
    fun perform(action: Action, offer: EventFocus? = null) {
        if (selected != null && ready) actions.perform(scope, context, selected, target, displayedGeneration,
            displayedRevision, action, offer, onOpenTimer)
    }
    fun add(at: Long? = null) {
        actions.dismissPlan()
        if (target == null && context.launchCalendarEditor(date, at = at)) actions.select(null)
    }
    @Composable fun details(wide: Boolean) {
        if (selected == null || target != null) return
        val source = calendars.singleOrNull { selected.source.sameIdentity(it) }
        val current = ready && selected.event.isUniqueIn(dayEvents) && source != null
        val available = if (current && timerState.active == null) {
            if (now >= calendarWindow.from && now + 4 * HOUR <= calendarWindow.until) monthEvents
            else {
                // A future month says nothing about commitments during a focus starting now.
                val today = todayDate
                val near by produceState<List<CalendarEvent>?>(null, today, selected, displayedGeneration) {
                    val window = CalendarWindow(today.atStartOfDay(zone).toInstant().toEpochMilli(),
                        today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli(), selectedCalendars)
                    try { value = calendarCache.events(window) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { value = null }
                }
                near
            }
        } else null
        key(selected) {
            EventDetails(selected, timerState, remaining, timerError, available, current, selected.event.calendarId in editableIds,
                loading, actions.pending, actions.error, wide,
                onClose = actions::back, onCopy = { actions.place(CopyTarget.nextDay(selected.event, zone)) },
                onEdit = { perform(Action.EDIT) }, onStart = { perform(Action.FOCUS, it) },
                onCountdown = { perform(Action.COUNTDOWN) }, onViewTimer = onOpenTimer, onRefresh = ::refresh) {
                QuietRules(selected.event, source, rules, enabled, status, now, zone,
                    snoozeAccess, reminderAccess, onEditRule)
            }
        }
    }
    @Composable fun copyPanel(modifier: Modifier, grid: Boolean) {
        if (selected == null || target == null) return
        val event = selected.event
        val changed = ready && event.start < calendarWindow.until && event.end > calendarWindow.from &&
            !event.isUniqueIn(monthEvents)
        val conflicts = remember(ready, monthEvents, span, zone, through) {
            if (ready) span?.conflicts(monthEvents, zone, through) else null
        }
        val message = if (changed) "This event changed or is unavailable. Reopen it from the calendar." else actions.error ?: error
        CopyPanel(selected, target, span, conflicts, ready && !changed && !actions.pending, message, grid, modifier,
            onChange = actions::place, onCancel = actions::back, onReview = { perform(Action.REVIEW) }, onRefresh = ::refresh)
    }
    BackHandler(enabled = selected != null || planned != null, onBack = actions::back)
    val calendarModifier = modifier.fillMaxSize().onPreviewKeyEvent { key ->
        val event = key.nativeKeyEvent
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0 || !event.hasNoModifiers())
            return@onPreviewKeyEvent false
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE && (selected != null || planned != null)) {
            actions.back()
            return@onPreviewKeyEvent true
        }
        if (target != null) return@onPreviewKeyEvent false
        when (event.keyCode) {
            KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_N -> add()
            KeyEvent.KEYCODE_T -> goToNow()
            KeyEvent.KEYCODE_D -> changeView("day")
            KeyEvent.KEYCODE_M -> changeView("month")
            else -> return@onPreviewKeyEvent false
        }
        true
    }
    @Composable fun calendarLayout(content: @Composable ColumnScope.() -> Unit) {
        BoxWithConstraints(calendarModifier) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val width = maxWidth - 24.dp
            val short = maxHeight < 410.dp && width >= 520.dp
            val inlineDate = target == null && short && width >= 450.dp + 180.dp * scale
            // At phone landscape heights even two fixed rows can consume the whole day.
            val side = target == null && !inlineDate && maxHeight < 250.dp && maxWidth >= 476.dp
            val wide = !side && (short || width >= 720.dp * scale)
            val compact = !wide && !side && maxHeight < 460.dp && width < 340.dp * scale
            val showEventLabel = !side && !inlineDate && width >= 356.dp * scale
            @Composable fun dateNavigation(modifier: Modifier) {
                Row(modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { step(-1) }, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_earlier_outline),
                            if (dayView) "Previous day" else "Previous month", Modifier.size(24.dp))
                    }
                    CalendarDate(date, locale, dayView, Modifier.weight(1f))
                    IconButton(onClick = { step(1) }, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_later_outline),
                            if (dayView) "Next day" else "Next month", Modifier.size(24.dp))
                    }
                }
            }
            @Composable fun today() {
                TextButton(onClick = ::goToNow, modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(if (view == "day" && date == todayDate) "Now" else "Today")
                }
            }
            @Composable fun refreshButton() {
                IconButton(onClick = { actions.dismissPlan(); onRefreshCalendars() }, enabled = !loading, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(R.drawable.ic_refresh_outline), "Refresh calendar")
                }
            }
            @Composable fun sources(modifier: Modifier) {
                if (hasAccess) Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { actions.dismissPlan(); onChooseCalendars() },
                        modifier = Modifier.weight(1f, fill = !wide).heightIn(min = 48.dp)) {
                        val ids = selectedCalendars
                        val label = when {
                            side || compact || short || scale > 1.4f -> "Calendars"
                            ids == null -> "All visible calendars · Change"
                            else -> "${calendarSelectionLabel(ids.size)} · Change"
                        }
                        Text(label, modifier = if (wide) Modifier else Modifier.fillMaxWidth().wrapContentWidth(Alignment.Start))
                    }
                    if (compact) today() else refreshButton()
                }
            }
            @Composable fun RowScope.switches() {
                Segments(listOf("Day", "Month"), if (view == "day") 0 else 1,
                    if (side) Modifier.fillMaxWidth() else Modifier.width(if (showEventLabel) 184.dp else 164.dp)) {
                    changeView(if (it == 0) "day" else "month")
                }
                if (inlineDate) dateNavigation(Modifier.weight(1f))
                if (wide) sources(Modifier.widthIn(max = 360.dp))
                Row(if (side) Modifier.fillMaxWidth() else Modifier, horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    if (compact && hasAccess) refreshButton() else today()
                    if (showEventLabel) {
                        Button(onClick = { add() },
                            modifier = Modifier.semantics { contentDescription = "New event in calendar app" },
                            contentPadding = PaddingValues(horizontal = 12.dp)) {
                            Icon(painterResource(R.drawable.ic_plus_outline), null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Event")
                        }
                    } else FilledIconButton(onClick = { add() }, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_plus_outline), "New event in calendar app")
                    }
                }
            }
            @Composable fun controls() {
                val row = Modifier.fillMaxWidth().padding(horizontal = if (side) 8.dp else 12.dp)
                if (inlineDate) Row(row, verticalAlignment = Alignment.CenterVertically) { switches() }
                else FlowRow(row, horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically) { switches() }
                if (!wide) sources(row)
            }
            val sideWidth = if (side) 216.dp else 0.dp
            if (side) Column(Modifier.width(sideWidth).verticalScroll(rememberScrollState())) { controls() }
            Column(Modifier.fillMaxSize().padding(start = sideWidth)) {
                if (!side && target == null) controls()
                if (!inlineDate) dateNavigation(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 520.dp).fillMaxWidth())
                content()
            }
            if (planned != null) PlannedSlotMessage(planned, Modifier.align(Alignment.BottomCenter),
                onView = {
                    if (actions.consumePlan(planned, context)) openDay(planned.date, planned.start.takeUnless { planned.allDay })
                }, onDismiss = actions::dismissPlan)
        }
    }
    calendarLayout {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (selected == null || target != null) timerError?.let {
            Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        }
        if (target == null) error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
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
        } else if (dayView) {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                val wide = maxWidth >= 840.dp * scale && maxHeight >= 320.dp
                // Reserve the picker and review controls before offering a usable, tappable grid.
                val minimumGrid = 128.dp + DividerDefaults.Thickness
                val grid = wide || target == null || maxHeight >= minimumGrid + 212.dp * scale
                val panelHeight = if (grid) maxHeight - minimumGrid else maxHeight
                Column(Modifier.fillMaxSize()) {
                    if (grid) Row(Modifier.fillMaxWidth().weight(1f)) {
                        if (wide) {
                            Box(Modifier.width(398.dp).fillMaxHeight()) {
                                if (target != null) copyPanel(Modifier.fillMaxWidth(), true)
                                else if (selected != null) details(true)
                                else LazyColumn(Modifier.fillMaxSize(), state = agendaScroll, contentPadding = PaddingValues(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    item {
                                        Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)),
                                            style = MaterialTheme.typography.titleLarge)
                                        MonthGrid(month, date, todayDate, eventsByDay, locale) { actions.dismissPlan(); selectedDay = it.toString() }
                                    }
                                    if (dayEvents.isNotEmpty()) item {
                                        Text("Agenda", style = MaterialTheme.typography.titleMedium)
                                    }
                                    itemsIndexed(dayEvents, key = ::calendarRowKey) { _, event ->
                                        CalendarRow(event, calendars.firstOrNull { it.id == event.calendarId }, date) { select(event) }
                                    }
                                }
                            }
                            VerticalDivider()
                        }
                        DayTimelineView(dayEvents, date, zone, now, ready, calendars = calendars, selected = selected?.event,
                            scroll = if (target == null) originalScroll else copyScroll, positioned = positioned == positionKey,
                            anchorAt = anchorAt, onPositioned = { anchorAt = null; positioned = positionKey },
                            copying = target != null, preview = span,
                            modifier = Modifier.weight(1f).background(MaterialTheme.colorScheme.surface),
                            onAdd = { if (target == null) add(it) else if (target.time != null) actions.place(CopyTarget.atSlot(it, zone)) },
                            // A local function reference can retain the loading snapshot after an editor return.
                            onEvent = { select(it) })
                    }
                    if (!wide && target != null) {
                        HorizontalDivider()
                        Surface {
                            copyPanel(Modifier.fillMaxWidth().heightIn(max = panelHeight), grid)
                        }
                    }
                }
                if (!wide && target == null && selected != null) EventSheet(actions::back) { details(false) }
            }
        } else {
            val margin = Modifier.padding(horizontal = 16.dp)
            LazyColumn(Modifier.align(Alignment.CenterHorizontally).weight(1f).widthIn(max = 720.dp), state = monthScroll,
                contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    BoxWithConstraints {
                        val inset = ((maxWidth - 48.dp * 7) / 2).coerceIn(0.dp, 16.dp)
                        val reveal = remember { BringIntoViewRequester() }
                        LaunchedEffect(date) {
                            if (revealMonthSelection) {
                                revealMonthSelection = false
                                reveal.bringIntoView()
                            }
                        }
                        MonthGrid(month, date, todayDate, eventsByDay, locale, Modifier.padding(horizontal = inset),
                            Modifier.bringIntoViewRequester(reveal)) {
                            actions.dismissPlan()
                            selectedDay = it.toString()
                            view = "day"
                        }
                    }
                }
                if (!enabled) item { Text("Quiet automation is paused", margin, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (enabled) item { Text(status.message, margin, style = MaterialTheme.typography.bodySmall) }
                item {
                    HorizontalDivider(margin)
                    Text(date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", locale)),
                        margin.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                }
                if (!loading && error == null && dayEvents.isEmpty()) item { Text("No events on this day", margin) }
                itemsIndexed(dayEvents, key = ::calendarRowKey) { _, event ->
                    val source = calendars.firstOrNull { it.id == event.calendarId }
                    Column(margin) {
                        EventHeading(event, source, zone)
                        QuietRules(event, source, rules, enabled, status, now, zone, snoozeAccess, reminderAccess, onEditRule)
                        TextButton(onClick = { select(event) }) { Text("Event details") }
                        HorizontalDivider(Modifier.padding(top = 12.dp))
                    }
                }
            }
        }
    }
    if (!dayView && selected != null) EventSheet(actions::back) { details(false) }
}

@Composable
private fun CalendarDate(date: LocalDate, locale: Locale, day: Boolean, modifier: Modifier) {
    val style = MaterialTheme.typography.titleMedium
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val full = date.format(DateTimeFormatter.ofPattern(if (day) "EEE, MMM d, yyyy" else "MMMM yyyy", locale))
        val label = remember(date, locale, day, style, measurer, constraints.maxWidth) {
            val formats = if (day) listOf("EMMMd", "yMMMd", "MMMd", "Md") else listOf("yMMM", "yM")
            val local = formats.asSequence().map {
                date.format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, it), locale))
            }
            (sequenceOf(full) + local).firstOrNull {
                measurer.measure(it, style, softWrap = false).size.width <= constraints.maxWidth
            } ?: local.last()
        }
        Text(label, Modifier.fillMaxWidth().semantics { contentDescription = full }, style = style,
            textAlign = TextAlign.Center, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventSheet(onClose: () -> Unit, content: @Composable () -> Unit) {
    // The selection is the only visibility state. Anchor to the current window even while
    // the provider reloads and the scrollable body changes height after rotation.
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false)) {
        val view = LocalView.current
        val dark = isSystemInDarkTheme()
        SideEffect {
            val window = (view.parent as DialogWindowProvider).window
            window.setDimAmount(0f)
            window.isNavigationBarContrastEnforced = false
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        Box(Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ESCAPE && it.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                onClose()
                true
            } else false
        }, contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.matchParentSize().semantics {
                contentDescription = "Close event details"
                traversalIndex = 1f
            }.clickable(interactionSource = null, indication = null, onClick = onClose)
                .windowInsetsPadding(WindowInsets.systemBars)
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = .32f)))
            var drag by remember { mutableFloatStateOf(0f) }
            val threshold = with(LocalDensity.current) { 56.dp.toPx() }
            Surface(Modifier.widthIn(max = 640.dp).fillMaxWidth().offset { IntOffset(0, drag.roundToInt()) }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .semantics { paneTitle = "Event details"; dismiss { onClose(); true } },
                shape = BottomSheetDefaults.ExpandedShape) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
                    // Drag only on the handle so a scroll inside a long title never dismisses it.
                    Box(Modifier.fillMaxWidth().draggable(
                        state = rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) },
                        orientation = Orientation.Vertical,
                        onDragStopped = { if (drag >= threshold) onClose(); drag = 0f }
                    ), contentAlignment = Alignment.Center) { BottomSheetDefaults.DragHandle() }
                    content()
                }
            }
        }
    }
}

@Composable
private fun MonthGrid(month: YearMonth, selected: LocalDate, today: LocalDate,
    events: Map<LocalDate, List<CalendarEvent>>, locale: Locale, modifier: Modifier = Modifier,
    selectedRow: Modifier = Modifier, onSelect: (LocalDate) -> Unit) {
    val dates = remember(month) { List(month.lengthOfMonth()) { month.atDay(it + 1) } }
    val firstWeekday = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    val offset = (dates.first().dayOfWeek.value - firstWeekday.value + 7) % 7
    Column(modifier) {
        Row {
            repeat(7) { index ->
                Box(Modifier.weight(1f).height(32.dp), contentAlignment = Alignment.Center) {
                    Text(firstWeekday.plus(index.toLong()).getDisplayName(TextStyle.NARROW, locale),
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        repeat((offset + dates.size + 6) / 7) { week ->
            Row(if (week == (offset + selected.dayOfMonth - 1) / 7) selectedRow else Modifier) {
                repeat(7) { weekday ->
                    val date = dates.getOrNull(week * 7 + weekday - offset)
                    if (date == null) Spacer(Modifier.weight(1f).height(52.dp))
                    else MonthDay(date, events[date].orEmpty().size, date == selected, date == today, onSelect)
                }
            }
        }
    }
}

@Composable
private fun RowScope.MonthDay(date: LocalDate, count: Int, chosen: Boolean, today: Boolean, onSelect: (LocalDate) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = { onSelect(date) }, modifier = Modifier.weight(1f).height(52.dp)
        .semantics { contentDescription = "$date, $count ${if (count == 1) "event" else "events"}" },
        color = if (chosen) colors.primary else androidx.compose.ui.graphics.Color.Transparent,
        contentColor = if (chosen) colors.onPrimary else colors.onSurface, shape = MaterialTheme.shapes.medium) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(date.dayOfMonth.toString(), maxLines = 1,
                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(12.sp, 16.sp),
                fontWeight = if (today || chosen) FontWeight.Bold else FontWeight.Normal)
            Box(Modifier.size(6.dp).background(
                if (count == 0) androidx.compose.ui.graphics.Color.Transparent else if (chosen) colors.onPrimary else colors.primary,
                androidx.compose.foundation.shape.CircleShape))
        }
    }
}

@Composable
private fun QuietRules(event: CalendarEvent, calendar: CalendarSource?, rules: List<Rule>, enabled: Boolean,
    status: AutomationStatus, now: Long, zone: ZoneId, snoozeAccess: Boolean,
    reminderAccess: Boolean, onEditRule: (Rule) -> Unit) {
    val quietAvailable = calendar?.includedByDefault != false
    val matching = if (quietAvailable) rules.filter { RuleEngine.matches(it, event, includeDisabled = true) } else emptyList()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val clock = LocalCalendarTime.current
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
                val date = Instant.ofEpochMilli(session.start).atZone(zone)
                    .format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.SHORT))
                Text("Scheduled snooze start: $date ${clock.calendarClock(session.start, zone)} · up to ${rule.hideMinutes ?: MAX_SNOOZE_MINUTES} min",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
