package dev.calendarquiet.timer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import dev.calendarquiet.core.countdownChronometerBase
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.MainActivity
import dev.calendarquiet.R
import dev.calendarquiet.core.TimerState
import dev.calendarquiet.core.formatCountdown
import dev.calendarquiet.core.Countdown

internal fun Context.timerEnd(at: Long): String {
    val date = if (DateUtils.isToday(at)) 0 else
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR or DateUtils.FORMAT_ABBREV_MONTH
    return DateUtils.formatDateTime(this, at, DateUtils.FORMAT_SHOW_TIME or date)
}

class TimerNotifications(private val context: Context) {
    private val prefs = context.getSharedPreferences("timer_sounds", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private fun open() = PendingIntent.getActivity(context, 700, Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN_TIMER)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private var runningChannelReady = false
    val showOngoing get() = prefs.getBoolean("show_ongoing", true)
    fun setShowOngoing(value: Boolean) {
        check(prefs.edit().putBoolean("show_ongoing", value).commit()) { "Could not save timer visibility." }
    }
    fun enabled(): Boolean = showOngoing && allowed() &&
        manager.getNotificationChannel(RUNNING_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    fun hasRunning(): Boolean = manager.activeNotifications.any { it.id == 700 }

    private fun allowed(): Boolean = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED && manager.areNotificationsEnabled()

    fun running(timer: Countdown, boot: Int, revision: Long, mirrored: Boolean) {
        if (!enabled()) return
        if (!runningChannelReady) {
            manager.createNotificationChannel(NotificationChannel(RUNNING_CHANNEL, "Running timer", NotificationManager.IMPORTANCE_LOW))
            runningChannelReady = true
        }
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val left = timer.remaining(now, elapsed, boot).coerceAtLeast(0)
        val finish = now + left
        val phase = when (timer.kind) {
            TimerKind.FOCUS -> "Focus"; TimerKind.BREAK -> "Break"; TimerKind.LONG_BREAK -> "Long break"
            TimerKind.EVENT -> "Event"; TimerKind.FREE_TIME -> "Free time"
        }
        val endLabel = if (timer.isPaused) "" else context.timerEnd(finish)
        val detail = if (timer.isPaused) "Paused · remaining time saved" else "$phase · ends $endLabel"
        fun content(layout: Int, redacted: Boolean = false) = RemoteViews(context.packageName, layout).apply {
            setTextViewText(R.id.notification_title, if (redacted) "Time Left" else timer.title)
            val status = when {
                timer.isPaused && layout == R.layout.timer_notification_compact -> "Paused"
                redacted -> "Time remaining"
                layout == R.layout.timer_notification_compact -> "Ends at $endLabel"
                else -> detail
            }
            setTextViewText(R.id.notification_status, status)
            setViewVisibility(R.id.notification_countdown, if (timer.isPaused) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.notification_paused, if (timer.isPaused) View.VISIBLE else View.GONE)
            setBoolean(R.id.notification_countdown, "setCountDown", true)
            setChronometer(R.id.notification_countdown, countdownChronometerBase(left, elapsed, android.os.Build.VERSION.SDK_INT >= 36), null, !timer.isPaused && left > 0)
            setTextViewText(R.id.notification_paused, formatCountdown(left))
        }
        val public = Notification.Builder(context, RUNNING_CHANNEL).setSmallIcon(R.drawable.ic_timer)
            .setContentTitle("Time Left").setContentText(if (timer.isPaused) "Paused" else "Time remaining")
        val builder = Notification.Builder(context, RUNNING_CHANNEL).setSmallIcon(R.drawable.ic_timer)
            .setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_STOPWATCH)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open())
        if (android.os.Build.VERSION.SDK_INT >= 36 && !timer.isPaused) {
            // Android can promote a standard running notification. Its own clock ticks even
            // when the app sleeps. Promotion may be disabled by the user or device vendor.
            val whenMs = countdownChronometerBase(left, now, modernRounding = true)
            public.setWhen(whenMs).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            builder.setContentTitle(phase).setContentText("Ends at $endLabel")
                .setWhen(whenMs).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            if (!mirrored && left > 0) {
                // EXTRA_REQUEST_PROMOTED_ONGOING is named in newer SDK stubs than compileSdk 36.
                builder.extras.putBoolean("android.requestPromotedOngoing", true)
            }
        } else {
            public.setShowWhen(false).setCustomContentView(content(R.layout.timer_notification_compact, true))
                .setStyle(Notification.DecoratedCustomViewStyle())
            builder.setContentTitle(timer.title).setContentText(detail).setShowWhen(false)
                .setCustomContentView(content(R.layout.timer_notification_compact))
                .setCustomBigContentView(content(R.layout.timer_notification_expanded))
                .setStyle(Notification.DecoratedCustomViewStyle())
        }
        builder.setPublicVersion(public.build())
        if (!timer.isPaused) builder.setTimeoutAfter(left.coerceAtLeast(1))
        if (timer.canPause) builder.addAction(Notification.Action.Builder(null,
            if (timer.isPaused) "Resume" else "Pause", TimerReceiver.action(context,
                if (timer.isPaused) TimerReceiver.RESUME else TimerReceiver.PAUSE, revision)).build())
        if (timer.canExtendBy(1)) builder.addAction(Notification.Action.Builder(null, "+1 min",
            TimerReceiver.action(context, TimerReceiver.EXTEND, revision)).build())
        builder.addAction(Notification.Action.Builder(null, "Stop",
            TimerReceiver.action(context, TimerReceiver.STOP, revision)).build())
        val notice = builder.build()
        // Early Android 16 builds require the colorized hint. Updated builds reject it.
        // Ask the framework about the notification shape, never override the user's settings.
        val running = if (android.os.Build.VERSION.SDK_INT == 36 && !mirrored && !timer.isPaused &&
            left > 0 && !notice.hasPromotableCharacteristics()) {
            val legacy = notice.clone().apply { extras.putBoolean(Notification.EXTRA_COLORIZED, true) }
            if (legacy.hasPromotableCharacteristics()) legacy else notice
        } else notice
        try { manager.notify(700, running) } catch (_: SecurityException) { /* Access changed while building. */ }
    }

    val playOnStart: Boolean get() = prefs.getBoolean("on_start", true)
    val playOnFinish: Boolean get() = prefs.getBoolean("on_finish", true)

    fun setPlayOnStart(value: Boolean) { check(prefs.edit().putBoolean("on_start", value).commit()) }
    fun setPlayOnFinish(value: Boolean) { check(prefs.edit().putBoolean("on_finish", value).commit()) }

    fun ensureSoundChannels() {
        val legacy = manager.getNotificationChannel("timer_finished")
        listOf(TimerKind.FOCUS, TimerKind.BREAK, TimerKind.EVENT).forEach { kind ->
            if (manager.getNotificationChannel(channelId(kind)) == null) {
                // Sound/audio attributes cannot be changed on an existing channel. Preserve explicit legacy choices.
                val importance = legacy?.takeIf { it.hasUserSetImportance() || it.importance == NotificationManager.IMPORTANCE_NONE }
                    ?.importance ?: NotificationManager.IMPORTANCE_HIGH
                val sound = if (legacy != null && (legacy.hasUserSetSound() || legacy.sound == null)) legacy.sound
                    else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                manager.createNotificationChannel(NotificationChannel(channelId(kind), channelName(kind), importance).apply {
                    description = "Customizable timer cues. Uses your phone's alarm volume."
                    setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    enableVibration(legacy?.shouldVibrate() ?: true)
                    setShowBadge(false)
                })
            }
        }
    }

    fun settingsIntent(kind: TimerKind): Intent {
        ensureSoundChannels()
        return Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, channelId(kind))
    }

    fun soundSummary(kind: TimerKind): String {
        val channel = manager.getNotificationChannel(channelId(kind)) ?: return "Default alarm sound"
        if (!allowed() || channel.importance == NotificationManager.IMPORTANCE_NONE) return "Notifications disabled"
        if (channel.sound == null || channel.importance < NotificationManager.IMPORTANCE_DEFAULT) return "Silent"
        return runCatching { RingtoneManager.getRingtone(context, channel.sound)?.getTitle(context) }
            .getOrNull() ?: "Custom sound"
    }

    fun started(timer: Countdown) {
        if (playOnStart && timer.canPause) {
            postAlert(timer.kind, "${timer.title} started", "Ends ${context.timerEnd(timer.endsAt)}", 702, 8_000)
        }
    }

    fun finished(timer: Countdown, state: TimerState, late: Boolean) {
        val next = state.nextSessionKind
        val label = when {
            timer.plannedBreakMinutes != null -> "Start rest"
            next == TimerKind.LONG_BREAK -> "Start long break"
            next == TimerKind.BREAK -> "Start short break"
            else -> "Start focus"
        }
        postAlert(timer.kind, "${timer.title} finished", "$label · ${state.nextSessionMinutes} min", 701, 60_000,
            label, state.revision, silent = late || !playOnFinish)
    }

    fun test(kind: TimerKind): Boolean = postAlert(kind, "${channelName(kind)} test", "Your timer cue plays once.", 703, 10_000)

    private fun postAlert(
        kind: TimerKind, title: String, text: String, id: Int, timeout: Long,
        actionLabel: String? = null, revision: Long? = null, silent: Boolean = false,
    ): Boolean {
        if (!allowed()) return false
        ensureSoundChannels()
        val builder = NotificationCompat.Builder(context, channelId(kind)).setSmallIcon(R.drawable.ic_timer)
            .setContentTitle(title).setContentText(text).setContentIntent(open()).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setTimeoutAfter(timeout).setSilent(silent)
        if (revision != null) {
            builder.addAction(0, actionLabel, TimerReceiver.action(context, TimerReceiver.START_NEXT, revision))
            builder.addAction(0, "Done", TimerReceiver.action(context, TimerReceiver.DONE, revision))
        }
        return try { manager.notify(id, builder.build()); true } catch (_: SecurityException) { false }
    }

    fun clearRunning() = manager.cancel(700)
    fun clearFinished() { manager.cancel(701); manager.cancel(702); manager.cancel(703) }

    companion object {
        const val RUNNING_CHANNEL = "timer_running"

        fun channelId(kind: TimerKind): String = when (kind) {
            TimerKind.FOCUS -> "timer_focus_sound_v1"
            TimerKind.BREAK, TimerKind.LONG_BREAK -> "timer_break_sound_v1"
            else -> "timer_calendar_sound_v1"
        }
        fun channelName(kind: TimerKind): String = when (kind) {
            TimerKind.FOCUS -> "Focus sound"
            TimerKind.BREAK, TimerKind.LONG_BREAK -> "Break sound"
            else -> "Calendar timer sound"
        }
    }
}
