# Time Left 0.9.12 verification

This is a local calendar candidate. The comparison starts at `e8267cd3f02b446486cea3d74ffb80688555e29a`, the 0.9.11 source and workflow updates. Android uses version code 29. The Mac build number is 21. Public downloads still use 0.9.11.

[Release notes](RELEASE_0.9.12_NOTES.md) · [Android calendar](docs/android.md#calendar) · [Desktop calendar](docs/desktop-calendar-editing.md) · [Release checks](docs/releasing.md)

## Calendar interactions

The following checks used synthetic data on development builds. Each Android emulator used a fresh profile and a disposable debug certificate. The Linux client ran under Openbox on private Xvfb displays with isolated preferences. No account data was used.

- **Touch copy** ran on Android 15 phone and tablet emulators, including a real two-app split. Tapping the day grid moved the proposed slot. Scrolling left it unchanged. Cancelling brought back the original event. Provider comparisons before and after the editor saved showed exactly one new event and an unchanged original. No guest, private note or recurrence rule followed the copy. The editor added its own default reminder.
- **Editing** included creating a timed event, changing its end in a calendar editor and copying a single occurrence to a later day. A read-only calendar offered no in-place edit. The bundled calendar on the tablet emulator could not open the edit activity. Etar handled saves. The first edit in Etar stopped responding. No row changed on that attempt. Reopening it and editing succeeded. A return from an editor cannot establish whether a save succeeded.
- **Crowded views** included twelve concurrent events, one- and five-minute appointments, all-day and overnight events, long English and Persian titles, 12- and 24-hour time, rotation, dark appearance and 200 percent text. The 320 dp phone needs scrolling for secondary actions. In 475 dp split view, the preview kept a tappable grid at standard size and used the time picker at 200 percent. The selected date, time and paused timer survived both changes.
- **Month navigation** on the narrow phone brought the selected day into view. After scrolling into the agenda, two forward and two backward month changes showed the first week each time. The seven columns have at least 48 dp each from a width of 336 dp. At 320 dp they share the full width, about 46 dp each.
- **Time changes** included America/New_York. The Android copy flow rejected a missing wall time and offered both occurrences of a repeated hour. Saving the second occurrence kept the later offset. Editing the minutes on a desktop event inside the second occurrence also kept its offset. All-day dates use exclusive ends.
- **Focus** covered live, future, ended, declined, overlapping and all-day cases. Starting it does not change the preset, create a calendar row, attach a meeting title or start an automatic break. Two rapid taps produced one session. Editing the meeting during a session preserved the deadline. The Android widget, notification, Calendar and Timer agreed after pause and resume. Leaving a copy draft open through the foreground deadline on both Linux and Android recorded one completion each and preserved the draft. Exact background delivery remains dependent on OS alarm permission and scheduling.
- **Recovery** covered duplicate submissions, failed reads, a changed source, revoked permission, a stale timer revision, a pause and an app restart. Moving the source event through the test provider disabled the open draft after refresh. Tapping a calendar reminder opened the appointment's day. Dismissing a second reminder left a running focus unchanged.
- **Linux** covered mouse creation, editing, moving, resizing from both ends, copying with Alt, Escape, local Undo, the copy dialog, keyboard navigation and starting focus with F or Space. Tested selected files and an isolated Evolution Data Server calendar including a recurring event, birthdays, cancellations, hidden sources and free time. A first read can take several seconds while EDS becomes ready. Navigation remained responsive during that read.
- **Desktop provider safety** used a simulated Apple helper and a synthetic Google transport. A reply lost after a write blocked another submission of the same draft. Explicit access and revision failures made no changes. A rejected write sent one request. A read could still renew credentials. Tests removed a hidden source while an event chooser or tooltip was open and invalidated a queued countdown.

## Automated and packaging checks

The integrated run at `6f16877` passed 229 core and 276 desktop tests with no reported skips. The opt-in Android JVM suite at `43395b3` passed 320 tests with no reported skips, including the final phone month changes. The core and desktop sources matched `6f16877`. Other local checks covered the SQLite reader on isolated fixture databases, 50 Python tests, 49 Node tests and linked clients using private Docker networks. Bluetooth and peer discovery tests simulated the connections.

A 0.9.11 → 0.9.12 debug upgrade preserved the paused timer. A separate emulator with two selected calendars kept the same timer, presets, history and selection through downgrade and re-upgrade. Local packaging rehearsal checked the five unsigned APKs, unsigned bundle, both Linux x86-64 formats, both browser companion archives and the GNOME extension. Package checks included synthetic Linux upgrade and rollback. Exact source, checksums, recordings, measured times and review decisions for the frozen build belong to the private delivery record.

## Responsiveness

Measurements from 22 December 2026 compare the baseline with the development revision named in each paragraph. Median p95 is the middle of the per-run 95th percentiles. Lower times mean less work in the measured interval. These are local observations. Emulator and Xvfb results do not establish device input latency.

On Linux x86-64 at `6f16877`, seven paired runs alternated order with new JDK 17 processes and a 384 MiB heap. [The probe](scripts/CalendarInteractionProbe.java) loaded 350 events across two weeks including a daylight saving transition. Each operation used 80 warmups and 240 timed iterations on Swing's event dispatch thread. Scrolling and selection painted a 980 × 560 viewport off screen. Changing weeks measured layout without painting. The measurements exclude provider I/O and display presentation.

| Linux operation | Baseline median p95 | Calendar median p95 |
| --- | ---: | ---: |
| Scroll and paint | 3.12 ms | 2.60 ms |
| Select and paint | 2.55 ms | 2.20 ms |
| Change week | 0.088 ms | 0.078 ms |
| Reuse unchanged week | 0.064 ms | 0.002 ms |

On an Android 15 x86-64 tablet emulator at `0ba91ba`, three paired debug runs alternated order on the same virtual device. At 1280 dp in landscape, each build recorded 24 day changes and 24 vertical pans in a dense calendar. Frame duration ran from intended vsync to frame completion. UI work ran from input handling to the render sync queue. These intervals include emulator scheduling. Day changes still take more work, especially the first frame after a tap.

| Android operation | Baseline median p95 | Calendar median p95 |
| --- | ---: | ---: |
| Switch day, frame | 33.47 ms | 34.90 ms |
| Switch day, UI work | 20.89 ms | 24.22 ms |
| Pan, frame | 16.83 ms | 16.83 ms |
| Pan, UI work | 2.03 ms | 3.97 ms |

Median shares of late frames were 10.9% and 11.0% on day changes, and 3.8% and 3.1% during pans. The same dense cluster still cost more UI time when it scrolled back into view. A separate Perfetto run of 30 day changes per build measured a median of 41.98 ms and 44.86 ms from touch release delivery to the next presented main window frame. A first frame can precede the new content.

For event selection the same measurement covered 18 taps per build. The first main window frame took 32.25 ms and 36.72 ms respectively. The 0.9.11 details dialog used its own surface whose first frame arrived at 50.79 ms. The revised wide layout keeps details in the main window. An accessibility snapshot after each operation confirmed the event and available actions. The measurements cannot tell which frame first showed the title.

## Reproduce locally

Use the [development setup](README.md#build-and-test) with JDK 17, an Android SDK, Xvfb, Openbox and a warmed dependency cache. Run the tests on isolated profiles. The pointer suite sends keyboard and mouse input to a real window. The Android JVM suite uses synthetic providers.

```sh
scripts/check.py --base e8267cd3f02b446486cea3d74ffb80688555e29a --offline
./gradlew --offline -PtimeLeftUiTests=true :app:testDebugUnitTest
./gradlew --offline :desktop:installDist
xvfb-run -a -s '-screen 0 1600x1000x24' java -Xms384m -Xmx384m \
    -cp 'desktop/build/install/time-left/lib/*' scripts/CalendarInteractionProbe.java
python3 -B scripts/test_workflow.py
python3 -B scripts/test_delivery.py
python3 -B scripts/test_worktrees.py
node --test browser-extension/tests/*.mjs
scripts/release.py prepare --offline
```

For a paired desktop measurement, keep the same probe source and switch only the installed libraries. For Android, use the same disposable emulator and compare debug builds. Load two adjacent days with 30 synthetic entries each, including two all-day events, five-minute events, overlapping appointments, long titles and mixed English and Persian. Warm the views with day changes and a pan in both directions. Alternate Next and Previous eight times and pan vertically eight times, reversing direction each time. Check the displayed dates after each change. Capture Android frame statistics after each action and deduplicate by intended vsync. Exclude nonzero flags, incomplete frames and unrelated windows.

Exercise the [copy controls](docs/android.md#calendar) with a test event containing a guest and private note. Compare every original row, attendee and reminder after cancel and after an explicit editor save. Repeat with an event that spans midnight and one occurrence of a series. Check the resulting day on a narrow tablet split. Revoke calendar access while a preview is open. Verify the preview clears. Start focus twice rapidly, switch tabs and refresh. Check for one timer, one deadline and one completion.

Also test revocation while a protected source has a selection, a draft or an open confirmation. Include a missed notification and an account change that reuses the same source ID. Check both visible and accessible text after the next verification. Keep a control with a temporary read failure and another with an unrelated draft. On desktop check a long all-day copy, Undo, and the full next-busy warning in Day and Week at 200 percent. Run the [installed checks and native Mac acceptance](docs/desktop-calendar-editing.md#installed-calendar) separately.

For rollback, reopen the previous build with disposable test data. Check that the paused timer identity, time remaining, history, selected calendars and provider rows match. A real release correction requires a higher version. Follow the [release checks](docs/releasing.md) for signing, native packages, final upgrade checks and publication.

## Limits

Local builds do not verify a production signing certificate, published upgrade, store acceptance or distribution. macOS shortcut and provider protocol fixtures on Linux cannot verify Apple Calendar, native Option-drag, VoiceOver or package behavior on either Mac architecture. Native Linux ARM64, physical Android devices, TalkBack, real account writes and cross-device provider propagation still require separate testing. The synthetic, read-only device interval fixture does not collect usage or add permissions.
