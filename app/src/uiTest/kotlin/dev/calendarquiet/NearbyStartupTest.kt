package dev.calendarquiet

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.UserManager
import kotlinx.coroutines.runBlocking
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NearbyStartupTest {
    private val app get() = RuntimeEnvironment.getApplication().quietApp

    // Robolectric resolves manifest filters but only dispatches to registered instances.
    // Inspect the service request without opening any sockets.
    private fun send(action: String = Intent.ACTION_BOOT_COMPLETED): Intent? {
        val receiver = NearbyStartupReceiver()
        val entry = app.packageManager.queryBroadcastReceivers(Intent(action), 0)
            .singleOrNull { it.activityInfo.name == receiver.javaClass.name }
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED)
            assertFalse(requireNotNull(entry).activityInfo.exported)
        else assertNull(entry)
        app.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        try {
            app.sendBroadcast(Intent(action).setPackage(app.packageName))
            shadowOf(Looper.getMainLooper()).idle()
            runBlocking(app.nearbyDispatcher) {} // Drain the receiver's serialized work.
            assertNull(shadowOf(app).nextStartedActivity)
            return shadowOf(app).nextStartedService
        } finally { app.unregisterReceiver(receiver) }
    }

    private fun approvedProfile() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val key = HeldCertificate.Builder().commonName("Test").ecdsa256().build()
        val peer = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 1 })
        app.noBackupFilesDir.resolve("nearby.pem").writeText(key.certificatePem() + key.privateKeyPkcs8Pem())
        app.noBackupFilesDir.resolve("nearby.properties").writeText("enabled=true\npeer.$peer=Phone\n")
    }

    @Test fun onlyUnlockedBootAndAppUpdateCanRestoreApprovedSync() {
        approvedProfile()
        val startup = NearbyStartup(app)
        assertNull(send())
        startup.enabled = true
        assertNull(send(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertNull(send(Intent.ACTION_USER_UNLOCKED))
        assertNull(send(Intent.ACTION_TIME_CHANGED))
        val users = shadowOf(app.getSystemService(UserManager::class.java))
        users.setUserUnlocked(false)
        assertNull(send())
        users.setUserUnlocked(true)
        for (action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            val request = requireNotNull(send(action))
            assertEquals(NearbyService::class.java.name, request.component?.className)
            assertEquals("dev.calendarquiet.RESTORE_NEARBY", request.action)
        }
        startup.enabled = false
        assertNull(send())
        startup.enabled = true
        app.noBackupFilesDir.resolve("nearby.properties").writeText("enabled=true\n")
        assertNull(send())
    }

    @Test fun startupNeedsVisibleNotificationsAndBackgroundAccess() {
        approvedProfile()
        NearbyStartup(app).enabled = true
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertNull(send())
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val activity = shadowOf(app.getSystemService(ActivityManager::class.java))
        activity.setBackgroundRestricted(true)
        assertNull(send())
        activity.setBackgroundRestricted(false)
        assertNotNull(send())
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(NearbyService.CHANNEL, "Nearby devices", NotificationManager.IMPORTANCE_NONE))
        assertNull(send())
    }

    @Test fun staleRestoreStopsAndCannotRestartAsManualSync() {
        val controller = Robolectric.buildService(NearbyService::class.java).create()
        val service = controller.get()
        val restore = Intent("dev.calendarquiet.RESTORE_NEARBY")
        try {
            val result = service.onStartCommand(restore, Service.START_FLAG_REDELIVERY, 7)
            runBlocking(app.nearbyDispatcher) {}
            assertEquals(7, shadowOf(service).stopSelfId)
            assertEquals(Service.START_REDELIVER_INTENT, result)
            assertNull(shadowOf(app).nextStartedActivity)
        } finally {
            controller.destroy()
            runBlocking(app.nearbyDispatcher) {}
        }
    }
}
