import asyncio
import socket
import unittest
from unittest.mock import patch

import server


LEFT = b"TLR10" + b"A" * 43
RIGHT = b"TLR11" + b"A" * 43


class RelayTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.relay = server.Relay()
        self.listener = await asyncio.get_running_loop().create_server(self.relay.client, "127.0.0.1", 0)
        self.port = self.listener.sockets[0].getsockname()[1]
        self.addAsyncCleanup(self.listener.wait_closed)
        self.addCleanup(self.listener.close)

    async def connect(self, hello=b""):
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        self.addCleanup(writer.close)
        writer.write(hello)
        return reader, writer

    async def expect(self, reader, data):
        if data:
            self.assertEqual(await asyncio.wait_for(reader.readexactly(len(data)), 2), data)
        else:
            self.assertEqual(await asyncio.wait_for(reader.read(1), 2), b"")

    async def pair(self):
        left = await self.connect(LEFT)
        right = await self.connect(RIGHT)
        await self.expect(left[0], b"\x01")
        await self.expect(right[0], b"\x01")
        return left, right

    async def test_only_opposite_sides_of_the_same_key_can_exchange_bytes(self):
        a, send_a = await self.connect(LEFT[:3])
        send_a.write(LEFT[3:])
        other, _ = await self.connect(b"TLR11" + b"B" * 43)
        duplicate, _ = await self.connect(LEFT)
        await self.expect(duplicate, b"")
        b, send_b = await self.connect(RIGHT)
        await self.expect(a, b"\x01")
        await self.expect(b, b"\x01")
        data = bytes(range(256)) * 2048
        send_a.write(data)
        send_a.write_eof()
        await self.expect(b, data)
        await self.expect(b, b"")
        send_b.write(b"final reply")
        send_b.write_eof()
        await self.expect(a, b"final reply")
        await self.expect(a, b"")
        self.assertFalse(other.at_eof())
        await self.pair()

    async def test_bad_version_side_key_and_early_data_are_rejected(self):
        for hello in (b"BAD!" + LEFT[4:], b"TLR12" + LEFT[5:], LEFT[:-1] + b"\n", LEFT + b"x"):
            reader, _ = await self.connect(hello)
            await self.expect(reader, b"")

    async def test_final_reply_drains_even_if_sender_disconnects_first(self):
        (a, sender), (b, receiver) = await self.pair()
        # Queue a final reply larger than the outbound socket buffer.
        data = bytes(600000)
        for client in self.relay.clients:
            client.transport.get_extra_info("socket").setsockopt(socket.SOL_SOCKET, socket.SO_SNDBUF, 4096)
            client.transport.set_write_buffer_limits(high=len(data))
        receiver.write_eof()
        await self.expect(a, b"")
        sender.write(data)
        sender.write_eof()
        await self.expect(b, data)
        await self.expect(b, b"")

    async def test_disconnected_waiter_releases_its_slot(self):
        reader, writer = await self.connect(LEFT)
        writer.write_eof()
        await self.expect(reader, b"")
        await self.pair()

    async def test_capacity_includes_slow_headers_and_releases_after_timeout(self):
        with patch.object(server, "MAX_CLIENTS", 2), patch.object(server, "HEADER_SECONDS", 0.2):
            slow, _ = await self.connect(b"T")
            waiting, _ = await self.connect(LEFT)
            excess, _ = await self.connect()
            await self.expect(excess, b"")
            await self.expect(slow, b"")
            peer, _ = await self.connect(RIGHT)
            await self.expect(waiting, b"\x01")
            await self.expect(peer, b"\x01")

    async def test_timeouts_reclaim_waits_stalls_half_closes_and_live_sessions(self):
        with patch.object(server, "WAIT_SECONDS", 0.05):
            waiting, _ = await self.connect(LEFT)
            await self.expect(waiting, b"")
        for limit in ("IDLE_SECONDS", "HALF_CLOSE_SECONDS", "SESSION_SECONDS"):
            with patch.object(server, limit, 0.05):
                (a, writer), (b, _) = await self.pair()
                if limit == "HALF_CLOSE_SECONDS":
                    writer.write_eof()
                await self.expect(a, b"")
                await self.expect(b, b"")

    async def test_byte_budget_stops_both_directions(self):
        with patch.object(server, "MAX_BYTES", 4):
            (a, writer), (b, _) = await self.pair()
            writer.write(b"1234")
            await self.expect(b, b"1234")
            writer.write(b"5")
            await self.expect(a, b"")
            await self.expect(b, b"")


if __name__ == "__main__":
    unittest.main()
