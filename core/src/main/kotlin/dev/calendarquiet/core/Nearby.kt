package dev.calendarquiet.core

import java.io.*
import java.net.*
import java.util.*
import java.util.concurrent.*
import javax.net.ssl.*

data class Device(val id: String, val name: String, val lastSync: Long = 0, val online: Boolean = false,
                  val pending: Boolean = false, val detail: String? = null, val blocked: Boolean = false,
                  val connecting: Boolean = false) {
    override fun toString() = "Device(online=$online, pending=$pending, blocked=$blocked)"
    val current get() = online && !pending && lastSync > 0
    val displayName get() = "$name · ${id.take(10)}"

    fun stateLabel(enabled: Boolean) = when {
        !enabled -> "Sync off"
        current -> "Connected · Up to date"
        online -> "Connected · Synchronizing"
        blocked && pending -> "Connection blocked · Changes pending"
        blocked -> "Connection blocked"
        connecting && pending -> "Connecting · Changes pending"
        connecting -> "Connecting"
        pending -> "Offline · Changes pending"
        else -> "Offline"
    }

    fun lastUpdate(now: Long = System.currentTimeMillis()): String {
        val age = now - lastSync
        return when {
            lastSync == 0L -> "No confirmed sync yet"
            age in 0 until MINUTE -> "Updated just now"
            age in MINUTE until HOUR -> "Updated ${age / MINUTE} min ago"
            else -> "Last sync · " + java.text.DateFormat.getDateTimeInstance(
                java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(Date(lastSync))
        }
    }
}
data class NearbyStatus(val enabled: Boolean, val name: String, val message: String,
                        val devices: List<Device>, val request: Device?, val code: String?, val id: String?, val joining: Boolean,
                        val canReset: Boolean = false) {
    override fun toString() = "NearbyStatus(enabled=$enabled, trusted=${devices.size}, online=${devices.count { it.online }}, " +
        "request=${request != null}, inviting=${code != null}, joining=$joining)"
    val heading get() = when {
        !enabled -> "Devices"
        id == null -> "Devices · Check"
        devices.isEmpty() -> "Devices"
        else -> "Devices · ${devices.count { it.current }}/${devices.size}"
    }
}

// Both platform adapters run edits on the same serialized path as their timer controls.
class Nearby(private val directory: File, defaultName: String, initial: Replica? = null,
             private val transact: ((TimerState) -> TimerState) -> TimerState) : AutoCloseable {
    private val file = directory.resolve("nearby.properties")
    // Never use partially loaded approvals, or overwrite a file we could not read.
    private val loaded = runCatching {
        Properties().apply { if (!java.nio.file.Files.notExists(file.toPath())) file.inputStream().use { load(it) } }
    }
    private val prefs = loaded.getOrDefault(Properties())
    private var loadProblem = loaded.exceptionOrNull()
    private val keyFile = directory.resolve("nearby.pem")
    private var hasKey = !java.nio.file.Files.notExists(keyFile.toPath())
    private var identityProblem = false
    private var resetMessage: String? = null
    @Volatile private var name = prefs.getProperty("name", defaultName.take(32))
    // The timer is the source of truth. A process kill can prevent close() from
    // persisting a pending bit, but cannot change the last hash the peer confirmed.
    private val agreements = mutableMapOf<String, String>()
    private val peers = prefs.stringPropertyNames().filter { it.startsWith("peer.") }.associate {
        val id = it.drop(5)
        val confirmed = prefs.getProperty("agreed.$id")
        if (confirmed != null) agreements[id] = confirmed
        id to Device(id, prefs.getProperty(it), prefs.getProperty("last.$id")?.toLongOrNull() ?: 0,
            pending = if (confirmed != null && initial != null) confirmed != initial.hash
                else prefs.getProperty("pending.$id").toBoolean())
    }.toMutableMap()
    private val endpoints = peers.keys.mapNotNull { peer ->
        prefs.getProperty("endpoint.$peer")?.let(::endpoint)?.let { peer to it }
    }.toMap().toMutableMap()
    private var port = prefs.getProperty("port")?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: 0
    private var revision = 0L
    @Volatile var enabled = prefs.getProperty("enabled").toBoolean()
        private set
    @Volatile private var network: Network? = null
    private var offer: Invitation? = null
    private var request: Device? = null
    private var joining: Invitation? = null
    private val connected = mutableMapOf<String, SSLSocket>()
    private var message = "Off"
    private var joinMessage = ""
    private var expired = false
    private var heading = "Devices"
    private var headingChanged: ((String) -> Unit)? = null

    // Platform listeners only enqueue a UI update. No polling, disk or private labels on Today.
    @Synchronized fun observeHeading(listener: (String) -> Unit) {
        headingChanged = listener
        heading = status().heading
        listener(heading)
    }

    private fun updateHeading() {
        val announce = headingChanged ?: return
        val next = status().heading
        if (next != heading) {
            heading = next
            announce(next)
        }
    }

    private fun save(savedName: String = name, savedEnabled: Boolean = enabled, removing: String? = null, reset: Boolean = false) {
        if (loadProblem != null && !reset) throw IOException("Could not read nearby device settings", loadProblem)
        val data = Properties()
        data.setProperty("enabled", savedEnabled.toString())
        data.setProperty("name", savedName)
        data.setProperty("port", if (reset) "0" else port.toString())
        if (!reset) peers.values.forEach {
            if (it.id == removing) return@forEach
            data.setProperty("peer." + it.id, it.name)
            agreements[it.id]?.let { hash -> data.setProperty("agreed." + it.id, hash) }
            endpoints[it.id]?.let { address -> data.setProperty("endpoint." + it.id, address.literal()) }
            if (it.pending) data.setProperty("pending." + it.id, "true")
            data.setProperty("last." + it.id, it.lastSync.toString())
        }
        file.atomicPrivateWrite { data.store(it, null) }
    }

    fun record(before: TimerState, next: TimerState): TimerState =
        if (enabled || before.replica != null) Replica.record(before, next, sharing = enabled) else next

    // Call after a local replica change has been committed, never while preparing one.
    @Synchronized fun changed() {
        revision++
        peers.replaceAll { _, device -> device.copy(pending = true) }
        updateHeading()
        network?.wake()
    }

    @Synchronized fun status(): NearbyStatus {
        expire()
        return NearbyStatus(enabled, name, when {
            loadProblem != null -> "Could not read pairings. Sync is off. Check storage and restart, or reset pairing."
            !enabled -> resetMessage ?: "Off"
            identityProblem -> "Cannot read the device ID. Turn sync off, then choose Reset pairing."
            network == null -> "Sync stopped. Retry when local network access is available."
            expired -> "Pairing expired. Create a new code and try again."
            request != null -> "Check the device ID before approving."
            joining != null -> joinMessage.ifEmpty { "Looking for the inviting device on the local network" }
            else -> message
        }, peers.values.map { device ->
            val online = device.id in connected
            val connecting = !online && network?.connecting(device.id) == true
            device.copy(online = online, connecting = connecting, detail = when {
                network == null -> null
                online && device.pending -> "Waiting for sync confirmation"
                online -> null
                device.detail != null -> device.detail
                connecting -> "Checking the saved device ID"
                else -> "Waiting for this device on the local network"
            })
        }, request, offer?.code, network?.id, joining != null,
            canReset = !enabled && (hasKey || identityProblem || peers.isNotEmpty() || loadProblem != null))
    }

    @Synchronized fun rename(value: String) {
        val next = clean(value)
        save(savedName = next)
        name = next
        network?.wake()
    }

    @Synchronized fun enable(value: Boolean, connect: Boolean = true) {
        save(savedEnabled = value)
        enabled = value
        resetMessage = null
        updateHeading()
        if (!value) close() else if (connect) start()
    }

    @Synchronized fun start() {
        if (!enabled || network != null) return
        message = "Looking for nearby devices…"
        val identity = try {
            if (peers.isNotEmpty() && java.nio.file.Files.notExists(keyFile.toPath()))
                throw IOException("Missing local device ID")
            Identity(directory)
        } catch (e: Exception) {
            identityProblem = true
            throw IOException("Could not load local device ID", e)
        }
        hasKey = true
        identityProblem = false
        val instance = Network(identity)
        port = instance.listeningPort
        network = instance
        updateHeading()
        instance.begin()
    }

    @Synchronized override fun close() {
        val active = network
        network = null
        cancel()
        connected.clear()
        active?.close()
        message = "Stopped"
        updateHeading()
        if (active != null && enabled) save()
    }

    @Synchronized fun invite() {
        val current = checkNotNull(network)
        cancel()
        val hints = current.hints()
        val hint = if (hints.isEmpty()) "" else hints.joinToString(",", prefix = "@") { it.literal() }
        offer = Invitation.parse("TL1:" + current.id + ":" + UUID.randomUUID() + hint)
    }

    @Synchronized fun join(code: String) {
        val invitation = Invitation.parse(code)
        val current = checkNotNull(network)
        require(invitation.peer != current.id && invitation.peer !in peers)
        cancel()
        joining = invitation
        joinMessage = ""
        current.retry(invitation)
    }

    @Synchronized fun cancel() {
        expired = false
        request = null
        offer = null
        joining = null
    }

    private fun expire() {
        val now = System.nanoTime()
        if (offer?.expired(now) == true || joining?.expired(now) == true) {
            cancel()
            expired = true
        }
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
        peers[device.id] = device.copy(pending = true)
        try { save() } catch (e: IOException) { peers.remove(device.id); throw e }
        updateHeading()
    }

    @Synchronized fun revoke(id: String) {
        save(removing = id)
        cancel()
        peers.remove(id)
        agreements.remove(id)
        endpoints.remove(id)
        connected.remove(id)
        network?.drop(id)
        updateHeading()
    }

    // Called only after explicit confirmation. Commit a disabled, empty trust list
    // first so even a crash cannot attach old approvals to a replacement key.
    @Synchronized fun resetPairing() {
        check(!enabled && network == null)
        save(reset = true)
        loadProblem = null
        peers.clear()
        agreements.clear()
        endpoints.clear()
        port = 0
        cancel()
        resetMessage = "Pairings cleared. Check storage and retry to remove the old device ID."
        java.nio.file.Files.deleteIfExists(keyFile.toPath())
        hasKey = false
        identityProblem = false
        resetMessage = "Pairings cleared. Turn on sync for a new device ID."
        updateHeading()
    }

    private fun clean(value: String) = value.trim().also {
        require(it.length in 1..32 && it.none { c -> c.isISOControl() || c == '<' || c == '>' ||
            Character.getType(c) == Character.FORMAT.toInt() })
    }

    private inner class Network(private val identity: Identity) : AutoCloseable {
        val id = identity.id
        private val pool = ThreadPoolExecutor(0, 40, 10, TimeUnit.SECONDS, SynchronousQueue(),
            ThreadFactory { work -> Thread(work, "Time Left nearby").apply { isDaemon = true } })
        private val dialing = ConcurrentHashMap.newKeySet<String>()
        private val retries = RetrySchedule()
        // Include pending handshakes so disabling also closes unauthenticated sockets.
        private val sockets = ConcurrentHashMap<SSLSocket, String>()
        private val rounds = mutableMapOf<SSLSocket, FutureTask<Replica>>()
        private val server = identity.context(null) { client ->
            synchronized(this@Nearby) {
                expire()
                network === this && (client in peers || offer != null)
            }
        }.serverSocketFactory.let { factory ->
            try { factory.createServerSocket(port, 12) }
            catch (_: BindException) { factory.createServerSocket(0, 12) }
        } as SSLServerSocket
        val listeningPort = server.localPort
        private val discovery = Discovery(id, listeningPort) { peer, address -> dial(peer, listOf(address), announced = true) }
        fun hints() = runCatching { discovery.hints() }.getOrDefault(emptyList())

        private fun dispatch(task: () -> Unit): Boolean = try {
            pool.execute { try { task() } catch (_: Exception) { /* Retry on the next discovery cycle. */ } }
            true
        } catch (_: RejectedExecutionException) { false }

        fun begin() {
            server.needClientAuth = true
            dispatch {
                while (network === this) {
                    val socket = server.accept() as SSLSocket
                    if (!discovery.local(socket.inetAddress) || !dispatch { session(socket, null, null) }) socket.close()
                }
            }
            dispatch {
                while (network === this) {
                    try { discovery.listen(); break } catch (_: IOException) { Thread.sleep(1000) }
                }
            }
            dispatch {
                var tick = 0
                while (network === this) {
                    // Idle, unpaired installations need not broadcast a stable fingerprint.
                    val advertise = synchronized(this@Nearby) {
                        offer != null || joining != null || peers.size > connected.size ||
                            (peers.isNotEmpty() && tick % 5 == 0)
                    }
                    val status = runCatching { discovery.announce(advertise) }.getOrDefault("Waiting for a private network")
                    sockets.keys.forEach { socket ->
                        if (socket.isConnected && !discovery.local(socket.inetAddress)) runCatching { socket.close() }
                    }
                    synchronized(this@Nearby) {
                        if (network !== this) return@dispatch
                        message = status
                        if (discovery.networkChanged) retries.clear()
                        expire()
                        joining?.let(::retry)
                        if (tick++ % 2 == 0) {
                            endpoints.forEach { (peer, address) ->
                                if (discovery.local(address.address)) dial(peer, listOf(address))
                            }
                            wake(heartbeat = true)
                        }
                    }
                    Thread.sleep(2000)
                }
            }
        }

        fun retry(invite: Invitation) {
            if (invite.endpoints.isNotEmpty()) dial(invite.peer, invite.endpoints)
        }

        fun connecting(peer: String) = peer in dialing

        private fun dial(peer: String, addresses: List<InetSocketAddress>, announced: Boolean = false) {
            synchronized(this@Nearby) {
                expire()
                if (network !== this || peer in connected || peer in dialing) return
                if (peer in peers) {
                    if (!retries.ready(peer, addresses.first(), announced)) return
                } else if (joining?.peer != peer) return
                dialing.add(peer)
            }
            if (!dispatch {
                try {
                    val local = addresses.filter { discovery.attached(it.address) }
                    if (local.isEmpty()) {
                        synchronized(this@Nearby) {
                            if (network === this && joining?.peer == peer)
                                joinMessage = "Address outside this network. Check Wi-Fi or use a new code."
                        }
                        return@dispatch
                    }
                    synchronized(this@Nearby) {
                        if (network === this && joining?.peer == peer && joinMessage.isEmpty() && announced)
                            joinMessage = "Found the inviting device. Connecting…"
                    }
                    val context = identity.context(peer) { false }
                    for (address in local) {
                        try {
                            session(context.socketFactory.createSocket() as SSLSocket, peer, address)
                            break
                        } catch (e: IOException) {
                            if (address == local.last() || network !== this) throw e
                        }
                    }
                } catch (error: IOException) {
                    synchronized(this@Nearby) {
                        if (network === this && peer !in connected) {
                            val blocked = error is SSLException
                            val advice = if (blocked) "Check both clocks. If unpaired, revoke here and pair again."
                                else "Check Wi-Fi and local network access."
                            peers[peer]?.let {
                                retries.failed(peer, addresses.first())
                                peers[peer] = it.copy(detail = "Retrying. $advice", blocked = blocked)
                            }
                            if (joining?.peer == peer) joinMessage = "Cannot connect. $advice"
                        }
                    }
                } finally { dialing.remove(peer) }
            }) dialing.remove(peer)
        }

        private fun trusted(peer: String) = network === this && enabled && peer in peers

        private fun session(socket: SSLSocket, target: String?, address: InetSocketAddress?) = socket.use {
            sockets[socket] = target.orEmpty()
            try {
                check(network === this)
                if (address != null) socket.connect(address, 2500)
                talk(socket, target)
            } finally {
                synchronized(this@Nearby) {
                    rounds.remove(socket)
                    val peer = sockets.remove(socket)
                    if (network === this && peer != null && connected.remove(peer, socket)) updateHeading()
                }
            }
        }

        private fun talk(socket: SSLSocket, target: String?) {
            socket.soTimeout = 9000
            socket.tcpNoDelay = true
            // ALPN is optional. Old TL1 clients and servers negotiate no extension.
            socket.sslParameters = socket.sslParameters.apply { applicationProtocols = arrayOf("tl1-wake") }
            socket.startHandshake()
            val wakeable = socket.applicationProtocol == "tl1-wake"
            val peer = digest(socket.session.peerCertificates.first().encoded)
            require(target == null || target == peer)
            require(discovery.attached(socket.inetAddress))
            sockets[socket] = peer
            val input = DataInputStream(BufferedInputStream(socket.inputStream))
            val output = DataOutputStream(BufferedOutputStream(socket.outputStream))
            val outgoing = target != null
            if (outgoing) {
                val invite = synchronized(this@Nearby) {
                    expire()
                    val current = joining?.takeIf { it.peer == peer }
                    check(network === this && (trusted(peer) || current != null))
                    current
                }
                output.writeUTF(invite?.token ?: "")
                output.writeUTF(name)
                output.flush()
                if (!input.readBoolean()) {
                    synchronized(this@Nearby) {
                        if (invite != null && invite === joining)
                            joinMessage = "Waiting for approval. Check the code if no request appears."
                    }
                    return
                }
                val remoteName = clean(input.readUTF())
                synchronized(this@Nearby) {
                    expire()
                    if (!trusted(peer)) {
                        check(network === this && invite != null && invite === joining)
                        trust(Device(peer, remoteName))
                        cancel()
                    }
                }
            } else {
                val token = input.readUTF()
                val remoteName = clean(input.readUTF())
                val approved = synchronized(this@Nearby) {
                    expire()
                    if (!trusted(peer) && network === this && token == offer?.token && request == null) {
                        request = Device(peer, remoteName)
                    }
                    trusted(peer)
                }
                output.writeBoolean(approved)
                if (approved) output.writeUTF(name)
                output.flush()
                if (!approved) return
            }

            // Only a pinned, approved peer can supply its listening port. Its
            // address always comes from the socket, never from the wire.
            val remotePort = if (wakeable) {
                output.writeShort(listeningPort)
                output.flush()
                input.readUnsignedShort().also { require(it >= 1024) }
            } else if (outgoing) socket.port else null
            val previousLink = synchronized(this@Nearby) {
                check(trusted(peer))
                // If both peers dial simultaneously, keep the same connection at both ends.
                val existing = connected[peer]
                if (existing != null && (existing.useClientMode == outgoing || outgoing != (id < peer))) return
                if (remotePort != null) {
                    val address = InetSocketAddress(socket.inetAddress, remotePort)
                    if (endpoints.put(peer, address) != address) save()
                }
                peers[peer] = peers.getValue(peer).copy(pending = true, detail = null, blocked = false)
                retries.forget(peer)
                connected.put(peer, socket).also { updateHeading() }
            }
            previousLink?.close()
            sync(socket, peer, input, output, wakeable)
        }

        private fun sync(socket: SSLSocket, peer: String, input: DataInputStream,
                         output: DataOutputStream, wakeable: Boolean) {
            val outgoing = socket.useClientMode
            // The socket identity also invalidates queued work after a revoke,
            // disable, or replacement connection to the same device.
            fun <T> connectedPeer(action: () -> T) = synchronized(this@Nearby) {
                check(connected[peer] === socket)
                action()
            }

            var agreed = -1L
            var retrying = false
            while (true) {
                // Both peers can start a TL1 round. The reader and the wake
                // task share one send, even on simultaneous edits.
                val sendHash = FutureTask {
                    val state = transact { local -> connectedPeer { Replica.snapshot(local) } }
                    val replica = requireNotNull(state.replica)
                    val currentName = connectedPeer { name }
                    output.writeUTF(replica.hash)
                    output.writeUTF(currentName)
                    output.flush()
                    replica
                }
                val version = connectedPeer {
                    if (wakeable) rounds[socket] = sendHash
                    revision
                }
                if (!wakeable || version != agreed) {
                    sendHash.run()
                    sendHash.get()
                }
                val remoteHash = input.readUTF()
                val remoteName = clean(input.readUTF())
                sendHash.run()
                val localReplica = sendHash.get()
                val matches = localReplica.hash == remoteHash
                if (!matches) {
                    connectedPeer {
                        peers[peer] = peers.getValue(peer).copy(pending = true)
                        updateHeading()
                    }
                    fun send() {
                        val encoded = connectedPeer { localReplica.encode() }.toByteArray(Charsets.US_ASCII)
                        output.writeInt(encoded.size)
                        output.write(encoded)
                        output.flush()
                    }
                    if (outgoing) send()
                    val payload = ByteArray(input.readInt().also { require(it in 1..70000) })
                    input.readFully(payload)
                    require(digest(payload) == remoteHash)
                    val remote = try {
                        Replica.decode(String(payload, Charsets.US_ASCII))
                    } catch (e: Exception) {
                        // Keep the last confirmed state. A failed parse must never
                        // leak the payload or look like an ordinary disconnection.
                        connectedPeer {
                            val detail = if (e is Replica.ClockAhead)
                                "Check both clocks. Sync retries automatically as they catch up."
                            else "Unreadable changes. Check for updates on both devices."
                            peers[peer] = peers.getValue(peer).copy(blocked = true, detail = detail)
                        }
                        return
                    }
                    if (!outgoing) send()
                    var before: Replica? = null
                    val next = transact { local ->
                        connectedPeer {
                            before = local.replica
                            Replica.merge(local, remote)
                        }
                    }
                    if (next.replica != before) changed()
                }
                connectedPeer {
                    val previous = peers.getValue(peer)
                    val synced = matches && version == revision
                    val last = if (synced) System.currentTimeMillis() else previous.lastSync
                    peers[peer] = Device(peer, remoteName, last, pending = !synced)
                    if (previous.pending == synced) updateHeading()
                    val newlyConfirmed = synced && agreements.put(peer, remoteHash) != remoteHash
                    if (newlyConfirmed || previous.name != remoteName || last / MINUTE != previous.lastSync / MINUTE) save()
                    // Confirm a merge immediately. If versions keep disagreeing,
                    // fall back to the heartbeat instead of looping at wire speed.
                    agreed = if (!matches && !retrying) -1 else version
                    retrying = !matches
                }
                if (!wakeable && outgoing) Thread.sleep(1000)
            }
        }

        // Called with the Nearby lock. No network or platform work on the caller.
        fun wake(heartbeat: Boolean = false) {
            rounds.forEach { (socket, task) ->
                if (!task.isDone && (!heartbeat || socket.useClientMode)) dispatch {
                    task.run()
                    try { task.get() } catch (_: Exception) { socket.close() }
                }
            }
        }

        fun drop(peer: String) {
            retries.forget(peer)
            sockets.forEach { (socket, remote) -> if (remote == peer) runCatching { socket.close() } }
        }

        override fun close() {
            discovery.close()
            server.close()
            sockets.keys.forEach { runCatching { it.close() } }
            pool.shutdownNow()
        }
    }
}
