package dev.calendarquiet.desktop

import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.ScreenTime
import dev.calendarquiet.core.UsageItem
import dev.calendarquiet.core.formatUsage
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Component
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.Robot
import java.awt.event.KeyEvent
import java.awt.event.WindowEvent
import java.io.DataOutputStream
import java.nio.file.AccessDeniedException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.*

class DayReviewTest {
    @get:Rule val folder = TemporaryFolder()
    private val today = LocalDate.now()

    private fun <T> edt(f: () -> T): T {
        val task = FutureTask { runCatching(f) }
        SwingUtilities.invokeLater(task)
        return task.get(5, TimeUnit.SECONDS).getOrThrow()
    }

    private fun await(message: String, timeoutMs: Long = 4_000, ready: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        do {
            if (edt(ready)) return
            Thread.sleep(25)
        } while (System.nanoTime() < deadline)
        fail(message)
    }

    private fun Container.descendants(): Sequence<Component> = sequence {
        for (c in components) {
            yield(c)
            if (c is Container) yieldAll(c.descendants())
        }
    }

    private inline fun <reified T : Component> Container.showing() =
        descendants().filterIsInstance<T>().filter { it.isShowing }

    private fun JDialog.date() = showing<JComboBox<*>>().single { it.accessibleContext.accessibleName == "Review date" }
    private fun JDialog.device() = showing<JComboBox<*>>().single { it.accessibleContext.accessibleName == "Device" }
    private fun JDialog.table() = showing<JTable>().singleOrNull()
    private fun JDialog.metric(title: String) = showing<JLabel>().single { it.text == title }
        .parent.components.filterIsInstance<JLabel>().single { it.text != title }.text

    private fun review(
        seed: ScreenTime.() -> Unit = {},
        history: SystemHistory? = null,
        completions: () -> List<Long> = { emptyList() },
        check: (JDialog, ForegroundRecorder) -> Unit,
    ) {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val reads = AtomicInteger()
        ForegroundRecorder(ScreenTime(folder.root)) { null }.use { recorder ->
            recorder.edit(seed).get(3, TimeUnit.SECONDS)
            val owner = edt { installAppearance(false); JFrame().apply { isVisible = true } }
            fun dialog() = owner.ownedWindows.filterIsInstance<JDialog>().singleOrNull { it.isShowing }
            try {
                SwingUtilities.invokeLater {
                    showHistory(owner, history ?: SystemHistory(read = { reads.incrementAndGet(); emptyList() }),
                        recorder, completions)
                }
                await("Day review did not open") { dialog()?.isFocused == true }
                val review = edt { requireNotNull(dialog()).apply { size = minimumSize; validate() } }
                // Drain the initial open and activation requests before changing any samples.
                recorder.reports(today).get(3, TimeUnit.SECONDS)
                edt { review.validate() }
                check(review, recorder)
                assertEquals("System history requires a separate opt-in", 0, reads.get())
            } finally {
                edt { owner.dispose() }
            }
        }
    }

    @Test fun anEmptyDayDoesNotInventZeroButAnExplicitZeroIsShown() = review({
        enableMonitoring(true)
        replaceApps(today.minusDays(1), 0L, emptyList())
        enableMonitoring(false)
    }) { review, recorder ->
        assertEquals(0L, recorder.reports(today.minusDays(1)).get(3, TimeUnit.SECONDS).single().screenMs)
        await("Missing app setup action") { review.showing<JButton>().any { it.text == "Set up app recording" } }
        edt {
            assertNull(review.table())
            assertEquals("—", review.metric("Screen time"))
            review.date().selectedIndex = 1
        }
        await("Yesterday's recorded zero was hidden") { review.metric("Screen time") == "0 s" }
        edt {
            assertEquals("—", review.metric("Distracting sites"))
            assertNull(review.table())
        }
    }

    @Test fun equallyNamedAppsAreDistinctOnScreenAndByKeyboardUntilTheListChanges() {
        val log = ScreenTime(folder.root)
        val first = UsageItem("work.editor", "Editor", 9_000)
        val second = UsageItem("home.editor", "Editor", 9_000)
        val day = log.localDay(today).copy(apps = listOf(first, second))
        edt {
            val table = UsageTable(day, false, { _, _ -> false }) { _, _, _ -> }
            day.apps.forEachIndexed { index, item ->
                assertTrue(table.getValueAt(index, 0).toString().contains(item.id))
                val checkbox = table.prepareRenderer(table.getCellRenderer(index, 2), index, 2)
                assertTrue(checkbox.accessibleContext.accessibleName.contains(item.id))
            }
            table.refresh(day.copy(apps = listOf(second)))
            assertEquals("Editor", table.getValueAt(0, 0))
        }
    }

    @Test fun thePartThatDistinguishesTwoAppIdsFitsEvenAtMinimumWidth() = review({
        enableMonitoring(true)
        replaceApps(today, 30_000, listOf(
            UsageItem("org.example.work.editor.desktop", "Text Editor", 18_000),
            UsageItem("org.example.home.editor.desktop", "Text Editor", 12_000)))
        enableMonitoring(false)
    }) { review, _ ->
        await("Missing editors") { review.table()?.rowCount == 2 }
        edt {
            val table = requireNotNull(review.table())
            for ((row, kind) in listOf("work", "home").withIndex()) {
                val label = table.prepareRenderer(table.getCellRenderer(row, 0), row, 0) as JLabel
                assertTrue(kind in label.text)
                assertTrue("The identifier is clipped", label.preferredSize.width <= table.getCellRect(row, 0, false).width)
                assertTrue("org.example.$kind.editor.desktop" in label.accessibleContext.accessibleName)
            }
        }
    }

    @Test fun overlappingMarkedAppsAndLongDurationsFitAtMinimumWidth() = review({
        val elapsed = 12 * 60 * MINUTE + 59 * MINUTE + 59_000
        val rows = listOf(UsageItem("editor", "Editor", elapsed), UsageItem("browser", "Browser", elapsed))
        enableMonitoring(true)
        replaceApps(today, elapsed, rows)
        rows.forEach { mark(it.id, false, true) }
    }) { review, _ ->
        edt {
            assertEquals("12 h 59 min 59 s", review.metric("Screen time"))
            assertEquals("25 h 59 min 58 s", review.metric("Distracting apps"))
            assertEquals("—", review.metric("Distracting sites"))
            val totals = review.showing<JLabel>().filter { it.text.endsWith(" s") }.toList()
            assertEquals(2, totals.size)
            for (total in totals) {
                assertTrue("Clipped total ${total.text}", total.preferredSize.width <= total.visibleRect.width)
            }
            val table = requireNotNull(review.table())
            val duration = table.prepareRenderer(table.getCellRenderer(0, 1), 0, 1)
            assertTrue("Clipped row duration", duration.preferredSize.width <= table.getCellRect(0, 1, false).width)
            val mark = table.prepareRenderer(table.getCellRenderer(0, 2), 0, 2)
            assertTrue(table.getValueAt(0, 0).toString() in mark.accessibleContext.accessibleName)
        }
    }

    @Test fun theFirstSampleReplacesTheEmptyReportWhileItStaysOpen() = review({
        enableMonitoring(true)
    }) { review, recorder ->
        edt {
            assertNull(review.table())
            assertEquals("—", review.metric("Screen time"))
        }
        recorder.edit { addApp(today, "example.editor", "Editor", 5_000) }.get(3, TimeUnit.SECONDS)
        assertEquals(5_000L, recorder.reports(today).get(3, TimeUnit.SECONDS).single().apps.single().ms)
        await("Editor was recorded but the open report still shows no app after 5 s", 5_000) {
            review.table()?.getValueAt(0, 0) == "Editor"
        }
        edt {
            assertEquals(formatUsage(5_000), review.metric("Screen time"))
            assertEquals(formatUsage(0), review.metric("Distracting apps"))
            assertEquals("—", review.metric("Distracting sites"))
        }
    }

    // Use the real encoded day from an isolated sender, with a synthetic local peer envelope.
    private fun ScreenTime.peerWithReport(date: LocalDate) {
        enableSharing(true)
        val sender = folder.newFolder()
        ScreenTime(sender) { date }.use {
            it.enableMonitoring(true)
            it.addApp(date, "example.remote", "Remote app", 75_000)
        }
        val bytes = sender.resolve("screen-time/day.$date").readBytes()
        val peer = folder.root.resolve("screen-time/peer." + "A".repeat(43))
        DataOutputStream(peer.outputStream()).use {
            it.writeUTF("Tablet")
            it.writeByte(1)
            it.writeInt(bytes.size)
            it.write(bytes)
        }
    }

    @Test fun peerKeepsItsOwnDatesAndWithdrawalRequiresAnExplicitDeviceChoice() {
        val ahead = today.plusDays(2)
        val dateText = ahead.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
        review({
            enableMonitoring(true)
            addApp(today, "example.local", "Local app", MINUTE)
            peerWithReport(ahead)
        }, completions = { listOf(today.midnight() + MINUTE) }) { review, recorder ->
            val tabs = edt { review.showing<JTabbedPane>().single() }
            fun focusVisible() = review.showing<JLabel>().any { it.text == "1 focus session completed" }
            edt {
                assertTrue(focusVisible())
                review.device().selectedIndex = 1
            }
            await("Missing date did not keep Tablet selected") {
                review.device().selectedIndex == 1 && review.table() == null && !tabs.isEnabledAt(2)
            }
            edt {
                assertFalse(focusVisible())
                assertEquals("—", review.metric("Screen time"))
                val date = review.date()
                val index = (0 until date.itemCount).firstOrNull { dateText in date.getItemAt(it).toString() }
                assertNotNull("Sender date is unreachable", index)
                date.selectedIndex = index!!
            }
            await("Sender's future report was not loaded") { review.table()?.getValueAt(0, 0) == "Remote app" }
            edt {
                assertFalse(focusVisible())
                assertFalse(tabs.isEnabledAt(2))
                assertEquals("1 min 15 s", review.metric("Screen time"))
                review.date().selectedIndex = 1
            }
            await("Missing date lost the peer or its latest available date") {
                review.device().selectedIndex == 1 && review.table() == null &&
                    review.showing<JButton>().any { it.text.startsWith("View latest") }
            }
            edt {
                assertFalse(focusVisible())
                review.showing<JButton>().single { it.text.startsWith("View latest") }.doClick(0)
            }
            await("Latest did not return to the sender's date") { review.table()?.getValueAt(0, 0) == "Remote app" }
            recorder.edit { enableSharing(false) }.get(3, TimeUnit.SECONDS)
            await("Withdrawn report remained visible or silently switched devices", 5_000) {
                review.table() == null && review.showing<JComboBox<*>>().any {
                    it.accessibleContext.accessibleName == "Device" && it.isEnabled && it.selectedIndex == -1
                }
            }
            edt {
                assertFalse(focusVisible())
                assertFalse(tabs.isEnabledAt(2))
                assertEquals("—", review.metric("Screen time"))
                review.device().selectedIndex = 0
            }
            await("Returning to this device mixed its date with the sender's") {
                review.table()?.getValueAt(0, 0) == "Local app" && focusVisible() && tabs.isEnabledAt(2)
            }
        }
    }

    @Test fun theLiveTodayReportFollowsTheCivilDateWithoutReopening() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Honolulu"))
            review({
                enableMonitoring(true)
                addApp(LocalDate.now(), "yesterday", "Yesterday", 5_000)
            }) { review, recorder ->
                await("Initial report") { review.metric("Screen time") == "5 s" }
                TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
                recorder.edit { addApp(LocalDate.now(), "today", "Today", 7_000) }.get(3, TimeUnit.SECONDS)
                await("Today stayed on the previous date", 5_000) { review.metric("Screen time") == "7 s" }
                edt { assertEquals(0, review.date().selectedIndex) }
            }
        } finally { TimeZone.setDefault(original) }
    }

    @Test fun liveUpdatesKeepThePickerOpenAndLeaveFocusHistoryAlone() {
        val calls = AtomicInteger()
        review({
            enableMonitoring(true)
            addApp(today, "example.local", "Local app", 5_000)
            peerWithReport(today)
        }, completions = { calls.incrementAndGet(); emptyList() }) { review, recorder ->
            val device = edt { review.device().apply { isPopupVisible = true } }
            val table = edt { requireNotNull(review.table()) }
            val count = calls.get()
            recorder.edit { addApp(today, "example.local", "Local app", 5_000) }.get(3, TimeUnit.SECONDS)
            await("Report did not refresh with the device popup open", 5_000) {
                review.table()?.getValueAt(0, 1) == "10 s"
            }
            edt {
                assertSame(table, review.table())
                assertTrue(device.isPopupVisible)
                device.isPopupVisible = false
                assertEquals(count, calls.get())
            }
        }
    }

    @Test fun sitesOfferLocalBrowserTimeWithoutConnectingAnExtension() = review { review, recorder ->
        edt { review.showing<JTabbedPane>().single().selectedIndex = 1 }
        await("Sites needs a direct way to use this computer's browser") {
            review.showing<JButton>().any { it.text == "Choose browser…" }
        }
        val settings = review.settings()
        edt {
            assertTrue(settings.showing<JButton>().any { it.text == "Choose browser…" })
            assertFalse(settings.showing<JButton>().any { it.text == "Show private code" })
            assertFalse(recorder.log.sitesEnabled || recorder.log.sharing || recorder.log.monitoring)
            settings.dispose()
        }
    }

    @Test fun refreshingAppsLeavesTheSiteSetupButtonFocused() = review({
        enableMonitoring(true)
        addApp(today, "example.editor", "Editor", 5_000)
    }) { review, recorder ->
        val setup = edt {
            review.showing<JTabbedPane>().single().selectedIndex = 1
            review.showing<JButton>().single { it.text == "Choose browser…" }.apply { requestFocusInWindow() }
        }
        await("Site setup did not receive focus") { setup.isFocusOwner }
        recorder.edit { addApp(today, "example.editor", "Editor", 5_000) }.get(3, TimeUnit.SECONDS)
        await("The app total did not update on the Sites tab", 5_000) { review.metric("Screen time") == "10 s" }
        edt { assertTrue("Updating another tab lost keyboard focus", setup.isFocusOwner) }
    }

    @Test fun systemHistoryDistinguishesZeroNoRecordsAndAnUnavailableSource() {
        val reads = AtomicInteger()
        review(history = SystemHistory(macVersion = null, read = { day ->
            reads.incrementAndGet()
            when (day) {
                today -> listOf(UsageItem("session", "Activity", 0L))
                today.minusDays(1) -> emptyList()
                else -> error("synthetic read failure")
            }
        })) { review, _ ->
            edt {
                review.showing<JTabbedPane>().single().selectedIndex = 2
                assertEquals(0, reads.get())
                review.showing<JButton>().single { it.text == "Read screen time" }
                    .doClick(0)
            }
            fun has(text: String) = review.showing<JLabel>().any { text in it.text }
            await("Measured zero was hidden") { has("Activity") && has("0 s") }
            edt { review.date().selectedIndex = 1 }
            await("Missing records were treated as a failed read") { has("No records") && !has("Activity") }
            edt { review.date().selectedIndex = 2 }
            await("Read failure was treated as no records") { has("Couldn’t read") && !has("No records") }
            assertEquals(3, reads.get())
        }
    }

    @Test fun macSetupIsVisibleBeforeReadingAndOpeningSettingsNeverOptsIn() {
        val reads = AtomicInteger()
        val opens = AtomicInteger()
        val source = SystemHistory(27, {
            reads.incrementAndGet()
            throw AccessDeniedException("never-display-this-private-path")
        }, {
            check(!SwingUtilities.isEventDispatchThread())
            opens.incrementAndGet()
        })
        review({
            enableMonitoring(true)
            addApp(today, "example.editor", "Editor", 5_000)
            enableMonitoring(false)
        }, history = source) { review, recorder ->
            val tabs = edt { review.showing<JTabbedPane>().single().apply { selectedIndex = 2 } }
            fun instructions() = review.showing<JTextArea>().joinToString(" ") { it.text }
            val open = edt {
                review.validate()
                assertTrue("The tab didn't explain which totals belong to Time Left",
                    "totals above exclude" in instructions().lowercase())
                assertTrue("Apple setup sounded mandatory for saved app usage",
                    "Apps" in instructions() && "optional" in instructions())
                assertTrue("Settings, activation and the return to Time Left need separate steps",
                    review.showing<JTextArea>().any { it.text == "Open System Settings → Screen Time." } &&
                        review.showing<JTextArea>().any { "this Mac" in it.text && "Read app usage" in it.text })
                assertTrue("No steps for macOS 27", "Manage Screen Time" in instructions())
                assertTrue("Activation is unclear", "Turn On App & Website Activity" in instructions())
                for (line in review.showing<JTextArea>().filter { "App & Website" in it.text }) {
                    val end = line.modelToView2D(line.document.length)
                    assertTrue("Setup ends outside the paragraph", end != null && end.maxY <= line.height)
                }
                review.showing<JButton>().single { it.text == "Open Screen Time" }.apply {
                    assertTrue(width >= preferredSize.width)
                    assertEquals(width, visibleRect.width)
                    assertEquals(height, visibleRect.height)
                    doClick(0)
                }
            }
            await("Settings did not open") { opens.get() == 1 && open.isEnabled }
            edt {
                val activated = WindowEvent(review, WindowEvent.WINDOW_ACTIVATED)
                review.windowListeners.forEach { it.windowActivated(activated) }
                assertEquals(0, reads.get())
                review.showing<JButton>().single { it.text == "Read app usage" }.doClick(0)
            }
            await("Missing explanation of blocked access") {
                review.showing<JLabel>().any { "access" in it.text.lowercase() }
            }
            edt {
                assertTrue("Manage Screen Time" in instructions())
                review.validate()
                for (line in review.showing<JTextArea>().filter { "Screen Time" in it.text || "App & Website" in it.text }) {
                    assertTrue("Setup line lost its last words", line.height >= line.preferredSize.height)
                    assertEquals("Activation steps are clipped", line.height, line.visibleRect.height)
                }
                assertFalse("private-path" in instructions())
                assertTrue(open.isShowing)
                assertFalse(recorder.log.monitoring)
                assertEquals("5 s", review.metric("Screen time"))
                tabs.selectedIndex = 0
                assertEquals("Editor", review.table()?.getValueAt(0, 0))
            }
        }
    }

    @Test fun blockedSystemHistoryExplainsTheFailureAndOffersRecovery() {
        val reads = AtomicInteger()
        review(history = SystemHistory(macVersion = null, read = {
            if (reads.incrementAndGet() == 1) throw AccessDeniedException("never-display-this-private-path")
            listOf(UsageItem("session", "Activity", 15_000L))
        })) { review, _ ->
            val read = edt {
                review.showing<JTabbedPane>().single().selectedIndex = 2
                review.showing<JButton>().single { it.text.startsWith("Read ") }.apply { doClick(0) }
            }
            await("Read did not finish") { read.isEnabled }
            edt {
                val labels = review.showing<JLabel>().map { it.text }.toList()
                assertTrue("Access denial lost in $labels", labels.any { "access" in it.lowercase() })
                assertFalse(labels.any { "private-path" in it })
                assertEquals("Retry", read.text)
                read.doClick(0)
            }
            await("Recovered read did not display the new data") {
                read.isEnabled && review.showing<JLabel>().any { it.text == "15 s" }
            }
            edt { assertFalse(review.showing<JLabel>().any { "access" in it.text.lowercase() }) }
        }
    }

    @Test fun leavingSystemHistoryRejectsAnOldReadEvenWhenReturningToTheSameDay() {
        val reads = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        review(history = SystemHistory(macVersion = null, read = {
            if (reads.incrementAndGet() == 1) {
                started.countDown()
                try { release.await(8, TimeUnit.SECONDS) } catch (_: InterruptedException) { /* late provider */ }
                listOf(UsageItem("session", "Stale", 30_000L))
            } else listOf(UsageItem("session", "Fresh", 7_000L))
        })) { review, _ ->
            val tabs = edt {
                val tabs = review.showing<JTabbedPane>().single()
                tabs.selectedIndex = 2
                review.showing<JButton>().single { it.text.startsWith("Read ") }.doClick(0)
                tabs
            }
            try {
                assertTrue(started.await(2, TimeUnit.SECONDS))
                edt {
                    tabs.selectedIndex = 0
                    tabs.selectedIndex = 2
                }
                release.countDown()
                await("No activity was displayed") {
                    review.showing<JLabel>().any { it.text == "Fresh" || it.text == "Stale" }
                }
                edt {
                    assertTrue("A read from a hidden tab won", review.showing<JLabel>().any { it.text == "Fresh" })
                    assertFalse(review.showing<JLabel>().any { it.text == "Stale" })
                    assertEquals("—", review.metric("Screen time"))
                }
            } finally { release.countDown() }
        }
    }

    @Test fun macReturningFromSettingsRechecksEvenIfTheFirstRequestIsStillRunning() {
        val reads = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        review(history = SystemHistory(27, {
            if (reads.incrementAndGet() == 1) {
                started.countDown()
                try { release.await(6, TimeUnit.SECONDS) } catch (_: InterruptedException) { /* late refusal */ }
                throw AccessDeniedException("private")
            }
            listOf(UsageItem("org.example.Editor", "Editor", 2_000))
        })) { review, _ ->
            try {
                edt {
                    review.showing<JTabbedPane>().single().selectedIndex = 2
                    review.showing<JButton>().single { it.text == "Read app usage" }.doClick(0)
                }
                assertTrue(started.await(2, TimeUnit.SECONDS))
                edt {
                    val activated = WindowEvent(review, WindowEvent.WINDOW_ACTIVATED)
                    review.windowListeners.forEach { it.windowActivated(activated) }
                }
                release.countDown()
                await("Lost the new access check on return") { review.table()?.getValueAt(0, 1) == "2 s" }
                assertEquals(2, reads.get())
            } finally { release.countDown() }
        }
    }

    @Test fun macEmptyAndBusyExplainAutomaticChecksAndAnAccessErrorStopsThem() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val reads = AtomicInteger()
        val source = SystemHistory(27, {
            when (reads.incrementAndGet()) {
                1 -> emptyList()
                2 -> throw HistoryFailure(HistoryIssue.BUSY)
                else -> throw HistoryFailure(HistoryIssue.ACCESS)
            }
        })
        val (review, preview) = edt {
            installAppearance(false)
            val preview = SystemHistoryView(source, { today }, null)
            JDialog().apply { contentPane = preview.view; setSize(540, 340); isVisible = true } to preview
        }
        try {
            val read = edt {
                preview.refresh(periodic = true)
                review.showing<JButton>().single { it.text == "Read app usage" }
            }
            for (attempt in 1..3) {
                edt {
                    if (attempt == 1) read.doClick(0) else preview.refresh(periodic = true)
                    assertFalse("Expected a new request on attempt $attempt", read.isEnabled)
                }
                await("Request did not return") { read.isEnabled }
                edt {
                    assertEquals(attempt, reads.get())
                    assertEquals("Refresh information for request $attempt", attempt < 3,
                        "every minute" in read.accessibleContext.accessibleDescription)
                    val text = review.showing<JTextArea>().map { it.text } + review.showing<JLabel>().map { it.text }
                    assertEquals(attempt < 3, text.any { "every minute" in it })
                }
            }
            edt {
                preview.refresh(periodic = true)
                assertTrue("Access denial should stop background retries", read.isEnabled)
                assertEquals(3, reads.get())
                read.doClick(0)
            }
            await("Manual retry after access denial failed") { read.isEnabled && reads.get() == 4 }
        } finally { edt { preview.clear(); review.dispose() } }
    }

    @Test fun macSystemRowsAreReadOnlyAndRefreshKeepsTheSelectedApp() {
        val first = UsageItem("org.example.one", "Notes", 7_000)
        val second = UsageItem("org.example.two", "Notes", 500)
        val reads = AtomicInteger()
        val source = SystemHistory(27, {
            if (reads.incrementAndGet() == 1) listOf(first, second)
            else listOf(second.copy(ms = 9_000), first)
        })
        review({
            enableMonitoring(true)
            addApp(today, "local", "Test", 4_000)
            enableMonitoring(false)
        }, history = source) { review, recorder ->
            val before = recorder.reports(today).get(3, TimeUnit.SECONDS).single()
            val read = edt {
                review.showing<JTabbedPane>().single().selectedIndex = 2
                review.showing<JButton>().single { it.text == "Read app usage" }.apply { doClick(0) }
            }
            await("No preview") { read.isEnabled }
            val table = edt {
                val table = requireNotNull(review.table()) { "App comparison is unavailable to keyboard users" }
                val notice = review.showing<JComponent>().singleOrNull {
                    when (it) {
                        is JLabel -> "every minute" in it.text
                        is JTextArea -> "every minute" in it.text
                        else -> false
                    }
                }
                assertTrue("Automatic refresh notice is invisible", notice != null &&
                    notice.visibleRect.height >= notice.getFontMetrics(notice.font).height)
                assertEquals(2, table.columnCount)
                assertEquals(2, table.rowCount)
                assertTrue(table.getValueAt(0, 0).toString().contains(first.id))
                assertTrue(table.getValueAt(1, 0).toString().contains(second.id))
                assertEquals("<1 s", table.getValueAt(1, 1))
                assertFalse(table.isCellEditable(0, 0))
                assertFalse(table.isCellEditable(0, 1))
                table.setRowSelectionInterval(0, 0)
                read.doClick(0)
                table
            }
            await("Durations did not refresh") { read.isEnabled && table.getValueAt(0, 1) == "9 s" }
            edt {
                assertSame(table, review.table())
                assertEquals(1, table.selectedRow)
                assertEquals("4 s", review.metric("Screen time"))
                review.showing<JTabbedPane>().single().selectedIndex = 0
                assertFalse(review.descendants().any { it === table })
            }
            assertEquals(before, recorder.reports(today).get(3, TimeUnit.SECONDS).single())
        }
    }

    private fun keyboard(): Robot {
        assumeFalse(GraphicsEnvironment.isHeadless())
        assumeTrue(System.getenv("TIME_LEFT_GESTURE_TESTS") == "1")
        return Robot().apply { autoDelay = 35 }
    }

    private fun Robot.press(key: Int) {
        keyPress(key)
        keyRelease(key)
        waitForIdle()
    }

    private fun JDialog.settings(): JDialog {
        val open = edt { showing<JButton>().single { it.text == "Recording & privacy" } }
        SwingUtilities.invokeLater { open.doClick(0) }
        fun dialog() = ownedWindows.filterIsInstance<JDialog>().singleOrNull { it.isShowing }
        await("Recording settings did not open") { dialog()?.isFocused == true }
        return edt { requireNotNull(dialog()).apply { size = minimumSize; validate() } }
    }

    @Test fun aPendingOptOutCannotBeDismissedWithoutShowingItsFailure() = review({
        enableSharing(true)
    }) { review, recorder ->
        val settings = review.settings()
        val controls = folder.root.resolve("screen-time/controls.properties")
        assertTrue(controls.delete() && controls.mkdir())
        controls.resolve("occupied").writeText("fixture")
        val gate = CountDownLatch(1)
        recorder.edit { gate.await(5, TimeUnit.SECONDS) }
        try {
            edt {
                settings.showing<JCheckBox>().single { it.text.startsWith("Share daily") }.doClick(0)
                settings.dispatchEvent(WindowEvent(settings, WindowEvent.WINDOW_CLOSING))
                assertTrue("Privacy dialog closed while saving", settings.isShowing)
                settings.rootPane.getActionForKeyStroke(KeyStroke.getKeyStroke("ESCAPE")).actionPerformed(null)
                assertTrue("Escape dismissed an unconfirmed save", settings.isShowing)
            }
        } finally { gate.countDown() }
        await("Save failure was hidden") {
            settings.showing<JLabel>().any { it.text.startsWith("Couldn’t save") }
        }
        edt {
            assertTrue(recorder.log.sharing)
            assertTrue(settings.showing<JCheckBox>().single { it.text.startsWith("Share daily") }.isSelected)
            settings.dispatchEvent(WindowEvent(settings, WindowEvent.WINDOW_CLOSING))
            assertFalse(settings.isShowing)
        }
    }

    @Test fun aPanelOrSystemQuitCannotHideAnUnconfirmedPrivacyChange() {
        assumeFalse(GraphicsEnvironment.isHeadless())
        val model = DesktopModel(StateStore(folder.root.toPath()))
        val recorder = model.foreground
        recorder.log.enableSharing(true)
        val window = edt { installAppearance(false); TimerWindow(model).apply { showWindow() } }
        val gate = CountDownLatch(1)
        try {
            SwingUtilities.invokeLater { showHistory(window, recorder = recorder) { emptyList() } }
            fun dialog() = window.ownedWindows.filterIsInstance<JDialog>().singleOrNull { it.isShowing }
            await("Day review did not open") { dialog()?.isFocused == true }
            val review = edt { requireNotNull(dialog()) }
            val settings = review.settings()
            val controls = folder.root.resolve("screen-time/controls.properties")
            assertTrue(controls.delete() && controls.mkdir())
            controls.resolve("occupied").writeText("fixture")
            recorder.edit { gate.await(5, TimeUnit.SECONDS) }
            edt {
                settings.showing<JCheckBox>().single { it.text.startsWith("Share daily") }.doClick(0)
                SwingUtilities.invokeLater {
                    window.ownedWindows.filterIsInstance<JDialog>().filter { it !== review }.forEach { it.dispose() }
                }
                assertFalse("Quit discarded the result of a pending privacy change", window.quit())
                assertTrue(settings.isShowing)
            }
            gate.countDown()
            await("Privacy failure was hidden by quit") {
                settings.showing<JLabel>().any { it.text.startsWith("Couldn’t save") }
            }
            edt {
                assertTrue(recorder.log.sharing)
                settings.dispose()
                review.dispose()
                assertTrue(window.quit())
            }
        } finally {
            gate.countDown()
            edt { window.dispose() }
        }
    }

    @Test fun brokenControlsOfferDeletionWithoutAllowingAccidentalWrites() {
        val file = folder.newFolder("screen-time").resolve("controls.properties")
        file.writeText("bad=\\uXXXX")
        review { review, recorder ->
            assertFalse(recorder.log.settingsAvailable)
            val settings = review.settings()
            val delete = edt {
                assertTrue(settings.showing<JCheckBox>().none { it.isEnabled })
                val delete = settings.showing<JButton>().single { it.text.startsWith("Delete screen time") }
                assertTrue(delete.isEnabled)
                assertEquals(delete.size, delete.visibleRect.size)
                assertTrue(file.exists())
                delete
            }
            fun choose(text: String) {
                SwingUtilities.invokeLater { delete.doClick(0) }
                fun prompt() = settings.ownedWindows.filterIsInstance<JDialog>().singleOrNull { it.isShowing }
                await("Delete needs confirmation") { prompt() != null }
                edt { requireNotNull(prompt()).showing<JButton>().single { it.text == text }.doClick(0) }
            }
            choose("Cancel")
            assertTrue(file.exists())
            choose("Delete")
            await("Confirmed reset did not restore the recording controls") {
                !settings.isShowing && recorder.log.settingsAvailable &&
                    review.showing<JButton>().any { it.text == "Set up app recording" }
            }
            assertFalse(file.exists())
        }
    }

    @Test fun aDamagedDayIsNotPresentedAsAnEmptyDay() {
        folder.newFolder("screen-time").resolve("day.$today").writeText("broken")
        review { review, recorder ->
            assertTrue(recorder.reports(today).get(3, TimeUnit.SECONDS).single().unreadable)
            edt {
                assertTrue(review.showing<JLabel>().any { it.text.startsWith("Couldn’t read") })
                assertEquals("—", review.metric("Screen time"))
                assertFalse(review.showing<JButton>().any { it.text == "Set up app recording" })
            }
        }
    }

    @Test fun siteRetryKeepsTheCodeAndSiteSamplesRefreshWithoutAppRecording() = review({
        enableSites(true)
        close() // Leave a valid private code with no listener.
    }) { review, recorder ->
        val token = recorder.log.siteToken
        val settings = review.settings()
        edt {
            settings.showing<JButton>().single { it.text == "Retry site listener" }.doClick(0)
        }
        await("Retry did not start the listener") {
            recorder.log.sitesListening && settings.showing<JButton>().any { it.text == "Copy code" && it.isEnabled }
        }
        assertTrue("Retry revoked the existing browser code", token.isNotBlank() && token == recorder.log.siteToken)
        edt { settings.showing<JButton>().single { it.text == "Done" }.doClick(0) }
        await("Review did not regain focus") { review.isFocused }
        edt { review.showing<JTabbedPane>().single().selectedIndex = 1 }
        recorder.reports(today).get(3, TimeUnit.SECONDS)
        recorder.edit { addSite(today, "example.org", 5_000) }.get(3, TimeUnit.SECONDS)
        await("Site sample was never shown", 5_000) { review.table()?.getValueAt(0, 0) == "example.org" }
        recorder.edit { clear() }.get(3, TimeUnit.SECONDS)
        await("Cleared site sample remained visible", 5_000) {
            review.table() == null && review.metric("Distracting sites") == "—"
        }
    }

    @Test fun spaceMarksTheSameAppAfterItMovesFromLastToFirst() {
        val robot = keyboard()
        review({
            enableMonitoring(true)
            // Same display name, different app identities.
            for (i in 1..12) addApp(today, "example.editor.$i", "Editor", i * MINUTE)
        }) { review, recorder ->
            edt {
                val table = requireNotNull(review.table())
                table.changeSelection(11, 2, false, false)
                table.requestFocusInWindow()
            }
            await("Could not focus the last app") { review.table()?.isFocusOwner == true }
            recorder.edit { addApp(today, "example.editor.1", "Editor", 12 * MINUTE) }.get(3, TimeUnit.SECONDS)
            edt {
                val event = WindowEvent(review, WindowEvent.WINDOW_ACTIVATED)
                review.windowListeners.forEach { it.windowActivated(event) }
            }
            await("The selected app never moved to first place") {
                review.table()?.getValueAt(0, 1) == formatUsage(13 * MINUTE)
            }
            await("The table lost keyboard focus") { review.table()?.isFocusOwner == true }
            val cell = edt { requireNotNull(review.table()).run { selectedRow to selectedColumn } }
            robot.press(KeyEvent.VK_SPACE)
            fun markedApps() = (1..12).filter { recorder.log.isMarked("example.editor.$it", false) }
            await("Space did not mark an app") { markedApps().isNotEmpty() }
            assertEquals("Space at $cell after reordering must mark the original app", listOf(1), markedApps())
            assertEquals(0 to 2, cell)
            edt {
                val table = requireNotNull(review.table())
                val checkbox = table.getCellRect(0, 2, false)
                assertTrue("The selected checkbox scrolled out of view", table.visibleRect.contains(checkbox))
                assertEquals("Pressing Space scrolled the date out of view", review.date().size, review.date().visibleRect.size)
            }
        }
    }

    @Test fun keyboardCanReachPrivacyActionsAndReturnToTheReviewAtMinimumSize() {
        val robot = keyboard()
        review { review, _ ->
            val setup = edt { review.showing<JButton>().single { it.text == "Set up app recording" } }
            edt { setup.requestFocusInWindow() }
            await("App setup did not receive focus") { setup.isFocusOwner }
            robot.press(KeyEvent.VK_SPACE)
            fun settings() = review.ownedWindows.filterIsInstance<JDialog>().singleOrNull { it.isShowing }
            await("Recording settings did not open") { settings()?.isFocused == true }
            val dialog = edt { requireNotNull(settings()).apply { size = minimumSize; validate() } }
            val share = edt { dialog.showing<JCheckBox>().single { it.text.startsWith("Share daily") } }
            edt { share.requestFocusInWindow() }
            await("Sharing control did not receive focus") { share.isFocusOwner }
            robot.press(KeyEvent.VK_TAB)
            val delete = edt { dialog.showing<JButton>().single { it.text.startsWith("Delete screen time") } }
            await("Tab did not reach Delete") { delete.isFocusOwner }
            edt {
                assertEquals("Focused delete action is clipped", delete.size, delete.visibleRect.size)
                assertFalse(share.isSelected)
            }
            robot.press(KeyEvent.VK_ESCAPE)
            await("Escape did not restore review date focus") { settings() == null && review.date().isFocusOwner }
        }
    }
}
