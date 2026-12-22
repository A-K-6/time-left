#!/usr/bin/env python3
"""Select the smallest applicable local checks. Never install or sign an APK."""
import argparse
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import sys
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
DESKTOP = [":desktop:test"]
ANDROID = [":app:testDebugUnitTest", ":app:compileDebugAndroidTestSources"]
ALL = [":core:test"] + DESKTOP + ANDROID
WORKFLOW_TESTS = ("scripts/test_workflow.py", "scripts/test_delivery.py", "scripts/test_worktrees.py")
WORKFLOW_FILES = {
    *WORKFLOW_TESTS, "AGENTS.md", "README.md", "docs/delivery.md", "docs/calendar-delivery.md",
    "docs/releasing.md", "docs/workspaces.md", "scripts/check.py", "scripts/delivery.py",
    "scripts/git_fixture.py", "scripts/release.py", "scripts/worktrees.py",
    ".github/workflows/check-linux-release.yml", ".github/workflows/check-macos-release.yml",
}


def changed(base, root=ROOT):
    def git(*args):
        return subprocess.check_output(["git", *args], cwd=root)

    tree = git("rev-parse", "--verify", "--end-of-options", base + "^{tree}").strip().decode()
    diff = ["diff", "--no-renames", "--name-only", "-z"]
    names = (git(*diff, "--cached", tree, "--") + git(*diff, "--") +
             git("ls-files", "-z", "--others", "--exclude-standard"))
    return set(os.fsdecode(names).split("\0")) - {""}


def select(paths):
    if paths and set(paths) <= WORKFLOW_FILES:
        return []  # Only the offline workflow suite needs to run.
    if not paths or any(not p.startswith(("app/src/", "desktop/src/")) for p in paths):
        return ALL
    modules = {p.split("/")[0] for p in paths}
    return (DESKTOP if "desktop" in modules else []) + (ANDROID if "app" in modules else [])


def report(module, release):
    results = ROOT / module / "build/test-results/test"
    suites = [ElementTree.parse(p).getroot() for p in results.glob("TEST-*.xml")]
    tests = sum(int(s.get("tests")) for s in suites)
    skipped = sum(int(s.get("skipped")) for s in suites)
    print(f"{module} reports: {tests} tests, {skipped} skipped")
    if not tests or (release and skipped):
        sys.exit(f"{module}: missing or incomplete test results")


def run(tasks, *, plan=False, offline=False, release=False):
    if not tasks or ":core:test" in tasks:
        for test in WORKFLOW_TESTS:
            command = [sys.executable, "-B", test]
            print(shlex.join(command), flush=True)
            if not plan:
                subprocess.run(command, cwd=ROOT, check=True)
        if not tasks:
            return
    cmd = ["./gradlew", "--build-cache", "--quiet"]
    if offline:
        cmd.append("--offline")
    env = os.environ.copy()
    if ":desktop:test" in tasks:
        env.pop("TIME_LEFT_TEST_WM", None)
        if (release and plan) or (sys.platform.startswith("linux") and shutil.which("xvfb-run")):
            if shutil.which("openbox") and shutil.which("xprop"):
                env["TIME_LEFT_TEST_WM"] = "openbox"
                cmd = ["scripts/with-openbox.sh", *cmd]
            else:
                print("Focus tests need a window manager. Install Openbox and xprop for the private display.")
            cmd = ["xvfb-run", "-a", "-s", "-screen 0 1600x1000x24", *cmd]
            env["TIME_LEFT_GESTURE_TESTS"] = "1"
        elif release:
            sys.exit("Use Linux with xvfb-run and xauth for release tests.")
        else:
            env.pop("TIME_LEFT_GESTURE_TESTS", None)
            print("No isolated display. Robot tests disabled, headless runs skip window tests.")
        for path in (ROOT / "desktop/src/main/resources").glob("*.py"):
            compile(path.read_bytes(), str(path), "exec")
        if not plan:
            subprocess.run([sys.executable, "-B", "scripts/test_system_history.py"], cwd=ROOT, check=True)
            subprocess.run([sys.executable, "-B", "scripts/test_browser_history.py"], cwd=ROOT, check=True)
    if ":app:testDebugUnitTest" in tasks:
        print("Android instrumentation compiles only. Run Compose checks separately with -PtimeLeftUiTests=true.")
    if ":core:test" in tasks:
        print("Full local checks. Native packages and devices need separate verification.")
    for task in tasks:
        cmd.append(task)
        if release and task in (":core:test", ":desktop:test", ":app:testDebugUnitTest"):
            cmd.append("--rerun")
    print(shlex.join(cmd), flush=True)
    if not plan:
        subprocess.run(cmd, cwd=ROOT, env=env, check=True)
        for module in ("core", "desktop"):
            if f":{module}:test" in tasks:
                report(module, release)
        print("Gradle passed." if release else "Gradle passed (may reuse cached results).")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--base", default="HEAD", help="compare against a Git revision")
    group.add_argument("--all", action="store_true")
    parser.add_argument("--plan", action="store_true")
    parser.add_argument("--offline", action="store_true")
    args = parser.parse_args()
    run(ALL if args.all else select(changed(args.base)), plan=args.plan, offline=args.offline)
