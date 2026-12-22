"""Offline workflow checks. Run with python3 -B scripts/test_workflow.py."""
import contextlib
import json
import plistlib
from xml.etree import ElementTree
from zipfile import ZipFile
import io
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import check
from git_fixture import GitFixture
import release


class SelectionTest(GitFixture):
    def test_workflow_edit_runs_its_own_tests_without_gradle(self):
        changes = ["AGENTS.md", "README.md", "docs/delivery.md", "docs/releasing.md",
                   ".github/workflows/check-macos-release.yml", "scripts/release.py",
                   "scripts/test_workflow.py", "scripts/check.py"]
        with patch.object(subprocess, "run") as run, contextlib.redirect_stdout(io.StringIO()):
            check.run(check.select(changes), plan=True)
            run.assert_not_called()
            check.run(check.select(changes), offline=True)
        self.assertEqual([call.args[0][-1] for call in run.call_args_list],
                         ["scripts/test_workflow.py", "scripts/test_delivery.py", "scripts/test_worktrees.py"])
        for extra in ("core/src/Timer.kt", "build.gradle.kts", "scripts/unrecognized.py"):
            self.assertEqual(check.select(changes + [extra]), check.ALL)

    def test_window_manager_is_only_launched_inside_a_private_display(self):
        for available, managed in (({"xvfb-run", "openbox", "xprop"}, True),
                                   ({"xvfb-run"}, False), ({"openbox", "xprop"}, False)):
            with self.subTest(available=available), patch.object(check.sys, "platform", "linux"), \
                    patch.object(check.shutil, "which", side_effect=available.__contains__), \
                    patch.object(subprocess, "run") as run, patch.object(check, "report"), \
                    contextlib.redirect_stdout(io.StringIO()):
                check.run(check.DESKTOP)
                command = run.call_args.args[0]
                env = run.call_args.kwargs["env"]
                self.assertEqual("scripts/with-openbox.sh" in command, managed)
                self.assertEqual(env.get("TIME_LEFT_TEST_WM"), "openbox" if managed else None)
                if managed:
                    self.assertEqual(command[0], "xvfb-run")
                    self.assertLess(command.index("scripts/with-openbox.sh"), command.index("./gradlew"))

    def test_scopes(self):
        for paths, expected in [
            (["app/src/main/res/layout/a.xml"], check.ANDROID),
            (["desktop/src/test/kotlin/A.kt"], check.DESKTOP),
            (["desktop/src/main/resources/panel.py"], check.DESKTOP),
            (["app/src/main/A.kt", "desktop/src/main/B.kt"], check.DESKTOP + check.ANDROID),
            (["core/src/main/A.kt"], check.ALL),
            (["desktop/build.gradle.kts"], check.ALL),
            (["app/src/main/A.kt", "gradle.properties"], check.ALL),
            (["desktop/native/Panel.m"], check.ALL),
            (["unknown"], check.ALL),
            ([], check.ALL),
        ]:
            with self.subTest(paths=paths):
                self.assertEqual(check.select(paths), expected)

    def test_git_includes_both_sides_of_moves_and_untracked_files(self):
        root = self.root
        old = root / "core/src/Old.kt"
        tracked = root / "tracked"
        tracked.write_text("original")
        old.parent.mkdir(parents=True)
        old.write_text("test")
        self.git("add", ".")
        base = self.git("write-tree")
        new = root / "app/src/New file.kt"
        new.parent.mkdir(parents=True)
        old.rename(new)
        self.git("add", "-A")
        tracked.write_text("unstaged")
        (root / "untracked\nfile").touch()
        self.assertEqual(check.changed(base, root),
                         {"core/src/Old.kt", "app/src/New file.kt", "tracked", "untracked\nfile"})


class ReleaseTest(unittest.TestCase):
    def test_bluetooth_permissions_are_optional_and_do_not_require_location(self):
        manifest = ElementTree.parse(check.ROOT / "app/src/main/AndroidManifest.xml")
        key = "{http://schemas.android.com/apk/res/android}"
        permissions = {node.get(key + "name"): node for node in manifest.findall("uses-permission")}
        for action in ("SCAN", "ADVERTISE", "CONNECT"):
            self.assertIn("android.permission.BLUETOOTH_" + action, permissions)
        self.assertEqual(permissions["android.permission.BLUETOOTH_SCAN"].get(key + "usesPermissionFlags"),
                         "neverForLocation")
        self.assertFalse(any(name.endswith("_LOCATION") for name in permissions))
        features = {node.get(key + "name"): node.get(key + "required") for node in manifest.findall("uses-feature")}
        self.assertEqual(features.get("android.hardware.bluetooth_le"), "false")

    def test_mac_explains_bluetooth_permission(self):
        info = plistlib.loads((check.ROOT / "desktop/packaging/Info.plist").read_bytes())
        self.assertTrue(info.get("NSBluetoothAlwaysUsageDescription", "").strip())
        self.assertIn("-framework CoreBluetooth", (check.ROOT / "desktop/package.sh").read_text())
        launcher = (check.ROOT / "desktop/native/TimeLeft.c").read_text()
        self.assertIn("-Dtimeleft.bluetooth=", launcher)
        self.assertIn("/MacOS/Bluetooth", launcher)
        self.assertIn("Bluetooth", (check.ROOT / "desktop/packaging/macos-installer.sh").read_text())

    def test_macos_launch_matrix_upgrade_floor(self):
        workflow = (check.ROOT / ".github/workflows/check-macos-release.yml").read_text()
        launch = workflow.split("\n  launch:", 1)[1].split("\n    steps:", 1)[0]
        rows = []
        for line in launch.splitlines():
            key, _, value = line.partition("#")[0].strip().partition(":")
            if key == "- runner":
                rows.append({})
            elif key in ("previous", "cpu"):
                rows[-1][key] = value.strip().strip("'\"")

        jobs = {(row["previous"], row.get("cpu")) for row in rows}
        required = {("fresh", None), ("v0.9.9", None), ("v0.9.10", None),
                    ("v0.9.11", "arm64"), ("v0.9.11", "x86_64"),
                    ("universal", "arm64"), ("universal", "x86_64")}
        self.assertFalse(required - jobs, f"Missing macOS launch jobs: {required - jobs}")
        deprecated = {tag for tag, _ in jobs if tag.startswith("v")
                      and tuple(map(int, tag[1:].split("."))) < (0, 9, 9)}
        self.assertFalse(deprecated, f"Direct upgrades below 0.9.9: {sorted(deprecated)}")

    def test_plan_and_missing_authorizations_never_run_external_steps(self):
        with patch.object(release, "output", return_value="abc"), patch.object(subprocess, "run") as run:
            with patch("sys.argv", ["release"]), contextlib.redirect_stdout(io.StringIO()):
                release.main()
            for args in (["stage", "--linux", "1", "--macos", "2"], ["publish"],
                         ["publish", "--confirm-tag", "v1.0.0", "--delivery=--help"]):
                with patch("sys.argv", ["release", *args]), contextlib.redirect_stderr(io.StringIO()):
                    with self.assertRaises(SystemExit) as failure:
                        release.main()
                    self.assertEqual(failure.exception.code, 2)
            run.assert_not_called()

    def test_require_successful_source_run_at_exact_commit(self):
        run = dict(path=".github/workflows/check-macos-release.yml", head_sha="abc",
                   conclusion="success", display_title="macOS source")
        release.check_run(run, "macos", "abc")
        for change in (dict(head_sha="def"), dict(conclusion="failure"), dict(path="other"),
                       dict(display_title="macOS v0.9.1")):
            with self.assertRaises(SystemExit):
                release.check_run({**run, **change}, "macos", "abc")

    def test_companions_are_installable_and_keep_desktop_permissions_narrow(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            version = Path("desktop/src/main/resources/time-left-version.txt").read_text().strip()
            names = release.companions(version)
            self.assertEqual(names, [f"time-left-{kind}-{version}.zip" for kind in
                                     ("browser", "browser-firefox-android", "gnome")])
            release.package_companions(root, version)
            self.assertEqual(sorted(names), sorted(p.name for p in root.iterdir()))
            for name in names:
                with ZipFile(root / name) as package:
                    self.assertIsNone(package.testzip())
                    self.assertFalse(any("test" in path or ".." in path for path in package.namelist()))
                    if "browser" in name:
                        manifest = json.loads(package.read("manifest.json"))
                        self.assertEqual(manifest["version"], version)
                        self.assertEqual("scripting" in manifest["permissions"], "android" in name)
                        self.assertEqual(manifest.get("optional_host_permissions", []),
                                         ["https://*/*"] if "android" in name else [])
                        self.assertIn("background.js", package.namelist())
                    else:
                        self.assertIn("metadata.json", package.namelist())

    def test_manifest_rejects_missing_or_changed_download(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.assertEqual(len(release.assets("1.2.3")), 15)
            names = release.assets("1.2.3")
            for name in names:
                (root / name).write_bytes(b"fixture")
            expected = release.manifest(root, names)
            (root / names[0]).write_bytes(b"changed")
            self.assertNotEqual(release.manifest(root, names), expected)
            (root / names[0]).unlink()
            with self.assertRaises(FileNotFoundError):
                release.manifest(root, names)


if __name__ == "__main__":
    unittest.main()
