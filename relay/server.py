"""Time Left TCP relay. Only the two endpoints can authenticate the connection."""

import argparse
import asyncio
import re


MAX_CLIENTS = 64
HEADER_SECONDS = 3
WAIT_SECONDS = 12
IDLE_SECONDS = 30
HALF_CLOSE_SECONDS = 5
SESSION_SECONDS = 3600
MAX_BYTES = 64 * 1024 * 1024
HEADER_SIZE = 48
HEADER = re.compile(rb"TLR1([01])([A-Za-z0-9_-]{43})")


class Relay:
    def __init__(self):
        self.clients = set()
        self.waiting = {}

    def client(self):
        return Client(self)


class Client(asyncio.Protocol):
    def __init__(self, relay):
        self.relay = relay
        self.header = bytearray()
        self.key = self.peer = self.timer = self.lifetime = None
        self.sent = 0
        self.eof = False

    def connection_made(self, transport):
        self.transport = transport
        if len(self.relay.clients) >= MAX_CLIENTS:
            transport.abort()
            return
        self.relay.clients.add(self)
        self.timeout(HEADER_SECONDS)

    def timeout(self, seconds):
        if self.timer:
            self.timer.cancel()
        self.timer = asyncio.get_running_loop().call_later(seconds, self.stop)

    def data_received(self, data):
        if self.peer:
            self.sent += len(data)
            if self.sent > MAX_BYTES:
                self.stop()
                return
            self.peer.transport.write(data)
            self.timeout(IDLE_SECONDS)
            return

        if self.key or len(self.header) + len(data) > HEADER_SIZE:
            self.stop()
            return
        self.header.extend(data)
        if len(self.header) < HEADER_SIZE:
            return
        match = HEADER.fullmatch(self.header)
        if not match:
            self.stop()
            return
        self.side, self.key = match.groups()
        other = self.relay.waiting.get(self.key)
        if other is None:
            self.relay.waiting[self.key] = self
            self.timeout(WAIT_SECONDS)
        elif other.side == self.side:
            self.stop()
        else:
            del self.relay.waiting[self.key]
            self.peer, other.peer = other, self
            for client in (self, other):
                client.timeout(IDLE_SECONDS)
                client.transport.write(b"\x01")
            self.lifetime = asyncio.get_running_loop().call_later(SESSION_SECONDS, self.stop)

    def pause_writing(self):
        # Apply backpressure to the sender when this receiver falls behind.
        self.peer.transport.pause_reading()

    def resume_writing(self):
        if not self.peer.eof:
            self.peer.transport.resume_reading()

    def eof_received(self):
        if not self.peer:
            self.stop()
            return False
        self.eof = True
        self.peer.transport.write_eof()
        self.timeout(HALF_CLOSE_SECONDS)
        if self.peer.eof:
            self.transport.close()
            self.peer.transport.close()
        return True

    def connection_lost(self, exc):
        self.release()
        # After two clean half-closes, let the other side drain its final reply.
        if self.peer and (exc or not (self.eof and self.peer.eof)):
            self.peer.abort()

    def release(self):
        self.relay.clients.discard(self)
        if self.relay.waiting.get(self.key) is self:
            del self.relay.waiting[self.key]
        if self.timer:
            self.timer.cancel()
        if self.lifetime:
            self.lifetime.cancel()

    def abort(self):
        if self in self.relay.clients:
            self.release()
            self.transport.abort()

    def stop(self):
        self.abort()
        if self.peer:
            self.peer.abort()


async def serve(host, port):
    listener = await asyncio.get_running_loop().create_server(Relay().client, host, port, backlog=MAX_CLIENTS)
    async with listener:
        print(listener.sockets[0].getsockname()[1], flush=True)
        await listener.serve_forever()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=42879)
    args = parser.parse_args()
    try:
        asyncio.run(serve(args.host, args.port))
    except KeyboardInterrupt:
        pass
