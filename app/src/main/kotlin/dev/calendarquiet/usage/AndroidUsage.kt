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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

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
    while (records.hasNextEvent()) {
        check(records.getNextEvent(event)) { "Incomplete usage history" }
        window.accept(event.eventType, event.timeStamp, event.packageName, event.className)
    }
    val pm = context.packageManager
    val snapshot = window.snapshot { id ->
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(id, 0)).toString() }.getOrDefault(id)
    }
    check(context.hasUsageAccess())
    return snapshot
}

// Order snapshots, pause and deletion on one IO lane. No raw transitions are persisted.
internal object AndroidUsage {
    val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private const val JOB_ID = 12
    private data class Attempt(val store: ScreenTime, val day: LocalDate, val zone: ZoneId, val at: Long,
                               val status: Status)
    private var last: Attempt? = null
    private var scheduled = false

    fun reset(context: Context) {
        last = null
        scheduled = false
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }

    enum class Import { SAVED, EMPTY, INCOMPLETE, FAILED }
    data class Status(val allowed: Boolean, val scheduled: Boolean,
                      val today: Import? = null, val yesterday: Import? = null) {
        val imported get() = today == Import.SAVED
    }

    /** Only background polling of a visible review may reuse a recent result. */
    fun refresh(context: Context, log: ScreenTime, fromJob: Boolean = false, passive: Boolean = false,
                clock: Clock = Clock.systemDefaultZone(), active: () -> Boolean = { true }): Status {
        val allowed = context.hasUsageAccess()
        if (!log.monitoring || !allowed) {
            last = null
            return Status(allowed, scheduled)
        }
        val zone = clock.zone
        val instant = clock.instant()
        val today = instant.atZone(zone).toLocalDate()
        val now = instant.toEpochMilli()
        val recent = last?.takeIf { it.store === log && it.day == today && it.zone == zone }
        val polling = passive && !fromJob
        if (polling && recent != null && now - recent.at in 0 until MINUTE)
            return recent.status
        scheduled = fromJob || runCatching {
            val jobs = context.getSystemService(JobScheduler::class.java)
            jobs.getPendingJob(JOB_ID) != null || jobs.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, UsageJobService::class.java))
                    .setPeriodic(6 * HOUR).setPersisted(true).build()
            ) == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)

        // Compare the same civil midnight in both zones. Comparing consecutive
        // midnights instead would mistake a normal DST transition for travel.
        val shift = log.appDayBoundary?.let { previous ->
            abs(previous.toEpochSecond() - previous.toLocalDate().atStartOfDay(zone).toEpochSecond())
        } ?: 0L
        val moved = shift > 0
        fun importDay(day: LocalDate) = runCatching {
            if (!active()) return@runCatching Import.FAILED
            val snapshot = readUsage(context, day, zone, now)
            if (snapshot.screen == null && snapshot.apps.isEmpty()) return@runCatching Import.EMPTY
            val previous = log.localDay(day)
            if (previous.unreadable || !active() || !context.hasUsageAccess()) return@runCatching Import.FAILED
            if (!snapshot.canUpdate(previous, moved)) return@runCatching Import.INCOMPLETE
            if (snapshot.screen != previous.screenMs || snapshot.apps != previous.apps)
                log.replaceApps(day, snapshot.screen, snapshot.apps)
            Import.SAVED
        }.getOrDefault(Import.FAILED)

        val imported = importDay(today)
        // Explicit refreshes and jobs retry yesterday even if a previous attempt failed.
        val backfill = recent == null || !polling || moved
        val yesterday = if (backfill) importDay(today.minusDays(1)) else recent.status.yesterday
        // A visit can move either way across yesterday's start. Revisit only
        // overlapping dates that already had saved app or screen totals.
        var complete = true
        if (moved) {
            val oldest = if (shift > 86_400) 3L else 2L
            for (days in 0L..oldest) {
                val date = today.minusDays(days)
                val saved = log.localDay(date)
                if (saved.unreadable) complete = false
                if (saved.apps.isEmpty() && saved.screenMs == null) continue
                val result = when (days) {
                    0L -> imported
                    1L -> yesterday
                    else -> importDay(date)
                }
                if (result != Import.SAVED) complete = false
            }
        }
        if (backfill && complete && (imported == Import.SAVED || yesterday == Import.SAVED) &&
            active() && context.hasUsageAccess()) {
            runCatching { log.rememberAppBoundary(today.atStartOfDay(zone).toOffsetDateTime()) }
        }
        if (!active()) return Status(true, scheduled)
        if (!context.hasUsageAccess()) {
            last = null
            return Status(false, scheduled)
        }
        return Status(true, scheduled, imported, yesterday).also { last = Attempt(log, today, zone, now, it) }
    }
}

class UsageJobService : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = quietApp.scope.launch(AndroidUsage.dispatcher) {
            runCatching {
                AndroidUsage.refresh(quietApp, quietApp.timers.nearby.screenTime, fromJob = true) { isActive }
            }
            withContext(Dispatchers.Main) { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false
    }
}
