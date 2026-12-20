## Time Left 0.9.2

**Review your day on Android, macOS and Linux.** See which apps and sites took your time on each device. Mark the ones you find distracting. Site time appears separately because it overlaps browser time.

- **Android phones and tablets** — Tap the progress bar, then **Screen time → Review → Manage**. Grant Usage Access and turn on **Save app and screen time** to import today and yesterday.
- **Mac and Linux** — Open **History → Recording & privacy** and choose **Record time by app**. Keep Time Left running. Linux app recording uses X11 or the [optional GNOME Wayland extension](https://github.com/A-K-6/time-left/blob/v0.9.2/desktop/gnome/README.md).
- **Sites** — Enable site recording and enter the private code in the [browser companion](https://github.com/A-K-6/time-left/blob/v0.9.2/browser-extension/README.md). The desktop ZIP supports unpacked Chromium and temporary Firefox installs. Firefox Android has a separate experimental development build. Chrome on Android and Safari have no companion in this release.

Recording starts off. Time Left keeps 30 days locally. Turn on report sharing on **both** devices to see the last seven days of app names, IDs, domains and durations by device. Your distraction choices stay local. [How to read, pause or delete reports](https://github.com/A-K-6/time-left/blob/v0.9.2/docs/screen-time.md)

## Connect your devices

Already paired your Mac and tablet with your phone? Update all three, then turn on **Devices → Automatic links** on each. Let them connect to the phone once. The Mac and tablet can then sync directly while the phone is away. Existing manual pairings carry over.

For different networks, run the [optional self-hosted relay](https://github.com/A-K-6/time-left/blob/v0.9.2/relay/README.md) on a reachable host. Enter its `host:port` under **Devices → Connect across networks** on each device. Linked devices retry interrupted connections and prefer a direct route when available. Both ends must be online. Time Left operates no public relay. [Pairing and recovery](https://github.com/A-K-6/time-left/blob/v0.9.2/docs/nearby-devices.md)

## Install or update

- **Android 13+** — Choose `time-left-0.9.2.apk` unless you know your processor. All five APKs use the same release certificate and version code 19.
- **macOS 12+** — Quit Time Left before installing. Choose Apple silicon, Intel or Universal. The PKGs are unsigned and unnotarized. macOS may block them. [Mac upgrade guide](https://github.com/A-K-6/time-left/blob/v0.9.2/desktop/README.md#mac)
- **Linux** — Choose a Debian package or portable archive for x86-64 or ARM64. Both include a runtime.

[SHA-256 checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.2/SHA256SUMS.txt) · [Android privacy policy](https://github.com/A-K-6/time-left/blob/v0.9.2/app/src/main/res/raw/privacy_policy.txt)
