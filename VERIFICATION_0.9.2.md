# Time Left 0.9.2 verification

The [stable release](https://github.com/A-K-6/time-left/releases/tag/v0.9.2) was built from [0f0764f](https://github.com/A-K-6/time-left/commit/0f0764f045e3b0df8e00167d3ae838e21ffb22bd) on 20 December 2026. All testing used disposable profiles or synthetic data. See the [day review](docs/screen-time.md) and [connection guide](docs/nearby-devices.md) for setup.

## Builds and upgrades

| Platform | Checks that passed | Remaining device checks |
| --- | --- | --- |
| Android 13+ | The five APKs have the same `dev.calendarquiet` ID and release certificate as the public 0.9.1 APK. Version code increased from 18 to 19. Verified API 33 minimum, target 36, 16 KiB alignment and every original unsigned payload entry. Built the unsigned AAB, compiled instrumentation and ran debug and release lint with 0 errors and 21 warnings. | Installation over a signed 0.9.1 profile, real Usage Access history, background scheduling, manufacturer power limits and Firefox Android. |
| [Linux](https://github.com/A-K-6/time-left/actions/runs/50648328836) | Both DEB and portable packages launched on x86-64 and ARM64. Verified both architecture labels and the bundled runtime. Desktop and core JAR entries matched the locally tested build. | Personal window managers, suspend and resume, other GNOME Shell versions and long-running power use. |
| [macOS](https://github.com/A-K-6/time-left/actions/runs/50648328692) | Built 0.9.2.11 from source. Fresh install, upgrades from 0.9.0 and the desktop app in 0.8.0, and universal-to-native installations passed across Apple silicon and Intel. Checked window launch, profile lock and helper output. | Gatekeeper on a downloaded PKG, foreground accuracy during personal use and lock or sleep transitions. Installers are unsigned and unnotarized. |

All 16 downloads and the [checksum file](https://github.com/A-K-6/time-left/releases/download/v0.9.2/SHA256SUMS.txt) were retrieved anonymously. Published bytes and GitHub asset digests matched the staged files. Both `sha256sum` and `shasum -a 256` verified the complete manifest.

The default Android release APK carries all four processors. Each alternative retains just its own native libraries. The release signer SHA-256 is `f9ad31170beb5e197415c471917c82f94d7efdf4f7bff0db9267e6ce6dbb99c6`.

The three Mac installers carry the expected Intel, Apple silicon or universal foreground helper. Each installer’s core and desktop JARs had the same 276 entries as the locally tested build, with identical contents. Both 0.9.1 and 0.9.2 release readers fetched the production GitHub feed. All three platforms offered 0.9.2 to 0.9.1 users and suppressed it on 0.9.2.

The download page has 17 release links, including the checksum file. Tests exercised the page at 15 widths from 320 to 1920 pixels with JavaScript enabled and disabled, plus keyboard controls and the day review preview.

## Day review and browser integration

- 150 core and 97 desktop tests passed with no skips, including desktop gestures on a private display. A separate disposable Robolectric harness passed 39 usage and UI checks across APIs 33, 35 and 36. It exercised permission changes, preview, recording, marks, shared reports, deletion, automatic linking and relay settings.
- Nine browser tests passed. A temporary Firefox 161 test installation with seeded extension settings delivered consecutive synthetic visits to the Kotlin store. Chromium 143 exercised the extension UI with a simulated active idle signal in headless mode. The report contained the test domain and duration. Reopening kept the mark and deleting removed the totals.
- The x86-64 portable app and extracted DEB kept the same totals across launches. A private X11 display with a controlled active window and simulated lock service verified that reporting stopped during lock. The package checks also preserved earlier focus history, presets, calendar visibility and update preference. Separate panel and XEmbed checks verified live timer controls, relaunch and recovery after the tray host closed.
- A separate headless GNOME Shell 50.1 Wayland session loaded the released extension ZIP. The collector identified the focused Calculator app, then lost access when the extension was disabled. The session used a test helper to dismiss the overview.

## Connections

- Three JVM clients paired over a private Docker bridge with multicast blocked. The phone introduced the other two. They exchanged separate summaries only with mutual consent and continued syncing with the phone offline. Switching one client to another isolated network exercised the included relay. A change made during a relay outage arrived on recovery and direct local sync resumed on return. Revocation held after restart and reconnection to the introducing phone.
- A separate five-client exercise started with four phone pairings. Each device established four connections, retained five distinct summaries, synchronized an edit while the phone was offline and recovered after restart. Disabling automatic links removed the introduced devices and their cached reports. Repeating from 0.9.1 profiles preserved all original identities and approvals.
- Mixed-version connections, eight restart cycles, five cycles with 60 ms delay and 2% packet loss, expired invitations, offline changes and roaming between private networks passed. Seven Python relay tests passed. Actual phone radio changes, home routers, a public relay and sleep behavior across physical devices remain unverified.

## Reproduce

Use the [build prerequisites](README.md#build-and-test), Xvfb, Node.js 22, Python 3.10+ and Docker with the `eclipse-temurin:17-jre` and `python:3.12-alpine` images available locally.

```sh
scripts/check.py --all --offline
python3 -B scripts/test_workflow.py
node --test browser-extension/tests/*.mjs
python3 -B -m unittest discover -s relay
scripts/check-linked-devices.sh
TL_TEST_CYCLES=8 TL_TEST_EXPIRY=1 scripts/check-nearby.sh
```

For mixed versions, set `TL1_PROBES` to an absolute path containing `core/build/nearby-probes` from the 0.9.1 build. For packet loss, set `TL_NETEM_IMAGE` to a local image containing `tc`. The impairment applies to a disposable scanner network namespace. The Android instrumentation, manual platform checks and separate acceptance harnesses are outside the commands above. See the [release procedure](docs/releasing.md) for signing and verification.
