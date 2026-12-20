# Time Left 0.9.0

## A timer that fits the gap

Today shows the next busy event, your focus goal and the time you have. If a meeting starts in 52 minutes, start a 45-minute focus without changing your usual preset. If a new meeting overlaps your session, you get a warning and keep control of the timer.

- **Nearby devices** — Start on a computer, pause on a phone and resume on a tablet. New codes can connect directly on a private subnet when multicast is blocked. The Devices screen distinguishes connected, confirmed and pending changes. Check the ID before approving or removing a device. [Pairing guide](https://github.com/A-K-6/time-left/blob/v0.9.0/docs/nearby-devices.md)
- **Android** — A tablet can show the timer and agenda side by side or a month beside the selected day. Extend a focus or break from its notification. The widget’s spoken controls follow the current action.
- **Mac and Linux** — Set your daily goal and long breaks, choose a dark appearance, use the mini timer or press F11 for a full-screen countdown. Open Calendar with ⌘2 or Ctrl+2 and search the current view with ⌘F or Ctrl+F.
- **Calendars** — Drag to create, move and resize. Hold Option on Mac or Alt on Linux while dragging to copy. Group local events and undo local edits. Check the destination before confirming a provider change. [Editing guide](https://github.com/A-K-6/time-left/blob/v0.9.0/docs/desktop-calendar-editing.md)

## Downloads and upgrades

| System | Build | Download |
| --- | --- | --- |
| Android 13+ | 0.9.0 · code 17 | [Signed APK](https://github.com/A-K-6/time-left/releases/download/v0.9.0/time-left-0.9.0.apk) |
| macOS · Apple silicon and Intel | 0.9.0 · build 9 | [PKG](https://github.com/A-K-6/time-left/releases/download/v0.9.0/time-left-macos.pkg) |
| Linux · x86-64, X11 or XWayland | 0.9.0 | [Debian / Ubuntu](https://github.com/A-K-6/time-left/releases/download/v0.9.0/time-left_0.9.0-1_amd64.deb) · [Portable archive](https://github.com/A-K-6/time-left/releases/download/v0.9.0/time-left-linux-x86_64.tar.gz) |

Compare your file with [SHA256SUMS.txt](https://github.com/A-K-6/time-left/releases/download/v0.9.0/SHA256SUMS.txt). On Linux use `sha256sum`, on Mac use `shasum -a 256`.

**Android** — Choose **Update** over the signed 0.8.0 app or 0.9.0-rc.1. Keep your existing installation. Returning to an older version can require uninstalling and losing app data.

**Desktop** — Upgrade from 0.4.x or 0.9.0-rc.1 in place. Quit first and keep a private backup of the existing [data folder](https://github.com/A-K-6/time-left/blob/v0.9.0/desktop/README.md#local-data-and-privacy). If a separate menu bar app is named Time Left.app, move that app out of Applications first. The Mac package is unsigned and unnotarized. macOS may block it. Read [Apple’s guidance](https://support.apple.com/en-us/102445) before deciding whether to open it. For portable Linux, extract the archive to a fresh folder and run `Time Left/bin/Time Left`.

## Limits to keep in mind

- Extended Wi-Fi roaming, long periods of phone sleep, camera pairing, physical Mac permissions and live EventKit and Google edits remain unverified. Check your first edit in the calendar you chose. Provider sync timing is outside Time Left’s control. GNOME calendars and linked .ics files are read-only.
- Keep clocks accurate. The newest competing timer start wins. Only recent shared completions travel, up to 30 days or 1,000 sessions. A timer normally alerts on the device that started it. Other devices do not take over a missed sound.
- Local sync is opt-in. It can expose a stable identifier and port to the LAN. Codes can include private network addresses. Calendar titles, personal timer labels and app usage stay out of sync. The app adds no background usage tracker. [Privacy](https://github.com/A-K-6/time-left/blob/v0.9.0/app/src/main/res/raw/privacy_policy.txt) · [Verification](https://github.com/A-K-6/time-left/blob/v0.9.0/VERIFICATION_0.9.0.md)
