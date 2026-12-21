# Time Left 0.9.10 verification

The changed features use disposable browser profiles, isolated desktop sessions and Android 15 emulators. All calendar events and website visits in these checks are test data.

## Browser time and privacy

- Exercised Chromium and Firefox against local test pages in separate temporary profiles on Linux. Both saved measured time and both could hold their database busy until exit. The desktop report used the measured columns, skipped visits without usable time and kept the last successful read when a source was busy.
- Verified choosing, changing, refreshing and clearing the browser with the desktop UI in light and dark themes. Verified profile replacement, missing history, stale snapshots, deletion failure, retention, marks, independent app totals and exclusion from linked-device reports. Fixtures include unknown durations, remote visits, local midnight and URLs with private paths and queries.
- Tested the SQLite readers with synthetic databases in an isolated home, including paths containing spaces, non-ASCII text and URI punctuation. Checked that reads preserve source bytes. Chrome and Firefox use different units and epochs.
- Ran 114 Android UI tests and 33 device checks. Checked the Chrome settings intent and the fallback for devices without a handler. Usage Access provides app events. Digital Wellbeing retains its own site report.

## Reproduce

From the repository root with the [build prerequisites](README.md#build-and-test), run the following in a private test session.

```sh
scripts/check.py --all --offline
python3 -IB scripts/test_browser_history.py
python3 -IB scripts/test_foreground.py
./gradlew --offline :desktop:installDist
python3 -IB scripts/check-system-history.py
./gradlew -PtimeLeftUiTests=true :app:testDebugUnitTest --rerun
```

The desktop harness needs a private display and a window manager that leaves Alt+drag and Alt+Escape available. On a disposable Mac runner, use the installed app with `python3 -IB scripts/check-system-history.py --mac-app "/Applications/Time Left.app"`. For Android instrumentation and reminder checks, use the [0.9.9 procedure](VERIFICATION_0.9.9.md#reproduce) with 0.9.9 as the previous version and 0.9.10 as the update.

1. In a disposable account, use regular Chromium and Firefox profiles to open test sites. Switch tabs, leave one in the background, revisit a site and quit the browser. Open **History → Sites → Choose browser…**. Compare totals with the browser’s saved foreground or view times. Check **Refresh** with a busy database, then close the browser. Switch profiles and use **Stop & clear…**. Confirm that the browser files and previously saved extension reports remain intact.
2. On GNOME Wayland, enable app recording with the extension disabled. Switch between two accessible installed applications. Check that the lock screen, idle periods and unidentifiable applications earn no credit. Test other apps separately because accessibility support varies.
3. On an Android test device, grant Usage Access. Save and mark an app. Install the update over the old build without clearing data. Check the mark, recording choice, active timer and reminder settings. Try **Open Chrome usage** on a device with Digital Wellbeing and one without the shortcut.

## Limits

Browser schemas and operating system services can vary. Browser history can omit time or include overlapping activity. No Safari support, live coverage of every Linux app or direct import of Android Chrome domains is claimed. No personal profiles or calendars are needed for testing. Physical-device delivery and vendor-specific Digital Wellbeing screens require separate checks.
