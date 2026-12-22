# Time Left design system

## The first glance

Give the clock the most space. Show the end time, then the relationship between this session and the next commitment. Keep one primary action close to those numbers. Progress, calendar details and settings come after the decision to start.

The dial shows time remaining in the current phase. The segmented bar below it shows how the plan fits before a meeting. Keep the digits, phase and end time readable without color. When the window is too short or text too large for the dial, keep the digits and action in view.

With 45 minutes until a meeting, a 25-minute focus and a 15-minute rest leave five minutes. Show those durations as three labeled segments on one scale. Someone who wants the whole window can choose **45 min** or start a countdown to the event. Only the duration timer can pause.

## Color

| Role | Light | Dark |
| --- | --- | --- |
| Canvas | #F7F8FC | #111521 |
| Surface | #FFFFFF | #1B2130 |
| Primary text | #17203A | #F4F6FF |
| Supporting text | #576179 | #B0B8D1 |
| Primary action and focus | #344EDE | #A9B5FF |
| Selected control | #E5E9FF | #273155 |
| Group of controls | #E9ECF5 | #242B3B |
| Separator | #DCE1ED | #30374A |
| Rest text | #A04B0F | #FFAC6F |
| Rest track | #FFE7D2 | #51331C |
| Error | #B02437 | #FFAFB4 |
| Current time on desktop | #C32B51 | #FF94A9 |

Use white on the light theme’s filled action and dark ink on the dark theme’s light action. Reserve cobalt for focus, actions, selection and navigation. Use warm amber for rest and a neutral segment for spare time. Name each segment in text. Keep the calendar provider’s color recognizable and adjust contrast where necessary. A dot, line and readable time label mark now. Android uses its theme’s error color for this marker.

[Android themes](app/src/main/kotlin/dev/calendarquiet/ui/TimeLeftTheme.kt) follow system appearance. [Desktop themes](desktop/src/main/kotlin/dev/calendarquiet/desktop/Appearance.kt) use the local appearance preference. The desktop rest bar uses #C45C19 in light mode. Native Android controls and widgets use the system font and sizing rules.

## Layout and interaction

- Use Inter on desktop, system sans on Android and script-aware fallback for user content. Keep countdown digits stable and left-to-right. Scale down for hours. Support mixed-script event titles.
- Use 20–24 units for headings, 14–16 for body copy and 12–14 for supporting text. Use a four-unit grid with 8 between related items, 12–16 within a section and 20–32 around a page. Round controls more than progress bars.
- Keep primary actions at least 48 units tall, touch targets at least 48 dp and ordinary desktop controls about 32 units tall or larger. Give icon actions a spoken name. Preserve selection, hover, pressed and keyboard-focus feedback. Aim for 4.5:1 normal text contrast in either theme.
- On a phone, use one scrolling column. On a short landscape phone, put the controls beside the clock. Give the timer and agenda their own columns only when both fit. In a stacked window, keep the timer and agenda on one scroll path. On a wide tablet, keep navigation on the side. At large font sizes, wrap choices into rows and align the duration labels in columns.
- Keep **Start focus**, **Pause** and **Resume** in the same area. Move the time display only when the layout changes. Update digits and the elapsed portion of the timeline without rebuilding the whole page every second.
- Keep one way to choose the next phase. Give a change of mode during a session a clear exit. Choosing a replacement never awards a completion. After a focus, show the next break, its length and any remaining gap. Wait for a deliberate start. **Done** keeps earned credit.

## Reading a day

Separate the date and device from report totals. Keep app names in the widest column, align durations and offer a named control for each distraction mark. Keep site and app totals separate because website time can overlap browser time. Distinguish an unavailable measure from a measured zero. Show the last saved results when refresh fails and provide a route back to recording controls.

## Timing and calendar

The [shared plan](core/src/main/kotlin/dev/calendarquiet/core/Today.kt) uses whole available minutes before the next busy event. Add a spare segment only for positive time. If the plan exceeds the gap, show the amount over in words. Pausing, extending or waiting before starting a break can change the fit. A changed meeting never moves the running deadline.

Keep the timer usable before calendar setup. Hide gap estimates during a read failure or when there is no reliable gap. Refresh at event boundaries and when the displayed minutes change. Keep the user’s place while moving between Timer and Calendar. **Today** or **Now** returns to the current time. Offer a visible event action as well as an empty-slot gesture. Give local desktop moves an undo path. Use the calendar’s own editor for Android saves.

Select one occurrence by source, event and start time. Show its title, calendar and full time range together. Keep the schedule in view when space allows. For short or crowded events, shorten the title before the time. Omit a time range that cannot fit in full. Offer a list with full details when individual blocks would be too small to select. Keep the current-time marker clear of the text.

Show **Start focus** with its duration. Focus starts now, even for a future event. Explain when it fits before the event, when another commitment shortens it and when something else is already happening. Keep the existing timer visible if one is active or paused. A focus started here keeps its own deadline and never takes the event title. Keep the existing event countdown distinct.

Make **Copy** visible without a keyboard. Preview the destination date and time, let people change both and make cancellation easy. Use the same clock format in the schedule, picker and preview. Distinguish a timed conflict from an all-day notice. Keep the original in place and leave guests off the copy.

A handoff to another editor is a draft. Only report a save after the responsible calendar confirms it. On return, let people check the proposed time or day in one tap without moving them automatically. Leave the event title and calendar name out of this message.

## Event reminders

Keep opt-in, timing, a test action and sound settings together. Use the same five timing choices across devices. A reminder names the event once and shows the time range. Give **Done** the most prominent action. It dismisses one occurrence on this device and leaves the calendar and timer alone. If several reminders overlap, show which one is selected before offering dismissal. Keep the main window in place and preserve keyboard focus.

## Outside the main window

Use generic phase names in widgets, desktop status items, mini mode, window titles and redacted notification content. Keep event names, labels and accounts out of those surfaces. A running timer shows time remaining. A paused timer freezes and offers Resume. Completion offers the next session and a way to finish. Idle visibility is an independent choice.

A desktop panel failure must leave a reachable timer without revealing a hidden agenda. Offer the mini window even on desktops without panel support. Use platform clocks in Android widgets and notifications. Keep the screen awake only when explicitly selected in full screen and a timer is running.

## Trust

Distinguish local saves, provider checks and failures. Revalidate calendar-derived actions before starting. Avoid retrying uncertain external writes. Describe a peer as current only with evidence from that peer. Confirm revocation, guest notifications and consequential edits. Never expose a private label through discovery or diagnostics.
