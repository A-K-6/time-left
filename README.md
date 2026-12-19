# Time Left

Time Left is a local timer for focus sessions, breaks, calendar events and free time on Android, macOS and Linux.

| Platform | Get Time Left |
| --- | --- |
| macOS · Apple silicon and Intel | [Download the Mac installer (.pkg)](https://github.com/A-K-6/time-left/releases/download/desktop-v0.2.0/time-left-macos.pkg) · [ZIP and checksums](https://github.com/A-K-6/time-left/releases/tag/desktop-v0.2.0) |
| Android 13+ | [Download the signed APK](https://github.com/A-K-6/time-left/releases/download/v0.6.4/time-left-0.6.4.apk) · [Android release](https://github.com/A-K-6/time-left/releases/tag/v0.6.4) |
| Linux · x86-64 | [Debian / Ubuntu (.deb)](https://github.com/A-K-6/time-left/releases/download/desktop-v0.2.0/time-left_0.2.0-1_amd64.deb) · [Portable archive](https://github.com/A-K-6/time-left/releases/download/desktop-v0.2.0/time-left-linux-x86_64.tar.gz) |

On Mac, quit any older copy, double-click the `.pkg`, follow the installer, then open **Time Left Desktop** in **Applications**. This preview is unsigned and hasn’t been notarized. If macOS blocks it, see [Apple’s guidance](https://support.apple.com/en-us/102445).

In the desktop preview, choose **Open calendar** to plan your day or week. Click or drag to create events, move them between time slots, and choose which calendars feed your timer. Start locally, open a read-only `.ics` file, or [connect Google Calendar](desktop/README.md#connect-google-calendar) with your own Google Desktop OAuth client. **Mini timer** keeps the countdown on top.

Developed by [Aeen Karimian](https://github.com/A-K-6). The project is available under the [MIT License](LICENSE).

## In development

The downloads above are the published builds. The [desktop 0.3.0 source](desktop/README.md) makes **Time Left** the main Mac app, adds device calendars and brings focus and screen-time history together. Android 0.7.0 reads the existing system calendar and can show recent screen and app activity in **Progress → Device usage → View**. Select a day in the focus chart to change the report. Usage Access is optional and can be revoked in Android Settings. Android keeps recent events for a limited time, so reports may be partial. No background usage tracker runs.

On desktop, press **?** in the calendar to see editing shortcuts. Android opens the installed calendar editor for new events and changes. Review and save the event there. With a keyboard focused in Android’s calendar, use **C / N** for new, **D / M** for day or month and **T** for today.

On all three platforms, switch directly between Focus and Break, including when paused. Confirm the new duration to replace the current countdown. Cancel to leave it alone. Interrupted sessions do not earn a completion.

## Android timers

The following sections cover the Android app, built with Kotlin and Compose Material 3. It keeps the original `dev.calendarquiet` package for compatible upgrades. The earlier Calendar Quiet tools remain available. See the [Android privacy policy](app/src/main/res/raw/privacy_policy.txt) for how the app uses calendar and notification access.

The **Timer** tab is the home screen. Nothing starts automatically:

- **Pomodoro:** customize focus, short break and long break lengths (1–180 minutes), with a long break after 1–12 completed focuses (default: 25/5/15 minutes, every four focuses). Pause/resume, add one minute, name your focus, or start a 15/25/50-minute quick session without changing your usual length. The circular countdown has a fullscreen view with optional Keep screen on. Each next session starts with a tap; unfinished sessions never count as completed. A short focus can fit the gap before your next event without changing your usual length.
- **Current event:** choose an event already in progress and count down to its end. Overlapping events are offered individually.
- **Free time:** count down to the next timed busy event, or choose a custom end time. Calendar selection is independent of quiet rules. Declined, all-day, cancelled and explicitly free events do not block free time. Suggestions look ahead seven days; an empty calendar is not presented as unlimited free time.

One active timer is shared by the app, an ongoing notification, the lock screen (subject to system settings), and two native home-screen widgets: **Time Left** with timer controls and **Time Left · Quick Focus** with a compact primary action. Both start the suggested next focus/break, pause/resume the active duration timer and share the same saved state. The larger widget also offers Stop; smaller footprints keep one primary action. Add either from the Timer page or the launcher's widget picker. The notification also offers Pause/Resume and Stop, and the finish notification can start the next session with a tap. Calendar/free-time timers keep their actual deadlines and cannot be paused or extended. Old/repeated action buttons cannot control a newer session. Automatic cycles are deferred.

The notification puts live countdown digits in both its compact and expanded views; paused time stays still. Full screen uses large native clock digits on black, with Pause/Resume, +1 minute and End controls. It supports event/free-time countdowns too. **Keep screen on is off by default** and applies only while an unpaused timer is visible. The underlying dial stops while full screen is open. UI clocks and calendar observers stop when the activity leaves the foreground; ordinary refreshes preserve an unchanged alarm and notification.

Allow notifications to see the timer outside the app and receive a finish notification. Allow **Alarms & reminders** for precise completion. Without this access, Android may delay the finish alert and the widget's completed state; the ongoing notification expires at the deadline. Timer cues play once using alarm volume and still obey your phone’s Do Not Disturb settings. Open **Sounds & vibration** on the Timer page to customize separate focus, break and calendar-timer sounds, test each tone, and enable or disable cues at session start and timer finish. The finish notification and next-session button stay silent when the finish sound is off or the app detects completion more than five minutes after the deadline. Tone and vibration choices are stored in Android notification settings. Explicit sound/importance choices from the previous finish-alert channel are preserved when upgrading.

Timers are saved before scheduling. Running duration timers use elapsed realtime; calendar/free-time timers use a wall-clock deadline. A paused duration stores its remaining time and has no completion alarm; resuming establishes a new deadline, including after a reboot. Boot, clock changes, app upgrades and granting exact-alarm access reconcile active timers. Revoking exact-alarm access can stop the process and cancel alarms; reopen the app to reconcile using the remaining access. The app does not run a per-second background service: Android renders notification/widget chronometers, and one AlarmManager callback handles completion. Force-stopping the app prevents callbacks until it is opened again.

Calendar-derived timers capture the deadline at Start. Calendar edits refresh suggestions while the Timer page is open, but do not move a running timer's deadline in this base version. Calendar sync freshness is owned by the phone's calendar account. A duration timer recovered after a reboot uses its last saved wall-clock deadline.

Open **Calendar → Change → Use Google calendars** to use your Google calendars for both the calendar views and Timer suggestions. The source picker shows each account and its provider, including calendars hidden in the phone's calendar display. Explicit selections read those calendars' stored events regardless of phone visibility. The default **Use all visible calendars** follows the phone's visibility and sync flags. A sync-disabled calendar can show cached events when explicitly selected, but its account must resume syncing to receive updates. Empty or unavailable selections never fall back to another account. Quiet rules retain their independent selections.

**Refresh** reloads Android's stored calendar events. It does not fetch directly from Google. **Account sync settings** opens Android's calendar-account settings; enable Calendar sync for the correct Google account there. Source lists and events reload on return and when Android reports calendar changes. Google Calendar, Xiaomi Calendar and other apps can share the same Android Calendar Provider; account names and provider labels identify which calendar owns each event. If Google calendars are absent from the picker, check their device sync first. Data held only inside another app or on the web cannot be read through the provider.

This version implements standard Android notifications and widgets. The ordinary status bar shows the app's timer icon; a numeric status chip, Xiaomi HyperIsland integration, and always-on-display behavior are not claimed. Physical Xiaomi/Samsung behavior still needs device validation.

## Progress

The **Progress** tab turns completed focus sessions into a year heatmap, a daily target, XP, levels, streaks and six milestones. Tap a heatmap cell or **Choose day** to inspect a date. Set a target of 1–12 completed focuses per day. Each completed Focus earns **10 XP**, regardless of duration; each 100 XP advances a level. Breaks, calendar/free-time timers and unfinished sessions earn none. A streak needs at least one completed focus per local day; yesterday's streak stays available throughout today.

Rewards stay on this device and survive timer-history pruning. Existing saved completions are imported once; older unavailable history is marked incomplete. Daily dates are anchored when completion is recorded. Changing the daily target changes shading and target progress, while keeping earned XP and streaks. See [progress validation](docs/progress-validation.md). Quiet Schedule is available under **Rules → View quiet schedule**.

## Optional quiet rules

Add a marker such as `#focus` to an event title or description in Google Calendar, then configure the matching rule in Calendar Quiet:

- Show a **custom reminder** before the event. `{event}` inserts the event title.
- **Snooze ordinary notifications from selected apps** until the scheduled event end or for a fixed duration measured from rule activation, capped at the event end.

Rules can match all visible synced calendars or a selected subset. Matching is case-insensitive and uses whole markers: `#focus` does not match `#focused`. Recurring occurrences and calendar edits are read through Android's Calendar Provider. All-day, cancelled and declined events are excluded from automation.

The **Calendar** tab opens in a scrollable **Day** timeline with hourly lines, calendar-colored event blocks, side-by-side overlaps, an all-day strip and a current-time indicator. Previous/next day and Today navigation are available; the **Month** toggle keeps the month grid and agenda. Select a date in Month to open its day. Tap a timeline event for details, its calendar account, quiet-rule status and, for an event underway, a countdown action. Both views use the same calendar sources as Timer suggestions, including events without rules, all-day events and declined invitations. It works while automation is paused. Select a day to see each matching rule's scheduled, active, disabled or paused state, app snoozing and quiet window; tap a rule to edit it. All-day and declined events remain visible but do not activate rules. Cancelled events are omitted. Missing action permissions are shown alongside the rule, and an active rule does not guarantee that every optional action succeeded.

Each selected app can be snoozed for up to 60 minutes from the start of a continuous quiet window, including any lead time. Overlapping and back-to-back snooze rules for that app share the same limit. An earlier event end or a shorter custom duration can end the window sooner. Home-screen widgets show generic timer labels. Calendar titles and custom focus labels stay out of the widget host.

## Build for Android

Requirements: JDK 17, Android SDK platform 36 and Build Tools 35.0.0. Android Studio can install the SDK packages and configure the SDK path. Alternatively set `ANDROID_HOME` or an untracked `local.properties` containing `sdk.dir=/your/android/sdk`.

```sh
./gradlew :core:test :app:assembleDebug :app:lintRelease
```

Install the debug APK at `app/build/outputs/apk/debug/app-debug.apk` for development. See the [Android release guide](docs/releasing.md) for building the Play bundle and signing APKs for other stores.

v0.6.0 adds local focus progress and rewards without a background ticker or additional permissions. See [progress validation](docs/progress-validation.md) for migration, completion-once and idle-work checks.

v0.5.0 adds bounded calendar snapshots for smoother tab switching, retains visible lists during refresh, and avoids repeated paused-automation cleanup. Fresh data is required before starting calendar-derived timers after invalidation. See [startup and interaction validation](docs/startup-smoothness-validation.md) for measured frame deadlines, CPU, allocations, memory and limits.

v0.4.0 improves countdown presentation and reduces unnecessary work. See [performance and countdown validation](docs/timer-performance-validation.md) for emulator CPU/frame samples, lifecycle checks and their limits. v0.3.0 added native Pomodoro controls and widgets; its [validation](docs/pomodoro-widgets-validation.md) remains historical, along with the earlier [timer-base](docs/timer-base-validation.md) and [day-view/sound](docs/day-view-sound-validation.md) reports. Physical OEM and battery measurements remain unverified.

## Optional quiet-rule setup

1. Install and open the app. Automation starts paused.
2. In **Setup**, allow calendar access. Enable Google Calendar sync on the phone and make the calendar visible in the calendar app.
3. Enable notifications for reminders, notification access for snoozing, or Alarms & reminders for precise timing as needed.
4. Edit the starter Focus rule or add a rule. Select calendars, timing, reminder text and apps to snooze.
5. Put the marker in an event, turn automation on, and inspect **Rules → View quiet schedule**. Enabling automation also applies rules to events already underway.

Calendar Quiet reads calendar data already synced to Android. It has no Google OAuth client, backend, Internet permission, analytics, accessibility service or busy polling loop. Sync freshness depends on the calendar account's own sync settings.

## Background behavior

- One AlarmManager callback handles the next event/reminder/hiding boundary.
- A JobScheduler content-URI trigger reconciles calendar edits; a batched six-hour job provides a fallback refresh.
- Boot, clock/time-zone changes, app upgrades and access changes rebuild the schedule.
- The notification listener checks calendar access before snoozing and recomputes its in-memory windows when it reconnects. Revoking calendar access stops new snoozes. Notification bodies are not saved.
- Rules and runtime settings use a small private SharedPreferences store; no database or dependency-injection framework is needed for this first version.

Version 0.6.2 retires automatic Silent and Vibrate. Earlier previews relied on an app callback to restore sound, and Android can cancel it after a force-stop. A compatible upgrade removes the preview's Do Not Disturb rule and restores the prior ringer mode when the app still owns the applied setting. If Android prevents cleanup, **Setup** shows how to check the old Calendar Quiet mode and ringer settings. Existing reminders and snoozes remain configured. Rules that used only a sound action remain disabled until you give them a new action and turn them on.

## Platform limits

- Without exact-alarm access, Android may delay reminders and snooze timing. Even exact alarms are subject to idle-mode frequency limits. Precise timing uses `SCHEDULE_EXACT_ALARM`.
- A notification listener acts **after posting**. An initial sound or pop-up may still happen.
- Snoozing skips ongoing or non-clearable notifications, group summaries, and notifications marked as calls, alarms, system notifications or media controls. Choose apps whose ordinary notifications you can safely delay.
- Android handles timed notification return. Notifications cancelled by the originating app may not return. Already snoozed notifications keep their scheduled return time after pausing, editing a rule or upgrading. If you extend an event and notifications return while its capped window is still open, they may be snoozed for the time remaining.
- Notifications in a separate work profile may be inaccessible. Device policy and OEM behavior can impose further restrictions.
- A force-stop prevents automation until the app is opened again. Permission revocation can also prevent actions; Setup and status messages expose missing access.
- If a reminder is more than five minutes late, it is skipped rather than producing an old alert on the next refresh.
- This build has not yet been validated on physical Samsung/Xiaomi devices. Battery consumption and background reliability need device measurement; no battery-use figure is claimed.

## Device verification

Use short test events in a calendar you control. Check each case on both Samsung One UI and Xiaomi HyperOS, with the screen off as well as on:

1. Send an ordinary notification from a selected app before and during an event. Verify snoozing and timed return. Confirm unselected apps and ongoing notifications remain visible.
2. Edit, delete, move and repeat events. Check a single reminder per occurrence and the existing-snooze limitation.
3. Reboot, change time zone, revoke and regrant access, and test with exact-alarm access disabled.
4. Check widgets and notifications with battery saver and manufacturer background restrictions enabled.

On Samsung, inspect Sleeping/Deep sleeping apps if scheduled actions are missed. On Xiaomi, inspect background autostart and per-app battery restrictions. Exact menu names vary; the app links to its Android settings. Change these settings only if testing demonstrates a need.

## Code layout

- `desktop/` contains the macOS and Linux application, tests and packaging scripts.
- `core/.../Timers.kt`: countdown clocks, completion counting and calendar suggestions.
- `core/.../FocusProgress.kt`: cumulative daily counts, XP and streaks.
- `app/.../ui/ProgressPage.kt`: heatmap, daily targets and milestones.
- `app/.../timer/`: persistent timer state, alarms, notifications and the widget.
- `app/.../ui/TimerPage.kt`: timer-first Compose UI.

- `core/`: Android-independent marker matching, rule validation, overlap calculation, timing and reminder deduplication, with JVM tests.
- `app/.../data/`: local rules and calendar-provider queries.
- `app/.../automation/`: scheduling, sound control, reminders and notification snoozing.
- `app/.../ui/`: Material rule editor, schedule and setup.

Official API references: [Calendar Provider](https://developer.android.com/identity/providers/calendar-provider), [Alarm scheduling](https://developer.android.com/develop/background-work/services/alarms), [Notification snoozing](https://developer.android.com/reference/android/service/notification/NotificationListenerService#snoozeNotification(java.lang.String,%20long)), [Automatic DND rules](https://developer.android.com/reference/android/app/NotificationManager#setAutomaticZenRuleState(java.lang.String,%20android.service.notification.Condition)).

The included [Gradle Wrapper](gradle/wrapper) and its launch scripts are distributed under the Apache License 2.0. A copy of the license is included in the wrapper JAR. AndroidX and Kotlin dependencies are distributed under their respective upstream licenses.
