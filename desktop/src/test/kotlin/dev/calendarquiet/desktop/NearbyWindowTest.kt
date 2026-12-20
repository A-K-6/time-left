package dev.calendarquiet.desktop

import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.Window
import javax.swing.*

class NearbyWindowTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun refreshingOffscreenExplanationsKeepsTheCurrentControlsInView() {
        lateinit var viewport: JViewport
        SwingUtilities.invokeAndWait {
            val body = JPanel(null).apply { setSize(360, 720) }
            viewport = JViewport().apply {
                setSize(360, 240)
                view = body
                viewPosition = java.awt.Point(0, 100)
            }
            body.add(paragraph("Reconnect in the background at login.").apply { setBounds(0, 530, 320, 48) })
        }
        // Swing posts caret updates to the event queue after setting the text.
        SwingUtilities.invokeAndWait { assertEquals(100, viewport.viewPosition.y) }
    }

    @Test fun settingsExposeOptInWithoutStartingDiscovery() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        lateinit var window: TimerWindow
        fun Container.findButton(text: String): JButton? {
            for (child in components) {
                if (child is JButton && child.text == text && child.isShowing) return child
                if (child is Container) child.findButton(text)?.let { return it }
            }
            return null
        }
        fun awaitButton(text: String): JButton {
            repeat(100) {
                var found: JButton? = null
                SwingUtilities.invokeAndWait {
                    found = Window.getWindows().firstNotNullOfOrNull { it.findButton(text) }
                }
                found?.let { return it }
                Thread.sleep(25)
            }
            error("Missing $text")
        }
        SwingUtilities.invokeAndWait {
            window = TimerWindow(store, store.load())
            window.showWindow()
        }
        try {
            for (text in listOf("Settings", "Nearby devices…")) {
                val button = awaitButton(text)
                SwingUtilities.invokeLater { button.doClick(0) }
            }
            val enable = awaitButton("Turn on local sync")
            val startup = awaitButton("Start at login")
            SwingUtilities.invokeAndWait {
                assertTrue(enable.isEnabled)
                assertFalse(startup.isEnabled)
                assertFalse(folder.root.resolve("nearby.pem").exists())
                assertFalse(folder.root.resolve("nearby.properties").exists())
            }
        } finally {
            SwingUtilities.invokeAndWait { window.dispose() }
        }
    }

    private fun devices(test: (dev.calendarquiet.core.Nearby, LoginStartup, (String) -> JButton) -> Unit) {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val nearby = dev.calendarquiet.core.Nearby(folder.root, "Laptop") { error("Offline") }
        nearby.enable(true, connect = false)
        val parent = JFrame()
        fun button(text: String): JButton {
            fun Container.find(): JButton? = components.firstNotNullOfOrNull {
                if (it is JButton && it.text == text) it else (it as? Container)?.find()
            }
            repeat(120) {
                var match: JButton? = null
                SwingUtilities.invokeAndWait { match = parent.ownedWindows.firstNotNullOfOrNull { it.find() } }
                match?.let { return it }
                Thread.sleep(25)
            }
            error("Missing " + text)
        }
        val launcher = folder.newFolder("bin").resolve("Time Left").apply { createNewFile(); setExecutable(true) }
        val startup = LoginStartup(folder.root.toPath(), folder.root.resolve("autostart/entry.desktop").toPath(),
            launcher.toPath(), apple = false)
        SwingUtilities.invokeLater { showDevices(parent, nearby, startup) }
        try {
            test(nearby, startup, ::button)
        } finally {
            SwingUtilities.invokeAndWait { parent.dispose() }
            nearby.close()
        }
    }

    @Test fun bluetoothHasASeparateSwitchAndDoesNotEnableReportSharing() = devices { nearby, _, button ->
        val enable = button("Turn on Bluetooth sync")
        SwingUtilities.invokeAndWait { enable.doClick(0) }
        val disable = button("Turn off Bluetooth sync")
        assertTrue(nearby.status().bluetoothEnabled)
        assertFalse(nearby.screenTime.sharing)
        SwingUtilities.invokeAndWait { disable.doClick(0) }
        button("Turn on Bluetooth sync")
        assertFalse(nearby.status().bluetoothEnabled)
        assertTrue(nearby.enabled)
    }

    @Test fun loginIsReversibleEvenAfterTurningOffSyncAndNeverChangesRecording() {
        folder.newFile("nearby.properties").writeText("peer.${"A".repeat(43)}=Offline\n")
        devices { nearby, startup, button ->
            fun click(text: String) {
                val control = button(text)
                SwingUtilities.invokeAndWait { control.doClick(0) }
            }
            assertFalse(startup.status().ready)
            click("Start at login")
            button("Turn off startup")
            assertTrue(startup.status().ready)
            assertFalse(nearby.status().bluetoothEnabled)
            assertFalse(nearby.screenTime.monitoring)
            assertFalse(nearby.screenTime.sharing)
            click("Turn off sync")
            button("Turn on local sync")
            click("Turn off startup")
            button("Start at login")
            assertFalse(startup.status().selected)
            assertFalse(nearby.enabled)
            assertEquals(1, nearby.status().devices.size)
        }
    }
}
