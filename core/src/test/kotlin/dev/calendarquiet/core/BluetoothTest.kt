package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BluetoothTest {
    @get:org.junit.Rule val folder = org.junit.rules.TemporaryFolder()

    @Test fun aLargeReportYieldsToTheNextTimerRound() {
        val store = ScreenTime(folder.root)
        store.enableMonitoring(true)
        store.enableSharing(true)
        store.replaceApps(java.time.LocalDate.now(), 60000,
            List(400) { UsageItem("org.test.app." + it, "Example app " + it, 150) })
        val expected = store.outgoing()!!
        assertTrue(expected.size > 16384)
        val input = DataInputStream(ByteArrayInputStream(ByteArray(16)))
        val sent = ByteArrayOutputStream()
        val output = DataOutputStream(sent)
        val exchange = ReportExchange(store, input, output, true, bluetooth = true)
        val actual = ByteArrayOutputStream()
        repeat((expected.size + 8191) / 8192) {
            sent.reset()
            exchange.exchange(true, true) { _, _ -> error("Unexpected report") }
            val part = DataInputStream(ByteArrayInputStream(sent.toByteArray()))
            assertEquals(expected.size - actual.size(), part.readInt())
            assertTrue(part.available() in 1..8192)
            part.copyTo(actual)
            assertEquals(actual.size() < expected.size, exchange.inProgress)
        }
        assertArrayEquals(expected, actual.toByteArray())
    }

    @Test fun sharingOffBetweenRoundsStopsTheNextReportChunk() {
        val store = ScreenTime(folder.root)
        store.enableMonitoring(true)
        store.enableSharing(true)
        store.replaceApps(java.time.LocalDate.now(), 60000,
            List(400) { UsageItem("org.test.app." + it, "Example app " + it, 150) })
        val size = store.outgoing()!!.size
        assertTrue(size > 8192)
        val input = DataInputStream(object : ByteArrayInputStream(ByteArray(8)) {
            override fun read(): Int {
                if (pos == 0) {
                    store.enableSharing(false)
                    store.enableSharing(true) // The old consent cannot resume a partial report.
                }
                return super.read()
            }
        })
        val sent = ByteArrayOutputStream()
        val output = DataOutputStream(sent)
        val exchange = ReportExchange(store, input, output, true, bluetooth = true)
        val result = runCatching {
            repeat(2) { exchange.exchange(true, true) { _, _ -> error("Unexpected report") } }
        }
        assertEquals(4 + 8192, sent.size())
        assertTrue(result.exceptionOrNull() is InterruptedIOException)
    }

    @Test fun clearingScreenTimeDuringAnIncomingReportDiscardsThePartialReport() {
        val store = ScreenTime(folder.root)
        store.enableSharing(true)
        val data = ByteArrayOutputStream()
        DataOutputStream(data).writeInt(12000)
        val input = DataInputStream(object : ByteArrayInputStream(data.toByteArray() + ByteArray(12000)) {
            override fun read(target: ByteArray, offset: Int, size: Int): Int {
                if (pos == 4) store.clear()
                return super.read(target, offset, size)
            }
        })
        val sent = ByteArrayOutputStream()
        val output = DataOutputStream(sent)
        val exchange = ReportExchange(store, input, output, false, bluetooth = true)
        var applied = false
        val result = runCatching { exchange.exchange(true, true) { _, _ -> applied = true } }
        assertFalse(applied)
        assertEquals(0, sent.size())
        assertTrue(result.exceptionOrNull() is InterruptedIOException)
    }

    @Test fun slowChannelsRequireProgressBeforeBufferingALargeTimerSnapshot() {
        val payload = ByteArray(100_000) { (it % 127).toByte() }
        fun input(data: ByteArray) = DataInputStream(ByteArrayInputStream(data))
        val sent = ByteArrayOutputStream()
        val writer = SyncPayloads(input(byteArrayOf()), DataOutputStream(sent), bluetooth = true)
        assertThrows(EOFException::class.java) { writer.send(payload) }
        assertTrue(sent.size() in 1..8192)
        val acks = ByteArrayOutputStream()
        assertArrayEquals(payload, SyncPayloads(input(payload), DataOutputStream(acks), true).receive(payload.size))
        assertTrue(acks.size() > 1)
        sent.reset()
        SyncPayloads(input(acks.toByteArray()), DataOutputStream(sent), true).send(payload)
        assertArrayEquals(payload, sent.toByteArray())
        sent.reset()
        SyncPayloads(input(byteArrayOf()), DataOutputStream(sent), false).send(payload)
        assertArrayEquals(payload, sent.toByteArray())
    }

    @Test fun closingTheSessionReleasesARadioBlockedInBothDirections() {
        val busy = CountDownLatch(2)
        val closed = CountDownLatch(1)
        val listener = object : BluetoothReceiver {
            override fun status(value: BluetoothState) = Unit
            override fun connected(hint: String?, socket: Socket) {
                socket.getOutputStream().write(1)
                try {
                    assertTrue(busy.await(3, TimeUnit.SECONDS))
                } finally { socket.close() }
            }
        }
        fun blocked() {
            busy.countDown()
            closed.await(5, TimeUnit.SECONDS)
        }
        val input = object : InputStream() { override fun read(): Int { blocked(); return -1 } }
        val output = object : OutputStream() { override fun write(b: Int) = blocked() }
        try {
            listener.bridge(null, input, output, Closeable { closed.countDown() })
            assertTrue(closed.await(1, TimeUnit.SECONDS))
        } finally { closed.countDown() }
    }

    @Test fun smallGattReadMatchesOnlyNearbyTimeWindowsAndTrustedPeers() {
        val mac = digest(byteArrayOf(1))
        val tablet = digest(byteArrayOf(2))
        val unknown = digest(byteArrayOf(3))
        val local = BluetoothHints(mac, setOf(tablet), 500)
        val remote = BluetoothHints(tablet, setOf(mac), 500)
        val discovery = BluetoothService.record(189, remote.plan.hint)
        assertEquals(18, discovery.size)
        assertEquals(189, discovery[0].toInt() and 255)
        assertEquals(0, discovery[1].toInt())
        assertEquals(189 to remote.plan.hint, BluetoothService.read(discovery))
        assertEquals(tablet, local.peer(remote.plan.hint))
        assertEquals(mac, remote.peer(local.plan.hint))
        val next = BluetoothHints(tablet, setOf(mac), 501)
        assertNotEquals(next.plan.hint, remote.plan.hint)
        assertEquals(tablet, local.peer(next.plan.hint))
        assertNull(BluetoothHints(mac, setOf(tablet), 503).peer(remote.plan.hint))
        assertNull(local.peer(BluetoothHints(unknown, setOf(mac), 500).plan.hint))
        assertNull(BluetoothHints(mac, emptySet(), 500).peer(remote.plan.hint))
        assertFalse(local.plan.toString().contains(local.plan.hint))
    }

    @Test fun anInvalidGattCharacteristicCannotSelectAChannel() {
        val valid = BluetoothService.record(128, "_123456789abcde-")
        for (invalid in listOf(valid.copyOf(17), valid.copyOf(19), valid.clone().apply { set(0, 127) },
            valid.clone().apply { set(1, 1) }, valid.clone().apply { set(6, 32) },
            valid.clone().apply { set(2, -1) })) assertNull(BluetoothService.read(invalid))
    }
}
