<p align="center">
  <a href="https://a-k-6.github.io/time-left/"><img src="site/icon.svg" width="72" height="72" alt=""></a>
</p>

<h1 align="center">Time Left</h1>

<p align="center">
  A focus timer that fits around your calendar.<br>
  Free and open source for Android, macOS and Linux.
</p>

<p align="center">
  <a href="https://a-k-6.github.io/time-left/"><strong>Try the timer</strong></a> ·
  <a href="#download">Download</a> ·
  <a href="https://github.com/A-K-6/time-left/releases/latest">Release notes</a>
</p>

## Download

| Platform | Version | Installer |
| --- | --- | --- |
| Android 13+ · phones and tablets | 0.8.0 | [Signed APK](https://github.com/A-K-6/time-left/releases/download/v0.8.0/time-left-0.8.0.apk) |
| macOS · Apple silicon and Intel | 0.4.0 | [Mac installer](https://github.com/A-K-6/time-left/releases/download/v0.8.0/time-left-macos.pkg) |
| Linux · x86-64 | 0.4.0 | [Debian / Ubuntu](https://github.com/A-K-6/time-left/releases/download/v0.8.0/time-left_0.4.0-1_amd64.deb) · [Portable archive](https://github.com/A-K-6/time-left/releases/download/v0.8.0/time-left-linux-x86_64.tar.gz) |

**Mac users** — Quit Time Left before upgrading. If you have the older menu bar app named `Time Left.app`, move it out of Applications first. This preview is unsigned and unnotarized. macOS may block it. See [Apple’s guidance](https://support.apple.com/en-us/102445).

Enable daily GitHub update checks in **Setup** on Android or **Settings** on desktop. Downloads and installation remain manual. Install the [latest release](https://github.com/A-K-6/time-left/releases/latest) over the previous public build. On Android, choose **Update** to keep your data. Linux requires X11 or XWayland. [Download SHA-256 checksums](https://github.com/A-K-6/time-left/releases/download/v0.8.0/SHA256SUMS.txt).

## Fit a session into your day

Your next meeting starts in 20 minutes. Choose a 15-minute focus, leave five minutes to prepare and keep your usual 25-minute preset for later.

- **Find a gap.** Select your calendars to see when the next busy event starts. You can also start a timer without calendar access.
- **Stay with the task.** Use an Android widget or the desktop mini timer. Pause, resume or switch to a break. Only finished focus sessions count.
- **Look back.** Open Progress on Android or History on desktop to see completed sessions. You can also read existing device activity where your system makes it available.

## Privacy and devices

Time Left works offline without an account. For a shared timer, open **Nearby devices** in Setup on Android or Settings on desktop. [Pair your devices](docs/nearby-devices.md) on the same private network. Start a focus on your laptop, pause it on your phone and pick it up on your tablet.

Local sync and update checks are off by default. Paired devices share timer state, duration presets, daily goal and recent completions. A phone can carry changes between networks when it reconnects. Calendar details, custom labels and usage records stay private to each device. Your calendar provider handles calendar sync.

Device usage is optional. Android requires Usage Access, macOS records may be incomplete, and GNOME shows active time without per-app totals. Time Left does not run a background app tracker.

[Android privacy policy](https://github.com/A-K-6/time-left/blob/v0.8.0/app/src/main/res/raw/privacy_policy.txt) · [Desktop setup and data storage](https://github.com/A-K-6/time-left/blob/v0.8.0/desktop/README.md#history) · [Android timer guide](docs/android.md)

## Build from source

Use the [v0.8.0 source](https://github.com/A-K-6/time-left/tree/v0.8.0) to match the downloads above. The default branch can differ from the published release. Start with JDK 17.

```sh
git clone --branch v0.8.0 https://github.com/A-K-6/time-left.git
cd time-left
./gradlew :core:test :desktop:test
./gradlew :desktop:run
```

For Android, install SDK platform 36 and Build Tools 35.0.0, set `ANDROID_HOME`, then run `./gradlew :app:assembleDebug`.

[Report an issue](https://github.com/A-K-6/time-left/issues) · [MIT license](LICENSE) · Built by [Aeen Karimian](https://github.com/A-K-6)
