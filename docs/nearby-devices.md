# Nearby devices · local V1

This is a development build. Public release v0.7.0 does not include local sync.

## Pair once

1. Open **Setup → Nearby devices** on Android or **Settings → Nearby devices** on desktop. Turn on local sync on each device and give each one a recognizable name.
2. On one device choose **Show QR**. On the other use **Scan QR** on Android, **Read QR image** on desktop or paste the displayed code. The invitation expires after two minutes. Treat the image and text as secrets. Only use codes from your own devices.
3. Compare the requester’s displayed ID with the ID on the approval screen. Approve only a match. Keep both apps open until both say **Connected** and show a sync time.
4. Pair a phone with each computer and tablet it should exchange changes with. Pair additional devices directly if they need to talk while the phone is away. Trust is per connection. Timer changes can travel through those connections.

Try a short focus on a computer. Pause on the tablet, resume on the phone and check that all connected devices show one completion. Leave a device offline, change a duration and reconnect. If the phone is the only link, wait for the relevant sync time before leaving either network.

## What syncs

- One current timer, including focus, break, long break, free time and event countdowns. The receiving device sees a generic label. A running timer uses its deadline, a paused timer its remaining duration. Keep device clocks accurate.
- Default lengths, long-break interval and daily goal. Some settings are only editable on Android. Each field merges independently.
- Up to 1,000 recent focus completions in 30 days, beginning with local sync. Earlier history and long-term totals remain local. Recent changes can propagate through other paired devices. Day boundaries use the receiving device’s time zone.
- Personal titles, raw calendars, OAuth data, notification access, quiet rules, usage history, sounds, permissions and update settings stay local. Checking GitHub for updates is independent and optional.

The newest session start wins. Within a session, stop or completion beats an offline pause. Other competing edits use the latest device timestamp with a stable tie break. Each completed focus ID counts once. If two devices finish the same focus at different times while offline, the earliest completion sets the day credited for that focus. Different sessions completed independently can both count. Only the starting device normally gives a finish alert. If it is asleep or unavailable, another device does not take over that alert.

## Connectivity and privacy

No account, internet connection or hosted relay is required. Devices need a shared private IPv4 subnet with multicast and peer traffic allowed. Discovery uses UDP 239.255.42.78 port 42878 and an ephemeral TCP listener. A stable certificate fingerprint and port are visible on the LAN. No names or timer data appear in announcements. Pairing uses a one-use invitation and manual approval. Subsequent exchanges use mutual TLS with pinned identities. The local identity file contains a private key. Keep it private and do not copy it between devices.

On Android, local sync uses a connected-device foreground service and Wi-Fi multicast lock. Keeping it on uses power. Grant notifications to see the service in the notification shade. Battery restrictions, sleep, force-stop, permission denial or a guest network can delay or prevent sync. Reopen after reboot or force-stop. On macOS, allow local network access and incoming connections if prompted. Desktop sync stops when the app quits. If discovery is blocked, pasting a code cannot bypass that restriction.

Turn off local sync to stop discovery and connections. Trust remains for the next time it is enabled. Revoke a device on **every directly paired device** to remove it from the group. Revocation is local, not a remote wipe. Already shared changes can still propagate. To pair again, remove the old pairing on both ends and generate a fresh invitation.

## Where to make changes

- Put timer behavior and progress rules in the shared core. Start with `Timers.kt` and `FocusProgress.kt`. A duration edit applies only the fields the user changed.
- Keep the list of shared fields and conflict rules in `Replica.kt`. Use `decode` for peer input and `restore` for saved state. A clock correction during a restart must preserve completed session IDs.
- Keep network discovery, pairing and connections in `Discovery.kt`, `Pairing.kt` and `Nearby.kt`. Tests for a new shared field should include offline edits, replay and what a peer can read.
- Android serializes changes in `TimerCoordinator`. Desktop does so in `TimerWindow.change`. Both save timer state and sync metadata together. Only local edits call `nearby.record`. Recording an incoming change again would make it look like a newer edit.

## Verification

Run the core and desktop suites with JDK 17 and a graphical display or Xvfb.

```sh
xvfb-run -a ./gradlew :core:test :desktop:test --rerun-tasks
./gradlew :app:assembleDebug :app:assembleRelease :app:assembleDebugAndroidTest :app:lintDebug
# One-time setup for the isolated network checks
docker pull eclipse-temurin:17-jre
./gradlew :core:nearbyProbes
scripts/check-nearby.sh
```

The desktop suite skips window tests on headless machines. Rerunning under Xvfb avoids reusing cached headless results. Check the test reports in `core/build/reports/tests/test/` and `desktop/build/reports/tests/test/` for skips.

The network check uses the core module alone. It needs Linux, Docker, the cached Gradle dependencies, and a Java 17 runtime image with `java` on PATH. Set `TEST_IMAGE` to substitute another cached JRE image. After setup the script works offline. Containers have no published ports. The first pair verifies QR encoding and decoding, approval, restart, reconnection, offline edits and direct revocation. Five more JVM clients run on two isolated bridges. The phone moves between bridges, carrying a start and pause to the office and a resume and preferences back. Test files carry only invitations and synchronization barriers.

Physical acceptance still needs Android camera capture, background survival, Android-to-desktop TLS, Mac permission prompts, Wi-Fi roaming, finish audio and battery measurements. Container roles are JVM simulations.
