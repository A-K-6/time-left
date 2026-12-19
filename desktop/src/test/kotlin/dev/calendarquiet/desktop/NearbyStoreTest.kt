package dev.calendarquiet.desktop

import dev.calendarquiet.core.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NearbyStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun restartRetainsProgressIdentityAndLocalSettings() {
        val store = StateStore(folder.root.toPath())
        val now = System.currentTimeMillis()
        val remote = TimerState()
        val active = Replica.record(remote, remote.copy(
            active = Countdown.duration(TimerKind.FOCUS, 1, now - 2*MINUTE, 0, -1, "Confidential"),
            focusMinutes = 41, longBreakMinutes = 23), now - 2*MINUTE)
        val local = DesktopState(sound = false, calendarPath = "/local")
        val merged = Replica.merge(local.timers, active.replica!!, now)
        store.save(local.copy(timers = merged))
        val restored = store.load()
        assertTrue(restored.timers.mirrored)
        assertEquals("Focus", restored.timers.active!!.title)
        assertEquals(23, restored.timers.longBreakMinutes)
        assertEquals(41, restored.timers.focusMinutes)
        assertFalse(restored.sound)
        assertEquals("/local", restored.calendarPath)
        val done = Replica.record(restored.timers, restored.tick(now).timers, now)
        store.save(restored.copy(timers = done))
        val same = Replica.record(active, active.completeDue(now,0,-1),now)
        val again = Replica.merge(store.load().timers, same.replica!!, now)
        assertEquals(1, again.focusFinishedAt.size)
        assertNull(again.active)
    }

    @Test fun restartAfterClockRollbackKeepsReceiptsButRejectsFutureNetworkData() {
        val store = StateStore(folder.root.toPath())
        val future = System.currentTimeMillis() + 6 * MINUTE
        val running = TimerState(active = Countdown.duration(TimerKind.FOCUS, 1, future - MINUTE, 0, -1))
        val done = Replica.record(running, running.completeDue(future, 0, -1), future)
        store.save(DesktopState(timers = done))
        val receipt = done.replica!!
        assertTrue(runCatching { Replica.decode(receipt.encode()) }.isFailure)
        val restored = store.load().timers
        assertEquals(receipt, restored.replica)
        assertEquals(1, Replica.merge(restored, receipt, future).focusFinishedAt.size)
    }

    @Test fun brokenTrustFileCannotPreventLocalUseOrPartiallyEnableSync() {
        val file = folder.root.resolve("nearby.properties")
        val invalid = "enabled=true\npeer.test=other\nname=\\uXXXX"
        file.writeText(invalid)
        val app = Nearby(folder.root, "Laptop") { error("Must stay offline") }
        assertFalse(app.enabled)
        assertTrue(app.status().devices.isEmpty())
        assertTrue(app.status().message.contains("read"))
        assertTrue(runCatching { app.enable(true, connect = false) }.isFailure)
        assertEquals(invalid, file.readText())
        app.close()
    }
}
