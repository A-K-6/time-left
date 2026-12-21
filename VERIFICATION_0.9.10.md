# Time Left 0.9.10 verification

These checks used disposable browser profiles, isolated desktop sessions and Android 15 emulators. All calendar events and website visits in these checks are test data.

## Release checks

[Time Left 0.9.10](https://github.com/A-K-6/time-left/releases/tag/v0.9.10) was published on 2026-12-21 at 15:26:35 UTC from [`d2c09f00f`](https://github.com/A-K-6/time-left/commit/d2c09f00fa85680d881d1bf73d8cce3741f8fa58). Android uses version code 27, macOS build 19 and Debian 0.9.10-1.

- Prepared the same clean commit twice. The five unsigned Android APKs matched across runs. Both runs passed 198 core and 179 desktop tests with no skips. Both Android lint tasks passed with 20 warnings each for AndroidX convenience APIs and a preferences write. Run the browser listener tests and live extension checks separately because they share the same loopback port.
- All five APKs kept the previous signing identity. Checked the payloads against the unsigned builds, verified the CPU lists and checked alignment. Verified signatures for API levels 33 through 36. On a disposable Android 15 phone, installed over the published 0.9.9 APK and checked the app ID, first-install time, permissions, a paused timer, a marked app and the 15-minute reminder choice. A real alarm for a synthetic event delivered in the background. **Done** removed the notification and left the event and timer intact.
- A clean Android 15 tablet install of the x86-64 build started with saving and sharing off. App time appeared after granting Usage Access and opting in. The setting survived restart. Both devices showed instructions when the Chrome usage shortcut was unavailable. [Phone](site/screenshots/0.9.10/phone-usage.png) · [Tablet](site/screenshots/0.9.10/tablet-usage.png)
- Both [Linux jobs](https://github.com/A-K-6/time-left/actions/runs/50824129602) passed on x86-64 and ARM64. Compared all 19 JARs in each Linux and Mac package with the local build. Checked native launchers, runtimes and Mac helper architectures. On x86-64, tested both Linux formats with private displays, D-Bus notifications, panel controls and startup recovery. In an isolated Ubuntu container, installed 0.9.9, upgraded to 0.9.10 and removed the package. User data survived. Dunst delivered a title-free reminder with working **Done** and **Open calendar** actions.
- All 14 [Mac jobs](https://github.com/A-K-6/time-left/actions/runs/50824126969) passed, including fresh installation, upgrades through 0.9.9 and Apple silicon and Intel launch tests. GitHub could not assign runners to three upgrade checks on the first attempt. Retried only the affected jobs. The installers and their hashes stayed the same. Both CPU-specific installers ran the history fixtures, opened System Settings and passed startup checks. Checked both sets of light and dark screenshots. The installers lack Developer ID signing and notarization. A hosted runner cannot establish Gatekeeper behavior on another Mac.
- The 45 browser and four GNOME extension tests passed. Checked Chromium and Firefox companion delivery, private browsing and retry behavior with disposable profiles. Calendar, local Bluetooth, linked-device network tests and twelve pairing cycles passed. Physical radios and vendor-specific notification behavior were outside these checks.

## Browser time and privacy

- Ran the packaged readers against Chrome 143 and Firefox 161 on Linux in disposable profiles with no companion installed. The app showed a busy status and refreshed about a minute after browser exit. A Chrome visit lasting about 12 seconds with a background tab interval contributed about six seconds of foreground time. The Firefox report excluded a private window. A second Firefox profile with interactions disabled had three recorded domains and no measured time. Time Left showed no durations for those visits.
- In an isolated GNOME Shell 50.1 Wayland session with the extension disabled, the packaged recorder attributed time to Calculator and Text Editor, paused for a simulated lock, resumed on unlock and stopped after a minute of actual idle time. The helper also ignored the overview. Some applications omit accessible active window state. This check covers the two named apps only.
- Upgraded an isolated 0.9.9 history with app recording, extension visits, a marked site and sharing enabled. The packaged 0.9.10 reader kept those choices and prevented simultaneous site sources. Turning off **Receive visits from the extension** revoked its token. The report sent to linked devices stayed byte-for-byte identical after choosing a local browser. The choice survived restart. Clearing the browser selection restored the earlier extension report and preserved browser history.
- Verified choosing, changing, refreshing and clearing the browser with the desktop UI in light and dark themes. Verified profile replacement, missing history, stale snapshots, deletion failure, retention, marks, independent app totals and exclusion from linked-device reports. Fixtures include unknown durations, remote visits, local midnight and URLs with private paths and queries.
- Tested the packaged Linux readers with 100,000 synthetic visits in each of two profiles. Each fixture covered 100 previous days, with five 250 ms measurements per domain across 200 domains per day. Each reader returned the expected 5,800 daily rows for the 29 prior days in the window, all at 1,250 ms. Both source files retained their original hashes. Neither profile acquired any new files.
- Tested the SQLite readers with synthetic databases in an isolated home, including paths containing spaces, non-ASCII text and URI punctuation. Checked that reads preserve source bytes. Chrome and Firefox use different units and epochs.
- Ran 114 Android UI tests and 33 device checks. Checked the Chrome settings intent and the fallback for devices without a handler. Usage Access provides app events. Digital Wellbeing retains its own site report.

## Public downloads and upgrades

- Checked GitHub Latest, release notes, package names, sizes and digests. Downloaded all 16 release files without authentication and verified the 15 packages against the [SHA-256 checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.10/SHA256SUMS.txt). The public source archive matched all 369 files and executable modes at the tag. All 16 earlier releases retained their notes and 178 assets.
- [GitHub Pages deployment](https://github.com/A-K-6/time-left/actions/runs/50834031251) served [the download site](https://a-k-6.github.io/time-left/#download) from [`e9d0a5e7f`](https://github.com/A-K-6/time-left/commit/e9d0a5e7fa8c6658dcf8f48e8147176932487203). All 41 public files matched the committed site byte for byte. All 27 external links responded, including the 16 download links. Checked the page at widths of 320, 392, 768 and 1,350 pixels and at 360 pixels with JavaScript off.
- The packaged update checks from 0.9.8, 0.9.9 and 0.9.10 recognized 0.9.10 for Android, Mac and Linux. The Linux apps for 0.9.9 and 0.9.10 both read the live feed. On Android, the signed 0.9.9 app offered 0.9.10. Installing the APK from the public site over 0.9.9 preserved the package UID and first-install time. The installed APK matched the download byte for byte and 0.9.10 showed **Up to date**.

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
