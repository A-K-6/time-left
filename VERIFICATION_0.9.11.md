# Time Left 0.9.11 verification

Based on `bdaa607ca7c54213fe4663e7c91cccf7045db6cf`, the verified 0.9.10 source and documentation. Android code 28, Mac build 20. [Setup](docs/screen-time.md#android) · [Release notes](RELEASE_0.9.11_NOTES.md) · [Release gates](docs/releasing.md)

## Release checks

[Time Left 0.9.11](https://github.com/A-K-6/time-left/releases/tag/v0.9.11) was published on 2026-12-21 at 20:20:46 UTC from [`fae2b6f3f`](https://github.com/A-K-6/time-left/commit/fae2b6f3f9acf5f04f0de5e165919755622bd528). Android uses code 28, Debian uses 0.9.11-1 and the Mac installer is 0.9.11.20.

### Signed Android upgrade

All five APKs have the same signer as the stable 0.9.10 download. Verified signatures for API levels 33 through 37, 16 KiB alignment, the four CPU lists and every unsigned payload entry. Checked the packaged privacy text, Chromium license and accessibility metadata. The universal build includes all four architectures. Each smaller APK includes just the advertised one.

On a new Android 17 phone emulator with Chrome 149, installed the published 0.9.10 universal APK and upgraded it in place with the staged 0.9.11 universal APK. Read back the installed APK on each side and compared its SHA-256 digest. The app ID, UID, first install time, calendar and notification grants, Usage Access, marked app, app saving, explicit calendar selection, update checks and 15-minute reminder setting survived. Sharing and Chrome time stayed off.

- Chrome time had no entry for the site visited before the upgrade. Cancelling setup left it off. After agreeing in **Manage** and granting access in Android Settings, two regular domains earned eight seconds each. An Incognito site was absent. Marking one regular domain changed the distracting subtotal from zero to eight seconds. Stopping held the total at 16 seconds through another regular visit. Deletion cleared the site totals and kept the marked app.
- A separate debug test app created two synthetic busy events with no calendar alarms. A scheduled Time Left notification arrived in the background for a meeting just after midnight. **Done** cleared the alert. Both events were unchanged. The home widget kept the paused 24:55 timer through the upgrade and the reminder, then resumed and paused at 24:49. The app showed the same value.

On a disposable Android 16 tablet, the published 0.9.10 app offered **View 0.9.11 on GitHub**. Upgraded the universal APK to the public x86-64 download. Its installed bytes matched the download, the UID and first install time were unchanged, and Setup showed **Up to date**.

With Chrome 133 in Spanish, the toolbar shortcut off and no Usage Access, the two regular domains earned six and eight seconds. The Incognito site was absent. After revocation in Android Settings, Manage showed recording paused and a new regular visit left the 14-second report and six-second mark unchanged. Chrome deletion cleared the report.

### Build and desktop checks

- Two clean preparations of the tagged source produced identical SHA-256 digests for all five unsigned APKs and the unsigned app bundle. The compiled service requests window-state and view-focus events from `com.android.chrome` only. The set of 17 requested Android permissions is unchanged from 0.9.10. The new service requires a separate Android Accessibility grant.
- Both [Linux jobs](https://github.com/A-K-6/time-left/actions/runs/50875249258) passed on native x86-64 and ARM64. The DEB and portable archive carried 130 identical shared files per architecture. Checked the runtimes, launchers and all 19 JARs in each Linux and Mac package. The two project JARs differed in archive metadata, with identical entry names and contents. In an isolated Ubuntu install, upgrading 0.9.10-1 to 0.9.11-1 recovered a finished focus once, kept the timer settings, marked app, calendar and update choice, and preserved user data on removal.
- On Linux x86-64, used the DEB and portable builds’ packaged readers with Chrome 143 and Firefox 161 in disposable profiles. Switched tabs, returned to a site and opened a private window. Both readers reported busy while the databases had active journals. After browser exit, both matched the two regular domains’ measured totals to the millisecond. The private domain was absent. Database hashes stayed unchanged.
- With sharing already on, compared the outgoing report from a 0.9.10 profile before and after the upgrade, a new local Chrome visit, restart and deletion. The bytes stayed identical. The listener also accepted a five-second visit once per unique delivery across the upgrade. These listener checks used the companion script with simulated browser APIs.
- Ran the packaged foreground probe on a private GNOME Shell 50.1 Wayland display with user extensions disabled and a virtual keyboard. It identified Calculator and Text Editor, paused for a simulated lock, resumed on unlock and returned no app after a minute of actual idle time.
- All 15 [Mac jobs](https://github.com/A-K-6/time-left/actions/runs/50875254738) passed. Three jobs initially received no hosted runner. Retried just the unassigned jobs, with the same commit and artifacts. Checks included a fresh install, upgrades from 0.8.0, 0.9.0 and 0.9.2–0.9.10, native and universal packages, the launcher, three helpers and bundled runtimes. Inspected timer, settings, reminders, Devices and history views on Apple silicon and Intel. Both light and dark sets contained all eight views on each architecture. Height varied with the runner’s available display. The packages lack Developer ID signing and notarization.
- Reused the workflow archives downloaded during inspection when a repeat Mac transfer slowed. Rechecked the source workflow, commit, job results, artifact IDs, sizes and GitHub SHA-256 digests before staging. All seven native packages matched the inspected bytes. Checked the packaged companion scripts and manifests against the tagged source.

### Public downloads and updates

Downloaded all five APKs, four Linux packages, three Mac installers, three extension ZIPs and the [checksum file](https://github.com/A-K-6/time-left/releases/download/v0.9.11/SHA256SUMS.txt) anonymously. All 16 files matched staging. GitHub’s release metadata and file digests matched too. The tag and all 386 files and executable flags in the public source archive matched Git. The previous 17 releases and 194 assets were unchanged.

Checked the live release feed using packaged 0.9.10 and 0.9.11 code. The Android, Linux and Mac update checks offered 0.9.11 to 0.9.10 and suppressed an offer at 0.9.11.

### Website

The [Pages deployment](https://github.com/A-K-6/time-left/actions/runs/50891663330) succeeded on 2026-12-21 at 20:28:02 UTC. [The deployed commit](https://github.com/A-K-6/time-left/commit/b645e400b72ba0e881019bda88c53b24fe29e97d) has the same tree as the [published site directory](https://github.com/A-K-6/time-left/tree/9c209c505a5cd72e1687202e8d0d97c6134b32c7/site). All 44 served files matched byte for byte, including the three Android examples. The [live homepage](https://a-k-6.github.io/time-left/) also matched without a cache-busting query. All 28 external URLs responded, including the 16 release downloads.

Exercised the timer, presets, [Android setup link](https://a-k-6.github.io/time-left/#chrome-time), screen time FAQ and all 17 gallery views locally in Chromium at 320, 392, 768 and 1350 pixels wide. Checked the gallery and help without JavaScript at 320 and 1350 pixels. Neither mode required horizontal scrolling.

## Local checks

| Environment | Result |
| --- | --- |
| Linux, JDK 17, private Xvfb display with a window manager | 205 core and 179 desktop tests passed, zero skipped. The foreground, browser history, system history and workflow fixtures passed. The installed desktop history probe passed with disposable databases. |
| Android | 156 JVM and Compose tests passed with the UI suite enabled, zero skipped. The new service and toolbar tests ran on simulated APIs 33 and 35. The Android 15 emulator passed all 34 instrumentation checks. |
| Optional integrations | 45 browser companion tests and 4 GNOME tests passed. Nearby sync, simulated Bluetooth transport and the three-client linked-device test passed on isolated local Docker networks. The EDS calendar, panel notifications and XEmbed recovery checks passed. |
| Unsigned rehearsal | Both Android lints had zero errors and 20 warnings each on existing preferences and URI calls. The unsigned bundle, default APK and four processor APKs built. All split payload checks passed. The local upgrade rehearsals used the same debug signer for both app versions and the test APK. |

## Debug builds on disposable devices

Fresh x86_64 emulators only. The Chrome profiles had no signed-in account. Synthetic pages on a loopback server used different `.localhost` names, paths, query and fragment markers, links, an input and a decoy page element named `url_bar`. Checks included the visible report and the app’s private daily aggregates. The Chrome files contained a date, last save time and domain totals with empty app and screen fields. No raw address, path, query, page text or visit list appeared.

| Device | Observed |
| --- | --- |
| Android 15 phone, no supported Chrome | Upgrading 0.9.10 → 0.9.11 preserved the package identity, first install time, paused timer, Usage Access, app saving, reports and distraction marks. Saved day and controls matched byte for byte before the first launch. Chrome recording stayed off. The Digital Wellbeing shortcut and optional Firefox controls remained available. |
| Android 16 phone, Google Chrome 133.0.6943.137 | Cancel left setup off. Android enablement alone without in-app consent disabled itself. With both approvals, regular pages counted. Incognito, an unsubmitted address edit, a Chrome prompt and switching away added no time. A short visit appeared on the first review after returning. An app restart dropped the unconfirmed tail and resumed from fresh readings. Marking a sixth site in **Show all** changed the distracting subtotal. Stop disabled the service and kept the figures stable through another visit. |
| Android 16 tablet, Google Chrome 133.0.6943.137 | Regular navigation, Incognito, marks, screen lock and unlock passed. One domain stayed at 16,046 ms through the lock, then grew to 26,076 ms with fresh readings after unlock. Setting the emulator clock to 23:59 before navigation produced 58,055 ms before local midnight and 6,137 ms after it. Both dates displayed correctly. Deleting Chrome time cleared both dates and kept the mark. |
| Android 17 phone, Google Chrome 149.0.7827.5 | Declining Android access left setup paused. Granting it enabled regular visits. Incognito, the tab overview and a scrolled-away toolbar added no credit. Revoking in Android Settings stopped new writes. Cancelling Chrome deletion preserved the active service and totals. Confirming stopped it and deleted the totals. **Delete screen time data** stopped the service and cleared reports and settings. |

A second upgrade on Android 17 used the Firefox Android companion’s JavaScript with simulated browser APIs and the app’s real loopback listener. Sending a five-second visit twice counted it once. The upgrade preserved the saved day and controls byte for byte, including the listener choice, code and mark. A second five-second delivery with a retry brought the report to ten seconds. After switching sources, **Sites** showed six seconds for Chrome and ten for Firefox separately. Deleting Chrome retained Firefox’s ten seconds and its mark. A real Firefox installation was outside this check.

## Additional toolbar and language checks

| Device and Chrome version | Result |
| --- | --- |
| Android 16 phone, 133.0.6943.137 | With Persian selected, **New tab** alone yielded no entry. After choosing Share (اشتراک‌گذاری), two regular sites earned 4 and 10 seconds. An Incognito site earned none. On another phone the bookmark shortcut counted both before and after saving a bookmark. The [report](site/screenshots/0.9.11/phone-sites.png) showed 22 and 8 seconds, with 8 marked distracting. A private site was absent. Stopping kept both totals. Deletion removed the daily file. |
| Android 16 tablet, 133.0.6943.137 | With Share, the first domain earned 10 seconds. With the shortcut off, a regular site earned 26 seconds. A private site, an unsubmitted edit and switching away added nothing. Stop and cancelling deletion preserved the totals. Confirming removed them. |
| Android 17 tablet, 145.0.7632.218 | The in-place debug upgrade kept the paused timer, Usage Access and marked app with identical saved files. Chrome time stayed off. Cancelling the [disclosure](site/screenshots/0.9.11/chrome-setup.png) left consent unset. After opt-in, English Share and French Voice search worked across navigation. The report showed 30, 12 and 4 seconds. The private domain was absent. |
| Android 17 tablet, 149.0.7827.5 | Regular Share earned 12 seconds. With the shortcut hidden, the stock layout provided no positive signal and timing paused. Enabling Chromium’s experimental profile disc and sign-in button layout on the disposable tablet allowed a second regular site to earn 18 seconds with the shortcut off. Chrome exposed no Incognito badge on the private page, but the regular-tab control disappeared. The [report](site/screenshots/0.9.11/tablet-sites.png) showed just the two regular sites and a distracting subtotal of 18 seconds. No user needs to change experimental settings. |

## Chrome evidence and limits

The service accepts enabled, Google-signed `com.android.chrome` versions 133–160. The pinned certificate SHA-256 is `f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83`. Live checks covered the three versions above. Source inspection sampled 30 Chromium revisions across those milestones. It cannot cover every patch, device or experiment.

- A missing Incognito badge cannot identify a regular tab. The status icon, tab count and **New tab** shortcut can also appear in Incognito. Any detected Incognito indicator vetoes timing.
- The [older](https://github.com/chromium/chromium/blob/133.0.6943.137/chrome/browser/ui/android/toolbar/java/src/org/chromium/chrome/browser/toolbar/BaseButtonDataProvider.java) and [newer](https://github.com/chromium/chromium/blob/160.0.8195.60/chrome/browser/ui/android/toolbar/java/src/org/chromium/chrome/browser/toolbar/optional_button/BaseButtonDataProvider.java) base providers exclude Incognito unless a button opts in. Across the checked revisions [Share](https://github.com/chromium/chromium/blob/160.0.8195.60/chrome/android/java/src/org/chromium/chrome/browser/share/ShareButtonController.java), [Voice search](https://github.com/chromium/chromium/blob/160.0.8195.60/chrome/browser/ui/android/toolbar/java/src/org/chromium/chrome/browser/toolbar/VoiceToolbarButtonController.java), [Translate](https://github.com/chromium/chromium/blob/160.0.8195.60/chrome/browser/ui/android/toolbar/java/src/org/chromium/chrome/browser/toolbar/adaptive/TranslateToolbarButtonController.java) and [Bookmarks](https://github.com/chromium/chromium/blob/160.0.8195.60/chrome/browser/bookmarks/android/java/src/org/chromium/chrome/browser/bookmarks/AddToBookmarksToolbarButtonController.java#L153-L158) kept the guard. Match these labels only on the optional toolbar button. The separate tablet bookmark button appears in both modes. Listen to this page lacked a live comparison and is excluded.
- Some tablet layouts can confirm a regular tab without the shortcut. A visible, enabled reload control establishes the layout. In Chrome 133–136 the enabled [save offline button](https://github.com/chromium/chromium/blob/133.0.6943.137/chrome/browser/ui/android/omnibox/java/src/org/chromium/chrome/browser/omnibox/LocationBarMediator.java#L1225-L1235) was limited to regular tabs. [Chrome 137 introduced an exception](https://github.com/chromium/chromium/blob/137.0.7151.117/chrome/browser/ui/android/omnibox/java/src/org/chromium/chrome/browser/omnibox/LocationBarMediator.java#L1261-L1274). In 149–160, [Chrome hides its toolbar profile control in private tabs](https://github.com/chromium/chromium/blob/149.0.7827.5/chrome/browser/ui/android/toolbar/java/src/org/chromium/chrome/browser/toolbar/signin_button/SigninButtonCoordinator.java#L178-L192). Android omitted the outer container in the 149 test. Time Left checks for the clickable button inside Chrome’s native toolbar and never inspects its label, image or account. Other layouts need an eligible shortcut.
- The service checks a single focused, active application window on the default display. It requests Chrome window and focus events only, disables [accessibility caching and prefetch](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#setCacheEnabled(boolean)), and looks up specific native view IDs. The same positive signal must be present before and after looking up the address field. The service never requests the event source, walks the page or takes actions.
- Matching readings about two seconds apart earn time. A missing signal, navigation, a gap over four seconds, clock drift or a zone change ends a run. Recent confirmed time is saved in short batches. Very short changes can be missed, idle time can count, and process death can lose the last batch. Chrome can shorten displayed addresses. This is an estimate, with no Digital Wellbeing import or historical backfill.
- No physical phone, tablet, personal browser profile or signed-in Chrome account was used. Recheck both the controllers and regular versus private tabs before expanding support. [Android’s accessibility guidance and Google Play distribution requirements](docs/releasing.md#before-submission) need a separate review before any store submission.

### Checking translations

[ChromeShortcuts.kt](app/src/main/kotlin/dev/calendarquiet/usage/ChromeShortcuts.kt) uses exact English and translated labels from Chromium, with the [Chromium license](app/src/main/assets/licenses/Chromium.txt). For each tag below, read the XTB translations under [components/browser_ui/strings/android/translations](https://chromium.googlesource.com/chromium/src/+/refs/tags/160.0.8195.60/components/browser_ui/strings/android/translations/) for Share and [chrome/browser/ui/android/strings/translations](https://chromium.googlesource.com/chromium/src/+/refs/tags/160.0.8195.60/chrome/browser/ui/android/strings/translations/) for the others. Decode XML entities, keep punctuation and zero-width characters, add the English label and take the union across versions. The 4,860 files covered 81 locale variants per directory per tag.

| Shortcut label | XTB translation ID | Distinct labels |
| --- | --- | ---: |
| Share | `6527303717912515753` | 76 |
| Start voice search | `9070377983101773829` | 76 |
| Translate… | `4880127995492972015` | 74 |
| Bookmark this page | `3254409185687681395` | 80 |
| Edit Bookmark | `2149973817440762519` | 75 |

The 381 labels had no exact overlap with 547 distinct labels for New tab, New Incognito tab, Open in browser, Open in Chrome browser, Reading mode, Hide Reading mode and Listen to this page. The toolbar tests check every accepted label with and without a private indicator, plus unknown labels, lookalikes, version boundaries and changing controls. Other translated labels have source and simulated coverage only.

<details>
<summary>Chromium revisions checked</summary>

```text
133.0.6943.137  133.0.6943.138  134.0.6998.136  135.0.7049.113  136.0.7103.127
137.0.7151.117  138.0.7204.180  139.0.7258.160  140.0.7339.208  141.0.7390.123
142.0.7444.173  143.0.7499.194  144.0.7559.133  145.0.7632.161  146.0.7680.178
147.0.7727.138  148.0.7778.217  149.0.7827.5    149.0.7827.201  150.0.7871.189
151.0.7922.175  152.0.7977.84   153.0.8010.53   154.0.8037.127  155.0.8059.88
156.0.8078.81   157.0.8103.80   158.0.8127.125  159.0.8154.112  160.0.8195.60
```

</details>

## Reproduce

Use the [build prerequisites](README.md#build-and-test) and an isolated display. With a warm cache, run the local checks below. Robolectric also needs its instrumented Android SDKs. Follow the [release guide](docs/releasing.md) for a separate unsigned rehearsal and obtain approval before any signing, including debug signing.

```sh
scripts/check.py --all --offline
python3 -IB scripts/test_foreground.py
./gradlew --offline :desktop:installDist
python3 -IB scripts/check-system-history.py
./gradlew --offline -PtimeLeftUiTests=true :app:testDebugUnitTest --rerun
node --test browser-extension/tests/*.mjs scripts/test_gnome.mjs
scripts/check-linked-devices.sh
```

1. Use new disposable phones and a tablet. Start with a locally debug-signed 0.9.10 APK and synthetic activity. Save app time, pause a timer and mark a row. On another profile, enable the optional Firefox listener and send a synthetic visit twice. Update in place using the same debug signer. Check settings, marks, the original day, the app ID and the install time. Run the [Android instrumentation procedure](VERIFICATION_0.9.9.md#reproduce) separately.
2. With no Usage Access, open **Progress → Screen time → Review → Sites**. Cancel setup and check that Android Settings did not open. Test enabling the service in Android without consenting in Time Left. It must turn itself off. Then use **Manage** to agree, decline the Android prompt, return and finally grant access. Leave access off if the OS restricts it.
3. Use a disposable Chrome profile with Share, Voice search, Translate or Add to bookmarks and a local test server with request logging disabled. Navigate between two synthetic domains and stay at least ten seconds on each. Check the per-domain report, marks and the separate screen total. Repeat with a third domain in Incognito, an unsubmitted edit, the **New tab** shortcut, a hidden toolbar, a lock and another foreground app. Compare totals after each interruption. Confirm only subsequent ordinary browsing resumes. Repeat with a non-English toolbar. On tablets, turn off the shortcut and check an eligible layout and a layout with no positive signal. Never collect raw events or window dumps as evidence.
4. On the tablet, set the clock just before local midnight before opening a fresh domain. Check each date. Restart the app during a visit and confirm no elapsed gap is replayed. Revoke in Android, stop in Manage, test deletion with and without confirmation, and verify old Firefox reports and marks survive Chrome-only deletion. The core [storage tests](core/src/test/kotlin/dev/calendarquiet/core/LocalSiteTimeTest.kt) also check outgoing bytes across opt-in and restart, failed settings writes, retention, damaged days and stale writes after deletion.
