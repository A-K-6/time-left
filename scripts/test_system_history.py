#!/usr/bin/env python3
"""Exercise the desktop Mac history query against synthetic intervals only."""

import re
import sqlite3
import unittest
from pathlib import Path


HISTORY = Path(__file__).resolve().parents[1] / "desktop/src/main/kotlin/dev/calendarquiet/desktop/History.kt"


class SystemHistoryTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.executescript("""
            CREATE TABLE ZSOURCE (Z_PK INTEGER PRIMARY KEY, ZDEVICEID TEXT);
            CREATE TABLE ZOBJECT (ZSOURCE INTEGER, ZSTREAMNAME TEXT, ZVALUESTRING TEXT,
                                  ZSTARTDATE REAL, ZENDDATE REAL);
            INSERT INTO ZSOURCE VALUES (1, NULL), (2, 'other-device');
        """)

    def usage(self, rows, start=0, end=60):
        self.db.executemany("INSERT INTO ZOBJECT VALUES (?, ?, ?, ?, ?)", rows)
        # Kotlin's $from and $until also work as SQLite named parameters.
        literals = re.findall(r'"""(.*?)"""', HISTORY.read_text(encoding="utf-8"), re.DOTALL)
        query, = (sql for sql in literals if "/app/usage" in sql)
        return self.db.execute(query, {"from": start, "until": end}).fetchall()

    def test_subsecond_visits_near_the_current_time_are_rounded_once(self):
        rows = [(1, "/app/usage", "Editor", 800000000.100, 800000000.700)]
        self.assertEqual([("Editor", 600)], self.usage(rows, 800000000, 800000000.900))

    def test_clips_and_merges_duplicate_and_overlapping_local_intervals(self):
        rows = [(1, "/app/usage", "Editor", start, end)
                for start, end in [(-5, 20), (-5, 20), (10, 35), (40, 65)]]
        rows.append((2, "/app/usage", "Other", 0, 40))
        self.assertEqual([("Editor", 55_000)], self.usage(rows))

    def test_nested_intervals_keep_the_longest_end_and_other_apps_stay_separate(self):
        self.assertEqual([("Editor", 45_000), ("Browser", 10_500)], self.usage([
            (1, "/app/usage", "Editor", 20, 45),
            (1, "/app/usage", "Editor", 0, 30),
            (1, "/app/usage", "Editor", 5, 10),
            (1, "/app/usage", "Browser", 5.25, 15.75),
            (2, "/app/usage", "Editor", 45, 59),
            (1, "/app/usage", "Outside", -20, 0),
            (1, "/app/usage", "Outside", 60, 90),
            (1, "/app/usage", "Backwards", 30, 20),
            (1, "/app/usage", None, 10, 40),
            (1, "/other", "Other", 0, 60),
        ]))


if __name__ == "__main__":
    unittest.main()
