"""Synthetic foreground samples. Never connect to a display or a bus."""
import importlib.util
import subprocess
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("foreground", ROOT / "desktop/src/main/resources/foreground.py")
foreground = importlib.util.module_from_spec(spec)
spec.loader.exec_module(foreground)
ACTIVE = b"_NET_ACTIVE_WINDOW(WINDOW): window id # 0x400000"


class ForegroundTest(unittest.TestCase):
    def test_native_wayland_does_not_need_an_extension_or_read_the_title(self):
        requests = []
        def fake_query(bus, name, path, interface, method, params=None):
            requests.append(method)
            if method == 'GetIdletime':
                return 420
            if method == 'Get' and params.unpack()[1] == 'OverviewActive':
                return False
            raise AssertionError(method)

        app = {'id': 'example.desktop', 'name': 'Example'}
        with patch.object(foreground, 'query', fake_query), patch.object(foreground, 'unlocked', return_value=True), \
                patch.object(foreground, 'active_application', return_value=app, create=True):
            self.assertEqual(foreground.wayland(native=True), app)
        self.assertIn('GetIdletime', requests)
        self.assertNotIn('FocusedApp', requests)

    def test_a_reported_lock_vetoes_an_unlocked_session(self):
        state = {"Active": True, "LockedHint": False,
                 "org.gnome.ScreenSaver": False, "org.freedesktop.ScreenSaver": False}

        def query(bus, name, path, interface, method, params=None):
            return state[params.unpack()[1] if method == "Get" else name]

        with patch.object(foreground, "query", query):
            self.assertTrue(foreground.unlocked())
            for key, value in state.copy().items():
                with self.subTest(key=key), patch.dict(state, {key: not value}):
                    self.assertFalse(foreground.unlocked())

    def test_active_owner_rejects_an_incomplete_or_ambiguous_window_list(self):
        root = '/org/a11y/atspi/accessible/root'
        owners = [(':1.1', root), (':1.2', root)]
        state = (1 << 1) | (1 << 25) | (1 << 30)

        def call(bus, path, method):
            if bus == 'org.a11y.atspi.Registry':
                return owners
            if method == 'GetChildren':
                return [(bus, '/window')]
            if method == 'GetState':
                if bus == ':1.2' and missing:
                    raise foreground.GLib.Error("App closed")
                return [state, 0]
            if method == 'GetRole':
                return 23
            raise AssertionError(method)

        missing = False
        self.assertIsNone(foreground.active_owner(call))
        missing = True
        self.assertIsNone(foreground.active_owner(call))
        owners.pop()
        self.assertEqual(':1.1', foreground.active_owner(call))
        state |= 1 << 15
        self.assertIsNone(foreground.active_owner(call))

    def test_missing_lock_information_and_revoked_extension_are_unavailable(self):
        with patch.object(foreground, "query", side_effect=foreground.GLib.Error("Access denied")):
            with self.assertRaises(RuntimeError):
                foreground.unlocked()
            with self.assertRaises(foreground.GLib.Error):
                foreground.wayland()
        with patch.object(foreground, "query", return_value="{}"):
            self.assertEqual(foreground.wayland(), {})

    def test_one_unlocked_service_suffices_when_the_others_are_unavailable(self):
        unavailable = foreground.GLib.Error("No service")
        for replies in ([True, False, unavailable, unavailable], [unavailable, False, unavailable],
                        [unavailable, unavailable, False]):
            with self.subTest(replies=replies), patch.object(foreground, "query", side_effect=replies):
                self.assertTrue(foreground.unlocked())

    def x11(self, *properties, idle=0):
        lib = Mock()
        lib.XOpenDisplay.return_value = 1
        lib.XDefaultRootWindow.return_value = 1

        def read_idle(display, root, info):
            info._obj.idle = idle
            return 1

        lib.XScreenSaverQueryInfo.side_effect = read_idle
        with patch("ctypes.CDLL", return_value=lib), patch.object(subprocess, "check_output", side_effect=properties):
            return foreground.x11()

    def test_idle_boundary_and_only_the_resource_class_is_recorded(self):
        self.assertEqual(self.x11(idle=60_000), {})
        window = b'WM_CLASS(STRING) = "private-document", "Editor"'
        self.assertEqual(self.x11(ACTIVE, window, ACTIVE, idle=59_999), {"id": "Editor", "name": "Editor"})

    def test_window_closed_during_class_lookup_is_a_missed_sample(self):
        with self.assertRaises(subprocess.CalledProcessError):
            self.x11(subprocess.CalledProcessError(1, ["/usr/bin/xprop", "-root", "_NET_ACTIVE_WINDOW"]))
        command = ["/usr/bin/xprop", "-id", "0x400000", "WM_CLASS"]
        with self.assertRaises(subprocess.CalledProcessError):
            self.x11(ACTIVE, subprocess.CalledProcessError(-9, command))
        with self.assertRaises(subprocess.TimeoutExpired):
            self.x11(ACTIVE, subprocess.TimeoutExpired(command, timeout=0.5))
        # Openbox can keep the destroyed window's ID on the root until another app gains focus.
        self.assertEqual(self.x11(ACTIVE, subprocess.CalledProcessError(1, command), ACTIVE), {})


if __name__ == "__main__":
    unittest.main()
