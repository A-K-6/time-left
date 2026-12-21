package dev.calendarquiet

import kotlinx.coroutines.withTimeout
import android.app.Activity
import android.app.Instrumentation
import android.app.NotificationManager
import android.app.Notification
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.TextView
import android.widget.FrameLayout
import dev.calendarquiet.automation.ReminderNotifications
import dev.calendarquiet.core.Rule
import dev.calendarquiet.core.Session
import dev.calendarquiet.core.countdownChronometerBase
import dev.calendarquiet.core.formatCountdown
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.Countdown
import dev.calendarquiet.ui.agendaAt
import dev.calendarquiet.core.laterToday
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import dev.calendarquiet.timer.TimerCoordinator
import dev.calendarquiet.timer.TimerReceiver
import dev.calendarquiet.timer.TimerStore
import dev.calendarquiet.timer.TimerWidget
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/** Runs only on a disposable emulator: exercises actual preferences, notifications and PendingIntents. */
class TimerSmokeRunner : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val context = targetContext
        val prefs = context.getSharedPreferences("timers", 0)
        val sounds = context.getSharedPreferences("timer_sounds", 0)
        val saved = prefs.getString("state", null)
        val ongoing = sounds.getBoolean("show_ongoing", true)
        val startSound = sounds.getBoolean("on_start", true)
        val finishSound = sounds.getBoolean("on_finish", true)
        var passed = 0
        val messages = StringBuilder()
        var failure: Throwable? = null
        try {
            sounds.edit().putBoolean("on_start", false).putBoolean("on_finish", true).commit()
            runBlocking {
                checkScreenUsage()
                checkDeniedBluetooth(context)
                messages.append("PASS: when Bluetooth access is denied the radio stays idle\n"); passed++
                val ops = context.getSystemService(android.app.AppOpsManager::class.java)
                if (ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(), context.packageName) == android.app.AppOpsManager.MODE_ALLOWED) {
                    val report = dev.calendarquiet.usage.readUsage(context, java.time.LocalDate.now())
                    check(report.apps.all { it.ms > 0 && it.id.isNotBlank() })
                    check(report.apps.isNotEmpty() || (report.screen ?: 0) > 0)
                    messages.append("PASS: existing Android usage events produce a local report\n"); passed++
                }
                var timers = context.quietApp.timers
                timers.clear()
                timers.setShowOngoing(true)
                timers.saveSettings(25, 5, 15, 4)
                val originalHistory = timers.state.value.focusFinishedAt
                val at = System.currentTimeMillis()
                val meeting = CalendarEvent(1, 7, "Meeting", "", at + 22 * MINUTE, at + 40 * MINUTE)
                val agenda = listOf(meeting).agendaAt(at, setOf(7L))
                val later = meeting.copy(id = 2, title = "جلسه · Planning", start = meeting.start + MINUTE)
                val schedule = listOf(meeting, later.copy(id = 3, busy = false), later.copy(id = 4, declined = true),
                    later.copy(id = 5, calendarId = 8), later.copy(id = 6, allDay = true), later,
                    later.copy(id = 7, start = meeting.end, end = meeting.end + MINUTE))
                check(schedule.laterToday(meeting, meeting.end, setOf(7L)) == listOf(later))
                messages.append("PASS: tablet agenda respects visibility, availability and the end of the day\n"); passed++
                // Twenty minutes would have fit three minutes ago. Do not silently shorten it.
                check(runCatching { timers.startSuggestedFocus(agenda, 20, "Draft") }.exceptionOrNull() is IllegalStateException)
                check(timers.state.value.active == null)
                timers.startSuggestedFocus(agenda, 15, "Draft")
                val fitted = timers.state.value.active!!
                check(fitted.kind == TimerKind.FOCUS && fitted.durationMillis == 15 * MINUTE && fitted.title == "Draft")
                check(fitted.endsAt <= meeting.start - 5 * MINUTE && timers.state.value.focusMinutes == 25)
                timers.clear(fitted.id)
                messages.append("PASS: stale focus suggestions rejected and one-off focus keeps the usual preset\n"); passed++
                timers.startDuration(TimerKind.BREAK, 5)
                val oldBreak = timers.state.value.active!!.id
                timers.pauseOrResume(oldBreak)
                timers.switchDuration(oldBreak, TimerKind.FOCUS, 17)
                val switched = timers.state.value.active!!
                check(switched.kind == TimerKind.FOCUS && !switched.isPaused && switched.durationMillis == 17 * 60000L)
                timers.switchDuration(oldBreak, TimerKind.BREAK, 3)
                check(timers.state.value.active == switched)
                timers.switchDuration(switched.id, TimerKind.BREAK, 3)
                check(timers.state.value.active!!.kind == TimerKind.BREAK && timers.state.value.focusMinutes == 25)
                check(timers.state.value.focusFinishedAt == originalHistory)
                timers.clear()
                messages.append("PASS: direct switches reject stale requests and preserve history and defaults\n"); passed++
                val initialRevision = timers.state.value.revision
                timers.handleAction(TimerReceiver.START_FOCUS, initialRevision)
                val first = timers.state.value.active!!
                check(first.kind == TimerKind.FOCUS && first.durationMillis == 25 * MINUTE)
                timers.handleAction(TimerReceiver.START_FOCUS, initialRevision)
                check(timers.state.value.active!!.id == first.id)
                messages.append("PASS: repeated start does not replace active timer\n"); passed++

                val notificationManager = context.getSystemService(NotificationManager::class.java)
                val originalPostTime = notificationManager.activeNotifications.first { it.id == 700 }.postTime
                repeat(8) { delay(20); timers.refresh() }
                check(notificationManager.activeNotifications.first { it.id == 700 }.postTime == originalPostTime) {
                    "Unchanged refresh reposted the running notification"
                }
                messages.append("PASS: unchanged refresh preserves notification instead of republishing surfaces\n"); passed++

                timers.refresh(forceAlarm = true)
                check(notificationManager.activeNotifications.first { it.id == 700 }.postTime == originalPostTime)
                delay(20)
                timers.refresh(forcePresentation = true)
                // notify() returns before NotificationManager has necessarily replaced the record.
                kotlinx.coroutines.withTimeout(1500) {
                    while (notificationManager.activeNotifications.none { it.id == 700 && it.postTime > originalPostTime }) delay(20)
                }
                notificationManager.cancel(700)
                repeat(30) { if (notificationManager.activeNotifications.any { it.id == 700 }) delay(20) }
                check(notificationManager.activeNotifications.none { it.id == 700 })
                timers.refresh(restoreNotification = true)
                repeat(30) { if (notificationManager.activeNotifications.none { it.id == 700 }) delay(20) }
                check(notificationManager.activeNotifications.any { it.id == 700 })
                messages.append("PASS: alarm invalidation avoids repaint; explicit surface refresh and notification restoration work\n"); passed++

                val goalRevision = timers.state.value.revision
                val postBeforeGoal = notificationManager.activeNotifications.first { it.id == 700 }.postTime
                timers.saveDailyGoal(6)
                timers.refresh()
                check(timers.state.value.revision == goalRevision)
                check(notificationManager.activeNotifications.first { it.id == 700 }.postTime == postBeforeGoal)
                messages.append("PASS: daily goal changes preserve live timer actions and notification post time\n"); passed++

                val runningNotice = notificationManager.activeNotifications.first { it.id == 700 }.notification
                runOnMainSync {
                    if (android.os.Build.VERSION.SDK_INT >= 36) {
                        check(runningNotice.contentView == null)
                        check(runningNotice.extras.getBoolean("android.requestPromotedOngoing"))
                        check(runningNotice.hasPromotableCharacteristics())
                        check(runningNotice.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
                        check(runningNotice.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
                        check(runningNotice.publicVersion.extras.getString(Notification.EXTRA_TITLE) == "Time Left")
                    } else {
                        val content = runningNotice.contentView.apply(context, FrameLayout(context))
                        check(content.findViewById<Chronometer>(R.id.notification_countdown).isCountDown)
                        check(content.findViewById<Chronometer>(R.id.notification_countdown).visibility == View.VISIBLE)
                        val public = runningNotice.publicVersion.contentView.apply(context, FrameLayout(context))
                        check(public.findViewById<TextView>(R.id.notification_title).text.toString() == "Time Left")
                    }
                    val rounding = Chronometer(context).apply {
                        isCountDown = true
                        base = countdownChronometerBase(1500, SystemClock.elapsedRealtime(), android.os.Build.VERSION.SDK_INT >= 36)
                    }
                    check(rounding.text.toString() == "00:02") { "Native countdown rounded down: ${rounding.text}" }
                    rounding.stop()
                }
                messages.append("PASS: running notification has a real countdown; lock-screen content is private; fractional seconds round up\n"); passed++

                timers.setShowOngoing(false)
                timers.refresh(restoreNotification = true)
                withTimeout(3_000) {
                    while (notificationManager.activeNotifications.any { it.id == 700 }) delay(25)
                }
                check(!TimerCoordinator(context).showOngoing.value && timers.state.value.active == first)
                timers.setShowOngoing(true)
                withTimeout(3_000) {
                    while (notificationManager.activeNotifications.none { it.id == 700 }) delay(25)
                }
                messages.append("PASS: ongoing controls turn off and back on without replacing the timer\n"); passed++
                val runningRevision = timers.state.value.revision
                TimerReceiver.action(context, TimerReceiver.PAUSE, runningRevision).send()
                repeat(30) {
                    if (TimerStore(context).read().active?.isPaused == true) return@repeat
                    delay(50)
                }
                check(TimerStore(context).read().active?.isPaused == true) { "Real Pause PendingIntent did not reach the receiver" }
                val paused = timers.state.value.active!!
                check(paused.isPaused)
                val left = paused.remaining(System.currentTimeMillis(), SystemClock.elapsedRealtime(), timers.bootCount())
                delay(150)
                timers.refresh()
                check(timers.state.value.active!!.pausedRemaining == left)
                check(TimerStore(context).read().active == paused)
                messages.append("PASS: pause freezes and persists remaining time\n"); passed++

                val activeNotification = context.getSystemService(NotificationManager::class.java).activeNotifications.first { it.id == 700 }.notification
                check(!activeNotification.extras.getBoolean("android.showChronometer"))
                check(activeNotification.actions.first().title.toString() == "Resume")
                runOnMainSync {
                    val content = activeNotification.contentView.apply(context, FrameLayout(context))
                    check(content.findViewById<Chronometer>(R.id.notification_countdown).visibility == View.GONE)
                    check(content.findViewById<TextView>(R.id.notification_paused).text.toString() == formatCountdown(left))
                }
                messages.append("PASS: paused notification is static and offers Resume\n"); passed++

                runOnMainSync {
                    for ((layout, compact) in listOf(R.layout.timer_widget to false,
                            R.layout.timer_widget_small to true, R.layout.focus_widget to true)) {
                        fun widget(timer: Countdown?) = TimerWidget.views(context, TimerState(active = timer),
                            timers.bootCount(), layout, compact)
                        val existing = widget(null).apply(context, FrameLayout(context))
                        val action = existing.findViewById<TextView>(R.id.widget_primary)
                        check(action.contentDescription == "Start 25 min focus")
                        widget(first).reapply(context, existing)
                        check(action.contentDescription == "Pause") { "Running widget still announces an old action" }
                        widget(paused).reapply(context, existing)
                        check(action.contentDescription == "Resume")
                    }
                }
                messages.append("PASS: reusing each launcher layout updates the spoken action from Start to Pause to Resume\n"); passed++
                runOnMainSync {
                    val density = context.resources.displayMetrics.density
                    fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), View.MeasureSpec.EXACTLY)
                    val start = System.currentTimeMillis()
                    val lengthy = Countdown.duration(TimerKind.FOCUS, 125, start, 0, -1).pause(start + 2 * MINUTE, 0, -1)
                    for ((width, height, layout) in listOf(Triple(80, 100, R.layout.focus_widget),
                            Triple(140, 56, R.layout.timer_widget_small), Triple(252, 160, R.layout.timer_widget))) {
                        val view = TimerWidget.views(context, TimerState(active = lengthy), timers.bootCount(),
                            layout, layout != R.layout.timer_widget, wide = width >= 252).apply(context, FrameLayout(context))
                        repeat(2) {
                            view.measure(exact(width), exact(height))
                            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                        }
                        val clock = view.findViewById<TextView>(R.id.widget_idle)
                        check(clock.layout.getEllipsisCount(0) == 0 && clock.layout.getLineEnd(0) == clock.text.length)
                        val action = view.findViewById<TextView>(R.id.widget_primary)
                        check(action.background.isStateful) { "Widget actions must show press and focus feedback" }
                        val rect = android.graphics.Rect()
                        action.getDrawingRect(rect)
                        (view as ViewGroup).offsetDescendantRectToMyCoords(action, rect)
                        check(rect.top >= 0 && rect.bottom <= view.height && rect.height() >= (48 * density).toInt())
                    }
                }
                messages.append("PASS: the smallest widgets fit a long paused countdown and the Resume target\n"); passed++

                val extend = activeNotification.actions.single { it.title == "+1 min" }.actionIntent
                val beforeExtension = timers.state.value.revision
                extend.send()
                kotlinx.coroutines.withTimeout(1500) {
                    while (timers.state.value.revision == beforeExtension) delay(20)
                }
                check(TimerStore(context).read().active!!.pausedRemaining == left + MINUTE)
                timers.handleAction(TimerReceiver.EXTEND, beforeExtension)
                check(timers.state.value.active!!.pausedRemaining == left + MINUTE)
                check(timers.state.value.active!!.id == first.id && timers.state.value.focusMinutes == 25)
                messages.append("PASS: a notification extends the paused focus once without changing identity or preset\n"); passed++

                timers = TimerCoordinator(context)
                timers.refresh()
                check(timers.state.value.active!!.pausedRemaining == left + MINUTE)
                timers.handleAction(TimerReceiver.RESUME, timers.state.value.revision)
                check(!timers.state.value.active!!.isPaused)
                timers.handleAction(TimerReceiver.PAUSE, runningRevision)
                check(!timers.state.value.active!!.isPaused)
                timers.extend(first.id, 1)
                check(timers.state.value.active!!.durationMillis == 27 * MINUTE)
                messages.append("PASS: reload/resume/extend preserve identity and reject stale Pause\n"); passed++

                val oldStop = timers.state.value.revision
                timers.handleAction(TimerReceiver.STOP, oldStop)
                check(timers.state.value.active == null && timers.state.value.focusFinishedAt == originalHistory)
                timers.startDuration(TimerKind.BREAK, 5)
                val replacement = timers.state.value.active!!.id
                timers.handleAction(TimerReceiver.STOP, oldStop)
                check(timers.state.value.active!!.id == replacement)
                timers.clear()
                timers.handleAction(TimerReceiver.START_FOCUS, initialRevision)
                check(timers.state.value.active == null)
                messages.append("PASS: stop does not count focus; stale Stop/Start cannot affect replacement\n"); passed++

                val now = System.currentTimeMillis()
                timers.startUntil(TimerKind.EVENT, "Calendar deadline", now + 5 * MINUTE)
                val event = timers.state.value.active!!
                timers.pauseOrResume(event.id)
                check(timers.state.value.active == event && !event.canPause)
                check(runCatching { timers.extend(event.id, 1) }.isFailure)
                check(timers.state.value.active!!.endsAt == event.endsAt)
                timers.clear()
                messages.append("PASS: calendar deadlines cannot be paused or extended\n"); passed++

                val finished = Countdown.duration(TimerKind.FOCUS, 1, now, SystemClock.elapsedRealtime(), timers.bootCount())
                TimerStore(context).write(TimerState(completed = finished, focusesInCycle = 4, revision = 1000))
                timers = TimerCoordinator(context)
                timers.handleAction(TimerReceiver.START_NEXT, 1000)
                check(timers.state.value.active!!.kind == TimerKind.LONG_BREAK)
                check(timers.state.value.active!!.durationMillis == 15 * MINUTE)
                timers.clear()
                messages.append("PASS: next-session widget action selects long break after fourth focus\n"); passed++

                val ready = timers.state.value
                timers.handleAction(TimerReceiver.START_PLAN, ready.revision)
                val planned = timers.state.value.active!!
                check(planned.plannedBreakMinutes == 15 && TimerStore(context).read().active == planned)
                val expiredPlan = planned.copy(startedAt = now - 25 * MINUTE, endsAt = now, elapsedDeadline = null)
                TimerStore(context).write(timers.state.value.copy(active = expiredPlan))
                timers = TimerCoordinator(context)
                timers.refresh()
                val done = timers.state.value
                check(done.completed?.id == planned.id && done.active == null && done.nextSessionMinutes == 15)
                runOnMainSync {
                    val widget = TimerWidget.views(context, done, timers.bootCount(), R.layout.timer_widget, false, wide = true)
                        .apply(context, FrameLayout(context))
                    check(widget.findViewById<TextView>(R.id.widget_idle).text == "15:00")
                    check(widget.findViewById<TextView>(R.id.widget_extra).text == "Done")
                }
                timers.handleAction(TimerReceiver.START_NEXT, done.revision)
                timers.handleAction(TimerReceiver.DONE, done.revision)
                timers.dismissCompletion(planned.id)
                val resting = timers.state.value
                check(resting.active?.kind == TimerKind.BREAK && resting.focusesInCycle == 1)
                check(resting.active?.durationMillis == 15 * MINUTE && resting.breakMinutes == 5)
                runOnMainSync {
                    val widget = TimerWidget.views(context, resting, timers.bootCount(), R.layout.timer_widget, false, wide = true)
                        .apply(context, FrameLayout(context))
                    check(widget.findViewById<TextView>(R.id.widget_title).text == "Break")
                }
                if (android.os.Build.VERSION.SDK_INT >= 36) {
                    withTimeout(3_000) {
                        while (notificationManager.activeNotifications.none {
                            it.id == 700 && it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() == "Break"
                        }) delay(25)
                    }
                }
                timers.clear()
                messages.append("PASS: planned rest survives recovery and starts only on request, preserving presets\n"); passed++

                // Old v0.2.2 schema: migration keeps settings and history, adds safe defaults.
                prefs.edit().putString("state", """{"focusMinutes":35,"breakMinutes":7,"focusFinishedAt":[$now]}""").commit()
                val migrated = TimerStore(context).read()
                check(migrated.focusMinutes == 35 && migrated.breakMinutes == 7)
                check(migrated.focusFinishedAt == listOf(now) && migrated.longBreakMinutes == 15 && migrated.longBreakEvery == 4)
                timers = TimerCoordinator(context)
                timers.refresh()
                val imported = timers.state.value
                check(imported.progress!!.summary(java.time.LocalDate.now()).totalFocuses == 1L)
                val migrationRevision = imported.revision
                timers.refresh()
                check(timers.state.value.progress == imported.progress && timers.state.value.revision == migrationRevision)
                messages.append("PASS: v0.2.2 settings and history migrate without reset\n"); passed++

                for (damaged in listOf("{", """{"focusMinutes":37,"replica":"invalid"}""",
                        """{"progress":{"trackedFrom":"2026-04-14","days":{"damaged":4}}}""",
                        """{"focusFinishedAt":"not an array"}""", """{"active":{"id":"incomplete"}}""")) {
                    check(prefs.edit().putString("state", damaged).commit())
                    check(runCatching { TimerCoordinator(context).refresh() }.isFailure)
                    check(prefs.getString("state", null) == damaged)
                }
                TimerStore(context).write(imported)
                check(TimerCoordinator(context).state.value == imported)
                messages.append("PASS: damaged timer, history and receipts block replacement until repaired\n"); passed++

                TimerStore(context).write(TimerState(revision = 2000))
                timers = TimerCoordinator(context)
                timers.startDuration(TimerKind.FOCUS, 1)
                val timer = timers.state.value.active!!
                // Set an actually due persisted deadline, then let the Android coordinator settle it.
                val due = timer.copy(startedAt = now - 2 * MINUTE, endsAt = now - MINUTE,
                    elapsedDeadline = SystemClock.elapsedRealtime() - MINUTE)
                TimerStore(context).write(timers.state.value.copy(active = due))
                timers = TimerCoordinator(context)
                timers.refresh()
                val settled = timers.state.value
                check(settled.active == null && settled.focusFinishedAt.size == 1 && settled.focusesInCycle == 1)
                check(settled.progress!!.summary(java.time.LocalDate.now()).xp == 10L)
                timers.refresh()
                check(timers.state.value.focusFinishedAt.size == 1)
                // NotificationManager dispatch is asynchronous; wait for the real post.
                repeat(30) { if (notificationManager.activeNotifications.none { it.id == 701 }) delay(50) }
                val finish = notificationManager.activeNotifications.first { it.id == 701 }.notification
                check(finish.actions.map { it.title.toString() } == listOf("Start short break", "Done"))
                messages.append("PASS: due timer completes once and finish notification offers next break\n"); passed++
                timers.saveDailyGoal(7)
                timers.saveSettings(null, null, null, null)
                check(timers.state.value.revision == settled.revision)
                val restoredProgress = TimerStore(context).read().progress!!
                check(restoredProgress.dailyGoal == 7 && restoredProgress.summary(java.time.LocalDate.now()).xp == 10L)
                // These fixture coordinators are deliberately separate from the app singleton.
                // Dispatch the revision retained by the already-rendered next-session action.
                timers.handleAction(TimerReceiver.START_NEXT, settled.revision)
                val started = TimerStore(context).read().active
                check(started?.kind == TimerKind.BREAK) { "Goal edit invalidated the existing next-session action" }
                timers.handleAction(TimerReceiver.START_NEXT, settled.revision)
                check(TimerStore(context).read().active == started)
                check(TimerStore(context).read().progress!!.summary(java.time.LocalDate.now()).xp == 10L)
                messages.append("PASS: progress persists once; goal edits preserve earned XP and existing next-session actions\n"); passed++
                timers.clear()

                val timerNotifications = dev.calendarquiet.timer.TimerNotifications(context)
                timerNotifications.clearFinished()
                timerNotifications.setPlayOnFinish(false)
                val silentState = TimerState(active = due)
                TimerStore(context).write(silentState)
                timers = TimerCoordinator(context)
                timers.refresh()
                repeat(30) { if (notificationManager.activeNotifications.none { it.id == 701 }) delay(50) }
                val silentFinish = notificationManager.activeNotifications.first { it.id == 701 }.notification
                check(silentFinish.channelId == finish.channelId)
                check(silentFinish.visibility == android.app.Notification.VISIBILITY_PRIVATE)
                check(silentFinish.group != null && silentFinish.groupAlertBehavior == android.app.Notification.GROUP_ALERT_SUMMARY)
                check(silentFinish.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0)
                check(silentFinish.actions.map { it.title.toString() } == listOf("Start short break", "Done"))
                check(silentFinish.actions.all { it.actionIntent != null })
                timerNotifications.clearFinished()
                messages.append("PASS: disabling finish sound keeps the notification and action on the same channel, with alerts suppressed\n"); passed++

                timerNotifications.setPlayOnFinish(true)
                val lateDue = due.copy(startedAt = now - 7 * MINUTE, endsAt = now - 6 * MINUTE,
                    elapsedDeadline = SystemClock.elapsedRealtime() - 6 * MINUTE)
                TimerStore(context).write(TimerState(active = lateDue))
                timers = TimerCoordinator(context)
                timers.refresh()
                repeat(30) { if (notificationManager.activeNotifications.none { it.id == 701 }) delay(50) }
                val latePost = notificationManager.activeNotifications.first { it.id == 701 }
                val lateFinish = latePost.notification
                check(lateFinish.channelId == finish.channelId)
                check(lateFinish.visibility == android.app.Notification.VISIBILITY_PRIVATE)
                check(lateFinish.group != null && lateFinish.groupAlertBehavior == android.app.Notification.GROUP_ALERT_SUMMARY)
                check(lateFinish.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0)
                check(lateFinish.actions.map { it.title.toString() } == listOf("Start short break", "Done"))
                check(lateFinish.actions.all { it.actionIntent != null })
                timers.refresh()
                check(timers.state.value.active == null && timers.state.value.focusFinishedAt.size == 1)
                check(notificationManager.activeNotifications.first { it.id == 701 }.postTime == latePost.postTime)
                timerNotifications.clearFinished()
                messages.append("PASS: late timer posts one silent finish notification with a next-session action, even with finish sound enabled\n"); passed++

                val provider = dev.calendarquiet.data.DeviceCalendars(context)
                val uiCalendars = dev.calendarquiet.data.UiCalendars(provider)
                val window = dev.calendarquiet.core.CalendarWindow(now, now + 7 * 24 * dev.calendarquiet.core.HOUR, null)
                val beforeSources = dev.calendarquiet.data.DeviceCalendars.sourceReads.get()
                val beforeEvents = dev.calendarquiet.data.DeviceCalendars.eventReads.get()
                kotlinx.coroutines.coroutineScope {
                    val a = async { uiCalendars.sources() }
                    val b = async { uiCalendars.events(window) }
                    val c = async { uiCalendars.events(window) }
                    a.await(); check(b.await() == c.await())
                }
                check(dev.calendarquiet.data.DeviceCalendars.sourceReads.get() == beforeSources + 1)
                val expectedQueries = if (uiCalendars.peekSources().orEmpty().any { it.includedByDefault }) 1 else 0
                check(dev.calendarquiet.data.DeviceCalendars.eventReads.get() == beforeEvents + expectedQueries)
                val readsAfterFirst = dev.calendarquiet.data.DeviceCalendars.eventReads.get()
                check(uiCalendars.events(window.copy(selectedIds = emptySet())).isEmpty())
                check(dev.calendarquiet.data.DeviceCalendars.eventReads.get() == readsAfterFirst)
                uiCalendars.invalidate()
                check(uiCalendars.peekSources() == null && uiCalendars.peekEvents(window) == null)
                uiCalendars.events(window)
                check(dev.calendarquiet.data.DeviceCalendars.sourceReads.get() == beforeSources + 2)
                messages.append("PASS: UI calendar reads coalesce, reuse sources, preserve empty selection and reload after invalidation\n"); passed++

                val unavailable = object : android.content.ContentProvider() {
                    override fun onCreate() = true
                    override fun query(uri: android.net.Uri, columns: Array<out String>?, selection: String?,
                        args: Array<out String>?, order: String?): android.database.Cursor? = null
                    override fun getType(uri: android.net.Uri): String? = null
                    override fun insert(uri: android.net.Uri, values: android.content.ContentValues?) = error("Read only")
                    override fun update(uri: android.net.Uri, values: android.content.ContentValues?,
                        selection: String?, args: Array<out String>?) = error("Read only")
                    override fun delete(uri: android.net.Uri, selection: String?, args: Array<out String>?) = error("Read only")
                }
                val missing = dev.calendarquiet.data.DeviceCalendars(object : android.content.ContextWrapper(context) {
                    override fun getContentResolver() = android.content.ContentResolver.wrap(unavailable)
                })
                check(runCatching { missing.calendars() }.exceptionOrNull() is IllegalStateException)
                val source = dev.calendarquiet.core.CalendarSource(1, "Local", "", "LOCAL", true, true)
                check(runCatching { missing.events(window.from, window.until, null, listOf(source)) }
                    .exceptionOrNull() is IllegalStateException)
                messages.append("PASS: a missing calendar cursor reports an error instead of an empty schedule\n"); passed++

                val automation = context.quietApp.automation
                check(!automation.store.enabled) { "Run smoke checks with optional quiet automation paused" }
                val initialReminders = automation.eventReminders.value
                try {
                    automation.setEventReminders(initialReminders.copy(enabled = false))
                    val pausedStatus = automation.status.value
                    repeat(4) { delay(20); automation.reconcile(fromUi = true) }
                    check(automation.status.value === pausedStatus)
                    delay(20); automation.reconcile()
                    check(automation.status.value.lastRefresh > pausedStatus.lastRefresh)
                    messages.append("PASS: paused UI resumes avoid repeated effects; explicit system reconciliation still runs\n"); passed++

                    automation.setEventReminders(initialReminders.copy(enabled = true))
                    val activeStatus = automation.status.value
                    delay(20); automation.reconcile(fromUi = true)
                    val refreshed = automation.status.value
                    check(!automation.store.enabled && refreshed.lastRefresh > activeStatus.lastRefresh)
                    check(refreshed.nextWake > refreshed.lastRefresh && refreshed.reminderError == null)
                    messages.append("PASS: event reminders refresh and schedule independently of quiet rules\n"); passed++
                } finally {
                    automation.setEventReminders(initialReminders)
                }

                val oldRules = automation.store.prefs.getString("rules", null)
                try {
                    check(automation.store.prefs.edit().putString("rules", """
                        [
                          {"id":"old-silent","name":"Old Silent","marker":"#focus","soundMode":"SILENT","enabled":true},
                          {"id":"mixed","name":"Reminder and snooze","marker":"#focus","soundMode":"VIBRATE",
                           "calendarIds":[7],"leadMinutes":5,"reminderText":"Start work","reminderLeadMinutes":10,
                           "hiddenPackages":["example.chat"],"hideMinutes":30,"enabled":true}
                        ]
                    """.trimIndent()).commit())
                    val (silent, mixed) = automation.store.rules()
                    check(!silent.enabled && !silent.hasActions && silent.id == "old-silent")
                    check(mixed.enabled && mixed.reminderText == "Start work" && mixed.reminderLeadMinutes == 10)
                    check(mixed.calendarIds == setOf(7L) && mixed.hiddenPackages == setOf("example.chat"))
                    check(mixed.leadMinutes == 5 && mixed.hideMinutes == 30)
                    automation.store.saveRules(listOf(silent, mixed.copy(name = "Updated")))
                    check(automation.store.rules() == listOf(silent, mixed.copy(name = "Updated")))
                } finally {
                    automation.store.prefs.edit().putString("rules", oldRules).commit()
                }
                messages.append("PASS: sound-only rules remain editable and disabled, mixed rules keep reminders and snooze settings\n"); passed++

                checkReminderActions(notificationManager)
                messages.append("PASS: private calendar reminders have separate Done actions for repeated occurrences\n"); passed++

                fun widgetText(view: View): Sequence<CharSequence> = when (view) {
                    is TextView -> sequenceOf(view.text)
                    is ViewGroup -> (0 until view.childCount).asSequence().flatMap { widgetText(view.getChildAt(it)) }
                    else -> emptySequence()
                }
                runOnMainSync {
                    val event = Countdown(kind = TimerKind.EVENT, title = "PRIVATE_EVENT_TITLE", startedAt = now, endsAt = now + 5 * MINUTE)
                    val focus = Countdown(kind = TimerKind.FOCUS, title = "PRIVATE_FOCUS_LABEL", startedAt = now,
                        endsAt = now + 5 * MINUTE, pausedRemaining = 4 * MINUTE)
                    for ((layout, compact) in listOf(R.layout.timer_widget to false, R.layout.timer_widget_small to true, R.layout.focus_widget to true)) {
                        for ((timer, expectedLabel) in listOf(event to if (compact) "Event" else "Calendar countdown",
                                focus to if (compact) "Paused" else "Paused · Focus")) {
                            val views = TimerWidget.views(context, TimerState(active = timer), timers.bootCount(), layout, compact)
                            val view = views.apply(context, FrameLayout(context))
                            check(view.findViewById<TextView>(R.id.widget_title).text.toString() == expectedLabel)
                            check(widgetText(view).none { it.contains(timer.title) })
                        }
                    }
                }
                messages.append("PASS: all widget layouts omit private calendar titles and custom focus labels\n"); passed++
            }
        } catch (exception: Throwable) {
            failure = exception
        } finally {
            prefs.edit().putString("state", saved).commit()
            sounds.edit().putBoolean("show_ongoing", ongoing).putBoolean("on_start", startSound).putBoolean("on_finish", finishSound).commit()
        }
        val error = failure
        finish(if (error == null) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("stream", if (error == null) "\n$messages\nOK ($passed checks)\n" else "\n$messages\nFAILED: ${error.stackTraceToString()}")
            putInt("passed", passed)
        })
    }

    private suspend fun checkReminderActions(manager: NotificationManager) {
        val notifier = ReminderNotifications(targetContext)
        val start = System.currentTimeMillis() + 10 * MINUTE
        val event = CalendarEvent(9, 7, "Private meeting", "#work", start, start + 30 * MINUTE)
        val rule = Rule(name = "Work", marker = "#work", reminderText = "Prepare for {event}")
        val week = 7 * 24 * 60 * MINUTE
        val first = Session(rule, event)
        val next = Session(rule, event.copy(start = start + week, end = event.end + week))
        val keys = setOf(first.reminderKey, next.reminderKey)
        fun active() = manager.activeNotifications.filter { it.tag in keys }
        try {
            check(notifier.post(first) && notifier.post(next))
            withTimeout(3_000) { while (active().size != 2) delay(25) }
            val notice = active().single { it.tag == first.reminderKey }.notification
            val action = checkNotNull(notice.actions?.singleOrNull { it.title.toString() == "Done" }) {
                "Missing one-tap reminder dismissal"
            }
            check(notice.visibility == Notification.VISIBILITY_PRIVATE)
            val redacted = checkNotNull(notice.publicVersion).extras
            for (field in listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT)) {
                val value = redacted.getCharSequence(field).toString()
                check(!value.contains(event.title) && !value.contains("Prepare"))
            }
            action.actionIntent.send()
            withTimeout(3_000) { while (active().any { it.tag == first.reminderKey }) delay(25) }
            check(active().single().tag == next.reminderKey)
        } finally {
            active().forEach { manager.cancel(it.tag, it.id) }
        }
    }
}
