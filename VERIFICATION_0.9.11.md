# Time Left 0.9.11 local verification

Local candidate based on `bdaa607ca7c54213fe4663e7c91cccf7045db6cf`, the verified 0.9.10 source and documentation. Android code 28, Mac build 20. [Setup](docs/screen-time.md#android) · [Candidate notes](RELEASE_0.9.11_NOTES.md) · [Release gates](docs/releasing.md)

## What ran

| Environment | Result |
| --- | --- |
| Linux, JDK 17, private Xvfb display with a window manager | 205 core and 179 desktop tests passed, zero skipped. The foreground, browser history, system history and workflow fixtures passed. The installed desktop history probe passed with disposable databases. |
| Android | 144 JVM and Compose tests passed with the UI suite enabled, zero skipped. The new service and toolbar tests ran on simulated APIs 33 and 35. The Android 15 emulator passed all 34 instrumentation checks. |
| Optional integrations | 45 browser companion tests and 4 GNOME tests passed. The three-client linked-device test passed on isolated local Docker networks. |
| Local preparation | Both Android lints had zero errors and 20 warnings each on existing preferences and URI calls. The unsigned bundle, default APK and four processor APKs built. All split payload checks passed. The two app versions and test APK used the same local debug certificate for device checks. |

## Disposable devices

Fresh x86_64 emulators only. The Chrome profiles had no signed-in account. Synthetic pages on a loopback server used different `.localhost` names, paths, query and fragment markers, links, an input and a decoy page element named `url_bar`. Checks included the visible report and the app’s private daily aggregates. The Chrome files contained a date, last save time and domain totals with empty app and screen fields. No raw address, path, query, page text or visit list appeared.

| Device | Observed |
| --- | --- |
| Android 15 phone, no supported Chrome | Upgrading 0.9.10 → 0.9.11 preserved the package identity, first install time, paused timer, Usage Access, app saving, reports and distraction marks. Saved day and controls matched byte for byte before the first launch. Chrome recording stayed off. The Digital Wellbeing shortcut and optional Firefox controls remained available. |
| Android 16 phone, Google Chrome 133.0.6943.137 | Cancel left setup off. Android enablement alone without in-app consent disabled itself. With both approvals, regular pages counted. Incognito, an unsubmitted address edit, a Chrome prompt and switching away added no time. A short visit appeared on the first review after returning. An app restart dropped the unconfirmed tail and resumed from fresh readings. Marking a sixth site in **Show all** changed the distracting subtotal. Stop disabled the service and kept the figures stable through another visit. |
| Android 16 tablet, Google Chrome 133.0.6943.137 | Regular navigation, Incognito, marks, screen lock and unlock passed. One domain stayed at 16,046 ms through the lock, then grew to 26,076 ms with fresh readings after unlock. Setting the emulator clock to 23:59 before navigation produced 58,055 ms before local midnight and 6,137 ms after it. Both dates displayed correctly. Deleting Chrome time cleared both dates and kept the mark. |
| Android 17 phone, Google Chrome 149.0.7827.5 | Declining Android access left setup paused. Granting it enabled regular visits. Incognito, the tab overview and a scrolled-away toolbar added no credit. Revoking in Android Settings stopped new writes. Cancelling Chrome deletion preserved the active service and totals. Confirming stopped it and deleted the totals. **Delete screen time data** stopped the service and cleared reports and settings. |

A second upgrade on Android 17 used the Firefox Android companion’s JavaScript with simulated browser APIs and the app’s real loopback listener. Sending a five-second visit twice counted it once. The upgrade preserved the saved day and controls byte for byte, including the listener choice, code and mark. A second five-second delivery with a retry brought the report to ten seconds. After switching sources, **Sites** showed six seconds for Chrome and ten for Firefox separately. Deleting Chrome retained Firefox’s ten seconds and its mark. A real Firefox installation was outside this check.

## Chrome evidence and limits

The service accepts only Google-signed `com.android.chrome` in the reviewed major range 133–160. The two installed APKs had signing certificate SHA-256 `f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83`. Live checks covered the two builds above. Other milestones have source evidence only.

- A missing Incognito badge cannot identify a regular tab. Chrome 149 exposed no badge in the tested private tab. Its status icon was still visible, as was the tablet’s. **New tab** can also appear in both modes.
- The English **Share**, **Start voice search** and **Translate…** shortcuts disappeared in Incognito. Chromium’s [older](https://github.com/chromium/chromium/blob/133.0.6943.137/chrome/browser/ui/android/toolbar/java/src/org/chromium/chrome/browser/toolbar/BaseButtonDataProvider.java) and [newer](https://github.com/chromium/chromium/blob/160.0.8195.60/chrome/browser/ui/android/toolbar/java/src/org/chromium/chrome/browser/toolbar/optional_button/BaseButtonDataProvider.java) base providers exclude Incognito unless a button opts in. The [Share](https://github.com/chromium/chromium/blob/160.0.8195.60/chrome/android/java/src/org/chromium/chrome/browser/share/ShareButtonController.java), [Voice](https://github.com/chromium/chromium/blob/160.0.8195.60/chrome/browser/ui/android/toolbar/java/src/org/chromium/chrome/browser/toolbar/VoiceToolbarButtonController.java) and [Translate](https://github.com/chromium/chromium/blob/160.0.8195.60/chrome/browser/ui/android/toolbar/java/src/org/chromium/chrome/browser/toolbar/adaptive/TranslateToolbarButtonController.java) controllers called that guard without opting in. Checked these four files at one [Android stable tag](https://chromiumdash.appspot.com/releases?platform=Android) per major and the two emulator tags, 30 revisions in total.
- The service checks a single focused, active application window on the default display. It requests Chrome window and focus events only, disables [accessibility caching and prefetch](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#setCacheEnabled(boolean)), and looks up specific native view IDs. An eligible button must be present before and after the address field lookup. The service never requests the event source, walks the page or takes actions.
- Matching readings about two seconds apart earn time. A missing signal, navigation, a gap over four seconds, clock drift or a zone change ends a run. Recent confirmed time is saved in short batches. Very short changes can be missed, idle time can count, and a process death can lose the last batch. Chrome can shorten displayed addresses. This is an estimate, with no Digital Wellbeing import or historical backfill.
- Device checks used English toolbars and local HTTP pages. Other languages, toolbar experiments and other browser packages have no runtime validation. Unrecognized controls pause timing. Recheck both the provider code and regular versus private tabs before expanding support. No physical device, production-signed upgrade, native Mac build, remote workflow, store review or deployment was part of this candidate.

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
3. Use a disposable Chrome profile with a supported shortcut and a local test server with request logging disabled. Navigate between two synthetic domains and stay at least ten seconds on each. Check the per-domain report, marks and the separate screen total. Repeat with a third domain in Incognito, an unsubmitted edit, the **New tab** shortcut, a hidden toolbar, a lock and another foreground app. Compare totals after each interruption. Confirm only subsequent ordinary browsing resumes. Never collect raw events or window dumps as evidence.
4. On the tablet, set the clock just before local midnight before opening a fresh domain. Check each date. Restart the app during a visit and confirm no elapsed gap is replayed. Revoke in Android, stop in Manage, test deletion with and without confirmation, and verify old Firefox reports and marks survive Chrome-only deletion. The core [storage tests](core/src/test/kotlin/dev/calendarquiet/core/LocalSiteTimeTest.kt) also check outgoing bytes across opt-in and restart, failed settings writes, retention, damaged days and stale writes after deletion.
