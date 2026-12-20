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
  <a href="#getting-started">Getting started</a> ·
  <a href="docs/nearby-devices.md">Pair devices</a>
</p>

## Download

The current stable [v0.9.1 release](https://github.com/A-K-6/time-left/releases/tag/v0.9.1) includes these builds. [Verify the checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.1/SHA256SUMS.txt) before installing.

| Platform | Downloads |
| --- | --- |
| Android 13+ | [Universal APK · 3.3 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-0.9.1.apk) |
| macOS 12+ | [Apple silicon · 51.6 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-macos-arm64.pkg) · [Intel · 46.4 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-macos-x86_64.pkg) · [Universal · 89.5 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-macos.pkg) |
| Linux x86-64 | [Debian / Ubuntu](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left_0.9.1-1_amd64.deb) · [Portable archive](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-linux-x86_64.tar.gz) |
| Linux ARM64 | [Debian / Ubuntu](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left_0.9.1-1_arm64.deb) · [Portable archive](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-linux-aarch64.tar.gz) |

On Mac, check **About This Mac** for an Apple chip or Intel processor. Universal works on both. On Linux, run `uname -m` and choose x86-64 for `x86_64` or ARM64 for `aarch64`. Both Linux builds need X11 or XWayland.

<details>
<summary>Android APKs by processor</summary>

[arm64-v8a](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-0.9.1-arm64-v8a.apk) · [armeabi-v7a](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-0.9.1-armeabi-v7a.apk) · [x86_64](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-0.9.1-x86_64.apk) · [x86](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-0.9.1-x86.apk)

Each is a signed, standalone APK. Choose one only if you know your device’s processor. The universal APK works across all four and adds about 50 KB.

</details>

**Upgrading** — On Android, choose **Update** to keep your data. Quit Time Left before replacing a desktop install. On Mac, move the older separate menu bar app out of Applications first if it also uses the name `Time Left.app`. Mac installers are unsigned and unnotarized. macOS can block them. Read [Apple’s guidance](https://support.apple.com/en-us/102445) before deciding whether to open one.

Optional daily GitHub checks offer stable releases while the app is open. Enable them in **Setup** on Android or **Settings** on desktop. You choose when to download and install.

## Getting started

With 45 minutes until your next meeting, use the whole gap for focus or leave five minutes free after a focus and a rest. See the [release notes](RELEASE_0.9.1_NOTES.md) and [verification report](VERIFICATION_0.9.1.md) for platform details.

![Today on Linux showing 25 minutes of focus, 15 minutes of rest and 5 minutes spare](site/screenshots/0.9.1/today.png)

1. **Start on Today.** Choose **45 min** for continuous focus, or **25 min → 15 min rest** to plan a break. The rest starts when you choose it. **Later** keeps your usual cycle.
2. **Keep the timer nearby.** On Android, open **Widgets and notifications**. On desktop choose **Mini timer** or use the Mac menu bar or a supported Linux panel. You can turn the panel timer off in Settings.
3. **Connect a calendar when you want one.** Select calendars in Android’s Calendar tab. On desktop choose **Connect calendar**. For Google, first check that events appear in Apple Calendar or GNOME Calendar. A local calendar and read-only calendar files also work offline. [Desktop setup](desktop/README.md#use-the-calendar) · [Editing and review](docs/desktop-calendar-editing.md)
4. **Continue on another device.** Open **Devices**, turn on local sync on both devices, scan or paste a fresh code and compare the IDs before approving. Wait for **Up to date**. On older versions, open Nearby devices from Setup or Settings. [Pairing and recovery](docs/nearby-devices.md)

<p align="center">
  <a href="site/screenshots/0.9.1/week.png"><img alt="Week view with overlapping events" src="site/screenshots/0.9.1/week.png" width="48%"></a>
  <a href="site/screenshots/0.9.1/tablet.png"><img alt="Tablet showing focus beside the agenda" src="site/screenshots/0.9.1/tablet.png" width="48%"></a>
</p>

[Phone with large text](site/screenshots/0.9.1/phone.png) · [Tablet calendar](site/screenshots/0.9.1/tablet-calendar.png) · [Ubuntu panel controls](site/screenshots/0.9.1/panel.png) · [Full-screen focus](site/screenshots/0.9.1/focus.png)

## Offline and private

No account is required. The timer, local history and local desktop events work offline. Local sync and GitHub checks start off. Approved devices can share the current timer, presets, daily goal and recent focus completions. A phone can carry changes between private networks. Calendar contents, personal labels, app usage and notification contents stay out of nearby sync. Calendar providers handle their own synchronization.

Optional usage reports read existing OS records on request. Android needs Usage Access, Mac records can be incomplete and GNOME shows active time without individual apps. Time Left adds no background app tracker.

[Android guide](docs/android.md) · [Privacy policy](app/src/main/res/raw/privacy_policy.txt) · [Desktop storage](desktop/README.md#local-data-and-privacy) · [Sync architecture](SYNC_ARCHITECTURE.md)

## Build and test

On the development branch use Python 3.9+, Git, JDK 17 and the checked-in wrapper. Set `JAVA_HOME` and `ANDROID_HOME` in your shell profile once. Put `$JAVA_HOME/bin` first on `PATH`. Share the SDK and Gradle user home (default `~/.gradle`) across trusted worktrees. Keep each checkout's `.gradle`, build outputs and local properties separate. Linux window and gesture tests use `xvfb` and `xauth`.

```sh
# Once with Android command-line tools on PATH
sdkmanager --sdk_root="$ANDROID_HOME" 'platforms;android-36' 'build-tools;35.0.0'
scripts/check.py --all           # populate the shared Gradle cache
scripts/check.py --offline       # repeat after an edit with cached dependencies
```

See the [module map](AGENTS.md) for fast checks and the [release guide](docs/releasing.md) for installers. Desktop-only work can start with `./gradlew --build-cache :desktop:run` without an Android SDK.

### Reproduce the published release

Use JDK 17. The `v0.9.1` tag contains the app source. The [additional packaging scripts](https://github.com/A-K-6/time-left/tree/85c4a80fcb51251d94ad3fe73349f4364b1f398e) build the processor-specific downloads from that same app code. To run 0.9.1 on Linux, start from a fresh clone.

```sh
git clone --branch v0.9.1 https://github.com/A-K-6/time-left.git
cd time-left
TIME_LEFT_GESTURE_TESTS=1 xvfb-run -a -s '-screen 0 1600x1000x24' ./gradlew --rerun-tasks :core:test :desktop:test
./gradlew :desktop:run
```

Android requires SDK platform 36, Build Tools 35.0.0 and `ANDROID_HOME`. Run `./gradlew :app:assembleDebug`. See [verification](VERIFICATION_0.9.1.md) for JVM tests, network checks, installer upgrades and device limits.

[Development plan](PLAN_0.9.1.md) · [Design](DESIGN_SYSTEM.md) · [Performance](VERIFICATION_0.9.1.md#desktop-timing) · [Roadmap](ROADMAP.md) · [Issues](https://github.com/A-K-6/time-left/issues) · [MIT license](LICENSE)

Built by [Aeen Karimian](https://github.com/A-K-6).
