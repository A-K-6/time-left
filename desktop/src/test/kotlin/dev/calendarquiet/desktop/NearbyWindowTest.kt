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
            SwingUtilities.invokeAndWait {
                assertTrue(enable.isEnabled)
                assertFalse(folder.root.resolve("nearby.pem").exists())
                assertFalse(folder.root.resolve("nearby.properties").exists())
            }
        } finally {
            SwingUtilities.invokeAndWait { window.dispose() }
        }
    }

    @Test fun bluetoothHasASeparateSwitchAndDoesNotEnableReportSharing() {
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
        SwingUtilities.invokeLater { showDevices(parent, nearby) }
        try {
            val enable = button("Turn on Bluetooth sync")
            SwingUtilities.invokeAndWait { enable.doClick(0) }
            val disable = button("Turn off Bluetooth sync")
            assertTrue(nearby.status().bluetoothEnabled)
            assertFalse(nearby.screenTime.sharing)
            SwingUtilities.invokeAndWait { disable.doClick(0) }
            button("Turn on Bluetooth sync")
            assertFalse(nearby.status().bluetoothEnabled)
            assertTrue(nearby.enabled)
        } finally {
            SwingUtilities.invokeAndWait { parent.dispose() }
            nearby.close()
        }
    }
}
