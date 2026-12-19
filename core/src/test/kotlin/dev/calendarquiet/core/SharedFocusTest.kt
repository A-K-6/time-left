package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

/** Loopback fixture using the same peer identities and trust checks as Nearby. */
class SharedFocusTest {
    @get:Rule val folder = TemporaryFolder()

    private fun identity(name: String) = Identity(folder.newFolder(name))

    @Test(timeout = 45_000) fun twoPairedClientsShareOneCompletionAndRejectUnpairedControl() {
        val host = identity("host")
        val phone = identity("phone")
        val laptop = identity("laptop")
        val a = phone.context(host.id) { false }
        val b = laptop.context(host.id) { false }
        val loopback = InetAddress.getLoopbackAddress()
        var now = 1_800_000_000_000L
        val session = SharedFocus { now }
        val trusted = setOf(phone.id, laptop.id)
        val socket = host.context(null, trusted::contains).serverSocketFactory
            .createServerSocket(0, 4, loopback) as SSLServerSocket
        socket.use { server ->
            server.needClientAuth = true
            server.soTimeout = 3000
            fun exchange(client: SSLContext, command: FocusCommand = FocusCommand.READ, revision: String = ""): FocusView {
                val handled = CompletableFuture.runAsync {
                    (server.accept() as SSLSocket).use { peer ->
                        peer.soTimeout = 3000
                        peer.startHandshake()
                        val input = DataInputStream(peer.inputStream)
                        val result = session.exchange(FocusCommand.valueOf(input.readUTF()), input.readUTF())
                        DataOutputStream(peer.outputStream).apply {
                            writeUTF(result.revision)
                            writeUTF(result.phase.name)
                            writeLong(result.remaining)
                            flush()
                        }
                    }
                }
                try {
                    return (client.socketFactory.createSocket(loopback, server.localPort) as SSLSocket).use { peer ->
                        peer.soTimeout = 3000
                        peer.startHandshake()
                        DataOutputStream(peer.outputStream).apply {
                            writeUTF(command.name)
                            writeUTF(revision)
                            flush()
                        }
                        DataInputStream(peer.inputStream).run { FocusView(readUTF(), FocusPhase.valueOf(readUTF()), readLong()) }
                    }
                } finally {
                    handled.get(4, TimeUnit.SECONDS)
                }
            }

            val idle = exchange(a)
            val rejected = assertThrows(java.util.concurrent.ExecutionException::class.java) {
                exchange(identity("unpaired").context(host.id) { false }, FocusCommand.START, idle.revision)
            }
            assertTrue(rejected.cause is IOException)
            assertEquals(idle, exchange(b))
            val running = exchange(a, FocusCommand.START, idle.revision)
            assertEquals(FocusPhase.RUNNING, running.phase)
            assertEquals(running, exchange(b, FocusCommand.START, idle.revision))
            now += MINUTE
            val paused = exchange(b, FocusCommand.PAUSE, running.revision)
            assertEquals(FocusPhase.PAUSED, paused.phase)
            assertEquals(24 * MINUTE, paused.remaining)
            now += HOUR
            assertEquals(paused, exchange(a))
            val resumed = exchange(a, FocusCommand.RESUME, paused.revision)
            assertEquals(FocusPhase.RUNNING, resumed.phase)
            assertEquals(resumed, exchange(b, FocusCommand.PAUSE, running.revision))
            now += resumed.remaining
            val done = exchange(b, FocusCommand.PAUSE, resumed.revision)
            assertEquals(FocusPhase.COMPLETED, done.phase)
            assertEquals(done, exchange(a))
            assertEquals(done, exchange(b, FocusCommand.START, idle.revision))
            assertEquals(listOf(now), session.completions)
        }
    }
}
