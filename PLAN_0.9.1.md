# Time Left 0.9.1 · Build plan

This release builds on [v0.9.0](https://github.com/A-K-6/time-left/releases/tag/v0.9.0). The [visual system](DESIGN_SYSTEM.md) and [verification report](VERIFICATION_0.9.1.md) describe the implemented changes and remaining platform checks. The [release notes](RELEASE_0.9.1_NOTES.md) include the downloads and upgrade instructions.

## A 45-minute window

The first choice is how to spend the time before the next event.

| Choose | Timeline | At the end |
| --- | --- | --- |
| 45 min, Later | 45 min focus, 0 min spare | Offer the usual break. |
| 25 min, 15 min rest | 25 min focus, 15 min rest, 5 min spare | Offer that rest and show the gap again. |
| The same plan with a six-minute pause | 25 min focus, 15 min rest, 1 min over | Keep the requested length. Offer shorter lengths or Done. |
| Count down to the meeting | One fixed deadline | Finish without awarding a focus. |

**Later** is the initial choice to preserve the user’s existing break cycle. A planned rest changes the suggested length once. The normal cycle still determines whether it is a break or a long break. There is no automatic transition, calendar write or change to the saved defaults. Time Left only reports spare time when it can identify a reliable gap. The original short-focus suggestion leaves at least five minutes to prepare and appears when no rest has been chosen.

## What changed

| Area | Implementation | Acceptance check |
| --- | --- | --- |
| [Shared timer](core/src/main/kotlin/dev/calendarquiet/core/Today.kt) | Use one scale for the main session, optional rest and spare minutes. Recompute the gap at calendar and pause boundaries. | A pause or extension changes the fit. Changing an event leaves the running timer alone. |
| [Android timer](app/src/main/kotlin/dev/calendarquiet/ui/TimerPage.kt) and [desktop timer](desktop/src/main/kotlin/dev/calendarquiet/desktop/TimerWindow.kt) | Show one clock, a plain text duration summary, the end time, one-session controls and a separate route to defaults. | Choose 25 + 15 or 45 without opening Settings. Switch, pause, extend, finish and dismiss without duplicate credit. |
| [Android day](app/src/main/kotlin/dev/calendarquiet/ui/DayTimelineView.kt) | Tap an empty quarter hour for a 30-minute draft. Use the calendar app for inserts and edits. Keep the chosen date and scroll position across tabs. | Now recenters even on the current day. Editing a recurring item passes its occurrence times to the system editor. |
| [Desktop calendar](desktop/src/main/kotlin/dev/calendarquiet/desktop/CalendarPanel.kt) | Open an event from Today, move by 15 minutes in the editor, or use drag, resize and keyboard commands. Show the current time in the gutter. | Preserve duration across midnight and repeated hours. Review conflicts and external edits. Keep undo for local changes. |
| [Android widgets](app/src/main/kotlin/dev/calendarquiet/timer/TimerWidget.kt) and [notifications](app/src/main/kotlin/dev/calendarquiet/timer/TimerNotifications.kt) | Use launcher-sized views and native chronometers. Separate ongoing visibility from start and finish cues. Validate the timer revision on actions. | Old controls cannot alter another session. Removing ongoing controls leaves completion alerts and widgets available. |
| [Desktop menu](desktop/src/main/kotlin/dev/calendarquiet/desktop/TimerPanel.kt) | Offer During sessions, Always and Off. Menu actions refer to the displayed state. Native helpers receive public labels only. | Close the main window, operate the timer and reopen it. Removing a panel host must recover the private mini view. |
| [Local sync](docs/nearby-devices.md) | Keep the existing wire format. Persist the one-off rest with its focus on the originating device. | Preserve a plan through a remote pause, clear it for a new session and credit a completion once. |

## Platform choices

- **Android** uses standard [Live Updates](https://developer.android.com/develop/ui/views/notifications/live-update) on eligible systems. Check the user’s [promotion setting](https://developer.android.com/reference/android/provider/Settings#ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS). Only a local running timer asks for promotion. Paused and mirrored timers keep regular notification controls. A running notification or home screen widget remains the fallback. [Xiaomi’s HyperOS feature notes](https://www.mi.com/global/hyperos?id=137) do not establish support for Time Left on a particular phone.
- **Mac** uses an [AppKit status item](https://developer.apple.com/documentation/appkit/nsstatusitem) in the packaged app, plus the same interactive mini timer as Linux. The mini window is the desktop widget for this build. A [WidgetKit extension](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date) would require a separate target and a shared state and action design. It is outside this version.
- **Linux** uses a [StatusNotifierItem](https://specifications.freedesktop.org/status-notifier-item/latest/status-notifier-item.html) with a D-Bus menu where a host is registered. Some panels show only the icon. Others support the changing label. The system tray and mini window cover hosts without indicator support. Reopening on Linux uses a local Unix socket under the existing profile lock.

## Build from the repository root

Use JDK 17 and the Gradle wrapper. Android needs SDK 36 and Build Tools 35.0.0. Use a graphical session for the desktop tests or a separate Xvfb display on Linux.

```sh
TIME_LEFT_GESTURE_TESTS=1 xvfb-run -a -s '-screen 0 1600x1000x24' \
  ./gradlew :core:test :desktop:test :desktop:installDist :core:nearbyProbes
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug \
  :app:lintRelease :app:assembleRelease :app:bundleRelease
```

| Target | Build and identity |
| --- | --- |
| Android 13+ | `dev.calendarquiet`, code 18. Sign the optimized APK with the existing distribution identity. Check the signature against 0.9.0 and verify alignment. See [Android packaging](docs/releasing.md). |
| Linux x86-64 | Run `desktop/package.sh linux` with JDK 17, dpkg and fakeroot. Expect `time-left-linux-x86_64.tar.gz` and `time-left_0.9.1-1_amd64.deb` in `artifacts/desktop`. |
| macOS 12+ | With Xcode command line tools, run `desktop/package.sh macos` then `desktop/packaging/macos-installer.sh`. Verify `dev.calendarquiet.desktop`, short version 0.9.1, build 10 and installer 0.9.1.10. Check both Intel and Apple silicon helpers. |

## Release and device checks

1. Reproduce the [local checks](VERIFICATION_0.9.1.md). Check a live focus, a paused session, a completed one and a profile without calendar permission.
2. On Android, install over the last signed APK on a test profile. Check actual lock screen redaction, app upgrade, precise alarms, notification actions, phone sleep, widget resize, pinning and Xiaomi battery restrictions. Record model, OS build and launcher. Count an island appearance only if observed.
3. On macOS, build and launch the installer on both architectures. Test the menu item, Dock reopen, sleep, quit, calendar access and notification delivery. Confirm upgrades over the previous full app and older desktop package. Check the [Mac workflow](.github/workflows/check-macos-release.yml) on the intended source revision.
4. On the target Ubuntu desktop, confirm indicator placement and keyboard access with the user’s extensions and display scaling. The isolated GNOME, XEmbed and launcher checks cover the main actions. Test a real calendar account separately from local fixtures.
5. On paired devices, verify one finish alert, one credit, private names and the original planned rest after a remote pause. Confirm calendar visibility and permissions are unchanged.
6. Publish the verified installers with their checksums. Confirm that the tag, website and release page agree and that the previous version can detect the update.
