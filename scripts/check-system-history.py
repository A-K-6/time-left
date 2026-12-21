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

    def verify(expected, date=day, zone="UTC"):
        before = snapshot()
        sp.run([java, f"-Duser.timezone={zone}", *cmd, str(date), expected, sqlite],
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
    verify("usage")
    assert db.read_bytes() == checkpointed


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mac-app", type=Path, help="Test the installed Mac app and native name lookup")
    with tempfile.TemporaryDirectory(prefix="history fixture ") as private:
        check(Path(private), parser.parse_args().mac_app)
