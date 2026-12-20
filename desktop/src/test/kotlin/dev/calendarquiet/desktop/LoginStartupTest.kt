package dev.calendarquiet.desktop

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory

class LoginStartupTest {
    @get:Rule val folder = TemporaryFolder()

    private val profile get() = folder.root.toPath()
    private val entry get() = profile.resolve("config/autostart/dev.calendarquiet.desktop.desktop")
    private val marker get() = profile.resolve("start-at-login")
    private fun executable(name: String): Path {
        val file = profile.resolve(name)
        Files.createDirectories(file.parent)
        Files.createFile(file)
        check(file.toFile().setExecutable(true))
        return file
    }

    @Test fun onlyAnExplicitChoiceAndItsUnchangedRegistrationAllowLogin() {
        val launcher = executable("برنامه 1/bin/Time Left")
        val login = LoginStartup(profile, entry, launcher, apple = false)
        assertFalse(login.status().ready)
        assertFalse(Files.exists(entry.parent))
        login.setEnabled(true)
        assertTrue(login.status().ready)
        assertTrue(Files.readAllLines(entry).contains("Exec=\"$launcher\" --background"))
        assertEquals(launcher.toString(), Files.readString(marker))
        val registration = Files.readString(entry)
        Files.delete(marker)
        assertFalse(login.status().ready)
        login.setEnabled(true)
        login.setEnabled(false)
        assertFalse(Files.exists(marker))
        assertFalse(Files.exists(entry))
        assertFalse(login.status().ready)
        login.setEnabled(true)
        assertEquals(registration, Files.readString(entry))
    }

    @Test fun movedInstallNeedsExplicitRepairAndNeverOverwritesDisabledOrForeignEntries() {
        val old = executable("previous/bin/Time Left")
        LoginStartup(profile, entry, old, false).setEnabled(true)
        val registration = Files.readString(entry)
        Files.delete(old)
        val current = LoginStartup(profile, entry, executable("new/bin/Time Left"), false)
        assertFalse(current.status().ready)
        assertTrue(current.status().canEnable)
        assertEquals(registration, Files.readString(entry))
        current.setEnabled(true)
        assertTrue(current.status().ready)
        val ours = Files.readString(entry)
        for (text in listOf(ours + "Hidden=true\n", ours + "X-GNOME-Autostart-enabled=false\n",
            ours + "OnlyShowIn=KDE;\n", ours + "Exec=other\n", "foreign", "x".repeat(65536))) {
            Files.writeString(entry, text)
            assertFalse(current.status().ready)
            assertFalse(current.status().canEnable)
            assertThrows(Exception::class.java) { current.setEnabled(true) }
            current.setEnabled(false)
            assertFalse(Files.exists(marker))
            assertEquals(text, Files.readString(entry))
        }
    }

    @Test fun reEnablingInTheDesktopKeepsTheLocalChoiceAndDoesNotRewriteTheEntry() {
        val login = LoginStartup(profile, entry, executable("bin/Time Left"), false)
        login.setEnabled(true)
        val original = Files.readString(entry)
        for ((off, on) in listOf("Hidden=true" to "Hidden=false",
            "X-GNOME-Autostart-enabled=false" to "X-GNOME-Autostart-enabled=true")) {
            Files.writeString(entry, original + off + "\n")
            assertFalse(login.status().ready)
            assertTrue(login.status().selected)
            assertEquals("Allow Time Left in your desktop’s startup settings.", login.status().message)
            Files.writeString(entry, original + on + "\n")
            assertTrue(login.status().ready)
            assertEquals(original + on + "\n", Files.readString(entry))
            Files.writeString(entry, original + on + "\n" + off + "\n")
            assertFalse(login.status().ready)
        }
        Files.writeString(entry, original + "Hidden=false\n")
        login.setEnabled(false)
        assertFalse(Files.exists(entry))
        assertFalse(login.status().ready)
    }

    @Test fun unsafeLauncherAndSymlinkCannotBecomeLoginEntries() {
        for (unsafe in listOf("bad\nExec=run", "name%f", "name=bad")) {
            val login = LoginStartup(profile, entry, executable("$unsafe/bin/Time Left"), false)
            assertFalse(login.status().canEnable)
            assertThrows(Exception::class.java) { login.setEnabled(true) }
            assertFalse(Files.exists(marker))
            assertFalse(Files.exists(entry))
        }
        val login = LoginStartup(profile, entry, executable("bin/Time Left"), false)
        login.setEnabled(true)
        val victim = Files.move(entry, profile.resolve("other"))
        Files.createSymbolicLink(entry, victim)
        assertFalse(login.status().ready)
        login.setEnabled(false)
        assertTrue(Files.isSymbolicLink(entry))
        assertTrue(Files.exists(victim))
        assertFalse(Files.exists(marker))
    }

    @Test fun desktopExecEscapesReservedCharactersBeforeStringEncoding() {
        val launcher = executable("a\"b\\c\$d`e/bin/Time Left")
        LoginStartup(profile, entry, launcher, false).setEnabled(true)
        val exec = Files.readAllLines(entry).single { it.startsWith("Exec=") }
        assertEquals("""Exec="$profile/a\\"b\\\\c\\${'$'}d\\`e/bin/Time Left" --background""", exec)
    }

    @Test fun restrictedDirectoryAndMalformedLocalChoiceNeverGrantStartup() {
        val launcher = executable("bin/Time Left")
        val login = LoginStartup(profile, entry, launcher, false)
        Files.createDirectories(entry.parent.parent)
        Files.createFile(entry.parent)
        assertThrows(Exception::class.java) { login.setEnabled(true) }
        assertFalse(Files.exists(marker))
        Files.delete(entry.parent)
        login.setEnabled(true)
        val registration = Files.readString(entry)
        Files.write(marker, byteArrayOf(0xFF.toByte()))
        assertFalse(login.status().ready)
        assertFalse(login.status().canEnable)
        login.setEnabled(false)
        assertFalse(Files.exists(marker))
        assertEquals(registration, Files.readString(entry))
    }

    @Test fun macUsesOneShotArgumentArrayAndRespectsSystemApproval() {
        val launcher = executable("A & B <1>/Time Left.app/Contents/MacOS/TimeLeft")
        val plist = profile.resolve("Library/LaunchAgents/dev.calendarquiet.desktop.plist")
        var allowed = true
        val login = LoginStartup(profile, plist, launcher, true) { allowed }
        login.setEnabled(true)
        assertTrue(login.status().ready)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(plist.toFile())
        val strings = document.getElementsByTagName("string")
        val values = (0 until strings.length).map { strings.item(it).textContent }
        assertTrue(values.contains(launcher.toString()))
        assertEquals("--background", values[values.indexOf(launcher.toString()) + 1])
        assertFalse(Files.readString(plist).contains("KeepAlive"))
        allowed = false
        assertFalse(login.status().ready)
        assertFalse(login.status().canEnable)
        login.setEnabled(false)
        assertFalse(Files.exists(plist))
        assertFalse(Files.exists(marker))
    }
}
