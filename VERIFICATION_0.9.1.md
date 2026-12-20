# Time Left 0.9.1 verification

**20 December 2026.** The [0.9.1 release](RELEASE_0.9.1_NOTES.md) builds on [0.9.0](https://github.com/A-K-6/time-left/releases/tag/v0.9.0) at `599983b70254`. See the [build plan](PLAN_0.9.1.md) for the implementation and platform choices.

## Package checks

| Platform | Verified here | Still needs a device |
| --- | --- | --- |
| Android | Optimized, signed `dev.calendarquiet` APK, version 0.9.1, code 18. Minimum API 33 and target 36. APK Signature Scheme v3, matching 0.9.0 signer and 16 KiB alignment verified. Debug APK, test APK and release bundle also built. | An actual installation over code 17, phone sleep, exact alarms, lock screen, pinning and resize on real launchers, live system UI and Xiaomi HyperIsland. |
| Ubuntu / Linux | Launched both formats on x86-64 and ARM64 under Xvfb with their own Java runtimes. Matched their JARs to the tested distribution. Verified live indicator actions in an isolated GNOME Shell 50.1 session on Ubuntu 26.04.1 LTS. | The target user’s desktop, scaling, extensions, sleep and calendar accounts. |
| macOS | Native macOS build of installer 0.9.1.10. Installed and opened a full window on Apple silicon and Intel. Checked the menu helper, both runtime architectures and two upgrade paths. | Manual menu interactions, Dock reopen, sleep, real calendar permissions, notifications and Gatekeeper behavior on a personal Mac. |

The Android signer’s SHA-256 digest is `f9ad31170beb5e197415c471917c82f94d7efdf4f7bff0db9267e6ce6dbb99c6`. The only new requested permission is `POST_PROMOTED_NOTIFICATIONS`. The signed APK is the local installation artifact. The release bundle is unsigned.

The [native Mac workflow](https://github.com/A-K-6/time-left/actions/runs/50637011982) built the application from the 0.9.1 code revision with Xcode tools. The same installer passed a clean Apple silicon install, an upgrade over 0.9.0 on Apple silicon and an upgrade over the desktop app from the combined 0.8.0 release on Intel. The two upgrades recovered one overdue focus and retained history, presets, calendar visibility and the update preference. Each machine verified the installed window and profile lock. The menu bar helper accepted a timer update and exited when its input closed. Both native helpers have ad hoc signatures. The installer has no Developer ID signature or notarization.

## Additional processor builds

The [app tag](https://github.com/A-K-6/time-left/tree/v0.9.1) stays at `2e3a4b0`. The [packaging revision](https://github.com/A-K-6/time-left/tree/85c4a80fcb51251d94ad3fe73349f4364b1f398e) adds eight downloads. No changes to application code or data formats were required.

- The four signed Android APKs have the original package name, version code and certificate. The manifest, DEX files, resources and other shared entries match the universal APK byte for byte. Each has one matching native library. Signature and 16 KiB alignment checks passed. These checks do not establish device installation or launcher behavior.
- The [Mac workflow](https://github.com/A-K-6/time-left/actions/runs/50640071626) verified the published universal PKG checksum before extracting it. Each smaller PKG contains one runtime and matching signed slices of the calendar and menu bar helpers. Apple silicon and Intel runners each rejected the opposite installer, upgraded from the universal 0.9.1 build, opened the window and recovered the test profile. The package ID and build remain unchanged.
- The [Linux workflow](https://github.com/A-K-6/time-left/actions/runs/50640310952) built and launched the DEB and archive on native Ubuntu 24.04 ARM64 and x86-64 runners. Each recovered the expired focus exactly once and retained the test preferences. The 130 files shared by the ARM64 packages are byte-identical. All 26 ELF files in each are AArch64. The app classes and resources in all 19 desktop JARs match the published app.
- The four original packages retain their filenames and checksums. The expanded release feed still offers 0.9.1 to 0.9.0 on all three platforms and suppresses the update on 0.9.1.

## Test results

| Suite | Passed | Coverage |
| --- | ---: | --- |
| Shared Kotlin | 132 | Session planning, one-time rest, pause and extension, completion credit, local persistence, sync, quarter-hour selection and time changes |
| Desktop | 92 | Timer, full screen, mini mode, native panel commands, storage, calendar editing and navigation, including ten gesture tests on a dedicated display |
| Android JVM | 41 | Real Compose and RemoteViews code under Robolectric, API 33–37. Includes navigation, interrupted edits, large text, calendar handoff, widgets, notification actions and promotion eligibility |
| Android lint | Debug and release | Zero errors and 21 warnings in each variant. Eighteen KTX suggestions, two preference write suggestions and one action check on the non-exported automation receiver |

All 224 shared and desktop test cases ran with no failures, errors or skips. The additional Android suite ran 40 cases on API 33–36 and one dedicated API 37 case. Layout combinations below are part of those tests. The Android instrumentation APK compiled. A device session was unavailable, so no emulator or hardware run is included in these counts.

A clean source build completed all 147 requested Gradle tasks. Shared and desktop JAR members, Android code and resources matched the working build. Archive timestamps and Android version-control metadata can differ. The Android JVM suite used an additional local test harness with Robolectric. The counts above distinguish these checks from tests provided in the source tree.

## Workflows exercised

- **Focus and interruptions.** A 45-minute window offers continuous focus or a plan of 25 minutes, a 15-minute rest and five minutes spare. Pause and extension update the fit. When the event moves, the deadline stays fixed. Completion keeps one credit. Done dismisses the suggestion. Starting a rest requires an action. A one-time rest stays local and leaves the normal break cycle intact.
- **Calendar.** Tested Android reading a synthetic provider, inserting from an empty quarter hour, editing the selected occurrence, returning to now and keeping scroll position across tabs. The app handed the editor times and event ID to Android. On desktop, tested editing directly from Today, moving both event endpoints, drag, copy, resize, undo, overlaps, all-day dates, repeated hours and the position of the first visible hour label. A private Evolution Data Server session verified local reads, recurrence, time zones, cancellations, availability, color and visibility. Account writes and invitations were excluded.
- **Android controls.** Applied and reapplied 280 widget layouts across eight sizes, seven states and five system or text configurations. Measured 72 notification views, including public versions. Verified the old paused-timer format, saved durations and calendar selection, stale taps, keeping finish alerts with ongoing controls off, and returning from a widget without losing a typed duration. Android 16 and 17 framework checks accepted the running notification shape. Paused and mirrored timers did not request promotion. Eligibility does not establish that a phone will display a Live Update.
- **Ubuntu panel.** The real Ubuntu AppIndicators extension ran on a private D-Bus session, headless GNOME Shell and virtual display. The portable package started a 25 + 15 plan from the menu. The top-panel clock ticked, froze on pause, advanced one minute and resumed. The menu opened mini mode and turned the indicator off. The extracted Debian package completed a focus once, displayed Done and started the planned 15-minute rest on selection. A separate disposable host and XEmbed checks verified close, relaunch, stale socket cleanup and recovery to a private 405 × 116 mini timer when the host was removed.
- **Linux upgrades.** Verified all 0.9.0 input hashes. Ran both real package formats from the previous release, then 0.9.1 twice using the same disposable profile. Six cases covered completed, paused and running timers in each format. Presets, calendar selection, history, sound and update preference survived. Paused sessions stayed paused beyond the original deadline. A running timer finished once. An older overdue focus also reconciled once per test profile. In both packages a keyboard-only check navigated away from today and back, created an event, moved both ends by 15 minutes, undid the move and confirmed one saved event after relaunch. The mini timer shortcut opened and expanded the same timer.
- **Nearby devices.** Used real production transport with isolated JVM clients on two internal Docker networks. Verified five recovery cycles, direct-address fallback, offline edits, disconnect and reconnect, clock recovery, revocation, expired invitations, five-role roaming and both directions with 0.9.0. All 73 shared class files in the prior probe matched the prior portable package. The simulated roles share a host. Physical handoff and power management remain field checks.
- **Visual review.** An offline example exercised focus, rest, switching, pause, extension, completion, event creation, movement and returning to now at 320, 390, 840 and 1080 pixels. The release website ran at seven widths from 320 to 1440 pixels. The timer, pause, reset, manual rest, six screenshot views and download links worked. All five downloads and screenshots were also available with JavaScript disabled. The documented light and dark palettes matched the theme values. Thirty text and background combinations measured at least 5.02 to 1 in the palette check. This does not cover every rendered state. Desktop and GNOME captures used disposable profiles. Android captures used native graphics on the JVM with synthetic data.

## Desktop timing

The [desktop probe](scripts/DesktopProbe.java) ran ten fresh Java processes per version under Xvfb with a private profile per process. Reported values are medians in milliseconds. Startup begins inside the JVM and ends at the painted timer. It excludes JVM startup and package extraction.

| Operation | Samples per version | 0.9.0 | 0.9.1 |
| --- | ---: | ---: | ---: |
| First timer | 10 | 309.88 | 332.77 |
| Show again | 40 | 0.48 | 0.49 |
| Start, pause, resume or reset | 200 | 5.73 | 6.54 |
| First calendar open | 10 | 46.74 | 51.63 |
| Calendar reopen | 30 | 15.68 | 16.71 |

First paint took about 23 ms longer in this run. The 95th percentile for timer actions was 16.87 ms and 13.11 ms respectively. A single 15-second idle observation per version recorded 40 and 30 ms of process CPU time and 22.5 and 31.0 MB of used JVM heap. No garbage collection was forced. A single heap observation cannot establish retained memory or battery impact.

## Reproduce

Use the [build commands](PLAN_0.9.1.md#build-from-the-repository-root) with JDK 17. Run desktop input tests only on a dedicated display. The commands below cover the repository checks. Extra local checks included the Android JVM harness, Ubuntu Shell interactions, keyboard-only package upgrades, theme contrast and website behavior.

```sh
desktop/package.sh linux
dbus-run-session -- xvfb-run -a -s '-screen 0 1600x1000x24' \
  scripts/check-linux-packages.sh artifacts/desktop
xvfb-run -a -s '-screen 0 1600x1000x24' scripts/check-panel.sh
xvfb-run -a -s '-screen 0 1600x1000x24' scripts/check-panel-xembed.sh
scripts/check-eds.sh
TL_TEST_CYCLES=5 TL_TEST_EXPIRY=1 scripts/check-nearby.sh
dbus-run-session -- xvfb-run -a -s '-screen 0 1600x1000x24' \
  scripts/benchmark-desktop.sh desktop/build/install/time-left/lib 10
```

The panel tests use Python GI, Dbusmenu and Python Xlib. The calendar source test needs Evolution Data Server and its ECal introspection bindings. The network test needs Docker with a cached `eclipse-temurin:17-jre` image. To include mixed-version tests, supply `TL1_PROBES` with the absolute path to the previous tag’s `core/build/nearby-probes` after building `:core:nearbyProbes` there.
