"""Only synthetic local databases. These checks never open an installed browser."""
from pathlib import Path
import sqlite3
import unittest

RESOURCES = Path(__file__).resolve().parents[1] / "desktop/src/main/resources"
CHROME_EPOCH = 11644473600000000


class BrowserHistoryTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)

    def totals(self, engine):
        # Millisecond boundaries are supplied by the app in the local time zone.
        days = "(0,0,60000),(1,60000,130000)"
        sql = (RESOURCES / f"{engine}-usage.sql").read_text().replace("$days", days)
        return sorted(self.db.execute(sql).fetchall())

    def test_chromium_uses_only_local_foreground_durations_and_never_returns_a_url(self):
        self.db.executescript("""
            CREATE TABLE visits (id INTEGER PRIMARY KEY, url INTEGER, visit_time INTEGER,
                                 visit_duration INTEGER, originator_cache_guid TEXT);
            CREATE TABLE urls (id INTEGER PRIMARY KEY, url TEXT);
            CREATE TABLE context_annotations (visit_id INTEGER PRIMARY KEY, total_foreground_duration INTEGER);
            CREATE TABLE visit_source (id INTEGER PRIMARY KEY, source INTEGER);
        """)

        def visit(i, url, us, at=900, duration=10000, source=None, remote=""):
            self.db.execute("INSERT INTO visits VALUES(?,?,?,?,?)",
                            (i, i, CHROME_EPOCH + at * 1000, duration * 1000, remote))
            self.db.execute("INSERT INTO urls VALUES(?,?)", (i, url))
            if us is not None:
                self.db.execute("INSERT INTO context_annotations VALUES(?,?)", (i, us))
            if source is not None:
                self.db.execute("INSERT INTO visit_source VALUES(?,?)", (i, source))

        visit(1, "https://work.example:8443/path-private?query=secret", 6103500)
        visit(2, "http://WORK.example/another", 500500, source=1)
        visit(3, "http://other.example/", 812000, at=60000)
        visit(4, "https://remote.example/", 1000000, remote="other-device")
        visit(5, "https://sync.example/", 1000000, source=0)
        visit(6, "https://import.example/", 1000000, source=3)
        visit(7, "https://unknown.example/", -1000000)
        visit(8, "https://missing.example/", None)
        visit(9, "https://inactive.example/", 0)
        visit(10, "chrome://settings/privacy", 8000000)
        visit(11, "https://crosses.example/", 400000, at=59000)
        visit(12, "https://user:password@secret.example/", 100000)
        visit(13, "https://fake.example?pass=sensitive", 100000)
        visit(14, "https://future.example/", 100000, at=140000)
        visit(15, "https://justpath.example/secret", 600000000)
        self.assertEqual([(0, "work.example", 6604), (1, "other.example", 812)], self.totals("chromium"))

    def test_firefox_view_time_is_not_visits_or_typing_or_an_idle_interval(self):
        self.db.executescript("""
            CREATE TABLE moz_places_metadata (place_id INTEGER, created_at INTEGER,
                                              updated_at INTEGER, total_view_time INTEGER);
            CREATE TABLE moz_places (id INTEGER PRIMARY KEY, origin_id INTEGER);
            CREATE TABLE moz_origins (id INTEGER PRIMARY KEY, prefix TEXT, host TEXT);
            INSERT INTO moz_origins VALUES (1,'https://','one.example:8817'), (2,'file://','bad.example'),
                                           (3,'http://','one.example'), (4,'https://','two.example');
            INSERT INTO moz_places VALUES (1,1), (2,2), (3,3), (4,4);
            INSERT INTO moz_places_metadata VALUES
                (1,1000,40000,1001), (3,40100,42000,1000), (2,0,10000,5000),
                (4,52000,62000,9000), (4,60000,64000,4000), (4,110000,115000,-100),
                (4,80000,81000,9000), (4,80000,81000,NULL), (4,129000,132000,2000);
        """)
        self.assertEqual([(0, "one.example", 2001), (1, "two.example", 4000)], self.totals("firefox"))


if __name__ == "__main__":
    unittest.main()
