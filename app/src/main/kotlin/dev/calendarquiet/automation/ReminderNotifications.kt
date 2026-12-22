package dev.calendarquiet.automation

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import dev.calendarquiet.MainActivity
import dev.calendarquiet.R
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.EventReminder
import dev.calendarquiet.core.EventReminders
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.Session
import dev.calendarquiet.data.CalendarLoss
import java.util.concurrent.ConcurrentHashMap

class ReminderNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    // Platform tags are opaque. A visibility change can retire Quiet but keep an ordinary alert.
    private data class Source(val id: Long, val quiet: Boolean)
    private val postedSources = ConcurrentHashMap<String, Source>()
    enum class Access { READY, APP_BLOCKED, CHANNEL_BLOCKED }

    fun access(): Access = when {
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ||
            !manager.areNotificationsEnabled() -> Access.APP_BLOCKED
        manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE -> Access.CHANNEL_BLOCKED
        else -> Access.READY
    }

    private fun ensureChannel() {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Calendar reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Event reminders and custom reminders from quiet rules"
        })
    }

    fun settingsIntent(): Intent {
        ensureChannel()
        return Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
    }

    fun post(session: Session) = post(session.event, session.reminderKey, session.rule.reminderText)
    fun post(reminder: EventReminder) = post(reminder.event, reminder.key)

    fun test(leadMinutes: Int): Boolean {
        val start = System.currentTimeMillis() + leadMinutes * MINUTE
        return post(CalendarEvent(0, 0, "Test reminder", "", start, start + 30 * MINUTE), TEST)
    }

    private data class Content(val title: String, val detail: String, val expandedTitle: String, val expandedText: String)

    private fun CalendarEvent.content(template: String?): Content {
        val name = title.ifBlank { "Untitled event" }
        val date = if (DateUtils.isToday(start) && DateUtils.isToday(end)) 0 else
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR or DateUtils.FORMAT_ABBREV_MONTH
        val time = DateUtils.formatDateRange(context, start, end, DateUtils.FORMAT_SHOW_TIME or date)
        if (template.isNullOrBlank()) return Content(name, time, name, time)
        if ("{event}" in template) {
            val message = template.replace("{event}", name)
            // The collapsed heading can truncate. Put the full message in the expanded body.
            return Content(message, time, time, message)
        }
        return Content(name, "$time · $template", name, "$time\n$template")
    }

    private fun post(event: CalendarEvent, key: String, template: String? = null): Boolean {
        val left = event.end - System.currentTimeMillis()
        if (left <= 0 || access() != Access.READY) return false
        ensureChannel()
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .setAction(MainActivity.OPEN_CALENDAR).setData(Uri.fromParts("timeleft", event.start.toString(), null))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        // Android ignores Intent extras when comparing pending intents. Use the occurrence as data.
        val done = PendingIntent.getBroadcast(context, 0, Intent(context, AutomationReceiver::class.java)
            .setAction(DONE).setData(Uri.fromParts("timeleft", key, null)), flags)
        val public = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Time Left").setContentText("Calendar reminder").setShowWhen(false).build()
        val content = event.content(template)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification).setColor(context.getColor(R.color.timer_widget_button))
            .setContentTitle(content.title).setContentText(content.detail)
            .setStyle(Notification.BigTextStyle().setBigContentTitle(content.expandedTitle).bigText(content.expandedText))
            .setWhen(event.start).setShowWhen(true)
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(key != TEST)
            .addAction(Notification.Action.Builder(null, "Done", done).build())
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public)
            .setCategory(Notification.CATEGORY_REMINDER).setTimeoutAfter(if (key == TEST) MINUTE else left)
            .build()
        return try {
            manager.notify(key, ID, notification)
            if (key != TEST) postedSources[key] = Source(event.calendarId, template != null)
            true
        } catch (_: SecurityException) {
            // Access changed between the check and Android accepting the notification.
            false
        }
    }

    fun dismiss(key: String) {
        postedSources.remove(key)
        manager.cancel(key, ID)
    }

    internal fun clearRevoked(loss: CalendarLoss?) {
        for (notice in manager.activeNotifications) {
            if (notice.id != ID || notice.notification.channelId != CHANNEL || notice.tag == TEST) continue
            val source = postedSources[notice.tag]
            if (loss == null || source == null || source.id in loss.removed ||
                (source.quiet && source.id in loss.quietOnly)) dismiss(notice.tag)
        }
    }

    /** Check only our visible reminders. A changed or removed event must not leave private, stale text. */
    fun clearObsolete(now: Long, events: List<CalendarEvent> = emptyList(), lead: Int? = null,
        sessions: List<Session> = emptyList()) {
        val stale = manager.activeNotifications.filter { it.id == ID && it.notification.channelId == CHANNEL }
            .associateBy { it.tag }.toMutableMap()
        postedSources.keys.retainAll(stale.keys)
        if (stale.isEmpty()) return
        if (access() == Access.READY) {
            if (lead != null) stale.remove(TEST)
            fun keep(key: String, event: CalendarEvent, template: String? = null) {
                val extras = stale[key]?.notification?.extras ?: return
                val content = event.content(template)
                if (extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == content.title &&
                    extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() == content.detail) {
                    postedSources[key] = Source(event.calendarId, template != null)
                    stale.remove(key)
                }
            }
            if (lead != null) for (event in events) {
                if (!event.allDay && !event.declined && event.busy && event.end > event.start && event.end > now &&
                    event.start - lead * MINUTE <= now) keep(EventReminders.key(event), event)
            }
            for (session in sessions) {
                if (session.rule.reminderText.isNotBlank() && now in session.reminderAt until session.end)
                    keep(session.reminderKey, session.event, session.rule.reminderText)
            }
        }
        stale.values.forEach { dismiss(it.tag) }
    }

    companion object {
        const val DONE = "dev.calendarquiet.REMINDER_DONE"
        private const val CHANNEL = "reminders"
        private const val ID = 1
        private const val TEST = "test"
    }
}
