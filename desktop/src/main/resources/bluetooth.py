"""Time Left LE channels. The parent owns both the trust store and TLS."""
import contextlib
from collections import Counter
import ctypes
import errno
import itertools
import queue
import re
import select
import socket
import struct
import sys
import threading
import time

try:
    from gi.repository import Gio, GLib
except ImportError:
    if __name__ == "__main__":
        print("STATE UNAVAILABLE", flush=True)
        sys.stdin.read()
        sys.exit()
    raise

SERVICE = "3a4026f1-8c43-4fc7-a849-3cc26a31ef61"
CHANNEL = "eafc69e7-9e97-42e5-8934-bb807782d02a"
HINT = re.compile(r"[0-9A-Za-z_-]{16}")
BLUEZ = "org.bluez"
OBJECTS = "org.freedesktop.DBus.ObjectManager"
ADAPTER = "org.bluez.Adapter1"
DEVICE = "org.bluez.Device1"
GATT = "org.bluez.GattManager1"
ADVERTISING = "org.bluez.LEAdvertisingManager1"
ADVERTISEMENT = "org.bluez.LEAdvertisement1"
GATT_SERVICE = "org.bluez.GattService1"
CHARACTERISTIC = "org.bluez.GattCharacteristic1"
APP = "/dev/calendarquiet/bluetooth"
PRIMARY = APP + "/service0"
VALUE = PRIMARY + "/char0"
AD = APP + "/ad"
libc = ctypes.CDLL(None, use_errno=True)


def channel_record(psm, hint):
    if not 128 <= psm <= 255 or not HINT.fullmatch(hint):
        raise ValueError("Invalid channel")
    return struct.pack("<H", psm) + hint.encode("ascii")


def parse_record(data):
    if len(data) == 18 and data[0] >= 128 and data[1] == 0:
        hint = bytes(data[2:]).decode("ascii", "replace")
        if HINT.fullmatch(hint):
            return data[0], hint
    return None


# sockaddr_l2 has a final address type which older Python socket tuples omit.
# Binding a zero LE PSM lets the kernel allocate a dynamic channel.
def address(mac, kind, psm):
    return struct.pack("=H", socket.AF_BLUETOOTH) + struct.pack(
        "<H6sHBx", psm, bytes.fromhex(mac.replace(":", ""))[::-1], 0, 2 if kind == "random" else 1)


def channel(adapter, peer=None, psm=0):
    sock = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_SEQPACKET, socket.BTPROTO_L2CAP)
    try:
        local = address(adapter["Address"], adapter.get("AddressType"), 0)
        if libc.bind(sock.fileno(), local, len(local)) < 0:
            raise OSError(ctypes.get_errno(), "LE bind")
        if peer is None:
            sock.listen(5)
            sock.settimeout(1)
        else:
            remote = address(peer["Address"], peer.get("AddressType"), psm)
            sock.setblocking(False)
            if libc.connect(sock.fileno(), remote, len(remote)) < 0:
                error = ctypes.get_errno()
                if error != errno.EINPROGRESS:
                    raise OSError(error, "LE connect")
                if not select.select([], [sock], [], 8)[1]:
                    raise TimeoutError()
                error = sock.getsockopt(socket.SOL_SOCKET, socket.SO_ERROR)
                if error:
                    raise OSError(error, "LE connect")
            sock.setblocking(True)
        return sock
    except Exception:
        sock.close()
        raise


def pump(pipe, radio, mtu):
    # SOCK_SEQPACKET truncates reads smaller than a full SDU. In the other
    # direction split the stream at the peer's negotiated send MTU.
    with pipe, radio:
        pipe.settimeout(25)
        radio.settimeout(25)
        while True:
            readable, _, _ = select.select([pipe, radio], [], [])
            for source in readable:
                data = source.recv(mtu if source is pipe else 65535)
                if not data:
                    return
                if source is pipe:
                    if radio.send(data) != len(data):
                        return
                else:
                    pipe.sendall(data)


def call(bus, path, interface, method, params=None, timeout=6000):
    return bus.call_sync(BLUEZ, path, interface, method, params, None,
                         Gio.DBusCallFlags.NO_AUTO_START, timeout, None).unpack()


def objects(bus):
    return call(bus, "/", OBJECTS, "GetManagedObjects")[0]


def export(bus, path, interface, properties, method_xml="", handler=None):
    xml = '<node><interface name="' + interface + '">' + method_xml
    for name, value in properties.items():
        xml += '<property name="%s" type="%s" access="read"/>' % (name, value.get_type_string())
    info = Gio.DBusNodeInfo.new_for_xml(xml + "</interface></node>").interfaces[0]
    bus.register_object(path, info, handler, lambda *args: properties[args[-1]], None)


def publish(bus, adapter_path, psm, get_hint, released=lambda: None):
    # No name, device ID, user data or connectable LAN address in advertisements.
    primary = {"UUID": GLib.Variant("s", SERVICE), "Primary": GLib.Variant("b", True)}
    value = {"UUID": GLib.Variant("s", CHANNEL), "Service": GLib.Variant("o", PRIMARY),
             "Flags": GLib.Variant("as", ["read"])}
    managed = {PRIMARY: {GATT_SERVICE: primary}, VALUE: {CHARACTERISTIC: value}}

    def read(_bus, _sender, _path, _interface, _method, params, request):
        offset = params.unpack()[0].get("offset", 0)
        data = channel_record(psm, get_hint())
        if not isinstance(offset, int) or not 0 <= offset <= len(data):
            request.return_dbus_error(BLUEZ + ".Error.InvalidOffset", "Invalid offset")
        else:
            request.return_value(GLib.Variant("(ay)", (data[offset:],)))

    export(bus, APP, OBJECTS, {},
           '<method name="GetManagedObjects"><arg type="a{oa{sa{sv}}}" direction="out"/></method>',
           lambda *args: args[-1].return_value(GLib.Variant("(a{oa{sa{sv}}})", (managed,))))
    export(bus, PRIMARY, GATT_SERVICE, primary)
    export(bus, VALUE, CHARACTERISTIC, value,
           '<method name="ReadValue"><arg type="a{sv}" direction="in"/><arg type="ay" direction="out"/></method>', read)
    def release(*args):
        args[-1].return_value(None)
        released()

    export(bus, AD, ADVERTISEMENT, {"Type": GLib.Variant("s", "peripheral"),
                                   "ServiceUUIDs": GLib.Variant("as", [SERVICE])},
           '<method name="Release"/>', release)
    # BlueZ calls back on the GLib main loop while these calls wait on a worker.
    call(bus, adapter_path, GATT, "RegisterApplication", GLib.Variant("(oa{sv})", (APP, {})))
    try:
        call(bus, adapter_path, ADVERTISING, "RegisterAdvertisement", GLib.Variant("(oa{sv})", (AD, {})))
    except GLib.Error:
        with contextlib.suppress(GLib.Error):
            call(bus, adapter_path, GATT, "UnregisterApplication", GLib.Variant("(o)", (APP,)))
        raise


def scan(bus, path):
    options = {"Transport": GLib.Variant("s", "le"), "UUIDs": GLib.Variant("as", [SERVICE])}
    call(bus, path, ADAPTER, "SetDiscoveryFilter", GLib.Variant("(a{sv})", (options,)))
    call(bus, path, ADAPTER, "StartDiscovery")


def permission_denied(error):
    return isinstance(error, PermissionError) or (isinstance(error, GLib.Error) and
        Gio.DBusError.get_remote_error(error) in ("org.freedesktop.DBus.Error.AccessDenied",
                                               "org.bluez.Error.NotAuthorized", "org.bluez.Error.NotPermitted"))


def candidate(entries, adapter, attempts, now):
    # Discovery filters from different clients are merged. Recheck the UUID,
    # and prefer a new phone over stale entries even if a probe took 15 seconds.
    eligible = []
    for path, obj in entries.items():
        device = obj.get(DEVICE, {})
        if (device.get("Adapter") == adapter and SERVICE in device.get("UUIDs", ())
                and ("RSSI" in device or device.get("Connected"))
                and (path not in attempts or now - attempts[path] >= 15)):
            eligible.append(path)
    return min(eligible, key=lambda p: attempts.get(p, -1), default=None)


def find_channel(bus, path):
    for _ in range(16):
        entries = objects(bus)
        current = entries.get(path, {}).get(DEVICE, {})
        if current.get("ServicesResolved"):
            for char_path, interfaces in entries.items():
                char = interfaces.get(CHARACTERISTIC, {})
                if char.get("UUID") != CHANNEL:
                    continue
                service = entries.get(char.get("Service"), {}).get(GATT_SERVICE, {})
                if service.get("UUID") == SERVICE and service.get("Device") == path:
                    data = call(bus, char_path, CHARACTERISTIC, "ReadValue", GLib.Variant("(a{sv})", ({},)))[0]
                    return parse_record(data)
            break
        time.sleep(0.25)
    return None


class Radio:
    def __init__(self):
        self.plan = ("", frozenset())
        self.changed = threading.Event()
        self.ids = itertools.count(1)
        self.pending = {}
        self.channels = {}
        self.active = Counter()
        self.owned = {}
        self.capacity = threading.BoundedSemaphore(19)
        self.lock = threading.Lock()
        self.status = ""

    def state(self, name):
        if name != self.status:
            with self.lock:
                print("STATE", name, flush=True)
            self.status = name

    def commands(self, loop):
        for line in sys.stdin:
            parts = line.split()
            if len(parts) >= 2 and parts[0] == "SET" and all(HINT.fullmatch(p) for p in parts[1:]):
                self.plan = (parts[1], frozenset(parts[2:]))
                self.changed.set()
            elif len(parts) in (2, 4) and parts[0] in ("PIPE", "DROP"):
                with self.lock:
                    reply = self.pending.pop(parts[1], None)
                    sock = self.channels.get(parts[1])
                if reply is not None:
                    reply.put(parts[2:])
                if parts[0] == "DROP" and sock:
                    with contextlib.suppress(OSError):
                        sock.shutdown(socket.SHUT_RDWR)
        with self.lock:
            remaining = list(self.owned)
        for mac in remaining:
            self.release(mac, stopping=True)
        GLib.idle_add(loop.quit)

    def release(self, mac, stopping=False):
        with self.lock:
            if not stopping:
                self.active[mac] -= 1
                if self.active[mac] > 0:
                    return
                del self.active[mac]
            lease = self.owned.pop(mac, None)
        if lease:
            # Device1.Disconnect closes every profile. Never drop a pre-existing,
            # paired, trusted or shared connection, even after an unsuccessful probe.
            bus, path = lease
            with contextlib.suppress(GLib.Error):
                current = objects(bus).get(path, {}).get(DEVICE, {})
                if current.get("Address") == mac and current.get("Connected") and not any(
                        current.get(k) for k in ("Paired", "Trusted", "Bonded")):
                    call(bus, path, DEVICE, "Disconnect", timeout=1500)

    def probe(self, bus, path, device, adapter):
        mac = device["Address"]
        with self.lock:
            if self.active[mac]:
                return
            self.active[mac] += 1
        try:
            if not device.get("Connected"):
                call(bus, path, DEVICE, "Connect", timeout=10000)
                if not any(device.get(k) for k in ("Paired", "Trusted", "Bonded")):
                    with self.lock:
                        self.owned[mac] = (bus, path)
            record = find_channel(bus, path)
            if record and record[1] in self.plan[1]:
                self.offer(channel(adapter, device, record[0]), record[1], mac)
        finally:
            self.release(mac)

    def offer(self, sock, hint="-", mac=None):
        try:
            mac = mac or sock.getpeername()[0]
        except OSError:
            sock.close()
            return
        if not self.plan[1] or not self.capacity.acquire(False):
            sock.close()
            return
        with self.lock:
            self.active[mac] += 1
        threading.Thread(target=self.link, args=(sock, hint, mac), daemon=True).start()

    def link(self, sock, hint, mac):
        key = str(next(self.ids))
        try:
            with sock:
                mtu = struct.unpack("=H", sock.getsockopt(274, 12, 2))[0]  # SOL_BLUETOOTH, BT_SNDMTU
                if not mtu:
                    return
                reply = queue.Queue()
                with self.lock:
                    self.pending[key] = reply
                    self.channels[key] = sock
                    print("LINK", key, hint, flush=True)
                response = reply.get(timeout=7)
                if not response:
                    return
                port, cookie = response
                with socket.create_connection(("127.0.0.1", int(port)), timeout=5) as pipe:
                    pipe.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                    pipe.sendall(cookie.encode("ascii"))
                    pump(pipe, sock, mtu)
        except (OSError, queue.Empty):
            pass
        finally:
            with self.lock:
                self.pending.pop(key, None)
                self.channels.pop(key, None)
            self.capacity.release()
            self.release(mac)

    def listen(self, listener, released):
        while listener.fileno() >= 0:
            try:
                self.offer(listener.accept()[0])
            except socket.timeout:
                continue
            except OSError:
                if listener.fileno() >= 0:
                    released()
                break

    def session(self, bus):
        adapters = [(path, value) for path, value in objects(bus).items() if ADAPTER in value]
        powered = [(path, value) for path, value in adapters if value[ADAPTER].get("Powered")]
        if not powered:
            self.state("POWERED_OFF" if adapters else "UNAVAILABLE")
            self.changed.wait(8)
            return
        path, interfaces = max(powered, key=lambda it: GATT in it[1] and ADVERTISING in it[1])
        adapter = interfaces[ADAPTER]
        lost = threading.Event()
        def released():
            lost.set()
            self.changed.set()

        with contextlib.ExitStack() as context:
            server = client = False
            denied = False
            if GATT in interfaces and ADVERTISING in interfaces:
                listener = None
                try:
                    listener = context.enter_context(channel(adapter))
                    psm = listener.getsockname()[1]
                    channel_record(psm, self.plan[0])
                    publish(bus, path, psm, lambda: self.plan[0], released)
                    threading.Thread(target=self.listen, args=(listener, released), daemon=True).start()
                    server = True
                except (GLib.Error, OSError, ValueError) as error:
                    if listener:
                        listener.close()
                    if isinstance(error, PermissionError):
                        raise
                    denied = permission_denied(error)
            try:
                scan(bus, path)
                client = True
            except GLib.Error as error:
                denied = denied or permission_denied(error)
            self.state(("READY" if server else "SCAN_ONLY") if client else
                       ("RECEIVE_ONLY" if server else "PERMISSION" if denied else "UNAVAILABLE"))
            attempts = {}
            retry_at = time.monotonic() + (90 if client or server else 10)
            while self.plan[1] and not bus.is_closed():
                self.changed.wait(3)
                self.changed.clear()
                if lost.is_set() or not self.plan[1] or (not (client and server) and time.monotonic() >= retry_at):
                    break
                entries = objects(bus)
                local = entries.get(path, {}).get(ADAPTER, {})
                if not local.get("Powered") or (client and not local.get("Discovering")):
                    break
                if not client:
                    continue
                attempts = {p: at for p, at in attempts.items() if p in entries}
                remote = candidate(entries, path, attempts, time.monotonic())
                if remote:
                    try:
                        # Keep a separate control connection for cleaning up an app-initiated
                        # probe after discovery stops and the last active channel closes.
                        control = Gio.bus_get_sync(Gio.BusType.SYSTEM, None)
                        control.set_exit_on_close(False)
                        self.probe(control, remote, entries[remote][DEVICE], adapter)
                    except PermissionError:
                        raise
                    except (GLib.Error, OSError):
                        pass
                    attempts[remote] = time.monotonic()

    def run(self):
        self.changed.wait()  # No work or status until the first SET from the parent.
        while True:
            self.changed.clear()
            if not self.plan[1]:
                self.state("READY")
                self.changed.wait()
                continue
            try:
                address = Gio.dbus_address_get_for_bus_sync(Gio.BusType.SYSTEM, None)
                flags = Gio.DBusConnectionFlags.AUTHENTICATION_CLIENT | Gio.DBusConnectionFlags.MESSAGE_BUS_CONNECTION
                bus = Gio.DBusConnection.new_for_address_sync(address, flags, None, None)
                bus.set_exit_on_close(False)
                try:
                    self.session(bus)
                finally:
                    # Releasing this private client unregisters only our own advertisements,
                    # GATT application and discovery session. Active channels are independent.
                    if not bus.is_closed():
                        bus.close_sync(None)
            except (GLib.Error, OSError, AttributeError) as error:
                self.state("PERMISSION" if permission_denied(error) else "UNAVAILABLE")
                self.changed.wait(10)


if __name__ == "__main__":
    loop = GLib.MainLoop()
    radio = Radio()
    threading.Thread(target=radio.commands, args=(loop,), daemon=True).start()
    threading.Thread(target=radio.run, daemon=True).start()
    loop.run()
