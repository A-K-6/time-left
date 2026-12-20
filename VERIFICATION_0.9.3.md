# Time Left 0.9.3 verification

Time Left syncs over direct local connections. It uses no external service to find peers or transport data. Devices on isolated networks catch up when they have a local connection again. A paired phone can carry timer changes between networks. Each device shares only its own screen time summaries, with consent at both ends.

## Direct connections

The following checks use synthetic data, disposable profiles and isolated Docker networks without published ports. The roles run the shared JVM code, so these checks do not establish physical-device behavior.

- A phone introduced a Mac and tablet while discovery was blocked. The two exchanged app and site summaries only with mutual consent and continued to sync with the phone offline. Turning sharing off removed the received copy. Turning it on again refreshed the copy without another edit.
- The tablet left the home network. The Mac changed the break duration while the tablet changed the focus duration and recorded more app time. Both showed pending changes. After the Mac joined the tablet at work, both received the edits. After a restart at home, they reconnected with discovery blocked and the phone offline. Revoking the tablet removed both addresses, and revocation survived restart and reconnection to the phone.
- When discovery was blocked and both addresses changed, using a fresh code restored a connection without replacing either identity or requiring a second approval. An incorrect identity failed. Revoking trust during a pending connection stopped the fallback dial.
- Five simulated clients started with 0.9.2 phone pairings, then upgraded. All retained the same IDs and approvals. After enabling automatic links, each client connected to four peers and could review five distinct daily reports with sharing enabled. Changes propagated with the phone offline. Restart retained the connections and reports. Disabling automatic links removed the introduced devices and cached reports.

## Release checks

The [stable 0.9.3 release](https://github.com/A-K-6/time-left/releases/tag/v0.9.3) was built from [a6d2289](https://github.com/A-K-6/time-left/commit/a6d22899a64d766b01532da54ff0c65e01c5577e). The 15 packages and the [checksum list](https://github.com/A-K-6/time-left/releases/download/v0.9.3/SHA256SUMS.txt) were downloaded anonymously. Every file matched the staged bytes and the digest published by GitHub. Both `sha256sum` and `shasum` verified the list.

| Platform | Checks that passed |
| --- | --- |
| Android | All five APKs kept the 0.9.2 release certificate and package ID `dev.calendarquiet`. Version code increased from 19 to 20. The SDK signing tool verified the signatures for API levels 33 through 36. Package contents matched the unsigned builds, with the expected ABIs and 16 KiB alignment. |
| [macOS](https://github.com/A-K-6/time-left/actions/runs/50652342381) | Six launch checks passed across Apple silicon and Intel. They covered fresh installation, upgrades from the desktop app in 0.8.0, 0.9.0 and 0.9.2, and replacing a universal install. The three installers carry version 0.9.3.12 and app build 12. The calendar and panel helpers matched their intended processors. |
| [Linux](https://github.com/A-K-6/time-left/actions/runs/50652341754) | The x86-64 and ARM64 jobs each built and launched the portable archive and Debian package. The Debian version is 0.9.3-1. All seven Linux and Mac packages contain the same core and desktop JAR entries as the locally tested build. |

Both x86-64 packages also ran locally on a private display. Each recovered an expired focus session exactly once and retained history, presets, calendar choice and update preference. Cross-build JAR files had different entry order, timestamps and file attributes. All 273 entries matched by name and content.

The release build passed 150 core and 97 desktop tests with no skips. Android debug and release lint each reported 21 warnings and zero errors. Six release workflow tests and nine browser extension tests also passed.

A temporary Robolectric test harness ran 42 checks across Android 13, 15 and 16. It exercised the Devices screen, Usage Access changes, local and shared reports, deletion and app navigation. It parsed the signed APK metadata, reopened synthetic pairing data and checked that a distraction mark and daily totals survived. The Android SDK signing tool checked certificates separately. These simulations do not install the upgrade on a device.

## Server removal and roaming

In an isolated environment, the previous release tried a saved test address. With the same settings, 0.9.3 made no connection to that address and discarded it when saving. The five APKs contain the new reconnection controls and no longer contain the previous connection protocol marker. The release includes no relay package.

The network checks passed eight restart cycles, five more with 60 ms delay and 2% packet loss, a mixed-version session with 0.9.2, invitation expiry, clock recovery and reconnection after switching networks. A phone carried timer edits between two isolated networks. It did not forward other devices’ screen time.

## Day review and updates

Chromium and Firefox checks used separate test profiles and a synthetic site. Only the domain appeared in the saved report. The checks covered distraction marking, reopening and clearing the data. The browser ZIPs matched the tested files. The GNOME ZIP matched the local build. The download page passed layout checks at 15 widths from 320 to 1920 pixels, with and without JavaScript. The update readers from both releases found 0.9.3 for Android, macOS and Linux and offered no repeat update on 0.9.3.

## Reproduce

See [build setup](README.md#build-and-test) and [release checks](docs/releasing.md). The connection probes use a local Docker image named `eclipse-temurin:17-jre`. Run with a private display and isolated test profiles.

```sh
scripts/check.py --all --offline
python3 -B scripts/test_workflow.py
node --test browser-extension/tests/*.mjs
scripts/check-linked-devices.sh
TL_TEST_CYCLES=8 TL_TEST_EXPIRY=1 scripts/check-nearby.sh
```

For mixed versions, set `TL1_PROBES` to an absolute path containing the previous version’s `core/build/nearby-probes`. For packet loss, set `TL_NETEM_IMAGE` to a local image containing `tc`. The impairment applies to a disposable scanner network namespace. The upgrade, browser and package checks use separate test profiles outside these commands.

## Limits

Android instrumentation compiles separately from device execution. Physical Android upgrades, mobile power restrictions, sleeping devices and real Wi-Fi transitions still need checks. Mac installers are unsigned and unnotarized. See [pairing and recovery](docs/nearby-devices.md) and [screen time](docs/screen-time.md) for user setup.
