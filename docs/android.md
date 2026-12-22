# Android guide

[0.9.11 release notes](../RELEASE_0.9.11_NOTES.md) · [Stable downloads](../README.md#download) · [Verification](../VERIFICATION_0.9.11.md)

## Install or update

For Android 13 and later, open the signed [universal APK](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-0.9.11.apk) and choose **Install** or **Update**.

If you know your device’s ABI, you can choose a smaller standalone APK. Install one file. All use the same release certificate.

[arm64-v8a](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-0.9.11-arm64-v8a.apk) · [armeabi-v7a](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-0.9.11-armeabi-v7a.apk) · [x86_64](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-0.9.11-x86_64.apk) · [x86](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-0.9.11-x86.apk)

## After a restart

On a paired phone or tablet, turn on **Devices → Start sync after restart**. This option starts off on new installs. Upgrading keeps your choice. Time Left can then resume sync after the first unlock following a restart or an app update. Look for the **Time Left · Device sync** notification. No timer screen opens.

Allow notifications, including the **Nearby devices** channel, for automatic startup. If Android restricts background activity, open Time Left to reconnect. Turning off startup leaves the current session running. **Turn off sync** also stops the connection and keeps your trusted devices. [Startup checks and recovery](nearby-devices.md#start-automatically)

## Using Time Left

The timer opens on **Today**. Pick a duration under **Start focus**. Pause and resume in the same part of the screen. On a small phone, scroll for your daily goal and agenda. Wide tablets have a navigation rail and show the timer beside the agenda.

If you have 45 minutes until a meeting, choose **45 min** for one continuous focus. Or choose **25 min → 15 min rest** to leave five minutes free. **Later** leaves the break choice until you finish. The timeline shows how much fits, including any time over.

Tap your daily goal for focus history, or open **Progress → Screen time → Review** to compare apps and sites. Choose **Manage** to change what you save or share. Usage Access provides app time.

### Chrome time

Choose **Manage → Set up Chrome time**. Read the [disclosure](../site/screenshots/0.9.11/chrome-setup.png). If you agree, enable **Time Left · Chrome time** in Android Accessibility. This starts off, including on upgrade. No extension is needed.

Browse in a regular Chrome tab with the address bar visible, then return to **Review → Sites**. Check a domain to mark it distracting. Keep Chrome in your preferred language. If sites are missing, press and hold Chrome’s toolbar shortcut and choose **Edit shortcut → Share this page**. You do not need to share anything. Time Left pauses when it cannot identify a regular tab.

Estimates start after setup and stay on this device. Use **Manage** to stop or delete Chrome time. **Open Chrome usage** still opens Android’s separate Digital Wellbeing report where available. [Setup, limits and Firefox options](screen-time.md#android)

[Phone report](../site/screenshots/0.9.11/phone-sites.png) · [Tablet report](../site/screenshots/0.9.11/tablet-sites.png) · Both examples use synthetic sites.

### App history and devices

**Preview Android history** lets you compare the available system events with a saved day. **Refresh** retries a missing import. After a time zone change, check both sides of midnight. The device picker keeps linked-device dates separate from your local focus calendar.

![Phone review showing screen time and separate marked app and site totals with synthetic data](../site/screenshots/0.9.7/phone-review.png)

**Devices** opens [nearby pairing and sync](nearby-devices.md). Existing devices stay paired. To catch up with a nearby computer on Wi-Fi while your phone uses mobile data, enable [Bluetooth sync](nearby-devices.md#catch-up-over-bluetooth) on both. Sharing screen time is a separate choice.

## Android timers

The following sections cover the Android app, built with Kotlin and Compose Material 3. It keeps the original `dev.calendarquiet` package for compatible upgrades. The earlier Calendar Quiet tools remain available. See the [Android privacy policy](../app/src/main/res/raw/privacy_policy.txt) for how the app uses calendar and notification access.

- **Focus and breaks** use durations of 1–180 minutes. The defaults are 25 minutes for focus, five for a break and 15 for a long break after four completed focuses. Set the interval to any value from one to 12 in **Customize Pomodoro**. Pick a preset or **Custom** for one session. You can also name a focus.
- **Pause**, **Resume** and **+1 min** apply to duration timers. While paused, the clock stays still and the time available before your next event keeps shrinking. To switch modes, choose a different phase and confirm. Only completed focus sessions earn credit.
- **After focus**, start the suggested break, choose a different length or tap **Done for now**. A rest planned for this session stays on this device. It leaves the regular break length and long-break cycle intact. Every session waits for your tap.
- **Current event** counts down to the original end of a meeting in progress. Overlapping meetings are offered individually.
- **Free time** counts down to the next timed busy event, or to an end time you choose. Fixed deadlines cannot pause or extend. Suggestions look ahead seven days. Declined, all-day, cancelled and explicitly free events leave the gap open. The timer works without calendar access.

## Outside the app

Open **Widgets and notifications** from the timer. Choose **Show ongoing timer** to see a running or paused session in notifications. Turning this off leaves your start and finish cues, home screen widgets and nearby sync notification unchanged. The finish notification can start the next session or dismiss the suggestion with **Done**.

| Surface | What to expect |
| --- | --- |
| **Time Left · Quick Focus** | One primary action for the next session, pause or resume. |
| **Time Left · Timer controls** | Resize wider and taller for a combined focus and rest shortcut (25 + 15 by default), **+1 min** while running and **Done** after completion. Smaller layouts prioritize the clock and primary action. |
| Notification and lock screen | Android updates the countdown. Expand to see available actions. The system controls lock screen visibility. The redacted view hides personal labels. |
| Full screen | Large digits and controls. **Keep screen on** defaults to off and applies only to a visible, running timer. |

Use the add buttons where supported or select Time Left in your launcher’s widget picker. Tapping the widget clock or opening a timer notification returns you to the timer. If that interrupts a duration or defaults edit, reopening the same editor restores the draft. Tap **Cancel** to discard it. Both widgets share the same saved timer. They stay visible when idle, hide event and focus names, and can be removed from the home screen. Tap the clock to reopen the timer. Outdated controls cannot act on a newer session.

On Android 16 and later, Time Left requests a [Live Update](https://developer.android.com/develop/ui/views/notifications/live-update) for an eligible locally started running timer. **Live Update settings** opens the system control when available. Android and the manufacturer decide whether to promote the notification. [Xiaomi HyperOS](https://www.mi.com/global/hyperos?id=137) limits island features to supported devices and apps. Use a widget or the normal notification when the island does not appear. A paired timer and a paused timer use standard notifications.

Allow notifications to see the timer outside the app and receive a finish notification. Allow **Alarms & reminders** for precise completion. Without this access, Android may delay the finish alert and the widget's completed state; the ongoing notification expires at the deadline. Timer cues play once using alarm volume and still obey your phone’s Do Not Disturb settings. Open **Sounds & vibration** on the Timer page to customize separate focus, break and calendar-timer sounds, test each tone, and enable or disable cues at session start and timer finish. The finish notification and next-session button stay silent when the finish sound is off or the app detects completion more than five minutes after the deadline. Tone and vibration choices are stored in Android notification settings. Explicit sound/importance choices from the previous finish-alert channel are preserved when upgrading.

Timers are saved before scheduling. Running duration timers use elapsed realtime; calendar/free-time timers use a wall-clock deadline. A paused duration stores its remaining time and has no completion alarm; resuming establishes a new deadline, including after a reboot. Boot, clock changes, app upgrades and granting exact-alarm access reconcile active timers. Revoking exact-alarm access can stop the process and cancel alarms; reopen the app to reconcile using the remaining access. The app does not run a per-second background service: Android renders notification/widget chronometers, and one AlarmManager callback handles completion. Force-stopping the app prevents callbacks until it is opened again.

## Calendar

Tap **Now** to show the current time. From Month or another date, tap **Today**. The app keeps your selected day and scroll position when you visit another tab. On a tablet, the month and agenda can stay beside the day. The calendar follows Android's 12-hour or 24-hour clock setting.

Tap **+** or an empty spot in the day for a 30-minute draft. A tap uses the start of the selected quarter hour. To move a writable event, use the pencil in Today or select the event and choose **Move or edit**. Review the date and calendar before saving in your calendar app. That app controls editing and repeating events. Time Left needs only calendar read access. Keyboard shortcuts include **T** for today, **C** or **N** for a new event and **D** or **M** for day or month.

### Copy to another day in 0.9.12

1. Tap an event. If several share a small space, tap the event count and choose by title, time and calendar.
2. Tap **Copy to…**. The first suggestion is the next day at the same local time. Tap a time in the grid when visible, or use the date and time buttons. Check the end time. If the clock goes back, choose the first or second occurrence of the hour. **Cancel** or Back returns to the original.
3. Choose **Review in calendar**. Pick a writable calendar in the receiving app and check its reminders before saving. Only the title, start, end and all-day setting go to the editor. The original, guests, notes and repeating series stay untouched.
4. When you return, tap **View time** or **View day** to check the proposed slot. You can also dismiss the message and stay where you were.

The preview counts overlaps on your selected calendars. A busy all-day event is listed separately. If a long copy extends past the last date checked, review those later dates in the calendar app. If the original changes while you have it open, close the draft and select the updated event again.

The editor owns the save. **Planned for** shows the slot you sent to the editor, even if you cancelled there. If you changed the time or calendar in the editor, check that destination before trying again. To undo a saved copy, remove the new entry in the calendar app.

### Focus from an event in 0.9.12

Tap the event and check the minutes on **Start focus**. It starts immediately, even when the event is in the future. The suggestion uses whole minutes up to your preset. It ends by the start of a future event, the end of an ongoing event or the end of an all-day span. The next busy timed event in the selected calendars can shorten the suggestion. Check for an overlap warning if something else is in progress.

The timer uses the name **Focus**, leaves your preset alone and starts no automatic break. A later calendar edit won't move its deadline. **View timer** takes you to a running or paused timer. For a live timed event, **Count down to** follows its scheduled finish instead. An ended or declined event, or less than a full minute available, leaves manual focus available from Timer.

A calendar change refreshes suggestions while Today is open. Running countdowns keep their original deadline. Calendar sync freshness depends on the phone’s account. A duration timer recovered after a reboot uses its last saved wall-clock deadline.

Open **Calendar → Change → Use Google calendars** to use your Google calendars for calendar views, timer suggestions and event reminders. The source picker shows each account and its provider, including calendars hidden in the phone's calendar display. Explicit selections read those calendars' stored events regardless of phone visibility. The default **Use all visible calendars** follows the phone's visibility and sync flags. A sync-disabled calendar can show cached events when explicitly selected, but its account must resume syncing to receive updates. Empty or unavailable selections never fall back to another account. Quiet rules retain their independent selections.

**Refresh** reloads Android's stored calendar events. It does not fetch directly from Google. **Account sync settings** opens Android's calendar-account settings; enable Calendar sync for the correct Google account there. Source lists and events reload on return and when Android reports calendar changes. Google Calendar, Xiaomi Calendar and other apps can share the same Android Calendar Provider; account names and provider labels identify which calendar owns each event. If Google calendars are absent from the picker, check their device sync first. Data held only inside another app or on the web cannot be read through the provider.

## Event reminders

[See phone setup](../site/screenshots/0.9.9/phone-setup.png) · [See tablet setup](../site/screenshots/0.9.9/tablet-setup.png)

1. Use **Setup → Choose calendars** to select the calendars you want.
2. Open **Setup → Event reminders**. Allow calendar access and notifications. Choose **At start** or 5, 10, 15 or 30 minutes before the event. The initial choice is 10 minutes.
3. Tap **Test reminder**. Expand the notification and tap **Done**. Tap a meeting notification to open Calendar at the meeting time. If you were editing a rule, return to Rules or use Back to resume the draft.

The switch starts off, including after an upgrade. It covers busy, timed events without a marker and skips declined events. You can leave quiet rules and notification snoozing off. **Done** clears just that alert on this device. It leaves the event, later occurrences and running timers alone.

**Sound & vibration** opens the Android channel shared with custom calendar reminders. Android controls lock screen visibility and may delay background delivery without precise timing. The redacted view hides the event name and message. Turning off event reminders leaves custom rules available. If a custom rule matches the same occurrence at the same time, Time Left skips the general alert. Each matching rule keeps its own message.

## Progress

The **Progress** tab turns completed focus sessions into a year heatmap, a daily target, XP, levels, streaks and six milestones. Tap a heatmap cell or **Choose day** to inspect a date. Set a target of 1–12 completed focuses per day. Each completed Focus earns **10 XP**, regardless of duration; each 100 XP advances a level. Breaks, calendar/free-time timers and unfinished sessions earn none. A streak needs at least one completed focus per local day; yesterday's streak stays available throughout today.

Rewards stay on this device and survive timer-history pruning. Existing saved completions are imported once; older unavailable history is marked incomplete. Daily dates are anchored when completion is recorded. Changing the daily target changes shading and target progress, while keeping earned XP and streaks. See [progress validation](../docs/progress-validation.md). Quiet Schedule is available under **Rules → View quiet schedule**.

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

Install the debug APK at `app/build/outputs/apk/debug/app-debug.apk` for development. See the [Android release guide](../docs/releasing.md) for building the Play bundle and signing APKs for other stores.

v0.6.0 adds local focus progress and rewards without a background ticker or additional permissions. See [progress validation](../docs/progress-validation.md) for migration, completion-once and idle-work checks.

v0.5.0 adds bounded calendar snapshots for smoother tab switching, retains visible lists during refresh, and avoids repeated paused-automation cleanup. Fresh data is required before starting calendar-derived timers after invalidation. See [startup and interaction validation](../docs/startup-smoothness-validation.md) for measured frame deadlines, CPU, allocations, memory and limits.

v0.4.0 improves countdown presentation and reduces unnecessary work. See [performance and countdown validation](../docs/timer-performance-validation.md) for emulator CPU/frame samples, lifecycle checks and their limits. v0.3.0 added native Pomodoro controls and widgets; its [validation](../docs/pomodoro-widgets-validation.md) remains historical, along with the earlier [timer-base](../docs/timer-base-validation.md) and [day-view/sound](../docs/day-view-sound-validation.md) reports. Physical OEM and battery measurements remain unverified.

## Optional quiet-rule setup

1. Install and open the app. Automation starts paused.
2. In **Setup**, allow calendar access. Enable Google Calendar sync on the phone and make the calendar visible in the calendar app.
3. Enable notifications for reminders, notification access for snoozing, or Alarms & reminders for precise timing as needed.
4. Edit the starter Focus rule or add a rule. Select calendars, timing, reminder text and apps to snooze.
5. Put the marker in an event, turn automation on, and inspect **Rules → View quiet schedule**. Enabling automation also applies rules to events already underway.

Calendar Quiet reads calendar data already synced to Android. The Internet permission supports optional [local device sync](nearby-devices.md), the local browser companion and daily release checks on GitHub. Each starts off. Time Left has no Google OAuth client on Android, hosted sync service or analytics. Sync freshness depends on the calendar account's own sync settings.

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
- Time Left skips event reminders that arrive five minutes late or after the event ends.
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

The included [Gradle Wrapper](../gradle/wrapper) and its launch scripts are distributed under the Apache License 2.0. A copy of the license is included in the wrapper JAR. AndroidX and Kotlin dependencies are distributed under their respective upstream licenses.
