package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Assume.assumeNoException
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RelayTest {
    private val first = digest(byteArrayOf(1))
    private val second = digest(byteArrayOf(2))

    @Test fun onlyPlainDnsNamesAndStrictIpv4WithAPort() {
        for (value in listOf("127.0.0.1:1", "localhost:9000", "xn--bcher-kva.example:65535")) {
            assertEquals(value, RelayAddress.parse(value).text)
        }
        assertEquals("relay.example:443", RelayAddress.parse(" Relay.Example:443 ").text)
        for (value in listOf("", "relay", ":80", "host:", "host:0", "host:65536", "host:+1",
            "host:۴۴۳", "host:80:90", "https://relay:443", "user@relay:443", "relay:80/path",
            "relay?x:80", "[::1]:80", "host name:80", "a\nb:80", "bücher.example:80", "-a:80",
            "a-:80", "a..b:80", ".a:80", "a.:80", "_relay:80", "127.1:80", "256.0.0.1:80",
            "0127.0.0.1:80", "2130706433:80", "a".repeat(64) + ":80", "abc.".repeat(63) + "ab:80")) {
            assertThrows(value, IllegalArgumentException::class.java) { RelayAddress.parse(value) }
        }
    }

    @Test(timeout = 10000) fun opaqueRequestNeedsPositiveReplyAndCanBeCancelledByClosingSocket() {
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { listener ->
            listener.soTimeout = 2000
            val relay = RelayAddress.parse("127.0.0.1:${listener.localPort}")
            val worker = Executors.newSingleThreadExecutor()
            try {
                val ids = listOf(first, second).sorted()
                val key = digest(ids.joinToString("\n").toByteArray())
                for (side in ids.indices) {
                    Socket().use { socket ->
                        val result = worker.submit {
                            assertThrows(IOException::class.java) { relay.meet(socket, ids[side], ids[1 - side]) }
                        }
                        listener.accept().use { remote ->
                            remote.soTimeout = 2000
                            val request = ByteArray(48)
                            DataInputStream(remote.getInputStream()).readFully(request)
                            assertEquals("TLR1$side$key", String(request, Charsets.US_ASCII))
                            if (side == 0) remote.getOutputStream().write(2) else socket.close()
                            result.get(2, TimeUnit.SECONDS)
                        }
                    }
                }
            } finally { worker.shutdownNow() }
        }
    }

    @Test(timeout = 15000) fun pythonRelayLeavesBothSocketsReadyForBinaryDataAndRetry() {
        val server = try {
            ProcessBuilder("python3", "-B", "../relay/server.py", "--port", "0")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        } catch (missing: IOException) {
            assumeNoException("Python 3 is required for the relay interop test", missing)
            return
        }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val port = worker.submit<Int> {
                server.inputStream.bufferedReader().readLine().toInt()
            }.get(4, TimeUnit.SECONDS)
            val relay = RelayAddress.parse("127.0.0.1:$port")
            repeat(2) {
                Socket().use { left -> Socket().use { right ->
                    left.soTimeout = 3000
                    right.soTimeout = 3000
                    val result = worker.submit {
                        relay.meet(left, first, second)
                        left.getOutputStream().write(byteArrayOf(22, 3, 0, -1))
                        assertEquals(255, left.getInputStream().read())
                    }
                    relay.meet(right, second, first)
                    assertEquals(3000, right.soTimeout)
                    val received = ByteArray(4)
                    DataInputStream(right.getInputStream()).readFully(received)
                    assertArrayEquals(byteArrayOf(22, 3, 0, -1), received)
                    right.getOutputStream().write(255)
                    result.get(5, TimeUnit.SECONDS)
                } }
            }
        } finally {
            worker.shutdownNow()
            server.destroyForcibly().waitFor()
        }
    }
}
