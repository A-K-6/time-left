package dev.calendarquiet

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import kotlinx.coroutines.launch

class NearbyService : Service() {
    private var multicast: WifiManager.MulticastLock? = null
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = "local_devices"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "Nearby devices", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(7812, Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_timer)
            .setContentTitle("Time Left · Local sync")
            .setContentText("Looking for paired devices on this network")
            .setContentIntent(open).setOngoing(true).build())
        if (multicast == null) {
            multicast = applicationContext.getSystemService(WifiManager::class.java)
                ?.createMulticastLock("TimeLeft:Nearby")?.apply { acquire() }
        }
        quietApp.scope.launch(quietApp.nearbyDispatcher) {
            runCatching {
                val nearby = quietApp.timers.nearby
                if (nearby.enabled) nearby.start() else stopSelf(startId)
            }.onFailure { stopSelf(startId) }
        }
        return START_STICKY
    }
    override fun onDestroy() {
        multicast?.let { if (it.isHeld) it.release() }
        quietApp.scope.launch(quietApp.nearbyDispatcher) {
            runCatching { quietApp.timers.nearby.close() }
        }
        super.onDestroy()
    }
    companion object {
        fun start(context: Context) {
            context.startForegroundService(Intent(context, NearbyService::class.java))
        }
    }
}
