package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BluetoothTest {
    @Test fun slowChannelsRequireProgressBeforeBufferingAWholeWeekOfReports() {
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
