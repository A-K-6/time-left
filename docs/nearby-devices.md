# Connect devices

Available from Android 0.8.0 and desktop 0.4.0. Local sync is off by default.

## Pair once

1. Open **Devices** on the timer. In earlier versions, use **Setup → Nearby devices** on Android or **Settings → Nearby devices** on desktop. Turn on local sync on each device. Give them recognizable names.
2. On one device choose **Show QR**. With trusted devices already present, Android shows this under **Pair another device**. On the other use **Scan QR** on Android, **Read QR image** on desktop or paste the displayed code. Keep the image and text private. An invitation expires in two minutes.
3. Compare the ten characters on the requesting device with the approval screen. Approve only a match. Stay on this screen until both sides say **Connected · Up to date**. On Today, **Devices · 1/2** means one of two trusted peers has confirmed the current state.
4. Pair a phone with each computer and tablet that should exchange changes with it. For a direct connection between the other devices, enable automatic links as described below or pair them manually.

Try a short focus on a computer. Pause on the tablet, resume on the phone and check that all connected devices show one completion. Leave a device offline, change a duration and reconnect. If the phone is the only link, wait for the relevant sync time before leaving either network.

## Link a Mac and tablet through a phone

Update all three to 0.9.2 or newer. Keep the existing phone pairings. Open **Devices**, enable **Automatic links** on each device and let the phone connect to both. Wait until the Mac and tablet list each other. Pause a timer on one and resume on the other with the phone offline.

This option starts off. Each participating manual pairing can introduce its other participating manual peers. It shares names, certificate fingerprints and sometimes a private address. Only enable it with devices you trust to approve new links. Automatically added peers cannot introduce further devices. Each device can have up to 16 peers.

Turn off Automatic links to remove the links added this way on this device. Removing an introducing device also removes links that depended on it. Revoke a peer everywhere it is linked. A revoked ID stays blocked from automatic introductions until you approve it manually again or reset the identity.

## Connect across networks

Pair first. If you have a host reachable from both networks, run the [optional relay](../relay/README.md) on it. In **Devices → Connect across networks**, enter the same address on each device, for example `relay.example.org:42879`. Clear the field to return to local connections only. No relay is configured by default.

Both devices must be online. Each opens an outbound TCP connection. The relay can see IP addresses, a stable pair identifier, timing and traffic volumes. The devices authenticate each other and encrypt the contents end to end. The relay cannot approve pairings or deliver offline messages. Devices retry after interruptions and prefer the local route when it becomes available again.

## What syncs

- One current timer, including focus, break, long break, free time and event countdowns. The receiving device sees a generic label. A running timer uses its deadline, a paused timer its remaining duration. Keep device clocks accurate.
- Default lengths, long-break interval and daily goal. Each field merges independently.
- Up to 1,000 recent focus completions in 30 days, beginning with local sync. Earlier history and long-term totals remain local. Recent changes can propagate through other paired devices. Day boundaries use the receiving device’s time zone.
- Personal titles, raw calendars, OAuth data, notification access, quiet rules, raw usage events, distraction marks, sounds, permissions and update settings stay local.
- [Screen time](screen-time.md) is a separate choice. Only devices with sharing on at both ends exchange their own seven days of app and site summaries. Received reports do not pass through a third device.
- A rest planned for one focus stays on the device where you chose it. Pausing or extending that focus on a paired device keeps the original plan intact. Once a break starts, the running timer syncs as usual. Each device controls its own widget, notification and panel visibility. Checking GitHub for updates is independent and optional.

The newest session start wins. Within a session, stop or completion beats an offline pause. Other competing edits use the latest device timestamp with a stable tie break. Each completed focus ID counts once. If two devices finish the same focus at different times while offline, the earliest completion sets the day credited for that focus. Different sessions completed independently can both count. Only the starting device normally gives a finish alert. If it is asleep or unavailable, another device does not take over that alert.

## Connection problems

- **Looking for a device** — Use the same private IPv4 subnet and allow local network access. A fresh code can include private addresses for a direct connection when multicast is blocked. Guest networks that isolate clients can block both routes.
- **Earlier versions** — Let the older device show its code, or choose the option for older versions on the new device. This path requires multicast. Upgrade both ends for direct pairing and faster changes.
- **Offline · Changes pending** — Keep the app open on both ends. Check Wi-Fi, firewall, VPN routes and both clocks. A device retries automatically. A device that has been offline for a while may take longer. If both addresses changed and discovery is blocked, use a configured relay, restore discovery or pair again.
- **Connection blocked** — Follow the hint next to the device. Correct a bad clock and allow future-dated edits to become valid. Update both apps if a message cannot be read. An interrupted approval can leave a one-sided pairing. Revoke that entry and start again.
- **Lost or replaced device** — Compare the ID beside the device name. Revoke it on every directly paired device. Existing copies remain. If the local key was lost, turn sync off and confirm **Reset pairing**. Remove the old entry elsewhere, then pair again. This leaves your own timer and progress intact.

## Privacy and platform limits

No account, internet connection or hosted relay is required. Discovery can announce a stable certificate fingerprint and listening port on UDP 239.255.42.78 port 42878. Other LAN users can see those announcements. No names or timer data are in them. State travels over mutual TLS with approved identities. Keep the identity file private and never copy it between devices. The app remembers approved devices’ private addresses, sync times and the last confirmed state fingerprint.

Android runs a connected-device foreground service with a Wi-Fi multicast lock. Allow Time Left to post notifications to see the service in the notification shade. Battery restrictions, sleep and force-stop can delay sync. Reopen after reboot or force-stop. On Mac, allow local network access and incoming connections if prompted. Desktop sync stops when the app quits. Turning local sync off stops discovery and connections and retains trust.

See [Sync architecture](../SYNC_ARCHITECTURE.md) for merge rules and retention limits, and [Verification](../VERIFICATION_0.9.1.md) for test commands and physical acceptance gaps.
