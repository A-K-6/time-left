package dev.calendarquiet.desktop

import dev.calendarquiet.core.ScreenTime
import dev.calendarquiet.core.UsageItem
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class BrowserHistoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val today = LocalDate.now()

    private fun fixture(path: Path, day: LocalDate, firefox: Boolean = false) {
        Files.createDirectories(path.parent)
        val script = """
            import sqlite3, sys
            db = sqlite3.connect(sys.argv[1])
            start = int(sys.argv[2])
            if sys.argv[3] == 'firefox':
                db.executescript('''
                    CREATE TABLE moz_origins (id INTEGER PRIMARY KEY, prefix TEXT, host TEXT);
                    CREATE TABLE moz_places (id INTEGER PRIMARY KEY, origin_id INTEGER);
                    CREATE TABLE moz_places_metadata (place_id INTEGER, created_at INTEGER,
                                                       updated_at INTEGER, total_view_time INTEGER);
                    INSERT INTO moz_origins VALUES (1,'https://','one.example:8817');
                    INSERT INTO moz_places VALUES (1,1);
                ''')
                db.execute("INSERT INTO moz_places_metadata VALUES(1,?,?,8123)",(start,start+30000))
            else:
                db.executescript('''
                    CREATE TABLE visits (id INTEGER PRIMARY KEY, url INTEGER, visit_time INTEGER,
                                         visit_duration INTEGER, originator_cache_guid TEXT);
                    CREATE TABLE urls (id INTEGER PRIMARY KEY, url TEXT);
                    CREATE TABLE context_annotations (visit_id INTEGER PRIMARY KEY, total_foreground_duration INTEGER);
                    CREATE TABLE visit_source (id INTEGER PRIMARY KEY, source INTEGER);
                ''')
                for i, url in enumerate(['https://one.example/private?query=value','http://127.0.0.1/',
                                         'https://bad-.example/','http://intranet/']):
                    db.execute('INSERT INTO urls VALUES(?,?)',(i,url))
                    db.execute("INSERT INTO visits VALUES(?,?,?,30000000,'')",(i,i,start*1000+11644473600000000))
                    db.execute('INSERT INTO context_annotations VALUES(?,6103000)',(i,))
            db.commit()
            db.close()
        """.trimIndent()
        val p = ProcessBuilder("/usr/bin/python3", "-I", "-c", script, path.toString(),
            (day.midnight() + 1_000).toString(), if (firefox) "firefox" else "chrome").inheritIO().start()
        assertTrue(p.waitFor(5, TimeUnit.SECONDS))
        assertEquals(0, p.exitValue())
    }

    @Test fun onlyKnownProfileDirectoriesAreOfferedAndOnlyTheChosenOneIsRead() {
        val home = folder.newFolder("test home#?").toPath()
        val config = home.resolve("config")
        val history = BrowserHistory(home, config, apple = false)
        val chrome = config.resolve("google-chrome/Default/History")
        val firefox = config.resolve("mozilla/firefox/abc.default-release/places.sqlite")
        val day = today.minusDays(1)
        fixture(chrome, day)
        fixture(firefox, day, firefox = true)
        val wal = Files.createFile(firefox.resolveSibling("places.sqlite-wal"))
        Files.createDirectories(config.resolve("google-chrome/Guest Profile"))
        Files.copy(chrome, config.resolve("google-chrome/Guest Profile/History"))
        Files.createSymbolicLink(config.resolve("google-chrome/Profile 2"), chrome.parent)
        val profiles = history.profiles()
        assertEquals(2, profiles.size)
        val chosen = profiles.single { it.file == chrome }
        assertEquals("Chrome", chosen.browser)
        val other = home.resolve("other")
        fixture(other.resolve("google-chrome/Default/History"), day)
        assertNull(BrowserHistory(home, other, apple = false).find(chosen.key))
        assertEquals(chrome, history.find(chosen.key)?.file)
        val expected = mapOf(day to listOf(UsageItem("one.example", "one.example", 6103)))
        assertEquals(expected, history.read(chosen))
        val fox = profiles.single { it.file == firefox }
        assertEquals(8123L, history.read(fox).getValue(day).single().ms)
        assertFalse(Files.exists(firefox.resolveSibling("places.sqlite-shm")))
        assertEquals(0, Files.size(wal))
        Files.write(wal, byteArrayOf(1))
        assertEquals(HistoryIssue.BUSY, assertThrows(HistoryFailure::class.java) { history.read(fox) }.issue)
        assertEquals(expected, history.read(chosen))
        Files.delete(chrome)
        Files.createSymbolicLink(chrome, firefox)
        assertThrows(HistoryFailure::class.java) { history.read(chosen) }
        Files.move(chrome.parent, chrome.parent.resolveSibling("retired"))
        fixture(chrome, day)
        assertNull(history.find(chosen.key))
    }

    @Test fun macProfilesAndMissingBrowserNeverSubstituteAnotherProfile() {
        val home = folder.newFolder().toPath()
        val mac = BrowserHistory(home, home.resolve(".config"), apple = true)
        val file = home.resolve("Library/Application Support/Google/Chrome/Profile 1/History")
        Files.createDirectories(file.parent)
        Files.createFile(file)
        assertEquals(file, mac.profiles().single().file)
        assertNull(mac.find("chrome:Default"))
        assertNull(mac.find("chrome:../Profile 1"))
    }

    @Test fun anOptedInBrowserRefreshesOnItsOwnAndBusyReadersKeepTheLastSnapshot() {
        val home = folder.newFolder().toPath()
        val config = home.resolve("config")
        val history = BrowserHistory(home, config, apple = false)
        val file = config.resolve("google-chrome/Default/History")
        val log = ScreenTime(home.toFile())
        val date = today.minusDays(1)
        fixture(file, date)
        ForegroundRecorder(log, history) { null }.use { recorder ->
            assertNull(log.browserCheckedAt)
            recorder.edit { chooseBrowser(history.profiles().single().key) }.get(3, TimeUnit.SECONDS)
            recorder.refreshBrowser().get(6, TimeUnit.SECONDS)
            assertEquals(6103L, log.localDay(date).sites.single().ms)
            assertNotNull(log.browserCheckedAt)
            Files.write(file.resolveSibling("History-journal"), byteArrayOf(1))
            recorder.refreshBrowser().get(6, TimeUnit.SECONDS)
            assertTrue(recorder.browserStatus.contains("Quit Chrome"))
            assertEquals(6103L, log.localDay(date).sites.single().ms)
            recorder.edit { chooseBrowser(null) }.get(3, TimeUnit.SECONDS)
            assertNull(log.browserCheckedAt)
            assertTrue(log.localDay(date).sites.isEmpty())
        }
    }
}
