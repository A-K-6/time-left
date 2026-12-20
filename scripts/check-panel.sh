#!/usr/bin/env bash
# Run after :desktop:installDist on a dedicated Linux display.
set -euo pipefail
cd "$(dirname "$0")/.."
profile=$(mktemp -d)
trap 'rm -rf -- "$profile"' EXIT
export HOME=$profile XDG_STATE_HOME=$profile XDG_CONFIG_HOME=$profile/config XDG_CACHE_HOME=$profile/cache
mkdir -p "$profile/time-left"
printf 'panelMode=ALWAYS\nsound=false\n' > "$profile/time-left/timer.properties"
timeout 35 dbus-run-session -- /usr/bin/python3 -I - <<'PY'
from gi.repository import Gio, GLib
import pathlib, queue, socket, stat, subprocess, threading, time

profile = pathlib.Path.home() / "time-left"
activation = profile / "activate.sock"
watcher = "org.kde.StatusNotifierWatcher"
service = "org.kde.StatusNotifierItem"
bus = Gio.bus_get_sync(Gio.BusType.SESSION)
node = Gio.DBusNodeInfo.new_for_xml(f"""<node><interface name="{watcher}">
    <property name="IsStatusNotifierHostRegistered" type="b" access="read"/>
    <method name="RegisterStatusNotifierItem"><arg type="s" direction="in"/></method>
</interface></node>""")
registered = queue.Queue()

def register(conn, sender, path, interface, method, params, invocation):
    try:
        with socket.socket(socket.AF_UNIX) as client:
            client.settimeout(1)
            client.connect(str(activation))
        ready = stat.S_IMODE(activation.stat().st_mode) == 0o600
    except OSError:
        ready = False
    registered.put((sender, params.unpack()[0], ready))
    invocation.return_value(None)

bus.register_object("/StatusNotifierWatcher", node.interfaces[0], register, lambda *args: GLib.Variant("b", True), None)
owner = Gio.bus_own_name_on_connection(bus, watcher, Gio.BusNameOwnerFlags.NONE, None, None)
loop = GLib.MainLoop()
threading.Thread(target=loop.run, daemon=True).start()
# Leave a stale local socket as a killed process would.
with socket.socket(socket.AF_UNIX) as old:
    old.bind(str(activation))
    activation.chmod(0o600)
app = subprocess.Popen(["desktop/build/install/time-left/bin/time-left"])
try:
    sender, path, ready = registered.get(timeout=10)
    assert ready, "Launcher was not accepting connections when the panel registered"

    def call(obj, api, method, types, *args):
        return bus.call_sync(sender, obj, api, method, GLib.Variant(types, args), None,
                             Gio.DBusCallFlags.NONE, 3000, None).unpack()

    def status():
        return call(path, "org.freedesktop.DBus.Properties", "GetAll", "(s)", service)[0]

    def wait_for(predicate):
        limit = time.monotonic() + 4
        while time.monotonic() < limit:
            value = predicate()
            if value:
                return value
            time.sleep(.04)
        raise AssertionError(status())

    def menu_index(label):
        _, root = call("/Menu", "com.canonical.dbusmenu", "GetLayout", "(iias)", 0, -1, ["label"])
        return next((i for i, properties, _ in root[2] if properties.get("label") == label), None)

    def click(label):
        call("/Menu", "com.canonical.dbusmenu", "Event", "(isvu)",
             wait_for(lambda: menu_index(label)), "clicked", GLib.Variant("i", 0), 0)

    def digits():
        return status()["XAyatanaLabel"]

    # A host can read the menu immediately after registration at login.
    assert menu_index("Quit Time Left") is not None
    assert status()["XAyatanaLabel"] == ""
    click("Focus 25 + rest 15 min")
    click("Pause")
    wait_for(lambda: digits().startswith("Ⅱ"))
    before = digits()
    click("+1 min")
    wait_for(lambda: digits() != before)
    frozen = digits()
    assert frozen.startswith("Ⅱ") and int(frozen[2:4]) == int(before[2:4]) + 1, (before, frozen)
    time.sleep(1.05)
    assert status()["XAyatanaLabel"] == frozen
    assert "plannedBreak=15" in (profile / "timer.properties").read_text()
    click("Resume")
    wait_for(lambda: not digits().startswith("Ⅱ"))
    click("Mini timer")
    start = digits()
    wait_for(lambda: digits() != start)
    assert "460x116" in subprocess.check_output(["xwininfo", "-root", "-tree"], text=True)
    click("End session…")
    wait_for(lambda: digits() == "")
    click("Quit Time Left")
    assert app.wait(timeout=6) == 0
    assert not activation.exists(), "Launcher socket outlived the profile lock"
    print("PASS Ubuntu panel, live countdown, pause, extend, resume, mini, stop and quit")
finally:
    if app.poll() is None:
        app.terminate()
        app.wait(timeout=5)
    loop.quit()
PY
