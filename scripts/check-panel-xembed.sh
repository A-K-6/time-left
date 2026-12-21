#!/usr/bin/env bash
# Run after :desktop:installDist on a dedicated Xvfb display with python3-xlib.
set -euo pipefail
cd "$(dirname "$0")/.."
profile=$(mktemp -d)
trap 'rm -rf -- "$profile"' EXIT
export HOME=$profile XDG_STATE_HOME=$profile XDG_CONFIG_HOME=$profile/config XDG_CACHE_HOME=$profile/cache
unset DBUS_SESSION_BUS_ADDRESS
mkdir -p "$profile/time-left"
printf 'panelMode=ALWAYS\nsound=false\n' > "$profile/time-left/timer.properties"
timeout 25 /usr/bin/python3 -s - <<'PY'
from Xlib import X, display
from Xlib.protocol import event
import subprocess, time

d = display.Display()
root = d.screen().root
# A tray host is a panel, not a centered application window under the pointer.
host = root.create_window(0, 0, 24, 24, 0, X.CopyFromParent, override_redirect=True)
host.set_selection_owner(d.intern_atom("_NET_SYSTEM_TRAY_S0"), X.CurrentTime)
host.map()
d.sync()

def wait_for(predicate, message):
    deadline = time.monotonic() + 6
    while time.monotonic() < deadline:
        assert app.poll() is None, "Time Left exited"
        result = predicate()
        if result:
            return result
        time.sleep(.04)
    raise AssertionError(message)

def dock():
    while d.pending_events():
        msg = d.next_event()
        if msg.type == X.ClientMessage and msg.client_type == d.intern_atom("_NET_SYSTEM_TRAY_OPCODE"):
            icon = d.create_resource_object("window", msg.data[1][2])
            icon.reparent(host, 0, 0)
            d.sync()
            return True

def clients():
    # A window manager can reparent the client into a decoration frame.
    windows = root.get_full_property(d.intern_atom("_NET_CLIENT_LIST"), X.AnyPropertyType)
    if windows is None:
        return root.query_tree().children
    return [d.create_resource_object("window", handle) for handle in windows.value]

app = subprocess.Popen(["desktop/build/install/time-left/bin/time-left"])
try:
    wait_for(dock, "No XEmbed dock request")
    window = wait_for(lambda: next((w for w in clients()
                                    if w.get_wm_name() == "Time Left"), None), "No timer window")
    def visible():
        return window.get_attributes().map_state == X.IsViewable
    wait_for(visible, "Timer never opened")
    def close_window():
        window.send_event(event.ClientMessage(window=window, client_type=d.intern_atom("WM_PROTOCOLS"),
                          data=(32, [d.intern_atom("WM_DELETE_WINDOW"), X.CurrentTime, 0, 0, 0])))
        d.flush()
    close_window()
    wait_for(lambda: not visible(), "Close did not hide to the tray")
    # Starting the same app again must restore the original window and exit.
    with subprocess.Popen(app.args) as second:
        try:
            wait_for(visible, "Launcher did not bring the hidden window back")
            assert second.wait(timeout=4) == 0
        finally:
            if second.poll() is None:
                second.terminate()
    close_window()
    wait_for(lambda: not visible(), "Close after relaunch did not hide to the tray")
    window.change_attributes(event_mask=X.StructureNotifyMask)
    width = window.get_geometry().width
    host.destroy()
    d.sync()
    wait_for(visible, "Hidden timer stayed unreachable after XEmbed host loss")
    # Check every map, including a possible flash of the full window before resizing.
    mapped = []
    while d.pending_events():
        msg = d.next_event()
        if msg.type == X.ConfigureNotify:
            width = msg.width
        elif msg.type == X.MapNotify:
            mapped.append(width)
    frame = window.get_full_property(d.intern_atom("_NET_FRAME_EXTENTS"), X.AnyPropertyType)
    left, right, top, bottom = frame.value if frame else (0, 0, 0, 0)
    assert mapped == [460 - left - right], mapped
    size = window.get_geometry()
    assert (size.width + left + right, size.height + top + bottom) == (460, 116), "Tray loss revealed the agenda"
    close_window()
    assert app.wait(timeout=5) == 0, "Could not quit after tray loss"
    print("PASS Launching again restores the hidden timer and XEmbed host loss recovers privately")
finally:
    if app.poll() is None:
        app.terminate()
        app.wait(timeout=5)
PY
