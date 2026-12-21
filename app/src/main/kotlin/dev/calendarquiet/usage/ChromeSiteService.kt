package dev.calendarquiet.usage

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import dev.calendarquiet.core.SiteSamples
import dev.calendarquiet.quietApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime

private val chromeSigner = "f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"
    .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

internal fun Context.supportedChrome() = supportedChromeVersion() != null

private fun Context.supportedChromeVersion(): Int? = runCatching {
    val info = packageManager.getPackageInfo(CHROME, PackageManager.PackageInfoFlags.of(0))
    // Review the shortcut providers, translations and tablet controls before widening this range.
    info.versionName?.substringBefore('.')?.toIntOrNull()?.takeIf {
        it in 133..160 && info.applicationInfo?.enabled == true &&
            packageManager.hasSigningCertificate(CHROME, chromeSigner, PackageManager.CERT_INPUT_SHA256)
    }
}.getOrNull()

internal fun chromeWindow(windows: List<AccessibilityWindowInfo>, id: Int, previous: Int? = null) =
    windows.singleOrNull { it.isActive || it.isFocused }?.takeIf {
        it.isActive && it.isFocused && (it.id == id || it.id == previous) &&
            it.displayId == Display.DEFAULT_DISPLAY && it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
            !it.isInPictureInPictureMode
    }

/** Chrome window IDs wake the observer. Never request an event's source, text or contents. */
class ChromeSiteService : AccessibilityService() {
    private var starting: Job? = null
    private var observing: Job? = null
    private var candidate: Int? = null
    @Volatile private var session: String? = null
    @Volatile private var saveFailed = false

    private val interrupt = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onInterrupt()
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(interrupt, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, RECEIVER_NOT_EXPORTED)
    }

    override fun onServiceConnected() {
        disconnect()
        // This also turns off prefetch. Never let a cached node stand in for the current toolbar.
        if (!runCatching { setCacheEnabled(false) }.getOrDefault(false)) return disableSelf()
        connected = this
        starting = quietApp.scope.launch(AndroidUsage.dispatcher) {
            val consent = runCatching {
                quietApp.timers.nearby.screenTime.siteTimingSession?.takeIf { supportedChrome() }
            }.getOrNull()
            withContext(Dispatchers.Main) {
                if (consent == null) disableSelf() else session = consent
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val consent = session ?: return
        if (event.packageName != CHROME || (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.eventType != AccessibilityEvent.TYPE_VIEW_FOCUSED)) return
        val id = event.windowId
        // Chrome may announce a transient second window while opening a tab. Both IDs
        // must come from Chrome. A signal always ends the preceding time interval.
        val previous = candidate.takeIf { observing?.isActive == true }
        onInterrupt()
        if (id < 0 || id == Int.MAX_VALUE) return
        candidate = id
        observing = quietApp.scope.launch(AndroidUsage.dispatcher) {
            delay(500) // Allow tab switches and focus animations to settle.
            val log = quietApp.timers.nearby.screenTime
            if (log.siteTimingSession != consent) return@launch
            val version = supportedChromeVersion() ?: return@launch
            val samples = SiteSamples { day, host, duration ->
                saveFailed = runCatching { log.addTimedSite(consent, day, host, duration) }.isFailure
            }
            try {
                val target = focusedWindow(id, previous)?.id ?: return@launch
                withContext(Dispatchers.Main) { candidate = target }
                while (isActive && log.siteTimingSession == consent) {
                    val host = readToolbar(focusedWindow(target) ?: break, version)
                    if (!isActive || focusedWindow(target) == null) break
                    samples.observe(host, SystemClock.elapsedRealtime(), ZonedDateTime.now())
                    delay(2_000)
                }
            } catch (_: RuntimeException) {
                // A window can disappear during any binder call. Wait for a new Chrome signal.
            } finally {
                samples.pause()
            }
        }
    }

    private fun focusedWindow(id: Int, previous: Int? = null): AccessibilityWindowInfo? {
        val lock = getSystemService(KeyguardManager::class.java)
        if (!getSystemService(PowerManager::class.java).isInteractive ||
            lock.isKeyguardLocked || lock.isDeviceLocked) return null
        return chromeWindow(windows, id, previous)
    }

    private fun readToolbar(window: AccessibilityWindowInfo, version: Int): String? {
        if (windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) return null
        val root = window.getRoot(0) ?: return null
        if (root.packageName != CHROME || root.windowId != window.id) return null
        return chromeHost(window.id, version) { within, id ->
            (within ?: root).findAccessibilityNodeInfosByViewId(id)
        }
    }

    override fun onInterrupt() {
        observing?.cancel()
        observing = null
        candidate = null
    }

    private fun disconnect() {
        session = null
        starting?.cancel()
        onInterrupt()
        if (connected === this) connected = null
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        unregisterReceiver(interrupt)
        super.onDestroy()
    }

    companion object {
        @Volatile private var connected: ChromeSiteService? = null
        internal val ready get() = connected?.session != null
        internal val writeFailed get() = connected?.saveFailed == true

        internal fun pause() {
            connected?.onInterrupt()
        }

        /** Stop on the main thread immediately. A blocked or failed disk write cannot keep us running. */
        internal fun stop() {
            connected?.apply {
                disconnect()
                disableSelf()
            }
        }
    }
}
