# Optional Time Left relay

Use this when two **already paired** devices cannot reach each other directly.
Both devices open outbound TCP connections to the same host. The relay waits
for a match, then copies bytes in both directions. It never dials a destination,
stores offline messages or approves a device. No account or shared password is
required. Pair first on a trusted local network.

## Run it

Use Python 3.10 or newer with the standard library. From the extracted ZIP,
start a local test listener with `python3 server.py`. In a source checkout, run
these commands in the `relay` directory. It binds to
`127.0.0.1:42879` by default and prints the listening port. Stop it with Ctrl+C.

For devices on separate networks, you need a host both can reach, such as a
server with a public IP address. Run as an unprivileged user. Configure the
host and provider firewalls before exposing the service. For example, to listen
on all IPv4 interfaces on that server, run

```sh
python3 server.py --host 0.0.0.0 --port 42879
```

Allow inbound TCP on that port, preferably only from the devices' networks.
If the host is behind a router, it also needs a reachable address and port
forwarding. A host behind carrier-grade NAT may be unreachable. The two
devices need outbound TCP access, no inbound ports. Enter the same address
on both, for example `relay.example.org:42879`. Use a DNS hostname (ASCII or
Punycode) or a dotted IPv4 address and a port from 1 to 65535. Omit schemes,
paths and credentials. Use one relay process per address. The matching table
is in memory, so separate backends cannot match each other's clients.

This is raw TCP. An HTTP reverse proxy or a network that permits only HTTPS
will not work. Both clients must be online at the same time. Sleep, mobile
background limits, blocked ports and poor connectivity can delay reconnection.

## Trust and limits

The match is public routing information. The apps must authenticate **both**
saved certificate fingerprints with their existing end-to-end TLS connection
before exchanging application data. The relay does not terminate TLS. Someone
who knows a match key can compete for a slot, interrupt a connection or send
invalid bytes. A match alone never authenticates the other device.

The relay can see source IP addresses and ports, a stable pair key, which side
connected, timing, traffic volumes and visible TLS handshake metadata. The key
links repeat visits. Anyone who knows both fingerprints can recompute it. The
request contains no names or raw fingerprints. The server writes no connection
logs or persistent state. Network operators and host infrastructure may still
record metadata.

Anyone who can reach the listener can use two connections to forward arbitrary
bytes or exhaust the available slots. Restrict access, apply external connection
and bandwidth limits, and monitor transfer costs. The built-in bounds apply per
process and per connection. They do not prevent repeated abuse or denial of service.

- Up to 64 connected sockets including partial requests and waiting clients.
- Three seconds for the request, then 12 seconds to find the opposite side.
- Up to one hour per session and 64 MiB in each direction. A slow receiver
  applies backpressure. Each direction must make progress within 30 seconds.
- A half-close leaves up to five seconds for the final reply. Errors and limit
  violations close the affected connection and its paired socket. Clients can
  retry with fresh connections.

## Wire format and tests

The client sends exactly 48 ASCII bytes before any TLS traffic. These are
`TLR1`, one digit (`0` for the lexicographically smaller fingerprint, `1`
for the larger), and a 43-character key. The key is unpadded Base64url of
SHA-256 over the smaller fingerprint, one LF byte and the larger fingerprint,
encoded as UTF-8. A duplicate waiting on the same side is dropped. A match
sends each client one byte `0x01`, then forwards the stream unchanged. There
is no application framing at the relay. A failed match closes without a reply.

Run the loopback tests from the repository root with Python 3 on PATH as
`python3` and the project's usual Gradle prerequisites.

```sh
python3 -B -m unittest discover -s relay -v
./gradlew --rerun-tasks :core:test --tests '*RelayTest'
```
