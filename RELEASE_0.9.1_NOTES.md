# Time Left 0.9.1

## Make room for a break

Have 45 minutes until your next meeting? Use all 45 for focus, or choose **25 min** and **15 min rest**. The timeline shows the five minutes left to get ready. If you pause or extend your session, you can see how much still fits. The timer keeps its deadline when the calendar changes.

After focus, start the planned rest, pick a different length or choose **Done**. Rest starts when you choose it. **Later** keeps your usual break cycle. A one-time plan stays on the device where you chose it, even when you pause from a paired device.

## Keep the timer in reach

- **Android** — Resize the Timer controls widget for a focus-and-rest shortcut and a one-minute extension. Use **Widgets and notifications** to turn ongoing controls on or off separately from finish alerts.
- **Mac and Linux** — Pause, resume, add a minute or open the mini timer from the Mac menu bar or a supported Linux panel. In Settings, show the controls during sessions, always or never. If a hidden timer loses its panel, the mini timer returns without showing your agenda.
- **Calendar** — Edit the next appointment from Today. Tap a free quarter hour on Android to open a draft in your calendar app. On desktop, move an appointment by 15 minutes without changing its length. **Now** on Android and **Today** on desktop bring you back to the current time.

## Downloads

| Platform | Downloads |
| --- | --- |
| Android 13+ | [Universal APK · 3.3 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-0.9.1.apk) |
| macOS 12+ | [Apple silicon · 51.6 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-macos-arm64.pkg) · [Intel · 46.4 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-macos-x86_64.pkg) · [Universal · 89.5 MB](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-macos.pkg) |
| Linux x86-64 | [Debian / Ubuntu](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left_0.9.1-1_amd64.deb) · [Portable archive](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-linux-x86_64.tar.gz) |
| Linux ARM64 | [Debian / Ubuntu](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left_0.9.1-1_arm64.deb) · [Portable archive](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-linux-aarch64.tar.gz) |

Already using 0.9.1? You can keep your current installation. The smaller downloads contain the same app.

On Mac, check **About This Mac** for an Apple chip or Intel processor. Universal works on both. On Linux, run `uname -m` and choose x86-64 for `x86_64` or ARM64 for `aarch64`. Both Linux builds need X11 or XWayland.

<details>
<summary>Android APKs by processor</summary>

[arm64-v8a](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-0.9.1-arm64-v8a.apk) · [armeabi-v7a](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-0.9.1-armeabi-v7a.apk) · [x86_64](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-0.9.1-x86_64.apk) · [x86](https://github.com/A-K-6/time-left/releases/download/v0.9.1/time-left-0.9.1-x86.apk)

Each is a signed, standalone APK. Choose one only if you know your device’s processor. The universal APK works across all four and adds about 50 KB.

</details>

Compare your download with [SHA256SUMS.txt](https://github.com/A-K-6/time-left/releases/download/v0.9.1/SHA256SUMS.txt). Use `sha256sum` on Linux or `shasum -a 256` on Mac.

## Upgrading from 0.9.0

- **Android** — Choose **Update** to keep your data. The APK uses the same signing certificate as 0.9.0. If installation fails, keep your current app and data while you check the cause.
- **Desktop** — Quit Time Left and keep a private backup of your [data folder](https://github.com/A-K-6/time-left/blob/4d5087dac6ca564e991b8dde4e377b0b6b53a288/desktop/README.md#local-data-and-privacy). For portable Linux, extract to a fresh folder and run `Time Left/bin/Time Left`.
- **Mac** — If the older, separate menu bar app is named Time Left.app, move it out of Applications first. All three installers are unsigned and unnotarized. macOS may block them. Read [Apple’s guidance](https://support.apple.com/en-us/102445) before deciding whether to open one.

## Platform notes

Android controls depend on notification permissions, the launcher and power settings. Live Updates and Xiaomi HyperIsland visibility are unconfirmed on physical phones. The floating mini timer on Mac is a window. Linux panels vary in their support for a countdown label. The app keeps personal labels and event titles out of shared timer data.

[What was tested](https://github.com/A-K-6/time-left/blob/4d5087dac6ca564e991b8dde4e377b0b6b53a288/VERIFICATION_0.9.1.md) · [Pairing guide](https://github.com/A-K-6/time-left/blob/v0.9.1/docs/nearby-devices.md) · [Privacy](https://github.com/A-K-6/time-left/blob/v0.9.1/app/src/main/res/raw/privacy_policy.txt)
