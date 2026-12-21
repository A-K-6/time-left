package dev.calendarquiet.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.calendarquiet.core.ScreenTime
import dev.calendarquiet.quietApp
import dev.calendarquiet.usage.AndroidUsage
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class UsageOptions(
    val monitoring: Boolean, val sites: Boolean, val listening: Boolean,
    val sharing: Boolean, val sync: Boolean, val status: AndroidUsage.Status, val settingsAvailable: Boolean
)

@Composable
internal fun UsageAccess(context: Context, monitoring: Boolean) {
    var unavailable by remember { mutableStateOf(false) }
    UsageHint(if (monitoring) "Restoring Usage Access resumes saving today’s and yesterday’s app and screen time."
        else "Allow Usage Access for Time Left to read recent Android history. Saving stays off until you enable it.")
    TextButton(onClick = {
        unavailable = runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }.isFailure
    }) { Text("Open Usage Access") }
    if (unavailable) UsageHint("Open Special app access in Settings and select Usage access.")
}

@Composable
internal fun ChromeUsage(context: Context) {
    var unavailable by remember { mutableStateOf(false) }
    UsageHint("On supported devices, choose Show sites under Chrome in Digital Wellbeing. Website times stay in Android’s report.")
    if (unavailable) {
        UsageHint("Open Settings → Digital Wellbeing → Dashboard → Chrome. Some devices don’t offer site time.")
    } else {
        TextButton(onClick = {
            val intent = Intent(Settings.ACTION_APP_USAGE_SETTINGS)
                .putExtra(Intent.EXTRA_PACKAGE_NAME, "com.android.chrome")
            unavailable = runCatching { context.startActivity(intent) }.isFailure
        }) { Text("Open Chrome usage") }
    }
}

@Composable
internal fun UsageSettings(context: Context, options: UsageOptions, busy: Boolean, failed: Boolean,
                           onClose: () -> Unit, onChange: (ScreenTime.() -> Unit) -> Unit, onDelete: () -> Unit) {
    var delete by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }
    var showExtension by remember { mutableStateOf(options.sites) }
    val app = context.quietApp
    val editable = !busy && options.settingsAvailable
    SettingsPanel("Screen time on this device", onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (failed) Text("Couldn’t save your change. Try again.", color = MaterialTheme.colorScheme.error)
            if (!options.settingsAvailable) {
                Text("Couldn’t read these settings. Try reopening Time Left. If that fails, you can delete screen time data below.",
                    color = MaterialTheme.colorScheme.error)
            } else Text("Keep daily totals here for 30 days. Each option works independently.",
                style = MaterialTheme.typography.bodyMedium)
            Setting("Save app and screen time", options.monitoring,
                editable && (options.status.allowed || options.monitoring)) { enable ->
                onChange {
                    enableMonitoring(enable)
                    if (enable) AndroidUsage.refresh(app, this) else AndroidUsage.reset(app)
                }
            }
            UsageHint("Imports today and yesterday, including time while paused. Changing time zones can move saved visits to an earlier date. Turn off to pause updates and keep saved days.")
            if (!options.status.allowed && options.settingsAvailable) UsageAccess(context, options.monitoring)
            HorizontalDivider()
            Text("Website time", style = MaterialTheme.typography.titleMedium)
            ChromeUsage(context)
            if (!showExtension && !options.sites) {
                TextButton(onClick = { showExtension = true }) { Text("Optional Firefox extension") }
            } else {
                Setting("Save sites from Firefox", options.sites, editable) { onChange { enableSites(it) } }
                UsageHint("Requires the experimental Firefox extension. It sends domains, durations and end times while Time Left is running. Pause it in each profile to stop timing.")
            }
            if (options.sites) {
                if (options.listening) UsageHint("Listening on this device. Paste the private token into the companion.")
                else {
                    UsageHint("Can’t start the listener. Close any other copy of Time Left and retry to keep the same token.")
                    TextButton(onClick = { onChange { enableSites(true) } }, enabled = editable) { Text("Retry listener") }
                }
                TextButton(onClick = { reveal = true }, enabled = editable) { Text("Reveal private token") }
            }
            HorizontalDivider()
            Setting("Share screen time", options.sharing, editable) { onChange { enableSharing(it) } }
            UsageHint("Exchange 7 days of app names, IDs, site domains and time totals with every linked device that also opts in. This includes automatically linked devices. Turning off clears received summaries here.")
            if (!options.sync) UsageHint("Device sync is off. Connect devices separately to exchange summaries.")
            HorizontalDivider()
            TextButton(onClick = { delete = true }, enabled = !busy) {
                Text("Delete screen time data", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (delete) AlertDialog(onDismissRequest = { delete = false }, title = { Text("Delete screen time data?") },
        text = { Text("Stops saving and sharing here. Deletes reports, marks and the browser code. To stop browser timing, choose Turn off and forget token in each profile. Android history and copies on other devices remain.",
            Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { delete = false; onDelete() }) {
            Text("Delete", color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { delete = false }) { Text("Cancel") } })
    if (reveal && options.sites) TokenDialog(context) { reveal = false }
}

@Composable
private fun Setting(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun TokenDialog(context: Context, close: () -> Unit) {
    var token by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        token = withContext(AndroidUsage.dispatcher) {
            runCatching { context.quietApp.timers.nearby.screenTime.siteToken }.getOrDefault("")
        }
        delay(60_000)
        close()
    }
    AlertDialog(onDismissRequest = close, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text("Private browser token") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Only paste this into your Time Left companion. Anyone with this token on this device could submit site activity.")
                Text(token?.ifBlank { "Token unavailable" } ?: "Loading…", fontFamily = FontFamily.Monospace)
                if (failed) Text("Couldn’t copy the token.", color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = {
            TextButton(enabled = !token.isNullOrEmpty(), onClick = {
                failed = runCatching {
                    val clip = ClipData.newPlainText("Private browser token", token)
                    clip.description.extras = PersistableBundle().apply {
                        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                    }
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                }.isFailure
                if (!failed) close()
            }) { Text("Copy token") }
        }, dismissButton = { TextButton(onClick = close) { Text("Hide") } })
}
