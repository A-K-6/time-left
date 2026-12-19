package dev.calendarquiet.desktop

import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Component
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.swing.*

class CalendarWindowTest {
    @get:Rule val folder = TemporaryFolder()

    private fun <T> edt(f: () -> T): T {
        val result = CompletableFuture<T>()
        SwingUtilities.invokeLater {
            try { result.complete(f()) } catch (e: Throwable) { result.completeExceptionally(e) }
        }
        return result.get(5, TimeUnit.SECONDS)
    }

    private fun await(ready: () -> Boolean) {
        repeat(150) {
            if (edt(ready)) return
            Thread.sleep(25)
        }
        fail("Timed out waiting for the calendar")
    }

    private fun Container.descendants(): Sequence<Component> = sequence {
        for (c in components) {
            yield(c)
            if (c is Container) yieldAll(c.descendants())
        }
    }

    private fun Container.button(text: String) = descendants().filterIsInstance<AbstractButton>()
        .single { it.isShowing && it.text == text }

    @Test fun createEventHideCalendarAndReopenPreservesTimerAndEvent() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val window = edt { TimerWindow(store, store.load()).apply { showWindow() } }
        fun editor() = window.ownedWindows.filterIsInstance<JDialog>().firstOrNull { it.isShowing && it.title == "New event" }
        try {
            edt {
                window.button("Start focus").doClick(0)
                window.button("Open calendar").doClick(0)
                window.button("Day").doClick(0)
                window.button("Week").doClick(0)
                val add = window.button("+ Event")
                SwingUtilities.invokeLater { add.doClick(0) }
            }
            await { editor() != null }
            edt {
                val dialog = requireNotNull(editor())
                val title = dialog.descendants().filterIsInstance<JTextField>().first()
                dialog.button("Save").doClick(0)
                assertTrue(dialog.isShowing)
                title.text = "Review جلسه"
                dialog.button("Save").doClick(0)
            }
            await { editor() == null }
            edt { window.button("On this device").doClick(0) }
            await { window.button("On this device").run { !isSelected && isEnabled } }
            edt { window.descendants().filterIsInstance<JButton>().first { it.text.startsWith("‹  Timer") }.doClick(0) }
            assertNotNull(store.load().timers.active)
            edt { window.button("Reset").doClick(0) }
        } finally { edt { window.dispose() } }
        val model = edt { ScheduleModel(store.directory, null) { true }.apply { start() } }
        try {
            edt {
                assertTrue(model.events.isEmpty())
                model.toggle(model.sources.single()) {}
            }
            await { !model.working }
            val saved = edt { model.events.single() }
            assertEquals("Review جلسه", saved.title)
            edt { model.edit(saved, saved.copy(title = "Updated")) {} }
            await { !model.working }
            edt {
                assertEquals("Updated", model.events.single().title)
                model.edit(model.events.single(), null) {}
            }
            await { !model.working }
            edt { assertTrue(model.events.isEmpty()) }
        } finally { edt { model.close() } }
    }

    @Test fun deviceCalendarsRequireOptInAndDoNotPersistEventDetails() {
        val path = folder.root.toPath()
        val now = System.currentTimeMillis()
        val source = CalendarSource(SYSTEM + "work", "Work", 0, false)
        val event = Appointment(source.id, "Private meeting", now, now + 600000, editable = false)
        val model = edt {
            ScheduleModel(path, null, { _, hidden ->
                DeviceData(listOf(source), if ("work" in hidden) emptyList() else listOf(event))
            }) { true }.apply { start() }
        }
        try {
            edt {
                assertFalse(model.usingDevice)
                assertTrue(model.events.isEmpty())
                model.useDevice(true) {}
            }
            await { !model.working && !model.loading && model.events.size == 1 }
            edt {
                assertEquals(event.title, model.timerEvents.single().title)
                model.edit(event, null) { assertEquals("This event is read-only.", it) }
                model.toggle(source) {}
            }
            await { !model.working && !model.loading && model.events.isEmpty() }
            edt { model.useDevice(false) {} }
            await { !model.working && !model.usingDevice }
            edt { assertEquals(listOf(LOCAL), model.sources.map { it.id }) }
            assertFalse(Files.readString(path.resolve("calendar.json")).contains(event.title))
        } finally { edt { model.close() } }
    }

    @Test fun commandSearchOpensTheMatchedEditorAndCancelKeepsCalendarEmpty() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val store = StateStore(folder.root.toPath())
        val window = edt { TimerWindow(store, store.load()).apply { showWindow() } }
        fun dialog(title: String) = window.ownedWindows.filterIsInstance<JDialog>()
            .firstOrNull { it.isShowing && it.title == title }
        try {
            edt {
                window.button("Open calendar").doClick(0)
                SwingUtilities.invokeLater { window.button("Shortcuts").doClick(0) }
            }
            await { dialog("Calendar commands") != null }
            edt {
                val commands = requireNotNull(dialog("Calendar commands"))
                val input = commands.descendants().filterIsInstance<JTextField>().single()
                input.text = "Create event"
                assertEquals(1, commands.descendants().filterIsInstance<JList<*>>().single().model.size)
                input.postActionEvent()
            }
            await { dialog("New event") != null }
            edt { requireNotNull(dialog("New event")).button("Cancel").doClick(0) }
            assertFalse(Files.exists(store.directory.resolve("calendar.json")))
        } finally { edt { window.dispose() } }
    }

    @Test fun brokenFileCannotReplaceActiveSource() {
        val file = folder.newFile("wrong.ics").toPath()
        Files.writeString(file, "bad file")
        val problem = CompletableFuture<String?>()
        val model = edt { ScheduleModel(folder.root.toPath(), "old.ics") { fail("Unexpected replace"); false } }
        try {
            edt { model.link(file.toString()) { problem.complete(it) } }
            assertTrue(problem.get(5, TimeUnit.SECONDS)?.contains(".ics") == true)
            edt { assertEquals("old.ics", model.sources.last().name) }
        } finally { edt { model.close() } }
    }
}
