# Time Left 0.9.6 verification

This release adds an optional local startup choice to [0.9.5](VERIFICATION_0.9.5.md). Android uses code 23. The Mac app uses build 15 and the installer version is 0.9.6.15. Debian packages use 0.9.6-1.

## Startup and privacy

| Check | Evidence |
| --- | --- |
| First install and upgrade | A missing choice stays off. Turning it on leaves sync, manual and automatic pairings, Bluetooth, recording and sharing unchanged. |
| Existing device identity | Missing, unreadable, self-only and conflicting revoked records failed the background check. An approved link with its direct sponsor passed. The check never generated a key. |
| Android phone and tablet | The real receiver, service and Activity ran in disposable Robolectric profiles. Simulated Android 13 through 16 covered post-unlock boot and app updates, disabled notifications, blocked channels, battery restrictions, no Bluetooth access, a missing radio, duplicate requests and stale intent redelivery. A restricted settings link kept the dialog usable. |
| Live Android network | A simulated Android service used an isolated LAN to exchange timer edits with a peer running the 0.9.5 libraries. It displayed the normal foreground notification without launching an Activity. A pause, offline edits and a subsequent resume survived restarts. Opt-out prevented another automatic connection. |
| Linux startup | GIO launched a packaged x86-64 app from its XDG entry under private Xvfb. OS disable and re-enable, moving the installation to a path containing Unicode and shell metacharacters, explicit repair, stale launches and opt-out passed. |
| Desktop session | A duplicate login remained hidden. A normal app launch opened the existing window and recovered if the previous instance quit during activation. An unusable activation socket prevented sync from starting and left the profile available for a manual launch. A long profile path, an unavailable panel and the panel set to Off were exercised separately. |
| Live desktop network | A previously paired 0.9.5 JVM peer sent a timer and a pause to the upgraded Linux package. The package remained hidden through two starts, received an offline edit and returned a resumed timer. Tests ran with Bluetooth selected and unselected, without a radio. |

In Android simulation, the test checked the declared manifest filters and dispatched the actions to a registered instance of the production receiver. Robolectric supplied the service lifecycle. Across 26 scenarios and 48 JUnit invocations, an isolated network carried real sync traffic. The cold-start cases transferred the app’s preferences and private files between three separate Android JVMs. Re-enabling reconnected the original pair. App totals transferred only with permission on both sides, and distraction marks stayed local. There was no physical Android reboot.

The [Android](site/screenshots/0.9.6/android-startup.png) and [desktop](site/screenshots/0.9.6/startup.png) views show synthetic pairings over isolated networks. There was no personal profile or invitation on screen. Android checks included 320 dp with 170% text and a landscape tablet. The desktop keyboard checks covered 100%, 125%, 150% and 200% UI scale.

## Local checks

- The local suites passed 159 core, 122 desktop and eight workflow tests with zero skips. Debug and instrumentation APKs compiled. The separate opt-in Android suite passed 14 tests.
- A narrow Mac render caught a missing finish time when a timer crossed midnight. The dial now shortens the date when needed and keeps a full accessible label. In both themes at five display scales from 100% to 200%, the desktop checks covered a planned rest, an overnight start, resizing and tabbing down to the agenda. The entire calendar button focus outline stayed visible at 200%.
- A keyboard regression test caught a scroll jump when switching startup on. After the fix the control stayed at the same height and retained focus at four scales and three window sizes. On a 320 dp phone with enlarged text, enabling startup scrolled its requirements into view.
- Additional JVM tests covered 20 service and receiver cases across four Android API levels and six native-graphics startup cases. The timer, dialogs, calendar, reports, widgets and pairing controls passed the 72 existing display and interaction cases.
- Five isolated clients upgraded from the 0.9.5 libraries with the same keys, approvals and local records. The network checks exercised 12 restart cycles, expiry, an older peer, network changes, automatic introductions, offline revocation and reconnection with discovery blocked.
- The Bluetooth transport fixture exercised loss and return of LAN, restarts, disabled access and removal. Conscrypt and SunJSSE exchanged changes and large reports over fragmented test streams in both directions. These tests use simulated radio links.
- A disposable Evolution Data Server calendar, both Linux panel protocols, a private GNOME Shell session and the browser companions were exercised. Site collection kept the fixture hostname, skipped private browsing and preserved its distraction mark.
- An immediate menu query failed in 39 of 45 isolated Linux panel starts before registration was deferred to the main loop. All 600 repeats passed after the fix. Fifteen desktop launches also confirmed that the private activation socket was available as soon as the panel registered.
- The download page passed 18 browser sizes with JavaScript and seven without it. Tests checked the interactive timer, screenshot controls, startup and Mac help links, and the 16 download targets and the file sizes displayed on the main buttons.

## Release checks

[Source 6f83715](https://github.com/A-K-6/time-left/commit/6f837154462c2e072164a996fea39f885ccff2fc) passed a clean release build with both Android lints reporting zero errors and 21 existing warnings. The four ABI-specific APK payloads matched the default build. The Android app bundle, instrumentation and debug APKs also built.

A second set of Compose checks captured the timer just before midnight with appointments on the next day. The phone and tablet showed the full finish date and time. The primary action stayed visible on a 320 dp phone with enlarged text. The 14 opt-in Android tests, nine browser tests, Linux panels, calendar, GNOME extension and direct transport checks passed again on this revision.

### Linux

[Native x86-64 and ARM64 checks](https://github.com/A-K-6/time-left/actions/runs/50697232547) passed. Every entry in the tested core and desktop JARs matched in the portable and Debian packages on both architectures.

In five fresh Openbox sessions on private Xvfb displays, Ubuntu launched the packaged x86-64 app only when startup was allowed. Tests covered first use, opt-in, desktop disable and re-enable, and opt-out. The systemd XDG generator created a startup unit only in the two allowed cases. A manual launch reopened the original process. The device identity stayed the same throughout. The test used the generator without starting a systemd user session.

Fourteen negative cases including missing approval, invalid data and blocked registration left the window closed, the sync listener stopped and the saved files unchanged. Five simultaneous quiet starts and five manual launches kept one running session. The 0.9.5 and 0.9.6 launchers could each open the other version’s hidden window, including on an XEmbed tray.

In a separate offline Ubuntu 26.04 installation, dpkg installed 0.9.5, upgraded to 0.9.6 and removed the package. Both versions opened the same test profile. The expired timer completed once. Presets, history, calendar choice and update preference survived. Removal retired the launcher and left the profile intact.

### Both devices on 0.9.6

The final Linux x86-64 archive and the Android app classes from the same commit exchanged changes on a private LAN. Each run started with an existing pair made using 0.9.5. The 32 cases covered every combination of Android API 33 through 36, Bluetooth selected or unselected, and sharing permitted on neither side, just the phone, just the desktop or both.

Across 96 fresh Android JVMs and 96 quiet Linux starts, the phone sent a 31-minute timer and a pause. Both apps restarted after an offline preset edit. Opening the desktop normally reopened the original session. Clicking Resume there resumed the original timer on the phone. The desktop received a second offline edit after another restart. Both devices retained their identities, trusted peer and local records through opt-out. Re-enabling restored the connection. Only bilateral approval transferred reports. The test checked the durable timer change and then the peer’s confirmation separately.

The Linux app ran on Xvfb. Android boot, app updates, permissions and service dispatch were simulated with Robolectric. The Bluetooth setting was retained with the radio unavailable. All transfers in these 32 cases used the local network.

### Android packages

All five signed APKs matched the 0.9.5 production certificate, package ID and permission set. They passed signature verification for API 33 through 36 and 16 KiB alignment. Each signed payload matched its corresponding unsigned build. The five widget and notification layouts and four additional XML resources matched 0.9.5 byte for byte. The receiver is private to the app and listens for boot completion and app replacement.

The 54 Android JVM checks passed with zero skips, including signed archive metadata, retained preferences and daily totals, permissions, navigation, pairing and sharing. The Devices dialog tests were recompiled from source after their older compiled fixture referenced the previous method signature. An Android installation and reboot on physical hardware remain unverified.

### Mac

[All nine native launch checks](https://github.com/A-K-6/time-left/actions/runs/50697364121) passed. They included a fresh install, upgrades from 0.8.0, 0.9.0, 0.9.2, 0.9.3, 0.9.4 and 0.9.5, and universal-to-native upgrades on Apple silicon and Intel. Both architectures ran the installed app through a temporary launchd job in a disposable runner. It stayed inactive without a main window, started the menu bar session and sync listener, suppressed a duplicate login and reopened normally. Interrupted activation, a stale launch and opt-out were checked separately.

The installed apps rendered the timer at regular and narrow widths and the first-run Devices dialog in both themes. All 12 captures were checked. The narrow overnight views showed the finish time in full. Every installer contained the expected launcher and helper architectures. The panel, Bluetooth and calendar helpers passed ad hoc signature checks. The installers are unsigned and unnotarized.

Across all seven desktop packages, the 201 desktop and 112 core JAR entries matched the tested build. All three companion ZIPs matched the tested archives.

## Published files

[0.9.6](https://github.com/A-K-6/time-left/releases/tag/v0.9.6) is a stable GitHub release. The notes, asset names, sizes and SHA-256 digests matched staging. All 16 download targets on the prepared page matched the public URLs. Anonymous downloads of all 15 packages and the [checksum list](https://github.com/A-K-6/time-left/releases/download/v0.9.6/SHA256SUMS.txt) matched the staged files. All 315 entries in the [public source archive](https://github.com/A-K-6/time-left/archive/refs/tags/v0.9.6.tar.gz) matched the reviewed Git archive, including executable modes.

The update readers from 0.9.4, 0.9.5 and 0.9.6 found 0.9.6 for older clients on Android, Mac and Linux. They suppressed the offer for clients already running 0.9.6. The 0.9.4 and 0.9.5 tags, source and all 32 earlier asset IDs and digests remained intact. The website files were tested locally. GitHub Pages was not deployed.

## Platform rules

Android delivers [normal boot completion after unlock](https://developer.android.com/privacy-and-security/direct-boot). Time Left uses the [boot and app replacement exemptions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start) and the existing [connected-device service](https://developer.android.com/develop/background-work/services/fgs/service-types#connected-device). Automatic start requires visible notifications as a product choice. [Android notification permission](https://developer.android.com/develop/ui/views/notifications/notification-permission) and [background restrictions](https://developer.android.com/topic/performance/background-optimization) can affect what the user sees.

The Mac launcher is a per-user [LaunchAgent](https://developer.apple.com/library/archive/documentation/MacOSX/Conceptual/BPSystemStartup/Chapters/CreatingLaunchdJobs.html). It checks [system approval](https://developer.apple.com/documentation/servicemanagement/updating-helper-executables-from-earlier-versions-of-macos) on macOS 13 and later. [Apple’s local network guidance](https://developer.apple.com/documentation/technotes/tn3179-understanding-local-network-privacy) explains why an unsigned upgrade can ask again. Linux uses [XDG autostart](https://specifications.freedesktop.org/autostart/latest/).

## Reproduce

See [build setup](README.md#build-and-test) and the [release guide](docs/releasing.md). Use disposable profiles and isolated test networks. Android graphics tests need the Robolectric framework images. Network probes expect Docker and the Temurin 17 JRE image.

```sh
scripts/check.py --all --offline
./gradlew -PtimeLeftUiTests=true :app:testDebugUnitTest
./gradlew :desktop:installDist :app:assembleDebug :app:assembleDebugAndroidTest
/usr/bin/python3 -IB scripts/test_bluetooth.py
scripts/check-bluetooth.sh
scripts/check-linked-devices.sh
TL_TEST_CYCLES=12 TL_TEST_EXPIRY=1 scripts/check-nearby.sh
node --test browser-extension/tests/*.mjs
xvfb-run -a scripts/check-panel.sh
xvfb-run -a scripts/check-panel-xembed.sh
scripts/check-eds.sh
```

[The packaged startup test](scripts/check-desktop-startup.py) accepts the extracted Linux app directory or the installed Mac app. Use a disposable desktop with JDK 17. Linux needs a private X display, xdotool and desktop-file-utils. Mac needs the Xcode command line tools. The [Linux](.github/workflows/check-linux-release.yml) and [Mac](.github/workflows/check-macos-release.yml) workflows include the commands.

## Physical device checks

1. Install over 0.9.5 on a phone and tablet. Check saved timers, reminders, widgets, local usage, trust and sharing choices. Reboot with startup off, then on. Confirm the first unlock starts just the notification and paired connection. Test force-stop, denied notifications, a restricted battery profile and re-enabling.
2. On a Mac and Linux computer, enable startup and sign out and back in. Check that the menu bar or panel respects its saved setting. Launch the app normally and verify there is one session. Move the app, repair startup and try a fresh login after opt-out.
3. Pair actual devices on Wi-Fi. Test sleep and wake, Bluetooth permission changes, radio loss, switching networks and an offline pause. Check notifications, sound, Mac quarantine and calendar access on the target hardware.
