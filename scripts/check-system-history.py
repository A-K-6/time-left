#!/usr/bin/env python3
"""Check the real desktop SQLite process with isolated, synthetic app usage."""
import argparse
import datetime
import os
from pathlib import Path
import platform
import shutil
import sqlite3
import subprocess as sp
import tempfile
import time


def check(home, app):
    scripts = Path(__file__).resolve().parent
    env = dict(os.environ, HOME=str(home), TMPDIR=str(home))
    (home / ".history-test").touch()
    # Ignore initialization files even when sqlite3 inherits a shell environment.
    (home / ".sqliterc").write_text(".quit 42\n")
    if app:
        assert platform.system() == "Darwin"
        contents = app / "Contents"
        lib = contents / "app"
        java = contents / f"runtime-{platform.machine()}/Contents/Home/bin/java"
        options = [f"-Dtimeleft.calendars={contents}/MacOS/Calendars"]
        sqlite = "mac"
    else:
        lib = scripts.parent / "desktop/build/install/time-left/lib"
        java, options, sqlite = "java", [], shutil.which("sqlite3")
        if not sqlite:
            raise SystemExit("Install the sqlite3 CLI to exercise the installed desktop reader.")
    sp.run(["javac", "-cp", f"{lib}/*", "-d", home, scripts / "CheckSystemHistory.java"],
           check=True, timeout=30, env=env)
    cmd = [*options, f"-Duser.home={home}", f"-Djava.io.tmpdir={home}",
           "-cp", f"{lib}/*:{home}", "CheckSystemHistory", home]
    day = datetime.date(2024, 2, 29)
    start = (day - datetime.date(2001, 1, 1)).days * 86400
    db = home / "Library/Application Support/Knowledge/knowledgeC.db"
    db.parent.mkdir(parents=True)

    def snapshot():
        # Closing another fd in this process would drop SQLite's POSIX locks.
        result = {}
        for path in db.parent.iterdir():
            stat = path.stat()
            # A read-only connection can initialize the shared lock index and an empty WAL.
            if path.name == db.name + "-shm" or (path.name == db.name + "-wal" and stat.st_size == 0):
                continue
            result[path.name] = stat.st_ino, stat.st_size, stat.st_mtime_ns
        return result

    def verify(expected, date=day, zone="UTC", reader=sqlite):
        before = snapshot()
        sp.run([java, f"-Duser.timezone={zone}", *cmd, str(date), expected, reader],
               check=True, env=env, timeout=15)
        assert before == snapshot(), "The preview changed the source or wrote a file"
        print(f"PASS {expected}", flush=True)

    verify("MISSING")
    db.symlink_to(home / ".history-test")
    verify("FORMAT")
    db.unlink()
    db.write_bytes(b"not a database")
    if os.geteuid() != 0:
        db.chmod(0)
        try:
            verify("ACCESS")
        finally:
            db.chmod(0o600)
    verify("FORMAT")
    db.unlink()
    with sqlite3.connect(db, isolation_level=None) as conn:
        conn.execute("CREATE TABLE ZOBJECT(BAD)")
        verify("FORMAT")
        conn.execute("BEGIN EXCLUSIVE")
        verify("BUSY")
        conn.rollback()
        conn.executescript("""
            DROP TABLE ZOBJECT;
            CREATE TABLE ZSOURCE(Z_PK INTEGER PRIMARY KEY, ZDEVICEID TEXT);
            CREATE TABLE ZOBJECT(ZSOURCE INTEGER, ZSTREAMNAME TEXT, ZVALUESTRING TEXT,
                                 ZSTARTDATE REAL, ZENDDATE REAL);
            INSERT INTO ZSOURCE VALUES (1,NULL),(2,'other-device'),(3,'');
        """)
        verify("empty")
        assert conn.execute("PRAGMA journal_mode=WAL").fetchone()[0] == "wal"
        conn.execute("PRAGMA wal_autocheckpoint=0")
        conn.executemany("INSERT INTO ZOBJECT VALUES (?, '/app/usage', ?, ?, ?)", [
            (None, "org.example.TestEditor", start - 1, start + 3),
            (1, "org.example.TestEditor", start + 2, start + 5),
            (2, "org.example.TestEditor", start + 4, start + 25),
            (None, "com.apple.finder", start + 5, start + 12),
            (3, "Notes", start + 12, start + 12.5),
            (99, "Other", start + 10, start + 60),
        ])
        assert Path(str(db) + "-wal").stat().st_size > 0
        conn.execute("BEGIN IMMEDIATE")
        conn.execute("INSERT INTO ZOBJECT VALUES (1,'/app/usage','Uncommitted',?,?)", (start, start + 60))
        verify("usage")
        verify("empty", day + datetime.timedelta(days=1))
        conn.rollback()
        # New York's two 2024 transitions. UTC midnight offsets are independent
        # of the JVM's date math. Include a second on both sides of each day.
        for date, offset, hours in [(datetime.date(2024, 3, 10), 5, 23), (datetime.date(2024, 11, 3), 4, 25)]:
            midnight = (date - datetime.date(2001, 1, 1)).days * 86400 + offset * 3600
            conn.execute("INSERT INTO ZOBJECT VALUES (NULL,'/app/usage','org.example.AllDay',?,?)",
                         (midnight - 1, midnight + hours * 3600 + 1))
            verify(f"{hours}h", date, "America/New_York")
    conn.close()
    checkpointed = db.read_bytes()
    assert checkpointed[18:20] == b"\x02\x02"
    assert set(db.parent.iterdir()) == {db}
    # Force the system CLI's open error independently of the host SQLite build.
    # Start a writer just as the retry reads the main file. A shared lock must
    # keep the new WAL visible until the reader discards the obsolete result.
    race = home / "racing-sqlite"
    race.write_text("""#!/usr/bin/env python3
import os, sqlite3, sys
from pathlib import Path
from urllib.parse import unquote, urlsplit
sys.stdin.read()
home = Path(os.environ["HOME"])
db = home / "Library/Application Support/Knowledge/knowledgeC.db"
if not sys.argv[-1].startswith("file:"):
    print("unable to open database file", file=sys.stderr)
    sys.exit(1)
assert "-readonly" in sys.argv and "immutable=1" in sys.argv[-1]
assert Path(unquote(urlsplit(sys.argv[-1]).path)).samefile(db)
assert not (home / "retried").exists()
(home / "retried").touch()
case = os.environ["HISTORY_FIXTURE"]
if case == "replace":
    db.rename(db.with_suffix(".old"))
    db.write_bytes(db.with_suffix(".old").read_bytes())
elif case != "format":
    writer = sqlite3.connect(db)
    writer.execute("INSERT INTO ZSOURCE VALUES (4,'other-device')")
    writer.commit()
    writer.close()
    assert Path(str(db) + "-wal").stat().st_size > 0
if case in ("format", "writer-error"):
    print("database disk image is malformed", file=sys.stderr)
    sys.exit(1)
print("[]")
""")
    race.chmod(0o700)
    for suffix in ("-wal", "-shm", "-journal"):
        sidecar = Path(str(db) + suffix)
        sidecar.touch()
        verify("ACCESS", reader=race)
        assert not (home / "retried").exists()
        sidecar.unlink()
    if os.geteuid() != 0:
        # WAL mode survives the last writer. Some SQLite builds fail the next
        # read-only open when they cannot create a fresh WAL and lock index.
        original = db.parent.stat().st_mode
        db.parent.chmod(0o500)
        try:
            verify("usage")
            assert set(db.parent.iterdir()) == {db}
        finally:
            db.parent.chmod(original)
    race_db = db.with_suffix(".before")
    db.rename(race_db)
    for case in ("format", "replace", "writer", "writer-error"):
        db.write_bytes(checkpointed)
        expected = "FORMAT" if case == "format" else "BUSY"
        sp.run([java, "-Duser.timezone=UTC", *cmd, str(day), expected, race],
               check=True, env=dict(env, HISTORY_FIXTURE=case), timeout=15)
        (home / "retried").unlink()
        print("PASS checkpoint", case, flush=True)
        for suffix in ("-wal", "-shm"):
            Path(str(db) + suffix).unlink(missing_ok=True)
        db.with_suffix(".old").unlink(missing_ok=True)
    race_db.replace(db)
    verify("usage")
    assert db.read_bytes() == checkpointed

    # Test the bundled JVM and platform reader against a complete local day.
    # Use a fixed UTC midday on the preceding day, even around midnight or DST.
    yesterday = datetime.datetime.now(datetime.timezone.utc).date() - datetime.timedelta(days=1)
    noon = ((yesterday - datetime.date(1970, 1, 1)).days * 86400 + 43200) * 1000
    root = home / ("Library/Application Support" if app else ".config")
    chrome = root / ("Google/Chrome" if app else "google-chrome") / "Default/History"
    firefox = root / ("Firefox/Profiles" if app else "mozilla/firefox") / "sample.default/places.sqlite"
    for path in (chrome, firefox):
        path.parent.mkdir(parents=True)
    conn = sqlite3.connect(chrome)
    conn.executescript("""
        CREATE TABLE visits(id, url, visit_time, visit_duration, originator_cache_guid);
        CREATE TABLE urls(id, url);
        CREATE TABLE context_annotations(visit_id, total_foreground_duration);
        CREATE TABLE visit_source(id, source);
        INSERT INTO urls VALUES(1, 'https://work.example/private?query=hidden');
        INSERT INTO context_annotations VALUES(1, 7000000);
    """)
    conn.execute("INSERT INTO visits VALUES(1, 1, ?, 12000000, '')", ((noon + 11644473600000) * 1000,))
    conn.commit()
    conn.close()
    conn = sqlite3.connect(firefox)
    conn.executescript("""
        CREATE TABLE moz_places_metadata(place_id, created_at, updated_at, total_view_time);
        CREATE TABLE moz_places(id, origin_id);
        CREATE TABLE moz_origins(id, prefix, host);
        INSERT INTO moz_places VALUES(1, 1);
        INSERT INTO moz_origins VALUES(1, 'https://', 'research.example');
    """)
    conn.execute("INSERT INTO moz_places_metadata VALUES(1, ?, ?, 7000)", (noon, noon + 12000))
    conn.commit()
    conn.close()
    originals = {path: path.read_bytes() for path in (chrome, firefox)}
    verify("browser", yesterday)
    for path, data in originals.items():
        assert path.read_bytes() == data and set(path.parent.iterdir()) == {path}

    if app and env.get("RUNNER_ENVIRONMENT") == "github-hosted":
        # Exercise the actual shortcut only in the disposable GUI session.
        # Never toggle a setting, request access or inspect the contents of the pane.
        verify("settings")
        for _ in range(50):
            if sp.run(["pgrep", "-x", "System Settings"], stdout=sp.DEVNULL, timeout=3).returncode == 0:
                print("System Settings opened", flush=True)
                break
            time.sleep(.1)
        else:
            raise AssertionError("The Screen Time shortcut did not launch System Settings")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mac-app", type=Path, help="Test the installed Mac app and native name lookup")
    with tempfile.TemporaryDirectory(prefix="history fixture #?% é ") as private:
        check(Path(private), parser.parse_args().mac_app)
