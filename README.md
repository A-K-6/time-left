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

**New in 0.9.11** · See time by website in **Progress → Screen time → Review → Sites** on Android phones and tablets. [Set up Chrome time](docs/screen-time.md#android) in **Manage**. It starts off, needs no extension and keeps new estimates on this device. [Phone report](site/screenshots/0.9.11/phone-sites.png) · [Tablet report](site/screenshots/0.9.11/tablet-sites.png)

On Mac and Linux, open **History → Sites → Choose browser…** to review time from a local browser profile.

**Event reminders** · Choose **Done** to dismiss one alert without changing your calendar or timer. [Android setup](docs/android.md#event-reminders) · [Mac and Linux settings](desktop/README.md#event-reminders)

[Set up screen time](docs/screen-time.md) · [What changed](RELEASE_0.9.11_NOTES.md) · [Verification and device limits](VERIFICATION_0.9.11.md)

The current stable [v0.9.11 release](https://github.com/A-K-6/time-left/releases/tag/v0.9.11) includes these builds. [Verify the checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.11/SHA256SUMS.txt) before installing.

| Platform | Downloads |
| --- | --- |
| Android 13+ | [Universal APK · 3.5 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-0.9.11.apk) |
| macOS 12+ | [Apple silicon · 52.0 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-macos-arm64.pkg) · [Intel · 46.8 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-macos-x86_64.pkg) · [Universal · 89.9 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-macos.pkg) |
| Linux x86-64 | [Debian / Ubuntu · 33.8 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left_0.9.11-1_amd64.deb) · [Portable archive · 46.1 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-linux-x86_64.tar.gz) |
| Linux ARM64 | [Debian / Ubuntu · 33.5 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left_0.9.11-1_arm64.deb) · [Portable archive · 45.8 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-linux-aarch64.tar.gz) |

On Mac, check **About This Mac** for an Apple chip or Intel processor. Universal works on both. On Linux, run `uname -m` and choose x86-64 for `x86_64` or ARM64 for `aarch64`. Both Linux builds need X11 or XWayland.

<details>
<summary>Android APKs by processor</summary>

[arm64-v8a](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-0.9.11-arm64-v8a.apk) · [armeabi-v7a](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-0.9.11-armeabi-v7a.apk) · [x86_64](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-0.9.11-x86_64.apk) · [x86](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-0.9.11-x86.apk)

Each is a signed, standalone APK. Choose one only if you know your device’s processor. The universal APK works across all four.

</details>

<details>
<summary>Optional extensions for live site time and GNOME</summary>

Start with the [built-in options](docs/screen-time.md). If you already use an extension, update Time Left first.

| Companion | Download |
| --- | --- |
| Chromium companion | [Browser extension ZIP](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-browser-0.9.11.zip) · [Setup and Firefox development build](https://github.com/A-K-6/time-left/blob/v0.9.11/browser-extension/README.md) |
| Firefox Android · experimental | [Development ZIP](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-browser-firefox-android-0.9.11.zip) · [Instructions](https://github.com/A-K-6/time-left/blob/v0.9.11/browser-extension/README.md#firefox-for-android--experimental) |
| GNOME Wayland | [Shell extension ZIP](https://github.com/A-K-6/time-left/releases/download/v0.9.11/time-left-gnome-0.9.11.zip) · [Setup and permissions](https://github.com/A-K-6/time-left/blob/main/desktop/gnome/README.md) |

</details>

**Upgrading** — On Android, choose **Update** to keep your data. Quit Time Left before replacing a desktop install. On Mac, move the older separate menu bar app out of Applications first if it also uses the name `Time Left.app`. Mac installers are unsigned and unnotarized. macOS can block them. Read [Apple’s guidance](https://support.apple.com/en-us/102445) before deciding whether to open one.

Optional daily GitHub checks offer stable releases while the app is open. Enable them in **Setup** on Android or **Settings** on desktop. You choose when to download and install.

## Getting started

**From source in 0.9.12** · Select an event to see how much focus time fits right now. On [Android](docs/android.md#calendar), use **Copy to…** to pick another day or time by touch. On [desktop](docs/desktop-calendar-editing.md), press **F** to start focus or drag with Option or Alt to copy. The stable downloads above are still 0.9.11.

Start a focus right below the clock. If you have 45 minutes until a meeting, you can use the whole gap or leave five minutes after a focus and a break. [What’s new in 0.9.11](https://github.com/A-K-6/time-left/releases/tag/v0.9.11)

![Today on Linux showing 25 minutes of focus, 15 minutes of rest and 5 minutes spare](site/screenshots/0.9.5/today.png)

1. **Start on Today.** Choose **45 min** for continuous focus, or **25 min → 15 min rest** to plan a break. The rest starts when you choose it. **Later** keeps your usual cycle.
2. **Keep the timer nearby.** On Android, open **Widgets and notifications**. On desktop choose **Mini timer** or use the Mac menu bar or a supported Linux panel. You can turn the panel timer off in Settings.
3. **Connect a calendar when you want one.** Select calendars in Android’s Calendar tab. On desktop choose **Connect calendar**. For Google, first check that events appear in Apple Calendar or GNOME Calendar. A local calendar and read-only calendar files also work offline. [Desktop setup](desktop/README.md#use-the-calendar) · [Editing and review](docs/desktop-calendar-editing.md)
4. **Continue on another device.** Open **Devices**, turn on local sync on both devices, scan or paste a fresh code and compare the IDs before approving. Wait for **Up to date**. [Pairing and recovery](docs/nearby-devices.md)
5. **Review screen time.** Open **Progress → Screen time → Review** on an Android phone or tablet, or **History** on Mac or Linux. Choose **Manage** or **Recording & privacy** to set up recording. You can mark distracting apps and sites separately. Their totals stay separate so browser time doesn’t count twice. [Screen time guide](docs/screen-time.md)

**After a restart** — To reconnect automatically, open **Devices** on each paired device. Choose **Start at login** on Mac or Linux, or **Start sync after restart** on Android. The setting is off by default. [Startup and opt-out](docs/nearby-devices.md#start-automatically)

If your Mac and tablet are each paired with your phone, turn on **Automatic links** in **Devices** on all three. Your phone can introduce its directly paired devices to each other without another QR scan. Only devices that opt in participate. Once linked, the Mac and tablet can sync directly even when the phone is away.

**Nearby on different networks** — Pair on the same private network once. Turn on [Bluetooth sync](docs/nearby-devices.md#catch-up-over-bluetooth) in **Devices** on each device to catch up when your phone uses mobile data and your computer uses Wi-Fi. Keep Time Left running and allow Bluetooth access. The app prefers a shared network when available.

**Away from home** — Your phone can carry timer changes between home and work. Devices save changes while apart and catch up when they reconnect. Screen time reports travel directly between devices that both enable sharing. No account or sync server is required. [How reconnection works](docs/nearby-devices.md#moving-between-networks)

<p align="center">
  <a href="site/screenshots/0.9.5/week.png"><img alt="Desktop week with editable events" src="site/screenshots/0.9.5/week.png" width="48%"></a>
  <a href="site/screenshots/0.9.5/tablet.png"><img alt="Tablet showing focus beside the agenda" src="site/screenshots/0.9.5/tablet.png" width="48%"></a>
</p>

[Desktop website time](site/screenshots/0.9.10/site-time.png) · [Recording controls](site/screenshots/0.9.10/recording.png) · [Desktop reminder](site/screenshots/0.9.9/reminder.png) · [Desktop settings](site/screenshots/0.9.9/settings.png) · [Phone setup](site/screenshots/0.9.9/phone-setup.png) · [Tablet setup](site/screenshots/0.9.9/tablet-setup.png)

[App time on desktop](site/screenshots/0.9.7/day-review.png) · [Mac history setup](site/screenshots/0.9.8/mac-history.png) · [App time on Android](site/screenshots/0.9.7/phone-review.png) · [Phone with large text](site/screenshots/0.9.5/phone.png) · [Tablet calendar](site/screenshots/0.9.5/tablet-calendar.png) · [Ubuntu panel controls](site/screenshots/0.9.1/panel.png) · [Full-screen focus](site/screenshots/0.9.5/focus.png)

## Offline and private

Time Left has no accounts or hosted sync. The timer, local history and local desktop events work offline. Local sync and GitHub checks start off. Approved devices can share the timer, presets, daily goal and recent focus completions. Calendar contents, personal labels and notification contents stay out of sync. Calendar providers handle their own synchronization.

**App monitoring is off by default.** Android reads existing system records when you grant Usage Access. On Mac and Linux, Time Left tracks the foreground app only while Time Left is running. Linux supports X11 and participating GNOME Wayland apps. Some windows cannot be identified.

**Website time is a separate choice.** Android Usage Access covers apps. With your consent, a separate [Accessibility service](docs/screen-time.md#android) can estimate time in regular Chrome tabs. It pauses for Incognito, address editing and toolbars it cannot identify. Desktop can read recent domain totals from a [supported browser profile](docs/screen-time.md#website-time-without-an-extension). Both kinds of report stay on the device that recorded them.

Time Left keeps 30 days of saved screen time locally. The separate **System history** preview on Mac and GNOME is never saved or shared. Only if both paired devices separately enable screen time sharing do they exchange seven days of per-device summaries, including app names and domains from the optional extension.

[Android guide](docs/android.md) · [Privacy policy](app/src/main/res/raw/privacy_policy.txt) · [Desktop storage](desktop/README.md#local-data-and-privacy) · [Sync architecture](SYNC_ARCHITECTURE.md)

## Build and test

On the development branch use Python 3.9+, Git, JDK 17 and the checked-in wrapper. Set `JAVA_HOME` and `ANDROID_HOME` in your shell profile once. Put `$JAVA_HOME/bin` first on `PATH`. Share the SDK and Gradle user home (default `~/.gradle`) across trusted worktrees. Keep each checkout's `.gradle`, build outputs and local properties separate.

On Linux, install `xvfb`, `xauth`, `openbox` and `x11-utils` (for `xprop`). The check script starts a private display and window manager for keyboard focus and gestures. Its temporary configuration leaves Alt+drag and Alt+Escape available to the tests. Bare Xvfb can fail to return focus after a dialog closes.

```sh
# Once with Android command-line tools on PATH
sdkmanager --sdk_root="$ANDROID_HOME" 'platforms;android-36' 'build-tools;35.0.0'
scripts/check.py --all           # populate the shared Gradle cache
scripts/check.py --offline       # repeat after an edit with cached dependencies
./gradlew -PtimeLeftUiTests=true :app:testDebugUnitTest  # optional Compose tests with Robolectric
```

The Compose tests run the Android activity with simulated phone and tablet displays. They include synthetic screen time collection, permission, recovery and linked-report checks. Their first run downloads the Android framework and native graphics runtime. The regular checks compile Android instrumentation without launching it.

See the [local checks and module map](AGENTS.md#local-checks) for development and the [release guide](docs/releasing.md) for installers. Desktop-only work can start with `./gradlew --build-cache :desktop:run` without an Android SDK.

### Working with a product manager session

Give the main session a goal or a link to a [product request](https://github.com/A-K-6/time-left/issues/new?template=product.md). A sentence is enough. The session follows the [delivery runbook](docs/delivery.md) to coordinate design, platform teams, independent QA and release. See a [calendar example](docs/calendar-delivery.md) and [how to retire finished worktrees](docs/workspaces.md).

### Reproduce the published release

Use JDK 17. To run 0.9.11 on Linux, start from a fresh clone.

```sh
git clone --branch v0.9.11 https://github.com/A-K-6/time-left.git
cd time-left
TIME_LEFT_GESTURE_TESTS=1 xvfb-run -a -s '-screen 0 1600x1000x24' ./gradlew --rerun-tasks :core:test :desktop:test
./gradlew :desktop:run
```

Android requires SDK platform 36, Build Tools 35.0.0 and `ANDROID_HOME`. Run `./gradlew :app:assembleDebug`. See [0.9.11 verification](VERIFICATION_0.9.11.md) for test results and device limits, and [0.9.7 integration checks](VERIFICATION_0.9.7.md#reproduce) for the network probes.

[0.9.1 development plan](PLAN_0.9.1.md) · [Design](DESIGN_SYSTEM.md) · [0.9.1 performance](VERIFICATION_0.9.1.md#desktop-timing) · [Roadmap](ROADMAP.md) · [Issues](https://github.com/A-K-6/time-left/issues) · [MIT license](LICENSE)

Built by [Aeen Karimian](https://github.com/A-K-6).
