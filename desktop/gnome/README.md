# GNOME Wayland app recording

Time Left can read the foreground app on GNOME Shell 45–51 with this optional extension. Skip it to keep using timers, the system history reader and the browser extension without app recording.

**Privacy** — Enabling the extension lets clients on your session D-Bus ask GNOME Shell for the active app’s desktop ID and display name. That access applies even when Time Left is closed. The extension skips idle and locked sessions, reads no window titles and stores nothing. Disable it to revoke access.

To install the published ZIP, run `gnome-extensions install time-left-gnome-0.9.6.zip` from its download directory as your normal user. For a locally packaged 0.9.7 candidate, use `time-left-gnome-0.9.7.zip`. To package it yourself instead, run these commands from this source directory.

```sh
gnome-extensions pack --force .
gnome-extensions install time-left@calendarquiet.dev.shell-extension.zip
```

Sign out and back in. To grant access, run the following.

```sh
gnome-extensions enable time-left@calendarquiet.dev
```

Open **History → Recording & privacy** in Time Left and turn on app recording. If it was already on, it retries within a minute. Only time while Time Left runs is recorded. In 0.9.7 the overview, greeter, lock screen and apps with no desktop entry return no sample.

To stop, turn off app recording. Revoke the GNOME permission separately.

```sh
gnome-extensions disable time-left@calendarquiet.dev
gnome-extensions uninstall time-left@calendarquiet.dev
```
