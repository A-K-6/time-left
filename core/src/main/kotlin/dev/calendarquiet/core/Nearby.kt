package dev.calendarquiet.core

import java.io.*
import java.net.*
import java.util.*
import java.util.concurrent.*
import javax.net.ssl.*

data class Device(val id: String, val name: String, val lastSync: Long = 0, val online: Boolean = false,
                  val pending: Boolean = false, val detail: String? = null, val blocked: Boolean = false,
                  val connecting: Boolean = false, val introducedBy: String? = null,
                  val viaBluetooth: Boolean = false) {
    override fun toString() = "Device(online=$online, pending=$pending, blocked=$blocked)"
    val current get() = online && !pending && lastSync > 0
    val displayName get() = "$name · ${id.take(10)}"

    fun stateLabel(enabled: Boolean) = when {
        !enabled -> "Sync off"
        current && viaBluetooth -> "Bluetooth · Up to date"
        online && viaBluetooth -> "Bluetooth · Synchronizing"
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
                        val canReset: Boolean = false, val meshEnabled: Boolean = false,
                        val bluetoothEnabled: Boolean = false, val bluetooth: BluetoothState = BluetoothState.OFF) {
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
    val screenTime = ScreenTime(directory)
    private var links = DeviceLinks.load(prefs)
    private val meshEnabled get() = links.automatic
    private var bluetoothEnabled = prefs.getProperty("bluetooth").toBoolean()
    private var bluetoothDriver: ((BluetoothReceiver) -> BluetoothRadio)? = null
    private val keyFile = directory.resolve("nearby.pem")
    private var hasKey = !java.nio.file.Files.notExists(keyFile.toPath())
    private var identityProblem = false
    private var resetMessage: String? = null
    @Volatile private var name = prefs.getProperty("name", defaultName.take(32))
    // The timer is the source of truth. A process kill can prevent close() from
    // persisting a pending bit, but cannot change the last hash the peer confirmed.
    private val agreements = mutableMapOf<String, String>()
    private val peers = prefs.savedPeerKeys(links).associate {
        val id = it.substringAfter('.')
        val confirmed = prefs.getProperty("agreed.$id")
        if (confirmed != null) agreements[id] = confirmed
        id to Device(id, prefs.getProperty(it), prefs.getProperty("last.$id")?.toLongOrNull() ?: 0,
            pending = if (confirmed != null && initial != null) confirmed != initial.hash
                else prefs.getProperty("pending.$id").toBoolean())
    }.toMutableMap()
    init { screenTime.trustOnly(peers, removeUnknown = loadProblem == null) }
    // A trip to a second network must not erase the last authenticated address at home.
    // Keep the newest in the original slot so older clients can still reconnect.
    private val endpoints = peers.keys.associateWith { peer ->
        listOfNotNull(prefs.getProperty("endpoint.$peer")?.let(::endpoint),
            prefs.getProperty("previous.$peer")?.let(::endpoint)).distinctBy { it.address }
    }.toMutableMap()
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

    private fun save(savedName: String = name, savedEnabled: Boolean = enabled, reset: Boolean = false,
                     savedLinks: DeviceLinks = links, savedPeers: Collection<Device> = peers.values,
                     savedBluetooth: Boolean = bluetoothEnabled) {
        if (loadProblem != null && !reset) throw IOException("Could not read nearby device settings", loadProblem)
        val data = Properties()
        data.setProperty("enabled", savedEnabled.toString())
        data.setProperty("name", savedName)
        data.setProperty("port", if (reset) "0" else port.toString())
        if (!reset && savedBluetooth) data.setProperty("bluetooth", "true")
        if (!reset) savedLinks.save(data)
        if (!reset) savedPeers.forEach {
            // Older versions ignore automatic links instead of treating them as manual approvals.
            data.setProperty((if (it.id in savedLinks.via) "linked." else "peer.") + it.id, it.name)
            agreements[it.id]?.let { hash -> data.setProperty("agreed." + it.id, hash) }
            val addresses = endpoints[it.id].orEmpty()
            addresses.firstOrNull()?.let { address -> data.setProperty("endpoint." + it.id, address.literal()) }
            addresses.getOrNull(1)?.let { address -> data.setProperty("previous." + it.id, address.literal()) }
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
            joining != null -> joinMessage.ifEmpty {
                if (joining?.peer in peers) "Reconnecting on the local network…"
                else "Looking for the inviting device on the local network"
            }
            connected.keys.any { network?.viaBluetooth(it) == true } -> "Connected over Bluetooth"
            else -> message
        }, peers.values.map { device ->
            val online = device.id in connected
            val connecting = !online && network?.connecting(device.id) == true
            device.copy(online = online, connecting = connecting, viaBluetooth = network?.viaBluetooth(device.id) == true,
                introducedBy = links.via[device.id]?.let { peers[it]?.name },
                detail = when {
                    network == null -> null
                    online && device.pending -> "Waiting for sync confirmation"
                    online -> null
                    device.detail != null -> device.detail
                    connecting -> "Checking the saved device ID"
                    bluetoothEnabled -> "Waiting for Bluetooth or a shared private network"
                    else -> "Waiting for this device on the local network"
                })
        }, request, offer?.code, network?.id, joining != null,
            canReset = !enabled && (hasKey || identityProblem || peers.isNotEmpty() || loadProblem != null),
            meshEnabled = meshEnabled, bluetoothEnabled = bluetoothEnabled,
            bluetooth = network?.bluetoothState ?: BluetoothState.OFF)
    }

    @Synchronized fun installBluetooth(driver: (BluetoothReceiver) -> BluetoothRadio) {
        check(network == null)
        bluetoothDriver = driver
    }

    @Synchronized fun setBluetoothEnabled(value: Boolean) {
        check(!value || enabled)
        save(savedBluetooth = value)
        bluetoothEnabled = value
        network?.refreshBluetooth()
    }

    @Synchronized fun rename(value: String) {
        val next = deviceName(value)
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
        require(invitation.peer != current.id)
        cancel()
        if (invitation.peer in connected) return
        joining = invitation
        joinMessage = ""
        current.retry(invitation, fresh = true)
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
        require(peers.size < MAX_PEERS)
        val next = links.approve(device.id)
        val added = device.copy(pending = true)
        save(savedLinks = next, savedPeers = peers.values + added)
        links = next
        peers[device.id] = added
        screenTime.trustOnly(peers)
        network?.refreshBluetooth()
        updateHeading()
    }

    // Store the entire new approval set before admitting the first new pin.
    private fun applyLinks(next: DeviceLinks, offers: List<Introduction> = emptyList(), revoke: String? = null) {
        if (next == links && revoke == null) return
        val removed = (links.via.keys - next.via.keys) + listOfNotNull(revoke)
        val added = offers.filter { it.id in next.via && it.id !in peers }
        val remaining = peers.filterKeys { it !in removed }.values
        val incoming = added.map { Device(it.id, it.name, pending = true) }
        save(savedLinks = next, savedPeers = remaining + incoming)
        links = next
        for (id in removed) {
            // A code scanned to refresh an existing route cannot override a withdrawal.
            if (joining?.peer == id) cancel()
            peers.remove(id)
            agreements.remove(id)
            endpoints.remove(id)
            connected.remove(id)
            network?.drop(id)
        }
        for (device in incoming) peers[device.id] = device
        screenTime.trustOnly(peers)
        network?.refreshBluetooth()
        updateHeading()
        network?.wake()
    }

    @Synchronized fun setMeshEnabled(enabled: Boolean) {
        applyLinks(if (enabled) links.copy(automatic = true) else links.disabled())
    }

    @Synchronized fun revoke(id: String) {
        require(id in peers)
        applyLinks(links.revoke(id), revoke = id)
        cancel()
    }

    // Called only after explicit confirmation. Commit a disabled, empty trust list
    // first so even a crash cannot attach old approvals to a replacement key.
    @Synchronized fun resetPairing() {
        check(!enabled && network == null)
        if (screenTime.sharing) screenTime.enableSharing(false)
        save(reset = true)
        links = DeviceLinks()
        bluetoothEnabled = false
        loadProblem = null
        peers.clear()
        screenTime.trustOnly(peers)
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

    private inner class Network(private val identity: Identity) : AutoCloseable {
        val id = identity.id
        private val pool = ThreadPoolExecutor(0, 40, 10, TimeUnit.SECONDS, SynchronousQueue(),
            ThreadFactory { work -> Thread(work, "Time Left nearby").apply { isDaemon = true } })
        private val dialing = ConcurrentHashMap.newKeySet<String>()
        private val retries = RetrySchedule()
        // Include pending handshakes so disabling also closes unauthenticated sockets.
        private val sockets = ConcurrentHashMap<SSLSocket, String>()
        private val bluetoothSockets = ConcurrentHashMap<SSLSocket, Socket>()
        private var radio: Radio? = null
        var bluetoothState = BluetoothState.OFF
            private set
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

        fun viaBluetooth(peer: String) = connected[peer]?.let(bluetoothSockets::containsKey) == true
        private fun onLan(peer: String) = peer in connected && !viaBluetooth(peer)

        // Called with the Nearby lock. Platform drivers enqueue their work, including shutdown.
        fun refreshBluetooth() {
            val driver = bluetoothDriver
            if (network !== this || !bluetoothEnabled || peers.isEmpty() || driver == null) {
                val old = radio
                radio = null
                bluetoothState = when {
                    !bluetoothEnabled || network !== this -> BluetoothState.OFF
                    peers.isEmpty() -> BluetoothState.WAITING
                    else -> BluetoothState.UNAVAILABLE
                }
                if (old != null) {
                    // Invalidate queued writes immediately, even if a new radio is started
                    // before the old reader wakes up and enters its finally block.
                    connected.entries.removeIf { bluetoothSockets.containsKey(it.value) }
                    bluetoothSockets.values.forEach { runCatching { it.close() } }
                    runCatching { old.driver?.close() }
                    updateHeading()
                }
                return
            }
            val active = radio ?: Radio().also { radio = it }
            try {
                if (active.driver == null) {
                    bluetoothState = BluetoothState.STARTING
                    active.driver = driver(active)
                }
                active.refresh()
            } catch (_: Exception) {
                bluetoothState = BluetoothState.RETRYING
            }
        }

        // A new receiver for each activation prevents old callbacks from reopening a link
        // after disable, revocation of the final peer, or a service restart.
        private inner class Radio : BluetoothReceiver {
            var driver: BluetoothRadio? = null
            private var wanted = emptySet<String>()
            private var hints: BluetoothHints? = null
            private val capacity = Semaphore(MAX_PEERS + 3)
            private fun active() = network === this@Network && radio === this

            fun refresh() {
                val next = peers.keys - connected.keys
                val period = BluetoothHints.now()
                if (wanted == next && hints?.period == period) return
                val updated = BluetoothHints(id, next, period)
                driver?.update(updated.plan)
                hints = updated
                wanted = next
            }

            override fun status(value: BluetoothState) = synchronized(this@Nearby) {
                if (active()) bluetoothState = value
            }

            override fun connected(hint: String?, socket: Socket) {
                if (socket.inetAddress?.isLoopbackAddress != true || !capacity.tryAcquire()) {
                    socket.close()
                    return
                }
                if (!dispatch {
                    try {
                        socket.use { attach(hint, socket) }
                    } finally { capacity.release() }
                }) {
                    capacity.release()
                    socket.close()
                }
            }

            private fun attach(hint: String?, raw: Socket) {
                val target = synchronized(this@Nearby) {
                    if (!active()) return
                    if (hint == null) null else hints?.peer(hint)?.takeIf { trusted(it) && it !in connected }
                        ?: return
                }
                // Discovery is only a hint. In particular a LAN invitation never admits a new radio client.
                val context = identity.context(target) { peer ->
                    synchronized(this@Nearby) { active() && trusted(peer) && !onLan(peer) }
                }
                val tls = context.socketFactory.createSocket(raw, "127.0.0.1", raw.port, true) as SSLSocket
                tls.useClientMode = target != null
                if (target == null) tls.needClientAuth = true
                synchronized(this@Nearby) {
                    if (!active() || target != null && !trusted(target)) return
                    bluetoothSockets[tls] = raw
                }
                try { session(tls, target, null, this) } finally { bluetoothSockets.remove(tls) }
            }
        }

        private fun dispatch(task: () -> Unit): Boolean = try {
            pool.execute { try { task() } catch (_: Exception) { /* Retry on the next discovery cycle. */ } }
            true
        } catch (_: RejectedExecutionException) { false }

        fun begin() {
            refreshBluetooth()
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
                        offer != null || joining != null || peers.size > connected.size || bluetoothSockets.isNotEmpty() ||
                            (peers.isNotEmpty() && tick % 5 == 0)
                    }
                    val status = runCatching { discovery.announce(advertise) }.getOrDefault("Waiting for a private network")
                    sockets.keys.forEach { socket ->
                        if (!bluetoothSockets.containsKey(socket) && socket.isConnected && !discovery.local(socket.inetAddress))
                            runCatching { socket.close() }
                    }
                    synchronized(this@Nearby) {
                        if (network !== this) return@dispatch
                        message = status
                        refreshBluetooth()
                        if (discovery.networkChanged) retries.clear()
                        expire()
                        joining?.let(::retry)
                        if (tick++ % 2 == 0 || discovery.networkChanged) {
                            endpoints.forEach { (peer, addresses) ->
                                if (!onLan(peer)) {
                                    val local = addresses.filter { discovery.local(it.address) }
                                    if (local.isNotEmpty()) dial(peer, local)
                                }
                            }
                            wake(heartbeat = true)
                        }
                    }
                    Thread.sleep(2000)
                }
            }
        }

        fun retry(invite: Invitation, fresh: Boolean = false) {
            if (fresh) retries.forget(invite.peer)
            if (invite.endpoints.isNotEmpty()) dial(invite.peer, invite.endpoints)
        }

        fun connecting(peer: String) = peer in dialing

        fun tryHint(peer: String, hint: InetSocketAddress) {
            if (discovery.local(hint.address)) dial(peer, listOf(hint))
        }

        private fun dial(peer: String, addresses: List<InetSocketAddress>, announced: Boolean = false) {
            synchronized(this@Nearby) {
                expire()
                if (network !== this || onLan(peer) || peer in dialing) return
                if (peer in peers) {
                    if (!retries.ready(peer, addresses.first(), announced)) return
                } else if (joining?.peer != peer) return
                dialing.add(peer)
            }
            if (!dispatch {
                try {
                    synchronized(this@Nearby) {
                        if (network === this && joining?.peer == peer && joinMessage.isEmpty() && announced)
                            joinMessage = "Found the inviting device. Connecting…"
                    }
                    val context = identity.context(peer) { false }
                    var failure: IOException? = null
                    for (address in addresses) {
                        // The previous session may have lasted through a network change.
                        if (!discovery.attached(address.address)) continue
                        try {
                            session(context.socketFactory.createSocket() as SSLSocket, peer, address)
                            return@dispatch
                        } catch (e: IOException) {
                            if (network !== this) return@dispatch
                            failure = e
                        }
                    }
                    failure?.let { throw it }
                    synchronized(this@Nearby) {
                        if (network === this && joining?.peer == peer)
                            joinMessage = "Address outside this network. Check Wi-Fi or use a new code."
                    }
                } catch (error: IOException) {
                    synchronized(this@Nearby) {
                        if (trusted(peer) && !onLan(peer)) retries.failed(peer, addresses.first())
                        if (network === this && peer !in connected) {
                            val blocked = error is SSLException
                            val advice = if (blocked) "Check both clocks. If unpaired, revoke here and pair again."
                                else "Check Wi-Fi and local network access."
                            peers[peer]?.let {
                                peers[peer] = it.copy(detail = "Retrying. $advice", blocked = blocked)
                            }
                            if (joining?.peer == peer) joinMessage = "Cannot connect. $advice"
                        }
                    }
                } finally { dialing.remove(peer) }
            }) dialing.remove(peer)
        }

        private fun trusted(peer: String) = network === this && enabled && peer in peers

        private fun session(socket: SSLSocket, target: String?, address: InetSocketAddress?,
                            source: Radio? = null) = socket.use {
            sockets[socket] = target.orEmpty()
            try {
                check(network === this)
                if (address != null) {
                    // Register before rechecking so a concurrent revoke can close this socket.
                    synchronized(this@Nearby) {
                        expire()
                        if (network !== this || target != null && onLan(target) ||
                            (target !in peers && joining?.peer != target)) return@use
                    }
                    socket.connect(address, 2500)
                }
                talk(socket, target, source)
            } finally {
                synchronized(this@Nearby) {
                    rounds.remove(socket)
                    val peer = sockets.remove(socket)
                    if (network === this && peer != null && connected.remove(peer, socket)) {
                        refreshBluetooth()
                        updateHeading()
                    }
                }
            }
        }

        private fun talk(socket: SSLSocket, target: String?, source: Radio?) {
            socket.soTimeout = if (source != null) 20000 else 9000
            socket.tcpNoDelay = true
            // Bluetooth requires matching framing. Older LAN peers may omit ALPN.
            socket.sslParameters = socket.sslParameters.apply {
                applicationProtocols = if (source != null) arrayOf(BluetoothService.PROTOCOL) else arrayOf("tl2-links", "tl1-wake")
            }
            socket.startHandshake()
            val extended = source != null || socket.applicationProtocol == "tl2-links"
            val wakeable = extended || socket.applicationProtocol == "tl1-wake"
            val peer = digest(socket.session.peerCertificates.first().encoded)
            require(target == null || target == peer)
            if (source == null) require(discovery.attached(socket.inetAddress))
            else require(socket.applicationProtocol == BluetoothService.PROTOCOL)
            sockets[socket] = peer
            val input = DataInputStream(BufferedInputStream(socket.inputStream))
            val output = DataOutputStream(BufferedOutputStream(socket.outputStream))
            val outgoing = target != null
            if (source != null) {
                // No pairing token or network address crosses Bluetooth.
                synchronized(this@Nearby) { check(radio === source && trusted(peer)) }
            } else if (outgoing) {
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
                val remoteName = deviceName(input.readUTF())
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
                val remoteName = deviceName(input.readUTF())
                val approved = synchronized(this@Nearby) {
                    expire()
                    if (network === this && token == offer?.token && request == null) {
                        if (trusted(peer)) cancel() else request = Device(peer, remoteName)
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
            val remotePort = if (source != null) null else if (wakeable) {
                output.writeShort(listeningPort)
                output.flush()
                input.readUnsignedShort().also { require(it >= 1024) }
            } else if (outgoing) socket.port else null
            val previousLink = synchronized(this@Nearby) {
                check(trusted(peer) && (source == null || source === radio))
                if (joining?.peer == peer) cancel()
                // Prefer a verified LAN connection. Break ties identically at both ends.
                val existing = connected[peer]
                if (existing != null) {
                    val oldRadio = viaBluetooth(peer)
                    if (source != null && !oldRadio) return
                    if ((source != null) == oldRadio && (existing.useClientMode == outgoing || outgoing != (id < peer))) return
                }
                if (remotePort != null) {
                    val address = InetSocketAddress(socket.inetAddress, remotePort)
                    val recent = endpoints[peer].orEmpty()
                    if (recent.firstOrNull() != address) {
                        endpoints[peer] = (listOf(address) + recent).distinctBy { it.address }.take(2)
                        save()
                    }
                }
                peers[peer] = peers.getValue(peer).copy(pending = true, detail = null, blocked = false)
                retries.forget(peer)
                connected.put(peer, socket).also {
                    refreshBluetooth()
                    updateHeading()
                }
            }
            previousLink?.let { (bluetoothSockets[it] ?: it).close() }
            sync(socket, peer, input, output, wakeable, extended)
        }

        private fun sync(socket: SSLSocket, peer: String, input: DataInputStream,
                         output: DataOutputStream, wakeable: Boolean, extended: Boolean) {
            val outgoing = socket.useClientMode
            val bluetooth = bluetoothSockets.containsKey(socket)
            // The socket identity also invalidates queued work after a revoke,
            // disable, or replacement connection to the same device.
            fun <T> connectedPeer(action: () -> T) = synchronized(this@Nearby) {
                check(connected[peer] === socket)
                if (bluetooth) check(bluetoothEnabled)
                action()
            }

            val payloads = SyncPayloads(input, output, bluetooth)
            val reports = ReportExchange(screenTime, input, output, outgoing, bluetooth)
            fun features(): Int = (if (links.mayIntroduce(peer)) 1 else 0) or
                (if (!screenTime.sharing) 0 else if (reports.needsReport) 6 else 2)
            fun exchange(local: Int, remote: Int, remoteName: String, offeredConsent: Long) {
                val flags = local and remote
                val mutual = flags and 1 != 0
                val offers = if (mutual) {
                    val eligible = connectedPeer {
                        if (!links.mayIntroduce(peer)) emptyList() else peers.values.filter {
                            it.id != peer && it.id in links.willing && links.mayIntroduce(it.id)
                        }.map {
                            val address = endpoints[it.id]?.firstOrNull()?.takeIf { a ->
                                !bluetooth && onLan(it.id) && discovery.local(a.address)
                            }
                            Introduction(it.id, it.name, address)
                        }
                    }
                    output.sendIntroductions(eligible)
                    input.readIntroductions(id, peer)
                } else emptyList()
                connectedPeer {
                    if (links.mayIntroduce(peer)) {
                        val candidates = offers.filter {
                            it.id != request?.id && (it.id != joining?.peer || it.id in peers)
                        }
                        val next = links.receive(peer, peers.keys, candidates.map { it.id }.toSet().takeIf { mutual })
                        applyLinks(next, candidates)
                        // A first dial can precede reciprocal approval. Refresh hints after
                        // roaming as well, but let mutual TLS establish the saved address.
                        for (candidate in candidates) {
                            if (!bluetooth && links.via[candidate.id] == peer)
                                candidate.address?.let { tryHint(candidate.id, it) }
                        }
                    }
                }
                reports.exchange(flags and 2 != 0, remote and 4 != 0, offeredConsent) { payload, consent ->
                    connectedPeer {
                        if (payload == null) screenTime.forget(peer)
                        else screenTime.receive(peer, remoteName, payload, consent)
                    }
                }
            }

            var agreed = -1L
            var retrying = false
            while (true) {
                // Both peers can start a TL1 round. The reader and the wake
                // task share one send, even on simultaneous edits.
                var offered = 0
                var offeredConsent = 0L
                val sendHash = FutureTask {
                    val state = transact { local -> connectedPeer { Replica.snapshot(local) } }
                    val replica = requireNotNull(state.replica)
                    val currentName = connectedPeer { name }
                    output.writeUTF(replica.hash)
                    output.writeUTF(currentName)
                    if (extended) {
                        offered = connectedPeer {
                            offeredConsent = screenTime.consentRevision
                            features()
                        }
                        output.writeByte(offered)
                    }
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
                val remoteName = deviceName(input.readUTF())
                val remoteFlags = if (extended) input.readUnsignedByte().also { require(it in 0..7) } else 0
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
                        payloads.send(encoded)
                        output.flush()
                    }
                    if (outgoing) send()
                    val payload = payloads.receive(input.readInt().also { require(it in 1..70000) })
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
                    if (previous.name != remoteName) screenTime.trustOnly(peers)
                    if (previous.pending == synced) updateHeading()
                    val newlyConfirmed = synced && agreements.put(peer, remoteHash) != remoteHash
                    if (newlyConfirmed || previous.name != remoteName || last / MINUTE != previous.lastSync / MINUTE) save()
                    // Confirm a merge immediately. If versions keep disagreeing,
                    // fall back to the heartbeat instead of looping at wire speed.
                    agreed = if (!matches && !retrying) -1 else version
                    retrying = !matches
                }
                if (extended) {
                    exchange(offered, remoteFlags, remoteName, offeredConsent)
                    // Give timer edits priority between Bluetooth report parts without
                    // waiting for an idle heartbeat to request the next part.
                    if (reports.inProgress) agreed = -1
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
            sockets.forEach { (socket, remote) ->
                if (remote == peer) runCatching { (bluetoothSockets[socket] ?: socket).close() }
            }
        }

        override fun close() {
            refreshBluetooth()
            discovery.close()
            server.close()
            sockets.keys.forEach { runCatching { it.close() } }
            pool.shutdownNow()
        }
    }
}
