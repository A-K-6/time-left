package dev.calendarquiet.ui

import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.calendarquiet.timer.FocusWidget
import dev.calendarquiet.timer.TimerNotifications
import dev.calendarquiet.timer.TimerWidget

@Composable
internal fun TimerSurfacesDialog(
    context: Context, ongoing: Boolean, allowed: Boolean, busy: Boolean, syncEnabled: Boolean,
    revision: Int, onSet: (Boolean) -> Unit, onRequest: (String) -> Unit, onDismiss: () -> Unit,
) {
    val manager = context.getSystemService(NotificationManager::class.java)
    val blocked = remember(revision, allowed) {
        manager.getNotificationChannel(TimerNotifications.RUNNING_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
    }
    val live = remember(revision, allowed) {
        if (allowed && android.os.Build.VERSION.SDK_INT >= 36) {
            runCatching { manager.canPostPromotedNotifications() }.getOrNull()
        } else null
    }
    val widgets = AppWidgetManager.getInstance(context)
    var manual by remember { mutableStateOf(!widgets.isRequestPinAppWidgetSupported) }
    fun pin(type: Class<out TimerWidget>) {
        val accepted = try {
            widgets.requestPinAppWidget(ComponentName(context, type), null, null)
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!accepted) manual = true
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Outside the app") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(ongoing, enabled = !busy, role = Role.Switch, onValueChange = onSet)
                    .semantics { contentDescription = "Show ongoing timer" },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Show ongoing timer", Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleMedium)
                    Switch(checked = ongoing, enabled = !busy, onCheckedChange = null)
                }
                Text("Keep the countdown and controls in notifications while running or paused. Turning this off leaves start and finish cues unchanged.")
                if (!allowed) {
                    Text("Notifications are off for Time Left.", color = MaterialTheme.colorScheme.tertiary)
                    FilledTonalButton(onClick = { onRequest("reminders") }) { Text("Allow notifications") }
                } else if (ongoing && blocked) {
                    Text("Android has muted the running timer channel.", color = MaterialTheme.colorScheme.tertiary)
                    FilledTonalButton(onClick = { onRequest("running_channel") }) { Text("Running timer settings") }
                } else if (ongoing && live != null) {
                    Text(if (live) "Live Updates are allowed. Your phone decides where to show the timer."
                        else "Android Live Updates are off. The notification still works.", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { onRequest("live_updates") }) { Text("Live Update settings") }
                }
                if (syncEnabled) Text("Nearby sync has its own notification.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("Home screen widgets", style = MaterialTheme.typography.titleMedium)
                Text("Quick focus has one button. Make Timer controls wider and taller for a focus + rest plan (25 + 15 by default) or +1 min.")
                if (manual) {
                    Text("Choose Time Left in your home screen’s widget picker.", color = MaterialTheme.colorScheme.primary)
                } else {
                    FilledTonalButton(onClick = { pin(TimerWidget::class.java) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Add timer controls")
                    }
                    OutlinedButton(onClick = { pin(FocusWidget::class.java) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Add quick focus")
                    }
                }
                Text("Widgets stay visible when idle and hide private names. Remove them from your home screen at any time.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}
