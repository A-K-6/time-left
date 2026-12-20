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
import androidx.compose.ui.res.painterResource
import dev.calendarquiet.R
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.ScreenDay
import dev.calendarquiet.core.ScreenTime
import dev.calendarquiet.core.UsageItem
import dev.calendarquiet.quietApp
import dev.calendarquiet.usage.AndroidUsage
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
    val options: UsageOptions, val preview: Boolean
)

private fun loadReview(context: Context, date: LocalDate, preview: Boolean): Review {
    val nearby = context.quietApp.timers.nearby
    val log = nearby.screenTime
    val status = AndroidUsage.refresh(context, log)
    val options = UsageOptions(log.monitoring, log.sitesEnabled, log.sitesListening, log.sharing, nearby.enabled, status)
    val once = preview && status.allowed && !log.monitoring
    val reports = log.reports(date).map { day ->
        if (!once || !day.local) return@map day
        val snapshot = readUsage(context, date)
        day.copy(screenMs = snapshot.screen, apps = snapshot.apps,
            distractingMs = snapshot.apps.filter { log.isMarked(it.id, false) }.sumOf { it.ms })
    }
    check(reports.any { it.local })
    fun marks(site: Boolean) = reports.flatMap { if (site) it.sites else it.apps }
        .map { it.id }.filter { log.isMarked(it, site) }.toSet()
    return Review(reports, marks(false), marks(true), options, once)
}

internal class UsageView(
    val expanded: MutableState<Boolean>, val settings: MutableState<Boolean>,
    val device: MutableState<String?>, val sites: MutableState<Boolean>
)

@Composable
internal fun rememberUsageView() = UsageView(
    rememberSaveable { mutableStateOf(false) }, rememberSaveable { mutableStateOf(false) },
    rememberSaveable { mutableStateOf(null) }, rememberSaveable { mutableStateOf(false) }
)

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
            val formatter = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { select(date.minusDays(1)) }, enabled = date > today.minusDays(364),
                    modifier = Modifier.width(48.dp).semantics { contentDescription = "Previous day" },
                    contentPadding = PaddingValues(0.dp)) { Icon(painterResource(R.drawable.ic_earlier_outline), null) }
                TextButton(onClick = chooseDay, modifier = Modifier.weight(1f)) {
                    Text(if (date == today) "Today · ${date.format(formatter)}" else date.format(formatter))
                }
                TextButton(onClick = { select(date.plusDays(1)) }, enabled = date < today,
                    modifier = Modifier.width(48.dp).semantics { contentDescription = "Next day" },
                    contentPadding = PaddingValues(0.dp)) { Icon(painterResource(R.drawable.ic_later_outline), null) }
            }
            UsageReview(context, date, today, revision, view)
        }
    }
}

@Composable
private fun UsageReview(context: Context, date: LocalDate, today: LocalDate, revision: Int, view: UsageView) {
    val app = context.quietApp
    val log = app.timers.nearby.screenTime
    var device by view.device
    var settings by view.settings
    var preview by remember(date, revision) { mutableStateOf(false) }
    var review by remember(date, revision) { mutableStateOf<Result<Review>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(date, revision, refresh, preview, busy) {
        if (busy) return@LaunchedEffect
        while (true) {
            val result = withContext(AndroidUsage.dispatcher) { runCatching { loadReview(app, date, preview) } }
            review = result
            val data = result.getOrNull() ?: break
            val options = data.options
            if (data.preview || !(options.monitoring || options.sharing || options.sites)) break
            delay(if (options.sharing || options.sites) 10_000 else MINUTE)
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
    val chosen = data.reports.firstOrNull { it.deviceId == device }
    val day = chosen ?: data.reports.first { it.local }
    if (device != null && chosen == null && options.sharing)
        UsageHint("No report from the selected device for this day. Showing this device.")
    val localPreview = day.local && data.preview
    if (data.reports.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            data.reports.forEach { report ->
                FilterChip(selected = report == day, onClick = { device = if (report.local) null else report.deviceId },
                    label = { Text(if (report.local) "This device" else report.deviceName) })
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (day.local) "This device" else day.deviceName, style = MaterialTheme.typography.labelLarge)
            UsageHint(when {
                !day.local -> "Shared daily summary"
                localPreview -> "Preview · Only marks are saved"
                !options.monitoring -> "App monitoring off"
                !options.status.allowed -> "Paused · Usage Access needed"
                else -> "App monitoring on"
            })
        }
        OutlinedButton(onClick = { settings = true }) { Text("Manage") }
    }
    if (failed) Text("Couldn’t save your change. Try again.", color = MaterialTheme.colorScheme.error)
    if (day.local) {
        when {
            !options.status.allowed -> UsageAccess(context, options.monitoring)
            !options.monitoring -> TextButton(onClick = { preview = !preview }) {
                Text(if (localPreview) "Close preview" else "Preview Android usage without saving")
            }
            date == today && !options.status.imported -> UsageHint("Couldn’t update today’s Android usage. Saved totals may be incomplete.")
        }
        if (date == today && options.monitoring && options.status.allowed && !options.status.scheduled)
            UsageHint("Background updates unavailable. Open Time Left to refresh.")
        if (options.sharing && data.reports.size == 1) UsageHint("No shared reports for this day.")
        if (!localPreview && date < today.minusDays(29)) UsageHint("Saved screen time covers the last 30 days.")
    }
    if (!localPreview && day.updatedAt > 0) {
        val updated = Instant.ofEpochMilli(day.updatedAt).atZone(ZoneId.systemDefault())
        val label = if (day.local) "Last saved" else "Updated"
        UsageHint("$label ${updated.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT))}")
    }
    ReportDetails(day, data, busy, view, onSites = { settings = true }) { id, site, value ->
        change { mark(id, site, value) }
    }
    if (settings) UsageSettings(context, options, busy, failed, onClose = { settings = false },
        onChange = { action -> preview = false; change(action) },
        onDelete = {
            preview = false
            device = null
            change {
                clear()
                AndroidUsage.reset(app)
            }
        })
}

private fun duration(ms: Long): String {
    val minutes = ms / MINUTE
    return when {
        ms == 0L -> "0 min"
        minutes == 0L -> "<1 min"
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}

@Composable
private fun ReportDetails(day: ScreenDay, data: Review, busy: Boolean, view: UsageView, onSites: () -> Unit,
                          onMark: (String, Boolean, Boolean) -> Unit) {
    var sites by view.sites
    var all by remember(day.deviceId, day.date, sites) { mutableStateOf(false) }
    val options = data.options
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (day.local) "Screen on" else "Screen time", style = MaterialTheme.typography.labelLarge)
            Text(day.screenMs?.let(::duration) ?: "Unavailable", style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.primary)
            HorizontalDivider(color = MaterialTheme.colorScheme.primary.copy(alpha = .2f))
            Text("Distracting apps · " + if (day.apps.isEmpty()) "—" else duration(day.distractingMs),
                style = MaterialTheme.typography.bodyMedium)
            Text("Distracting sites · " + if (day.sites.isEmpty()) "—" else duration(day.distractingSiteMs),
                style = MaterialTheme.typography.bodyMedium)
        }
    }
    UsageHint("Totals may be partial. Split-screen apps can overlap. Site time also counts as browser time.")
    Segments(listOf("Apps", "Sites"), if (sites) 1 else 0, Modifier.fillMaxWidth()) { sites = it == 1 }
    val items = remember(day, sites) { (if (sites) day.sites else day.apps).sortedByDescending { it.ms } }
    val marked = if (sites) data.markedSites else data.markedApps
    if (sites && day.local) {
        UsageHint(when {
            !options.sites -> "Site collection is off. Android Usage Access can’t see URLs."
            options.listening -> "Listening for the browser companion on this device."
            else -> "Browser companion unavailable. Check site settings."
        })
        TextButton(onClick = onSites) { Text("Browser companion settings") }
    }
    if (items.isEmpty()) {
        UsageHint(if (sites) "No site data for this day." else "No app data for this day.")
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
    items.take(5).forEach { row(it) }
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.name, Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content))
                Text(duration(item.ms), style = MaterialTheme.typography.labelLarge,
                    color = if (marked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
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
