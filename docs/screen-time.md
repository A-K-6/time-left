# Review screen time in Time Left

[Time Left 0.9.7](../RELEASE_0.9.7_NOTES.md) · [Downloads](../README.md#download) · [Guide for 0.9.6](https://github.com/A-K-6/time-left/blob/v0.9.6/docs/screen-time.md)

On a phone or tablet, open **Progress → Screen time → Review**. On a computer, open **History**. Choose the date and device, then **Apps** or **Sites**. Check any row to mark it distracting. Your marks apply to the same app ID or domain across the reports you view here. You can uncheck them at any time.

![Desktop day review with separate screen, distracting app and distracting site times](../site/screenshots/0.9.7/day-review.png)

*Example with synthetic data. The browser was active for 1 minute 4 seconds. The 4 seconds on a marked site can fall inside that minute.*

## Set up this device

App recording, site recording and sharing are independent. They start off on a new installation. An upgrade keeps your choices. Recording locally works without a connection to another device.

### Android phone or tablet

1. Choose **Manage → Open Usage Access**. Allow Time Left to read usage history, then return to the app. You can also find **Usage access** under **Special app access** in Android Settings.
2. Choose **Preview Android history** to see events Android still has for the selected day. **Close preview** returns to the saved report. The preview itself never writes a daily total. If saving is already on, it continues independently. Sites always come from the browser companion.
3. For daily reports, enable **Save app and screen time**. Time Left imports today and yesterday on return, when you enable saving and when you choose **Refresh**. It requests a background update every six hours. An open review checks for changes about every ten seconds and can reuse a recent import for one minute.
4. To pause, turn off saving. To block new reads as well, revoke Usage Access in Android Settings. Restoring access while saving is on, or turning saving back on, can import available time from the pause.

**Screen on** counts interactive screen intervals, including time on an interactive lock screen. Apps use foreground activity events. Overlapping activities in one package count once. Different apps can both be active in [split screen](https://developer.android.com/develop/ui/compose/layouts/adaptive/support-multi-window-mode#multi-resume). Lock and screen-off events pause app credit. A visit open at midnight counts only for the part inside each day.

Android keeps [usage events for a limited time](https://developer.android.com/reference/android/app/usage/UsageStatsManager#queryEvents(long,long)). A missing start, an unmatched end, a restart, battery restrictions or a force-stop can leave gaps. An open visit may run to the query cutoff if its end is missing. Multiple instances of the same activity class can be indistinguishable. Some devices report package IDs without friendly names. An empty or detectably incomplete read preserves the previous saved report. Check **Last saved** and try **Refresh** after restoring access.

After a time zone change, a visit can move across midnight. Time Left imports today and yesterday as usual. On earlier dates it moves only time that was already covered by a saved report. It keeps recent import boundaries and the last local midnight with its UTC offset on this device. This lets it preserve gaps, including time outside the two-day window when saving was paused.

The affected dates update together. If Time Left cannot verify a correction, it keeps the saved reports. Try **Refresh** while Android still has the events. Older reports from before the upgrade may be impossible to verify.

### Mac and Linux

Choose **History → Recording & privacy → Record time by app**. Leave Time Left running. Minimize it or use the panel. **Quit** stops recording. Quiet startup follows your separate [startup choice](nearby-devices.md) and keeps existing recording preferences.

- **Mac** uses the foreground helper in the packaged app. Running the desktop JAR alone does not include that helper.
- **X11** needs an active-window manager, Python 3 with PyGObject, `xprop`, `libXss` and a session lock service. The report uses the window’s application class. A missing class can leave a gap.
- **GNOME Wayland** needs the optional [Shell extension](../desktop/gnome/README.md). While enabled, it lets other session D-Bus clients request the foreground app even after Time Left quits. Disable it separately when finished. Other Wayland compositors lack app attribution here.

Time Left samples about every five seconds and credits the preceding app between usable samples. A switch between samples may be attributed to the previous app. A short visit may be missed. Recording pauses on a detected lock, after a minute idle, on missing samples and across long gaps such as sleep. If access or saving fails, check the helper, session and storage permissions. Time Left retries in about a minute. Restart the desktop app after changing the system time zone if it still shows the old date.

**System history** reads existing local OS records only when requested. GNOME can supply session activity. On Mac, the reader combines overlapping intervals for each app when the local database is accessible. OS history can be incomplete or unavailable. It never fills or shares a saved day.

## Connect a browser

1. Open **Record sites from the browser extension** on desktop or **Save sites** on Android. If the listener is busy, close the other instance and choose **Retry** to keep your code.
2. Install the [browser companion](../browser-extension/README.md) on the same device. Update the app before the companion. Use a regular, focused tab in Chromium or desktop Firefox. Firefox for Android is experimental and needs additional page access. Chrome on Android and Safari are unsupported.
3. Paste your private code into **Time Left · Site time**, choose **Enable site time**, stay active on a site for ten seconds and check **Sites**. If an older installation says **Paused**, choose **Resume site time** when ready.

A tab switch, navigation or loss of focus can finish a short visit. **Retrying** means the companion is still enabled. Reopen Time Left with sites enabled. It retries up to 12 pending intervals for less than a minute. Long outages, suspension, blocked pages, missing events and a full queue can leave gaps. Pausing or forgetting the token discards pending deliveries.

The companion skips private tabs. It uses the active URL to extract a domain, including subdomains. It sends only that domain, elapsed time and the visit end time to the encrypted listener on this device. It never saves or sends page titles, full URLs, paths, search queries or page contents. Domain names alone can reveal sensitive activity. Android Usage Access cannot supply website names.

## Read the numbers

| Display | Meaning |
| --- | --- |
| **—** | No measurement or no usable source for this total. Check the message on the report. |
| **0 s** | A known zero, for example when no recorded apps are marked. |
| **<1 s** | A positive total below one second. Longer totals show whole seconds. |
| **No saved report** or **No shared report** | No snapshot for this date on the chosen device. Another device’s figures stay hidden. |
| **Couldn’t read** | A source or saved report was unreadable. Check permissions and storage or reconnect the sender. |

Time Left adds milliseconds before formatting. The bars compare rows with the longest entry. If you mark two overlapping apps, both durations contribute to **Distracting apps**, which can exceed screen time. **Distracting sites** stays separate because a site can overlap its browser. Multiple profiles can each submit site time. Each device has its own report. Screen time never earns focus sessions or changes timer history.

## Review a linked device

[Connect the devices](nearby-devices.md), then enable **Share screen time** on Android or **Share daily reports with linked devices** on desktop at both ends. This includes automatic links. Each device sends only its own seven most recent calendar days to participating peers. The summary contains dates, update times, app identifiers and names, site domains and durations. Marks, individual visits, raw events, browser codes and delivery receipts stay local.

Select the device beside the date. If the chosen day is absent, use **Latest report** or **View latest** to jump to a date supplied by that device, even across midnight or the date line. Changes can take about half a minute to reach a connected peer. A disconnected device can show its last received snapshot. Reconnection replaces the snapshot, including corrections and missing days. Reports never pass through a third device.

## Pause or delete

- Turning off recording preserves saved days. Turning off sites or deleting screen time revokes the browser code here. The companion can keep timing and retrying while the listener is closed. To stop browser timing, choose **Pause** or **Turn off and forget token** in every browser profile.
- Time Left keeps up to 30 local days and up to 512 entries per list per day. Older days are pruned on use. Marks stay until removed. Turning off sharing clears received summaries here. Removing a peer removes its cached reports here. An offline peer may retain a copy until it reconnects or its cache expires.
- Use **Delete screen time** in recording settings to stop collection and sharing and delete the saved reports, marks and browser code on this device. If a change fails, check file permissions and retry. Focus history, system records and copies already received by other devices are separate. Repeat on each device to clear all copies.
