# Time Left 0.9.0 delivery plan

## Starting point

Public main and Latest were at 9e428c3 (v0.8.0, Android code 15 and desktop 0.4.0). The integration branch fast-forwarded through 28fc2bc, 83ccb31 and the b211f26 calendar editor to the local Mac preview 33ed19c (0.4.3, build 7). Preserve the whole chain, including source selection, refresh on change, provider review, drag-copy, group moves and local undo.

## Ownership and acceptance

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
