package dev.calendarquiet

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelUuid
import android.os.SystemClock
import dev.calendarquiet.core.BluetoothPlan
import dev.calendarquiet.core.BluetoothRadio
import dev.calendarquiet.core.BluetoothReceiver
import dev.calendarquiet.core.BluetoothService
import dev.calendarquiet.core.BluetoothState
import dev.calendarquiet.core.bridge
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

internal val bluetoothPermissions = arrayOf(Manifest.permission.BLUETOOTH_SCAN,
    Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)

internal fun Context.bluetoothAllowed() =
    bluetoothPermissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/**
 * Runs only while local sync and Bluetooth are both enabled and a trusted peer exists.
 * The existing foreground service owns the lifetime. All radio state lives on one worker.
 * Bluetooth bonding is unnecessary: the shared sync layer authenticates both TLS certificates.
 */
@SuppressLint("MissingPermission") // Guarded at startup and on every tick. Handle revocation between calls.
internal class AndroidBluetooth(private val context: Context, private val receiver: BluetoothReceiver) : BluetoothRadio {
    private val worker = HandlerThread("Time Left Bluetooth").apply { start() }
    private val handler = Handler(worker.looper)
    private val serviceId = UUID.fromString(BluetoothService.SERVICE)
    private val channelId = UUID.fromString(BluetoothService.CHANNEL)
    private val channels = ConcurrentHashMap.newKeySet<BluetoothSocket>()
    @Volatile private var closed = false
    private var plan: BluetoothPlan? = null
    private var discovery: Discovery? = null
    private var idleSince = 0L
    private var retryAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (closed) return
            guarded { reconcile() }
            handler.postDelayed(this, 5000)
        }
    }

    private fun guarded(action: () -> Unit) {
        if (closed) return
        try { action() }
        catch (_: SecurityException) { stop(BluetoothState.PERMISSION) }
        catch (_: Exception) { retry() }
    }

    override fun update(value: BluetoothPlan) {
        handler.post {
            val first = plan == null
            plan = value
            if (first) tick.run() else guarded { reconcile() }
        }
    }

    private fun reconcile() {
        if (!context.bluetoothAllowed()) return stop(BluetoothState.PERMISSION)
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE))
            return stop(BluetoothState.UNAVAILABLE)
        if (!adapter.isEnabled) return stop(BluetoothState.POWERED_OFF)
        val now = SystemClock.elapsedRealtime()
        if (plan?.wanted.isNullOrEmpty()) {
            // Avoid restarting scans on every short disconnect, and let an active CoC outlive discovery.
            if (idleSince == 0L) idleSince = now
            if (discovery == null || now - idleSince >= 15000) stop(BluetoothState.READY, keepChannels = true)
            return
        }
        idleSince = 0
        if (now < retryAt) return
        if (discovery == null) {
            discovery = Discovery(adapter)
            discovery?.start()
        } else discovery?.checkHealth(now)
    }

    private fun retry() {
        retryAt = SystemClock.elapsedRealtime() + 15000
        stop(BluetoothState.RETRYING, keepChannels = true)
    }

    private fun stop(status: BluetoothState, keepChannels: Boolean = false) {
        val old = discovery
        discovery = null
        old?.close()
        if (!keepChannels) channels.forEach { runCatching { it.close() } }
        if (!closed) receiver.status(status)
    }

    override fun close() {
        closed = true
        handler.post {
            stop(BluetoothState.OFF)
            worker.quit()
        }
    }

    private fun deliver(hint: String?, socket: BluetoothSocket) {
        if (closed || channels.size >= 19) {
            runCatching { socket.close() }
            return
        }
        channels.add(socket)
        val resource = Closeable { if (channels.remove(socket)) socket.close() }
        try {
            if (closed) resource.close()
            else receiver.bridge(hint, socket.inputStream, socket.outputStream, resource)
        } catch (_: Exception) { runCatching { resource.close() } }
    }

    private inner class Discovery(private val adapter: BluetoothAdapter) : Closeable {
        private var server: BluetoothServerSocket? = null
        private var gatt: BluetoothGattServer? = null
        private var advertiser: BluetoothLeAdvertiser? = null
        private var scanner: BluetoothLeScanner? = null
        private var publishing = false
        private var advertised = false
        private var retryRoleAt = SystemClock.elapsedRealtime() + 30000
        private var lastScan = 0L
        private val pauseUntil = linkedMapOf<BluetoothDevice, Long>()
        private var probe: Probe? = null
        @Volatile private var stopped = false

        private fun event(action: () -> Unit) {
            handler.post { if (discovery === this) guarded(action) }
        }

        private fun startScan() {
            lastScan = SystemClock.elapsedRealtime()
            runCatching {
                val le = checkNotNull(adapter.bluetoothLeScanner)
                val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(serviceId)).build()
                val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
                le.startScan(listOf(filter), settings, scan)
                scanner = le
            }
        }

        fun start() {
            // Either role can carry both directions. Keep scanning on phones without advertising.
            startScan()
            publish()
            report()
        }

        private fun publish() {
            if (adapter.bluetoothLeAdvertiser != null) {
                try {
                    val listener = adapter.listenUsingInsecureL2capChannel()
                    server = listener
                    require(listener.psm in 128..255)
                    val service = BluetoothGattService(serviceId, BluetoothGattService.SERVICE_TYPE_PRIMARY)
                    service.addCharacteristic(BluetoothGattCharacteristic(channelId,
                        BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ))
                    gatt = context.getSystemService(BluetoothManager::class.java)?.openGattServer(context, serviceEvents)
                    publishing = gatt?.addService(service) == true
                    if (publishing) listen(listener) else stopAdvertising()
                } catch (_: Exception) { stopAdvertising() }
            }
        }

        private fun listen(listener: BluetoothServerSocket) {
            thread(name = "Time Left Bluetooth receive", isDaemon = true) {
                try {
                    while (!stopped) {
                        val socket = listener.accept()
                        if (stopped) socket.close() else deliver(null, socket)
                    }
                } catch (_: Exception) {
                    event { if (server === listener) { stopAdvertising(); report() } }
                }
            }
        }

        private fun report() {
            when {
                publishing -> receiver.status(BluetoothState.STARTING)
                advertised && scanner != null -> receiver.status(BluetoothState.READY)
                advertised -> receiver.status(BluetoothState.RECEIVE_ONLY)
                scanner != null -> receiver.status(BluetoothState.SCAN_ONLY)
                else -> retry()
            }
        }

        fun checkHealth(now: Long) {
            // Retry just the failed role so a working scanner or advertiser stays available.
            if (now >= retryRoleAt) {
                retryRoleAt = now + 60000
                if (scanner == null) startScan()
                if (publishing) stopAdvertising() else if (!advertised) publish()
                report()
            }
            // Android can silently throttle registrations after rapid off/on cycles.
            // Re-register a silent scan only while looking for a missing peer.
            if (now - lastScan >= 120000 && probe == null) {
                runCatching { scanner?.stopScan(scan) }
                scanner = null
                startScan()
                report()
            }
        }

        private val serviceEvents = object : BluetoothGattServerCallback() {
            override fun onServiceAdded(status: Int, service: BluetoothGattService) = event {
                if (status != BluetoothGatt.GATT_SUCCESS || service.uuid != serviceId || server == null) {
                    stopAdvertising()
                    report()
                    return@event
                }
                val options = AdvertiseSettings.Builder().setConnectable(true)
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER).build()
                val data = AdvertiseData.Builder().addServiceUuid(ParcelUuid(serviceId)).build()
                advertiser = adapter.bluetoothLeAdvertiser
                advertiser?.startAdvertising(options, data, advertising) ?: stopAdvertising()
                report()
            }

            override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int,
                                                      characteristic: BluetoothGattCharacteristic) = event {
                val listener = server ?: return@event
                val current = plan ?: return@event
                val record = BluetoothService.record(listener.psm, current.hint)
                val status = when {
                    characteristic.uuid != channelId -> BluetoothGatt.GATT_READ_NOT_PERMITTED
                    offset !in 0..record.size -> BluetoothGatt.GATT_INVALID_OFFSET
                    else -> BluetoothGatt.GATT_SUCCESS
                }
                gatt?.sendResponse(device, requestId, status, offset,
                    if (status == BluetoothGatt.GATT_SUCCESS) record.copyOfRange(offset, record.size) else null)
            }
        }

        private val advertising = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) = event {
                if (advertiser != null) { publishing = false; advertised = true; report() }
            }
            override fun onStartFailure(errorCode: Int) = event { stopAdvertising(); report() }
        }

        private fun stopAdvertising() {
            publishing = false
            advertised = false
            runCatching { advertiser?.stopAdvertising(advertising) }
            runCatching { gatt?.close() }
            runCatching { server?.close() }
            advertiser = null
            gatt = null
            server = null
        }

        private val scan = object : ScanCallback() {
            override fun onScanFailed(errorCode: Int) = event { scanner = null; report() }
            override fun onScanResult(callbackType: Int, result: ScanResult) = event {
                val now = SystemClock.elapsedRealtime()
                lastScan = now
                if (probe != null || plan?.wanted.isNullOrEmpty()) return@event
                pauseUntil.entries.removeIf { it.value <= now }
                val device = result.device
                if (device in pauseUntil || pauseUntil.size >= 64) return@event
                pauseUntil[device] = now + 16000
                probe = Probe()
                probe?.start(device)
            }
        }

        private inner class Probe : BluetoothGattCallback() {
            private var client: BluetoothGatt? = null
            private var pending: BluetoothSocket? = null
            private val timeout = Runnable { if (probe === this) finish() }

            fun start(device: BluetoothDevice) {
                client = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)
                if (client == null) finish() else handler.postDelayed(timeout, 15000)
            }

            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) = event {
                if (client !== gatt || pending != null) return@event
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED ||
                    (newState == BluetoothProfile.STATE_CONNECTED && !gatt.discoverServices())) finish()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = event {
                if (client !== gatt) return@event
                val channel = gatt.getService(serviceId)?.getCharacteristic(channelId)
                if (status != BluetoothGatt.GATT_SUCCESS || channel == null || !gatt.readCharacteristic(channel)) finish()
            }

            override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic,
                                              value: ByteArray, status: Int) = event {
                if (client !== gatt || pending != null) return@event
                val record = BluetoothService.read(value)
                if (status != BluetoothGatt.GATT_SUCCESS || characteristic.uuid != channelId ||
                    record == null || plan?.wanted?.contains(record.second) != true) {
                    finish()
                    return@event
                }
                val (psm, hint) = record
                val socket = gatt.device.createInsecureL2capChannel(psm)
                pending = socket
                thread(name = "Time Left Bluetooth connect", isDaemon = true) {
                    val success = runCatching { socket.connect() }.isSuccess
                    event {
                        if (pending !== socket) return@event
                        if (success && plan?.wanted?.contains(hint) == true) {
                            pending = null
                            deliver(hint, socket)
                        }
                        finish()
                    }
                }
            }

            fun finish() {
                handler.removeCallbacks(timeout)
                runCatching { pending?.close() }
                runCatching { client?.close() }
                client = null
                pending = null
                if (probe === this) probe = null
            }
        }

        override fun close() {
            stopped = true
            runCatching { scanner?.stopScan(scan) }
            scanner = null
            probe?.finish()
            stopAdvertising()
        }
    }
}
