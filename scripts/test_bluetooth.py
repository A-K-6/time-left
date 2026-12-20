"""Offline Linux transport and interoperability checks. No system bus or radio access."""
import importlib.util
import os
import select
import socket
import struct
import subprocess
import sys
import threading
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("timeleft_ble", ROOT / "desktop/src/main/resources/bluetooth.py")
ble = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ble)
HINT = "0123456789A_b-CD"


class BluetoothTest(unittest.TestCase):
    def test_slow_stale_discoveries_cannot_starve_a_new_device(self):
        found = {"a": {ble.DEVICE: {"Adapter": "/adapter", "UUIDs": [ble.SERVICE], "RSSI": -71}},
                 "b": {ble.DEVICE: {"Adapter": "/adapter", "UUIDs": [ble.SERVICE], "RSSI": -60}},
                 "c": {ble.DEVICE: {"Adapter": "/adapter", "UUIDs": [ble.SERVICE], "RSSI": -50}},
                 "x": {ble.DEVICE: {"Adapter": "/adapter", "UUIDs": ["other"], "RSSI": -50}}}
        attempts = {}
        for i, peer in enumerate(("a", "b", "c", "a")):
            now = 100 + i * 19
            self.assertEqual(ble.candidate(found, "/adapter", attempts, now), peer)
            attempts[peer] = now
        self.assertIsNone(ble.candidate(found, "/adapter", dict.fromkeys(found, 150), 160))

    def test_failed_probe_releases_only_its_own_connection(self):
        for existing, paired, expected in ((False, False, ["Connect", "Disconnect"]),
                                           (True, False, []), (False, True, ["Connect"])):
            with self.subTest(existing=existing, paired=paired):
                bus = Mock()
                radio = ble.Radio()
                radio.plan = (HINT, {HINT[::-1]})
                device = {"Address": "AA", "Connected": existing, "Paired": paired}
                objects = {"/device": {ble.DEVICE: dict(device, Connected=True)}}
                with patch.object(ble, "call") as call, patch.object(ble, "objects", return_value=objects), \
                        patch.object(ble, "find_channel", return_value=(200, HINT)):
                    radio.probe(bus, "/device", device, {})
                self.assertEqual([x.args[3] for x in call.call_args_list], expected)

    def test_permission_denial_and_empty_adapter_are_distinct(self):
        self.assertTrue(ble.permission_denied(PermissionError()))
        error = ble.Gio.DBusError.new_for_dbus_error("org.bluez.Error.NotAuthorized", "Forbidden")
        self.assertTrue(ble.permission_denied(error))
        self.assertFalse(ble.permission_denied(TimeoutError()))
        self.assertFalse(ble.permission_denied(ble.Gio.DBusError.new_for_dbus_error(
            "org.bluez.Error.NotSupported", "No advertising")))

    def test_bluez_service_on_disposable_bus(self):
        private = ble.Gio.TestDBus.new(ble.Gio.TestDBusFlags.NONE)
        private.up()
        self.addCleanup(private.down)
        flags = ble.Gio.DBusConnectionFlags.AUTHENTICATION_CLIENT | ble.Gio.DBusConnectionFlags.MESSAGE_BUS_CONNECTION
        def connection():
            conn = ble.Gio.DBusConnection.new_for_address_sync(private.get_bus_address(), flags, None, None)
            self.addCleanup(conn.close_sync, None)
            return conn
        helper, bluez = connection(), connection()
        current = [HINT]
        with patch.object(ble, "call") as call:
            ble.publish(helper, "/org/bluez/hci0", 201, lambda: current[0])
            self.assertEqual([x.args[3] for x in call.call_args_list], ["RegisterApplication", "RegisterAdvertisement"])
        loop = ble.GLib.MainLoop()
        thread = threading.Thread(target=loop.run, daemon=True)
        thread.start()
        self.addCleanup(thread.join, 2)
        self.addCleanup(loop.quit)

        def read(path, interface, method, params=None):
            return bluez.call_sync(helper.get_unique_name(), path, interface, method, params, None,
                                   ble.Gio.DBusCallFlags.NONE, 1500, None).unpack()[0]
        managed = read(ble.APP, ble.OBJECTS, "GetManagedObjects")
        self.assertEqual(managed[ble.PRIMARY][ble.GATT_SERVICE], {"UUID": ble.SERVICE, "Primary": True})
        self.assertEqual(managed[ble.VALUE][ble.CHARACTERISTIC]["Flags"], ["read"])
        ad = read(ble.AD, "org.freedesktop.DBus.Properties", "GetAll", ble.GLib.Variant("(s)", (ble.ADVERTISEMENT,)))
        self.assertEqual(ad, {"Type": "peripheral", "ServiceUUIDs": [ble.SERVICE]})
        def record(offset):
            return bytes(read(ble.VALUE, ble.CHARACTERISTIC, "ReadValue",
                              ble.GLib.Variant("(a{sv})", ({"offset": ble.GLib.Variant("q", offset)},))))
        self.assertEqual(record(0), ble.channel_record(201, HINT))
        current[0] = HINT[::-1]
        self.assertEqual(record(2), HINT[::-1].encode())
        with self.assertRaisesRegex(ble.GLib.Error, "InvalidOffset"):
            record(19)

    def test_helper_reports_unavailable_without_bluez_and_exits_with_parent(self):
        args = [sys.executable, "-I", "-u", "-c", Path(ble.__file__).read_text()]
        env = dict(os.environ, DBUS_SYSTEM_BUS_ADDRESS="unix:path=/proc/self/no-such-bus")
        process = subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, env=env)
        try:
            process.stdin.write(("SET " + HINT + " " + HINT[::-1] + "\n").encode())
            process.stdin.flush()
            self.assertTrue(select.select([process.stdout], [], [], 5)[0])
            self.assertEqual(process.stdout.readline().strip(), b"STATE UNAVAILABLE")
            process.stdin.close()
            self.assertEqual(process.wait(timeout=4), 0)
        finally:
            if process.poll() is None:
                process.kill()
                process.wait()
            process.stdout.close()

    def test_records_are_compatible_and_ignore_invalid_input(self):
        for psm in (128, 196, 255):
            data = struct.pack("<H", psm) + HINT.encode()
            self.assertEqual(ble.channel_record(psm, HINT), data)
            self.assertEqual(ble.parse_record(data), (psm, HINT))
            for invalid in (data + b"0", data[1:], b"\x7f\0" + data[2:], b"\x00\x01" + data[2:],
                            data[:-1] + b" ", data[:-1] + b"\x80"):
                self.assertIsNone(ble.parse_record(invalid))
        for filename in ("core/src/main/kotlin/dev/calendarquiet/core/Bluetooth.kt", "desktop/native/Bluetooth.m"):
            source = (ROOT / filename).read_text().lower()
            self.assertIn(ble.SERVICE, source)
            self.assertIn(ble.CHANNEL, source)

    def test_le_addresses_distinguish_public_and_random(self):
        addr = "01:03:05:07:09:0B"
        self.assertEqual(ble.address(addr, "public", 0)[2:], bytes.fromhex("00000b090705030100000100"))
        self.assertEqual(ble.address(addr, "random", 129)[2:], bytes.fromhex("81000b090705030100000200"))

    def test_stream_round_trip_across_different_packet_sizes(self):
        for mtu in (23, 128, 514):
            with self.subTest(mtu=mtu):
                packet, radio = socket.socketpair(type=socket.SOCK_SEQPACKET)
                client, pipe = socket.socketpair()
                for s in (client, packet):
                    self.addCleanup(s.close)
                    s.settimeout(4)
                worker = threading.Thread(target=ble.pump, args=(pipe, radio, mtu), daemon=True)
                worker.start()
                payload = bytes(range(250)) * 11
                client.sendall(payload)
                wire = bytearray()
                while len(wire) < len(payload):
                    data = packet.recv(65535)
                    self.assertGreater(len(data), 0)
                    self.assertLessEqual(len(data), mtu)
                    wire.extend(data)
                self.assertEqual(payload, wire)
                packet.sendall(payload)
                with client.makefile("rb") as stream:
                    self.assertEqual(stream.read(len(payload)), payload)
                packet.close()
                self.assertEqual(client.recv(1), b"")
                worker.join(3)
                self.assertFalse(worker.is_alive())


if __name__ == "__main__":
    unittest.main()
