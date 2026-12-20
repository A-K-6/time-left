# Time Left 0.9.0 verification

**Release decision · December 20, 2026.** The owner reported successful timer sync and calendar editing and approved release on Android, macOS and Linux. See the [field checks](#field-checks) for network, device and provider scenarios that remain unverified.

## Stable packages

The [stable release](https://github.com/A-K-6/time-left/releases/tag/v0.9.0) lists the exact source commit, Mac build, upgrade results and checksums. Application logic is unchanged from the [candidate](https://github.com/A-K-6/time-left/releases/tag/v0.9.0-rc.1) at 221df1f, which includes the calendar editor at b211f26 and Mac preview 33ed19c.

| Platform | Stable build | Upgrade check |
| --- | --- | --- |
| Android | `dev.calendarquiet` 0.9.0, code 17 | Match the production certificate and update over codes 15 and 16. |
| Mac | `dev.calendarquiet.desktop` 0.9.0, build 9, installer 0.9.0.9 | Fresh Apple silicon install, Intel upgrade from 0.4.0 and Apple silicon upgrade from build 8. The PKG is unsigned and unnotarized. |
| Linux | 0.9.0 portable and Debian 0.9.0-1 | Open existing profiles with both packages and verify revision ordering. |

## Candidate test results

These are the original candidate measurements. See the stable release for checks repeated on the distribution builds.

| Scope | Passed | Failed / errors / skipped | Coverage |
| --- | ---: | --- | --- |
| Shared JVM core | 124 | 0 / 0 / 0 | 17 suites, including 18 replica simulations, 8 replica and 12 nearby tests |
| Desktop JVM on a dedicated Linux display | 78 | 0 / 0 / 0 | 12 suites, including 9 real calendar gesture tests and a Robot keyboard journey |
| Android 15 tablet instrumentation | 28 | 0 / 0 / 0 | Real Android notifications, PendingIntent and RemoteViews, optional usage access enabled on a test profile |
| Android debug and release lint | Both builds | 0 errors | 31 warnings per variant. Same count as debug baseline |
| Network, EDS, packaging and manual checks | See below | Separate checks | Excluded from the JVM and Android counts |

The unmodified preview passed 90 core and 57 desktop cases. Android’s clean baseline stopped after 17 checks because the provider test lacked calendar access. Supplying the test permission yielded 21 passing checks. The final instrumentation run also executed the optional usage check. Lint still reports 17 KTX suggestions, four hardcoded labels, three small text sizes, two preference write suggestions, two unused resources, two button styles and one broadcast action warning. The automation receiver is non-exported and reconciles the current rules.

### Reproduce

Use JDK 17, Android SDK 36 with Build Tools 35.0.0, Docker with a cached `eclipse-temurin:17-jre` image and a separate Xvfb display. The installation tests need Linux x86-64, dpkg, xwininfo and the desktop packaging dependencies. The EDS test needs Evolution Data Server, D-Bus and Python GI for ECal. Use a disposable Android 15 AVD for the smoke runner. It installs test APKs, changes permissions and exercises app data. For all 28 assertions, enable Usage Access on that test profile. Check the printed count.

```sh
./gradlew :app:clean :desktop:clean :core:clean
TIME_LEFT_GESTURE_TESTS=1 xvfb-run -a -s '-screen 0 1600x1000x24' \
  ./gradlew --rerun-tasks :core:test :desktop:test :desktop:installDist :core:nearbyProbes
./gradlew :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest \
  :app:lintDebug :app:lintRelease :app:bundleRelease
scripts/emulator-smoke.sh "$EMULATOR_SERIAL"
scripts/check-eds.sh
TL_TEST_CYCLES=20 TL_TEST_EXPIRY=1 scripts/check-nearby.sh
TIME_LEFT_OUTPUT="$PWD/artifacts/linux" desktop/package.sh linux
xvfb-run -a -s '-screen 0 1600x1000x24' scripts/check-linux-packages.sh "$PWD/artifacts/linux"
```

Check each module's XML under `build/test-results/test` for failures, errors **and skips**. Set `TIME_LEFT_GESTURE_EVIDENCE` to an empty directory for drag screenshots. For the extended network run, set `TL1_PROBES` to the unmodified `core/build/nearby-probes` from 33ed19c and `TL_NETEM_IMAGE` to a local image containing `tc` with netem support. Without them the mixed-version and loss cases are omitted. Only the traffic shaper receives NET_ADMIN inside the disposable scanner's network namespace. The [performance report](PERFORMANCE_0.9.0.md) gives sample sizes and timings.

## Failure and handoff evidence

| Scenario | What passed | Evidence boundary |
| --- | --- | --- |
| Five roles and two LANs | Mac started, tablet paused, phone changed bridges, office Linux resumed and changed the break. The returning phone carried both changes to the other three roles. The originating private title stayed local. | Five JVM processes using production transport on internal Docker networks |
| Interrupted or wrong pairing | Wrong pin, stale invitation and a real two-minute expiry produced no new approval. Restarting the inviter before approval cleared the request. Retrying with a new code and explicit approval worked. | QR encode/decode from pixels, isolated TLS connections and an interrupted-pairing process check |
| Discovery and recovery | Direct QR worked with multicast blocked on both ends and when only the second interface reached the scanner. Disconnect, offline edits, 20 restart cycles, five delayed and lossy cycles, offline revoke and both old/new invitation directions passed. | Cached endpoint reachable. A long radio outage or both addresses changing can take longer or need a new code. |
| Disable | Test clients released discovery and listening ports. After both disabled, their individual network namespaces reported zero outgoing UDP datagrams or TCP segments for 13 seconds. | Short observation after connections closed |
| Conflicts and skew | Independent settings merged, competing starts converged, stale resume lost to stop, and delayed completion replay did not inflate progress. A rejected future clock displayed a warning and retried after catch-up. Slow clocks, DST, rollback, private completions and the receipt boundary are covered. | JVM and Docker. [The bounded contract](SYNC_ARCHITECTURE.md) covers 30 days or 1,000 shared focus receipts. |
| Android handoff | Compared IDs, paired, paused, extended offline and relaunched. Pending state survived process death. Both emulators credited each of two shared focuses once. Revocation while offline held after reconnect. | Two Android 15 emulators. Code entry used the UI. No physical camera test. |
| Linux and Android | Linux started a focus. Tablet paused, Linux extended, tablet resumed. The Linux display process stopped before the deadline. The tablet finished offline. Reopening Linux with its existing files and restoring the original port reconnected without pairing. Both histories held three total credits, including two earlier ones. | Running Linux app under Xvfb and Android emulator, using a local network relay with end-to-end TLS. Different local dates yielded different daily counts. |
| Storage and suspension | Slow and rejected writes, malformed flags and history, missing identity and an actual child process halt before rename kept previously committed data intact. Three process STOP/CONT cycles across a packaged Linux deadline produced one credit, still one after restart. | Process interruption. Whole-system suspend, power loss and OEM task killing remain open. |
| Calendar providers | Private GNOME EDS read recurrence, cancellation, colors, availability, all-day dates and visibility. Rapid hiding persisted. Slow, stale and failed responses, revoked access, guest review, Google revisions and save recovery were exercised. An unavailable Android cursor showed an error. | Real local EDS and Android provider. Mac editing and Google HTTP tests used fixtures. No live invitations or account writes. |
| Calendar and timer | Real drag, move, either-edge resize, copy modifiers, mid-drag changes, group move, undo, cancel, keyboard shortcuts, hidden calendars and read-only review passed. A 52-minute gap offered 45 minutes. A meeting moved to 38 minutes warned without shortening the focus. | Linux Robot and Android test calendar input |
| Updates | Disabled by default, stable version ordering, candidate exclusion, retry after failure, opt-out and idle-only offers passed. | Automated feed fixtures. Check the public feed again after publication. |

Corrections made during verification included a missed offline badge after restart, a one-second full-screen offset, a first-read birthday omission in an experimental provider optimization, a stale spoken widget action, a malformed completion flag that could replay a credit and a startup warning lost before the desktop window opened. Each was reproduced and checked again.

## Candidate installation evidence

- **Android** · Optimized `dev.calendarquiet`, code 16, version 0.9.0-rc.1. Checked the APK with apksigner, aapt and 16 KiB zip alignment. The signer certificate SHA-256 matches the shipped code 15 APK, `f9ad31170beb5e197415c471917c82f94d7efdf4f7bff0db9267e6ce6dbb99c6`. A production-signed in-place emulator upgrade retained a paused nine-minute break, one-minute focus preset, one earned focus, local identity and pairing. It reconnected without a new code. The debug test runner separately covers legacy preferences, widgets, alarms and notifications. No Play submission.
- **Linux** · DEB `0.9.0-0.rc.1` sorts after `0.4.0-1` and before `0.9.0-1`. Extracted the DEB and portable archive, checked declared dependencies, linked libraries, permissions, runtime mappings and application JARs. Both opened a 964 × 716 window under Xvfb with a synthetic 0.4.x profile. An overdue focus recovered once. Both retained presets, history, calendar visibility and the update preference. No system-wide install on the host.
- **Mac** · The [source workflow](.github/workflows/check-macos-release.yml) pins the input commit and checks the same PKG on Apple silicon and Intel. It verifies `dev.calendarquiet.desktop`, short version 0.9.0, build 8, installer 0.9.0.8, both runtimes, the universal calendar helper, permissions, editor and a window owned by the process holding the app lock. The [candidate run](https://github.com/A-K-6/time-left/actions/runs/50563730508) opened a fresh Apple silicon install and upgraded the published 0.4.0 package on Intel with synthetic state. No Developer ID signature or notarization.

## Visual review

Actual app windows and emulators used synthetic data. See [Today](site/screenshots/today.png), [full-screen focus](site/screenshots/focus.png), [week](site/screenshots/week.png), [drag-copy preview](site/screenshots/drag-copy.png), [320 dp phone](site/screenshots/phone.png), [tablet Today](site/screenshots/tablet.png) and [tablet calendar](site/screenshots/tablet-calendar.png). Review also covered paused, completed, mini, day, editor, source connection, devices, approval and recovery, settings and both themes. Private invitations and real device IDs are excluded.

The narrow phone check used 1.35× text, dark appearance and animations off. The wide tablet used 1280 dp landscape, overlapping events and mixed Persian and English. Inspected selected-day navigation, large text, focus order and button labels. The website was exercised locally at 320, 390, 768, 960 and 1440 pixels, with keyboard controls and a separate JavaScript-disabled pass.

## Field checks

1. **Real devices and networks.** On a phone, tablet, Mac and two Linux machines, compare approving IDs and scan a fresh QR code. Repeat the handoff above, including a Wi-Fi change, blocked multicast, sleep across expiry, process restart, offline revocation and disabling sync. Record OS versions, p95 propagation, discovery, reconnect, clock disagreement and alert ownership. Investigate any missed edits or double credits.
2. **Live calendars.** With disposable calendars, deny then grant Mac access. Check EventKit and Google read, create, move, single-occurrence edit, conflict, cancel and recovery from expired authorization. Verify hidden calendars remain hidden after restart. Confirm the review step before any guest effect, with no unsolicited invites. Measure local refresh separately from provider propagation.
3. **Day-long behavior and accessibility.** Confirm alarm delivery, battery cost, background permission handling, reboot, an actual launcher widget and screen reader behavior. Include tablet rotation, split view, hardware keyboard, long mixed-script and RTL titles. Check the Mac menu, shortcuts and Linux tray on real desktops. No physical-device sign-off is claimed.
