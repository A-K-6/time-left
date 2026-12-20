# Review a day in Time Left

Pick the day and the device you want to review. **Apps** and **Sites** rank time by duration. Check any row that you consider distracting. You can uncheck it later. The two distraction totals change immediately for every day you view on this device. Nothing is marked by default.

![Day review with app durations and separate distraction totals for apps and sites](../site/screenshots/0.9.5/review.png)

*Example desktop report with synthetic data.*

## Set up each device

Recording and sharing start off on a new installation or when upgrading from a version before 0.9.2. If you already use them, your choices and saved days carry over.

- **Android phone or tablet** — Tap the progress bar on Today, then **Screen time → Review → Manage**. Open **Usage Access** and allow Time Left. Back in the app, enable **Save app and screen time**. You can also preview Android history without saving daily totals. Android can limit the events and app names available to Time Left.
- **Mac** — Choose **History → Recording & privacy → Record time by app**. Leave Time Left running. Use the packaged app, which includes the foreground helper.
- **Linux** — Use the same History controls. X11 needs a window manager that reports the active window, Python 3 with PyGObject, `xprop`, `libXss` and a session lock service. On GNOME Wayland install the optional [Shell extension](../desktop/gnome/README.md). While enabled it lets clients on your session bus request the foreground app, even after Time Left quits. Disable it separately when finished. Other Wayland compositors do not provide app attribution in this version.

## See sites within a browser

1. On the same device, choose **Record sites from the browser extension** on desktop or **Save sites** on Android. Copy the private code. Only share it with the companion on that device.
2. Extract the [browser companion](../browser-extension/README.md). In desktop Chromium, open `chrome://extensions`, enable Developer mode, select **Load unpacked** and choose the folder containing `manifest.json`. Desktop Firefox supports temporary installation. The separate Firefox Android development build is experimental. Chrome on Android and Safari are outside this release.
3. Open **Time Left · Site time**, enter the token and choose **Enable site time**. Keep a regular web tab active for at least ten seconds. Check **Sites** in the day review. If the extension pauses after the listener stops, open Time Left and choose **Resume site time** in the extension.

The companion skips private tabs. The app receives the domain including subdomains and elapsed time over a local encrypted connection. It never receives a page title, path, search query or page contents. Domain names alone can reveal sensitive activity. Android Usage Access cannot supply website names.

## Read the numbers

Android uses screen-interactive events and foreground activities. It imports today and yesterday when enabled or resumed, including available time while saving was paused. It refreshes on app return and requests a background update every six hours. Revoke Usage Access to block new reads. Force-stop, missing events and battery restrictions can leave gaps.

Desktop estimates active time from five-second samples, skips locked sessions and pauses after a minute of inactivity. It misses time when the app is closed, samples are unavailable or the computer sleeps. The separate **System history** reader can show existing OS records where available. It does not import them into your saved reports.

Site visits overlap time in the browser app. Split-screen apps can overlap each other. Two devices can be active at once. Compare the separate totals instead of adding them. Short visits, blocked pages, idle thresholds and sleep can affect estimates. Each device uses its own calendar day. A missing report means there is no saved data for that day.

## Review another device

[Connect the devices](nearby-devices.md) and enable **Share screen time** on Android or **Share daily reports with linked devices** on desktop, on both ends. Select the device beside the date when a report arrives. Each participating device sends only its own last seven days of totals to every connected device that also opts in, including automatic links. Changes can take about half a minute to appear after collection. A disconnected device can show its last received snapshot.

Shared summaries contain dates, update times, app identifiers and names, site domains and durations. Marks, raw events and browser tokens stay local. Reports replace earlier snapshots without adding them again. Pairing alone never enables reporting.

## Pause or delete

- Turning off recording preserves saved days. Turning off sites revokes the browser code. Use **Turn off and forget token** in each browser profile too.
- Time Left keeps up to 30 local days and up to 512 entries per list per day. Older days are pruned on use. Marks stay until removed. Turning off sharing clears received summaries here. Removing a peer removes its cached reports here.
- Use **Delete screen time** in recording settings to stop collection and sharing and delete the saved reports, marks and browser code on this device. This leaves focus history, system records and copies already received by other devices intact. Repeat on each device to clear all copies.
