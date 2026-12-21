# Connect devices

Available from Android 0.8.0 and desktop 0.4.0. Local sync is off by default.

## Pair once

1. Open **Devices** on the timer. In earlier versions, use **Setup → Nearby devices** on Android or **Settings → Nearby devices** on desktop. Turn on local sync on each device. Give them recognizable names.
2. On one device choose **Show QR**. If you already have trusted devices, open **Pair or reconnect a device** first. On the other use **Scan QR** on Android, **Read QR image** on desktop or paste the displayed code. Keep the image and text private. An invitation expires in two minutes.
3. Compare the ten characters on the requesting device with the approval screen. Approve only a match. Stay on this screen until both sides say **Connected · Up to date**. On Today, **Devices · 1/2** means one of two trusted peers has confirmed the current state.
4. Pair a phone with each computer and tablet that should exchange changes with it. For a direct connection between the other devices, enable automatic links as described below or pair them manually.

Try a short focus on a computer. Pause on the tablet, resume on the phone and check that all connected devices show one completion. Leave a device offline, change a duration and reconnect. If the phone is the only link, wait for the relevant sync time before leaving either network.

## Start automatically

From 0.9.6, choose startup separately on each device in **Devices**. Startup is off on new installs and upgrades from before 0.9.6. An upgrade from 0.9.6 keeps each device’s choice. Pair once and leave local sync on. This choice never grants a permission, turns on Bluetooth, adds a peer or changes screen time sharing.

- **Android phone or tablet** — Turn on **Start sync after restart**. Unlock the device after a reboot. Android can also resume sync when it installs an update. Time Left requires notifications for automatic startup, including the **Nearby devices** channel. Look for **Time Left · Device sync**. If the device is restricted or you force-stop the app, open Time Left to reconnect.
- **Mac** — Choose **Start at login** in the installed app. When you sign in, use the menu bar icon to show the timer. If you have turned the menu bar timer off, open Time Left from Applications. If needed, allow it under [Login Items](https://support.apple.com/guide/mac-help/open-items-automatically-when-you-log-in-mh15189/mac). macOS may ask again for local network access after an update.
- **Linux** — Choose **Start at login** in the installed app or extracted portable copy. A desktop session with XDG autostart runs it in the background. Launch Time Left normally to open the existing session, including on desktops without a tray.

<p align="center">
  <a href="../site/screenshots/0.9.6/android-startup.png"><img alt="Start sync after restart on an Android phone" src="../site/screenshots/0.9.6/android-startup.png" width="32%"></a>
  <a href="../site/screenshots/0.9.6/startup.png"><img alt="Startup on in the desktop Devices dialog" src="../site/screenshots/0.9.6/startup.png" width="54%"></a>
</p>

If you move the desktop app, open it in the new location and choose **Update startup**. If **Startup · Paused** appears, check local sync, your trusted devices and your system’s login settings. Time Left leaves changed or disabled system entries alone. A running desktop app still uses your current recording preferences, including when its window is hidden.

Turn off **Start sync after restart** on Android or choose **Turn off startup** on desktop to stop future automatic starts. This keeps your current session. **Turn off sync** stops connections immediately and pauses startup without forgetting approved peers. Re-enable sync to use your saved choices again. To disconnect permanently, revoke the device. Neither option changes your local history.

## Link a Mac and tablet through a phone

Update all three to 0.9.3 or newer. Keep the existing phone pairings. Open **Devices**, enable **Automatic links** on each device and let the phone connect to both. Wait until the Mac and tablet list each other. Pause a timer on one and resume on the other with the phone offline.

This option starts off. Each participating manual pairing can introduce its other participating manual peers. It shares names, certificate fingerprints and sometimes a private address. Only enable it with devices you trust to approve new links. Automatically added peers cannot introduce further devices. Each device can have up to 16 peers.

Turn off Automatic links to remove the links added this way on this device. Removing an introducing device also removes links that depended on it. Revoke a peer everywhere it is linked. A revoked ID stays blocked from automatic introductions until you approve it manually again or reset the identity.

## Moving between networks

Time Left uses no sync server or account. Devices can connect directly on a shared private network or over [Bluetooth](#catch-up-over-bluetooth) when nearby. A Mac left at home and a phone at the office work independently until they have a direct connection again.

- **Leave home.** Pause a timer on your Mac. When your phone shows **Up to date**, it has that change. At the office, your phone can pass it to your linked work computer.
- **Return home.** Changes made at work can travel back the same way. Leave local sync on. Each device remembers up to two recently verified private addresses for each peer, so returning to a familiar network can work even if it blocks discovery.
- **Review a day.** When both devices enable sharing, they exchange their own screen time summaries on reconnection. Your phone can show a cached Mac report while away. It never forwards that report to your work computer.

If the network blocks discovery and both devices have new addresses, open **Devices → Pair or reconnect a device**. Show a fresh QR code on one and scan or paste it on the other. When both still trust each other, this refreshes the connection without deleting either pairing. A network that blocks all traffic between clients also blocks this method.

## Catch up over Bluetooth

Bluetooth sync starts off. An upgrade keeps your existing choice. Install 0.9.4 or newer on both devices. A shared private network is still required for the initial pairing.

1. Pair on a shared private network once. Keep existing pairings. For a Mac and tablet already paired to your phone, enable **Automatic links** on all three and let the phone introduce them.
2. Open **Devices** on each one and turn on **Bluetooth sync**. On Android allow **Nearby devices**. On a Mac allow Bluetooth access when asked. Linux needs BlueZ, Python 3 with PyGObject, and an adapter that supports Bluetooth Low Energy channels.
3. Keep Time Left running and bring the devices within Bluetooth range. A phone using mobile data can now catch up with a nearby Mac on Wi-Fi. Look for **Bluetooth · Up to date** on both. Once the Mac and tablet list each other, they can reconnect without the phone.
4. To see the other device’s daily app and optional extension summaries, turn on **Share screen time** separately on both devices. A timer can finish syncing before a large report arrives.

Time Left prefers the private network when available. It resumes searching over Bluetooth when a device goes missing. Both devices need Bluetooth on, and at least one must be able to advertise while the other can scan. If both only scan, use a shared network. Sleep, battery restrictions, inaccurate clocks, radio congestion and disabled permissions can delay reconnection. Reopen Time Left and check **Devices** on both sides.

Bluetooth sync never accepts a pairing code. Nearby scanners can detect the Time Left service and read a short identifier that changes every 15 minutes. A person who already knows your device ID could recognize it. Time Left does not use this information to determine your location. Turning Bluetooth sync off keeps private network sync available.

## What syncs

- One current timer, including focus, break, long break, free time and event countdowns. The receiving device sees a generic label. A running timer uses its deadline, a paused timer its remaining duration. Keep device clocks accurate.
- Default lengths, long-break interval and daily goal. Each field merges independently.
- Up to 1,000 recent focus completions in 30 days, beginning with local sync. Earlier history and long-term totals remain local. Recent changes can propagate through other paired devices. Day boundaries use the receiving device’s time zone.
- Personal titles, raw calendars, OAuth data, notification access, quiet rules, raw usage events, distraction marks, sounds, permissions and update settings stay local.
- [Screen time](screen-time.md) is a separate choice. Only devices with sharing on at both ends exchange their own seven days of app and optional extension summaries. Built-in Android Chrome time and desktop browser history stay on the recording device, even with sharing on. Received reports do not pass through a third device.
- In 0.9.7, select a linked device and use **Latest report** or **View latest** when its date differs from yours. A missing day stays empty. Each delivery replaces the prior report from that device. Distraction marks are local to the device where you review the report.
- A rest planned for one focus stays on the device where you chose it. Pausing or extending that focus on a paired device keeps the original plan intact. Once a break starts, the running timer syncs as usual. Each device controls its own widget, notification and panel visibility. Checking GitHub for updates is independent and optional.

The newest session start wins. Within a session, stop or completion beats an offline pause. Other competing edits use the latest device timestamp with a stable tie break. Each completed focus ID counts once. If two devices finish the same focus at different times while offline, the earliest completion sets the day credited for that focus. Different sessions completed independently can both count. Only the starting device normally gives a finish alert. If it is asleep or unavailable, another device does not take over that alert.

## Connection problems

- **Looking for a device** — Use the same private IPv4 subnet and allow local network access. A fresh code can include private addresses for a direct connection when multicast is blocked. Guest networks that isolate clients can block both routes.
- **Earlier versions** — Let the older device show its code, or choose the option for older versions on the new device. This path requires multicast. Upgrade both ends for direct pairing and faster changes.
- **Offline · Changes pending** — Keep the app open on both ends. Check Wi-Fi, firewall, VPN routes and both clocks. A device retries automatically. A device that has been offline for a while may take longer. If both addresses changed and discovery is blocked, [try a fresh code](#moving-between-networks).
- **Connection blocked** — Follow the hint next to the device. Correct a bad clock and allow future-dated edits to become valid. Update both apps if a message cannot be read. An interrupted approval can leave a one-sided pairing. Revoke that entry and start again.
- **Lost or replaced device** — Compare the ID beside the device name. Revoke it on every directly paired device. Existing copies remain. If the local key was lost, turn sync off and confirm **Reset pairing**. Remove the old entry elsewhere, then pair again. This leaves your own timer and progress intact.

## Privacy and platform limits

Local sync works offline. Discovery can announce a stable certificate fingerprint and listening port on UDP 239.255.42.78 port 42878. Other LAN users can see those announcements. No names or timer data are in them. State travels over mutual TLS with approved identities. Keep the identity file private and never copy it between devices. The app remembers approved devices’ private addresses, sync times and the last confirmed state fingerprint.

Android runs a connected-device foreground service with a Wi-Fi multicast lock. Allow Time Left to post notifications to see the service in the notification shade. Battery restrictions, sleep and force-stop can delay sync. Open the app after a force-stop or if automatic startup is off. On Mac, allow local network access and incoming connections if prompted. Desktop sync stops when the app quits. Turning local sync off stops discovery and connections and retains trust.

See [Sync architecture](../SYNC_ARCHITECTURE.md) for merge rules and retention limits, and [0.9.7 verification](../VERIFICATION_0.9.7.md) for test commands and hardware checks.
