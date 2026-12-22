# Release Time Left

## Stable GitHub release from a reviewed commit

Run `scripts/release.py` for a local, read-only checklist. One session owns the release, downloads and website. Get explicit permission for the relevant pushes, hosted jobs, signing, tag, publication and deployment. One instruction can cover several actions. Store submission and notarization are separate.

### 1. Prepare once

Freeze a clean commit with matching versions and final `RELEASE_<version>_NOTES.md`. Use full links to the intended tag. Check the [Linux setup](../README.md#build-and-test) and run `scripts/release.py prepare`. Add `--offline` with a warm cache. This reruns local suites under Xvfb and Openbox, checks lints and ABI splits, and builds the distribution, probes, unsigned AAB and five APKs. A dirty rehearsal stays in `artifacts/release/local` and cannot advance.

In parallel, reuse or run **Check Linux release** and **Check macOS release** for this commit. For Mac set `tag=source` and `sha256` to the full commit ID. This includes ad hoc signing. Use successful source runs only. Retry failed jobs after diagnosing failures. A queue timeout gives no test result.

**Test direct upgrades from 0.9.9 onward.** Keep older downloads available. Use the scenarios in older checklists on the candidate. Do not install deprecated versions.

### 2. Stage and review together

```sh
scripts/release.py stage --linux "$LINUX_RUN" --macos "$MAC_RUN" --sign "$KEYSTORE"
```

Use numeric run IDs and an external single-key Android keystore. Enter passwords at prompts. The main implementer is `pm`. Add `--writer ID` for each additional implementer. Staging prints the candidate ID and puts 15 packages plus checksums in `artifacts/release/<commit>/packages`. Share this ID, the packages and the following evidence with one independent reviewer.

- **Android** — verify the signer, SDK, ABIs and signed upgrade. With debug signing authorized, run instrumentation on a disposable device. Cover the [calendar](../VERIFICATION_0.9.12.md), [Chrome](../VERIFICATION_0.9.11.md#reproduce), [reminders](../VERIFICATION_0.9.9.md#reproduce), [alarms and widgets](../VERIFICATION_0.9.1.md#reproduce).
- **Mac and Linux** — check both CPUs, installer and upgrade results, [installed calendar](desktop-calendar-editing.md#installed-calendar), [Mac history](../VERIFICATION_0.9.8.md#reproduce) and [integration](../VERIFICATION_0.9.7.md#reproduce). Record [native input, VoiceOver and EventKit](desktop-calendar-editing.md#native-mac-acceptance) separately.
- **Companions** — inspect permissions and [browser history](../VERIFICATION_0.9.10.md#reproduce). Run `node --test browser-extension/tests/*.mjs` and `scripts/check-linked-devices.sh` with Docker and the Temurin 17 JRE image.

Record the returned verdict once. Use concrete findings or evidence paths.

```sh
scripts/release.py review approve --by "$REVIEWER" --at "$CANDIDATE" \
  --android "$ANDROID" --macos "$MAC" --linux "$LINUX" --companions "$COMPANIONS"
```

Use `reject` for defects or `blocked` for missing checks, naming the affected areas. `scripts/release.py review` shows the ID and open findings. Batch fixes, recheck affected paths and have the same reviewer confirm the new candidate. Changes to source, run IDs or bytes invalidate approval. Keep the private records under `artifacts/release`. They track evidence without authenticating people or granting permission.

### 3. Publish and close

After approval, create the exact tag at the reviewed commit. Run `scripts/release.py publish --confirm-tag "$TAG"`. It rechecks local QA, package bytes and the remote tag, creates the release, then downloads and compares every file anonymously. If the release exists and downloads fail, retry only `scripts/release.py verify`.

Follow [website and downloads](#website-and-downloads) for the approved Pages deployment. Run `scripts/release.py site` to verify the live release notes and download links. Report GitHub and the website separately, including the commit, tag, run IDs, hashes, checks and gaps. Preserve published bytes and tags. Fix regressions in a higher version. [Retire extra checkouts](workspaces.md) only if used.

## Manual Android build and verification

Use JDK 17, Android SDK platform 36 and Build Tools 35.0.0. The Gradle Wrapper pins Gradle 8.14.8 and checks the distribution checksum. Build the release from a clean checkout.

```sh
./gradlew :core:test :app:lintRelease :app:bundleRelease :app:assembleRelease
```

| Output | Path |
| --- | --- |
| Unsigned Android App Bundle for Google Play | `app/build/outputs/bundle/release/app-release.aab` |
| Unsigned APK for direct distribution or stores that accept APKs | `app/build/outputs/apk/release/app-release-unsigned.apk` |

The published Android app uses `dev.calendarquiet` and version `0.9.12` (code `29`). It targets API 36 and runs on Android 13 and later. Check whether the previously distributed package ID is eligible for your store account before committing to that ID and signing identity. Use a higher version code for subsequent releases. [Android package verification](https://developer.android.com/developer-verification/guides/pdf-guides/pdc-guide.pdf) · [Google Play target API requirements](https://support.google.com/googleplay/android-developer/answer/11926878)

The [0.9.11 release](../RELEASE_0.9.11_NOTES.md) used Android code 28, Mac build 20 and Debian 0.9.11-1. Keep the existing app and bundle IDs. For [0.9.12](../RELEASE_0.9.12_NOTES.md), check Android code 29, Mac short version 0.9.12 with build 21 and installer version 0.9.12.21, and Debian 0.9.12-1. Compare all APKs with the previous signer and both Linux formats on each architecture with the local JARs. Inspect the launcher, three helpers and both native Mac render sets.

Upgrade from the previous release with a paused focus and a subset of calendars selected. Check the same remaining time, timer identity and filter after reopening. Exercise touch copy in tablet split view, Option/Alt-drag, local Undo and focus from a selected event. Also check browser selection and clearing, reporting and sharing, reminders and quiet startup. Keep public downloads on the published release until a new one is approved.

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

GitHub Pages serves the root of `gh-pages`. With deployment approval and the reviewed site changes committed on main, run `git subtree push --prefix=site https://github.com/A-K-6/time-left.git gh-pages`. After Pages finishes, run `scripts/release.py site`. Also inspect the version label, sizes, guides and screenshots on [the public page](https://a-k-6.github.io/time-left/).
