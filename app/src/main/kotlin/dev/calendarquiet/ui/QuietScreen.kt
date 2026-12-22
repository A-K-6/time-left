package dev.calendarquiet.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.semantics.error
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import dev.calendarquiet.R
import dev.calendarquiet.automation.AutomationStatus
import dev.calendarquiet.automation.QuietNotificationListener
import dev.calendarquiet.automation.ReminderNotifications
import dev.calendarquiet.core.Rule
import dev.calendarquiet.core.MAX_SNOOZE_MINUTES
import dev.calendarquiet.core.CalendarSource
import dev.calendarquiet.core.selectCalendarSources
import dev.calendarquiet.quietApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private data class InstalledApp(val packageName: String, val label: String)
private data class Access(val calendar: Boolean, val reminderAccess: ReminderNotifications.Access,
    val snooze: Boolean, val exact: Boolean) {
    val reminders get() = reminderAccess == ReminderNotifications.Access.READY
}

@Composable
fun QuietScreen(context: Context, revision: Int, onRequestAccess: (String) -> Unit, openTimerRequest: Int = 0,
    openCalendarAt: Long? = null, onCalendarOpened: () -> Unit = {}) {
    val app = context.quietApp
    // Android permits a 24-hour clock in a 12-hour locale and vice versa. Refresh once on
    // resume or clock changes, off the UI thread, and share the formatter with every label.
    val locale = LocalConfiguration.current.locales[0]
    val clock by produceState(LocalCalendarTime.current, locale, revision) {
        value = withContext(Dispatchers.IO) {
            val skeleton = if (DateFormat.is24HourFormat(context)) "Hm" else "hm"
            DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
        }
    }
    var attempt by remember { mutableIntStateOf(0) }
    val startup by produceState<Result<Pair<List<Rule>, Updates>>?>(null, app, attempt) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                app.timers.refresh()
                app.automation.store.rules() to Updates(app)
            }
        }
    }
    val ready = startup?.getOrNull()
    if (ready == null) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                Text("Time Left", style = MaterialTheme.typography.headlineMedium)
                if (startup == null) LinearProgressIndicator()
                else {
                    Text("Couldn’t open your saved data. Check available storage and try again. Keep the app installed to preserve your history.")
                    Button(onClick = { attempt++ }) { Text("Retry") }
                }
            }
        }
        return
    }
    val lifecycle = context.uiLifecycle()
    LaunchedEffect(lifecycle) {
        lifecycle.withVisibleUi {
            if (app.timers.nearby.enabled) runCatching { dev.calendarquiet.NearbyService.start(context) }
        }
    }
    CompositionLocalProvider(LocalCalendarTime provides clock) {
        QuietContent(context, revision, onRequestAccess, openTimerRequest, openCalendarAt, onCalendarOpened, ready.first, ready.second)
    }
}

@Composable
private fun QuietContent(context: Context, revision: Int, onRequestAccess: (String) -> Unit, openTimerRequest: Int,
    openCalendarAt: Long?, onCalendarOpened: () -> Unit, initialRules: List<Rule>, updates: Updates) {
    val automation = context.quietApp.automation
    UpdateChecks(context, updates)
    val timerState by context.quietApp.timers.state.collectAsState()
    val deviceHeading by context.quietApp.timers.deviceHeading.collectAsState()
    val calendarCache = context.quietApp.uiCalendars
    val revokedAt by calendarCache.revokedAt.collectAsState()
    val directoryRevision by calendarCache.directoryRevision.collectAsState()
    val status by automation.status.collectAsState()
    val scope = rememberCoroutineScope()
    val lifecycle = context.uiLifecycle()
    var page by rememberSaveable { mutableIntStateOf(0) }
    val tabs = rememberSaveableStateHolder()
    var rules by remember { mutableStateOf(initialRules) }
    var enabled by remember { mutableStateOf(automation.store.enabled) }
    // Keep the draft identity stable so RuleEditor's saveable fields survive a window change.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    // Keep an interrupted editor only for the lifetime of this draft. Closing it drops the holder.
    val draftState = editingId?.let { key(it) { rememberSaveableStateHolder() } }
    var interruptedPage by rememberSaveable { mutableStateOf<Int?>(null) }
    val editing = editingId?.takeIf { interruptedPage == null }?.let { id ->
        rules.firstOrNull { it.id == id } ?: Rule(id = id, name = "", marker = "#focus", leadMinutes = 5)
    }
    fun openTab(destination: Int) {
        if (destination == 2) interruptedPage = null
        page = destination
    }
    var calendars by remember(revokedAt, directoryRevision) { mutableStateOf(calendarCache.peekSources().orEmpty()) }
    var calendarRevision by remember { mutableIntStateOf(0) }
    var choosingCalendars by rememberSaveable { mutableStateOf(false) }
    var calendarLoading by remember { mutableStateOf(false) }
    var calendarError by remember { mutableStateOf<String?>(null) }
    var calendarSaving by remember { mutableStateOf(false) }
    val selectedCalendars by context.quietApp.timers.calendarSelection.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val access = remember(revision, status, revokedAt) { readAccess(context) }
    var pendingAccess by rememberSaveable { mutableStateOf<String?>(null) }
    var showingDevices by rememberSaveable { mutableStateOf(false) }
    var showingPrivacyPolicy by rememberSaveable { mutableStateOf(false) }

    var revealTimer by remember { mutableStateOf(false) }
    LaunchedEffect(openTimerRequest) {
        if (openTimerRequest > 0) {
            page = 0
            showingDevices = false
            showingPrivacyPolicy = false
            revealTimer = true
        }
    }
    LaunchedEffect(openCalendarAt) {
        if (openCalendarAt != null) {
            if (editing != null) interruptedPage = page
            page = 1
            showingDevices = false
            showingPrivacyPolicy = false
            choosingCalendars = false
            pendingAccess = null
            error = null
        }
    }

    fun requestAccess(kind: String) {
        if ((kind == "calendar" && !access.calendar) || (kind == "snooze" && !access.snooze)) {
            pendingAccess = kind
        } else {
            onRequestAccess(kind)
        }
    }

    LaunchedEffect(revision) {
        lifecycle.withVisibleUi {
            rules = automation.store.rules()
            enabled = automation.store.enabled
        }
    }
    DisposableEffect(context, access.calendar, lifecycle) {
        var registered = false
        val main = Handler(Looper.getMainLooper())
        val reload = Runnable { calendarRevision++ }
        val observer = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                if (registered) {
                    // Reject stale actions immediately. Coalesce bursts from one provider sync.
                    calendarCache.invalidate()
                    if (!main.hasCallbacks(reload)) main.postDelayed(reload, 180)
                }
            }
        }
        fun reconcileObserver() {
            val needed = access.calendar && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
            if (needed && !registered) {
                context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
                registered = true
            } else if (!needed && registered) {
                main.removeCallbacks(reload)
                context.contentResolver.unregisterContentObserver(observer)
                registered = false
            }
        }
        val watcher = androidx.lifecycle.LifecycleEventObserver { _, _ -> reconcileObserver() }
        lifecycle.addObserver(watcher)
        reconcileObserver()
        onDispose {
            lifecycle.removeObserver(watcher)
            main.removeCallbacks(reload)
            if (registered) context.contentResolver.unregisterContentObserver(observer)
            registered = false
        }
    }
    // The activity keeps Calendar's selection and draft even while Timer is showing.
    LaunchedEffect(revokedAt) {
        if (revokedAt == calendarCache.generation()) {
            val actions = ViewModelProvider(context as ComponentActivity)[CalendarActions::class.java]
            if (access.calendar) actions.refreshSources(calendars) else actions.select(null)
            if (page == 1) error = "Couldn’t verify this calendar. Check access and refresh."
        }
    }
    LaunchedEffect(revision, calendarRevision, access.calendar, revokedAt, directoryRevision) {
        lifecycle.withVisibleUi {
            calendarError = null
            if (!access.calendar) { calendars = emptyList(); calendarLoading = false; return@withVisibleUi }
            val cached = calendarCache.peekSources()
            if (cached != null) calendars = cached
            calendarLoading = cached == null
            try {
                if (cached == null) withFrameNanos { }
                calendars = calendarCache.sources()
            } catch (exception: CancellationException) { throw exception }
            catch (_: Exception) { calendarError = "Could not read calendar sources. Tap Refresh to try again." }
            calendarLoading = false
        }
    }

    fun chooseCalendars() { choosingCalendars = true }
    fun refreshCalendars() { calendarCache.invalidate(); calendarRevision++ }

    LaunchedEffect(calendarRevision) {
        if (calendarRevision > 0 && automation.canSchedule)
            withContext(Dispatchers.IO) { automation.reconcile(fromUi = true) }
    }

    // Some calendar providers do not notify observers after a sync.
    LaunchedEffect(access.calendar, calendarRevision) {
        if (access.calendar) lifecycle.withVisibleUi {
            kotlinx.coroutines.delay(5 * dev.calendarquiet.core.MINUTE)
            refreshCalendars()
        }
    }

    fun editRules(transform: (List<Rule>) -> List<Rule>, close: Boolean = false) {
        busy = true
        scope.launch {
            try {
                rules = withContext(Dispatchers.IO) {
                    automation.updateRules(transform)
                    automation.store.rules()
                }
                if (close) { editingId = null; interruptedPage = null }
            } catch (exception: Exception) { error = exception.message ?: "Could not save the rule." }
            finally { busy = false }
        }
    }

    BackHandler(editing != null) { editingId = null }
    BackHandler(page == 1 && interruptedPage != null) {
        page = interruptedPage ?: 2
        interruptedPage = null
    }
    BackHandler(page == 3 && editing == null) { page = 2 }
    val update = timerState.active == null && updates.offer != null
    Row(Modifier.fillMaxSize()) {
        val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
        val rail = with(LocalDensity.current) { window.width.toDp() >= 840.dp && window.height.toDp() >= 540.dp }
        if (rail && editing == null) {
            Navigation(page, true, update, ::openTab)
            VerticalDivider()
        }
        Scaffold(
            topBar = {
                Surface(color = MaterialTheme.colorScheme.background) {
                    val density = LocalDensity.current
                    val narrow = with(density) { window.width.toDp() < 360.dp }
                    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Top
                    )).padding(start = if (narrow) 16.dp else 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (editing != null) "Edit rule" else if (page == 3) "Quiet schedule" else when (page) {
                                0 -> "Today"
                                1 -> "Calendar"
                                2 -> "Rules"
                                5 -> "Progress"
                                else -> "Setup"
                            }, style = MaterialTheme.typography.headlineSmall,
                                maxLines = if (page == 3 || editing != null) 2 else 1,
                                autoSize = TextAutoSize.StepBased(with(density) { 17.dp.toSp() }, 25.sp))
                            if (editing != null) Text("Choose when and how it runs", style = MaterialTheme.typography.bodySmall)
                        }
                        if (editing != null) TextButton(onClick = { editingId = null }) { Text("Back") }
                        else if (page == 3) TextButton(onClick = { page = 2 }) {
                            Text("Back to rules", Modifier.widthIn(max = 112.dp), maxLines = 1,
                                autoSize = TextAutoSize.StepBased(with(density) { 12.dp.toSp() }, 14.sp))
                        }
                        else TextButton(onClick = { showingDevices = true },
                            modifier = Modifier.widthIn(max = if (narrow) 164.dp else 212.dp)) {
                            Icon(painterResource(R.drawable.ic_devices), null, Modifier.size(19.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(deviceHeading, maxLines = 1,
                                autoSize = TextAutoSize.StepBased(with(density) { 12.dp.toSp() }, 14.sp))
                        }
                    }
                }
            },
            bottomBar = {
                if (!rail && editing == null) Navigation(page, false, update, ::openTab)
            }
        ) { padding ->
            val inset = Modifier.padding(padding).consumeWindowInsets(padding)
            val reading = inset.fillMaxWidth().wrapContentWidth().widthIn(max = 680.dp)
            val current = editing
            if (current != null) {
                requireNotNull(draftState).SaveableStateProvider(current.id) {
                    RuleEditor(context, current, calendars.filter { it.includedByDefault }, busy, reading,
                        onSave = { edited -> editRules({ old -> old.filterNot { it.id == edited.id } + edited }, close = true) },
                        onDelete = { editRules({ old -> old.filterNot { it.id == current.id } }, close = true) },
                        isExisting = rules.any { it.id == current.id })
                }
            } else when (page) {
                0 -> tabs.SaveableStateProvider("timer") {
                    TimerPage(context, revision, calendarRevision, revokedAt, calendars, inset, ::requestAccess,
                        onChooseCalendars = ::chooseCalendars, onRefreshCalendars = ::refreshCalendars,
                        onProgress = { page = 5 }, onCalendar = { page = 1 }, syncEnabled = context.quietApp.timers.nearby.enabled,
                        revealTimer = revealTimer, onRevealed = { revealTimer = false })
                }
                5 -> ProgressPage(context, revision, inset) { page = 0 }
                2 -> RulesPage(rules, enabled, status, access, busy, reading,
                    onEnabled = { value ->
                        if (value && !access.calendar) requestAccess("calendar")
                        else {
                            busy = true
                            scope.launch {
                                try { withContext(Dispatchers.IO) { automation.setEnabled(value) }; enabled = automation.store.enabled }
                                catch (exception: Exception) { error = exception.message }
                                finally { busy = false }
                            }
                        }
                    },
                    onEdit = { editingId = it.id },
                    onToggle = { rule, value -> editRules({ old -> old.map { if (it.id == rule.id) it.copy(enabled = value) else it } }) },
                    onAdd = { editingId = java.util.UUID.randomUUID().toString() },
                    onSetup = { page = 4 }, onSchedule = { page = 3 })
                3 -> SchedulePage(status, enabled, access.exact, reading) {
                    scope.launch { withContext(Dispatchers.IO) { automation.reconcile() } }
                }
                1 -> tabs.SaveableStateProvider("calendar") {
                    CalendarPage(context, revision, calendarRevision, revokedAt, rules, enabled, status, access.calendar,
                        access.snooze, access.reminders, calendars, inset, onRequestAccess = { requestAccess("calendar") },
                        onEditRule = { interruptedPage = null; editingId = it.id }, onOpenTimer = { page = 0 },
                        openCalendarAt = openCalendarAt, onCalendarOpened = onCalendarOpened,
                        onChooseCalendars = ::chooseCalendars, onRefreshCalendars = ::refreshCalendars)
                }
                else -> SetupPage(updates, access, status, calendars, selectedCalendars, calendarLoading, calendarError, inset,
                    ::requestAccess, ::chooseCalendars, onDevices = { showingDevices = true }, onPrivacyPolicy = { showingPrivacyPolicy = true })
            }
        }
    }
    if (showingDevices) DevicesDialog(revision) { showingDevices = false }
    if (choosingCalendars) CalendarSourcesDialog(calendars, selectedCalendars, calendarLoading, calendarError, calendarSaving,
        onSelect = { ids ->
            calendarSaving = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        if (ids != selectedCalendars) calendarCache.selectionChanging()
                        context.quietApp.timers.selectCalendars(ids)
                        if (automation.store.eventReminders.enabled) automation.reconcile()
                    }
                }
                catch (exception: CancellationException) { throw exception }
                catch (_: Exception) { error = "Could not save calendar selection." }
                finally { calendarSaving = false }
            }
        }, onReload = ::refreshCalendars, onSyncSettings = { requestAccess("calendar_sync") },
        onDismiss = { choosingCalendars = false })
    pendingAccess?.let { kind ->
        val calendar = kind == "calendar"
        val dismiss = { pendingAccess = null }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(if (calendar) R.string.calendar_disclosure_title else R.string.snooze_disclosure_title)) },
            text = {
                Text(
                    stringResource(if (calendar) R.string.calendar_disclosure_body else R.string.snooze_disclosure_body),
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.access_not_now)) } },
            confirmButton = {
                TextButton(onClick = { dismiss(); onRequestAccess(kind) }) {
                    Text(stringResource(R.string.access_continue))
                }
            },
        )
    }
    if (showingPrivacyPolicy) {
        val policy = remember(context) {
            context.resources.openRawResource(R.raw.privacy_policy).bufferedReader().use { it.readText().trim() }
        }
        val dismiss = { showingPrivacyPolicy = false }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.privacy_policy_title)) },
            text = { Text(policy, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.privacy_policy_close)) } },
        )
    }
    error?.let { message -> AlertDialog(onDismissRequest = { error = null }, title = { Text("Could not finish") },
        text = { Text(message) }, confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } }) }
}

@Composable
private fun RulesPage(rules: List<Rule>, enabled: Boolean, status: AutomationStatus, access: Access, busy: Boolean,
    modifier: Modifier, onEnabled: (Boolean) -> Unit, onEdit: (Rule) -> Unit,
    onToggle: (Rule, Boolean) -> Unit, onAdd: () -> Unit, onSetup: () -> Unit, onSchedule: () -> Unit) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Quiet automation", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        Switch(checked = enabled, onCheckedChange = onEnabled, enabled = !busy,
                            modifier = Modifier.semantics { contentDescription = "Quiet automation" })
                    }
                    Text(status.message, style = MaterialTheme.typography.bodyMedium)
                    Text("Turning on applies rules to events currently underway.", style = MaterialTheme.typography.bodySmall)
                    FilledTonalButton(onClick = onSchedule, colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary)) {
                        Icon(painterResource(dev.calendarquiet.R.drawable.ic_clock_outline), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("View quiet schedule")
                    }
                }
            }
        }
        if (status.legacySoundCleanupNeeded || !access.calendar ||
            rules.any { it.hiddenPackages.isNotEmpty() } && !access.snooze ||
            rules.any { it.reminderText.isNotBlank() } && !access.reminders) {
            item { Surface(onClick = onSetup, shape = MaterialTheme.shapes.medium) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Finish setup", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        Text(if (status.legacySoundCleanupNeeded) "Check sound settings left by a preview."
                            else "Enable access for the actions you want to use.", style = MaterialTheme.typography.bodyMedium)
                    }
                    Icon(painterResource(R.drawable.ic_later_outline), null)
                }
            } }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Your rules", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                FilledTonalButton(onClick = onAdd, enabled = !busy) { Text("+ Add rule") }
            }
        }
        if (rules.isEmpty()) item { Text("Add a rule, then put its marker in a calendar event's title or description.") }
        items(rules, key = { it.id }) { rule ->
            Surface(onClick = { onEdit(rule) }, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(rule.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(rule.marker, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        }
                        Switch(rule.enabled, { onToggle(rule, it) }, enabled = !busy && rule.hasActions,
                            modifier = Modifier.semantics { contentDescription = "Enable rule ${rule.name}" })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(ruleSummary(rule), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Icon(painterResource(R.drawable.ic_edit_outline), "Edit rule " + rule.name,
                            Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        item {
            Text("Example: “Deep work #focus” activates the Focus rule. Markers also work in event descriptions.", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
            Text("Pausing stops new actions. Notifications already snoozed return when their original timer expires.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SchedulePage(status: AutomationStatus, enabled: Boolean, exact: Boolean, modifier: Modifier, refresh: () -> Unit) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Next seven days", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = refresh, enabled = !status.loading) { Text("Refresh") }
            }
            Text(if (!enabled) "Enable automation to load matching events." else if (exact) "Precise timing access is enabled." else "Timing may be delayed. Enable Alarms & reminders in Setup for precise changes.")
            if (status.lastRefresh > 0) Text("Last checked ${formatTime(status.lastRefresh)}", style = MaterialTheme.typography.bodySmall)
            if (status.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
        }
        if (enabled && !status.loading && status.upcoming.isEmpty()) item {
            OutlinedCard { Column(Modifier.padding(20.dp)) {
                Text("No matching events", style = MaterialTheme.typography.titleMedium)
                Text("Check your markers and selected calendars. Google Calendar sync must be enabled on this phone.")
            } }
        }
        items(status.upcoming, key = { "${it.reminderKey}:${it.rule.id}" }) { session ->
            OutlinedCard { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CalendarTitle(session.event.title, style = MaterialTheme.typography.titleMedium)
                Text("${formatTime(session.event.start)} – ${formatTime(session.end)}")
                Text("${session.rule.name} · ${ruleSummary(session.rule)}", style = MaterialTheme.typography.bodySmall)
                if (status.active.any { it.reminderKey == session.reminderKey }) Text("Active now", color = MaterialTheme.colorScheme.primary)
            } }
        }
    }
}

@Composable
private fun SetupPage(updates: Updates, access: Access, status: AutomationStatus, calendars: List<CalendarSource>,
    selectedCalendars: Set<Long>?, calendarLoading: Boolean, calendarError: String?,
    modifier: Modifier, requestAccess: (String) -> Unit, onChooseCalendars: () -> Unit, onDevices: () -> Unit, onPrivacyPolicy: () -> Unit) {
    @Composable fun preferences() {
        Text("Calendar & reminders", style = MaterialTheme.typography.titleLarge)
        EventReminderCard(access.calendar, access.reminderAccess, access.exact, status.reminderError, requestAccess)
        if (access.calendar) {
            Surface(shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Calendar sources", style = MaterialTheme.typography.titleMedium)
                    val count = selectCalendarSources(calendars, selectedCalendars).size
                    when {
                        calendarLoading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        calendarError != null -> Text(calendarError, color = MaterialTheme.colorScheme.error)
                        else -> Text(when {
                            calendars.isEmpty() -> "No calendars found. Check your account sync settings."
                            count == 0 -> "Choose a calendar to see events and get reminders."
                            selectedCalendars == null -> "Following all visible, synced calendars"
                            else -> calendarSelectionLabel(count)
                        }, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(onClick = onChooseCalendars) { Text("Choose calendars") }
                }
            }
        }
        Text("App & privacy", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
        Surface(shape = MaterialTheme.shapes.medium) {
            Column {
                SettingsLink(R.drawable.ic_devices, "Nearby devices", onDevices)
                HorizontalDivider()
                SettingsLink(R.drawable.ic_rules_outline, stringResource(R.string.privacy_policy_title), onPrivacyPolicy)
            }
        }
        Text("Quiet rules stay on this device. App and site summaries are shared only when both devices opt in through Progress.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        UpdateCard(updates)
    }
    @Composable fun permissions() {
        Text("Android permissions", style = MaterialTheme.typography.titleLarge)
        Surface(shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                AccessRow("Calendar access", "Read events for your agenda, timers, reminders and quiet rules.", access.calendar) { requestAccess("calendar") }
                HorizontalDivider()
                AccessRow("Reminder notifications", "Show event reminders and custom messages from quiet rules.", access.reminders) {
                    requestAccess(if (access.reminderAccess == ReminderNotifications.Access.APP_BLOCKED) "reminders" else "reminder_channel")
                }
                HorizontalDivider()
                AccessRow("Alarms & reminders", "Allow precise timing. Android may otherwise delay reminders and quiet rules.", access.exact) { requestAccess("timing") }
            }
        }
        Text("Quiet rules", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
        Surface(shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                if (status.legacySoundCleanupNeeded) {
                    OutlinedCard { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Preview sound settings", style = MaterialTheme.typography.titleMedium)
                        Text("If Calendar Quiet is still on in Do Not Disturb, turn it off in Android Settings. Check the ringer mode on this device too. Allow Time Left to remove the old rule if Android still lists it.")
                        TextButton(onClick = { requestAccess("dnd_settings") }) { Text("Open Do Not Disturb") }
                        TextButton(onClick = { requestAccess("sound") }) { Text("Manage cleanup access") }
                    } }
                }
                AccessRow("Notification snoozing", "Only needed to snooze notifications from apps you choose. Event reminders work without this access.", access.snooze) { requestAccess("snooze") }
            }
        }
        Text("Snoozing happens after delivery, so an initial sound or pop-up may still occur. Time Left skips ongoing notifications and calls, alarms or media. Existing snoozes keep their original return time if you pause or edit a rule.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Samsung and Xiaomi", style = MaterialTheme.typography.titleMedium)
        Text("If actions are delayed, remove Time Left from Samsung’s Sleeping and Deep sleeping apps. On Xiaomi, check background autostart and battery restrictions.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { requestAccess("battery") }) { Text("Open app settings") }
    }
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 740.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val spacing = Arrangement.spacedBy(14.dp)
        val column = Modifier.verticalScroll(rememberScrollState()).padding(20.dp)
        if (wide) {
            Row(Modifier.widthIn(max = 1120.dp)) {
                Column(Modifier.weight(1f).then(column), verticalArrangement = spacing) { preferences() }
                Column(Modifier.weight(1.2f).verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = spacing) { permissions() }
            }
        } else Column(Modifier.widthIn(max = 640.dp).then(column), verticalArrangement = spacing) {
            preferences()
            permissions()
        }
    }
}

@Composable
private fun SettingsLink(icon: Int, label: String, action: () -> Unit) {
    Surface(onClick = action) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Icon(painterResource(R.drawable.ic_later_outline), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AccessRow(title: String, detail: String, granted: Boolean, action: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            val label = if (granted) "Manage" else "Enable"
            TextButton(onClick = action, modifier = Modifier.semantics { contentDescription = "$label $title" }) { Text(label) }
        }
        Text(if (granted) "Enabled" else "Not enabled", color = if (granted) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private enum class RuleField { Name, Marker, Reminder, ReminderOffset, SnoozeOffset, Duration }
private class RuleError(val field: RuleField, val message: String)

@Composable
private fun RuleEditor(context: Context, original: Rule, calendars: List<CalendarSource>, busy: Boolean,
    modifier: Modifier, onSave: (Rule) -> Unit, onDelete: () -> Unit, isExisting: Boolean) {
    var name by rememberSaveable { mutableStateOf(original.name) }
    var marker by rememberSaveable { mutableStateOf(original.marker) }
    var lead by rememberSaveable { mutableStateOf(original.leadMinutes.toString()) }
    var reminder by rememberSaveable { mutableStateOf(original.reminderText) }
    var reminderLead by rememberSaveable { mutableStateOf(original.reminderLeadMinutes.toString()) }
    var selectedCalendars by rememberSaveable { mutableStateOf(original.calendarIds.toList()) }
    var packages by rememberSaveable { mutableStateOf(original.hiddenPackages.toList()) }
    var fixedDuration by rememberSaveable { mutableStateOf(original.hideMinutes != null) }
    var hideDuration by rememberSaveable { mutableStateOf((original.hideMinutes ?: 30).toString()) }
    var picker by remember { mutableStateOf<String?>(null) }
    var issue by remember { mutableStateOf<RuleError?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    @Composable fun field(id: RuleField, label: String, value: String, hint: String? = null,
        numeric: Boolean = false, change: (String) -> Unit) {
        val problem = issue?.takeIf { it.field == id }
        FormField(label, value, {
            if (problem != null) issue = null
            change(it)
        }, numeric = numeric, multiline = id == RuleField.Reminder, hint = hint, problem = problem)
    }

    Column(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        field(RuleField.Name, "Rule name", name) { name = it }
        field(RuleField.Marker, "Event marker", marker, "For example #focus, in the event title or description") { marker = it }
        OutlinedButton(onClick = { picker = "calendars" }, modifier = Modifier.fillMaxWidth()) {
            Text(if (selectedCalendars.isEmpty()) "All visible synced calendars" else calendarSelectionLabel(selectedCalendars.size))
        }
        HorizontalDivider()
        Text("Custom reminder", style = MaterialTheme.typography.titleLarge)
        field(RuleField.Reminder, "Reminder text (optional)", reminder,
            "Use {event} for the event title. Leave empty for no reminder.") { reminder = it }
        field(RuleField.ReminderOffset, "Remind before event (minutes)", reminderLead, numeric = true) { reminderLead = it }
        HorizontalDivider()
        Text("Hide other apps' notifications", style = MaterialTheme.typography.titleLarge)
        OutlinedButton(onClick = { picker = "apps" }, modifier = Modifier.fillMaxWidth()) {
            Text(if (packages.isEmpty()) "Choose apps to snooze" else "${packages.size} app(s) selected")
        }
        if (packages.isNotEmpty()) {
            field(RuleField.SnoozeOffset, "Start snooze before event (minutes)", lead, numeric = true) { lead = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(fixedDuration, { fixedDuration = it }, modifier = Modifier.semantics { contentDescription = "Hide for a fixed duration" })
                Text("Hide for a fixed duration", Modifier.weight(1f))
            }
            if (fixedDuration) field(RuleField.Duration, "Duration from activation (minutes)", hideDuration, numeric = true) { hideDuration = it }
            Text("Each rule snoozes only through its event's scheduled end. Overlapping or back-to-back rules for the same app share a $MAX_SNOOZE_MINUTES-minute limit from the first activation.", style = MaterialTheme.typography.bodySmall)
            Text("Existing snoozes keep their return time if you pause or change the rule.", style = MaterialTheme.typography.bodySmall)
        }
        Button(enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = MaterialTheme.shapes.medium, onClick = {
            fun invalidMinutes(field: RuleField) {
                issue = RuleError(field, "Enter a whole number of minutes.")
            }
            val reminderNumber = reminderLead.toIntOrNull() ?: return@Button invalidMinutes(RuleField.ReminderOffset)
            val leadNumber = if (packages.isEmpty()) original.leadMinutes else
                lead.toIntOrNull() ?: return@Button invalidMinutes(RuleField.SnoozeOffset)
            val duration = if (fixedDuration && packages.isNotEmpty())
                hideDuration.toIntOrNull() ?: return@Button invalidMinutes(RuleField.Duration)
            else null
            val edited = original.copy(name = name.trim(), marker = marker.trim(),
                leadMinutes = leadNumber, reminderText = reminder.trim(), reminderLeadMinutes = reminderNumber,
                calendarIds = selectedCalendars.toSet(), hiddenPackages = packages.toSet(), hideMinutes = duration)
            val message = edited.validationError()
            if (message == null) onSave(edited)
            else {
                // Keep marker validation in core, including support for non-Latin letters.
                val field = when {
                    edited.name.isBlank() -> RuleField.Name
                    edited.copy(marker = "#focus").validationError() != message -> RuleField.Marker
                    edited.reminderLeadMinutes !in 0..1440 -> RuleField.ReminderOffset
                    edited.leadMinutes !in 0..1440 -> RuleField.SnoozeOffset
                    edited.hideMinutes != null && edited.hideMinutes !in 1..MAX_SNOOZE_MINUTES -> RuleField.Duration
                    else -> RuleField.Reminder
                }
                issue = RuleError(field, message)
            }
        }) { Text(if (busy) "Saving…" else "Save rule") }
        if (isExisting) TextButton(onClick = { confirmDelete = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Delete rule", color = MaterialTheme.colorScheme.error) }
    }
    when (picker) {
        "calendars" -> SelectionDialog("Choose calendars", "Leave all unchecked to match every visible synced calendar.",
            calendars.map { Choice(it.id.toString(), "${it.name} · ${it.account}") }, selectedCalendars.map { it.toString() }.toSet(),
            onChange = { selectedCalendars = it.map(String::toLong) }, onDone = { picker = null })
        "apps" -> {
            val apps by produceState<List<InstalledApp>?>(null, context) {
                value = withContext(Dispatchers.IO) { readApps(context) }
            }
            SelectionDialog("Choose apps to snooze",
                if (apps == null) "Loading apps…" else "Select apps whose notifications you can safely delay.",
                apps.orEmpty().map { Choice(it.packageName, it.label) }, packages.toSet(),
                onChange = { packages = it.toList(); issue = null }, onDone = { picker = null })
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete this rule?") },
        text = { Text("Future actions stop. Existing notification snoozes keep their original timer.", Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep rule") } })
}

// Keep long labels out of the outline and scroll the label, value and validation message together.
@Composable
private fun FormField(label: String, value: String, onChange: (String) -> Unit, numeric: Boolean,
    multiline: Boolean, hint: String?, problem: RuleError?) {
    val reveal = remember { BringIntoViewRequester() }
    Column(Modifier.bringIntoViewRequester(reveal), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(value, onChange, singleLine = !multiline, isError = problem != null,
            keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                if (problem != null) error(problem.message)
            })
        if (problem != null) Text(problem.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        else if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    LaunchedEffect(problem) { if (problem != null) reveal.bringIntoView() }
}

private data class Choice(val id: String, val label: String)
@Composable
private fun SelectionDialog(title: String, detail: String, choices: List<Choice>, selected: Set<String>,
    onChange: (Set<String>) -> Unit, onDone: () -> Unit) {
    var search by remember { mutableStateOf("") }
    SettingsPanel(title, onDone) {
        LazyColumn(contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(detail, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    label = { Text("Search") }, singleLine = true)
                FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onChange(emptySet()) }) { Text("Clear selection") }
                    Text("${selected.size} selected", style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
            }
            items(choices.filter { it.label.contains(search, ignoreCase = true) }, key = { it.id }) { choice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(choice.id in selected, { checked -> onChange(if (checked) selected + choice.id else selected - choice.id) },
                        modifier = Modifier.semantics { contentDescription = choice.label })
                    Text(choice.label, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (choices.isEmpty()) item { Text("No items found. Check access and calendar sync in Setup.") }
        }
    }
}

private fun readAccess(context: Context): Access {
    val notifications = context.getSystemService(NotificationManager::class.java)
    return Access(context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED,
        context.quietApp.automation.reminders.access(),
        notifications.isNotificationListenerAccessGranted(ComponentName(context, QuietNotificationListener::class.java)),
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
}

private fun readApps(context: Context): List<InstalledApp> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return context.packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        .filter { it.activityInfo.packageName != context.packageName }
        .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(context.packageManager).toString()) }
        .distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
}
private fun ruleSummary(rule: Rule) = buildList {
    if (!rule.hasActions) add("Set a reminder or choose apps to snooze")
    if (rule.reminderText.isNotBlank()) add("Reminder ${rule.reminderLeadMinutes} min before")
    if (rule.hiddenPackages.isNotEmpty()) add("Snooze ${rule.hiddenPackages.size} app(s)")
}.joinToString(" · ")
@Composable
private fun formatTime(millis: Long): String {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(millis).atZone(zone).format(DateTimeFormatter.ofPattern("EEE, MMM d"))
    return "$day · ${LocalCalendarTime.current.calendarClock(millis, zone)}"
}
