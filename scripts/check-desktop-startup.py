#!/usr/bin/env python3
"""Exercise a packaged app in a disposable CI desktop. Never install a real login item."""
from pathlib import Path
import fcntl
import os
import plistlib
import shlex
import socket
import subprocess as sp
import sys
import tempfile
import time


def check(app, home):
    mac = sys.platform == "darwin"
    scripts = Path(__file__).resolve().parent
    (home / ".startup-test").touch()
    env = dict(os.environ, HOME=str(home), JAVA_TOOL_OPTIONS=f"-Duser.home={home}",
               XDG_CONFIG_HOME=str(home / "config"), XDG_STATE_HOME=str(home / "state"),
               XDG_CACHE_HOME=str(home / "cache"), XDG_DATA_HOME=str(home / "data"))
    if mac:
        launcher = app / "Contents/MacOS/TimeLeft"
        lib = app / "Contents/app"
        profile = home / "Library/Application Support/Time Left"
        entry = home / "Library/LaunchAgents/dev.calendarquiet.desktop.plist"
        options = [f"-Dtimeleft.launcher={launcher}", f"-Dtimeleft.calendars={launcher.parent}/Calendars"]
        sp.run(["swiftc", scripts / "StartupWindow.swift", "-o", home / "window"], check=True)
    else:
        launcher = app / "bin/Time Left"
        lib = app / "lib/app"
        profile = home / "state/time-left"
        entry = home / "config/autostart/dev.calendarquiet.desktop.desktop"
        options = [f"-Djpackage.app-path={launcher}"]

    def run(*cmd):
        sp.run(cmd, check=True, env=env, timeout=20)

    def visible(pid):
        if mac:
            return sp.check_output([home / "window", str(pid)], timeout=5).strip() == b"visible"
        result = sp.run(["xdotool", "search", "--onlyvisible", "--name", "Time Left"],
                        stdout=sp.DEVNULL, timeout=5)
        assert result.returncode in (0, 1)
        return result.returncode == 0

    # A leftover OS entry on an unconfigured installation must have no effect.
    run(launcher, "--background")
    assert not profile.exists()
    run("javac", "-cp", f"{lib}/*", "-d", home, scripts / "StartupFixture.java")
    fixture = ["java", *options, "-cp", f"{lib}/*:{home}", "StartupFixture", profile, home]
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        address = probe.getsockname()
    run(*fixture, str(address[1]))
    marker = profile / "start-at-login"
    assert marker.read_text() == str(launcher)
    if mac:
        job = plistlib.loads(entry.read_bytes())
        assert job["RunAtLoad"] and job["LimitLoadToSessionType"] == "Aqua"
        command = job["ProgramArguments"]
    else:
        run("desktop-file-validate", entry)
        command = shlex.split(next(s[5:] for s in entry.read_text().splitlines() if s.startswith("Exec=")))
    assert command == [str(launcher), "--background"]
    key = profile / "nearby.pem"
    identity = key.read_bytes()
    # A quiet launch must not own the profile if no user action could reveal it.
    settings = profile / "nearby.properties"
    original = settings.read_bytes()
    for path in (profile / "activate.sock", profile / "activate-1.sock"):
        path.write_text("unrelated")
    run(*command)
    assert settings.read_bytes() == original, "Sync ran before the session could be reopened"
    for path in (profile / "activate.sock", profile / "activate-1.sock"):
        assert path.read_text() == "unrelated"
        path.unlink()
    # Execute the generated arguments in this isolated desktop, without changing the host's session.
    with sp.Popen(command, env=env) as process:
        try:
            for _ in range(100):
                assert process.poll() is None and not visible(process.pid), "Unexpected login exit or window"
                if (profile / "activate.sock").is_socket():
                    try:
                        socket.create_connection(address, timeout=1).close()
                        break
                    except OSError:
                        pass
                time.sleep(.1)
            else:
                raise AssertionError("Login never reached the sync listener")
            run(*command)
            assert process.poll() is None and not visible(process.pid), "Duplicate login opened a window"
            if mac:
                run("pgrep", "-P", str(process.pid), "-x", "Panel")
                run(home / "window", str(process.pid), "--quiet")
                assert not visible(process.pid)
            run(launcher)
            for _ in range(80):
                assert process.poll() is None
                if visible(process.pid):
                    break
                time.sleep(.1)
            else:
                raise AssertionError("Manual launch did not reopen the existing instance")
        finally:
            process.terminate()
            try:
                process.wait(timeout=8)
            except sp.TimeoutExpired:
                process.kill()
    if mac and env.get("RUNNER_ENVIRONMENT") == "github-hosted":
        # Also exercise RunAtLoad in the disposable runner's GUI domain. Load
        # just this test job from /tmp and leave no agent installed at logout.
        domain = f"gui/{os.getuid()}"
        job["Label"] += ".test." + home.name
        job["EnvironmentVariables"] = {k: env[k] for k in ("JAVA_TOOL_OPTIONS", "HOME")}
        transient = home / "session-test.plist"
        transient.write_bytes(plistlib.dumps(job))
        run("launchctl", "bootstrap", domain, transient)
        try:
            for _ in range(50):
                result = sp.run(["lsof", "-t", profile / "app.lock"], capture_output=True, timeout=5)
                if result.returncode == 0:
                    pid = int(result.stdout.strip())
                    if sp.run(["pgrep", "-P", str(pid), "-x", "Panel"], stdout=sp.DEVNULL).returncode == 0:
                        run(home / "window", str(pid), "--quiet")
                        assert not visible(pid)
                        print("launchd started the menu bar session")
                        break
                time.sleep(.25)
            else:
                raise AssertionError("RunAtLoad did not start a menu bar session")
        finally:
            run("launchctl", "bootout", f"{domain}/{job['Label']}")
    run(*fixture, "off")
    assert not entry.exists() and not marker.exists()
    run(*command)
    assert key.read_bytes() == identity
    print("Passed quiet startup, sync listener, duplicate, manual reopen, opt-out and stale launch")

    # Model an earlier instance quitting after a manual launch has connected
    # but before it could reveal its window. Use an entirely fresh profile.
    scratch = home / "interrupted"
    fresh = scratch / profile.relative_to(home)
    fresh.mkdir(parents=True)
    (fresh / "calendar.json").write_text('{"useDevice":false}')
    activation = fresh / "activate.sock"
    isolated = dict(env, HOME=str(scratch), JAVA_TOOL_OPTIONS=f"-Duser.home={scratch}",
                    XDG_STATE_HOME=str(scratch / "state"))
    with (fresh / "app.lock").open("a") as lock, socket.socket(socket.AF_UNIX) as old:
        fcntl.lockf(lock, fcntl.LOCK_EX)
        old.settimeout(10)
        old.bind(str(activation))
        old.listen()
        with sp.Popen([launcher], env=isolated) as manual:
            try:
                connection, _ = old.accept()
                with connection:
                    activation.unlink()
                fcntl.lockf(lock, fcntl.LOCK_UN)
                for _ in range(100):
                    assert manual.poll() is None, "Manual launch lost during shutdown"
                    if activation.is_socket() and visible(manual.pid):
                        print("Manual launch recovered after the previous instance went away")
                        break
                    time.sleep(.1)
                else:
                    raise AssertionError("Missing new window after interrupted activation")
            finally:
                manual.terminate()


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="tl-login-", dir="/tmp") as scratch:
        check(Path(sys.argv[1]).resolve(), Path(scratch))
