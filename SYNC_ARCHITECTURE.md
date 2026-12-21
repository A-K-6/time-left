# Nearby sync in Time Left 0.9

[Pair devices and recover a connection](docs/nearby-devices.md) · [Measurements](PERFORMANCE_0.9.0.md) · [Acceptance evidence](VERIFICATION_0.9.0.md)

## Boundary

Local sync starts off. Every device keeps its own state and works without an account, internet connection or coordinator. Pairwise links form a graph. A phone can carry committed changes between two networks without either computer seeing the other. Approvals are pairwise. The optional automatic linking feature delegates introductions to consenting manual peers. Anyone with access to an approved device can change or forward shared state.

| Shared after approval | Kept local |
| --- | --- |
| Device name, current timer ID, kind, timestamps, state, pause remainder | Timer and event titles, raw calendars, visibility, invalidation tokens, guest details |
| Focus, short and long break lengths, long-break interval, daily goal | Boot clock, cycle position, sounds, appearance, alerts, permissions, update settings |
| Up to 1,000 focus IDs and completion instants in 30 days | Earlier personal records, lifetime totals, raw usage events, quiet rules, notification content, OAuth and private keys |
| With separate consent at both ends, seven days of per-device screen, app and optional extension summaries | Built-in Android Chrome and desktop browser totals, distraction marks, browser tokens, previews and previously received reports |

A timer running at opt-in can join the timeline. A new focus completed entirely with sharing off stays private. Turning sync off pauses network traffic. It preserves keys, approvals and receipts, and does not undo changes already shared. Resuming can send changed presets and changes to a previously shared session.

## Starting a saved session

The [startup check](core/src/main/kotlin/dev/calendarquiet/core/NearbyStartup.kt) reads the existing identity and trust records without constructing a new identity. It requires enabled sync, at least one manual pairing and consistent peer approvals. Linked peers still depend on their manual sponsor. Startup is a device-local opt-in, absent from the sync protocol. A failed check leaves the saved data intact.

- Android waits for the normal post-unlock boot broadcast or a package replacement. The receiver checks the local choice, battery restrictions, notification access and trust on the sync queue. The connected-device service checks again before connecting. A redelivered automatic request stays subject to the same checks.
- Mac and Linux write one per-user login entry and record the selected launcher in the profile. A background launch checks both values, the profile lock and saved sync approval before starting a session. A second background launch exits. A manual launch signals the existing process over a private local socket. The signal carries no application data.
- The ordinary LAN and optional Bluetooth paths still own reconnection. Recording and sharing choices remain independent. [Setup and recovery](docs/nearby-devices.md#start-automatically)

## Discovery and trust

1. A local key and self-signed certificate identify each installation. The public ID is a certificate fingerprint. While looking for peers, UDP group `239.255.42.78:42878` receives the protocol marker, ID and listening port. These are visible to other LAN users. An idle client without peers or a pairing attempt skips sending. With all peers connected, advertising drops from every two seconds to every ten.
2. Discovery tracks eligible private IPv4 addresses on active non-loopback, non-point-to-point interfaces. A code can include up to two literal IP and port hints after `@`. The scanner only tries attached private subnets. It does not resolve hostnames. A code is sensitive, even in a screenshot. Hints can reveal private network addresses.
3. TLS checks the expected certificate on a dial. The inviting side admits unknown client certificates only during the invitation window. The requester presents the one-use token and a name inside TLS. The owner checks the displayed ID before approving. Changes flow only after the directly connected peer has been approved and saved. Both sides authenticate subsequent connections against pinned identities.
4. Offers and joins expire after two minutes on a monotonic clock. Cancelling, disabling or revoking clears the current offer and pending request. Active and in-progress links close on disable. A revoked device has to pair again. Remove it on **every directly connected peer**. Revocation cannot recall copies or prevent another trusted device from forwarding them.
5. The local trust file keeps names, pins, the last confirmed state hash, sync times and private endpoints learned from authenticated connections. A cached address is a routing hint and may be reused by an unrelated host. It cannot grant trust. A missing key with retained approvals stops sync. **Reset pairing** is available with sync off, asks for confirmation, clears approvals before removing the old key and leaves the timer and history alone.

## Automatic links and reports

Peers that negotiate `tl2-links` can exchange introduction and report consent flags on an authenticated connection. The older protocol remains available without those features. Each [manual link](core/src/main/kotlin/dev/calendarquiet/core/DeviceLinks.kt) can introduce consenting manual peers by name and pin, with a private routing hint when applicable. Automatic links cannot act as introducers. The local trust file records the introducing pin separately and persists revoked IDs. A device can drop an introduction when the introducer withdraws it. Removing an introducer removes its dependent links.

[Report exchange](core/src/main/kotlin/dev/calendarquiet/core/ReportExchange.kt) sends a full local summary after mutual opt-in or reconnection. During normal operation it checks for changes every 30 seconds. Cached reports are keyed by authenticated peer and replaced on receipt. There is no forwarding of received reports. The sender retains its own date boundaries. Each day is capped at 512 apps and 512 domains. See [retention and controls](docs/screen-time.md).

Android Chrome estimates use separate local daily files. The Android review reads them directly on this device. They never enter the outgoing report, even when sharing predates setup. The only domain totals in the wire format come from the optional extension. The [isolation test](core/src/test/kotlin/dev/calendarquiet/core/LocalSiteTimeTest.kt) compares outgoing bytes before and after recording and reopening.

In 0.9.7 the sharing revision advertised at the start of a round must still match when a report is sent or applied. A clear or opt-out invalidates pending transfers even if sharing is immediately re-enabled. LAN rechecks between 8 KiB writes without changing the frame format. The wire format stays at version 1. Browser delivery receipts, the Android day boundary and a receiver’s date allowance for a peer behind local midnight remain local. The allowance preserves seven sender dates on arrival and ages with the receiver’s calendar. A new snapshot replaces all the old dates for that peer. A disconnected peer may retain an earlier snapshot until reconnection or expiry.

## Transport and recovery

TL1 remains independent of the app version. A new scanner accepts the original invitation. Use **Code for older versions** with old scanners or let the older app invite. The original form needs multicast. The optional TLS ALPN value `tl1-wake` enables exchanging listening ports and starting a round from either end. Older clients keep the one-second polling exchange. There is no plaintext fallback.

Each round exchanges a digest and name. Matching state needs no snapshot. Otherwise, a length-prefixed Base64 snapshot of at most 70,000 bytes follows, with fixed version, five bounded settings, at most one session and bounded receipts. Check the digest, canonical UUIDs, ranges, byte count and dates before merging. Repeated deliveries are safe within the supported window. Two simultaneous dials resolve to one socket by fingerprint order.

A durable edit wakes the peer without polling. A shared send task coalesces simultaneous wakeups. A merge prompts another digest comparison. Persistent disagreement falls back to heartbeats. A confirmed match for the current revision clears pending status. An in-flight older match cannot confirm a newer edit. After a crash, comparing the local hash with the peer’s stored confirmation restores the pending indication. **Connected** alone is insufficient evidence of agreement.

A four-second outbound heartbeat, nine-second read timeout and 2.5-second connect timeout bound common idle failure paths. Failed cached dials back off with jitter up to 32 seconds. Fresh discovery after silence, route changes and successful authentication reset or bypass delays. Workers are bounded and duplicates per peer are suppressed. Reconnect may take longer after a long outage, especially with multicast blocked. Each approved identity keeps the two most recent distinct private IPv4 addresses with their verified ports. Only attached private addresses qualify for a retry. A new code for an existing peer can supply fresh hints if both addresses have changed and discovery is blocked. The same saved identity must authenticate before a hint becomes a stored address. Removing trust cancels an outstanding reconnect and drops both addresses. Client isolation, VPN routing and firewalls can block even direct access.

## Nearby Bluetooth transport

Since 0.9.4 a separate local preference enables [Bluetooth Low Energy](core/src/main/kotlin/dev/calendarquiet/core/Bluetooth.kt). The app only looks for missing, approved peers. Initial pairing still requires a private network. A successful authenticated LAN session replaces a Bluetooth session. Losing the LAN or radio triggers discovery again. Simultaneous dials on the same transport use the same fingerprint ordering on both ends.

Advertisements request only the Time Left service UUID. A read-only characteristic returns an 18-byte value consisting of a dynamic two-byte little-endian L2CAP PSM and a 16-byte ASCII hint derived from the certificate fingerprint and a 15-minute window. Adjacent windows allow some clock skew. Hints are public and can be correlated with a known device ID. They select potential peers and grant no access.

Both ends require the pinned TLS identities and the `tl2-ble-1` protocol over the byte stream. The Bluetooth channel carries no invitation exchange, listening port or LAN address. It uses the same state comparison, direct-only introductions, revocation and mutual report consent as LAN sync. Slow timer snapshots use acknowledgements between 8 KiB chunks and a 20-second read timeout. Each timer round carries up to 8 KiB of a report in each direction, prefixed with the remaining byte count. Both peers start another round immediately while either report is incomplete. A consent change discards partial reports. Only a complete validated report can replace the cached copy. The previous LAN framing remains unchanged.

Android adapts the radio streams to an in-process socket pair. Desktop uses a local helper for CoreBluetooth or BlueZ. A single-use loopback connection with a fresh credential passed on private standard input carries each desktop stream to the JVM. The helper never receives a trust store or decrypted reports. There is no rendezvous, relay, external lookup, public endpoint or always-on hub.

Run `scripts/check-bluetooth.sh` with the cached Temurin 17 JRE Docker image to test the real sync protocol over simulated radios and an isolated LAN. On Linux, `/usr/bin/python3 -IB scripts/test_bluetooth.py` checks the channel format, packet boundaries and GATT behavior on a disposable bus. The Mac helper's `--check` exercises records and stream copying without requesting Bluetooth permission. These checks do not establish radio interoperability.

Before release, pair disposable Android, Mac and Linux installations on one network. Move them to separate networks within radio range. Verify both connection directions, phone-free Mac–tablet catch-up, simultaneous edits and report consent. Turn Bluetooth off and on, move out of range and back, resume from sleep and restore the shared LAN. Verify that revocation closes the radio link, a denied permission leaves LAN sync available and no new pairing prompt appears over Bluetooth.

## What wins

| Concurrent actions | Result |
| --- | --- |
| Change two presets | Merge each of the five fields separately. An untouched default has a zero stamp. |
| Change the same preset, pause, resume or extend | Compare a time advanced past the latest observed edit and a UUID tie-breaker. Equal stamps also have deterministic value ordering. |
| Start different timers offline | The later creation stamp wins the single current slot. The session ID breaks ties. Finished independent focuses can both count. |
| Stop or complete versus pause or resume | A terminal state beats an active edit of the same session. Terminal edits compete by stamp. A known completion receipt also rules out a stale active copy. |
| Finish the same focus twice | Merge by ID and keep the earliest completion. Reconcile a changed date instead of adding a second credit. Each receiver uses its local calendar day. |
| Incorrect clocks | Peer stamps over five minutes ahead are refused, with a clock warning and automatic retry. Saved local receipts survive a rollback. A slow clock can still lose a concurrent edit. |

This is a bounded current-state protocol. It does not keep a vector clock, a tombstone for every stopped timer, or a permanent global ledger. Backups replayed outside the receipt window, independently reconstructed old sessions, disconnection beyond retention and large clock corrections cannot be given unlimited exactly-once guarantees. Accurate clocks matter for shared deadlines. Local break-cycle position and lifetime totals can legitimately differ.

## Storage and alerts

Android serializes timer edits, wakeups and incoming merges under the timer mutex. Desktop uses one storage queue per running app. Commit timer, progress and replica together before publishing. Failed writes leave the previous committed state authoritative. Desktop files use private temporary files, a content flush and atomic replacement. This protects interrupted replacements and does not establish power-loss durability on every filesystem.

Duration timers on Android use elapsed time when the boot ID matches. Desktop and reboot recovery use saved wall deadlines. Calendar countdowns keep their chosen deadline when the underlying event moves. A mirrored timer normally stays silent at completion. The starter owns the alert, so there is no automatic failover if that device is asleep. On Android the ongoing service and network access remain subject to system restrictions. On desktop quit closes sync.

The implementation lives in [Discovery](core/src/main/kotlin/dev/calendarquiet/core/Discovery.kt), [Pairing](core/src/main/kotlin/dev/calendarquiet/core/Pairing.kt), [Nearby](core/src/main/kotlin/dev/calendarquiet/core/Nearby.kt) and [Replica](core/src/main/kotlin/dev/calendarquiet/core/Replica.kt). Changes to the allowlist, framing or merge rules need mixed-version and replay tests before release.
