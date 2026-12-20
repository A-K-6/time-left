"""Ubuntu StatusNotifierItem. The application owns the countdown and all actions."""
import json
import sys
import threading

import gi

gi.require_version("Dbusmenu", "0.4")
from gi.repository import Dbusmenu, Gio, GLib

watcher_name = "org.kde.StatusNotifierWatcher"
interface = "org.kde.StatusNotifierItem"
path = "/StatusNotifierItem"
bus = Gio.bus_get_sync(Gio.BusType.SESSION)
watcher = Gio.DBusProxy.new_sync(bus, Gio.DBusProxyFlags.DO_NOT_AUTO_START,
                                 None, watcher_name, "/StatusNotifierWatcher", watcher_name, None)
host = watcher.get_cached_property("IsStatusNotifierHostRegistered")
if not watcher.get_name_owner() or not host or not host.unpack():
    sys.exit(0)

loop = GLib.MainLoop()
menu = Dbusmenu.Server.new("/Menu")
props = {
    "Category": GLib.Variant("s", "ApplicationStatus"),
    "Id": GLib.Variant("s", "dev.calendarquiet.desktop"),
    "Status": GLib.Variant("s", "Active"),
    "Title": GLib.Variant("s", "Time Left"),
    "IconName": GLib.Variant("s", "alarm-symbolic"),
    "Menu": GLib.Variant("o", "/Menu"),
    "ItemIsMenu": GLib.Variant("b", True),
    "XAyatanaLabel": GLib.Variant("s", ""),
    "XAyatanaLabelGuide": GLib.Variant("s", ""),
}
xml = "".join(f'<property name="{k}" type="{v.get_type_string()}" access="read"/>' for k, v in props.items())
node = Gio.DBusNodeInfo.new_for_xml(f"""<node><interface name="{interface}">{xml}
    <signal name="XAyatanaNewLabel"><arg type="s"/><arg type="s"/></signal>
    <signal name="NewTitle"/>
    <method name="Activate"><arg type="i" direction="in"/><arg type="i" direction="in"/></method>
</interface></node>""")
token = None
status_item = None


def activate(connection, sender, object_path, name, method, params, invocation):
    if token is not None:
        print(token, "SHOW", flush=True)
    invocation.return_value(None)


def update(frame):
    global token, status_item
    if token != frame["token"]:
        token = frame["token"]
        root = Dbusmenu.Menuitem.new()
        status_item = Dbusmenu.Menuitem.new()
        status_item.property_set_bool("enabled", False)
        root.child_append(status_item)
        for action, label in frame["actions"].items():
            if action in ("SHOW", "OFF"):
                separator = Dbusmenu.Menuitem.new()
                separator.property_set("type", "separator")
                root.child_append(separator)
            item = Dbusmenu.Menuitem.new()
            item.property_set("label", label)
            item.connect("item-activated", lambda _, stamp, t=token, a=action: print(t, a, flush=True))
            root.child_append(item)
        menu.set_root(root)
    status_item.property_set("label", frame["status"])
    props["Title"] = GLib.Variant("s", frame["status"])
    props["XAyatanaLabel"] = GLib.Variant("s", frame["label"])
    guide = frame["label"].translate(str.maketrans("0123456789", "0000000000"))
    props["XAyatanaLabelGuide"] = GLib.Variant("s", guide)
    bus.emit_signal(None, path, interface, "XAyatanaNewLabel", GLib.Variant("(ss)", (frame["label"], guide)))
    bus.emit_signal(None, path, interface, "NewTitle", None)


def registered(proxy, result):
    try:
        proxy.call_finish(result)
        print("READY", flush=True)
    except GLib.Error:
        loop.quit()


def register_panel():
    # Dbusmenu exports /Menu on the main loop. A host may query it as soon as
    # we register, so let the pending bus callbacks run first.
    watcher.call("RegisterStatusNotifierItem", GLib.Variant("(s)", (path,)),
                 Gio.DBusCallFlags.NONE, 4000, None, registered)
    return GLib.SOURCE_REMOVE


def read_frames():
    try:
        for line in sys.stdin:
            GLib.idle_add(update, json.loads(line))
    finally:
        GLib.idle_add(loop.quit)


def check_host(*args):
    present = watcher.get_cached_property("IsStatusNotifierHostRegistered")
    if not watcher.get_name_owner() or not present or not present.unpack():
        loop.quit()


bus.register_object(path, node.interfaces[0], activate, lambda *args: props[args[-1]], None)
watcher.connect("notify::g-name-owner", check_host)
watcher.connect("g-properties-changed", check_host)
update(json.loads(sys.stdin.readline()))
GLib.idle_add(register_panel)
threading.Thread(target=read_frames, daemon=True).start()
loop.run()
