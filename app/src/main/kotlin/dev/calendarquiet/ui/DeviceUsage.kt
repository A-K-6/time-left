package dev.calendarquiet.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import dev.calendarquiet.R
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import dev.calendarquiet.core.formatUsage
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.ScreenTime
import dev.calendarquiet.core.UsageItem
import dev.calendarquiet.quietApp
import dev.calendarquiet.usage.AndroidUsage
import dev.calendarquiet.usage.UsageSnapshot
import dev.calendarquiet.usage.hasUsageAccess
import dev.calendarquiet.usage.readUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private data class Review(
    val reports: List<ScreenDay>, val markedApps: Set<String>, val markedSites: Set<String>,
    val options: UsageOptions, val snapshot: UsageSnapshot?, val previewError: String?
) {
    val preview get() = snapshot != null
}

private fun loadReview(context: Context, date: LocalDate, preview: Boolean, cached: UsageSnapshot?): Review {
    val nearby = context.quietApp.timers.nearby
    val log = nearby.screenTime
    val status = AndroidUsage.refresh(context, log, passive = true)
    val options = UsageOptions(log.monitoring, log.sitesEnabled, log.sitesListening, log.sharing,
        nearby.enabled, status, log.settingsAvailable)
    val attempt = if (preview && status.allowed) runCatching {
        cached ?: readUsage(context, date)
    } else null
    val snapshot = attempt?.getOrNull()?.takeIf { it.screen != null || it.apps.isNotEmpty() }
    val issue = when {
        attempt == null || snapshot != null -> null
        attempt.isFailure -> "Android history is unavailable."
        else -> "Android returned no events for this day."
    }
    val reports = log.review(date).map { day ->
        if (day.local && snapshot != null) log.preview(day, snapshot.screen, snapshot.apps) else day
    }
    fun marks(site: Boolean) = reports.flatMap { if (site) it.sites else it.apps }
        .map { it.id }.filter { log.isMarked(it, site) }.toSet()
    return Review(reports, marks(false), marks(true), options, snapshot, issue)
}

internal class UsageView(
    val expanded: MutableState<Boolean>, val settings: MutableState<Boolean>,
    val device: MutableState<String?>, val peerDate: MutableState<String?>, val sites: MutableState<Boolean>
)

@Composable
internal fun rememberUsageView(): UsageView {
    val device = rememberSaveable { mutableStateOf<String?>(null) }
    // Keep a sender's date across Hide, backgrounding and layout changes.
    // A different device starts from the date on the local focus calendar.
    val peerDate = rememberSaveable(device.value) { mutableStateOf<String?>(null) }
    return UsageView(rememberSaveable { mutableStateOf(false) }, rememberSaveable { mutableStateOf(false) },
        device, peerDate, rememberSaveable { mutableStateOf(false) })
}

@Composable
internal fun DeviceUsage(context: Context, date: LocalDate, today: LocalDate, revision: Int, view: UsageView,
                        chooseDay: () -> Unit, select: (LocalDate) -> Unit) {
    var expanded by view.expanded
    val visible = rememberUiStarted(context)
    Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Screen time", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    if (!expanded) UsageHint("Apps and sites by day and device")
                }
                FilledTonalButton(onClick = { expanded = !expanded }, shape = MaterialTheme.shapes.medium) { Text(if (expanded) "Hide" else "Review") }
            }
            if (!expanded || !visible) return@Column
            UsageReview(context, date, today, revision, view, chooseDay, select)
        }
    }
}

@Composable
private fun ReviewDate(day: ScreenDay, today: LocalDate, chooseDay: () -> Unit, select: (LocalDate) -> Unit) {
    val date = day.date
    val formatter = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val last = if (day.local) today else maxOf(today, day.availableDates.firstOrNull() ?: today)
    val first = if (day.local) today.minusDays(364)
        else minOf(today.minusDays(6), day.availableDates.lastOrNull() ?: today)
    var menu by remember(day.deviceId, date) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { select(date.minusDays(1)) },
            enabled = date > first,
            modifier = Modifier.width(48.dp).semantics { contentDescription = "Previous day" },
            contentPadding = PaddingValues(0.dp)) { Icon(painterResource(R.drawable.ic_earlier_outline), null) }
        Box(Modifier.weight(1f)) {
            TextButton(onClick = { if (day.local) chooseDay() else menu = true },
                enabled = day.local || day.availableDates.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text(if (day.local && date == today) "Today · ${date.format(formatter)}" else date.format(formatter))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                day.availableDates.forEach { available ->
                    DropdownMenuItem(text = { Text(available.format(formatter)) },
                        onClick = { menu = false; select(available) })
                }
            }
        }
        TextButton(onClick = { select(date.plusDays(1)) }, enabled = date < last,
            modifier = Modifier.width(48.dp).semantics { contentDescription = "Next day" },
            contentPadding = PaddingValues(0.dp)) { Icon(painterResource(R.drawable.ic_later_outline), null) }
    }
}

@Composable
private fun UsageReview(context: Context, localDate: LocalDate, today: LocalDate, revision: Int, view: UsageView,
                        chooseDay: () -> Unit, select: (LocalDate) -> Unit) {
    val app = context.quietApp
    val log = app.timers.nearby.screenTime
    var device by view.device
    // A linked device may already be on tomorrow's date. Never move the local focus calendar there.
    var peerDate by view.peerDate
    val date = peerDate?.let(LocalDate::parse) ?: localDate
    var settings by view.settings
    var preview by rememberSaveable(date, device) { mutableStateOf(false) }
    var review by remember(date, device, revision) { mutableStateOf<Result<Review>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(date, today, device, revision, refresh, preview, busy) {
        if (busy) return@LaunchedEffect
        var historical: UsageSnapshot? = null
        while (true) {
            val result = withContext(AndroidUsage.dispatcher) {
                runCatching { loadReview(app, date, preview && device == null, historical) }
            }
            review = result
            val data = result.getOrNull() ?: break
            val options = data.options
            if (preview && !options.status.allowed) preview = false
            val live = options.sharing || options.sites || preview || (date == today && options.monitoring)
            // Recheck permission while a preview is visible. A closed day needs
            // no further event scan until the user refreshes or returns.
            if (date != today) historical = data.snapshot
            // A second window can grant or revoke access without an activity
            // resume. For a static report just check the app-op, not the history.
            do {
                delay(10_000)
            } while (!live && withContext(AndroidUsage.dispatcher) { app.hasUsageAccess() } == options.status.allowed)
        }
    }
    fun change(action: ScreenTime.() -> Unit) {
        if (busy) return
        busy = true
        failed = false
        // A confirmed change must finish even if the user leaves Progress immediately.
        app.scope.launch(AndroidUsage.dispatcher) {
            val result = runCatching { log.action() }
            withContext(Dispatchers.Main) {
                failed = result.isFailure
                busy = false
                refresh++
            }
        }
    }

    val data = review?.getOrNull()
    if (data == null) {
        if (review == null) UsageHint("Reading screen time…")
        else {
            UsageHint(if (preview) "Android’s history is unavailable." else "Couldn’t open screen time data.")
            TextButton(onClick = { preview = false; refresh++ }) { Text("Retry saved report") }
        }
        return
    }
    val options = data.options
    val day = data.reports.firstOrNull { if (device == null) it.local else it.deviceId == device }
    if (data.reports.size > 1 || device != null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            data.reports.forEach { report ->
                FilterChip(selected = report == day, onClick = {
                    device = if (report.local) null else report.deviceId
                }, label = { Text(report.deviceName) })
            }
        }
    }
    if (day != null) ReviewDate(day, today, chooseDay) {
        if (day.local) select(it) else peerDate = it.toString()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (day != null && data.reports.size == 1)
                Text(day.deviceName, style = MaterialTheme.typography.labelLarge)
            UsageHint(when {
                day == null -> "This shared report is no longer available. Choose another device."
                !day.local -> "Shared daily summary · Dates on that device"
                data.preview && options.monitoring -> "Android preview · Daily saving is on"
                data.preview -> "Android preview · App and screen time aren’t saved"
                !options.monitoring -> "App saving off"
                !options.status.allowed -> "Saving paused · Usage Access needed"
                else -> "Saving app and screen time"
            })
        }
        OutlinedButton(onClick = { settings = true }) { Text("Manage") }
    }
    if (failed) Text("Couldn’t save your change. Try again.", color = MaterialTheme.colorScheme.error)
    if (!options.settingsAvailable) UsageHint("Couldn’t read recording settings. Open Manage to delete screen time data.")
    if (day != null && (day.updatedAt > 0 || data.preview)) ReportTotals(day, options.settingsAvailable)
    if (day?.local == true) {
        if (!options.status.allowed) UsageAccess(context, options.monitoring)
        else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { preview = !preview }) {
                    Text(if (preview) "Close preview" else "Preview Android history")
                }
                if (options.monitoring || preview) TextButton(enabled = !busy, onClick = {
                    change { AndroidUsage.refresh(app, this) }
                }) { Text("Refresh") }
            }
            if (!options.monitoring && !preview && day.updatedAt == 0L && !day.unreadable) UsageHint("Preview without saving, or turn on daily saving in Manage.")
            data.previewError?.let { UsageHint(it + if (day.updatedAt > 0) " Showing saved totals." else "") }
        }
        if (options.monitoring && options.status.allowed && !preview && !day.unreadable) {
            val result = when (date) {
                today -> options.status.today
                today.minusDays(1) -> options.status.yesterday
                else -> null
            }
            when (result) {
                AndroidUsage.Import.FAILED -> UsageHint("Couldn’t read Android history for this day. Try Refresh.")
                AndroidUsage.Import.EMPTY -> UsageHint("Android returned no events for this day." +
                    if (day.updatedAt > 0) " Showing saved totals." else "")
                AndroidUsage.Import.INCOMPLETE -> UsageHint("Android returned incomplete history. Showing saved totals.")
                else -> Unit
            }
            if (date == today && !options.status.scheduled) UsageHint("Background updates unavailable. Open Time Left to refresh.")
        }
        if (options.sharing && data.reports.size == 1) UsageHint("Waiting for shared reports. Both devices must allow sharing.")
        if (!data.preview && date < today.minusDays(29)) UsageHint("Saved screen time covers the last 30 days.")
    }
    if (day != null) {
        if (day.unreadable) UsageHint(if (day.local) "Couldn’t read this saved day."
            else "Couldn’t read this shared report. Reconnect the device.")
        if (!data.preview && day.updatedAt > 0) {
            val updated = Instant.ofEpochMilli(day.updatedAt).atZone(ZoneId.systemDefault())
            val label = if (day.local) "Last saved" else "Updated"
            UsageHint("$label ${updated.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT))}")
        }
        if (day.updatedAt > 0 || data.preview) {
            ReportDetails(day, data, busy || !options.settingsAvailable, view, onSites = { settings = true }) { id, site, value ->
                change { mark(id, site, value) }
            }
        } else if (!day.unreadable) {
            UsageHint(if (day.local) "No saved report for this day." else "No shared report for this day.")
            day.availableDates.firstOrNull()?.let { latest ->
                TextButton(onClick = { peerDate = latest.toString() }) {
                    Text("Latest report · ${latest.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))}")
                }
            }
            if (day.local && options.sites) UsageHint(if (options.listening) "Waiting for the browser companion."
                else "Site listener unavailable. Retry in Manage.")
        }
    }
    if (settings) UsageSettings(context, options, busy, failed, onClose = { settings = false },
        onChange = { action -> preview = false; change(action) },
        onDelete = {
            preview = false
            device = null
            change {
                try {
                    clear()
                } finally {
                    // Clearing controls can succeed even when a report cannot be removed.
                    if (!monitoring) AndroidUsage.reset(app)
                }
            }
        })
}

@Composable
private fun ReportTotals(day: ScreenDay, marksAvailable: Boolean) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (day.local) "Screen on" else "Screen time", style = MaterialTheme.typography.labelLarge)
            Text(day.screenMs?.let(::formatUsage) ?: "Unavailable", style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.primary)
            HorizontalDivider(color = MaterialTheme.colorScheme.primary.copy(alpha = .2f))
            Text("Distracting apps · " + if (!marksAvailable || day.apps.isEmpty()) "—" else formatUsage(day.distractingMs),
                style = MaterialTheme.typography.bodyMedium)
            Text("Distracting sites · " + if (!marksAvailable || day.sites.isEmpty()) "—" else formatUsage(day.distractingSiteMs),
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ReportDetails(day: ScreenDay, data: Review, busy: Boolean, view: UsageView, onSites: () -> Unit,
                          onMark: (String, Boolean, Boolean) -> Unit) {
    var sites by view.sites
    var all by remember(day.deviceId, day.date, sites) { mutableStateOf(false) }
    val options = data.options
    UsageHint("Marked app times are added, including split-screen overlaps. Sites can overlap browser time. Totals may be partial.")
    Segments(listOf("Apps", "Sites"), if (sites) 1 else 0, Modifier.fillMaxWidth()) { sites = it == 1 }
    val items = remember(day, sites) { (if (sites) day.sites else day.apps).sortedByDescending { it.ms } }
    val marked = if (sites) data.markedSites else data.markedApps
    if (sites && day.local) {
        if (options.sites) {
            UsageHint(if (options.listening) "Listening for the Firefox extension on this device."
                else "Site listener unavailable. Check site settings.")
            TextButton(onClick = onSites) { Text("Firefox extension settings") }
        } else {
            ChromeUsage(androidx.compose.ui.platform.LocalContext.current)
        }
    }
    if (items.isEmpty()) {
        if (!sites || !day.local || options.sites) {
            UsageHint(if (sites) "No site data for this day." else "No app data for this day.")
        }
        return
    }
    val duplicates = remember(items) { items.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys }
    val label = if (sites) "sites" else "apps"
    val row = @Composable { item: UsageItem ->
        UsageRow(item, items.first().ms, item.name in duplicates, item.id in marked, busy) {
            onMark(item.id, sites, it)
        }
    }
    UsageHint("Mark distracting $label. Bars compare time with the top entry.")
    items.take(5).forEach { item -> key(item.id) { row(item) } }
    if (items.size > 5) TextButton(onClick = { all = true }) { Text("Show all ${items.size} $label") }
    if (all) AlertDialog(onDismissRequest = { all = false }, title = { Text("All $label") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { UsageHint("Mark distracting $label.") }
                items(items, key = { it.id }) { row(it) }
            }
        }, confirmButton = { TextButton(onClick = { all = false }) { Text("Done") } })
}

@Composable
private fun UsageRow(item: UsageItem, max: Long, duplicate: Boolean, marked: Boolean, busy: Boolean,
                     onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value = marked, enabled = !busy, role = Role.Checkbox, onValueChange = onChange)
        .semantics { stateDescription = if (marked) "Distracting" else "Not marked as distracting" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val nameStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content)
            val color = if (marked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth < 212.dp * LocalDensity.current.fontScale) {
                    Column {
                        Text(item.name, Modifier.fillMaxWidth(), style = nameStyle)
                        Text(formatUsage(item.ms), style = MaterialTheme.typography.labelLarge, color = color)
                    }
                } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.name, Modifier.weight(1f), style = nameStyle)
                    Text(formatUsage(item.ms), style = MaterialTheme.typography.labelLarge, color = color)
                }
            }
            if (duplicate) UsageHint(item.id)
            LinearProgressIndicator(progress = { item.ms.toFloat() / max.coerceAtLeast(1L) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clearAndSetSemantics { }, drawStopIndicator = {},
                color = if (marked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outlineVariant)
        }
        Checkbox(checked = marked, enabled = !busy, onCheckedChange = null)
    }
}

@Composable
internal fun UsageHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
