# Time Left design system

## The first glance

Lead with the running timer or the next useful action. Place today's progress and the next commitment nearby. Keep calendar editing, devices and settings a click or tap away. Give the user a reason for a suggested duration, retain their usual preset and never silently move a deadline.

[Things Today](https://culturedcode.com/things/support/articles/4001304/) puts commitments close to the work at hand. [Notion Calendar](https://www.notion.com/help/manage-your-calendars-and-events) makes moving blocks direct. [Apple Calendar](https://support.apple.com/en-asia/guide/calendar/icl1010/mac) keeps a short route back to today. [Raycast](https://manual.raycast.com/action-panel) groups actions by context. In Time Left this translates to a focus surface beside a compact agenda, a visible calendar destination during drags and a command menu for less common actions.

## Visual language

| Role | Light | Dark |
| --- | --- | --- |
| Canvas | #F5F8F5 | #111A15 |
| Surface | #FFFFFF | #1B281F |
| Primary text | #152F29 | #EEF2E6 |
| Supporting text | #576D65 | #ACB9A9 |
| Action | #12634E | #A6E5C8 |
| Selection | #E2F2E9 | #2F4439 |
| Separator | #DAE5DF | #344B40 |
| Error text | #9F302A | #FFB4AB |

Use deep green on a light surface, dark ink on a light accent and an explicit text label for every state. Give breaks a warmer accent. Reserve red for failure or removal. Use a single tonal change or divider between regions. Elevation belongs to menus, floating previews and dialogs. Material and desktop controls may vary slightly to respect platform appearance.

- Use Inter on desktop, system sans on Android and script-aware fallback for user content. Use stable-width digits, a 48–88 unit clock, 20–24 section titles, 14–16 body and 12–14 supporting type. Let labels wrap or expose the full title on demand. Preserve mixed-script names.
- Work on a four-unit grid. Use 8 between related items, 12–16 within a section, 20–32 at page edges. Prefer 8–12 unit corners. Reserve circles for the dial and small markers.
- Use one filled primary button, quieter secondary actions and text for navigation. Keep desktop controls at least 32 units tall where practical, primary actions 48 or larger and touch targets at least 48 dp. Pair unfamiliar icons with a visible label. Give icon buttons an accessible name.
- Show a focus ring for keyboard users, hover feedback for pointers and a selected state with a shape or text cue. Standard Tab, Enter and Escape behavior takes priority over global shortcuts. Aim for 4.5:1 normal text contrast. Check both themes and scaled text.
- A phone scrolls as one column. Split wide layouts into independent focus and agenda regions when each can retain readable controls. Reflow on resizing. Keep compact mode to the time, state and primary controls. Use the calendar grid for planning and the event list for crowded or long content.
- Update digits without animating the entire page. Avoid attention-seeking motion. Preserve focus and selection through background updates. With reduced motion, changes should remain understandable instantly.

## States and trust

Show an actionable empty state once. Calendar permission is optional. During a read, keep useful information visible and suspend actions that require fresh data. Distinguish saving, saved locally, checking a provider and failure. Offer a specific recovery step and avoid retrying uncertain external writes. Describe a peer as current only with evidence from that peer. Never expose a private label through discovery or diagnostics. Show confirmation for revocation, guest notifications and consequential edits. Give ordinary local calendar moves an undo path.
