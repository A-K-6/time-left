#!/usr/bin/env python3
"""Exercise the desktop Mac history query against synthetic intervals only."""

import sqlite3
import unittest
from pathlib import Path


HISTORY = Path(__file__).resolve().parents[1] / "desktop/src/main/resources/mac-usage.sql"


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
        query = HISTORY.read_text(encoding="utf-8")
        return self.db.execute(query, {"from": start, "until": end}).fetchall()

    def test_subsecond_visits_near_the_current_time_are_rounded_once(self):
        rows = [(1, "/app/usage", "Editor", 800000000.100, 800000000.700)]
        self.assertEqual([("Editor", 600)], self.usage(rows, 800000000, 800000000.900))

    def test_clips_and_merges_duplicate_and_overlapping_local_intervals(self):
        rows = [(1, "/app/usage", "Editor", start, end)
                for start, end in [(-5, 20), (-5, 20), (10, 35), (40, 65)]]
        rows.append((2, "/app/usage", "Other", 0, 40))
        self.assertEqual([("Editor", 55_000)], self.usage(rows))

    def test_direct_and_joined_local_events_coexist_without_importing_devices(self):
        self.db.execute("INSERT INTO ZSOURCE VALUES (3, '')")
        # A local event may carry no source relationship at all. An unresolved
        # relationship (99) has different semantics and could be another device.
        self.assertEqual([("com.apple.finder", 7_000), ("Editor", 5_000), ("Notes", 500)], self.usage([
            (None, "/app/usage", "Editor", 0, 3),
            (1, "/app/usage", "Editor", 2, 5),
            (None, "/app/usage", "com.apple.finder", 5, 12),
            (3, "/app/usage", "Notes", 12, 12.5),
            (2, "/app/usage", "Editor", 0, 30),
            (99, "/app/usage", "Unresolved", 5, 20),
            (2, "/app/usage", "Other", 0, 60),
            (1, "/app/webUsage", "private.invalid", 0, 60),
        ]))

    def test_invalid_times_and_non_app_fields_cannot_inflate_a_day_or_expose_paths(self):
        self.assertEqual([("Editor", 1_000)], self.usage([
            (1, "/app/usage", "Editor", 0, 1),
            (1, "/app/usage", "Editor", 5, "invalid"),
            (1, "/app/usage", "Calendar", 10, None),
            (1, "/app/usage", " ", 4, 8),
            (1, "/app/usage", "https://private.invalid/path", 0, 10),
            (1, "/app/usage", "<html>Title", 0, 4),
            (1, "/app/usage", "bad\x00id", 1, 4),
            (1, "/app/usage", "a" * 256, 1, 12),
        ]))

    def test_source_metadata_with_overlapping_column_names_does_not_break_the_query(self):
        self.db.execute("ALTER TABLE ZSOURCE ADD COLUMN ZSTARTDATE REAL")
        self.db.execute("ALTER TABLE ZSOURCE ADD COLUMN ZENDDATE REAL")
        self.assertEqual([("Editor", 2_000)], self.usage([(1, "/app/usage", "Editor", 8, 10)]))

    def test_out_of_range_dates_cannot_fill_the_rest_of_a_day(self):
        self.assertEqual([("Editor", 1_000)], self.usage([
            (1, "/app/usage", "Editor", 10, 11),
            (1, "/app/usage", "Editor", float("-inf"), 10),
            (1, "/app/usage", "UnknownEnd", 10, float("inf")),
            (1, "/app/usage", "UnknownStart", -1e123, 10),
            (1, "/app/usage", "UnknownEnd", 10, 1e123),
        ]))

    def test_millisecond_precision_just_across_a_day_boundary(self):
        self.assertEqual([("Editor", 750)], self.usage([
            (None, "/app/usage", "Editor", -20, .500),
            (None, "/app/usage", "Editor", .250, .750),
            (None, "/app/usage", "Editor", 1, 30),
        ], end=1))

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
