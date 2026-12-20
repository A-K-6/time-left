# Performance of Time Left 0.9.0-rc.1

Measurements from December 19–20, 2026 on Ubuntu 26.04.1 x86-64, Ryzen 9 9955HX, Temurin 17.0.21. Android used AOSP API 35 emulators. Desktop used Xvfb at 1600 × 1000. Docker clients had isolated network namespaces on this same machine. All appointments, histories and pairings were synthetic. Results are specific to these runs. Each triplet is p50 / p95 / maximum in milliseconds unless marked otherwise. p95 uses nearest rank, so for ten samples it equals the maximum.

## Nearby

The old request loop could wait an entire polling interval on either side of an edit. On the original TL1 exchange, 20 edits in each direction gave p95 of **968 ms and 1,968 ms**. With both ends on the candidate, the same test gave **3 ms in each direction**. Only a committed change wakes the link. Idle links use heartbeats. Old peers keep their original exchange.

| Observation | Samples | p50 / p95 / max |
| --- | ---: | ---: |
| Connected edit, multicast available, each direction | 20 each | 2 / 3 / 4 |
| Connected edit, discovery port blocked, each direction | 20 each | 2 / 3 / 4 |
| Join to incoming request, multicast only | 20 | 1,937 / 1,952 / 2,029 |
| Approval to confirmed agreement | 20 | 2,019 / 2,023 / 2,024 |
| Trusted restart to confirmed offline merge | 20 | 15 / 24 / 30 |
| Direct join to request with added delay and loss | 5 | 193 / 518 / 518 |
| Approval to agreement with added delay and loss | 5 | 1,833 / 2,299 / 2,299 |
| Restart to confirmed merge with added delay and loss | 5 | 332 / 380 / 380 |

[LanProbe](core/src/test/kotlin/dev/calendarquiet/core/LanProbe.kt) alternates timer starts with a setting change. It discards one warmup per direction and samples the receiving state every 2 ms using the shared host clock. This includes mutual TLS transport on an established link and in-memory merge. It excludes platform storage and painting. [RecoveryProbe](core/src/test/kotlin/dev/calendarquiet/core/RecoveryProbe.kt) measures through confirmation after reconstructing the trusted client, with different edits on each side. The loss test applies 60 ms delay and 2% loss, seed 42, only to the scanner's outgoing interface. Direct addressing also changes the discovery path. These figures do not predict roaming delay during sleep, changing DHCP leases, firewalls or a long retry backoff.

The Android full-screen display initially lagged the dial by one displayed second in 20 paired reads. Both now derive their digits from the same deadline rule. On two emulators sharing the host clock, 49 of 60 paired observations were identical and 11 differed by one digit across a boundary. Across 16 observed transitions the widest conservative interval between the two changes was 966 ms, using the request start before a change and response end after it. This bounds only the observed samples.

In a separate two-client check, each container had zero outgoing UDP datagrams and TCP segments over six unpaired seconds. Over 12 idle connected seconds they sent one UDP datagram each and five and six TCP segments respectively. After disabling both and allowing one second for teardown, both were silent for 13 seconds. These are Linux network namespace counters, including TCP acknowledgments.

### Snapshot cost

[Codec experiment](scripts/wire-benchmark/src/main/kotlin/WireBench.kt) with five settings, a running focus and a varying number of completions. Each row round-tripped the same fields. Production TL1 also validates the protocol and bounds. The experimental codecs map data objects without these checks. Each encoder used uncached input. There were 1,000 timed samples at 0 and 100 completions and 300 at 1,000, following warmup.

| Encoding | Bytes at 0 / 100 / 1,000 | Encode p95 at 1,000, µs | Decode p95 at 1,000, µs |
| --- | ---: | ---: | ---: |
| TL1 including Base64 | 548 / 6,680 / 61,880 | 120.23 | 119.07 |
| Gson | 791 / 6,090 / 53,790 | 93.98 | 85.07 |
| kotlinx.serialization JSON | 791 / 6,090 / 53,790 | 56.35 | 85.35 |
| Positional JSON | 463 / 5,762 / 53,462 | 120.86 | 97.06 |
| kotlinx.serialization CBOR | 658 / 5,358 / 47,658 | 59.61 | 74.72 |

Keep TL1. CBOR saved 14,222 bytes on the largest measured focus sample, but serializing even that TL1 sample took a fraction of a millisecond. Matching peers skip the snapshot. A second wire format would require a compatibility and validation path for every installed client. Reconsider incremental transfer if observed device traffic or larger histories justify it.

## Desktop and calendars

| Measurement | n per build | 0.4.3 preview | Candidate |
| --- | ---: | ---: | ---: |
| Fresh process, app entry to painted Start focus | 10 | 311.85 / 427.19 / 427.19 | 311.97 / 321.47 / 321.47 |
| Hide and show the existing window | 40 | 0.63 / 1.22 / 11.72 | 0.47 / 0.78 / 2.39 |
| Start, pause, resume or reset to next enabled action | 200 | 3.93 / 15.94 / 31.91 | 5.61 / 11.84 / 29.46 |
| First Calendar panel open | 10 | Different navigation | 47.95 / 55.66 / 55.66 |
| Reopen Calendar | 30 | Different navigation | 16.02 / 23.27 / 24.92 |
| Group 500 appointments into a month | 30 | 2.280 / 4.122 / 4.900 | 0.161 / 0.271 / 0.315 |
| Group 10,000 appointments into a month | 30 | 27.411 / 28.849 / 29.802 | 1.854 / 2.626 / 2.693 |

[DesktopProbe](scripts/DesktopProbe.java) starts after JVM initialization with a new profile, waits for Swing and the display server, then uses actual controls. It does not time the native launcher or compositor. Median startup was essentially flat. The desktop timings preceded the final recovery-label fix. The median timer action took 1.68 ms longer as writes became serialized and durable before publication. Tail time improved in this sample. In one 15-second idle window per build, process CPU was 20 ms on each. Used Java heap at that point was 22.7 MB and 14.2 MB. Heap occupancy depends on collection timing.

Class loading and a flight recording identified calendar construction on the path to the timer. In the isolated eager vs lazy experiment, median startup moved from 328 to 302 ms and first open from 34 to 50 ms. Today still reads the agenda immediately. The full editor is created on demand. [CalendarProbe](scripts/CalendarProbe.java) compares the original per-event date calculation against reused boundaries for March in New York. It checks every row on five warmups and 30 measured runs. Android now does this grouping off the main thread.

In a separate 1,000-action repeat under a 96 MiB heap cap, the probe requested garbage collection and sampled every 100 actions. Used heap from action 100 to 1,000 went from 6.86 to 6.94 MB on the preview and 6.81 to 6.89 MB on the candidate. Thread counts stayed at 11 and 12 respectively. This short run cannot exclude a slow leak.

On a private D-Bus with fresh Evolution Data Server 3.56.2 profiles, two default sources took 10.131 / 10.138 / 10.143 seconds before and 5.132 / 5.136 / 5.136 seconds after, listed as three individual sorted runs. The local file backend now uses the [non-waiting ECal connection option](https://gnome.pages.gitlab.gnome.org/evolution-data-server/libecal/type_func.Client.connect_sync.html). Applying it to contacts lost a birthday on first read. Keeping the wait for contacts restored it in all three cold checks. A provider can still take seconds, so work happens in the background.

## Android

| Measurement | Shipped 0.8.0 | Candidate |
| --- | ---: | ---: |
| Displayed, 10 process relaunches | 583.5 / 1,072 / 1,072 | 280.5 / 298 / 298 |
| Fully drawn, same launches | 583.5 / 1,072 / 1,072 | 370.5 / 397 / 397 |
| PSS after launches, KiB | 24,520 | 26,663 |
| Timer and calendar journey, pooled frame times | 6.231 / 18.295 / 196.134 | 6.083 / 16.836 / 135.377 |
| Missed frame deadlines / recorded frames | 16 / 2,427 | 21 / 2,435 |
| Median process CPU per journey, ms | 2,096 | 2,110 |
| Median PSS per journey, KiB | 41,869 | 44,719 |

Cold starts use ActivityTaskManager timestamps on the same 720 × 1600 phone emulator, density 320, production-signed APKs, idle timer and sync off. The candidate had one retained completion and a saved pairing. Data, compilation and filesystem caches can differ between these sequential runs. The first frame can precede restored state, so compare fully drawn as well.

In three 30-second samples on the signed candidate with sync off, the idle and paused timer rendered zero additional frames. A running timer rendered 30 frames and used about 150 ms of process CPU, including 40 ms on the main thread. The process counter recorded zero additional 10 ms ticks in each inactive sample. The separately sampled main thread registered one tick while paused. These short gfxinfo and process-stat observations exclude system notification and launcher rendering.

The [journey driver](app/src/androidTest/java/dev/calendarquiet/PerformanceRunner.java) runs six timer–calendar round trips with scrolling, five runs per build on a 640 × 1280 emulator at font scale 1.0. These optimized APKs use a common test key for instrumentation. No metric callbacks were dropped. The baseline alternated with an intermediate build. The table uses the separate final candidate repeat. The intermediate build measured p95 16.850 ms and 18 missed deadlines in 2,416 frames. The final candidate still used more memory and missed more deadlines than 0.8.0 despite the lower p95. Profile long sessions and low-memory physical devices before drawing battery or smoothness conclusions.

## Reproduce

See [verification](VERIFICATION_0.9.0.md) for SDK, network and emulator setup. Run Android instrumentation only on a disposable emulator signed with the same test key as the driver. Keep benchmark keys separate from production.

```sh
./gradlew :desktop:installDist :core:jar
xvfb-run -a -s '-screen 0 1600x1000x24' scripts/benchmark-desktop.sh desktop/build/install/time-left/lib 10
java -Xms128m -Xmx256m -cp 'desktop/build/install/time-left/lib/*' scripts/CalendarProbe.java
./gradlew -p scripts/wire-benchmark run
./gradlew -PperformanceTests=true :app:assembleDebugAndroidTest
scripts/benchmark-timer.sh "$EMULATOR_SERIAL"
```
