# Time Left 0.9.9 verification

**[Stable release 0.9.9](https://github.com/A-K-6/time-left/releases/tag/v0.9.9) · 21 December 2026.** The annotated tag points to [the tested source](https://github.com/A-K-6/time-left/commit/46333323e1973c4ced2c6f8e737e781ae8731233). The [download page](https://a-k-6.github.io/time-left/#event-reminders) includes setup instructions and screenshots.

[Release notes](RELEASE_0.9.9_NOTES.md) · [Android setup](docs/android.md#event-reminders) · [Desktop setup](desktop/README.md#event-reminders)

## What Done means

A reminder belongs to one occurrence on one device. The device remembers delivery across refreshes and restarts. Choosing **Done** leaves the calendar, future occurrences, focus progress and current timer intact. Moving the start creates a new occurrence. This setting and dismissal history stay local. The browser and GNOME companions continue to collect optional activity data and do not read calendars.

## Checks during development

- The shared suite passed 195 tests and the desktop suite passed 175, including window and gesture tests on a private X11 display with Openbox. Neither suite skipped tests. Shared checks cover the five timings, calendar selection, overlaps, duplicate rows, late arrivals, expired events and custom rule precedence.
- The Android UI and unit suite passed 113 tests. In a separate Robolectric run the 21 reminder cases passed on each of API 33, 34, 35 and 36. They cover blocked access, notification privacy, custom messages, alarms, calendar changes, separate occurrences, saved drafts and navigation to a later meeting. The narrow phone case uses 170% text.
- On a disposable Android 15 emulator, 33 instrumentation checks passed. In a separate interaction test a background alarm posted a timed meeting with **Done**. Free, hidden and declined events at the same time were silent. Dismissal survived reopening, and tapping a second notification opened the calendar. A new meeting added after a cold restart triggered a reminder before opening the app. Android’s channel settings blocked and restored delivery. Turning reminders off cleared the pending notification and re-enabling them did not replay it.
- On Linux, a private D-Bus service exercised real panel and notification actions. Panel dismissal preserved a paused timer and the calendar entry. An unrelated notification ID was ignored, then the correct **Done** preserved a running timer. An XEmbed host loss test recovered the timer. A disposable Evolution Data Server calendar supplied recurring, free, all-day and cancelled events. A separate invitation fixture checked the owner’s response against another guest’s decline.
- Desktop settings and preview renders passed in light and dark on 1600 × 1000 and 1024 × 768 displays. The Ubuntu package rehearsal also passed with a disposable profile.
- Regression checks included 45 browser tests, four GNOME tests, eight release workflow tests, the foreground, Bluetooth and system history fixtures, and the linked-device and nearby probes with 12 connection cycles and expiry. The offline download page passed at five viewport widths, including a no-script view.

## Checks on the release packages

### Signed Android upgrade and fresh install

The release uses `dev.calendarquiet` version code 26, with minimum API 33 and target API 36. Both lint runs had zero errors and 20 warnings each. Two preparations on the tagged commit produced identical unsigned APKs. The five direct builds passed signature verification for APIs 33 through 36, 16 KiB alignment checks and a comparison of all original ZIP entries. Each retained its [0.9.8 signing identity](VERIFICATION_0.9.8.md#linux-and-android) and the same 17 permission names. The staged APKs matched the independently signed emulator test builds byte for byte.

- **Phone upgrade.** The Android 15 phone emulator started with the public 0.9.8 APK, one of two calendars selected, a custom rule enabled and a home-screen timer paused at 24:57. Updating in place retained the Android app ID, first-install time, grants, selection, rule and widget time. General reminders stayed off. After opting in, two busy meetings produced two alerts, one with the custom message. A free event and a meeting on the other calendar were silent.
- **Done and Calendar.** Dismissing the regular reminder left the custom one. Tapping the custom message opened the day at the meeting time. The calendar rows and paused time were unchanged. In a separate check, Done left a running timer counting down and the widget could still pause it.
- **Restart.** After a reboot, the next alert arrived ten minutes before the meeting without reopening Time Left. Earlier alerts did not repeat. Done cleared the new alert.
- **Tablet.** The x86-64 APK ran on a fresh Android 15 tablet emulator in dark mode with 130% text. The test used the app and Android settings to grant calendar, notification and precise alarm access. With quiet rules off, **At start** delivered only the busy meeting. A blocked channel showed a link to the correct Android setting. Re-enabling it restored delivery without replay. Renaming a meeting withdrew the stale alert, moving its start produced a fresh one and deleting it cleared that alert in the background.

### Linux

The [Linux workflow](https://github.com/A-K-6/time-left/actions/runs/50812955453) built and launched both formats on x86-64 and ARM64. On x86-64, a network-isolated Ubuntu installation upgraded from 0.9.8 and kept the profile after removal. Both packaged launchers passed startup, panel actions and XEmbed recovery. The portable upgrade preserved the session lengths. Selecting the second of two reminders and choosing **Done** left the first visible. Neither returned after both were dismissed and the app restarted.

A private X11 session ran the packaged app with Dunst 1.12.2. The system notification showed the time and kept both meeting titles private. Selecting **Done** in Dunst's action menu cleared the reminder while the timer continued. In a separate run, **Open calendar** restored the full window and selected the right meeting out of two overlapping events.

### macOS

The [macOS source workflow](https://github.com/A-K-6/time-left/actions/runs/50812957512) built installer version 0.9.9.18. All 13 jobs passed. GitHub cancelled two queued launches for lack of runners. Retrying just those jobs verified upgrades from 0.9.0 and 0.9.7 with the original packages.

The [Apple silicon](https://github.com/A-K-6/time-left/actions/runs/50812957512/job/156817353692) and [Intel](https://github.com/A-K-6/time-left/actions/runs/50812957512/job/156817353840) runs exercised the native installers and rendered 16 views each, including Settings and Test reminder in both themes. The fresh install and upgrade from 0.9.8 also passed. The Mac tests did not verify receipt of a system notification on a personal desktop. Local inspection checked the bundle identifiers, build 18 and processor architectures of the launcher and three helpers. Across all seven desktop packages, the contents of all 3,848 entries in 19 JARs matched the tested distribution.

### Companions

The three companion ZIPs matched a clean rebuild byte for byte. A disposable Chromium profile loaded the unpacked desktop ZIP and exercised setup, pause, restart and removal against a temporary Time Left data directory. A temporary Firefox test copy supplied a local test token. The fixtures used synthetic sites. The browser and GNOME extensions provide optional activity tracking and do not deliver event reminders.

## Public downloads and update checks

GitHub listed 0.9.9 as the latest stable release at 14:07 UTC. The release includes five Android APKs, three Mac installers, four Linux packages, three companion archives and [SHA-256 checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.9/SHA256SUMS.txt). All 16 anonymous downloads matched the staged files. The [source archive](https://github.com/A-K-6/time-left/archive/refs/tags/v0.9.9.tar.gz) matched all 360 tracked files, including executable permissions. The 15 earlier releases retained their original 162 asset IDs, sizes and digests.

The [Pages deployment](https://github.com/A-K-6/time-left/actions/runs/50818628993) served all 37 public files byte for byte. All 27 external links responded. A fresh copy of the signed 0.9.8 Android app offered **View 0.9.9 on GitHub**. Installing the APK from the live download page updated that app in place and the check then showed **Up to date**. Both Linux versions read 0.9.9 from GitHub. The update readers from 0.9.7 and 0.9.8 also selected the release for all three platforms without offering a repeat update to 0.9.9.

## Reproduce

Use the [development setup](README.md#build-and-test) and a disposable profile. For desktop gestures use a private display with a window manager that leaves Alt-drag and Alt-Escape to the application. The Android UI suite uses Robolectric. The emulator script requires a fresh disposable emulator with optional quiet rules paused.

```sh
scripts/check.py --all --offline
./gradlew --offline -PtimeLeftUiTests=true :app:testDebugUnitTest --rerun
./gradlew --offline :app:assembleDebug :app:assembleDebugAndroidTest :desktop:installDist
scripts/emulator-smoke.sh "$DISPOSABLE_EMULATOR"
xvfb-run -a -s '-screen 0 1600x1000x24' scripts/check-panel.sh
xvfb-run -a scripts/check-panel-xembed.sh
scripts/check-eds.sh
python3 -B scripts/test_workflow.py
node --test browser-extension/tests/*.mjs
node --test scripts/test_gnome.mjs
```

For a manual check, create two timed busy meetings and a free event in a test calendar. Turn on reminders, select **At start**, and leave the app running. Check the time and both busy events. Dismiss one and open the other. Confirm the timer, appointments and next recurrence are unchanged. Turn reminders off and check for stale alerts. Repeat with the window hidden or Android in the background.

## Device limits

System delivery depends on notification permissions, focus modes, background restrictions and a recent calendar refresh. Desktop reminders require Time Left to keep running. Linux actions require a compatible notification service. The fallback notification is passive. A source without stable event IDs can treat a title or end-time change as a new event. An invitation can only be recognized as declined if the source exposes the user’s response.

Android emulators and Robolectric cannot establish behavior on vendor-specific hardware or under prolonged idle restrictions. Private D-Bus and Swing tests do not establish native notification behavior in every desktop shell or on a Mac with personal accounts. Live calendar services, Apple notarization and store distribution are outside these tests.
