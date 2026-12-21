# Time Left 0.9.8 verification

**[Stable release 0.9.8](https://github.com/A-K-6/time-left/releases/tag/v0.9.8) · 21 December 2026.** The annotated tag points to [the tested source](https://github.com/A-K-6/time-left/commit/98d64350cae8a708664552dfe929f08682c116c9). Development began at [main at 544fd50](https://github.com/A-K-6/time-left/commit/544fd5009363fe1cc364ac97200f59161a70e518). The Mac short version is 0.9.8, build 17, installer 0.9.8.17. Android code 25 and the companion manifest use the same release version.

The reported message could represent several errors. It did not establish whether Apple’s activity reporting was off, the local data was protected or macOS supplied an incompatible file. All tests here used generated data. None read a personal Mac database or granted system access.

## What changed in the report

The reference day begins at second 0. Time Left should include the part of each visit inside the day and count overlapping intervals for the same app once. The test includes a remote visit, a broken source reference and website activity. None should appear.

| Synthetic input | Hand calculation | 0.9.7 query | 0.9.8 reader |
| --- | ---: | ---: | ---: |
| Finder, direct local visit 5 to 12 | 7 s | Missing | 7 s |
| Editor, direct visit 0 to 3 and local source 2 to 5 | 5 s | 3 s | 5 s |
| Notes, local source with empty device ID, 12 to 12.5 | 500 ms | Missing | 500 ms |
| Overlap at midnight, −20 to 0.5 and 0.25 to 0.75 | 750 ms | Missing | 750 ms |
| Editor, one good second plus a nonnumeric end in a 60 s window | 1 s | 56 s | 1 s |
| A source table also has start and end columns | 2 s | Ambiguous column error | 2 s |

For the first three rows we also extracted the queries from the published 0.9.7 and candidate Mac installers and ran them on the same synthetic database as the desktop replay. A duplicate Editor visit began five seconds before midnight. The older query missed those five seconds on the previous day. The new query assigned them to that day once. Both returned no rows for the day before that.

The original inner join silently removed visits with no source relationship. That explained missing rows. It could not explain every thrown read error. The new query checks the relationship and device ID, qualifies timestamps, validates both endpoints and merges visits separately per app. An unfinished visit without an end cannot establish a duration.

## Why a readable file could look blocked

The [second Mac check](https://github.com/A-K-6/time-left/actions/runs/50787914511) reproduced the same error on macOS 15 Intel and macOS 26 Apple silicon. The system SQLite reader returned the correct app times while the writer was active. Once the writer closed, SQLite had merged its write-ahead log into the main database and removed the log and shared index. Reading the same records then failed with an access error. A Linux fixture with a read-only parent directory reproduced that sequence.

Always ignoring the log would lose recent visits. In a separate two-row test the main file alone contained the first row. Normal SQLite locking also returned the second committed row. The candidate therefore tries the normal read-only query first. Only the matching open failures on a readable database in WAL mode qualify for a second attempt.

For that attempt, Time Left holds a shared lock, checks that the log, index and rollback journal are absent, and queries the main file without creating those files. It checks again for new files, a replacement or a changed size or timestamp before displaying a result. A concurrent change is reported as busy even if the second query failed. See [SQLite’s locking rules](https://www.sqlite.org/walformat.html#how_the_various_locks_are_used) and [the limitations of immutable reads](https://www.sqlite.org/uri.html#the_immutable_query_parameter). No database copy or permission change is needed.

## Checks on the release packages

### Mac history and upgrades

The [Mac source run](https://github.com/A-K-6/time-left/actions/runs/50797551382) built all three installers. All 12 jobs passed, including 11 installs and launches on hosted Macs running macOS 15.8.3 and 26.7.3. All 11 windows belonged to the Time Left bundle. Ten upgrade scenarios recovered an expired focus session exactly once. The [0.9.7 to 0.9.8 upgrade](https://github.com/A-K-6/time-left/actions/runs/50797551382/job/156765405780) and both switches from the 0.9.8 universal app to a processor-specific build preserved the two sample app times, local mark and recording choices.

On [Apple silicon](https://github.com/A-K-6/time-left/actions/runs/50797551382/job/156765405922) and [Intel](https://github.com/A-K-6/time-left/actions/runs/50797551382/job/156765405810), the installer for the other processor left the universal app intact. Each matching build passed 20 reader checks, opened System Settings, launched quietly and reopened on request. Each Mac rendered 12 views in light and dark themes. The history screens used an injected macOS 27 version and generated data. The selected Settings pane and protected records on macOS 27 still need a device check.

The SQL query extracted from the universal installer passed the [example timeline](#what-changed-in-the-report), the 1,600-window comparison and the million-row test. A Linux replay using its Java libraries passed all 624 reads across three concurrent callers. Running the desktop view with libraries extracted from the universal and Apple silicon packages reproduced the one-minute refresh, including Notes moving to 9 s. The displays, history, Mac version, settings action and app names in this replay were simulated. The source database was the same in both runs and in the comparison with 0.9.7.

| Released Mac installer | Bytes | SHA-256 |
| --- | ---: | --- |
| Apple silicon | 51,900,403 | `d2dad8d44d0c1b083692fa8ff41f1b375970fa19e3ed1eb736ec91cb8045e2f5` |
| Intel | 46,747,013 | `59e8114cf2745f9c58a323de297807d29b1ce64dd10dd96e0ef2ef393575b571` |
| Universal | 89,820,398 | `86595761f0f89047cdbb8626e278b8882bc79cb86e7d933ed78f87f08ea46d4b` |

### Linux and Android

The [Linux run](https://github.com/A-K-6/time-left/actions/runs/50797549175) passed on both x86-64 and ARM64. All seven desktop downloads matched the local build across 3,824 entries in 19 JARs apiece. In a disposable x86-64 container we upgraded the DEB from 0.9.7. The app recovered the expired timer once, preserved settings and kept the profile after removal. Both x86-64 packages passed quiet startup and duplicate launch checks. A private X11 session showed Editor 10 s, ExampleBrowser 5 s and Terminal 5 s, with 20 s of screen time. Clearing Editor’s mark changed distracting time from 10 s to 0 s. The lock state was simulated. Disabling the extension in a nested GNOME session stopped foreground access.

The release run passed 189 core and 154 desktop tests, with no skips. Android passed 92 tests and a separate, overlapping set of 279 runs across API 33–36 using Robolectric and native graphics. Both had zero skips. One initial run overlapped the real browser test on its local port. Rerunning the suites separately resolved the conflict. Debug and instrumentation APKs compiled. Debug and release lint each reported zero errors and 21 warnings.

All five signed APKs matched the previous signing certificate and retained the package ID, requested permissions, supported architectures and SDK bounds. Signatures verified at API levels 33–36. All passed 16 KiB alignment and comparison against the unsigned payload. Excluding signature metadata, only `AndroidManifest.xml` differed from the corresponding 0.9.7 APK. The application code, native libraries and resources matched. Eight more simulated archive and profile checks passed with zero skips. Four additional profile migrations reopened a 0.9.7 fixture, retaining marks and sharing choices. Device access was unavailable. Physical Android upgrades, widget and alarm delivery, permissions and device-specific background behavior remain unverified.

### Browsers and linked devices

On a 40 s test timeline, preview, refresh, saved data and a reopened Android report showed 34 s screen time, 27 s in Browser, 14 s in Reader and 5 s on the site. Browser and Reader overlapped. Delivering the report twice left the desktop’s own 17 s separate. The sender’s 14 s app mark and 5 s site mark did not transfer. The receiver could set them locally without changing usage.

All 45 browser companion tests passed. In a disposable Chromium profile the packaged companion measured 2,306 ms and 1,444 ms for two visits timed at 2,309 ms and 1,446 ms. Private browsing left the totals unchanged. Offline retry, receiver restart, browser restart, pause and deletion passed. Firefox desktop saved only the test domain. The two browser archives and GNOME extension matched the tested ZIPs byte for byte.

All 96 isolated combinations passed. The three pairings were a 0.9.8 Android simulation with 0.9.7 desktop libraries, both clients on 0.9.8 and a 0.9.7 Android simulation with the 0.9.8 desktop package. Each covered API 33–36, Bluetooth preference on and off, and four combinations of consent to share. Across 288 Android JVM launches and 192 quiet Linux launches, the checks exercised reboot, update, stored pairings, timer changes, offline catch-up and opting out. Bluetooth transport tests used simulated links.

Separate LAN checks passed roaming, 12 restart cycles, expiry and revocation. Five more cycles passed with 60 ms delay and 2% packet loss configured on one test interface inside Docker.

One run failed while decoding a generated pairing QR image. The unchanged test passed on rerun, including expiry and revocation. A comparison of 5,850 synthetic images at 220, 360 and 480 pixels found the same 39 misses with both the 0.9.7 and 0.9.8 readers. A second set using version 4 UUIDs produced 42 identical misses in both versions. Camera performance remains unmeasured. If scanning fails, [paste the fresh code](docs/nearby-devices.md) and check the device identities before approving.

### Public downloads and update checks

GitHub marked 0.9.8 as the latest stable release. We downloaded all 16 files anonymously and verified the 15 packages against the [published manifest](https://github.com/A-K-6/time-left/releases/download/v0.9.8/SHA256SUMS.txt). The manifest itself matched the staged copy. Its SHA-256 is `8a61e6e4492b7343cbe29c5ffdc3f48046fcd951e62a1bc9b122af14deae9b43`. The tagged source archive matched all 340 files and executable modes. The 14 earlier releases retained all 146 asset IDs, names, sizes and digests.

The update readers extracted from 0.9.6, 0.9.7 and 0.9.8 contacted GitHub over HTTPS. For the Android, Mac and Linux checks they offered 0.9.8 to older installations and offered no update for 0.9.8. The [live download page](https://a-k-6.github.io/time-left/#download) matched the [published site tree](https://github.com/A-K-6/time-left/commit/885a546add436276404ebd6bb93c759388008655) after [deployment](https://github.com/A-K-6/time-left/actions/runs/50802004091). All 33 public files matched the repository byte for byte and all 26 distinct external targets responded. The universal Android APK downloaded from the live link also verified against the pinned certificate.

Installation uses direct downloads. The Mac app and helpers use ad hoc signatures. The installer packages are unsigned and unnotarized. See [upgrade guidance](RELEASE_0.9.8_NOTES.md#upgrade-guidance).

## Development checks

- The forced offline run in a private Xvfb and Openbox session passed 189 core and 154 desktop tests, with zero skipped. The 17 focused checks passed in four further runs. Eight SQL, eight workflow and 45 companion tests passed with no skips. The full local check also compiled Android instrumentation. Its default Android task ran no UI tests. Only the version changed on Android and in the browser companion.
- The installed reader passed 20 checks. Thirteen use the actual SQLite CLI or file checks, including a missing file, symlink, denied access, invalid and incompatible files, an exclusive lock, an empty result, committed and uncommitted visits, the following day and two reads after a checkpoint. New York on 10 March and 3 November 2024 returned exactly 23 h and 25 h. The fixture checks the source and permits SQLite’s shared locking files.
- Seven controlled CLI cases force the original open error. Each of three existing companion files prevents the second attempt. A stable format error stays a format error. A replacement and two concurrent writes, one with an apparent format error, all return busy. The writer uses SQLite in a separate process. The test home includes spaces, non-ASCII text and characters with special meanings in file URLs.
- In a separate Linux stress test, three callers requested the same report before and after each of 64 commits and after each writer closed. Every fourth round also checked an explicit WAL truncation. All 624 reads saw the expected committed times for two apps. The final reopens used a read-only directory and left the database bytes and modification time unchanged.
- A separate deterministic replay compared the query with sets of individual milliseconds for 1,600 windows and 162,009 synthetic rows. All matched, including half-hour clock changes, a skipped date, duplicate visits and cutoffs during a day. An unindexed million-row fixture returned 21,600,000 ms across 60 apps as expected.
- A separate desktop replay used the installed application libraries, a disposable SQLite file and a simulated Mac settings action and name lookup. It started with eight saved app rows totaling 36 s, one 4 s mark and two focus completions. A denied file showed recovery. Restoring access produced Finder 7 s, Editor 5 s and Notes under one second. A real one-minute refresh moved Notes to 9 s. The previous day contained only the earlier 5 s of Editor. An empty date showed no records. Saved data, marks, consent and focus counts were unchanged. Reopening required a fresh read request.
- Two disposable stores exchanged report bytes directly. The selected phone showed only its 21 s row and disabled System history. The computer’s outgoing bytes were identical before and after previewing the Mac data. Two deliveries produced eight saved rows totaling 36 s on the phone, without the computer’s mark or preview rows. Disabling sharing stopped outgoing reports and removed the peer from the review. This exercised the report format and UI without a network or radio.
- The Linux reader used an isolated GNOME Shell history file. Two active periods, seconds 5–27 and 40–55, showed 37 s. The previous day was entirely idle and showed 0 s. An earlier day showed no records. Missing, malformed and unreadable files produced separate messages. Recovery left 36 s of saved app time and one focus completion unchanged.
- Synthetic dialogs exercised version-specific instructions for macOS 12, 13, 14, 15, 26 and 27. Light, dark, minimum-size and 150% renders were inspected. Narrowing the dialog could briefly clip the activation step. The three shorter steps fit on the first frame. A delayed result after switching tabs or returning from Settings used to obscure a newer read. The new tests reject that result and check that periodic retries stop on denial. The preview has no editable marks. Keyboard selection follows the app when the order changes.
- The local upgrade check used the checksum-verified 0.9.7 Mac installer’s Java libraries to save two Editor visits of 2 s and 3 s, plus 500 ms of marked Notes time. The candidate read 5.5 s of saved time, 500 ms distracting and the original opt-out choices. Both saved files remained byte-for-byte identical. The fixture refused to seed an existing screen time folder.

## Mac checks before the release build

The [first Mac build](https://github.com/A-K-6/time-left/actions/runs/50786232348) caught an invalid resource seal when the installer removed a runtime for the smaller package. The launcher’s ad hoc signature also covers the bundle’s resources. [The fix](https://github.com/A-K-6/time-left/commit/83872546d4f0e8ae2deae9afbdfcb1c03ec2583b) signs each variant after assembly and verifies the bundle before packaging and after installation.

The 0.9.7 package used a shell script as its main executable. An early native launcher opened a window but replaced itself with a Java process. The window owner did not have Time Left’s bundle ID. The [in-process launcher check](https://github.com/A-K-6/time-left/actions/runs/50790137311) verified the expected bundle ID on both architectures. GitHub cancelled one of its twelve jobs before it acquired a runner. The launcher loads the pinned JVM inside the application and handles the second call to the entry point [used by OpenJDK on Mac](https://github.com/openjdk/jdk17u/blob/master/src/jdk.jpackage/macosx/native/applauncher/MacLauncher.cpp#L35-L78).

The [candidate workflow](https://github.com/A-K-6/time-left/actions/runs/50791663342) passed all 12 jobs. GitHub could not allocate a runner for [one job](https://github.com/A-K-6/time-left/actions/runs/50791663342/job/156745373366) on its first attempt. Only that job was retried, with the original commit and installers.

- The package build and all 11 installs passed on GitHub-hosted Macs running macOS 15.8.3 and 26.7.3. All 11 windows belonged to the Time Left bundle. Ten upgrade scenarios recovered an expired focus session exactly once and kept the seeded settings and history. The [0.9.7 upgrade](https://github.com/A-K-6/time-left/actions/runs/50791663342/job/156745373224) and both upgrades from universal to a single architecture also preserved the two app durations, local mark and recording choices.
- On [Intel](https://github.com/A-K-6/time-left/actions/runs/50791663342/job/156745373490) and [Apple silicon](https://github.com/A-K-6/time-left/actions/runs/50791663342/job/156754731768), the wrong installer left the universal app intact. Each matching installer passed the 20 reader checks in a temporary home using the installed Java libraries, bundled runtime and native app name lookup. The shortcut opened System Settings on each Mac. The check did not inspect the pane or change settings.
- Both processors passed quiet login, menu bar and sync startup, duplicate launch, manual reopen, interrupted activation and opt-out checks. A separate launchd check confirmed the expected bundle ID with no active window.
- Each Mac rendered 12 views in light and dark themes. The six System history views per Mac use an injected macOS 27 version, simulated denial and sample app rows. Native window identity and the installed reader were tested separately. The renders do not prove access to protected Apple records.

The [source checked on Mac](https://github.com/A-K-6/time-left/commit/28950df6c9a776c29c230630a21d8207dd2cfaa6) produced the following **test installers**. Use the [release checksums](https://github.com/A-K-6/time-left/releases/download/v0.9.8/SHA256SUMS.txt) for public downloads. The downloaded archives matched GitHub’s digests and each extracted package matched the build log. All three contained the expected launcher and three helpers for their target processors. All 3,824 entries across 19 Java libraries in each installer matched the locally tested files, including the SQL resource. The eight-app replay, peer switch and GNOME cases also passed on Linux using libraries from the universal, Apple silicon and Intel packages respectively.

| Test installer | Bytes | SHA-256 |
| --- | ---: | --- |
| Apple silicon | 51,900,240 | `216ee4349ee9fcc7e169fdfbdec71a9e905a6610eb14b6c36aa71b499ac7e5c7` |
| Intel | 46,746,726 | `c9df2aa0cd21ee4d1dacb7fa7d5f46919ed5c79ee5d1d7aedb31f2deda6c1471` |
| Universal | 89,819,984 | `bc4c7238c6d84fa011e31926cfff35dcee934724487daeed9e73bb893e46a74e` |

These builds use ad hoc signatures. macOS can reevaluate privacy decisions on an upgrade. Passing a signature or launch check cannot establish what access macOS will grant to a particular installation. See [Apple’s privacy attribution guidance](https://developer.apple.com/forums/thread/678819) and [Java example](https://developer.apple.com/forums/thread/720057).

## Reproduce

Use the repository wrapper, JDK 17, the Android SDK, an isolated graphical session and disposable profiles. For the installed reader check on Linux, put a recent SQLite CLI with JSON support on PATH. The Mac check uses the installed app’s bundled runtime.

```sh
scripts/check.py --all --offline
node --test browser-extension/tests/*.mjs
python3 -B scripts/test_system_history.py
python3 -B scripts/test_workflow.py
./gradlew --offline :desktop:installDist
python3 -IB scripts/check-system-history.py
# On a disposable Mac with the release installed
python3 -IB scripts/check-system-history.py --mac-app "/Applications/Time Left.app"
```

## Remaining device checks

Use a disposable macOS 27 account with the installed release. Follow the [Mac setup guide](docs/screen-time.md#system-history-on-mac). Verify the shortcut opens the intended pane, then compare Apple’s report for this Mac and date after using two test apps. Check recovery after returning to Time Left, quiet startup, reopening the running app from Finder and an upgrade from 0.9.7. Exercise protected, accessible and absent data where available. Do not copy the history database or include personal app lists in a report.

Actual macOS privacy decisions, the records available on a specific machine and agreement with Apple’s report remain unverified. A file permission test cannot stand in for macOS privacy controls. See the [release checklist](docs/releasing.md).
