# A calendar request from idea to QA

This is a rehearsal for the [delivery runbook](delivery.md). The example describes a proposed feature.

> Let me hide meeting titles when I share my screen.

## PM decision

Protect titles **inside Time Left on this device**. Use an explicit switch that stays on until reversed. A manual switch needs no capture permission and works while presenting a window or a projector. Someone can forget to turn it on. Revisit detection only if that cost warrants a new permission or integration.

Leave other apps, previous notifications, meeting times, provider records and peer preferences alone. If the owner only wants to show a countdown, first check whether existing mini mode meets the need.

## Design handoff

```text
Calendar                            Today
Hide event titles                    [On]
On this device until turned off

09:30–10:00   Event
10:00–10:45   Event
```

Off by default. Put the control where a presenter can find it before sharing. Leave the timer usable and the layout stable. Keep the time range and a named **Done** action in reminders. Explain the limit for other apps. Follow the [design system](../DESIGN_SYSTEM.md) for contrast, keyboard focus, touch targets and narrow displays.

| Case | Expected observation |
| --- | --- |
| D1 | With a synthetic mixed-script event visible, enable hiding. Timer, calendar, already-open reminders and accessible descriptions lose the title immediately. No permission request appears. |
| D2 | Try hover, keyboard focus, details, duplication and editor handoff. No tooltip or shortcut reveals the title. Ask to turn hiding off before opening an editor. The placeholder is never saved as an event title. |
| D3 | Refresh, reconnect and restart. The switch stays on locally. A paired device keeps its own choice. The timer deadline, busy intervals and reminder dismissal remain correct. |
| D4 | Turn hiding off. The current provider title returns. Widgets, mini timer, status items and redacted notification surfaces remain generic in both states. |

## Assignment

The PM fills the record started in the [runbook](delivery.md#1-agree-on-the-outcome). Keep the generated base. Use the decision above for `design`, the exclusions for `outside` and the removal plan below for `rollback`. A possible `teams` value follows.

```json
{
  "android": {
    "owner": "android-dev",
    "paths": ["app"],
    "accept": "D1–D4 on phone and tablet, including accessibility and calendar editor handoff"
  },
  "desktop": {
    "owner": "desktop-dev",
    "paths": ["desktop/src/main/kotlin", "desktop/src/test"],
    "accept": "D1–D4 on Swing, including keyboard navigation, reminders and restored settings"
  },
  "macos": {
    "owner": "mac-integration",
    "paths": [],
    "accept": "D3 and D4 with an EventKit refresh and native menu bar, plus VoiceOver for D1"
  },
  "linux": {
    "owner": "linux-integration",
    "paths": [],
    "accept": "D2–D4 with the calendar bridge, X11 or XWayland and panel recovery"
  }
}
```

Run Android and desktop implementation in separate checkouts after the failing tests have been reviewed. The native teams can prepare disposable profiles concurrently and verify the integrated build. If a native helper needs changes, the PM first assigns its exact path. No new sync field or shared domain model is needed for display-only hiding.

## QA and correction

A design reviewer approves the rendered desktop grid. A privacy reviewer rejects D2 because focusing a hidden block reveals its original tooltip. The PM reproduces with keyboard navigation, assigns a failing test and fix to the shared desktop owner and keeps the entire candidate open. The grid review cannot cancel a disclosure.

After integration, issue a fresh candidate. Have privacy QA rerun D2 with a pointer and a keyboard. Get current verdicts for the other teams too. If a Mac is unavailable, the native check remains blocked. Never represent a Linux Swing pass as a Mac permission or VoiceOver test.

**Removal plan.** Retire the switch and display transformation together. Warn users who depend on the setting before removing protection. Ignore the obsolete local preference, leave provider data untouched and repeat the generic-surface checks. If shipping a complete app version, add the companion checks and follow [release verification](releasing.md).
