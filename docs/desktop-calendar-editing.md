# Desktop calendar editing

**Hold Option on Mac or Alt on Linux and drag a timed event to copy it.** You can press the key partway through dragging. Once the preview says **Copy**, it stays a copy even if you release the key first. Check the date, time range and destination above the preview. Escape or dropping outside the grid cancels.

## Select an event and focus in 0.9.12

Click an event, or press **[** and **]** to step through events. For a crowded slot, open the count and choose the matching time and calendar. Review the selection before editing or starting a timer.

**Start focus** or **F** starts a single focus now. It uses whole minutes up to your saved preset, the next visible busy timed event or the selected event's boundary, whichever comes first. That boundary is the start for a future event and the end for an ongoing event, including an all-day span. Check for a warning if another timed event is already underway. Declined and ended events and windows under one minute have no start action.

Focus stays separate from the event. It uses a generic name, keeps the preset, schedules no automatic break and keeps its deadline across a calendar refresh. **View timer** opens a running or paused timer. The existing countdown action for a meeting in progress still uses the scheduled end.

## Feature map

Time Left 0.4.2 opened the full form after dragging, resized from the bottom within a day and started duplicates on the local calendar. This change keeps the form for details and adds the following interactions to the shared desktop grid.

| Public behavior studied | Implemented here | Limits |
| --- | --- | --- |
| [Notion Calendar event creation and bulk moves](https://www.notion.com/help/manage-your-calendars-and-events) | Drag empty space across days, then name and save. Move an event by its body. Drag either edge to resize. Shift-click local blocks and move or copy the group with its spacing intact. | Timed events on the visible grid. All-day edits use the form. Groups stay local. |
| [Navigation](https://www.notion.com/help/guides/getting-started-with-notion-calendar) and [shortcut search](https://www.notion.com/help/notion-calendar-keyboard-shortcuts) | Press **?** for searchable commands. Use **[** and **]** to select events. The shortcuts below operate on the selection. | Time Left uses its own bindings and modifier-drag design. The public guides do not establish an exact copy gesture. |
| [Recurring occurrences](https://www.notion.com/help/manage-your-calendars-and-events) and [automatic calendar blocking](https://www.notion.com/help/blocking) | Each copy is an independent event with a fresh ID, title and time. No guests, invitations, series metadata or provider credentials transfer. | No recurring series changes, scheduled repetition or linked busy mirrors. |

Use **Command** on Mac or **Ctrl** on Linux with the keys below.

- **D** opens an editable duplicate for the next day. Pick another date or calendar in the form. **Shift+D** copies an event one day forward, including an all-day event. Repeat on the selected local copy to fill successive days.
- **Left / Right** move a day. **Up / Down** move 15 minutes. **Shift+Up / Down** shorten or extend the end by 15 minutes.
- **Z** undoes the last local change, including an entire group. The last 20 local edits are available during this session while **On this device** is shown. Provider writes have no local undo.

## Saving and sync

- After a local create, edit or copy, the calendar selects the saved event unless you’ve already moved on. Review shows timed conflicts and all-day notices separately. It excludes the blocks being moved, free or declined events and touching endpoints. When the loaded calendars don’t cover the destination, review names the dates that need checking. A local drop with full coverage and no conflict saves immediately. Hidden sources and pending upstream changes can still leave gaps.
- Quick external drops require confirmation. Copies keep the same writable calendar, including Google through Apple Calendar with local storage hidden. A read-only calendar requires an explicit destination. Changing calendars for a copy requires review. In the full form, Save is sufficient for a simple personal event.
- Apple Calendar retains its permission, ID and revision checks. Meetings with attendees and recurring or detached events remain protected there. Direct Google uses its existing conditional writes and requires confirmation for guest notification or a single recurring occurrence. Linux device calendars and calendar files remain read-only.
- A changed dragged event or calendar list cancels the gesture. Saves run off the UI thread, invalidate older reads and trigger a fresh read. During the post-save device read the sidebar shows **Saved · Refreshing…** and further device writes wait. Device notifications, app return and the periodic fallback refresh the calendar and timer suggestions. A running timer keeps its deadline.
- Refresh reads the local Apple Calendar store. Google propagation depends on the account and network. There is no offline retry queue. If the provider rejects the change, follow the message about access or the changed event. If the outcome is uncertain, close the draft, check the provider and refresh before trying again. Time Left won’t send that draft a second time.

## Verification

Run the pointer tests only on a dedicated Linux display. They send real keyboard and mouse input to synthetic calendars in temporary directories.

```sh
mkdir -p artifacts/calendar-editing
TIME_LEFT_GESTURE_TESTS=1 TIME_LEFT_GESTURE_EVIDENCE="$PWD/artifacts/calendar-editing" \
  xvfb-run -a -s "-screen 0 1600x1000x24" ./gradlew --rerun-tasks :desktop:test :core:test
```

The optional evidence directory receives local copy, group move, device copy, confirmation and refreshed result screenshots. Delayed fake-provider tests exercise stale reads, duplicate submission, external notifications and persistence. Physical Mac Option-drag, EventKit and provider round trips still need a live acceptance check.

### Installed calendar

The [package check](../scripts/check-packaged-calendar.sh) runs the installed Swing code on a dedicated display with a temporary home and synthetic calendar. Pass the application directory, such as `/Applications/Time Left.app` on macOS or the extracted `opt/time-left` directory on Linux. Use JDK 17. On macOS the script runs the test with the app’s bundled Java runtime. On Linux it uses the host JDK with the packaged JARs.

The check uses the platform shortcut modifier for a next-day copy and Undo. It tests action visibility at two widths, Alt or Option during a drag, Escape, and the loss of calendar access while a duplicate is open. It fails on any attempt to write to the synthetic provider.

With an appointment 11½ minutes away and the preset at 17 minutes, two presses of **F** must start one 11-minute focus. The timer must use the generic title, keep the preset and leave the calendar untouched. This uses the app's timer in memory. Verify persistence and expiry separately in the full app.

The Mac source workflow also starts the installed `Calendars --watch` with closed input. Without calendar access it must exit with status 2 and no output. An already authorized watch can open and immediately close. Record that result as an unverified denial. This check never requests access or sends a calendar operation.

### Native Mac acceptance

Use a disposable Mac login with no personal accounts. Record the commit, OS version, CPU, display size and scale. Do the following on both Apple silicon and Intel. Keep test prompts, windows and recordings separate from real sessions.

1. In **On this device**, create a long, mixed-language all-day event and two overlapping timed events. Include a short event. Open Day, then Week. Use **[** and **]** to select each. Check the full title, calendar, time, keyboard focus and available actions with VoiceOver.
2. Press **⌘ Shift D** to copy to tomorrow. Check the day, the original and the copy. At a narrow width, check the entire **Undo local** label, warning and next busy time. Press **⌘ Z** and check only the copy disappears. Use **⌘ D** and **Esc** to cancel without changes.
3. Begin dragging a timed event. Press **Option** during the drag. Release it before the pointer. Confirm one copy and no move. Undo it. Repeat with **Esc**, then test a move and both resize handles.
4. Start focus twice on one selection. Check for one session, the offered end, a generic timer name and the original preset. Return, refresh and pause. Selecting another meeting must offer the existing timer. Confirm no calendar rows changed.
5. Test EventKit separately only on a disposable, local **On My Mac** calendar. Stop if that isolated calendar is unavailable. Use synthetic entries without invitees and standard macOS permission controls. Check the denied state, the authorized read and a local-only copy. Remove access with details, a duplicate or its confirmation open. Check that the old title, calendar choices, tooltips and spoken labels disappear. Cancel and reopen. Check for zero writes from rejected actions and no extra row after restoring access.

Record each unavailable check as blocked. In-process Swing key and mouse events cannot establish OS shortcut delivery, native permission behavior or VoiceOver output.
