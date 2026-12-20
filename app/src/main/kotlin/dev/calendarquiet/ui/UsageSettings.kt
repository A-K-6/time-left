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
    val sharing: Boolean, val sync: Boolean, val status: AndroidUsage.Status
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
internal fun UsageSettings(context: Context, options: UsageOptions, busy: Boolean, failed: Boolean,
                           onClose: () -> Unit, onChange: (ScreenTime.() -> Unit) -> Unit, onDelete: () -> Unit) {
    var delete by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }
    val app = context.quietApp
    AlertDialog(onDismissRequest = onClose, containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text("Screen time on this device") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (failed) Text("Couldn’t save your change. Try again.", color = MaterialTheme.colorScheme.error)
                Text("Keep daily totals here for 30 days. Each option works independently.",
                    style = MaterialTheme.typography.bodyMedium)
                Setting("Save app and screen time", options.monitoring,
                    !busy && (options.status.allowed || options.monitoring)) { enable ->
                    onChange {
                        enableMonitoring(enable)
                        if (enable) AndroidUsage.refresh(app, this) else AndroidUsage.reset(app)
                    }
                }
                UsageHint("Imports today and yesterday from Android, including time while paused. Updates in the background. Turn off to pause and keep saved days.")
                if (!options.status.allowed) UsageAccess(context, options.monitoring)
                HorizontalDivider()
                Setting("Save sites", options.sites, !busy) { onChange { enableSites(it) } }
                UsageHint("Android doesn’t provide URLs. Connect the Time Left companion in a supported browser, such as Firefox for Android where available. It sends domains and active time to this device while Time Left is running.")
                if (options.sites) {
                    UsageHint(if (options.listening) "Listening on this device. Paste the private token into the companion."
                        else "Not listening. Reopen Time Left or turn sites off and on to issue a new token.")
                    TextButton(onClick = { reveal = true }, enabled = !busy) { Text("Reveal private token") }
                }
                HorizontalDivider()
                Setting("Share screen time", options.sharing, !busy) { onChange { enableSharing(it) } }
                UsageHint("Exchange 7 days of app names, IDs, site domains and time totals with every linked device that also opts in. This includes automatically linked devices. Turning off clears received summaries here.")
                if (!options.sync) UsageHint("Device sync is off. Connect devices separately to exchange summaries.")
                HorizontalDivider()
                TextButton(onClick = { delete = true }, enabled = !busy) {
                    Text("Delete screen time data", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } })
    if (delete) AlertDialog(onDismissRequest = { delete = false }, title = { Text("Delete screen time data?") },
        text = { Text("Stops collection and sharing. Removes saved days, received reports and distracting marks here. Android history and copies on other devices remain.",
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
