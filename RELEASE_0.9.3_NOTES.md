## Direct sync between your devices

Time Left 0.9.3 removes the optional server connection and its download. Sync runs directly between your devices on a shared private network. No account or server setup is needed. The app ignores any server address saved by 0.9.2.

- **Keep your pairings.** If your Mac and tablet are already paired with your phone, turn on **Devices → Automatic links** on all three. Let the phone connect to each once. The Mac and tablet can then sync with each other while the phone is away.
- **Move between home and work.** Devices remember two recent local addresses for each trusted peer. Changes made while apart sync when devices reconnect. A phone can carry timer changes from one network to another. Isolated networks cannot exchange changes live.
- **Reconnect without removing a device.** If both addresses change and Wi-Fi discovery is blocked, use **Devices → Pair or reconnect a device**. Show a fresh QR code on one device and scan or paste it on the other. Both devices still verify their saved IDs.
- **Review your day.** Local app and website totals, distraction marks and sharing choices carry over. Devices exchange seven days of their own reports only when both enable sharing. They never forward reports received from other devices.

[Pairing and recovery](https://github.com/A-K-6/time-left/blob/v0.9.3/docs/nearby-devices.md) · [Screen time and browser setup](https://github.com/A-K-6/time-left/blob/v0.9.3/docs/screen-time.md)

## Update

- **Android 13 or later** — Use `time-left-0.9.3.apk` and choose **Update**. The four smaller APKs are alternatives for specific processors. All five use version code 20 and the existing release certificate.
- **macOS 12 or later** — Quit Time Left, then choose the Apple silicon, Intel or universal installer. These packages are unsigned and unnotarized. macOS may block them. [Mac upgrade guide](https://github.com/A-K-6/time-left/blob/v0.9.3/desktop/README.md#mac)
- **Linux** — Choose the Debian package or portable archive for x86-64 or ARM64. Each includes a runtime.

[SHA-256 checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.3/SHA256SUMS.txt) · [Android privacy policy](https://github.com/A-K-6/time-left/blob/v0.9.3/app/src/main/res/raw/privacy_policy.txt)
