package dev.calendarquiet

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.calendarquiet.ui.QuietScreen
import dev.calendarquiet.usage.AndroidUsage
import dev.calendarquiet.usage.ChromeSiteService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var revision by mutableIntStateOf(0)
    private var openTimerRequest by mutableIntStateOf(0)
    private var openCalendarAt by mutableStateOf<Long?>(null)
    private val clockChanges = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) { quietApp.uiCalendars.invalidate(); revision++ }
    }
    private val calendarPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { revision++; refresh() }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { revision++; refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleOpen(intent)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        setContent {
            dev.calendarquiet.ui.TimeLeftTheme {
                QuietScreen(this, revision, ::requestAccess, openTimerRequest, openCalendarAt) { openCalendarAt = null }
            }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpen(intent)
    }

    private fun handleOpen(intent: Intent) {
        when (intent.action) {
            OPEN_TIMER -> { openCalendarAt = null; openTimerRequest++ }
            OPEN_CALENDAR -> {
                val now = System.currentTimeMillis()
                // This activity is exported. Only accept times in the device calendar query window.
                val day = 24 * dev.calendarquiet.core.HOUR
                openCalendarAt = intent.data?.schemeSpecificPart?.toLongOrNull()
                    ?.takeIf { it in (now - day)..(now + 7 * day) } ?: now
            }
        }
    }
    companion object {
        const val OPEN_TIMER = "dev.calendarquiet.OPEN_TIMER"
        const val OPEN_CALENDAR = "dev.calendarquiet.OPEN_CALENDAR"
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(clockChanges, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, android.content.Context.RECEIVER_NOT_EXPORTED)
    }
    override fun onStop() {
        unregisterReceiver(clockChanges)
        super.onStop()
        // Returning always reloads, so retaining extra month windows while hidden
        // provides no benefit. It also invalidates any read finishing after Stop.
        quietApp.uiCalendars.invalidate()
    }

    override fun onResume() {
        // Queue the last confirmed browser interval before the review reloads on the same IO lane.
        ChromeSiteService.pause()
        // The provider may miss a change while paused, even if the activity never stopped.
        quietApp.uiCalendars.invalidate()
        super.onResume()
        revision++
        refresh()
        val app = quietApp
        app.scope.launch(AndroidUsage.dispatcher) {
            runCatching {
                val log = app.timers.nearby.screenTime
                if (log.monitoring) AndroidUsage.refresh(app, log)
            }
        }
    }
    private fun refresh() {
        quietApp.scope.launch { quietApp.automation.reconcile(fromUi = true) }
        quietApp.scope.launch { quietApp.refreshTimerSurfaces(restore = true) }
    }

    private fun requestAccess(kind: String) {
        val prefs = quietApp.automation.store.prefs
        when (kind) {
            "calendar" -> {
                if (checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED ||
                    prefs.getBoolean("calendar_requested", false) && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) {
                    openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } else {
                    prefs.edit().putBoolean("calendar_requested", true).apply()
                    calendarPermission.launch(Manifest.permission.READ_CALENDAR)
                }
            }
            "reminders" -> {
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                    (!prefs.getBoolean("reminders_requested", false) || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
                    prefs.edit().putBoolean("reminders_requested", true).apply()
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            "reminder_channel" -> openSettings(quietApp.automation.reminders.settingsIntent(),
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            "running_channel" -> openSettings(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, dev.calendarquiet.timer.TimerNotifications.RUNNING_CHANNEL))
            "live_updates" -> if (android.os.Build.VERSION.SDK_INT >= 36) {
                openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                    fallback = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            "focus_sound" -> openSettings(dev.calendarquiet.timer.TimerNotifications(this).settingsIntent(dev.calendarquiet.core.TimerKind.FOCUS))
            "break_sound" -> openSettings(dev.calendarquiet.timer.TimerNotifications(this).settingsIntent(dev.calendarquiet.core.TimerKind.BREAK))
            "calendar_timer_sound" -> openSettings(dev.calendarquiet.timer.TimerNotifications(this).settingsIntent(dev.calendarquiet.core.TimerKind.EVENT))
            "alarm_volume" -> openSettings(Intent(Settings.ACTION_SOUND_SETTINGS))
            "calendar_sync" -> openSettings(Intent(Settings.ACTION_SYNC_SETTINGS)
                .putExtra(Settings.EXTRA_AUTHORITIES, arrayOf(android.provider.CalendarContract.AUTHORITY)))
            "sound" -> openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            "dnd_settings" -> openSettings(Intent("android.settings.ZEN_MODE_SETTINGS"))
            "snooze" -> openSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(this, dev.calendarquiet.automation.QuietNotificationListener::class.java).flattenToString()))
            "timing" -> openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            "battery" -> openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }
    private fun openSettings(intent: Intent, fallback: Intent = Intent(Settings.ACTION_SETTINGS)) {
        fun open(page: Intent) = try {
            startActivity(page)
            true
        } catch (_: android.content.ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!open(intent) && !open(fallback))
            Toast.makeText(this, "Open Android Settings to grant this access.", Toast.LENGTH_LONG).show()
    }
}
