## Nearby sync across different networks

A phone on mobile data and a nearby Mac on Wi-Fi can now catch up over Bluetooth. Time Left still prefers a shared private network when available. There is no sync server, relay or account to set up.

### Try it with your devices

1. **Update each device to 0.9.4.** Keep existing pairings. For a new device, pair once on the same private network.
2. **Link your Mac and tablet.** If both are already paired to your phone, turn on **Devices → Automatic links** on all three. Let the phone connect to each. Once the Mac and tablet list each other, they can sync directly even when the phone is away.
3. **Turn on Devices → Bluetooth sync** on each device. Allow **Nearby devices** on Android or Bluetooth access on Mac. Leave Time Left running. Switch your phone to mobile data, keep the Mac on Wi-Fi and look for **Bluetooth · Up to date** on both. Try pausing a timer on one and resuming it on the other.

Bluetooth sync starts off. Screen time sharing stays separate. Only devices with **Share screen time** enabled at both ends exchange their own seven days of app and site summaries. Timer changes can sync while a large report is still arriving.

If devices are far apart on different networks, changes wait until they reconnect. Bluetooth range, adapter support, sleep and battery settings can affect discovery. Automated checks used simulated Bluetooth links. Physical device testing is still needed.

[Pairing and Bluetooth setup](https://github.com/A-K-6/time-left/blob/v0.9.4/docs/nearby-devices.md#catch-up-over-bluetooth) · [Screen time and browser setup](https://github.com/A-K-6/time-left/blob/v0.9.4/docs/screen-time.md)

## Install or update

- **Android 13 or later** — Open [the universal APK](https://github.com/A-K-6/time-left/releases/download/v0.9.4/time-left-0.9.4.apk) and choose **Update**. The four smaller APKs are alternatives for specific processors. All five use version code 21 and the existing release certificate.
- **macOS 12 or later** — Quit Time Left. Choose the [Apple silicon](https://github.com/A-K-6/time-left/releases/download/v0.9.4/time-left-macos-arm64.pkg), [Intel](https://github.com/A-K-6/time-left/releases/download/v0.9.4/time-left-macos-x86_64.pkg) or [universal](https://github.com/A-K-6/time-left/releases/download/v0.9.4/time-left-macos.pkg) installer. The installers are unsigned and unnotarized. macOS may block them. [Mac upgrade guide](https://github.com/A-K-6/time-left/blob/v0.9.4/desktop/README.md#mac)
- **Linux** — Choose the Debian package or portable archive for x86-64 or ARM64. Optional Bluetooth sync requires BlueZ, Python 3 with PyGObject and a compatible Bluetooth Low Energy adapter.

[SHA-256 checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.4/SHA256SUMS.txt) · [Android privacy policy](https://github.com/A-K-6/time-left/blob/v0.9.4/app/src/main/res/raw/privacy_policy.txt)
