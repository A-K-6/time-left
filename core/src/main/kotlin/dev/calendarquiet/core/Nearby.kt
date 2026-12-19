package dev.calendarquiet.core

import java.io.*
import java.net.*
import java.util.*
import java.util.concurrent.*
import javax.net.ssl.*

data class Device(val id: String, val name: String, val lastSync: Long = 0, val online: Boolean = false)
data class NearbyStatus(val enabled: Boolean, val name: String, val message: String,
                        val devices: List<Device>, val request: Device?, val code: String?, val id: String?, val joining: Boolean)

// Both platform adapters run edits on the same serialized path as their timer controls.
class Nearby(private val directory: File, defaultName: String,
             private val transact: ((TimerState) -> TimerState) -> TimerState) : AutoCloseable {
    private val file = directory.resolve("nearby.properties")
    // Never use partially loaded approvals, or overwrite a file we could not read.
    private val loaded = runCatching {
        Properties().apply { if (!java.nio.file.Files.notExists(file.toPath())) file.inputStream().use { load(it) } }
    }
    private val prefs = loaded.getOrDefault(Properties())
    private val identity by lazy { Identity(directory) }
    @Volatile private var name = prefs.getProperty("name", defaultName.take(32))
    private val peers = prefs.stringPropertyNames().filter { it.startsWith("peer.") }.associate {
        val id = it.drop(5)
        id to Device(id, prefs.getProperty(it), prefs.getProperty("last.$id")?.toLongOrNull() ?: 0)
    }.toMutableMap()
    @Volatile var enabled = prefs.getProperty("enabled").toBoolean()
        private set
    @Volatile private var network: Network? = null
    private var offer: String? = null
    private var expires = 0L
    private var request: Device? = null
    private var joining: String? = null
    private val connected = mutableSetOf<String>()
    private var message = "Off"

    private fun save() {
        if (loaded.isFailure) throw IOException("Could not read nearby device settings", loaded.exceptionOrNull())
        val data = Properties()
        data.setProperty("enabled", enabled.toString())
        data.setProperty("name", name)
        peers.values.forEach {
            data.setProperty("peer." + it.id, it.name)
            data.setProperty("last." + it.id, it.lastSync.toString())
        }
        file.atomicPrivateWrite { data.store(it, null) }
    }

    fun record(before: TimerState, next: TimerState): TimerState =
        if (enabled || before.replica != null) Replica.record(before, next, sharing = enabled) else next

    @Synchronized fun status(): NearbyStatus {
        expire()
        return NearbyStatus(enabled, name, when {
            loaded.isFailure -> "Could not read nearby device settings. Sync is off. Check storage and restart."
            !enabled -> "Off"
            joining != null -> "Waiting for approval on the other device"
            else -> message
        }, peers.values.map { it.copy(online = it.id in connected) }, request, offer, network?.id, joining != null)
    }

    @Synchronized fun rename(value: String) {
        name = clean(value)
        save()
    }

    @Synchronized fun enable(value: Boolean, connect: Boolean = true) {
        val old = enabled
        enabled = value
        try { save() } catch (e: IOException) { enabled = old; throw e }
        if (!value) close() else if (connect) start()
    }

    @Synchronized fun start() {
        if (!enabled || network != null) return
        message = "Looking for nearby devices…"
        val instance = Network()
        network = instance
        instance.begin()
    }

    @Synchronized override fun close() {
        val active = network
        network = null
        cancel()
        connected.clear()
        active?.close()
        message = "Stopped"
        if (active != null) save()
    }

    @Synchronized fun invite() {
        val current = checkNotNull(network)
        cancel()
        offer = "TL1:" + current.id + ":" + UUID.randomUUID()
        expires = System.nanoTime() + TimeUnit.MINUTES.toNanos(2)
    }

    @Synchronized fun join(code: String) {
        val parts = code.trim().split(':')
        require(parts.size == 3 && parts[0] == "TL1" && parts[1].length == 43 &&
            parts[1] != checkNotNull(network).id && parts[1] !in peers &&
            UUID.fromString(parts[2]).toString() == parts[2])
        cancel()
        joining = code.trim()
        expires = System.nanoTime() + TimeUnit.MINUTES.toNanos(2)
    }

    @Synchronized fun cancel() {
        request = null
        offer = null
        joining = null
    }

    private fun expire() {
        if (System.nanoTime() - expires >= 0) cancel()
    }

    @Synchronized fun approve(id: String) {
        expire()
        val pending = checkNotNull(request)
        require(pending.id == id && offer != null)
        trust(pending)
        cancel()
    }

    private fun trust(device: Device) {
        require(peers.size < 16)
        peers[device.id] = device
        try { save() } catch (e: IOException) { peers.remove(device.id); throw e }
    }

    @Synchronized fun revoke(id: String) {
        cancel()
        peers.remove(id)
        connected.remove(id)
        network?.drop(id)
        save()
    }

    private fun clean(value: String) = value.trim().also {
        require(it.length in 1..32 && it.none { c -> c.isISOControl() || c == '<' || c == '>' ||
            Character.getType(c) == Character.FORMAT.toInt() })
    }

    private inner class Network : AutoCloseable {
        val id = identity.id
        private val pool = ThreadPoolExecutor(0, 40, 10, TimeUnit.SECONDS, SynchronousQueue(),
            ThreadFactory { work -> Thread(work, "Time Left nearby").apply { isDaemon = true } })
        private val dialing = ConcurrentHashMap.newKeySet<String>()
        private val links = ConcurrentHashMap<SSLSocket, String>()
        private val server = identity.context(null) { client ->
            synchronized(this@Nearby) {
                expire()
                network === this && (client in peers || offer != null)
            }
        }.serverSocketFactory.createServerSocket(0, 12) as SSLServerSocket
        private val discovery = try {
            Discovery(id, server.localPort, ::found)
        } catch (e: Exception) { server.close(); throw e }

        private fun dispatch(task: () -> Unit): Boolean = try {
            pool.execute { try { task() } catch (_: Exception) { /* A later announcement retries. */ } }
            true
        } catch (_: RejectedExecutionException) { false }

        fun begin() {
            server.needClientAuth = true
            dispatch {
                while (network === this) {
                    val socket = server.accept() as SSLSocket
                    if (!discovery.local(socket.inetAddress) || !dispatch { socket.use { talk(it, null) } }) socket.close()
                }
            }
            dispatch {
                while (network === this) {
                    try { discovery.listen() } catch (_: IOException) { Thread.sleep(1000) }
                }
            }
            dispatch {
                while (network === this) {
                    val available = runCatching { discovery.announce() }.getOrDefault(false)
                    synchronized(this@Nearby) {
                        if (network === this) message = if (available) "Listening on the local network"
                            else "Waiting for a private network"
                    }
                    Thread.sleep(2000)
                }
            }
        }

        private fun found(peer: String, address: InetSocketAddress) {
            synchronized(this@Nearby) {
                expire()
                if (network !== this || peer in connected ||
                    (peer !in peers && joining?.split(':')?.get(1) != peer) || !dialing.add(peer)) return
            }
            if (!dispatch {
                try {
                    val context = identity.context(peer) { false }
                    (context.socketFactory.createSocket() as SSLSocket).use {
                        it.connect(address, 2500)
                        talk(it, peer)
                    }
                } finally { dialing.remove(peer) }
            }) dialing.remove(peer)
        }

        private fun trusted(peer: String) = network === this && enabled && peer in peers

        private fun talk(socket: SSLSocket, target: String?) {
            socket.soTimeout = 7000
            socket.tcpNoDelay = true
            socket.startHandshake()
            val peer = digest(socket.session.peerCertificates.first().encoded)
            require(target == null || target == peer)
            val input = DataInputStream(BufferedInputStream(socket.inputStream))
            val output = DataOutputStream(BufferedOutputStream(socket.outputStream))
            val outgoing = target != null
            val invite = synchronized(this@Nearby) {
                expire()
                check(network === this)
                joining?.takeIf { outgoing && it.split(':')[1] == peer }
            }
            if (outgoing) {
                output.writeUTF(invite ?: "")
                output.writeUTF(name)
                output.flush()
                if (!input.readBoolean()) return
                val remoteName = clean(input.readUTF())
                synchronized(this@Nearby) {
                    expire()
                    if (!trusted(peer)) {
                        check(network === this && invite != null && invite == joining)
                        trust(Device(peer, remoteName))
                        cancel()
                    }
                }
            } else {
                val token = input.readUTF()
                val remoteName = clean(input.readUTF())
                val approved = synchronized(this@Nearby) {
                    expire()
                    if (!trusted(peer) && network === this && offer != null && token == offer && request == null) {
                        request = Device(peer, remoteName)
                    }
                    trusted(peer)
                }
                output.writeBoolean(approved)
                if (approved) output.writeUTF(name)
                output.flush()
                if (!approved) return
            }
            links[socket] = peer
            try {
                while (true) {
                    synchronized(this@Nearby) { check(trusted(peer)) }
                    val state = transact(Replica::snapshot)
                    val localReplica = requireNotNull(state.replica)
                    val hash = localReplica.hash
                    output.writeUTF(hash)
                    output.writeUTF(name)
                    output.flush()
                    val remoteHash = input.readUTF()
                    val remoteName = clean(input.readUTF())
                    if (hash != remoteHash) {
                        fun send() {
                            synchronized(this@Nearby) { check(trusted(peer)) }
                            val encoded = localReplica.encode().toByteArray(Charsets.US_ASCII)
                            output.writeInt(encoded.size)
                            output.write(encoded)
                            output.flush()
                        }
                        if (outgoing) send()
                        val payload = ByteArray(input.readInt().also { require(it in 1..70000) })
                        input.readFully(payload)
                        require(digest(payload) == remoteHash)
                        val remote = Replica.decode(String(payload, Charsets.US_ASCII))
                        if (!outgoing) send()
                        transact { local ->
                            synchronized(this@Nearby) {
                                check(trusted(peer))
                                Replica.merge(local, remote)
                            }
                        }
                    }
                    synchronized(this@Nearby) {
                        check(trusted(peer))
                        val previous = peers.getValue(peer)
                        val now = System.currentTimeMillis()
                        peers[peer] = Device(peer, remoteName, now)
                        if (connected.add(peer) || previous.name != remoteName ||
                            now / MINUTE != previous.lastSync / MINUTE) save()
                    }
                    if (outgoing) Thread.sleep(1000)
                }
            } finally {
                links.remove(socket)
                synchronized(this@Nearby) {
                    if (network === this && !links.containsValue(peer)) connected.remove(peer)
                }
            }
        }

        fun drop(peer: String) {
            links.forEach { (socket, remote) -> if (remote == peer) runCatching { socket.close() } }
        }

        override fun close() {
            discovery.close()
            server.close()
            links.keys.forEach { runCatching { it.close() } }
            pool.shutdownNow()
        }
    }
}
