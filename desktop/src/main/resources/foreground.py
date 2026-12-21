"""One foreground sample. Empty JSON means inactive, nonzero exit means unavailable."""
import json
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


def wayland():
    # No window lists, titles, Eval, or XWayland fallback. The optional GNOME
    # Shell extension checks its own session mode and idle timer before lookup.
    app = query(Gio.BusType.SESSION, 'org.gnome.Shell', '/org/gnome/Shell/Extensions/TimeLeft',
                'org.gnome.Shell.Extensions.TimeLeft', 'FocusedApp')
    return json.loads(app)


if __name__ == '__main__':
    if sys.argv[1] == 'wayland':
        print(json.dumps(wayland()))
    else:
        print(json.dumps(x11() if unlocked() else {}))
