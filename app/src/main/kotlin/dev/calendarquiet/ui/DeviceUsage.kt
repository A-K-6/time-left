package dev.calendarquiet.ui

import android.app.AppOpsManager
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.UsageHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

internal data class Report(val screen: Long?, val apps: List<Pair<String, Long>>)

internal fun readUsage(context: Context, date: LocalDate): Report {
    val zone = ZoneId.systemDefault()
    fun midnight(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()
    val start = midnight(date)
    val end = minOf(System.currentTimeMillis(), midnight(date.plusDays(1)))
    val records = context.getSystemService(UsageStatsManager::class.java)
        .queryEvents(midnight(date.minusDays(1)), end) ?: error("No history")
    val screen = UsageHistory(start, end)
    val apps = UsageHistory(start, end)
    val event = Event()
    while (records.hasNextEvent()) {
        records.getNextEvent(event)
        val time = event.timeStamp
        when (event.eventType) {
            Event.SCREEN_INTERACTIVE -> screen.transition("screen", time, true)
            Event.SCREEN_NON_INTERACTIVE, Event.DEVICE_SHUTDOWN, Event.DEVICE_STARTUP -> {
                screen.closeAll(time)
                apps.closeAll(time)
            }
            Event.ACTIVITY_RESUMED -> apps.transition(event.packageName, time, true)
            Event.ACTIVITY_PAUSED -> apps.transition(event.packageName, time, false)
        }
    }
    val pm = context.packageManager
    return Report(screen.totals()["screen"], apps.totals().entries.sortedByDescending { it.value }.map { (id, ms) ->
        val name = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(id, 0)).toString() }.getOrDefault(id)
        name to ms
    })
}

private fun duration(ms: Long): String {
    val minutes = ms / MINUTE
    return when {
        minutes == 0L -> "<1 min"
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}

@Composable
internal fun DeviceUsage(context: Context, date: LocalDate, revision: Int) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val foreground = rememberUiStarted(context)
    var refresh by remember { mutableIntStateOf(0) }
    val allowed = remember(foreground, revision, expanded, refresh) {
        expanded && foreground && context.getSystemService(AppOpsManager::class.java)
            .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }
    var report by remember(date, revision, allowed) { mutableStateOf<Result<Report>?>(null) }
    LaunchedEffect(date, revision, allowed, refresh) {
        if (!allowed) return@LaunchedEffect
        context.uiLifecycle().withVisibleUi {
            report = withContext(Dispatchers.IO) { runCatching { readUsage(context, date) } }
            if (date == LocalDate.now()) {
                delay(MINUTE)
                refresh++
            }
        }
    }
    var unavailable by remember { mutableStateOf(false) }
    OutlinedCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Device usage", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Hide" else "View") }
            }
            if (!expanded || !foreground) return@Column
            if (!allowed) {
                Text("Allow Usage Access to read Android’s existing history. No background tracking or saved usage logs.")
                TextButton(onClick = {
                    unavailable = runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }.isFailure
                }) { Text("Open Usage Access") }
                if (unavailable) Text("Open Special app access in Settings and select Usage access.")
                return@Column
            }
            val result = report
            val data = result?.getOrNull()
            Text("Activity on $date", style = MaterialTheme.typography.labelLarge)
            when {
                result == null -> Text("Reading device history…")
                data == null -> Text("Android usage history is unavailable.")
                data.screen == null && data.apps.isEmpty() -> Text("No history available for this day.")
                else -> {
                    data.screen?.let { Text("Screen on · " + duration(it), style = MaterialTheme.typography.titleLarge) }
                    Text("Foreground apps · Android retains recent events only. Times may be partial or overlap.",
                        style = MaterialTheme.typography.bodySmall)
                    data.apps.take(10).forEach { (name, ms) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(name, Modifier.weight(1f))
                            Text(duration(ms))
                        }
                    }
                }
            }
        }
    }
}
