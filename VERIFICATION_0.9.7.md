# Time Left 0.9.7 verification

**[Stable release](https://github.com/A-K-6/time-left/releases/tag/v0.9.7) · 21 December 2026, 10:09 UTC.** All packages came from [`12e82e3`](https://github.com/A-K-6/time-left/commit/12e82e3f73ed1805461cc63df96296a6f0e6505d). [Package verification](#published-packages) · [Device limits](#remaining-device-checks)

Source work began at [GitHub main `1bc5c49`](https://github.com/A-K-6/time-left/commit/1bc5c49d2edce8725f4760f28cbe031f7d989bcf), checked against the public ref. The 0.9.6 tag resolves to [`6f83715`](https://github.com/A-K-6/time-left/commit/6f837154462c2e072164a996fea39f885ccff2fc). Release versions are Android code 24, desktop 0.9.7, Mac build 16 and Debian 0.9.7-1.

All usage, identities, browser domains and permissions in these checks belonged to disposable fixtures. The tests used private displays, isolated profiles and synthetic peers. No personal usage history or system permission changes were needed.

## One activity trace

The reference covers 40 seconds. Each interval includes its start and excludes its end. Overlapping activities of the same app count once. App rows can overlap each other and the site sits inside browser time.

| Measurement | Hand calculation | 0.9.6 replay | 0.9.7 observed |
| --- | --- | ---: | ---: |
| Screen on | 0–26 and 30–38 | 34 s | 34 s |
| Browser | 5–25 and 31–38 | 27 s | 27 s |
| Reader | Activity A 1–11 and B 7–15, union 1–15 | 10 s | 14 s |
| One domain | Three foreground tabs from second 5, lasting 1,250 + 1,750 + 2,000 ms | 2 s | 5 s |

The baseline replay used the previous Android interval code and companion script. The candidate ran the real Android reader against a simulated UsageStatsManager and the companion against controlled browser events. The test harness delivered each encrypted companion packet **twice** to the real loopback listener. There was one domain row totaling 5,000 ms.

- Android preview left the saved app list empty. Saving, Refresh and reopening the coordinator produced the same 34,000 / 27,000 / 14,000 / 5,000 ms. Marking Reader and the domain showed 14 s for distracting apps and 5 s for distracting sites. Focus completions stayed unchanged.
- A separate desktop store received the exact Android report bytes twice. Its own screen time stayed at 17 s. The selected peer showed the same four values. Both distraction totals began at 0 s, then showed 14 s and 5 s after independent local marking. System history and local focus counts were unavailable on the peer tab.
- This trace exercised the report codec directly. The separate network runs below exercised pairing, transport, permission and replacement.

## Reproduced defects

These were measured before and after the fixes. The split-delivery and mid-frame withdrawal cases compare intermediate candidate builds. They exercise new retry and cancellation behavior.

| Input | Previous observation | Corrected observation |
| --- | --- | --- |
| Two Android activities in one package, 10–30 and 20–40 ms | 20 ms | 30 ms, including the second activity after the first paused |
| A matched Android stop without a pause | 190 ms | 7 ms |
| Restart with a missing shutdown | 8,990 ms screen, 8,987 ms app | 10 ms screen, 7 ms app. No credit across the unknown gap |
| Activity resume while locked | 12 ms | 2 ms after release |
| Return to Android after more foreground time | 10 ms | 25 ms |
| Temporary failure reading yesterday | Day stayed missing | Next successful backfill saved 40 ms |
| Switch tabs while the previous delivery is in flight | 5,000 ms | 10,000 ms |
| Desktop app starts recording with History open | No recorded row after 8 s | First 5 s sample visible without reopening |
| Press Space after apps change rank | The app now occupying the old row was marked | The selected app kept focus and received the mark |
| Change desktop zone between samples | 5 s attributed to the next date | Ambiguous interval dropped |
| Conflicting Linux lock services | Unlocked response overrode a lock | Any detected lock stops credit |
| Mac local intervals −5–20 twice, 10–35 and 40–65, clipped to 0–60 | 85 s | 55 s. Another device’s records stayed out |
| GNOME active 1–4, missing end after 10, new activity 70–80 | 73 s | 13 s from the two bounded visits |
| Same encrypted site packet again after receiver restart | 4,600 ms | 2,300 ms |
| One 5 s visit split at midnight, interrupted after writing 3,750 ms, retried in another zone | 8,750 ms | 5,000 ms |
| Withdrawal while writing a 13,418-byte framed report | Whole frame sent | Withdrawal at byte 4 or 8,196 left exactly that many bytes in the stream. No following chunk was written |
| Window restored from Mini under Openbox | Test read an intermediate 480 × 480 frame in 28/60 baseline and 27/60 candidate runs | Original bounds restored in 60/60 runs on each version after waiting for native resize completion |

**Android travel and visibility.** Moving a visit west initially lost 11 s of screen and 8 s of app time when the destination had no saved history. Crossing midnight west and pausing could instead leave two copies. Moving back east could leave an extra 8 s on a day with only 5 s of lock-screen time. Tests now check the exact days, preserve unrelated sites and marks, retry a failed or interrupted correction and exclude older unrelated history. The direct intersection test covers 9 offsets, 8 other destinations each, 3 times and 7 visit combinations, including date-line changes of 24 hours or more. All 1,512 matched both with recorded import hours and with older summaries that lacked those bounds. A Monday move between UTC−05 and New York after the autumn clock change kept the same Monday midnight but changed Sunday’s. The replay now retains 13 s across both dates in each direction, fixing a 5 s duplicate. A separate lifecycle test keeps the selected linked date through Hide, backgrounding and resume.

**Repeated trips, upgrades and interruptions.** A second westward move lost 5 s out of 29 s. A return trip duplicated an 8 s app-only visit. Resuming in a different zone saved 15 s outside the two-day window. The same timelines now retain 29 s, count the 8 s once and exclude both paused visits. A previously saved 5 s visit plus an incoming 8 s yielded only 8 s. The verified upgrade now keeps 13 s. Unverifiable older reports remain intact. Three-leg journeys through the same nine offsets with a visit spanning midnight initially failed once in 1,728 cases. All now preserve exactly 33 s screen and 24 s app time.

A simulated process exit between date writes left a peer with 11 s on both days. A correction now stages the affected dates, then commits the list and the local query boundaries in one settings write. On reopening, local and received reports showed 11 s on the destination and 0 s on the source. Blocking the second write preserved the original report. A retry completed after reopening. An overfull destination preserved the original peer bytes. A damaged list of committed dates blocked sharing and hid the uncertain day.

**Recovery and privacy.** Checks include source failure versus zero, interrupted files, corrupt local and peer reports, unavailable marks, partial deletion, 30-day local retention, seven sender dates on either side of local midnight, stale frames after revocation and re-enabling, and retry after transient storage or pairing errors. A disconnected peer can retain a copy until contact or expiry. A remote withdrawal cannot guarantee erasure on unwritable storage. A failed removal is retried and hidden in memory. An unremoved file may be visible again after process death until the next successful reconciliation or expiry.

## Local coverage by platform

| Environment | Result and boundary |
| --- | --- |
| Android JVM | 92 tests, 0 skipped. Native-graphics Robolectric with simulated Usage Access, events, jobs, lifecycle and storage. Instrumentation compiled only. |
| Android 13–16 matrix | 279 checks, 0 skipped. 192 collector, 60 UI, 8 linked-report renders, 4 layout renders and 15 pure checks. This overlaps the ordinary JVM suite. |
| Desktop | Swing and Robot on private Xvfb with Openbox. Normal and enlarged text, light and dark, narrow and wide, app and site tabs, changed rank while marking, local and linked dates, recovery, setup and deletion. Openbox’s Alt gestures were moved to Super in the disposable test configuration so the app could receive Alt-drag and Escape. |
| Linux x86-64 | Both tar and Debian packages ran. Checked native binaries, JAR equality, recovery of an expired focus exactly once, existing history, presets, calendar and update choice. A duplicate quiet launch credited one real X11 interval in each locally built package, 5,078 and 5,077 ms. Lock and opt-out stopped credit. |
| Linux helpers | A separate real X11 helper run credited 5,076 ms to one class. Lock services were simulated. Helper failure and blocked storage each backed off about 60 s and credited only 5,000 ms after recovery. 1,011 interval checks across 604 JDK zones included 407 offset transitions. A private GNOME Shell session exposed the test application and withdrew access on extension disable. Panel, XEmbed and Evolution calendar checks passed. |
| Mac | The production history SQL ran against in-memory SQLite, including overlapping local rows, nested rows, remote exclusion and a 600 ms visit. A source fixture checked the helper’s 15 input kinds. The separate [Mac workflow](#mac-installers) built and launched the native packages. |
| Browsers | 45 companion and 4 GNOME JavaScript tests, 0 skipped. Disposable Chromium and Firefox desktop profiles exercised the real extension, token controls, enabled, paused, resumed and forgotten states, the receiver and reopening. The Android Firefox path used controlled APIs only. |
| Python | 8 workflow, 5 foreground helper, 8 Bluetooth and 3 system history checks, 0 skipped. |

In the initial Chromium run, measured foreground intervals of 2,317 and 1,446 ms saved 2,313 and 1,444 ms. The private window did not change normal-site totals. Two sealed packets survived an offline interval. Opening another window and restarting the receiver preserved the local mark. After a full browser restart, 2,363 ms measured externally yielded 2,356 ms. Browser events and the external clock are asynchronous. Firefox’s final 7,974 ms contained only the test domain. No test found a saved full URL, page title or private domain.

The [phone](site/screenshots/0.9.7/phone-review.png) and [desktop](site/screenshots/0.9.7/day-review.png) examples use synthetic data. Inspected phone widths included 320, 360 and 392 dp, the tablet was 1,120 × 780 dp, and a narrow desktop review was 540 × 520. Additional views used 170% Android text and 150% desktop scale.

## Upgrade and network checks

The matrix used synthetic app storage, fresh Android JVMs and isolated Docker LANs. It crossed Android API 33–36, Bluetooth preference off/on, and four reporting choices per version pair. Those choices were neither peer, Android only, desktop only and both. The Bluetooth preference in this matrix never enabled a real radio.

| Android classes | Desktop peer | Scenarios | Fresh Android JVMs |
| --- | --- | ---: | ---: |
| 0.9.7 | Packaged 0.9.7 Linux | 32 | 96 |
| 0.9.7 | Published 0.9.6 desktop libraries | 32 | 96 |
| 0.9.6 | Packaged 0.9.7 Linux | 32 | 96 |

Production Android startup logic handled simulated boot and package replacement. The 0.9.6 desktop libraries came from the checksum-verified public tar archive. Each packaged scenario launched Linux quietly three times and tested a normal reopen. Assertions covered duplicate delivery of the startup intent, foreground notification without opening the Activity, saved keys and approvals, reconnect, timers and offline edits, opt-out and explicit re-enabling. Each local report held 60,000 ms of app and screen time plus 4,250 ms for its site. Both sides had to opt in. Each receiving peer had zero imported marks.

Five separate JVM clients, simulating phone, tablet, Mac and two Linux roles, upgraded with existing 0.9.6 profiles. Each retained its identity, manual approvals, Bluetooth choice and private 60 s app / 23 s site report. Enabling Automatic links left reports private until sharing was enabled. All five then held five distinct reports. They survived an offline edit, reconnection and restart. A corrected 34 s screen / 14 s app / 23 s site report replaced the original on all five clients. Marks stayed local. Removing the automatic links removed the corresponding cached reports.

A separate upgrade test used the published 0.9.6 core library to write a private profile with two marks and 7,000 / 5,000 / 2,500 ms of screen, app and site time. Each of four simulated Android versions read that profile, assigned a second visit to the same date, reopened the store and returned to the original time zone. The date went to 18,000 / 13,000 / 2,500 ms, then back exactly. Receiving each snapshot twice transferred no marks.

The network probes covered 12 restart and revocation cycles, 5 additional cycles with 60 ms delay and 2% packet loss in a disposable scanner, real invitation expiry, address changes, offline recovery and simulated Bluetooth fallback. LAN reconnection replaced the simulated radio path. The probe checks exclusive ownership of released ports. Immediate UDP rebinding raced a blocked reader on both versions. All 6,000 releases passed after a bounded wait, and an intentionally occupied port still failed after one second.

The unmodified 0.9.6 Chromium companion saved a 4,994 ms visit to 0.9.7. Reversing the upgrade order led to the update prompt and **Paused**. The old listener credited nothing and the new companion discarded its queue.

## Reproduce

Follow [build setup](README.md#build-and-test). Use a warm cache, the project wrapper and a private X display with a window manager for Robot. Keep the loopback test port 46271 free between suites. The optional Android suite needs Robolectric’s framework and native runtime images. Network probes require Docker with the Temurin 17 JRE image available. Use a disposable profile for every launch.

```sh
python3 -B scripts/test_workflow.py
scripts/check.py --base 1bc5c49d2edce8725f4760f28cbe031f7d989bcf --offline
scripts/check.py --all --offline
./gradlew --offline -PtimeLeftUiTests=true :app:testDebugUnitTest --rerun
node --test browser-extension/tests/*.mjs
node --test scripts/test_gnome.mjs
/usr/bin/python3 -IB scripts/test_foreground.py
/usr/bin/python3 -IB scripts/test_system_history.py
/usr/bin/python3 -IB scripts/test_bluetooth.py
./gradlew --offline :desktop:installDist
scripts/check-eds.sh
xvfb-run -a scripts/check-panel.sh
xvfb-run -a scripts/check-panel-xembed.sh
scripts/check-bluetooth.sh
scripts/check-linked-devices.sh
TL_TEST_CYCLES=12 TL_TEST_EXPIRY=1 scripts/check-nearby.sh
scripts/release.py
scripts/release.py prepare --offline
```

For the additional impairment and mixed-library runs, set `TL_NETEM_IMAGE` to a local test image with `tc` and `TL1_PROBES` to the previous build’s absolute probe directory. The script applies impairment only to an isolated scanner container. For packaged smoke checks, see [Linux packages](scripts/check-linux-packages.sh) and [quiet startup](scripts/check-desktop-startup.py).

Regression fixtures live in [Android collector tests](app/src/uiTest/kotlin/dev/calendarquiet/usage), [Android report UI](app/src/uiTest/kotlin/dev/calendarquiet/ScreenReviewTest.kt), [desktop day review](desktop/src/test/kotlin/dev/calendarquiet/desktop/DayReviewTest.kt), [exchange integrity](core/src/test/kotlin/dev/calendarquiet/core/ReportIntegrityTest.kt), [site receiver](core/src/test/kotlin/dev/calendarquiet/core/SiteBridgeTest.kt) and [companion tests](browser-extension/tests). The four-SDK rerun, end-to-end trace, actual browser profiles and multi-process upgrade runs used additional local fixtures. Their counts are separate from the repository’s default checks.

## Local build

The full and branch-specific offline selections passed. Clean release preparation reran 189 core and 147 desktop tests with 0 skipped, compiled Android instrumentation and built the desktop distribution, unsigned Android bundle and five unsigned APKs. Debug and release lint each had 0 errors and the same 21 warnings as the previous build. All four ABI payloads and the universal payload matched the default build. The five APKs kept the 0.9.6 package ID, permission set, minimum API 33, target 36 and per-file native architectures. Each passed 16 KiB alignment. All three companion archives passed integrity and contents checks.

## Published packages

All 15 packages and the [checksum list](https://github.com/A-K-6/time-left/releases/download/v0.9.7/SHA256SUMS.txt) were downloaded anonymously. Their bytes matched the staged files. The stable GitHub release matched the reviewed notes, all 16 names, sizes and digests. The [tagged source archive](https://github.com/A-K-6/time-left/archive/refs/tags/v0.9.7.tar.gz) matched all 329 tracked files and their executable flags. The previous 13 releases kept all 130 asset IDs, names, sizes and digests.

The release readers from 0.9.5, 0.9.6 and 0.9.7 processed the public GitHub feed. All three found 0.9.7 for Android, Mac and Linux when upgrading from 0.9.6. None offered a repeat update for 0.9.7. The packaged 0.9.6 and 0.9.7 readers also fetched the live feed directly. The response was 281,166 bytes, within their 2 MiB limit.

The [website deployment](https://github.com/A-K-6/time-left/actions/runs/50777631086) published the [0.9.7 download page](https://a-k-6.github.io/time-left/#download) from [the measured sizes commit](https://github.com/A-K-6/time-left/commit/10256dc3538931e706c57742ae8660db25706341). All 32 served site files matched the repository byte for byte. All 26 external links responded, including all 16 published assets. An offline Chromium run checked the timer, the new phone and desktop screenshots and help links at 320, 392, 768 and 1,350 px. With JavaScript off at 360 px, the screenshots and downloads remained available.

### Android and companions

The universal APK downloaded through the [live website](https://a-k-6.github.io/time-left/#download) matched the public checksum and identified itself as `dev.calendarquiet`, version 0.9.7 (24). Its signature verified for Android 13–16 with the same certificate as 0.9.6.

All five production APKs kept the same signer, package ID and permission set. Each passed signature verification for API 33 through 36, 16 KiB alignment and a comparison with its unsigned payload. The universal APK contained all four architectures and each smaller APK contained its named architecture. Five notification and widget layouts and four other compiled XML resources matched 0.9.6 byte for byte. The debug app and instrumentation APKs also built.

Eight additional Robolectric checks passed with zero skips. They compared the signed 0.9.6 and 0.9.7 archive metadata and reopened disposable profiles with saved approvals, local marks and reports. The separate profile migration and 40-second replay above also passed on the release commit. Android execution used JVM simulations.

The three published companion ZIPs matched the tested archives byte for byte. In the Chromium rerun, the packaged extension recorded 2,309 and 1,443 ms for timed visits of 2,310 and 1,445 ms. A private window left the totals unchanged. After a browser restart the companion recorded 2,357 ms for a measured 2,361 ms. Firefox desktop saved only the test domain. Disabling the GNOME extension withdrew access to the foreground app.

### Linux packages

The [Linux workflow](https://github.com/A-K-6/time-left/actions/runs/50774153558) built and launched both Debian and portable packages on native x86-64 and ARM64. Each of the four Linux packages and three Mac installers matched the tested build across all 3,815 entries in 19 JARs, including 208 desktop and 116 core entries. All six downloaded workflow archives, including the two Mac screenshot sets, matched GitHub’s reported SHA-256 digests.

In a network-isolated Ubuntu container, dpkg installed 0.9.6, upgraded to 0.9.7 and removed the package. The app retained history, presets, calendar choice and update preference. An expired timer completed once. Removing the app removed its launcher and kept the profile. Both published x86-64 packages also ran in private X11 sessions. A duplicate background launch counted one interval in each, 5,076 ms in the portable package and 5,061 ms in the Debian package. Simulated lock and opt-out stopped credit.

A separate test switched between two X11 windows in a disposable session. It covered two editor intervals and one browser interval, then simulated a lock. The portable app saved 10,132 ms for Editor and 5,061 ms for ExampleBrowser. The Debian app saved 10,136 and 5,062 ms. Recording was turned off before reopening both apps. The [History screen after restart](docs/images/0.9.7/linux-restart.png) showed both rows, 15 s of screen time, 10 s for the marked editor, no site measurement and zero focus sessions.

In a second run, History stayed open during a simulated unlock and a switch to a third X11 window. [Terminal appeared automatically](docs/images/0.9.7/linux-live.png) with 5 s. Both packages showed 20 s of screen time. Clearing the editor mark in the table changed the distracting total to zero and kept all three app durations. The portable and Debian totals on disk were 20,237 and 20,241 ms respectively. The windows had synthetic titles and classes. Only the classes appeared in the saved reports.

The 96 Android and Linux scenarios above ran again with the release commit, using the published 0.9.7 x86-64 archive in both rows that called for it. All passed. These clients exchanged data over isolated Docker networks. Bluetooth transport was simulated.

### Mac installers

The [Mac workflow](https://github.com/A-K-6/time-left/actions/runs/50774152736) built 0.9.7 (build 16, installer 0.9.7.16). All ten installation and launch jobs passed. They covered a fresh install, upgrades from 0.8.0, 0.9.0, 0.9.2, 0.9.3, 0.9.4, 0.9.5 and 0.9.6, plus universal-to-native upgrades on Apple silicon and Intel. Each native job also rejected the wrong architecture and exercised quiet startup. The packages contained the expected CPU slices and launchers. The calendar, Bluetooth and panel helpers passed ad hoc signature checks.

The foreground helper returned a valid response shape on the runners. An empty response was allowed. All 12 light and dark captures of the timer and first-run Devices dialog were inspected, including both narrow timer views. These checks do not establish live Mac app attribution or screen time accuracy. The installers are unsigned and unnotarized.

## Remaining device checks

- Physical Android phone and tablet acceptance remains open. This host could not open a disposable emulator through the device service. Run instrumentation and verify the 0.9.6 upgrade, Usage Access, split-screen event ordering, unlock, scheduled work, restart, widgets, alarms, calendar and Firefox for Android.
- Exercise real Bluetooth radios, consumer LAN roaming, sleep, wake, idle and lock on devices. Verify GNOME Wayland and X11 on a normal desktop and the packaged Mac helpers, privacy prompts, system history, menu bar and login on both Mac architectures. Other Wayland compositors remain unsupported for app attribution.

Upgrade Time Left before the companion and use the [compatibility guidance](RELEASE_0.9.7_NOTES.md#upgrade-guidance).
