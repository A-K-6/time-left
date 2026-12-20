<p align="center">
  <a href="https://a-k-6.github.io/time-left/"><img src="site/icon.svg" width="72" height="72" alt=""></a>
</p>

<h1 align="center">Time Left</h1>

<p align="center">
  A focus timer that fits around your calendar.<br>
  Free and open source for Android, macOS and Linux.
</p>

<p align="center">
  <a href="https://a-k-6.github.io/time-left/"><strong>Try a timer</strong></a> ·
  <a href="#download">Download</a> ·
  <a href="#preview-09">Preview 0.9</a> ·
  <a href="docs/nearby-devices.md">Pair devices</a>
</p>

## Download

The current stable [v0.8.0 release](https://github.com/A-K-6/time-left/releases/tag/v0.8.0) includes these builds. [Verify the checksums](https://github.com/A-K-6/time-left/releases/download/v0.8.0/SHA256SUMS.txt) before installing.

| Platform | Version | Downloads |
| --- | --- | --- |
| Android 13+ · phones and tablets | 0.8.0 | [Signed APK](https://github.com/A-K-6/time-left/releases/download/v0.8.0/time-left-0.8.0.apk) |
| macOS · Apple silicon and Intel | 0.4.0 | [Mac installer](https://github.com/A-K-6/time-left/releases/download/v0.8.0/time-left-macos.pkg) |
| Linux · x86-64 with X11 or XWayland | 0.4.0 | [Debian / Ubuntu](https://github.com/A-K-6/time-left/releases/download/v0.8.0/time-left_0.4.0-1_amd64.deb) · [Portable archive](https://github.com/A-K-6/time-left/releases/download/v0.8.0/time-left-linux-x86_64.tar.gz) |

**Upgrading** — On Android, choose **Update** to keep your data. Quit Time Left before replacing a desktop install. On Mac, move the older separate menu bar app out of Applications first if it also uses the name `Time Left.app`. Mac installers are unsigned and unnotarized. macOS can block them. Read [Apple’s guidance](https://support.apple.com/en-us/102445) before deciding whether to open one.

Optional daily GitHub checks offer stable releases while the app is open. Enable them in **Setup** on Android or **Settings** on desktop. You choose when to download and install.

## Preview 0.9

**[0.9.0-rc.1](https://github.com/A-K-6/time-left/releases/tag/v0.9.0-rc.1) is for testing.** Physical Wi-Fi roaming, long background sessions and live Mac calendar changes still need confirmation. Read the [release notes](RELEASE_0.9.0_NOTES.md) and [verification report](VERIFICATION_0.9.0.md) before upgrading. An Android downgrade can require uninstalling and losing local data.

[Android APK](https://github.com/A-K-6/time-left/releases/download/v0.9.0-rc.1/time-left-0.9.0-rc.1.apk) · [Mac installer](https://github.com/A-K-6/time-left/releases/download/v0.9.0-rc.1/time-left-macos.pkg) · [Linux DEB](https://github.com/A-K-6/time-left/releases/download/v0.9.0-rc.1/time-left_0.9.0-0.rc.1_amd64.deb) · [Portable Linux](https://github.com/A-K-6/time-left/releases/download/v0.9.0-rc.1/time-left-linux-x86_64.tar.gz) · [SHA-256](https://github.com/A-K-6/time-left/releases/download/v0.9.0-rc.1/SHA256SUMS.txt)

![Today on Linux, with 52 free minutes and a suggested 45-minute focus](site/screenshots/today.png)

1. **Start on Today.** Choose Focus, Break or Long break. If you have 52 minutes until a meeting, choose **Focus for 45 min** once. Your usual preset stays available.
2. **Connect a calendar when you want one.** Select calendars in Android’s Calendar tab. On desktop choose **Connect calendar**. For Google, first check that events appear in Apple Calendar or GNOME Calendar. A local calendar and read-only calendar files also work offline. [Desktop setup](desktop/README.md#use-the-calendar) · [Editing and review](docs/desktop-calendar-editing.md)
3. **Continue on another device.** Open **Devices**, turn on local sync on both devices, scan or paste a fresh code and compare the IDs before approving. Wait for **Up to date**. On older versions, open Nearby devices from Setup or Settings. [Pairing and recovery](docs/nearby-devices.md)

<p align="center">
  <a href="site/screenshots/week.png"><img alt="Week view with overlapping events" src="site/screenshots/week.png" width="48%"></a>
  <a href="site/screenshots/tablet.png"><img alt="Tablet showing focus beside the agenda" src="site/screenshots/tablet.png" width="48%"></a>
</p>

[Phone with large text](site/screenshots/phone.png) · [Tablet calendar](site/screenshots/tablet-calendar.png) · [Drag-copy preview](site/screenshots/drag-copy.png) · [Full-screen focus](site/screenshots/focus.png)

## Offline and private

No account is required. The timer, local history and local desktop events work offline. Local sync and GitHub checks start off. Approved devices can share the current timer, presets, daily goal and recent focus completions. A phone can carry changes between private networks. Calendar contents, personal labels, app usage and notification contents stay out of nearby sync. Calendar providers handle their own synchronization.

Optional usage reports read existing OS records on request. Android needs Usage Access, Mac records can be incomplete and GNOME shows active time without individual apps. Time Left adds no background app tracker.

[Android guide](docs/android.md) · [Privacy policy](app/src/main/res/raw/privacy_policy.txt) · [Desktop storage](desktop/README.md#local-data-and-privacy) · [Sync architecture](SYNC_ARCHITECTURE.md)

## Build and test

Use JDK 17. Check out the tag matching your download. For the candidate on Linux, run the following from a fresh clone.

```sh
git clone --branch v0.9.0-rc.1 https://github.com/A-K-6/time-left.git
cd time-left
TIME_LEFT_GESTURE_TESTS=1 xvfb-run -a -s '-screen 0 1600x1000x24' ./gradlew --rerun-tasks :core:test :desktop:test
./gradlew :desktop:run
```

Android requires SDK platform 36, Build Tools 35.0.0 and `ANDROID_HOME`. Run `./gradlew :app:assembleDebug`. See [verification](VERIFICATION_0.9.0.md) for emulator, network and package checks.

[Development plan](PLAN_0.9.0.md) · [Design](DESIGN_SYSTEM.md) · [Performance](PERFORMANCE_0.9.0.md) · [Roadmap](ROADMAP.md) · [Issues](https://github.com/A-K-6/time-left/issues) · [MIT license](LICENSE)

Built by [Aeen Karimian](https://github.com/A-K-6).
