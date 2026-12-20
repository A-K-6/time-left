# Time Left 0.9.0 delivery plan

## Starting point

Public main and Latest were at 9e428c3 (v0.8.0, Android code 15 and desktop 0.4.0). The integration branch fast-forwarded through 28fc2bc, 83ccb31 and the b211f26 calendar editor to the local Mac preview 33ed19c (0.4.3, build 7). Preserve the whole chain, including source selection, refresh on change, provider review, drag-copy, group moves and local undo.

## Ownership and acceptance

Prioritize cross-device correctness and recovery, then responsiveness, calendar safety and everyday controls. Three independent implementation workstreams covered transport, replica correctness and Android interaction. Integration owned desktop work, platform persistence, acceptance, compatibility and distribution. Every integration used the same preview ancestry.

| Area | Work | Evidence required |
| --- | --- | --- |
| Connectivity | Direct pairing, authenticated reconnect, latency, trust and disable behavior | Isolated TLS runs, blocked multicast and actual V1 interoperability, timing distribution |
| Shared state | Offline conflicts, independent preferences, timer correctness and progress | Convergence after replay, restart, skew and partition, one receipt per focus |
| Android experience | Today, focus controls, tablet layout, accessible device management | Android builds, lint, focused checks, rendered phone and wide layouts where possible |
| Integration | Desktop experience, local storage, calendar regression, platform adapters, benchmarks, release | Real pointer and keyboard tests, synthetic calendars, upgrade checks, scoped package inspection, verified downloads |

Keep the sync payload allowlist. No new history collection, cloud dependency or automatic installation. Risks include delayed writes being mistaken for saved changes, lost approvals, stale calendar reads, legacy protocol regressions and confusing initial setup. Keep distribution versions independent of the wire version. Keep the existing stable release in place if essential acceptance is missing.

## Framework decision

Retain Swing, FlatLaf, MigLayout and the packaged JDK 17. The existing grid supports pointer capture, keyboard commands and accessibility through native controls. EventKit, Evolution Data Server, tray, focus, window lifecycle and two-architecture packaging are integrated. Moving the calendar to Compose Multiplatform would require new gesture, text, accessibility, packaging and startup validation. Sharing Android components would help consistency but provides no measured improvement in these paths. Share domain rules now and revisit with a measured prototype only if the existing toolkit limits a specific interaction.

## Checkpoints (UTC)

- 2026-12-19 23:15 · Recorded a twelve-hour ceiling and a feature freeze by 08:15 UTC on December 20. Confirmed clean worktrees, remote history and local preview ancestry.
- 23:18 · Baseline on 33ed19c passed 90 core and 57 desktop cases, including real input under Xvfb. Android debug, optimized release, instrumentation compilation and debug lint passed with 31 warnings. Two-bridge Docker scenarios passed. Saved unmodified binaries for comparison.
- 23:23 · The first clean Android test stopped after 17 checks. The provider test had no read permission. Granted it in the disposable test setup and passed all 21 baseline checks.
- 23:34 · Integrated independent changes to the replica, Android Today and TL1. Wired both platforms to signal local edits after commit. Kept the TL1 frame format.
- 23:49 · Two emulators found a lost offline indicator after process death and different displayed seconds. Persisted confirmation per peer and unified the countdown boundary. Repeated the handoff and completion checks.
- 2026-12-20 00:11 · Recovered a shared focus after a Linux process interruption during a session with an Android tablet. Reconnection preserved the pairing and did not add a second credit.
- 00:32 · Integrated calendar recovery, search, native colors, lazy desktop editor, Android month grouping and two-pane layouts. Passed 123 core and 76 desktop tests plus 25 Android assertions.
- 00:48 · An initial [Mac installation run](https://github.com/A-K-6/time-left/actions/runs/50561061365) verified the package path and installed window on both architectures. Rebuild the installer for the exact tag commit.
- 00:58 · Froze features for acceptance. Kept stable unchanged because real network, device power management and live calendar checks were still open.
- 01:00 · The production-signed upgrade from the shipped Android APK preserved the paused session, presets, progress and an existing pairing. Both Linux packages opened the migrated profile.
- 01:09 · Rechecked the fix for a missing desktop recovery warning reproduced on launch. Passed 124 core and 78 desktop tests, including all real-input tests. Interrupting a pairing required fresh approval. Both test clients stopped transmitting after sync was disabled.
- 01:22 · Published the [release candidate](https://github.com/A-K-6/time-left/releases/tag/v0.9.0-rc.1) from 221df1f.
- 10:51 · Timer sync and calendar editing passed the owner’s checks. Proceed with 0.9.0 on all three platforms. Keep the candidate’s application code and document the remaining field checks separately.

See [verification](VERIFICATION_0.9.0.md) for test coverage and limitations. The [stable release](https://github.com/A-K-6/time-left/releases/tag/v0.9.0) identifies the distribution commit, Mac workflow and downloads.
