"""One foreground sample. Empty JSON means inactive, nonzero exit means unavailable."""
import json
import os
import shutil
import subprocess
import sys

from gi.repository import Gio, GLib


def query(bus, name, path, interface, method, params=None):
    connection = Gio.bus_get_sync(bus)
    return connection.call_sync(name, path, interface, method, params, None,
                                Gio.DBusCallFlags.NO_AUTO_START, 600, None).unpack()[0]


def unlocked():
    # A missing lock service must not be interpreted as an unlocked session.
    verified = False
    try:
        def session(prop):
            return query(Gio.BusType.SYSTEM, 'org.freedesktop.login1',
                         '/org/freedesktop/login1/session/auto', 'org.freedesktop.DBus.Properties',
                         'Get', GLib.Variant('(ss)', ('org.freedesktop.login1.Session', prop)))
        if not session('Active') or session('LockedHint'):
            return False
        verified = True
    except GLib.Error:
        pass
    for interface in ('org.gnome.ScreenSaver', 'org.freedesktop.ScreenSaver'):
        try:
            # A lock from either service takes precedence during a session transition.
            if query(Gio.BusType.SESSION, interface, '/' + interface.replace('.', '/'),
                     interface, 'GetActive'):
                return False
            verified = True
        except GLib.Error:
            pass
    if not verified:
        raise RuntimeError('No lock information')
    return True


def x11():
    import ctypes as c
    import re

    class ScreenSaverInfo(c.Structure):
        _fields_ = [('window', c.c_ulong), ('state', c.c_int), ('kind', c.c_int),
                    ('until', c.c_ulong), ('idle', c.c_ulong), ('mask', c.c_ulong)]

    lib = c.CDLL('libX11.so.6')
    lib.XOpenDisplay.restype = c.c_void_p
    display = c.c_void_p(lib.XOpenDisplay(None))
    if not display:
        raise RuntimeError('No display')
    try:
        lib.XDefaultRootWindow.restype = c.c_ulong
        root = c.c_ulong(lib.XDefaultRootWindow(display))
        info = ScreenSaverInfo()
        if not c.CDLL('libXss.so.1').XScreenSaverQueryInfo(display, root, c.byref(info)):
            raise RuntimeError('No idle information')
        # A disabled X screensaver still reports idle time. Lock state was verified separately.
        if info.state not in (0, 3) or info.idle >= 60000:
            return {}
    finally:
        lib.XCloseDisplay(display)

    def prop(*args):
        return subprocess.check_output(['/usr/bin/xprop', *args], timeout=0.5).decode('utf-8')

    window = re.search(r'0x[0-9a-fA-F]+', prop('-root', '_NET_ACTIVE_WINDOW'))
    if not window:
        raise RuntimeError('No foreground window support')
    if not int(window[0], 16):
        return {}
    # Only use the resource class. The instance can be a document identifier.
    try:
        classes = prop('-id', window[0], 'WM_CLASS')
    except subprocess.CalledProcessError as error:
        # xprop exits 1 if the window disappears between the two calls.
        if error.returncode != 1:
            raise
        return {}
    match = re.search(r', "([^"\\]+)"\s*$', classes)
    return {'id': match[1], 'name': match[1]} if match else {}


def desktop_entry(executable):
    # Never use command lines, titles or a process name as the app identity.
    # Interpreters and launch wrappers may run many unrelated applications.
    if os.path.basename(executable).startswith(('python', 'java', 'node', 'gjs', 'electron', 'env')):
        return {}
    matches = []
    for entry in Gio.AppInfo.get_all():
        program = entry.get_executable()
        path = shutil.which(program) if program else None
        if path and os.path.realpath(path) == executable and entry.get_id():
            matches.append(entry)
    if len(matches) != 1:
        return {}
    return {'id': matches[0].get_id(), 'name': matches[0].get_display_name()}


def active_owner(call):
    # Query top-level window states only. The AT-SPI cache includes private
    # text, so never request it, accessible names or a widget subtree.
    root = '/org/a11y/atspi/accessible/root'
    owner = None
    active_visible = (1 << 1) | (1 << 25) | (1 << 30)  # ACTIVE, SHOWING, VISIBLE
    hidden = (1 << 6) | (1 << 15)  # DEFUNCT, ICONIFIED
    apps = call('org.a11y.atspi.Registry', root, 'GetChildren')
    for app, obj in apps:
        if not app.startswith(':') or obj != root:
            continue
        try:
            for bus, window in call(app, obj, 'GetChildren'):
                if bus != app:
                    continue
                state = call(bus, window, 'GetState')[0]
                if state & active_visible != active_visible or state & hidden:
                    continue
                if call(bus, window, 'GetRole') not in (16, 23, 69):  # DIALOG, FRAME, WINDOW
                    continue
                if owner is not None:
                    return None
                owner = bus
        except GLib.Error:
            # A window can disappear mid-sample. Discard the incomplete list.
            return None
    return owner


def active_application():
    address = query(Gio.BusType.SESSION, 'org.a11y.Bus', '/org/a11y/bus', 'org.a11y.Bus', 'GetAddress')
    flags = Gio.DBusConnectionFlags.AUTHENTICATION_CLIENT | Gio.DBusConnectionFlags.MESSAGE_BUS_CONNECTION
    bus = Gio.DBusConnection.new_for_address_sync(address, flags, None, None)

    def call(name, path, method, params=None, interface='org.a11y.atspi.Accessible'):
        return bus.call_sync(name, path, interface, method, params, None,
                             Gio.DBusCallFlags.NO_AUTO_START, 225, None).unpack()[0]

    try:
        owner = active_owner(call)
        if owner is None:
            return {}
        dbus = 'org.freedesktop.DBus'
        try:
            pid = call(dbus, '/org/freedesktop/DBus', 'GetConnectionUnixProcessID',
                       GLib.Variant('(s)', (owner,)), dbus)
            return desktop_entry(os.readlink(f'/proc/{pid}/exe'))
        except (GLib.Error, OSError):
            return {}
    finally:
        bus.close_sync(None)


def wayland(native=False):
    if native:
        if not unlocked():
            return {}
        if query(Gio.BusType.SESSION, 'org.gnome.Mutter.IdleMonitor', '/org/gnome/Mutter/IdleMonitor/Core',
                 'org.gnome.Mutter.IdleMonitor', 'GetIdletime') >= 60000:
            return {}
        if query(Gio.BusType.SESSION, 'org.gnome.Shell', '/org/gnome/Shell', 'org.freedesktop.DBus.Properties',
                 'Get', GLib.Variant('(ss)', ('org.gnome.Shell', 'OverviewActive'))):
            return {}
        return active_application()
    # An explicitly selected Shell extension handles lock, overview and idle itself.
    app = query(Gio.BusType.SESSION, 'org.gnome.Shell', '/org/gnome/Shell/Extensions/TimeLeft',
                'org.gnome.Shell.Extensions.TimeLeft', 'FocusedApp')
    return json.loads(app)


if __name__ == '__main__':
    if sys.argv[1] in ('wayland', 'gnome'):
        print(json.dumps(wayland(native=sys.argv[1] == 'gnome')))
    else:
        print(json.dumps(x11() if unlocked() else {}))
