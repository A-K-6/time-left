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
- The download page passed 18 browser sizes with JavaScript and seven without it. Tests checked the interactive timer, screenshot controls, startup and Mac help links, and the 16 planned downloads.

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
