# GNOME Wayland app recording

Try **History → Recording & privacy → Record time by app** first. Built-in detection on GNOME Wayland works for apps that report active windows through the accessibility service. This optional extension for GNOME Shell 45–51 can cover other apps.

**Privacy** — Enabling the extension lets clients on your session D-Bus ask GNOME Shell for the active app’s desktop ID and display name. That access applies even when Time Left is closed. The extension skips idle and locked sessions, reads no window titles and stores nothing. Disable it to revoke access.

To install the published ZIP, run `gnome-extensions install time-left-gnome-0.9.10.zip` from its download directory as your normal user. To package it yourself instead, run these commands from this source directory.

```sh
gnome-extensions pack --force .
gnome-extensions install time-left@calendarquiet.dev.shell-extension.zip
```

Sign out and back in. To grant access, run the following.

```sh
gnome-extensions enable time-left@calendarquiet.dev
```

Open **History → Recording & privacy** in Time Left and turn on **Record time by app**. Choose **Use installed GNOME extension** if offered. You can switch back with **Use built-in app detection**. Only time while Time Left runs is recorded. The overview, greeter, lock screen and apps with no desktop entry return no sample.

To stop, turn off app recording. Revoke the GNOME permission separately.

```sh
gnome-extensions disable time-left@calendarquiet.dev
gnome-extensions uninstall time-left@calendarquiet.dev
```
