# Time Left 0.9.4 verification

Time Left 0.9.4 adds optional Bluetooth sync for devices that already trust each other. The tests below cover the release build and identify what still needs physical hardware.

## Nearby connections

The tests use disposable profiles and synthetic app data. They exercise the real sync protocol and simulate the Bluetooth radio with fragmented byte streams. They cannot establish radio range, sleep behavior or OS permission prompts on physical hardware.

- A phone introduced a Mac and tablet with no LAN. The phone went offline. The Mac and tablet exchanged independent timer edits directly. Disabling automatic links stopped their session.
- A device without approval was refused even while a LAN invitation was open. Old callbacks after a restart were rejected. Revoking a peer closed its connection and removed its cached report.
- Two clients merged offline changes over Bluetooth, switched to an authenticated private network, then resumed Bluetooth when that network disappeared.
- A timer edit reached the other client during a 400-app transfer. Clearing reports or withdrawing consent stopped partial transfers.
- In separate network namespaces, clients using Conscrypt and SunJSSE each initiated sync and exchanged multi-day reports of 512 apps per day. Only the simulated radio streams crossed between them.

## Release checks

[Source for v0.9.4](https://github.com/A-K-6/time-left/commit/ea2384c52dbde6647e6a34b003c25a4b43fe4ef7) passed 158 core tests and 99 desktop tests with no skips. Android debug and release lint each reported zero errors and 21 warnings. The Android instrumentation suite compiled. Eight workflow tests, eight Linux Bluetooth helper tests and nine browser extension tests passed.

| Platform | Checks |
| --- | --- |
| Android | All five APKs kept package ID `dev.calendarquiet` and the published 0.9.3 certificate. The version code rose from 20 to 21. Signatures verified for API 33 through 36. Each APK matched the unsigned payload and expected ABIs, passed 16 KiB alignment checks and declared Bluetooth hardware as optional. No location permission was added. |
| [Mac](https://github.com/A-K-6/time-left/actions/runs/50662190983) | All seven launch checks passed across Apple silicon and Intel. They covered a fresh installation, upgrades from 0.8.0, 0.9.0, 0.9.2 and 0.9.3, and replacing a universal install with each native build. The three installers carry version 0.9.4.13 and app build 13. The Bluetooth, calendar and panel helpers matched the intended processors. |
| [Linux](https://github.com/A-K-6/time-left/actions/runs/50662190459) | Both x86-64 and ARM64 built and launched the portable archive and Debian package. The Bluetooth helper exchanged 41,000 bytes in each direction with simulated packet limits of 23, 123 and 512 bytes. |

All seven desktop packages contained the same 293 core and desktop JAR entries as the locally tested build. Both x86-64 Linux packages also launched locally under a private display, recovered an expired focus session exactly once and retained history, presets, calendar choice and update preference.

### Upgrades and privacy

A temporary Robolectric harness passed 54 checks across Android 13, 15 and 16. The checks parsed both signed APK versions, reopened synthetic pairing and distraction data, exercised permission denial and simulated radio recovery, and tested daily summaries and changes in consent. A stale report was rejected after sharing was disabled and re-enabled. A new report then appeared and could be marked distracting. These simulations do not establish that the upgrade installs on a physical Android device.

Five isolated JVM clients paired using the published 0.9.3 libraries. Each kept its identity, manual approvals, local app and site totals and choice to keep sharing off after upgrading. Bluetooth stayed off. With Automatic links enabled, each device connected directly to all four others. They exchanged distinct daily summaries after mutual opt-in. The clients kept working while the phone was offline, caught it up on return and reconnected after a restart. Disabling Automatic links removed the introduced devices and their cached reports.

The LAN suite ran 12 restart cycles, waited for real invitation expiry and tested older clients, moving between networks, offline revocation and reconnection with discovery blocked. Chromium and Firefox used disposable profiles with a synthetic domain. The saved report contained only the domain. The distraction mark survived a restart and clearing removed the report.

### Downloads and updates

The [stable release](https://github.com/A-K-6/time-left/releases/tag/v0.9.4) has 16 files, including the [checksum list](https://github.com/A-K-6/time-left/releases/download/v0.9.4/SHA256SUMS.txt). GitHub reported matching names, sizes and SHA-256 digests for every file. An anonymous download of each file matched the staged release. The update readers from both the published 0.9.3 libraries and the 0.9.4 build fetched the live feed. Each offered 0.9.4 to Android, Mac and Linux clients on 0.9.3 and offered no repeat update on 0.9.4.

The download page passed checks for all 16 links and 15 viewport widths from 320 to 1920 pixels, with and without JavaScript. The browser timer and screenshot gallery also passed keyboard and image checks.

## Reproduce

See [build setup](README.md#build-and-test) and [release checks](docs/releasing.md). Use a private display and disposable profiles. Network probes expect Docker with the Temurin 17 JRE image cached. The Linux Bluetooth checks use PyGObject and a disposable D-Bus service.

```sh
scripts/check.py --all --offline
/usr/bin/python3 -IB scripts/test_bluetooth.py
scripts/check-bluetooth.sh
scripts/check-linked-devices.sh
TL_TEST_CYCLES=12 TL_TEST_EXPIRY=1 scripts/check-nearby.sh
node --test browser-extension/tests/*.mjs
```

## Physical device checks

1. Install 0.9.4 over 0.9.3 with existing pairings. Confirm device IDs, timer history, app and site summaries and sharing preferences survive. Bluetooth sync should start off.
2. Follow [Bluetooth setup](docs/nearby-devices.md#catch-up-over-bluetooth). Deny permission on one device and verify shared Wi-Fi still works. Grant permission and move the phone to mobile data while the Mac stays on Wi-Fi.
3. Look for **Bluetooth · Up to date** and test changes in both directions. Check that the Mac and tablet can continue after the phone leaves. Test screen time sharing off, then on at both ends.
4. Leave Bluetooth range, edit independently and return. Test sleep and wake, screen off, radio off and on, revocation and reconnection on a shared network. Verify no new pairing approval is needed for an existing trusted device.

Mac installers are unsigned and unnotarized. Installation tests on CI do not establish Gatekeeper behavior after a browser download.
