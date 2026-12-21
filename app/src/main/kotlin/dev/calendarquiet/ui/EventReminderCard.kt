package dev.calendarquiet.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.calendarquiet.automation.ReminderNotifications.Access
import dev.calendarquiet.core.EventReminders
import dev.calendarquiet.data.EventReminderSettings
import dev.calendarquiet.quietApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EventReminderCard(hasCalendar: Boolean, access: Access, exact: Boolean, reminderError: String?,
    requestAccess: (String) -> Unit) {
    val app = LocalContext.current.quietApp
    val automation = app.automation
    val saved by automation.eventReminders.collectAsState()
    var pending by remember { mutableStateOf<EventReminderSettings?>(null) }
    val settings = pending ?: saved
    var error by remember { mutableStateOf<String?>(null) }
    var tested by remember(access) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    fun update(next: EventReminderSettings) {
        pending = next
        error = null
        tested = false
        // Saving a choice and scheduling its alarm must survive leaving Setup or rotating the phone.
        app.scope.launch(Dispatchers.Main.immediate) {
            try { withContext(Dispatchers.IO) { automation.setEventReminders(next) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Couldn’t save your reminder settings. Try again." }
            finally { pending = null }
        }
    }

    Surface(shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(settings.enabled, enabled = pending == null, role = Role.Switch,
                    onValueChange = { update(settings.copy(enabled = it)) }),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Event reminders", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(settings.enabled, onCheckedChange = null)
            }
            Text("For busy events in your chosen calendars. All-day and declined events are skipped.",
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
            if (!settings.enabled) return@Column

            when {
                !hasCalendar -> Button(onClick = { requestAccess("calendar") }) { Text("Allow calendar access") }
                access == Access.APP_BLOCKED -> Button(onClick = { requestAccess("reminders") }) { Text("Allow notifications") }
                access == Access.CHANNEL_BLOCKED -> {
                    Text("Calendar reminders are turned off in Android.", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { requestAccess("reminder_channel") }) { Text("Open reminder settings") }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EventReminders.leadOptions.forEach { minutes ->
                    FilterChip(selected = settings.leadMinutes == minutes,
                        onClick = { update(settings.copy(leadMinutes = minutes)) }, enabled = pending == null,
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = colors.primary,
                            selectedLabelColor = colors.onPrimary),
                        label = { Text(EventReminders.leadLabel(minutes)) })
                }
            }
            if (!hasCalendar || access != Access.READY) return@Column
            HorizontalDivider()
            if (!exact) {
                Text("Android may delay reminders without precise timing.", style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant)
                TextButton(onClick = { requestAccess("timing") }) { Text("Allow precise timing") }
            }
            reminderError?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = {
                    tested = automation.reminders.test(settings.leadMinutes)
                    error = if (tested) null else "Couldn’t send a test. Check reminder notifications in Android."
                }) { Text("Test reminder") }
                TextButton(onClick = { requestAccess("reminder_channel") }) { Text("Sound & vibration") }
            }
            if (tested) Text("Test sent. Check your notifications.", style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant)
        }
    }
}
