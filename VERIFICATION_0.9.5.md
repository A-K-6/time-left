# Time Left 0.9.5 verification

This release changes how the timer, calendar, daily reports and settings fit on a screen. The examples below use disposable profiles with synthetic events, apps, websites and device names. The Android images come from the real Compose activity running in a simulated Android environment. The desktop examples come from Swing on Linux.

[Desktop timer](site/screenshots/0.9.5/today.png) · [Day review](site/screenshots/0.9.5/review.png) · [Week](site/screenshots/0.9.5/week.png) · [Phone](site/screenshots/0.9.5/phone-timer.png) · [Large text](site/screenshots/0.9.5/phone.png) · [Tablet](site/screenshots/0.9.5/tablet.png) · [Tablet calendar](site/screenshots/0.9.5/tablet-calendar.png)

## Layout and interaction

| Check | Result |
| --- | --- |
| Desktop window | A requested 520-pixel window previously stopped at 790 pixels. The timer and Today now stack at narrow widths. Scrolling back over the agenda returns to the timer. Both themes, a 17-width sweep, very long mixed-script titles, large component fonts and the compact timer were checked on a private X display. |
| Desktop keyboard | Enter starts the timer. Cancelling a change of phase returns focus to Pause or Resume. Tab reaches the pairing controls after expansion. A focused sharing checkbox brings its scope into view. Marking and clearing the last app or site keeps the selected row. On Xvfb with Openbox, closing the privacy dialog returned focus to the report. Closing the report returned focus to Start. |
| Calendar | Long names leave Edit reachable. Day follows the selected event in Week. The drag preview, overlapping events, time labels and keyboard commands were checked with other window interactions in 17 tests at each of 125%, 175% and 200% scale. |
| Phone and tablet | Nine opt-in regression tests cover the position and visibility of Start, Pause and Resume, large text, labels, rule drafts, tablet reports and compact Android layouts. The tests use Robolectric on Android 15 with native graphics. |
| Additional Android fixtures | 16 activity runs, 6 interaction tests, 49 component checks and one multi-device pairing flow passed. They covered 320–1280 dp displays, both themes, text up to 200%, long lists, a conflicting meeting, empty and unavailable calendars, permission states and an incoming pairing request. The pairing fixture supplies synthetic peer status. |
| Downloads page | The timer, navigation and screenshot gallery were checked by keyboard. All nine images loaded. Layout checks passed at 18 viewport sizes with JavaScript and seven without it, including narrow phones. |

A local timing sample compared the previous desktop build with the redesigned window on the same Linux host. Across eight launches per build, median time to show the window was 317 ms and 324 ms respectively. The first calendar view took 49 ms and 48 ms. These measurements describe this test host only.

## Release checks

[Source for v0.9.5](https://github.com/A-K-6/time-left/commit/437c73ff9e2ae762b37412436f4b1577639bbc56) passed 158 core tests and 111 desktop tests without skips in a clean release build. Android debug and release lint each reported zero errors and 21 warnings. The debug and instrumentation APKs compiled. Eight workflow tests, eight Linux Bluetooth helper tests and nine browser extension tests passed.

| Platform | Verified result |
| --- | --- |
| Android | All five APKs kept the 0.9.4 release certificate and package ID `dev.calendarquiet`. The version code rose from 21 to 22. Each signed APK matched its unsigned payload and expected ABIs, verified for API 33 through 36 and passed 16 KiB alignment. All five kept the previous permissions and the five compact layouts. |
| [Mac](https://github.com/A-K-6/time-left/actions/runs/50689548820) | All eight launch checks passed. They covered a fresh installation, upgrades from 0.8.0, 0.9.0, 0.9.2, 0.9.3 and 0.9.4, and replacing a universal install on both architectures. The three installers carry version 0.9.5.14 and app build 14. Both installed runtimes rendered the light and dark timer at normal and narrow widths. |
| [Linux](https://github.com/A-K-6/time-left/actions/runs/50689547665) | The Debian and portable builds launched on x86-64 and ARM64. Both x86-64 packages recovered an expired focus session once and retained history, presets, calendar choice and update preference. A separate offline Ubuntu 26.04 container installed 0.9.4, upgraded to 0.9.5 with dpkg and launched both versions using the same profile. Removing the package removed its desktop entry and left the profile intact. |

All seven desktop packages matched the 307 entries in the tested core and desktop JARs. The 111 core entries also matched 0.9.4. The three companion ZIPs matched the tested copies. The Android upgrade and privacy fixtures passed 54 checks across simulated Android 13, 15 and 16, including parsing both signed versions, reopening synthetic settings and reports, and handling permission and radio changes.

## Data and connections

Five isolated JVM clients paired using the 0.9.4 libraries. After the upgrade each retained its identity, manual approvals, Bluetooth preference, app and site summaries and decision to keep sharing off. They formed direct links through Automatic links, shared five distinct reports after opt-in, worked with the phone offline and caught up when it returned. Restarting preserved trust. Withdrawing automatic approvals removed the introduced devices and their reports.

The network checks covered 12 restart cycles, expiry of a real invitation, older clients, moving between networks, revocation and reconnection with discovery blocked. The Bluetooth fixtures used fragmented streams and exercised both directions between SunJSSE and Conscrypt. They tested switching to a private network and back, and delivering a timer edit during a large report transfer. These fixtures simulate the radio.

Separate checks exercised the Linux panel through StatusNotifier and XEmbed, a disposable Evolution Data Server calendar and a private GNOME Shell session. Browser companion scripts sent a synthetic active domain to the local receiver. Private tabs were skipped. Marking, reopening and clearing the record were checked.

## Public downloads

GitHub published [0.9.5](https://github.com/A-K-6/time-left/releases/tag/v0.9.5) as a stable release with 16 assets. All 16 public names, sizes and digests agreed with staging. Each anonymously downloaded file matched local bytes, including the [checksum list](https://github.com/A-K-6/time-left/releases/download/v0.9.5/SHA256SUMS.txt). All 302 files in the [public source archive](https://github.com/A-K-6/time-left/archive/refs/tags/v0.9.5.tar.gz) matched the reviewed Git archive, including executable bits. Both the 0.9.4 and 0.9.5 update readers offered the new version to older Android, Mac and Linux clients and suppressed it at the current version.

## Reproduce

See [build setup](README.md#build-and-test) and [release checks](docs/releasing.md). Use a private display and disposable profiles. Network probes expect Docker with the Temurin 17 JRE image cached. The Linux integration checks need their corresponding desktop libraries. The optional Android tests download framework images on first use.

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

[RenderDesktop.java](scripts/RenderDesktop.java) paints the installed client with a temporary local event. The [Mac workflow](.github/workflows/check-macos-release.yml) runs it in both themes at normal and narrow sizes. The additional visual, migration and timing samples used temporary fixtures outside the standard suite.

## Physical device checks

1. Install over 0.9.4 on a phone and tablet. Check Android system bars, the on-screen keyboard, rotation, TalkBack and large fonts. Start and pause from the app, launcher widget and notification. Check the focus total after an alarm, a screen lock and a restart.
2. Connect a real calendar. Open and edit long events, check reminders, deny and restore permission, then check the selected sources. Verify the app records only what was enabled. Check a Mac menu-bar timer and a Linux panel on the target desktop.
3. Check previously paired devices, Automatic links, independent screen time sharing and reconnecting after sleep. Follow the [Bluetooth hardware checks](VERIFICATION_0.9.4.md#physical-device-checks) on real radios.

The Android simulations do not establish an on-device upgrade. CI installation does not establish Gatekeeper behavior after a browser download. The Mac installers are unsigned and unnotarized.
