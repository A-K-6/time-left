package dev.calendarquiet.desktop

import dev.calendarquiet.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class DesktopBluetoothTest {
    @Test fun onlyTheOwningHelperCanAttachADuplexChannel() {
        assumeTrue(java.io.File("/usr/bin/python3").canExecute())
        val hint = "abcdefghijklmnop"
        val script = """
            import socket, sys
            assert input() == "SET zyxwvutsrqponmlk abcdefghijklmnop"
            print("STATE READY", flush=True)
            for i in [1,2]:
                print("LINK", i, "abcdefghijklmnop", flush=True)
                line = input()
                while line.startswith("DROP 1"):
                    line = input()
                verb, idx, port, cookie = line.split()
                assert verb == "PIPE" and int(idx) == i
                s = socket.create_connection(("127.0.0.1",int(port)), 4)
                s.sendall((cookie if i == 2 else "X"*36).encode() + b"wire")
                if i == 1:
                    s.close()
                else:
                    assert s.recv(3) == b"ack"
                    print("STATE RECEIVE_ONLY",flush=True)
                    # A blocked radio cannot rely on draining its loopback stream to EOF.
                    line = input()
                    while line == "DROP 1":
                        line = input()
                    assert line == "DROP 2"
                    print("STATE POWERED_OFF",flush=True)
                    sys.stdin.read()
        """.trimIndent()
        val states = LinkedBlockingQueue<BluetoothState>()
        val links = LinkedBlockingQueue<Pair<String?, Socket>>()
        val callbacks = object : BluetoothReceiver {
            override fun status(value: BluetoothState) { states.add(value) }
            override fun connected(hint: String?, socket: Socket) { links.add(hint to socket) }
        }
        val driver = DesktopBluetooth(callbacks) { listOf("/usr/bin/python3", "-I", "-u", "-c", script) }
        try {
            driver.update(BluetoothPlan("zyxwvutsrqponmlk", setOf(hint)))
            assertEquals(BluetoothState.READY, states.poll(5, TimeUnit.SECONDS))
            val (peer, socket) = requireNotNull(links.poll(5, TimeUnit.SECONDS))
            assertEquals(hint, peer)
            socket.use {
                it.soTimeout = 4000
                assertEquals("wire", String(it.getInputStream().readNBytes(4)))
                it.getOutputStream().write("ack".toByteArray())
                assertEquals(BluetoothState.RECEIVE_ONLY, states.poll(5, TimeUnit.SECONDS))
                assertTrue(links.isEmpty())
            }
            assertEquals(BluetoothState.POWERED_OFF, states.poll(3, TimeUnit.SECONDS))
        } finally { driver.close() }
    }
}
