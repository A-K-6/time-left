"""One private pipe per Linux reminder. The only argument is HH:mm or empty for a batch."""
import re
import select
import sys

try:
    from gi.repository import Gio, GLib
except ImportError:
    sys.exit(69)  # No notification attempted. The caller can use notify-send.

clock = sys.argv[1]
if clock and not re.fullmatch(r"(?:[01][0-9]|2[0-3]):[0-5][0-9]", clock):
    sys.exit(1)

service = "org.freedesktop.Notifications"
path = "/org/freedesktop/Notifications"
daemon = "org.freedesktop.DBus"
daemon_path = "/org/freedesktop/DBus"
loop = GLib.MainLoop()
withdraw = True


def stop(*args):
    loop.quit()
    return GLib.SOURCE_REMOVE


def signal(connection, sender, object_path, interface, name, params, data=None):
    global withdraw
    # GLib can dispatch queued callbacks in the same iteration as a service restart or close.
    if sender != owner or not loop.is_running():
        return
    if name == "NotificationClosed" and params.get_type_string() == "(uu)" and params.unpack()[0] == notification:
        withdraw = False
        stop()
    elif name == "ActionInvoked" and clock and params.get_type_string() == "(us)":
        number, action = params.unpack()
        if number == notification and action in ("default", "done"):
            print(action, flush=True)
            stop()


# Watch before resolving the owner so a restart cannot slip between lookup and subscription.
try:
    bus = Gio.bus_get_sync(Gio.BusType.SESSION)
    bus.signal_subscribe(daemon, daemon, "NameOwnerChanged", daemon_path, service, Gio.DBusSignalFlags.NONE, stop)
    owner, = bus.call_sync(daemon, daemon_path, daemon, "GetNameOwner", GLib.Variant("(s)", (service,)),
                           GLib.VariantType.new("(s)"), Gio.DBusCallFlags.NONE, 2000, None).unpack()
except GLib.Error:
    sys.exit(69)

# Pin calls and signals to the same unique connection.
for member in ("NotificationClosed", "ActionInvoked"):
    bus.signal_subscribe(owner, service, member, path, None, Gio.DBusSignalFlags.NONE, signal)
bus.connect("closed", stop)
GLib.io_add_watch(sys.stdin, GLib.PRIORITY_DEFAULT, GLib.IO_IN | GLib.IO_HUP | GLib.IO_ERR, stop)
if select.select([sys.stdin], [], [], 0)[0]:
    sys.exit(0)  # Canceled during startup.

message = "Calendar reminder · " + clock if clock else "Calendar reminders · Open Time Left for details"
actions = ["default", "Open calendar", "done", "Done"] if clock else []
payload = GLib.Variant("(susssasa{sv}i)", ("Time Left", 0, "", "Time Left", message, actions,
                                           {"suppress-sound": GLib.Variant("b", True)}, -1))
# Never replay a Notify with an uncertain result through the fallback.
try:
    notification, = bus.call_sync(owner, path, service, "Notify", payload, GLib.VariantType.new("(u)"),
                                  Gio.DBusCallFlags.NONE, 3000, None).unpack()
except GLib.Error:
    sys.exit(1)
try:
    loop.run()
finally:
    if withdraw:
        try:
            bus.call_sync(owner, path, service, "CloseNotification", GLib.Variant("(u)", (notification,)),
                          None, Gio.DBusCallFlags.NONE, 1500, None)
        except GLib.Error:
            pass
