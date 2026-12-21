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
import dev.calendarquiet.core.AppCoverage
import dev.calendarquiet.core.AppDay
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
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

internal fun Context.hasUsageAccess() = runCatching {
    getSystemService(AppOpsManager::class.java)
        .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
}.getOrDefault(false)

internal fun readUsage(context: Context, date: LocalDate, zone: ZoneId = ZoneId.systemDefault(),
                      now: Long = System.currentTimeMillis()): UsageSnapshot =
    readUsage(context, UsageWindow.forDay(date, zone, now), zone)

internal fun readUsage(context: Context, window: UsageWindow, zone: ZoneId): UsageSnapshot {
    check(context.hasUsageAccess())
    val from = Instant.ofEpochMilli(window.start).atZone(zone).toLocalDate()
        .minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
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

        // Compare the same dates in both zones. Two places can share today's
        // offset but have different midnights at the start of yesterday.
        val boundary = log.appDayBoundary?.takeIf { it.toLocalDate() in today.minusDays(3)..today.plusDays(2) }
        val yesterdayDate = today.minusDays(1)
        val coverage = log.appCoverage.toMutableList()
        fun midnight(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val shifted = coverage.any {
            if (it.date < yesterdayDate) it.end > midnight(yesterdayDate)
            else it.start != midnight(it.date) || it.end > midnight(it.date.plusDays(1))
        }
        val current = today.atStartOfDay(zone).toOffsetDateTime()
        if (boundary != null && (shifted || midnight(boundary.toLocalDate()) != boundary.toInstant().toEpochMilli())) {
            val result = runCatching {
                correctUsageDates(context, log, current, zone, now, active)
            }.getOrElse { Status(context.hasUsageAccess(), scheduled, Import.FAILED, Import.FAILED) }
            if (result.allowed && log.appDayBoundary == current) last = Attempt(log, today, zone, now, result)
            return result
        }
        fun importDay(day: LocalDate) = runCatching {
            if (!active()) return@runCatching Import.FAILED
            val window = UsageWindow.forDay(day, zone, now)
            val snapshot = readUsage(context, window, zone)
            if (snapshot.screen == null && snapshot.apps.isEmpty()) return@runCatching Import.EMPTY
            val previous = log.localDay(day)
            if (previous.unreadable || !active() || !context.hasUsageAccess()) return@runCatching Import.FAILED
            if (!snapshot.canUpdate(previous)) return@runCatching Import.INCOMPLETE
            if (snapshot.screen != previous.screenMs || snapshot.apps != previous.apps)
                log.replaceApps(day, snapshot.screen, snapshot.apps)
            coverage.removeAll { it.date == day }
            coverage.add(AppCoverage(day, window.start, window.end))
            Import.SAVED
        }.getOrDefault(Import.FAILED)

        val imported = importDay(today)
        // Explicit refreshes and jobs retry yesterday even if a previous attempt failed.
        val backfill = recent == null || !polling
        val yesterday = if (backfill) importDay(yesterdayDate) else recent.status.yesterday
        if ((imported == Import.SAVED || backfill && yesterday == Import.SAVED) &&
            active() && context.hasUsageAccess()) {
            runCatching { log.rememberAppBoundary(current, coverage) }
        }
        if (!active()) return Status(true, scheduled)
        if (!context.hasUsageAccess()) {
            last = null
            return Status(false, scheduled)
        }
        return Status(true, scheduled, imported, yesterday).also { last = Attempt(log, today, zone, now, it) }
    }

    private fun correctUsageDates(
        context: Context, log: ScreenTime, current: OffsetDateTime,
        zone: ZoneId, now: Long, active: () -> Boolean
    ): Status {
        fun failed(reason: Import) = Status(context.hasUsageAccess(), scheduled, reason, reason)
        fun read(window: UsageWindow): UsageSnapshot {
            check(active())
            return readUsage(context, window, zone)
        }
        val today = current.toLocalDate()
        val yesterday = today.minusDays(1)
        val correction = UsageDateCorrection(requireNotNull(log.appDayBoundary).offset, zone, now, log.appCoverage,
            log::localDay, ::read)
            .prepare() ?: return failed(Import.INCOMPLETE)
        val days = correction.days
        synchronized(log) {
            if (!active() || !log.monitoring || !context.hasUsageAccess())
                return Status(context.hasUsageAccess(), scheduled)
            log.correctAppDays(current, correction.coverage, days.map { (date, snapshot) ->
                AppDay(date, snapshot?.screen, snapshot?.apps.orEmpty())
            })
        }
        fun status(date: LocalDate) = if (days[date] != null) Import.SAVED else Import.EMPTY
        return Status(true, scheduled, status(today), status(yesterday))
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
