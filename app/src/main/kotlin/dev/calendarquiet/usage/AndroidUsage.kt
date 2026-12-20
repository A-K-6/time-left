package dev.calendarquiet.usage

import android.app.AppOpsManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.os.Process
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.ScreenTime
import dev.calendarquiet.quietApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

internal fun Context.hasUsageAccess() = runCatching {
    getSystemService(AppOpsManager::class.java)
        .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
}.getOrDefault(false)

internal fun readUsage(context: Context, date: LocalDate, zone: ZoneId = ZoneId.systemDefault(),
                      now: Long = System.currentTimeMillis()): UsageSnapshot {
    check(context.hasUsageAccess())
    val window = UsageWindow.forDay(date, zone, now)
    val from = date.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val records = context.getSystemService(UsageStatsManager::class.java)
        .queryEvents(from, window.end) ?: error("No history")
    val event = Event()
    while (records.hasNextEvent() && records.getNextEvent(event)) {
        window.accept(event.eventType, event.timeStamp, event.packageName)
    }
    val pm = context.packageManager
    return window.snapshot { id ->
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(id, 0)).toString() }.getOrDefault(id)
    }
}

// Order snapshots, pause and deletion on one IO lane. No raw transitions are persisted.
internal object AndroidUsage {
    val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private const val JOB_ID = 12
    private var lastAttempt = 0L
    private var lastDay: LocalDate? = null
    private var lastZone: ZoneId? = null
    private var lastResult = false
    private var scheduled = false

    fun reset(context: Context) {
        lastDay = null
        scheduled = false
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }

    data class Status(val allowed: Boolean, val scheduled: Boolean, val imported: Boolean)

    fun refresh(context: Context, log: ScreenTime, fromJob: Boolean = false): Status {
        val allowed = context.hasUsageAccess()
        if (!log.monitoring || !allowed) {
            lastDay = null
            return Status(allowed, scheduled, false)
        }
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val now = System.currentTimeMillis()
        val newDay = lastDay != today || lastZone != zone
        if (!newDay && now - lastAttempt in 0 until MINUTE) return Status(true, scheduled, lastResult)
        lastAttempt = now
        lastZone = zone
        lastDay = today
        scheduled = fromJob || runCatching {
            val jobs = context.getSystemService(JobScheduler::class.java)
            jobs.getPendingJob(JOB_ID) != null || jobs.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, UsageJobService::class.java))
                    .setPeriodic(6 * HOUR).setPersisted(true).build()
            ) == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)

        fun importDay(day: LocalDate) = runCatching {
            val snapshot = readUsage(context, day, zone, now)
            val previous = log.reports(day).firstOrNull { it.local }
            if (!snapshot.canUpdate(previous) || !context.hasUsageAccess()) return@runCatching false
            if (previous == null || snapshot.screen != previous.screenMs || snapshot.apps != previous.apps)
                log.replaceApps(day, snapshot.screen, snapshot.apps)
            true
        }.getOrDefault(false)

        lastResult = importDay(today)
        // Finish the previous civil day after midnight, reboot or a missed background run.
        if (newDay) importDay(today.minusDays(1))
        return Status(true, scheduled, lastResult)
    }
}

class UsageJobService : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = quietApp.scope.launch(AndroidUsage.dispatcher) {
            runCatching { AndroidUsage.refresh(quietApp, quietApp.timers.nearby.screenTime, fromJob = true) }
            withContext(Dispatchers.Main) { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false
    }
}
