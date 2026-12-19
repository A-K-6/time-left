# Desktop calendar editing

**Hold Option on Mac or Alt on Linux and drag a timed event to copy it.** You can press the key partway through dragging. Once the preview says **Copy**, it stays a copy even if you release the key first. Check the date, time range and destination above the preview. Escape or dropping outside the grid cancels.

## Feature map

Time Left 0.4.2 opened the full form after dragging, resized from the bottom within a day and started duplicates on the local calendar. This change keeps the form for details and adds the following interactions to the shared desktop grid.

| Public behavior studied | Implemented here | Limits |
| --- | --- | --- |
| [Notion Calendar event creation and bulk moves](https://www.notion.com/help/manage-your-calendars-and-events) | Drag empty space across days, then name and save. Move an event by its body. Drag either edge to resize. Shift-click local blocks and move or copy the group with its spacing intact. | Timed events on the visible grid. All-day edits use the form. Groups stay local. |
| [Navigation](https://www.notion.com/help/guides/getting-started-with-notion-calendar) and [shortcut search](https://www.notion.com/help/notion-calendar-keyboard-shortcuts) | Press **?** for searchable commands. Use **[** and **]** to select events. The shortcuts below operate on the selection. | Time Left uses its own bindings and modifier-drag design. The public guides do not establish an exact copy gesture. |
| [Recurring occurrences](https://www.notion.com/help/manage-your-calendars-and-events) and [automatic calendar blocking](https://www.notion.com/help/blocking) | Each copy is an independent event with a fresh ID, title and time. No guests, invitations, series metadata or provider credentials transfer. | No recurring series changes, scheduled repetition or linked busy mirrors. |

Use **Command** on Mac or **Ctrl** on Linux with the keys below.

- **D** opens an editable duplicate for any date. **Shift+D** copies timed blocks one day forward. Repeat on the selected local copy to fill successive days.
- **Left / Right** move a day. **Up / Down** move 15 minutes. **Shift+Up / Down** shorten or extend the end by 15 minutes.
- **Z** undoes the last local change, including an entire group. The last 20 local edits are available during this session while **On this device** is shown. Provider writes have no local undo.

## Saving and sync

- Local drops save immediately unless they overlap a loaded, visible busy event. Conflict checks exclude the blocks being moved, free events and touching endpoints. Hidden sources, unloaded dates and pending upstream changes can leave gaps in this check.
- Quick external drops require confirmation. Copies keep the same writable calendar, including Google through Apple Calendar with local storage hidden. A read-only calendar requires an explicit destination. Changing calendars for a copy requires review. In the full form, Save is sufficient for a simple personal event.
- Apple Calendar retains its permission, ID and revision checks. Meetings with attendees and recurring or detached events remain protected there. Direct Google uses its existing conditional writes and requires confirmation for guest notification or a single recurring occurrence. Linux device calendars and calendar files remain read-only.
- A changed dragged event or calendar list cancels the gesture. Saves run off the UI thread, invalidate older reads and trigger a fresh read. During the post-save device read the sidebar shows **Saved · Refreshing…** and further device writes wait. Device notifications, app return and the periodic fallback refresh the calendar and timer suggestions. A running timer keeps its deadline.
- Refresh reads the local Apple Calendar store. Google propagation depends on the account and network. There is no offline retry queue. If a save cannot be confirmed, check the provider and refresh before retrying.

## Verification

Run the pointer tests only on a dedicated Linux display. They send real keyboard and mouse input to synthetic calendars in temporary directories.

```sh
mkdir -p artifacts/calendar-editing
TIME_LEFT_GESTURE_TESTS=1 TIME_LEFT_GESTURE_EVIDENCE="$PWD/artifacts/calendar-editing" \
  xvfb-run -a -s "-screen 0 1600x1000x24" ./gradlew --rerun-tasks :desktop:test :core:test
```

The optional evidence directory receives local copy, group move, device copy, confirmation and refreshed result screenshots. Delayed fake-provider tests exercise stale reads, duplicate submission, external notifications and persistence. Physical Mac Option-drag, EventKit and provider round trips still need a live acceptance check.
