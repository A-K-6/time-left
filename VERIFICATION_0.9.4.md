# Time Left 0.9.4 verification

The Bluetooth feature was first tested on the [development branch](https://github.com/A-K-6/time-left/commit/74a23bcfeab4739d9a7670586aea0517739811be). The [Mac](https://github.com/A-K-6/time-left/actions/runs/50659545752) and [Linux](https://github.com/A-K-6/time-left/actions/runs/50659549367) installation checks passed on Intel and ARM. The release builds use the versioned source and an additional Mac upgrade check from the published 0.9.3 installer.

## Nearby connections

The tests use disposable profiles and synthetic app data. They exercise the real sync protocol and simulate the Bluetooth radio with fragmented byte streams. They cannot establish radio range, sleep behavior or OS permission prompts on physical hardware.

- A phone introduced a Mac and tablet with no LAN. The phone went offline. The Mac and tablet exchanged independent timer edits directly. Disabling automatic links stopped their session.
- A device without approval was refused even while a LAN invitation was open. Old callbacks after a restart were rejected. Revoking a peer closed its connection and removed its cached report.
- Two clients merged offline changes over Bluetooth, switched to an authenticated private network, then resumed Bluetooth when that network disappeared.
- A timer edit reached the other client during a 400-app transfer. Clearing reports or withdrawing consent stopped partial transfers.
- In separate network namespaces, clients using Conscrypt and SunJSSE each initiated sync and exchanged multi-day reports of 512 apps per day. Only the simulated radio streams crossed between them.

## Reproduce

See [build setup](README.md#build-and-test) and [release checks](docs/releasing.md). Use a private display and disposable profiles. Network probes expect Docker with the Temurin 17 JRE image cached. The Linux Bluetooth checks use PyGObject and a disposable D-Bus service.

```sh
scripts/check.py --all --offline
/usr/bin/python3 -IB scripts/test_bluetooth.py
scripts/check-bluetooth.sh
scripts/check-linked-devices.sh
TL_TEST_CYCLES=12 TL_TEST_EXPIRY=1 scripts/check-nearby.sh
node --test browser-extension/tests/*.mjs
```

## Physical device checks

1. Install 0.9.4 over 0.9.3 with existing pairings. Confirm device IDs, timer history, app and site summaries and sharing preferences survive. Bluetooth sync should start off.
2. Follow [Bluetooth setup](docs/nearby-devices.md#catch-up-over-bluetooth). Deny permission on one device and verify shared Wi-Fi still works. Grant permission and move the phone to mobile data while the Mac stays on Wi-Fi.
3. Look for **Bluetooth · Up to date** and test changes in both directions. Check that the Mac and tablet can continue after the phone leaves. Test screen time sharing off, then on at both ends.
4. Leave Bluetooth range, edit independently and return. Test sleep and wake, screen off, radio off and on, revocation and reconnection on a shared network. Verify no new pairing approval is needed for an existing trusted device.

Mac installers are unsigned and unnotarized. Installation tests on CI do not establish Gatekeeper behavior after a browser download.
