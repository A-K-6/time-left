package dev.calendarquiet

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.UserManager
import android.util.Log
import androidx.core.content.edit
import dev.calendarquiet.core.hasApprovedSync
import kotlinx.coroutines.launch

internal enum class StartupRestriction { NOTIFICATIONS, BATTERY }

internal class NearbyStartup(private val context: Context) {
    private val prefs get() = context.getSharedPreferences("nearby_startup", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) { prefs.edit { putBoolean("enabled", value) } }

    fun restriction(): StartupRestriction? {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
            !manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(NearbyService.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE)
            return StartupRestriction.NOTIFICATIONS
        if (context.getSystemService(ActivityManager::class.java).isBackgroundRestricted)
            return StartupRestriction.BATTERY
        return null
    }

    fun canRestore(): Boolean = context.getSystemService(UserManager::class.java).isUserUnlocked &&
        enabled && restriction() == null && hasApprovedSync(context.noBackupFilesDir)
}

class NearbyStartupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val app = context.quietApp
        app.scope.launch(app.nearbyDispatcher) {
            try {
                if (NearbyStartup(app).canRestore() && app.timers.nearby.status().id == null)
                    NearbyService.start(app, restore = true)
            } catch (_: Exception) {
                // Android can withdraw the background start exemption. Opening the app retries.
                Log.w("TimeLeft", "Could not resume device sync. Open Time Left to retry.")
            } finally { pending.finish() }
        }
    }
}
