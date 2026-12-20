# Next for Time Left

## Before stable 0.9

1. Run the [physical acceptance checklist](VERIFICATION_0.9.0.md) on personal test devices and disposable calendars. In particular, verify Mac permission prompts, saves and guest review, Android QR capture, background survival, and Wi-Fi roaming. Record device and OS versions, observed delays, duplicate alerts and any failures.
2. Repeat a workday on battery with local sync off, on with no peers, and on with paired peers. Record wakeups, idle energy and missed deadlines. Investigate the observed Android CPU and memory tradeoffs before promising efficiency gains.
3. Keep the existing signing identity. Advance Android’s code and the Mac build number past the last distributed candidate. Rebuild, verify checksums, test candidate-to-stable upgrades and check the public feed. Decide whether to distribute a Developer ID signed and notarized Mac installer.

## Reliability beyond 0.9

- Test reconnection after both endpoints move on networks that suppress multicast. Keep identity approval mandatory. Consider a fresh authenticated address exchange for existing peers before expanding the transport.
- Measure real conflicts outside the 30-day receipt window. Consider an explicitly negotiated protocol for longer-lived deduplication or richer ordering only if the current bounds cause loss. Maintain a TL1 compatibility suite.
- Compare a suspend-aware native desktop duration clock with the current saved wall deadline. Require tests across reboot, sleep, system clock corrections and offline handoffs.
- Keep provider-specific writes reviewable. Improve recovery when a provider accepts a change and the subsequent read is unavailable. Characterize Apple Calendar to Google delays separately from local refresh.

## A shared daily allowance

This is a proposal. Version 0.9 adds no usage tracker, background app observer, restriction permission or usage history to nearby sync. Existing reports read OS history on request.

**Start with awareness.** Let people define categories and assign apps locally. Compare planned blocks, completed focuses and available actual-use totals for a selected day. A planned block and a running focus are intentions. Neither proves which app was used. Show unknown coverage explicitly. Never infer zero use from an empty or inaccessible source.

**Resolve the time model before sharing.** Choose a budget time zone, a reset at local midnight and a clear rule for travel. Split intervals at civil-day boundaries, including 23- and 25-hour days. For an attention budget, count the union of attended intervals in a category. Ten overlapping minutes on two devices use ten minutes. If only totals exist, show a lower and upper bound, since overlap cannot be reconstructed. Do not enforce a limit based on an estimate.

**Make sharing a separate choice.** First test with synthetic intervals. A later proposal could exchange a short-lived daily bitmap of occupied minute buckets by category, device and policy version. Keep app mappings, window titles, URLs and source logs on the originating device. Even categories and times of activity are sensitive. Require a separate scope, a preview, explicit approval on participating devices, a retention limit and a deletion and revocation path. Keep this data out of TL1. Compare coarser summaries against their privacy cost and lost overlap accuracy.

Use per-device replacements with monotonic revisions so corrections do not double count. Combine the latest authorized contributions and reconcile after reconnect. A phone and laptop can both spend the same remaining allowance while offline. Show the last confirmed time, unreported peers and a provisional balance. Avoid promising a strict offline cap. If strict accounting is needed later, evaluate preallocated per-device allowances and the cost of stranding unused minutes.

**Increase intervention gradually.** Add a user-selected reminder threshold, then a short pause and an explicit time-limited override. Show extensions, offer an immediate escape, and avoid locking essential tools. Evaluate actual restrictions only for supported configurations with separate consent and recovery tests.

## Platform limits

| Platform | Starting point | Boundary |
| --- | --- | --- |
| Android | [UsageStatsManager](https://developer.android.com/reference/android/app/usage/UsageStatsManager) with user-granted Usage Access, read on demand | Partial history, multi-window and foreground services need careful interpretation. [Package suspension](https://developer.android.com/reference/android/app/admin/DevicePolicyManager#setPackagesSuspended(android.content.ComponentName,%20java.lang.String%5B%5D,%20boolean)) requires managed privileges or delegation. Ordinary installations should use reminders. |
| macOS | Existing local records when readable, as implemented in [History](desktop/src/main/kotlin/dev/calendarquiet/desktop/History.kt) | The local database is an implementation detail. Its schema and access can change. Do not require broad disk access or assume Apple’s [Family Controls entitlement](https://developer.apple.com/documentation/familycontrols/requesting-the-family-controls-entitlement) enables enforcement in the current Mac distribution. |
| Linux | Existing [GNOME screen time](https://help.gnome.org/gnome-help/shell-wellbeing.html.kn) when enabled | Session activity cannot identify individual applications. Other desktop environments may lack equivalent data. Show availability per source and keep the timer independent. |

Before building a shared allowance, run a paper test for simultaneous devices, DST, travel, a late correction, device revocation, prolonged offline use, a shared computer, denied permissions and a deliberate override. Ask whether the answer saves effort without exposing a person’s schedule.
