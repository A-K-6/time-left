package dev.calendarquiet.timer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.text.format.DateUtils
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import dev.calendarquiet.MainActivity
import dev.calendarquiet.R
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import dev.calendarquiet.core.formatCountdown
import dev.calendarquiet.core.countdownChronometerBase
import dev.calendarquiet.quietApp
import kotlinx.coroutines.launch

open class TimerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        context.quietApp.scope.launch {
            try { context.quietApp.refreshTimerSurfaces(force = true) }
            finally { pending.finish() }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        onUpdate(context, manager, intArrayOf(id))
    }

    companion object {
        fun render(context: Context, state: TimerState, boot: Int) {
            val manager = AppWidgetManager.getInstance(context)
            listOf(TimerWidget::class.java to R.layout.timer_widget, FocusWidget::class.java to R.layout.timer_widget_small).forEach { (provider, layout) ->
                val ids = manager.getAppWidgetIds(ComponentName(context, provider))
                if (ids.isNotEmpty()) {
                    val compact = provider == FocusWidget::class.java
                    val layouts = if (compact) mapOf(
                        SizeF(80f, 100f) to views(context, state, boot, R.layout.focus_widget, true),
                        SizeF(110f, 140f) to views(context, state, boot, R.layout.focus_widget, true),
                        SizeF(140f, 56f) to views(context, state, boot, layout, true),
                        SizeF(180f, 160f) to views(context, state, boot, R.layout.focus_widget, true)) else mapOf(
                        SizeF(80f, 100f) to views(context, state, boot, R.layout.focus_widget, true),
                        SizeF(110f, 140f) to views(context, state, boot, R.layout.focus_widget, true),
                        SizeF(140f, 56f) to views(context, state, boot, R.layout.timer_widget_small, true),
                        SizeF(180f, 160f) to views(context, state, boot, layout, false),
                        SizeF(252f, 160f) to views(context, state, boot, layout, false, wide = true))
                    manager.updateAppWidget(ids, RemoteViews(layouts))
                }
            }
        }

        internal fun views(context: Context, state: TimerState, boot: Int, layout: Int, compact: Boolean, wide: Boolean = false): RemoteViews {
            val open = PendingIntent.getActivity(context, 700, Intent(context, MainActivity::class.java).setAction(MainActivity.OPEN_TIMER)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val views = RemoteViews(context.packageName, layout)
            val timer = state.active
            val horizontal = layout == R.layout.timer_widget_small
            val now = System.currentTimeMillis()
            val running = timer != null && !timer.isPaused
            // A launcher hosts these views. Send only generic timer kinds to it.
            val title = when (timer?.kind) {
                TimerKind.FOCUS -> "Focus"
                TimerKind.BREAK -> "Break"
                TimerKind.LONG_BREAK -> "Long break"
                TimerKind.EVENT -> "Calendar countdown"
                TimerKind.FREE_TIME -> "Free time"
                null -> when (state.completed?.kind) {
                    TimerKind.FOCUS -> "Focus complete"
                    TimerKind.BREAK, TimerKind.LONG_BREAK -> "Break complete"
                    null -> "Ready to focus"
                    else -> "Countdown complete"
                }
            }
            val heading = when {
                timer?.isPaused == true -> if (compact) "Paused" else "Paused · $title"
                !compact -> title
                timer == null -> if (state.completed == null) "Ready" else "Done"
                timer.kind == TimerKind.EVENT -> "Event"
                else -> title
            }
            views.setTextViewText(R.id.widget_title, heading)
            views.setViewVisibility(R.id.widget_countdown, if (running) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_idle, if (running) View.GONE else View.VISIBLE)
            val left = timer?.remaining(now, SystemClock.elapsedRealtime(), boot)?.coerceAtLeast(0) ?: 0
            views.setBoolean(R.id.widget_countdown, "setCountDown", true)
            views.setChronometer(R.id.widget_countdown, countdownChronometerBase(left, SystemClock.elapsedRealtime(), android.os.Build.VERSION.SDK_INT >= 36), null, running && left > 0)
            if (timer != null) {
                views.setTextViewText(R.id.widget_idle, formatCountdown(left))
                val rest = timer.plannedBreakMinutes?.let { "$it min rest" }
                val detail = when {
                    timer.isPaused -> rest?.let { "$it next" } ?: "Resume when ready"
                    wide && rest != null -> "Ends ${context.timerEnd(now + left)}  ·  $rest"
                    else -> "Ends ${context.timerEnd(now + left)}"
                }
                views.setTextViewText(R.id.widget_detail, detail)
                val primaryAction = if (timer.canPause) {
                    if (timer.isPaused) TimerReceiver.RESUME else TimerReceiver.PAUSE
                } else TimerReceiver.STOP
                val actionLabel = when (primaryAction) {
                    TimerReceiver.RESUME -> "Resume"
                    TimerReceiver.PAUSE -> "Pause"
                    else -> "Stop"
                }
                views.setTextViewText(R.id.widget_primary, actionLabel)
                // Launchers reapply RemoteViews to an existing layout. Replace the idle description too.
                views.setContentDescription(R.id.widget_primary, actionLabel)
                views.setOnClickPendingIntent(R.id.widget_primary, TimerReceiver.action(context, primaryAction, state.revision))
                views.setTextViewText(R.id.widget_secondary, "Stop")
                views.setOnClickPendingIntent(R.id.widget_secondary, TimerReceiver.action(context, TimerReceiver.STOP, state.revision))
                views.setViewVisibility(R.id.widget_secondary, if (!compact && timer.canPause) View.VISIBLE else View.GONE)
            } else {
                val next = state.nextSessionKind
                val label = when (next) { TimerKind.LONG_BREAK -> "Long break"; TimerKind.BREAK -> "Break"; else -> "Focus" }
                views.setTextViewText(R.id.widget_idle, formatCountdown(state.nextSessionMinutes * dev.calendarquiet.core.MINUTE))
                val nextPhase = if (state.completed?.plannedBreakMinutes != null) "rest"
                    else label.lowercase(java.util.Locale.ROOT)
                val detail = if (state.completed != null) "Up next · ${state.nextSessionMinutes} min $nextPhase"
                    else {
                        // A launcher can keep the last view past midnight without waking the app.
                        val date = DateUtils.formatDateTime(context, now,
                            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)
                        "$date · ${state.completedToday(now)} done · ${state.focusesInCycle}/${state.longBreakEvery} in cycle"
                    }
                views.setTextViewText(R.id.widget_detail, detail)
                views.setTextViewText(R.id.widget_primary, when {
                    horizontal && next == TimerKind.FOCUS -> "Start"
                    compact && next != TimerKind.FOCUS -> "Break"
                    else -> label
                })
                views.setContentDescription(R.id.widget_primary, "Start ${state.nextSessionMinutes} min $nextPhase")
                views.setOnClickPendingIntent(R.id.widget_primary, TimerReceiver.action(context, TimerReceiver.START_NEXT, state.revision))
                val secondary = if (next == TimerKind.FOCUS) TimerReceiver.START_BREAK else TimerReceiver.START_FOCUS
                views.setTextViewText(R.id.widget_secondary, if (next == TimerKind.FOCUS) "Break" else "Focus")
                views.setOnClickPendingIntent(R.id.widget_secondary, TimerReceiver.action(context, secondary, state.revision))
                views.setViewVisibility(R.id.widget_secondary, if (compact) View.GONE else View.VISIBLE)
            }
            if (!compact) {
                val extra = when {
                    !wide -> null
                    state.completed != null -> TimerReceiver.DONE
                    timer == null -> TimerReceiver.START_PLAN
                    timer.canExtendBy(1) -> TimerReceiver.EXTEND
                    else -> null
                }
                views.setViewVisibility(R.id.widget_extra, if (extra != null) View.VISIBLE else View.GONE)
                if (extra != null) {
                    val (label, description) = when (extra) {
                        TimerReceiver.START_PLAN -> "${state.focusMinutes} + ${state.longBreakMinutes}" to
                            "Start ${state.focusMinutes} minutes of focus with ${state.longBreakMinutes} minutes of rest planned"
                        TimerReceiver.DONE -> "Done" to "Done for now"
                        else -> "+1 min" to "Extend by one minute"
                    }
                    views.setTextViewText(R.id.widget_extra, label)
                    views.setContentDescription(R.id.widget_extra, description)
                    views.setOnClickPendingIntent(R.id.widget_extra, TimerReceiver.action(context, extra, state.revision))
                }
            }
            views.setOnClickPendingIntent(R.id.widget_root, open)
            return views
        }
    }
}

class FocusWidget : TimerWidget()
