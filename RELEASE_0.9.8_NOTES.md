## Find your app time on Mac

[Mac and Linux downloads](https://github.com/A-K-6/time-left/blob/v0.9.8/README.md#download) · [Android universal APK](https://github.com/A-K-6/time-left/releases/download/v0.9.8/time-left-0.9.8.apk) · [SHA-256 checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.8/SHA256SUMS.txt)

To see the time already recorded for each app, open **History → Apps**. You can use this report with Apple’s Screen Time turned off. To start recording, choose **Recording & privacy → Record time by app** and keep Time Left running.

To compare with macOS, open **History**. If there is a device menu, select **This device**. Choose **System history → Open Screen Time**. The steps in the tab match your version of macOS. If you use macOS 27 and activity reporting is off, choose **Manage Screen Time → Turn On App & Website Activity** in Apple’s settings. Return to Time Left and choose **Read app usage** for a read-only preview.

- The preview includes local visits that older versions missed, merges overlapping visits to the same app and ignores invalid timestamps. It shows app names when macOS can identify them.
- Some readable Mac records used to appear blocked after macOS finished saving them. Time Left now checks for that case and discards results if another update interrupts the read.
- If a read fails, you can tell a blocked file from a busy or missing one, retry or go back to **Apps**. Changing the day, leaving the tab or returning from Settings discards obsolete results.
- On GNOME, **Read screen time** still shows available session activity. The tab now explains missing or inaccessible history and offers a retry.

Apple can restrict, change or remove these local records. The preview may differ from Apple’s own report and cannot restore missing days. Time Left never adds this preview to saved totals, shares it with other devices or changes your recording choices. No Full Disk Access is required to use **Apps**.

## Upgrade guidance

Quit Time Left before replacing a desktop install. On Mac, install the package for your processor or choose Universal. The installers are unsigned and unnotarized. macOS can block installation or ask again about access after an upgrade. Your existing Time Left app history and recording choices stay in place.

On Android 13 or later, install the signed APK over the existing app and choose **Update**. Update Time Left before the browser companion. If you have saved site visits with 0.9.7 or later, keep using at least 0.9.7 on that profile.

[Mac setup and troubleshooting](https://github.com/A-K-6/time-left/blob/v0.9.8/docs/screen-time.md#system-history-on-mac) · [Browser companion](https://github.com/A-K-6/time-left/blob/v0.9.8/browser-extension/README.md) · [Linked devices](https://github.com/A-K-6/time-left/blob/v0.9.8/docs/nearby-devices.md) · [Verification and device limits](https://github.com/A-K-6/time-left/blob/v0.9.8/VERIFICATION_0.9.8.md)
