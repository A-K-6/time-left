"""Rehearse a PM handoff and release decisions in a disposable repository."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import unittest

from git_fixture import GitFixture
import release


SCRIPT = Path(__file__).with_name("delivery.py").resolve()


class DeliveryTest(GitFixture):
    def setUp(self):
        super().setUp()
        (self.root / ".gitignore").write_text("artifacts/\n")
        self.commit("base")
        self.run_cli("start", "calendar", "Hide event titles", "android", "desktop")
        self.folder = self.root / "artifacts/delivery/calendar"
        self.path = self.folder / "plan.json"
        self.plan = json.loads(self.path.read_text())
        self.plan.update(design="Manual local switch", outside="Automatic detection",
                         rollback="Remove switch, ignore old preference")
        for team, path in (("android", "app"), ("desktop", "desktop/src")):
            self.plan["teams"][team].update(owner="dev-" + team, paths=[path],
                                             accept="No title on " + team)
        self.save()
        (self.root / "app").mkdir()
        (self.root / "app/Calendar.kt").touch()
        self.commit("integrated")

    def commit(self, message):
        self.git("add", ".")
        self.git("commit", "-qm", message)

    def save(self):
        self.path.write_text(json.dumps(self.plan))

    def run_cli(self, *args, ok=True):
        result = subprocess.run([sys.executable, "-B", SCRIPT, *args],
                                cwd=self.root, text=True, capture_output=True)
        output = result.stdout + result.stderr
        self.assertNotIn("Traceback", output)
        self.assertEqual(result.returncode == 0, ok, output)
        return output.strip()

    def review(self, token, team, verdict="approve", by="qa", ok=True):
        return self.run_cli("review", "calendar", team, verdict, "--at", token, "--by", by,
                            "--evidence", f"Synthetic meeting on {team}, check 1", ok=ok)

    def test_brief_has_boundaries_and_no_overlapping_writers(self):
        self.run_cli("start", "calendar", "overwrite", "app", ok=False)
        self.run_cli("start", "../escape", "bad", "app", ok=False)
        brief = self.run_cli("brief", "calendar", "desktop")
        for text in ("Hide event titles", "Manual local switch", "No title on desktop",
                     "desktop/src", "dev-desktop", self.plan["base"]):
            self.assertIn(text, brief)
        for path in ("app/src", "app", ".", "../desktop", "/tmp", "desktop/*"):
            with self.subTest(path=path):
                self.plan["teams"]["desktop"]["paths"] = [path]
                self.save()
                self.run_cli("brief", "calendar", ok=False)
        self.plan["teams"]["desktop"]["paths"] = ["app-two"]
        self.save()
        self.run_cli("brief", "calendar")

    def test_conflicting_reviews_block_until_rechecked_by_dissenter(self):
        token = self.run_cli("candidate", "calendar")
        packet = self.run_cli("brief", "calendar", "desktop", "--qa")
        for value in (token, "read-only", "No title on desktop", "approve", "reject", "blocked"):
            self.assertIn(value, packet)
        self.review(token, "android", by="Dev-Desktop", ok=False)
        self.review(token, "bogus", ok=False)
        self.review(token, "android")
        self.assertIn("desktop", self.run_cli("gate", "calendar", ok=False))
        self.review(token, "desktop", "reject", by="privacy")
        self.review(token, "desktop")
        retest = self.run_cli("brief", "calendar", "desktop", "--qa")
        self.assertIn("privacy", retest)
        self.assertIn("Synthetic meeting on desktop", retest)
        self.assertIn("privacy", self.run_cli("gate", "calendar", ok=False))
        self.review(token, "desktop", "blocked", by="privacy")
        self.run_cli("gate", "calendar", ok=False)
        self.review(token, "desktop", by="privacy")
        self.run_cli("gate", "calendar")

    def test_dirty_out_of_scope_stale_and_revised_plans_fail_closed(self):
        token = self.run_cli("candidate", "calendar")
        self.review(token, "android")
        self.review(token, "desktop")
        (self.root / "app/Calendar.kt").write_text("fix")
        self.run_cli("gate", "calendar", ok=False)
        self.commit("correction")
        self.review(token, "desktop", ok=False)
        self.run_cli("gate", "calendar", ok=False)
        fixed = self.run_cli("candidate", "calendar")
        self.review(fixed, "android")
        self.review(fixed, "desktop")
        self.run_cli("gate", "calendar")
        self.plan["design"] = "Protection also applies to accessibility labels"
        self.save()
        self.review(fixed, "android", ok=False)
        self.run_cli("gate", "calendar", ok=False)
        (self.root / "unexpected").touch()
        self.run_cli("candidate", "calendar", ok=False)
        self.commit("outside team scope")
        self.assertIn("unexpected", self.run_cli("candidate", "calendar", ok=False))

    def test_a_new_candidate_cannot_dismiss_an_unresolved_objection(self):
        token = self.run_cli("candidate", "calendar")
        self.review(token, "desktop", "reject", by="privacy")
        (self.root / "app/Calendar.kt").write_text("unrelated fix")
        self.commit("Android only")
        revised = self.run_cli("candidate", "calendar")
        for team in self.plan["teams"]:
            self.review(revised, team)
        self.assertIn("privacy", self.run_cli("gate", "calendar", ok=False))
        self.review(revised, "desktop", by="privacy")
        self.run_cli("gate", "calendar")

    def add_release_teams(self):
        for name in ("macos", "linux", "companions"):
            self.plan["teams"][name] = dict(owner="dev-" + name, paths=[], accept="Upgrade " + name)
        self.save()

    def stage_packages(self):
        source = SCRIPT.parents[1]
        for name in ("scripts/release.py", "scripts/check.py", "scripts/delivery.py",
                     "desktop/src/main/resources/time-left-version.txt", "desktop/packaging/Info.plist",
                     "browser-extension/manifest.json", "app/build.gradle.kts"):
            (self.root / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(source / name, self.root / name)
        self.commit("release tooling")
        self.plan["base"] = self.git("rev-parse", "HEAD")
        (self.root / "app/Calendar.kt").write_text("feature")
        self.commit("feature")
        version = (self.root / "desktop/src/main/resources/time-left-version.txt").read_text().strip()
        packages = self.root / "artifacts/release" / self.git("rev-parse", "HEAD") / "packages"
        packages.mkdir(parents=True)
        names = release.assets(version)
        for name in names:
            (packages / name).write_text(name)
        (packages / "SHA256SUMS.txt").write_text(release.manifest(packages, names))
        self.save()
        return packages, version

    def test_release_requires_all_platforms_and_exact_staged_packages(self):
        packages, version = self.stage_packages()
        token = self.run_cli("candidate", "calendar")
        for team in self.plan["teams"]:
            self.review(token, team)
        self.run_cli("gate", "calendar")
        self.run_cli("gate", "calendar", "--release", ok=False)
        self.add_release_teams()
        token = self.run_cli("candidate", "calendar")
        for team in self.plan["teams"]:
            self.review(token, team)
        self.run_cli("gate", "calendar", "--release")
        names = release.assets(version)
        (packages / names[0]).write_text("replaced installer")
        self.run_cli("gate", "calendar", "--release", ok=False)
        self.run_cli("candidate", "calendar", ok=False)
        sums = packages / "SHA256SUMS.txt"
        sums.write_text(release.manifest(packages, names))
        self.run_cli("gate", "calendar", "--release", ok=False)
        self.review(token, "android", ok=False)
        (packages / names[0]).unlink()
        self.run_cli("candidate", "calendar", ok=False)
        sums.unlink()
        self.run_cli("gate", "calendar", "--release", ok=False)

    def test_publish_checks_qa_before_contacting_github_and_preserves_verify(self):
        # Give the release script a private PATH with only Git and two local fakes.
        tools = self.root / "artifacts/bin"
        tools.mkdir()
        (tools / "git").symlink_to(shutil.which("git"))
        for name, body in {
            "gh": 'echo "$1" >> artifacts/calls\nif [ "$1" = api ]; then git rev-parse HEAD; fi',
            "curl": '/bin/cp "$PACKAGES/${6##*/}" "$5"',
        }.items():
            path = tools / name
            path.write_text("#!/bin/sh\n" + body + "\n")
            path.chmod(0o755)
        packages, version = self.stage_packages()
        self.add_release_teams()
        calls = self.root / "artifacts/calls"

        def invoke(*args):
            return subprocess.run([sys.executable, "-B", "scripts/release.py", *args],
                                  env=dict(os.environ, PATH=str(tools), PACKAGES=str(packages)),
                                  cwd=self.root, capture_output=True, text=True)

        publish = ["publish", "--confirm-tag", "v" + version, "--delivery", "calendar"]
        blocked = invoke(*publish)
        self.assertNotEqual(blocked.returncode, 0)
        self.assertIn("QA", blocked.stderr)
        self.assertFalse(calls.exists())
        token = self.run_cli("candidate", "calendar")
        for team in self.plan["teams"]:
            self.review(token, team)
        result = invoke(*publish)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(calls.read_text().splitlines(), ["api", "release"])
        self.review(token, "linux", "reject")
        self.assertNotEqual(invoke(*publish).returncode, 0)
        self.assertNotEqual(invoke(*publish[:3], "--delivery=--help").returncode, 0)
        self.assertEqual(invoke("verify").returncode, 0)
        self.assertEqual(calls.read_text().splitlines(), ["api", "release"])


if __name__ == "__main__":
    unittest.main()
