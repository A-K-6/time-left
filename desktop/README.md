# Time Left for macOS and Linux

Packaged desktop builds include a Java runtime. You can run them without an Android SDK or a phone connection.

For local pairing and offline testing, see the [Nearby devices guide](../docs/nearby-devices.md). Choose local sync in **Devices** and daily GitHub update checks in **Settings**. Both are off by default. Update checks send GitHub your IP address and a generic request header. You choose when to download and install.

## Upgrading to 0.9.11

Read the [release notes](../RELEASE_0.9.11_NOTES.md) and quit Time Left before installing the update. Existing extension users can keep their settings or [switch to built-in website time](../docs/screen-time.md#website-time-without-an-extension). The app keeps your timers, calendars, visibility settings, screen time history and device pairings. See the [calendar editing guide](../docs/desktop-calendar-editing.md) for gestures, keyboard shortcuts and sync behavior.

For [automatic startup](../docs/nearby-devices.md#start-automatically), open the installed copy, pair a device, then choose **Devices → Start at login**. This option starts off on new installs. Upgrading keeps your choice. Time Left runs in the background when you sign in. Open the app again to see the timer. **Turn off startup** removes the login request and keeps the current session and your pairings. To stop the current session too, quit Time Left.

If you move a portable copy, launch it from its new folder and choose **Update startup**. The Linux entry lives in the XDG autostart directory. Mac uses a per-user LaunchAgent and shows the menu bar timer at login unless you chose **Off**. Check **Login Items** and **Local Network** in System Settings if the Mac blocks reconnection.

To reconnect when nearby devices use different networks, enable [Bluetooth sync](../docs/nearby-devices.md#catch-up-over-bluetooth) in **Devices** on both. On Mac, use the packaged app and allow Bluetooth when asked. Both Linux downloads need a running BlueZ service and a compatible Bluetooth Low Energy adapter for this option. The portable archive also needs Python 3 and PyGObject (`python3-gi` on Debian or Ubuntu). Local network sync works with Bluetooth off.

**Time Left** is the main Mac app. It installs as `Time Left.app`. If you still have the separate menu bar timer named `Time Left.app`, quit it and move it out of Applications first. The package checks the existing app identifier before installation. If you have 0.2.0, quit **Time Left Desktop** before launching **Time Left**. Both desktop versions use the same local data folder. The old bundle can remain on disk.

## Downloads · 0.9.11

Compare the downloaded file with the [release checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.11/SHA256SUMS.txt).

### Mac

Choose the chip listed in **Apple menu → About This Mac**. Use Universal if you’re unsure or want one installer for both types of Mac. All three require macOS 12 or later.

[Apple silicon · 52.0 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-macos-arm64.pkg) · [Intel · 46.8 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-macos-x86_64.pkg) · [Universal · 89.9 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-macos.pkg)

Quit Time Left, double-click the downloaded PKG and open **Time Left** in **Applications**. If the universal version is already installed, you can keep it. The smaller downloads contain the same app.

The app and helpers are ad hoc signed. The installers are unsigned and unnotarized. macOS may ask again about access after an upgrade. If macOS blocks one, see [Apple’s guidance](https://support.apple.com/en-us/102445).

### Linux

Run `uname -m` in a terminal to see which row to use. The graphical app requires X11 or XWayland.

| Processor | Downloads |
| --- | --- |
| Intel / AMD (`x86_64`) | [Debian / Ubuntu · 33.8 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left_0.9.11-1_amd64.deb) · [Portable archive · 46.1 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-linux-x86_64.tar.gz) |
| ARM64 (`aarch64`) | [Debian / Ubuntu · 33.5 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left_0.9.11-1_arm64.deb) · [Portable archive · 45.8 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-linux-aarch64.tar.gz) |

On compatible Debian or Ubuntu systems, install the DEB and open Time Left from the applications menu. For a portable copy, extract the archive to a fresh folder and run `"./Time Left/bin/Time Left"` from the directory where you extracted it. Keep the whole folder together.

## Use the timer

The timer opens with **Start focus** below the clock. Choose a length and a rest there. **Mini timer**, **Full screen** and **Count down to a time…** are below the timer controls. At narrow widths, scroll down for **Today**. The wider window keeps it beside the clock.

**Today** shows your next busy event, later appointments, daily goal and recent sessions. A suggested focus leaves at least five minutes before that event. A changed schedule can show a warning while a timer is running. It never silently shortens your focus. Set your daily goal and dark appearance in **Settings**. The goal can sync but appearance stays here.

Use ⌘ on Mac or Ctrl on Linux with **1** for Today, **2** for Calendar, **Shift+M** for the mini timer and **F** to search the current calendar view. **F11** opens full-screen focus. **Escape** exits full screen without stopping the timer.

With 45 minutes before a meeting, pick **45 min** for continuous focus or **25 min → 15 min rest** to leave five minutes free. **Later** lets you decide about the break when you finish. Pause or add time to see how much still fits. After a focus, choose **Start 15 min rest**, a different duration or **Done**. The rest starts only when you choose it.

Choose a preset or **Custom** for one session. Change your usual lengths (1–180 minutes) and sound preference in **Settings**. **Pause**, **Resume** and **+1 min** apply to duration timers.

To change direction during a running or paused session, select the other mode, choose a length and press **Switch to focus** or **Switch to break**. **Cancel** returns to the original countdown. It keeps running while you choose unless you paused it first. Only finished focuses earn credit, recorded on the local day they finish.

### Keep the timer visible

**Mini timer** keeps the digits, a small timeline and the current controls above other windows where supported. **Expand** returns to the full view. Window titles, the mini view and the menu use generic labels.

In **Settings → Menu bar timer** on Mac or **Top panel timer** on Linux, choose **During sessions** (default), **Always** for an idle shortcut or **Off**. These preferences stay on this computer. The menu can start your usual focus, plan a focus and rest together, pause, resume, add one minute, end a session or start the next one. You can turn the menu off from the menu itself.

- **Mac** uses a status item in the packaged app. The Dock can reopen the window.
- **Ubuntu** uses a StatusNotifier host such as AppIndicator. Some hosts show an icon and put the time inside its menu. The portable build needs `python3-gi` and `gir1.2-dbusmenu-glib-0.4` for this integration. The Debian package declares both. A compatible system tray is an alternative.
- **Close** hides the window if the menu is available. If your desktop lacks a panel and you enabled it, closing the full window during a session opens the mini timer. Closing again offers to quit. When the menu is off, minimize to keep alerts. **Quit Time Left** exits.

On Linux, launching the app again restores the original window where the local filesystem supports Unix sockets. The socket in the profile directory accepts only a wake-up connection. It carries no timer data. If a hidden timer loses its panel, it returns in mini mode without exposing your agenda.

All timers use a saved wall-clock deadline, including during sleep. Changing the system clock can affect the remaining duration. A paused timer keeps its remaining time instead. Quitting stops alerts. Reopening reconciles expired timers once without starting another session. Completion alerts at least a minute late are suppressed. Alerts use the system beep if enabled, and request a desktop notification via `notify-send` on Linux or `osascript` on macOS. Notification settings, available utilities, sound settings and the desktop environment affect delivery.

## History

Time Left refreshes open saved reports about every two seconds. A missing linked date offers **View latest**. Use **This device** for focus completions and system history. Use the arrow keys to reach a row and Space in the **Distracting** column to change its mark. Focus follows the same app or site when the order changes.

**History** opens a day review. Change the date to see saved focus completions for the last 30 days. Choose a device when there are shared reports. On **Apps** or **Sites**, check a row to mark it distracting. Choose **Recording & privacy** to record foreground app time or share summaries. On GNOME Wayland, built-in detection covers apps that report their active window. Apps that do not participate can leave gaps.

For website time, open **Sites → Choose browser…**. Select one supported profile and quit the browser if asked. Use **Recording & privacy → Refresh** to check again. Browser totals stay on this computer even if you share app reports. [See the report](../site/screenshots/0.9.10/site-time.png) · [Review the controls](../site/screenshots/0.9.10/recording.png)

[Screen time and privacy](../docs/screen-time.md) explains the separate controls, Linux dependencies and limits.

Use **Apps** to see how much time Time Left recorded for each app. You can use it even if Apple’s Screen Time is off or **System history** is unavailable.

[Time Left 0.9.8](../RELEASE_0.9.8_NOTES.md) introduced **Open Screen Time** and [setup instructions for your Mac](../docs/screen-time.md#system-history-on-mac). **Read app usage** previews local app durations when macOS allows it. The underlying database is undocumented and may differ from Apple’s own report. On GNOME, **Read screen time** shows existing active-session intervals without per-app totals. Time Left never changes system access or saves or shares these previews.

For ongoing recording keep the app running. Choose **Minimize** when asked, or leave it in the panel. The first valid sample establishes the active app. A second sample about five seconds later lets Time Left save an interval. Check **Recording & privacy** if it stays unavailable. A failed helper or write retries in about a minute. After changing time zones, reopen the app if the desktop runtime still uses the old zone.

## Event reminders

[See settings](../site/screenshots/0.9.9/settings.png) · [See a reminder](../site/screenshots/0.9.9/reminder.png)

Open **Settings → Event reminders**. Choose **At start** or 5, 10, 15 or 30 minutes before the event. **Test reminder** previews the card without saving your choices. Choose **OK** to save. You can mute reminder sounds separately from timer sounds.

Time Left checks busy events on your selected calendars. It skips all-day events and known declines. Reminders start off on each computer. Keep Time Left running, even if you hide the window. Quitting the app stops reminders.

- Select **Done** to dismiss this occurrence on this computer. Your calendar, timer and future occurrences stay intact.
- Use the arrows to see overlapping reminders. **Open calendar** takes you to the appointment.
- With a single pending reminder, the active menu bar or panel timer offers **Done with reminder**. System alerts hide event titles. Return to the main window to see the details. On Linux, notification services that support actions also offer **Done** directly on a single alert.

For system alerts, allow notifications on your desktop. Linux uses the desktop notification service and Python 3 with PyGObject for actions. Portable installs can fall back to `notify-send` (the `libnotify-bin` package on Debian and Ubuntu). The in-app card works without them.

## Use the calendar

In 0.9.12, select an event or use **[** and **]** to step through the day. Check the proposed minutes, then click **Start focus** or press **F**. Focus starts now. A future selection gives you time before the event. **View timer** opens an existing timer without replacing it. The [calendar guide](../docs/desktop-calendar-editing.md) covers busy times, copying and local Undo.

### Google Calendar on Mac

In 0.9, select **Connect calendar** on the timer or calendar screen. If you have already connected a source, choose **Calendar accounts** in the calendar sidebar.

1. Choose **Open Apple Calendar**. In the Calendar menu, choose **Add Account → Google**. Sign in and enable Calendars. Confirm that your Google events appear in Apple Calendar. [Google’s setup guide](https://support.google.com/calendar/answer/99358?co=GENIE.Platform%3DDesktop&hl=en)
2. Return to Time Left and choose **Use Apple Calendar**. Allow full calendar access when prompted. If access was denied, check **System Settings → Privacy & Security → Calendars**, then refresh in Time Left.
3. Choose **Open calendar → + Event**. Select the writable Google calendar by name and account. **On this device** saves only in Time Left. Save a test event, then check it in Apple Calendar and Google Calendar.
4. Open an existing personal event to change its title or time. Time Left saves through Apple Calendar. macOS manages synchronization with Google, so remote changes can take time. Manage recurring events, meetings with guests and deletions in Apple Calendar.

In **Open calendar → Show in Time Left**, uncheck any calendars you want to hide. To keep just one, choose **None** and check the one you want. These choices apply to both the calendar and timer suggestions and stay saved on this computer. They leave Apple Calendar, Google Calendar and running timers unchanged.

Time Left listens for Mac calendar changes after you grant access. It also checks on return and about once a minute while the full window is visible. **Checked at** shows the last successful read. It cannot tell when Google last synced with your Mac.

You can read and edit events through Apple Calendar without setting up a Google Cloud project.

### Linux and calendar files

**Use GNOME Calendar** reads events through Evolution Data Server on Linux. On Debian or Ubuntu, the portable build needs `evolution-data-server`, `python3-gi` and `gir1.2-ecal-2.0` for this option. The Debian package includes them as dependencies. On other desktops you can still link an exported calendar with **Connect calendar → Open .ics**.

Use the sidebar to select sources for the timeline and free-time suggestions. Device events are loaded into memory. Linux device calendars are read-only. Starting an event timer saves its title with the timer. **Disconnect** forgets the selection. New events default to **On this device** when selected. The calendar provider manages account sync. If the same account is also connected directly through Google, deselect one copy to avoid duplicate events.


From Today, use **+ Event** for a new event or **Edit** beside a meeting to change it directly. Choose **Open calendar** for the full schedule. Click a date in the small month or use the arrows to change the displayed period. **Today** jumps to the current time. Click a day heading to zoom in and **Week** to return.

- Click an empty time slot for a 30-minute event or drag to choose a duration. Choose a calendar, enter a title, check the times and press **Save**.
- Click an event to select it. Double-click or press **Enter** to edit it. Use **−15 min** or **+15 min** to move both ends before saving. Drag a timed event to move it or drag either edge to resize it. **Shift-click** local events to move them together.
- Press **Option** on Mac or **Alt** on Linux before or during a drag to make a copy. Check the preview for the time and calendar. **Esc** cancels the drag. Local drops save immediately unless there is a conflict. External drops ask for confirmation, then refresh automatically.
- Check or uncheck calendars to control both the grid and timer suggestions. Use **Event list** for crowded days. **Time this event** starts a countdown for a meeting already underway.
- Press **?** or **⌘ K** on Mac (**Ctrl K** on Linux) to search commands. Use **↑ / ↓** to pick a command and **Enter** to run it.
- **C** or **N** creates an event. **D / W** switches day and week, **T** goes to today, **← / →** changes views, **J / K** steps by week, and **L** opens the event list.
- **[ / ]** selects the previous or next event. **E** or **Enter** opens it. **⌘ D** duplicates the title and time without copying guests. **Delete** asks before removing a writable event. **Esc** clears selection, then returns to the timer.
- **⌘ ↑ / ↓** moves a timed event by 15 minutes. Add **Shift** to adjust its end instead. **⌘ ← / →** moves it by one day. **⌘ Shift D** copies it to the next day. **⌘ Z** undoes a local change. Use **Ctrl** in place of **⌘** on Linux.

**On this device** saves events locally. **Open .ics** links one read-only file up to 16 MiB and 20,000 occurrences per scan. Use **Manage .ics** to replace or remove the link. The original file stays in place. The app reloads sources at launch and on **Refresh**. It also checks for changes when you return and periodically while visible.

Timer suggestions look seven days ahead and skip all-day, cancelled, free and declined Google events. An exported file may lack your RSVP. A running timer keeps its original deadline if an event changes. **Count down to a time** works without a calendar.

## Connect Google Calendar

On Mac, start with [Google Calendar on Mac](#google-calendar-on-mac). The instructions below are for the advanced direct API connection.

This optional setup uses your own Google Cloud project. Use the same project throughout. Time Left connects directly to Google and supports one Google account with multiple calendars per computer.

1. Choose **Connect calendar → Google API setup**. In [Google Cloud](https://console.cloud.google.com/apis/library/calendar-json.googleapis.com), select or create a project and enable the Google Calendar API.
2. [Configure Google Auth](https://developers.google.com/workspace/guides/configure-oauth-consent). Enter the app name and contact details. If using an external app in Testing, add the Google account you will sign in with under [Audience → Test users](https://console.cloud.google.com/auth/audience). Under Data Access, select the Calendar scopes `calendar.calendarlist.readonly` and `calendar.events`.
3. In [Clients](https://console.cloud.google.com/auth/clients), create an OAuth client of type **Desktop app**. Download its JSON file and keep it private.
4. In Time Left, click **Choose JSON…**, select that file and approve the two calendar permissions in your browser. The browser redirects to a temporary address on your own computer. Return to the app and check the calendars you want.
5. For a first check, create a private event without guests on a writable Google calendar and verify it appears in Google Calendar. Click **Refresh** to pick up changes made elsewhere.

Use **Calendar accounts → Google settings → Reconnect** if sign-in expires. You can reuse the saved client. [Google limits refresh tokens for external apps in Testing to seven days](https://developers.google.com/identity/protocols/oauth2#expiration) for these permissions. **Disconnect** removes the saved Google login from this computer and leaves your Google events intact. To revoke access at Google, visit [your account connections](https://myaccount.google.com/connections).

## Local data and privacy

The optional built-in browser reader keeps a profile identifier, the last read time and up to 30 days of domain totals in the local screen time folder. **Stop & clear** removes the selection and those totals. It leaves browser history and previous extension reports intact.

Since 0.9.7 the companion sends a visit end time to split late deliveries at midnight. The app keeps bounded delivery IDs with the local totals to recognize retries across restarts. These IDs stay out of shared summaries. Upgrade the app before the companion. Older builds cannot read local days with receipts and may hide cached reports from a device behind your calendar date. Keep using 0.9.7 or later on this profile. Linked devices still exchange the same report format. See [site timing and permissions](../browser-extension/README.md).

If Time Left cannot read a saved file, quit the app and back up the entire folder privately before restoring a known good copy from the same installation. Check free space and permissions before retrying. Keep device keys and Google credentials private. Avoid copying this folder to another device. For a lost pairing key, see [pairing recovery](../docs/nearby-devices.md#connection-problems).

`timer.properties` stores preferences, the calendar file path, recent focus completions and the active or last completed timer, including its title. `calendar.json` holds local events and calendar visibility settings. `google-account.json` stores the OAuth client and refresh token in a file readable and writable only by your user account. Optional local pairing stores the device private key in `nearby.pem` and approved peers in `nearby.properties`. The `screen-time` folder holds optional daily totals, saved marks, shared reports and the browser token. These files are unencrypted. Keep them private. Google events are loaded into memory and the app excludes event titles from desktop notification commands.

- macOS uses `~/Library/Application Support/Time Left/`.
- Linux uses `$XDG_STATE_HOME/time-left/` or `~/.local/state/time-left/`.

## Run and build from source

Use JDK 17 and the repository's Gradle wrapper. Run from the repository root.

```sh
./gradlew :core:test :desktop:test
./gradlew :desktop:run
```

The window test runs when a graphical display is available. On a headless Linux builder with Xvfb, use `xvfb-run -a ./gradlew :desktop:test --rerun-tasks`.

```sh
desktop/package.sh linux
desktop/package.sh macos
```

The scripts put packages under `artifacts/desktop/`. The Linux build uses the host JDK’s `jpackage` and `readelf` from binutils to create a portable archive for the host CPU. Build on native x86-64 or ARM64 Linux. The **Check Linux release** workflow launches the archive and DEB on both architectures. It also produces a Debian package when `dpkg-deb` and `fakeroot` are available. Build the Mac ZIP on macOS with the Xcode command line tools and the macOS 14 SDK or later. The Mac build compiles a native launcher and calendar, panel and Bluetooth helpers. It verifies pinned Eclipse Temurin 17 runtime downloads for both Mac architectures. The executables use ad hoc signatures. The app has no Developer ID signature or notarization.

After `desktop/package.sh macos`, use the installer script from the same checkout to create all three installers from that ZIP. Each single-processor package includes its own runtime and the matching signed slices of the launcher and native helpers.

```sh
desktop/packaging/macos-installer.sh
desktop/packaging/macos-installer.sh arm64
desktop/packaging/macos-installer.sh x86_64
```

## Check a Mac release

Download the installer and `SHA256SUMS.txt` from the [combined release](https://github.com/A-K-6/time-left/releases/tag/v0.9.11). Run the following in the directory containing both files. Check that the installer reports `OK`.

```sh
file=time-left-macos-arm64.pkg  # use your downloaded filename
grep -F "  $file" SHA256SUMS.txt | shasum -a 256 -c -
```

Before a new desktop release, update `desktop/src/main/resources/time-left-version.txt` and increment the build number in `desktop/packaging/Info.plist` (`CFBundleVersion`). The installer checks the build number on upgrade.

For a new build, run **Check macOS release** on the desired ref with tag `source` and its full commit SHA in the checksum field. For a matching combined release such as `v0.9.11`, enter its tag and universal PKG checksum on the matching ref to make smaller installers from that exact payload. Legacy `desktop-v*` and `macos-v*` tags accept the ZIP checksum. The workflow tests installation and launch on Apple silicon and Intel. The `macos-installer` artifact holds the universal PKG. For combined and source builds, `macos-native` holds the other two.

For source builds, the two `macos-views-*` artifacts show the timer at regular and narrow widths, Devices and synthetic System history states in both themes. A separate check runs the installed reader and native name lookup against a disposable SQLite database. Live Screen Time settings, privacy prompts, browser quarantine, notifications and audio still need device checks.
