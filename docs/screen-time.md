# Review screen time in Time Left

[0.9.11 release notes](../RELEASE_0.9.11_NOTES.md) · [Stable downloads](../README.md#download) · [Guide for 0.9.10](https://github.com/A-K-6/time-left/blob/v0.9.10/docs/screen-time.md) · [Guide for 0.9.7](https://github.com/A-K-6/time-left/blob/v0.9.7/docs/screen-time.md)

On a phone or tablet, open **Progress → Screen time → Review**. On a computer, open **History**. Choose the date and device, then **Apps** or **Sites**. Check any row to mark it distracting. Your marks apply to the same app ID or domain across the reports you view here. You can uncheck them at any time.

![Desktop day review with separate screen, distracting app and distracting site times](../site/screenshots/0.9.7/day-review.png)

*Example with synthetic data. The browser was active for 1 minute 4 seconds. The 4 seconds on a marked site can fall inside that minute.*

## Set up this device

App recording, site recording and sharing are independent. They start off on a new installation. An upgrade keeps your choices. Recording locally works without a connection to another device.

### Android phone or tablet

For website time alone, skip Usage Access and go to [Chrome time](#android). The steps below cover app and screen time.

1. Choose **Manage → Open Usage Access**. Allow Time Left to read usage history, then return to the app. You can also find **Usage access** under **Special app access** in Android Settings.
2. Choose **Preview Android history** to see events Android still has for the selected day. **Close preview** returns to the saved report. The preview itself never writes a daily total. If saving is already on, it continues independently. Usage Access supplies app names and times. Chrome’s own website report stays in Android.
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
- **GNOME Wayland** uses the accessibility service to check which app reports an active, visible window. Time Left checks the window state and matches the process to one installed app. It does not read window titles, page text or keystrokes. Apps that do not report their windows, including some browsers, can leave gaps. Other Wayland compositors lack app attribution here.

If you used the optional [GNOME Shell extension](../desktop/gnome/README.md) before upgrading, select **Use built-in app detection** to switch. Disable the extension separately in GNOME Extensions. Until disabled, it lets other session D-Bus clients request the foreground app even after Time Left quits.

Time Left samples about every five seconds and credits the preceding app between usable samples. A switch between samples may be attributed to the previous app. A short visit may be missed. Recording pauses on a detected lock, after a minute idle, on missing samples and across long gaps such as sleep. If access or saving fails, check the helper, session and storage permissions. Time Left retries in about a minute. Restart the desktop app after changing the system time zone if it still shows the old date.

**System history** is a local preview. On GNOME, choose **Read screen time** to check existing GNOME Shell session activity. GNOME cannot provide per-app totals here. Use **Apps** for the separate recording described above.

### System history on Mac

**Want to see your apps?** Choose **History → Apps**. The number beside Apps is the number of app rows for that day and device. An error on **System history** does not erase those rows. Apple’s Screen Time can stay off if you only want Time Left’s report.

To compare with Apple’s own report, open **History**. If there is a device menu, select **This device**. Choose **System history → Open Screen Time**. You can also use the Apple menu and open **System Settings → Screen Time** yourself. If activity reporting is off, use the control for your Mac.

| macOS | Where to enable Apple’s report |
| --- | --- |
| [27](https://support.apple.com/en-gb/guide/mac-help/mchle4e2edfe/27/mac/27) | **Manage Screen Time → Turn On App & Website Activity** |
| [14](https://support.apple.com/en-gb/guide/mac-help/mchle4e2edfe/14.0/mac/14.0), [15](https://support.apple.com/en-gb/guide/mac-help/mchle4e2edfe/15.0/mac/15.0), [26](https://support.apple.com/en-gb/guide/mac-help/mchle4e2edfe/26/mac/26) | **App & Website Activity → Turn On App & Website Activity** |
| [13](https://support.apple.com/en-gb/guide/mac-help/mchle4e2edfe/13.0/mac/13.0) | Turn on **Screen Time** |
| [12](https://support.apple.com/en-gb/guide/mac-help/mchle4e2edfe/12.0/mac/12.0) | **System Preferences → Screen Time → Options → Turn On** |

Use the Mac for a while, then open [App & Website Activity](https://support.apple.com/en-gb/guide/mac-help/mchle37ec855/27/mac/27) or **App Usage** on older versions. If there is a Device menu, pick this Mac. You can leave **Share across devices** off. Earlier dates may be empty.

![Mac System history setup with instructions for macOS 27 and sample data](../site/screenshots/0.9.8/mac-history.png)

Return to Time Left and choose **Read app usage**. Opening Settings alone starts no read. The preview shows local app intervals that macOS makes available. Overlapping visits to the same app count once. Missing names fall back to app IDs. The source is undocumented and can differ from Apple’s report even when Apple shows activity.

| Message | What to do |
| --- | --- |
| **Can’t access Mac history** | Check Apple’s report directly, or use **Go to Apps**. **About access** explains [Full Disk Access](https://support.apple.com/en-us/149699). It is optional, covers other private files and cannot guarantee usable records. Time Left never enables it. |
| **No Mac history file found** or **Unrecognized Mac history format** | Check Apple’s report. macOS may not expose records in a format Time Left can use. |
| **Mac history is busy** | Wait a moment and retry. The open tab also retries every minute. |
| **No records for this day** | Try a different date. There was no usable visit for this Mac on this day. This is different from a measured zero. |

After you request a read, the tab refreshes when you come back or change the day. Successful reads, empty days and busy files are rechecked every minute while the tab is open. Other failures wait for a retry or a return to the view. Close **History** to end the preview. Neither Mac nor GNOME system history is saved, marked, added to the totals above the tabs or sent to paired devices.

## Website time without an extension

### Mac and Linux

1. Open **History → Sites → Choose browser…**. Pick one local profile and choose **Use browser**. You can also start in **Recording & privacy**. This works independently of app recording.
2. If Time Left asks you to quit the browser, quit it completely. Time Left checks again every minute while running. **Recording & privacy → Refresh** checks immediately. While the browser is busy, the last successful report stays visible with its read time.
3. Review **Sites** for the selected date. Check a domain to mark it distracting. Browser time can overlap app time, so the two totals stay separate.

![Time Left showing daily domain totals from a disposable Firefox profile](../site/screenshots/0.9.10/site-time.png)

Time Left looks in standard profile locations for Chrome, Chromium, Edge, Brave and Firefox. Some versions, custom installations and profiles have no usable timing data. Safari is unsupported. Linux uses system Python 3 with SQLite. Mac uses the system SQLite tool.

Chromium browsers can save how long a tab was in the foreground. This can include idle time or overlapping windows. Firefox can save active view time for some interactions. Neither gives a complete record of attention. Time Left skips missing durations, visits it cannot assign to one local day and non-web pages. It never estimates time from the gap between clicks. Private windows normally leave no history. A browser update or history cleanup can change the report.

Time Left reads the chosen history database locally and keeps up to 30 days of domain totals, a profile identifier and the last read time. It does not save page paths, titles, queries or individual visits. Domain names can reveal sensitive activity. These totals stay off device sync even if you share app time.

**Change browser…** replaces the previous browser totals. **Stop & clear…** removes this selection and its totals. Both leave browser history, marks and previous extension reports intact. A missing or replaced profile needs a fresh choice.

If you used an extension before upgrading, pause it in each browser and turn off **Receive visits from the extension** before choosing a profile. Only one source can be active. Previous extension reports stay separate and can still be shared under your existing sharing choice.

### Android

**Chrome time** in 0.9.11 estimates time by displayed domain from the moment you opt in. It starts off, including on upgrade. It works independently of app saving, Usage Access, device sync and any browser extension.

1. In **Progress → Screen time → Review → Manage**, choose **Set up Chrome time**. You can also start from an empty **Sites** report. If you already receive Firefox visits, pause the companion in Firefox and switch off **Save sites from Firefox** first. This revokes its code and keeps its reports.
2. Read the [disclosure](../site/screenshots/0.9.11/chrome-setup.png). Android Accessibility gives sensitive access to screen information. To continue, choose **Agree and open Settings**. Select **Time Left · Chrome time** under Accessibility and turn it on. You can decline and use the rest of Time Left. If Android [restricts access](https://support.google.com/android/answer/12623953?hl=en), leave it off.
3. Browse in a regular tab in Google Chrome 133–160. Keep Chrome in your preferred language. Leave the address bar visible for several seconds.
4. Return to **Review → Sites** and choose **This device**. Check any domain to mark it distracting. If you have Chrome and Firefox totals on the same day, switch between the two reports. Neither is added to the other or to app time.

**If sites are missing**, pin **Share** next to Chrome’s address bar. Press and hold the shortcut and choose **Edit shortcut → Share this page**. You never need to share anything. If there is no shortcut, check [Chrome Settings → Appearance → Address bar shortcut](https://support.google.com/chrome/answer/14835450?co=GENIE.Platform%3DAndroid&hl=en) or **Settings → Toolbar shortcut** on earlier versions. Chrome translates these names.

Time Left needs a visible control that Chrome shows only in regular tabs. It recognizes the **Share**, **Voice search**, **Translate** and **Add to bookmarks** shortcuts in supported layouts. Some tablets can confirm a regular tab even with the shortcut off. **New tab** can also appear in Incognito, so it cannot confirm a regular tab by itself. When the toolbar is hidden or unclear, timing pauses.

[Phone report](../site/screenshots/0.9.11/phone-sites.png) · [Tablet report](../site/screenshots/0.9.11/tablet-sites.png) · Both examples use synthetic sites.

**How estimates work.** Time Left checks Chrome’s toolbar and unfocused address bar in the background. Two readings of the same domain about two seconds apart confirm an interval. Incognito, editing, a visible keyboard, screen lock, another app or an interruption can leave gaps. Very short visits can disappear and an idle page can count. Browser updates can change the controls. Unsupported versions and other browsers receive no credit. Time Left cannot reconstruct earlier visits or fill gaps after a restart. Local midnight splits confirmed time across dates. Clock and time zone changes end the current interval.

**What stays here.** Time Left saves daily totals for up to 30 days, including the displayed domain and subdomains, date and last save time. Domains can reveal sensitive interests. It does not read page contents or keep addresses, search terms, window text or a list of visits. These totals stay on this device even with sharing on. [Privacy policy](../app/src/main/res/raw/privacy_policy.txt) · [Tested browsers and limits](../VERIFICATION_0.9.11.md)

**Android’s own report** remains available in **Review → Manage → Open Chrome usage**, including in 0.9.10. In [Digital Wellbeing](https://support.google.com/android/answer/9346420?hl=en), choose Chrome and **Show sites** where available. Some devices have no site report. These figures stay in Android. Time Left cannot import them and its estimates can differ.

## Connect a browser

The optional companion can send time while you browse. If you already selected a desktop profile, choose **Stop & clear…** first. On Android, choose **Manage → Stop Chrome time** first if it is enabled.

1. Open **Recording & privacy → Optional browser extension → Receive visits from the extension** on desktop or **Manage → Optional Firefox extension → Save sites from Firefox** on Android. If the listener is busy, close the other instance and choose **Retry** to keep your code.
2. Install the [browser companion](../browser-extension/README.md) on the same device. Update the app before the companion. Use a regular, focused tab in Chromium or desktop Firefox. Firefox for Android is experimental and needs additional page access. The companion does not support Chrome on Android or Safari.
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

Time Left adds milliseconds before formatting. The bars compare rows with the longest entry. If you mark two overlapping apps, both durations contribute to **Distracting apps**, which can exceed screen time. **Distracting sites** stays separate because a site can overlap its browser. The optional extension can send visits from multiple profiles. The built-in desktop reader uses one profile. Each device has its own report. Screen time never earns focus sessions or changes timer history.

## Review a linked device

[Connect the devices](nearby-devices.md), then enable **Share screen time** on Android or **Share daily reports with linked devices** on desktop at both ends. This includes automatic links. Each device sends only its own seven most recent calendar days to participating peers. The summary contains dates, update times, app identifiers and names, domains from the optional extension and durations. Built-in browser totals, marks, individual visits, raw events, browser codes and delivery receipts stay local.

Select the device beside the date. If the chosen day is absent, use **Latest report** or **View latest** to jump to a date supplied by that device, even across midnight or the date line. Changes can take about half a minute to reach a connected peer. A disconnected device can show its last received snapshot. Reconnection replaces the snapshot, including corrections and missing days. Reports never pass through a third device.

## Pause or delete

- On Android you can revoke **Time Left · Chrome time** in Accessibility at any time. The app shows it as paused. **Manage → Stop Chrome time** also ends the in-app opt-in and keeps the reports. **Delete Chrome time** stops recording and removes the Chrome totals. It keeps marks, app and Firefox reports, and Chrome’s own history. Marks include the domain name. Uncheck a domain before deletion to forget that mark, or use **Delete screen time data** to remove all marks and reports.
- Turning off app recording preserves saved days. On desktop **Stop & clear…** removes local browser totals. Turning off the companion listener or deleting screen time revokes the browser code here. The companion can keep timing and retrying while the listener is closed. To stop it, choose **Pause** or **Turn off and forget token** in every browser profile.
- Time Left keeps up to 30 local days and up to 512 entries per list per day. Older days are pruned on use. Marks stay until removed. Turning off sharing clears received summaries here. Removing a peer removes its cached reports here. An offline peer may retain a copy until it reconnects or its cache expires.
- Use **Delete screen time** in recording settings to stop collection and sharing and delete the saved reports, marks and browser code on this device. If a change fails, check file permissions and retry. Focus history, system records and copies already received by other devices are separate. Repeat on each device to clear all copies.
