# Release Time Left

## Stable GitHub release from a reviewed commit

Use the [development setup](../README.md#build-and-test) on Linux with Xvfb and Openbox. Review Android version/code, desktop version, Mac plist version/build and release notes together. Keep published tags and assets intact. This workflow creates a **new** stable release.

The PM coordinates the [delivery record](delivery.md). Set `ITEM` to its name. Include `android`, `macos`, `linux` and `companions` in the plan alongside feature teams. Cover privacy, upgrades, versions and removal as well as the new behavior. Obtain source QA before promotion. Remote jobs, signing, pushes, tagging, publication and deployment each need explicit authority for their scope. One instruction can authorize several of them.

Before freezing the release commit, finalize the candidate wording in the versioned release notes and replace repository-relative links there with full links to that release tag. The publication command uses the file verbatim. Repeat preparation and approved source checks on the final commit.

```sh
scripts/release.py                  # local plan only, no network or writes
scripts/release.py prepare          # add --offline with a warm release cache
```

Preparation reruns core and desktop suites including gestures, rejects skipped tests, compiles Android instrumentation, runs both lints, builds the desktop distribution, probes, unsigned AAB and five direct APKs. It saves the default APK before the separate split build and compares payloads. Find outputs under `artifacts/release/<commit>/unsigned`. A dirty rehearsal uses `local` and cannot advance. To repeat preparation, move the previous output directory aside first.

**0.9.9 is the earliest release used for routine direct upgrade tests.** Direct upgrades from earlier releases are deprecated. Keep their published downloads available. Run the regression scenarios in the linked verification checklists below against the current candidate. The checklist links do not require installing those older releases.

1. With approval, start both existing GitHub Actions workflows on that same commit while local preparation runs. Reuse successful runs when available. Choose **Check Linux release** (both CPUs) and **Check macOS release** with `tag=source` and `sha256` set to the full commit ID. The Mac workflow ad hoc signs helpers and tests both architectures. Local Mac builds reuse checksum-verified runtimes under the user cache. Published-PKG repackaging runs cannot substitute for source runs.
2. Run `node --test browser-extension/tests/*.mjs` and `scripts/check-linked-devices.sh` (Docker with the Temurin 17 JRE image). Run the [Android Chrome checks](../VERIFICATION_0.9.11.md#reproduce), [browser history checks](../VERIFICATION_0.9.10.md#reproduce), [event reminder checks](../VERIFICATION_0.9.9.md#reproduce), [Mac history checks](../VERIFICATION_0.9.8.md#reproduce), [integration checks](../VERIFICATION_0.9.7.md#reproduce) and [device checklist](../VERIFICATION_0.9.1.md#reproduce). With debug signing authorized, build `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest`. Run instrumentation on a disposable device. Test real upgrade, alarms, widget and calendar behavior. Record missing coverage.
3. For approved signing, authenticate GitHub CLI outside the checkout. Supply numeric run IDs and an external single-key Android keystore. Enter passwords at the tool prompts. This downloads seven native packages, builds three companion ZIPs, signs the five verified APKs, checks the pinned certificate and alignment and writes `packages/SHA256SUMS.txt`. Review the files, versions, SDK levels and native-code lists. Test the signed upgrade before publication.

```sh
scripts/release.py stage --linux "$LINUX_RUN" --macos "$MAC_RUN" --sign "$KEYSTORE"
```

4. Staging changes the candidate. Get a fresh token with `scripts/delivery.py candidate "$ITEM"`. Send it with the signed installers, package checksums and test matrix to independent QA. Record [each verdict](delivery.md#4-ask-independent-qa-to-try-to-break-it) for this candidate. Recheck Android signing and upgrades, both desktop architectures and companion permissions. A rejection or missing required environment blocks publication until retested.
5. Run the release gate. After approval to tag and publish, create the reviewed tag and set `TAG` to that exact tag. Publication repeats the QA and staged file checks, requires a clean tree and verifies the remote tag points to HEAD. It creates a GitHub release with the versioned notes and checks anonymous downloads against local bytes. If verification fails after creation, inspect the published release and retry only verification. Store submission, notarization and Pages remain separate.

```sh
scripts/delivery.py gate "$ITEM" --release
scripts/release.py publish --delivery "$ITEM" --confirm-tag "$TAG"
scripts/release.py verify           # repeat download checks only
```

Record the commit, tag, build and workflow IDs, package hashes, upgrade results, coverage gaps and public checks in the version's verification notes. On a regression, stop further promotion, identify affected users and preserve the original downloads and evidence. Plan a corrected higher version with a new QA decision. Never replace published bytes or silently move a tag. Finish [workspace closeout](workspaces.md) after verification.

### Calendar verification

The source workflows run the [installed calendar checks](desktop-calendar-editing.md#installed-calendar) on both Linux architectures and on Intel and Apple silicon Macs after upgrading from 0.9.11. The tests use a synthetic source and temporary profile. Review the calendar step on each runner, including any failures or cancellations. Record [native input, VoiceOver and EventKit checks](desktop-calendar-editing.md#native-mac-acceptance) separately. A local review can qualify the source for authorized workflow runs while native acceptance remains open.

## Manual Android build and verification

Use JDK 17, Android SDK platform 36 and Build Tools 35.0.0. The Gradle Wrapper pins Gradle 8.14.8 and checks the distribution checksum. Build the release from a clean checkout.

```sh
./gradlew :core:test :app:lintRelease :app:bundleRelease :app:assembleRelease
```

| Output | Path |
| --- | --- |
| Unsigned Android App Bundle for Google Play | `app/build/outputs/bundle/release/app-release.aab` |
| Unsigned APK for direct distribution or stores that accept APKs | `app/build/outputs/apk/release/app-release-unsigned.apk` |

The published Android app uses `dev.calendarquiet` and version `0.9.11` (code `28`). It targets API 36 and runs on Android 13 and later. Check whether the previously distributed package ID is eligible for your store account before committing to that ID and signing identity. Use a higher version code for subsequent releases. [Android package verification](https://developer.android.com/developer-verification/guides/pdf-guides/pdc-guide.pdf) · [Google Play target API requirements](https://support.google.com/googleplay/android-developer/answer/11926878)

The [0.9.11 release](../RELEASE_0.9.11_NOTES.md) used Android code 28, Mac build 20 and Debian 0.9.11-1. Keep the existing app and bundle IDs. For [0.9.12](../RELEASE_0.9.12_NOTES.md), check Android code 29, Mac short version 0.9.12 with build 21 and installer version 0.9.12.21, and Debian 0.9.12-1. Compare all APKs with the previous signer and both Linux formats on each architecture with the local JARs. Inspect the launcher, three helpers and both native Mac render sets.

Upgrade from 0.9.11 with a paused focus and a subset of calendars selected. Check the same remaining time, timer identity and filter after reopening. Exercise touch copy in tablet split view, Option/Alt-drag, local Undo and focus from a selected event. Also check browser selection and clearing, reporting and sharing, reminders and quiet startup. Keep public downloads on the published release until a new one is approved.

## Standalone APKs by processor

For 0.9.1 use the [packaging revision](https://github.com/A-K-6/time-left/tree/85c4a80fcb51251d94ad3fe73349f4364b1f398e). For direct downloads, keep the default APK from the build above. Copy it out of the Gradle output directory before enabling [ABI splits](https://developer.android.com/build/configure-apk-splits). Run this step separately from the app bundle build because the Android Gradle plugin applies splits to the entire module.

```sh
mkdir -p artifacts/android
apk=app/build/outputs/apk/release
cp "$apk/app-release-unsigned.apk" artifacts/android/
./gradlew :app:assembleRelease -PtimeLeftAbiSplits=true
scripts/check-android-abis.sh artifacts/android/app-release-unsigned.apk
cp "$apk"/app-*-release-unsigned.apk artifacts/android/
```

The check compares each entry with the default APK. Each of `arm64-v8a`, `armeabi-v7a`, `x86` and `x86_64` keeps only its own native libraries. The universal build must include all four. Keep the same application ID, release code and signing key for these direct-download alternatives. Use the regular app bundle for Google Play.

Sign the default APK and each of the four standalone APKs outside the checkout. Verify each file with `apksigner verify --verbose --print-certs`, `zipalign -c -P 16 4` and `aapt2 dump badging`. Compare the signer with the previous release, then check the version, SDK levels and native-code list.

## Sign the store builds

- In Android Studio, use **Build → Generate Signed Bundle / APK**. For Google Play, sign the bundle with the upload key and enroll in Play App Signing. For stores that accept APKs, sign the APK with the production app-signing key.
- Decide how stores should share the app-signing identity before the first upload. To allow updates across stores using the same package, use the same app-signing key across those stores. If selecting that route, supply your own app-signing key during Play App Signing setup and keep a separate upload key.
- Store production and upload keystores, recovery copies and passwords outside the repository. The app packages the project and dependency license notices.
- Earlier Time Left previews were signed with a development key. When the production signing certificate differs, a preview user must uninstall the development build before installing the store build. Uninstalling clears local rules, timers and focus progress.

See [Android app signing](https://developer.android.com/studio/publish/app-signing) for supported signing and verification tools.

## Before submission

- Review the Accessibility service as a distribution risk. [Android’s guidance](https://developer.android.com/guide/topics/ui/accessibility/service) reserves this API for helping people with disabilities. Chrome time is a general time estimate. Keep `isAccessibilityTool=false`. Reassess narrower alternatives and document why Usage Access and Digital Wellbeing cannot supply domains. Never bypass [Android restricted settings](https://support.google.com/android/answer/12623953?hl=en).
- For Google Play, review the [sensitive permissions policy](https://support.google.com/googleplay/android-developer/answer/16558241?hl=en) and [AccessibilityService declaration](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en). Document the feature in the listing, complete the declaration and provide a demonstration video showing the separate in-app disclosure, decline and consent paths, Android enablement and the feature in use. Verify explicit consent, revocation and deletion on the exact build. Distribution approval remains unresolved.

- Choose a support contact, use it on the store listing, and publish the included [privacy policy](../app/src/main/res/raw/privacy_policy.txt) at a public URL with the contact listed directly on the page. Add the URL to Play Console. The policy is also available under **Setup → Privacy policy**. [Google Play User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311)
- Complete Data safety for the exact build you submit. Time Left processes calendar and notification data on the device, contains no analytics and uses the Internet permission for optional device sync, the local browser companion and GitHub update checks. Include opt-in sharing of app and site summaries in the review. Review the shared fields in the [pairing guide](nearby-devices.md). Google Play distinguishes on-device processing from collection that transmits data off the device. [Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469)
- Prepare the store listing, screenshots, contact information and content rating. Use synthetic calendar data for screenshots. Upload the signed bundle to a Play testing track and check installation, upgrade, permission disclosures, alarms, notification snoozing and widgets on actual devices.
- Verify the legal registration location is supported for the store account and review which account details are published. [Supported Google Play locations](https://support.google.com/googleplay/android-developer/answer/9306917) · [Developer account details](https://support.google.com/googleplay/android-developer/answer/13628312)
- Personal Play developer accounts created after November 13, 2023 need a closed test with at least 12 opted-in testers for 14 consecutive days before applying for production access. [Testing requirements](https://support.google.com/googleplay/android-developer/answer/14151465)

## Website and downloads

Keep the platform versions, file sizes, filenames and upgrade notes in the root README, release notes and `site/index.html` aligned with the published GitHub release. Check each link anonymously and confirm the tag points to the app source. Record the packaging revision separately when adding builds after publication.

Keep `time-left-<version>.apk`, `time-left-macos.pkg`, `time-left_<version>-1_amd64.deb` and `time-left-linux-x86_64.tar.gz` for existing update checks and saved links. Name additional Android files `time-left-<version>-<abi>.apk`. Use the [desktop build instructions](../desktop/README.md#run-and-build-from-source) for the other installers. Include all downloadable packages in `SHA256SUMS.txt` and verify their published bytes against it.

GitHub Pages serves the root of `gh-pages`. To publish the committed website from the repository root on main, run `git subtree push --prefix=site https://github.com/A-K-6/time-left.git gh-pages`. Check [the public page](https://a-k-6.github.io/time-left/) after deployment.
