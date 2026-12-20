# Time Left 0.9.3 verification

Time Left syncs over direct local connections. It uses no external service to find peers or transport data. Devices on isolated networks catch up when they have a local connection again. A paired phone can carry timer changes between networks. Each device shares only its own screen time summaries, with consent at both ends.

## Direct connections

The following checks use synthetic data, disposable profiles and isolated Docker networks without published ports. The roles run the shared JVM code, so these checks do not establish physical-device behavior.

- A phone introduced a Mac and tablet while discovery was blocked. The two exchanged app and site summaries only with mutual consent and continued to sync with the phone offline. Turning sharing off removed the received copy. Turning it on again refreshed the copy without another edit.
- The tablet left the home network. The Mac changed the break duration while the tablet changed the focus duration and recorded more app time. Both showed pending changes. After the Mac joined the tablet at work, both received the edits. After a restart at home, they reconnected with discovery blocked and the phone offline. Revoking the tablet removed both addresses, and revocation survived restart and reconnection to the phone.
- When discovery was blocked and both addresses changed, using a fresh code restored a connection without replacing either identity or requiring a second approval. An incorrect identity failed. Revoking trust during a pending connection stopped the fallback dial.
- Five simulated clients started with 0.9.2 phone pairings, then upgraded. All retained the same IDs and approvals. After enabling automatic links, each client connected to four peers and could review five distinct daily reports with sharing enabled. Changes propagated with the phone offline. Restart retained the connections and reports. Disabling automatic links removed the introduced devices and cached reports.

## Reproduce

See [build setup](README.md#build-and-test) and [release checks](docs/releasing.md). The connection probes use a local Docker image named `eclipse-temurin:17-jre`. Run with a private display and isolated test profiles.

```sh
scripts/check.py --all --offline
python3 -B scripts/test_workflow.py
node --test browser-extension/tests/*.mjs
scripts/check-linked-devices.sh
TL_TEST_CYCLES=8 TL_TEST_EXPIRY=1 scripts/check-nearby.sh
```

For mixed versions, set `TL1_PROBES` to an absolute path containing the previous version’s `core/build/nearby-probes`. For packet loss, set `TL_NETEM_IMAGE` to a local image containing `tc`. The impairment applies to a disposable scanner network namespace. The upgrade, browser and package checks use separate test profiles outside these commands.

## Limits

Android instrumentation compiles separately from device execution. Physical Android upgrades, mobile power restrictions, sleeping devices and real Wi-Fi transitions still need checks. Mac installers are unsigned and unnotarized. See [pairing and recovery](docs/nearby-devices.md) and [screen time](docs/screen-time.md) for user setup.
