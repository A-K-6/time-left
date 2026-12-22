package dev.calendarquiet

import android.app.Application
import android.content.Context
import dev.calendarquiet.automation.Automation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class QuietApplication : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Order service teardown and subsequent starts without blocking the main looper.
    val nearbyDispatcher = Dispatchers.IO.limitedParallelism(1)
    val automation by lazy { Automation(this) }
    val timers by lazy { dev.calendarquiet.timer.TimerCoordinator(this) }
    val uiCalendars by lazy {
        dev.calendarquiet.data.UiCalendars(dev.calendarquiet.data.DeviceCalendars(this)) { lostIds ->
            scope.launch { automation.calendarsRevoked(lostIds) }
        }
    }
    override fun onCreate() {
        super.onCreate()
        scope.launch { refreshTimerSurfaces() }
    }

    suspend fun refreshTimerSurfaces(restore: Boolean = false, force: Boolean = false) {
        try {
            timers.refresh(restoreNotification = restore, forcePresentation = force)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) {
            // Opening the app retries the read with an actionable error. Never
            // publish a fake idle widget or log the contents of the snapshot.
            android.util.Log.w("TimeLeft", "Could not restore the timer. Open Time Left to retry.")
        }
    }
}
val Context.quietApp: QuietApplication get() = applicationContext as QuietApplication
