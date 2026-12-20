package dev.calendarquiet.desktop

import dev.calendarquiet.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.*
import javax.swing.SwingUtilities

class DesktopSessionTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = System.currentTimeMillis()

    @Test fun progressOlderThanTheReceiptWindowSurvivesRestart() {
        val day = java.time.LocalDate.now().minusMonths(2)
        val progress = FocusProgress(day, mapOf(day to 6), 7)
        val store = StateStore(folder.root.toPath())
        val state = DesktopState(TimerState(progress = progress))
        store.save(state)
        assertEquals(state, store.load())
    }

    @Test fun onlySuccessfulLocalReplicaChangesWakePeersAndTheyCanReadTheCommittedFile() {
        val disk = StateStore(folder.root.toPath())
        val wakes = mutableListOf<Int>()
        DesktopSession(DesktopState(), { next ->
            if (next.timers.focusMinutes == 48) throw IOException("Disk full")
            disk.save(next)
        }, { before, next -> Replica.record(before, next) },
            changed = { wakes += disk.load().timers.focusMinutes }) { _, _, _ -> }.use { session ->
            session.change { s, _ -> s.copy(timers = s.timers.copy(focusMinutes = 44)) }.get()
            session.change { s, _ -> s.copy(sound = !s.sound) }.get()
            session.change(incoming = true) { s, _ ->
                s.copy(timers = Replica.record(s.timers, s.timers.copy(focusMinutes = 45)))
            }.get()
            assertThrows(ExecutionException::class.java) {
                session.change { s, _ -> s.copy(timers = s.timers.copy(focusMinutes = 48)) }.get()
            }
        }
        assertEquals(listOf(44), wakes)
    }

    @Test fun queuedMergeWaitsForDiskButDoesNotBlockSwingOrAcknowledgeARejectedSave() {
        val store = StateStore(folder.root.toPath())
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val published = CopyOnWriteArrayList<DesktopState>()
        val heartbeat = CountDownLatch(1)
        val initial = DesktopState()
        DesktopSession(initial, { next ->
            check(!SwingUtilities.isEventDispatchThread())
            writing.countDown()
            check(release.await(3, TimeUnit.SECONDS))
            if (next.timers.focusMinutes == 48) throw IOException("Disk full")
            store.save(next)
        }, { _, next -> next }) { _, next, _ -> published += next }.use { session ->
            val start = session.change { s, time -> s.start(TimerKind.FOCUS, time) }
            assertTrue(writing.await(2, TimeUnit.SECONDS))
            val remote = session.change(incoming = true) { s, _ ->
                check(s.timers.active != null)
                s.copy(timers = s.timers.copy(focusMinutes = 48))
            }
            SwingUtilities.invokeLater { heartbeat.countDown() }
            assertTrue(heartbeat.await(1, TimeUnit.SECONDS))
            assertFalse(start.isDone)
            assertFalse(remote.isDone)
            assertTrue(published.isEmpty())
            release.countDown()
            val active = start.get(2, TimeUnit.SECONDS)
            assertTrue(assertThrows(ExecutionException::class.java) { remote.get(2, TimeUnit.SECONDS) }.cause is IOException)
            assertEquals(active, store.load())
            assertEquals(active, session.change { s, _ -> s }.get(2, TimeUnit.SECONDS))
            assertEquals(listOf(active), published)
        }
    }

    @Test fun overdueFocusIsDurableBeforeAMergeAndNotCreditedTwice() {
        val start = DesktopState().start(TimerKind.FOCUS, now - 2*MINUTE, 1)
        val state = start.copy(timers = Replica.record(TimerState(), start.timers, now - 2*MINUTE))
        val disk = StateStore(folder.root.toPath())
        val finishes = mutableListOf<Boolean>()
        DesktopSession(state, disk::save, { a, b -> Replica.record(a, b) }) { _, _, due -> finishes.add(due) }.use { session ->
            val peer = Replica.record(state.timers, state.timers.completeDue(now, 0, -1), now)
            val result = session.change(incoming = true) { s, _ ->
                assertEquals(1, disk.load().timers.focusFinishedAt.size)
                s.copy(timers = Replica.merge(s.timers, peer.replica!!))
            }.get(2, TimeUnit.SECONDS)
            assertEquals(1, result.timers.focusFinishedAt.size)
            assertEquals(1, finishes.count { it })
            assertNull(result.timers.active)
        }
    }

    @Test fun interruptedReplaceAndInvalidReceiptLeaveThePreviousFileUntouched() {
        val file = folder.root.toPath().resolve("timer.properties")
        Files.writeString(file, "focus=41\nreplica=bad\n")
        val before = Files.readString(file)
        assertThrows(IOException::class.java) {
            writePrivate(file) { it.write(1); throw IOException("interrupted") }
        }
        assertEquals(before, Files.readString(file))
        assertThrows(IOException::class.java) { StateStore(file.parent).load() }
        assertEquals(before, Files.readString(file))
        assertEquals(listOf(file.toFile()), folder.root.listFiles()!!.toList())
    }

    @Test fun damagedCompletionFlagCannotRestartAndDoubleCreditAPastFocus() {
        val store = StateStore(folder.root.toPath())
        val file = store.directory.resolve("timer.properties")
        val done = DesktopState().start(TimerKind.FOCUS, now - 2 * MINUTE, 1).tick(now)
        store.save(done)
        val original = Files.readString(file)
        for ((key, value) in listOf("completed" to "tru", "longBreak" to "missing",
                "every" to "0", "cycle" to "999", "focus" to "190")) {
            val damaged = original.replace(Regex("(?m)^$key=.*$"), "$key=$value")
            assertNotEquals(original, damaged)
            Files.writeString(file, damaged)
            assertThrows(key, IOException::class.java) { store.load() }
            assertEquals(damaged, Files.readString(file))
        }
        for (key in listOf("completed", "kind")) {
            Files.writeString(file, original.replace(Regex("(?m)^$key=.*$"), ""))
            assertThrows(key, IOException::class.java) { store.load() }
        }
        Files.writeString(file, original)
        assertEquals(1, store.load().tick(now).timers.focusFinishedAt.size)
    }

    @Test fun processExitInsideSnapshotWriteLeavesADurableTimerAndReceiptForTheNextLaunch() {
        val directory = folder.root.toPath()
        val disk = StateStore(directory)
        val begin = DesktopState().start(TimerKind.FOCUS, now - 2*MINUTE, 1)
        val finished = Replica.record(begin.timers, begin.tick(now).timers)
        val active = DesktopState(finished).start(TimerKind.BREAK, now, 7)
        val persisted = active.copy(timers = Replica.record(finished, active.timers))
        disk.save(persisted)
        val classpath = listOf(InterruptedWrite::class.java, StateStore::class.java, Unit::class.java, TimerState::class.java)
            .map { java.io.File(it.protectionDomain.codeSource.location.toURI()) }.distinct()
            .joinToString(java.io.File.pathSeparator)
        val process = ProcessBuilder(java.io.File(System.getProperty("java.home"), "bin/java").path, "-cp", classpath,
            InterruptedWrite::class.java.name, directory.toString()).redirectErrorStream(true).start()
        try {
            assertTrue(process.waitFor(10, TimeUnit.SECONDS))
            assertEquals(process.inputStream.bufferedReader().readText(), 29, process.exitValue())
        } finally { process.destroyForcibly() }
        val restored = StateStore(directory).load()
        assertEquals(persisted, restored)
        assertEquals(1, restored.timers.completedToday(now - MINUTE))
        assertEquals(restored.timers, Replica.merge(restored.timers, finished.replica!!))
        disk.save(restored.togglePause(now + 1))
        assertNotNull(disk.load().pausedMillis)
    }

    @Test fun importedDailyGoalAndLongBreakCycleSurviveACompleteRestart() {
        val store = StateStore(folder.root.toPath())
        val base = TimerState(progress = FocusProgress.importHistory(emptyList(), now, java.time.ZoneId.systemDefault()).copy(dailyGoal = 6),
            longBreakEvery = 2, focusesInCycle = 1)
        val end = DesktopState(base).start(TimerKind.FOCUS, now, 1).tick(now + MINUTE)
        store.save(end)
        val loaded = store.load()
        assertEquals(6, loaded.timers.progress?.dailyGoal)
        assertEquals(TimerKind.LONG_BREAK, loaded.timers.nextSessionKind)
        assertEquals(1, loaded.timers.focusFinishedAt.size)
        assertEquals(0, loaded.start(TimerKind.LONG_BREAK, now + MINUTE).tick(now + 20*MINUTE).timers.focusesInCycle)
    }
}

// Forked only. Exit after a partial flush, without cleanup handlers or an atomic rename.
object InterruptedWrite {
    @JvmStatic fun main(args: Array<String>) {
        writePrivate(java.nio.file.Path.of(args.single()).resolve("timer.properties")) {
            it.write("focus=99\nhistory=partial".toByteArray())
            it.flush()
            Runtime.getRuntime().halt(29)
        }
    }
}
