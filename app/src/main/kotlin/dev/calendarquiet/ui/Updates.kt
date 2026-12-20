package dev.calendarquiet.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.Platform
import dev.calendarquiet.core.ReleaseChecks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal class Updates(context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    val version = context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0)).versionName.orEmpty()
    var checks by mutableStateOf(ReleaseChecks.load { prefs.getString(it, null) })
        private set
    val offer get() = checks.offerFor(version)

    fun save(value: ReleaseChecks) {
        prefs.edit { value.properties().forEach { (key, text) -> putString(key, text) } }
        checks = value
    }
}

@Composable
internal fun UpdateChecks(context: Context, updates: Updates) {
    val lifecycle = context.uiLifecycle()
    LaunchedEffect(updates, updates.checks.enabled) {
        if (!updates.checks.enabled) return@LaunchedEffect
        lifecycle.withVisibleUi {
            while (true) {
                val before = updates.checks
                val now = System.currentTimeMillis()
                if (before.due(now)) {
                    val result = withContext(Dispatchers.IO) { before.check(Platform.ANDROID, now) }
                    if (updates.checks === before) updates.save(result)
                }
                delay(HOUR)
            }
        }
    }
}

@Composable
internal fun UpdateCard(updates: Updates) {
    val context = LocalContext.current
    val checks = updates.checks
    var browserError by remember { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("App updates · " + updates.version, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(checked = checks.enabled, onCheckedChange = { updates.save(ReleaseChecks(enabled = it)) },
                    modifier = Modifier.semantics { contentDescription = "Check GitHub for updates" })
            }
            Text("Check GitHub daily while the app is open. GitHub sees your IP address. No personal records are sent. You choose when to download and install.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (checks.failed) Text("Couldn’t check GitHub. We’ll retry later.")
            val offer = updates.offer
            if (offer != null) {
                TextButton(onClick = {
                    browserError = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, offer.page.toUri())) }.isFailure
                }) { Text("View " + offer.version + " on GitHub") }
                if (browserError) Text(offer.page)
            } else if (checks.enabled && !checks.failed) {
                Text(if (checks.latest == null) "Checking…" else "Up to date")
            }
        }
    }
}
