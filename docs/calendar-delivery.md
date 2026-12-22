# Example change for the calendar

> Let me hide meeting titles when I share my screen.

One session can handle this [example](delivery.md). It describes a proposed feature.

**Decision.** Add a local switch, off by default. Keep times visible and show “Event” until the user turns the switch off. Leave provider data and other devices alone. This needs no screen capture permission.

**Check.** Use a synthetic title. First show the title leaking into the calendar or its accessibility labels. Fix both clients and check the result on a narrow phone, tablet and desktop. Turning the switch off must restore the title.

**Review.** One privacy reviewer checks the visible text, labels and reminders together. If a label leaks, fix that path and recheck it with the same reviewer.
