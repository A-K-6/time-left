# Time Left for macOS and Linux

Packaged desktop builds include a Java runtime. You can run them without an Android SDK or a phone connection.

## Open the app

### Mac

1. [Download the Mac installer](https://github.com/A-K-6/time-left/releases/download/macos-v0.1.0/time-left-macos.pkg) for Apple silicon and Intel.
2. Double-click `time-left-macos.pkg` and follow the installer.
3. Open **Time Left Desktop** in **Applications**.

This preview is unsigned and hasn’t been notarized. If macOS blocks it, see [Apple’s guidance](https://support.apple.com/en-us/102445).

For manual installation, [download the ZIP](https://github.com/A-K-6/time-left/releases/download/macos-v0.1.0/time-left-macos.zip), unzip it and drag `Time Left Desktop.app` to Applications.

### Linux

Build a local package using the commands below. On compatible Debian or Ubuntu systems, install the `.deb` and open Time Left from the applications menu. For a portable copy, extract the `.tar.gz` and run `"./Time Left/bin/Time Left"` from the directory where you extracted it. Keep the whole folder together. The graphical app needs X11 or XWayland.

## Use the timer

Choose **Focus** or **Break**, then press **Start**. Quick durations apply once. **Settings** saves your usual lengths (1–180 minutes) and sound preference. **Pause**, **Resume** and **+1 min** apply to duration timers. Resetting or dismissing a timer earns no completion. Finishing a focus adds one session to its local finish day. The next session waits for you to start it.

**Mini timer** keeps the countdown above other windows when supported. **Expand** returns to the full view. The window title and optional tray tooltip also show time remaining. Closing an active timer window hides it when a tray is available. Reopen it from the tray, or choose **Quit** there. On systems without a tray, minimize to keep the timer running.

All timers use a saved wall-clock deadline, including during sleep. Changing the system clock can affect the remaining duration. A paused timer keeps its remaining time instead. Quitting stops alerts. Reopening reconciles expired timers once without starting another session. Completion alerts at least a minute late are suppressed. Alerts use the system beep if enabled, and request a desktop notification via `notify-send` on Linux or `osascript` on macOS. Notification settings, available utilities, sound settings and the desktop environment affect delivery.

## Calendar and privacy

**Count down to a time** works without a calendar. Enter a local time in 24-hour format. An earlier time means tomorrow.

**Open .ics** selects one local iCalendar file, such as an export from Google Calendar. Choose a meeting that is underway, or count down to the next busy event. When a gap is shorter than your usual focus length, you can start a shorter focus. All actions require a click. A running event timer keeps its original deadline across file changes.

The app reads the selected file on launch, on **Reload**, and approximately every 15 minutes while running. **Remove** forgets the path and leaves the original file alone. It does not sign in or sync with a calendar provider. Export a fresh copy or use a file kept current by another tool.

The seven-day lookahead handles timed events, recurrences and exceptions. All-day, cancelled and transparent events are skipped. A local export cannot reliably identify your own RSVP, so a declined invitation still marked busy can appear. Files are limited to 16 MiB and 20,000 occurrences per scan. Android quiet rules, notification snoozing and home-screen widgets are Android-only.

The local `timer.properties` file stores preferences, the selected calendar path, active or last completed timer details (including its title) and recent focus completion timestamps. Event titles are excluded from desktop notification commands. State is separate on each machine.

- macOS uses `~/Library/Application Support/Time Left/`.
- Linux uses `$XDG_STATE_HOME/time-left/` or `~/.local/state/time-left/`.

## Run and build from source

Use JDK 17 and the repository's Gradle wrapper. Run from the repository root.

```sh
./gradlew :core:test :desktop:test
./gradlew :desktop:run
```

The window test runs when a graphical display is available. On a headless Linux builder with Xvfb, use `xvfb-run -a ./gradlew :desktop:test --rerun-tasks`.

```sh
desktop/package.sh linux
desktop/package.sh macos
```

The scripts put packages under `artifacts/desktop/`. The Linux build uses the host JDK's `jpackage` and creates a portable archive for the host CPU. It also produces a Debian package when `dpkg-deb` and `fakeroot` are available. The macOS build uses Bash, curl, shasum, tar and zip on Linux or macOS. It verifies pinned Eclipse Temurin 17 runtime downloads for both Mac architectures. It does not sign or publish the app.

To make the installer on a Mac, run `desktop/packaging/macos-installer.sh` after `desktop/package.sh macos`. It packages the app in `artifacts/desktop/time-left-macos.zip` using Apple’s `pkgbuild` and `productbuild` tools.

## Check a Mac release

Download the installer and its `time-left-macos.pkg.sha256` file from the [Mac release](https://github.com/A-K-6/time-left/releases/tag/macos-v0.1.0). In the directory containing both files, run `shasum -a 256 -c time-left-macos.pkg.sha256`. To verify the ZIP, use `shasum -a 256 -c SHA256SUMS.txt` with the ZIP and its checksum file in the same directory.

Maintainers can run **Check macOS release** in GitHub Actions with the published tag and the expected SHA-256 of the ZIP. It verifies the public ZIP and builds one installer. Apple silicon and Intel runners each verify the installer checksum, install into Applications and confirm that Time Left opens a window. The tested package is available in the `macos-installer` workflow artifact. These checks do not cover browser quarantine, notifications or audio.
