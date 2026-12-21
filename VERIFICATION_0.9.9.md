# Time Left 0.9.9 verification

[Release notes](RELEASE_0.9.9_NOTES.md) · [Android setup](docs/android.md#event-reminders) · [Desktop setup](desktop/README.md#event-reminders)

## What Done means

A reminder belongs to one occurrence on one device. The device remembers delivery across refreshes and restarts. Choosing **Done** leaves the calendar, future occurrences, focus progress and current timer intact. Moving the start creates a new occurrence. This setting and dismissal history stay local. The browser and GNOME companions continue to collect optional activity data and do not read calendars.

## Checks during development

- The shared suite passed 195 tests and the desktop suite passed 175, including window and gesture tests on a private X11 display with Openbox. Neither suite skipped tests. Shared checks cover the five timings, calendar selection, overlaps, duplicate rows, late arrivals, expired events and custom rule precedence.
- The Android UI and unit suite passed 113 tests. In a separate Robolectric run the 21 reminder cases passed on each of API 33, 34, 35 and 36. They cover blocked access, notification privacy, custom messages, alarms, calendar changes, separate occurrences, saved drafts and navigation to a later meeting. The narrow phone case uses 170% text.
- On a disposable Android 15 emulator, 33 instrumentation checks passed. In a separate interaction test a background alarm posted a timed meeting with **Done**. Free, hidden and declined events at the same time were silent. Dismissal survived reopening, and tapping a second notification opened the calendar. A new meeting added after a cold restart triggered a reminder before opening the app. Android’s channel settings blocked and restored delivery. Turning reminders off cleared the pending notification and re-enabling them did not replay it.
- On Linux, a private D-Bus service exercised real panel and notification actions. Panel dismissal preserved a paused timer and the calendar entry. An unrelated notification ID was ignored, then the correct **Done** preserved a running timer. An XEmbed host loss test recovered the timer. A disposable Evolution Data Server calendar supplied recurring, free, all-day and cancelled events. A separate invitation fixture checked the owner’s response against another guest’s decline.
- Desktop settings and preview renders passed in light and dark on 1600 × 1000 and 1024 × 768 displays. The Ubuntu package rehearsal upgraded 0.9.8 in a network-isolated container, launched both versions, retained the seeded profile and left it intact after removing the package.
- Regression checks included 45 browser tests, four GNOME tests, eight release workflow tests, the foreground, Bluetooth and system history fixtures, and the linked-device and nearby probes with 12 connection cycles and expiry. The offline download page passed at five viewport widths, including a no-script view.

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
