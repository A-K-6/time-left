package dev.calendarquiet

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import kotlinx.coroutines.launch

class NearbyService : Service() {
    private var foreground = false
    private var multicast: WifiManager.MulticastLock? = null
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android requires prompt promotion even if consent changed while the start was queued.
        val restore = intent?.action == RESTORE
        if (!foreground || !restore) {
            try {
                showNotification()
                foreground = true
            } catch (_: RuntimeException) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
        quietApp.scope.launch(quietApp.nearbyDispatcher) {
            runCatching {
                val nearby = quietApp.timers.nearby
                if (restore) {
                    val status = nearby.status()
                    if (status.id != null) return@launch // Already running, possibly started manually.
                    if (status.devices.isEmpty() || !NearbyStartup(this@NearbyService).canRestore())
                        return@launch stopSelf(startId)
                }
                if (!nearby.enabled) return@launch stopSelf(startId)
                if (multicast == null) {
                    multicast = applicationContext.getSystemService(WifiManager::class.java)
                        ?.createMulticastLock("TimeLeft:Nearby")?.apply { acquire() }
                }
                nearby.start()
            }.onFailure { stopSelf(startId) }
        }
        // Preserve the automatic request on process restart so it cannot bypass opt-out.
        return if (restore) START_REDELIVER_INTENT else START_STICKY
    }

    private fun showNotification() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Nearby devices", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(7812, Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_timer)
            .setContentTitle("Time Left · Device sync")
            .setContentText("Keeping your paired devices in sync")
            .setContentIntent(open).setOngoing(true).build())
    }

    override fun onDestroy() {
        quietApp.scope.launch(quietApp.nearbyDispatcher) {
            multicast?.let { if (it.isHeld) it.release() }
            runCatching { quietApp.timers.nearby.close() }
        }
        super.onDestroy()
    }
    companion object {
        internal const val CHANNEL = "local_devices"
        private const val RESTORE = "dev.calendarquiet.RESTORE_NEARBY"

        fun start(context: Context, restore: Boolean = false) {
            val intent = Intent(context, NearbyService::class.java)
            if (restore) intent.action = RESTORE
            context.startForegroundService(intent)
        }
    }
}
