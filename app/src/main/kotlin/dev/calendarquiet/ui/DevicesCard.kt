package dev.calendarquiet.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.painterResource
import dev.calendarquiet.R
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.calendarquiet.NearbyService
import dev.calendarquiet.NearbyStartup
import dev.calendarquiet.StartupRestriction
import dev.calendarquiet.bluetoothAllowed
import dev.calendarquiet.bluetoothPermissions
import dev.calendarquiet.core.BluetoothState
import dev.calendarquiet.core.Device
import dev.calendarquiet.core.NearbyStatus
import dev.calendarquiet.core.PairingQr
import dev.calendarquiet.quietApp
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun DevicesDialog(revision: Int = 0, onClose: () -> Unit) {
    val context = LocalContext.current
    val nearby = context.quietApp.timers.nearby
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<NearbyStatus?>(null) }
    var busy by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var revoking by remember { mutableStateOf<Device?>(null) }
    var resetting by remember { mutableStateOf(false) }
    var confirmLinks by remember { mutableStateOf(false) }
    var bluetoothDenied by remember { mutableStateOf(false) }
    val visible = rememberUiStarted(context)
    LaunchedEffect(snapshot?.joining) { if (snapshot?.joining == true) input = "" }
    LaunchedEffect(visible, snapshot?.enabled, busy) {
        while (visible && !busy) {
            snapshot = withContext(Dispatchers.IO) { nearby.status() }
            if (!nearby.enabled) break
            delay(600)
        }
    }
    fun perform(block: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                error = withContext(context.quietApp.nearbyDispatcher) { runCatching(block).isFailure }
                snapshot = withContext(Dispatchers.IO) { nearby.status() }
            } finally { busy = false }
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        bluetoothDenied = !context.bluetoothAllowed()
        if (!bluetoothDenied && nearby.enabled) perform { nearby.setBluetoothEnabled(true) }
    }
    LaunchedEffect(visible) {
        if (visible && context.bluetoothAllowed()) bluetoothDenied = false
    }
    val photo = remember { File(context.cacheDir, "pairing/qr.jpg") }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        perform {
            try {
                if (success) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(photo.path, bounds)
                    bounds.inJustDecodeBounds = false
                    while (maxOf(bounds.outWidth, bounds.outHeight) / bounds.inSampleSize.coerceAtLeast(1) > 1600)
                        bounds.inSampleSize = bounds.inSampleSize.coerceAtLeast(1) * 2
                    val image = requireNotNull(BitmapFactory.decodeFile(photo.path, bounds))
                    val pixels = IntArray(image.width * image.height)
                    image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                    nearby.join(PairingQr.read(pixels, image.width, image.height))
                }
            } finally { photo.delete() }
        }
    }
    fun close() {
        val app = context.quietApp
        app.scope.launch(app.nearbyDispatcher) { nearby.cancel() }
        onClose()
    }
    DeviceSheet(snapshot, busy, ::close) { status ->
        var name by remember(status.name) { mutableStateOf(status.name) }
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(painterResource(R.drawable.ic_devices), null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text("This device · " + status.name, style = MaterialTheme.typography.titleMedium)
                    if (!status.joining) status.id?.let {
                        Text("Your device ID · " + it.take(10), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (status.enabled || status.message != "Off") Text(status.message,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!status.enabled) {
            Text("Share a timer, presets, goal and recent progress. Sync uses an ongoing notification.",
                style = MaterialTheme.typography.bodyMedium)
            Text("Event titles and focus names stay private. Screen time sharing is a separate choice in Progress.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val toggle = {
            val enable = !status.enabled
            perform {
                nearby.enable(enable, connect = false)
                if (enable) NearbyService.start(context)
                else context.stopService(Intent(context, NearbyService::class.java))
            }
        }
        if (status.enabled) OutlinedButton(enabled = !busy, onClick = toggle) { Text("Turn off sync") }
        else {
            if (status.meshEnabled) Text("Automatic links will resume.")
            if (status.bluetoothEnabled) Text("Bluetooth sync will resume.")
            Button(enabled = !busy, onClick = toggle, shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Turn on local sync") }
        }
        if (status.enabled && status.id == null) {
            TextButton(enabled = !busy, onClick = { perform { NearbyService.start(context) } }) { Text("Retry") }
        }
        val pairing = status.joining || status.request != null || status.code != null
        if (!pairing) {
            StartupSetting(status, revision)
            TrustedDevices(status, visible, busy) { revoking = it }
        }
        status.id?.let { id ->
            HorizontalDivider()
            val code = status.code
            val request = status.request
            when {
                request != null -> PairingStep(request.id) {
                    Text("Pairing request", style = MaterialTheme.typography.titleLarge)
                    Text(request.name)
                    Text("Check the ID on your other device · " + request.id.take(10), style = MaterialTheme.typography.titleMedium)
                    FlowRow {
                        Button(enabled = !busy, onClick = { perform { nearby.approve(request.id) } }) { Text("Approve") }
                        TextButton(enabled = !busy, onClick = { perform { nearby.cancel() } }) { Text("Decline") }
                    }
                }
                code != null -> {
                    var legacy by remember(code) { mutableStateOf(false) }
                    val displayed = if (legacy) code.substringBefore('@') else code
                    PairingStep(code) {
                        Text("Scan on your other device within two minutes. Keep this code private.", style = MaterialTheme.typography.titleMedium)
                        key(displayed) { PairingImage(displayed, visible) }
                    }
                    SelectionContainer {
                        Text(displayed, style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            textDirection = androidx.compose.ui.text.style.TextDirection.Ltr))
                    }
                    if ('@' in code) TextButton(onClick = { legacy = !legacy }) {
                        Text(if (legacy) "Use direct pairing" else "Show code for older versions")
                    }
                    TextButton(enabled = !busy, onClick = { perform { nearby.cancel() } }) { Text("Cancel pairing") }
                }
                status.joining -> PairingStep(id) {
                    Text("Your device ID · " + id.take(10), style = MaterialTheme.typography.titleMedium)
                    TextButton(enabled = !busy, onClick = { perform { nearby.cancel() } }) { Text("Cancel request") }
                }
                else -> {
                    var showForm by remember(status.devices.isEmpty()) { mutableStateOf(status.devices.isEmpty()) }
                    if (status.devices.isEmpty()) Text("Pair another device", style = MaterialTheme.typography.titleLarge)
                    else TextButton(onClick = { showForm = !showForm }) {
                        Text(if (showForm) "Hide pairing options" else "Pair or reconnect a device")
                    }
                    if (!showForm) return@let
                    Text("Use the same private network. Only scan codes from your own devices.", style = MaterialTheme.typography.bodyMedium)
                    if (status.devices.any { !it.online }) Text(
                        "A fresh code can reconnect a trusted device without removing it.",
                        style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(enabled = !busy, onClick = { perform { nearby.invite() } }) { Text("Show QR") }
                        FilledTonalButton(enabled = !busy, onClick = {
                            scope.launch {
                                try {
                                    val uri = withContext(Dispatchers.IO) {
                                        photo.parentFile!!.mkdirs()
                                        FileProvider.getUriForFile(context, context.packageName + ".pairing", photo)
                                    }
                                    camera.launch(uri)
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { error = true }
                            }
                        }) { Text("Scan QR") }
                    }
                    OutlinedTextField(input, { input = it.take(128) }, Modifier.fillMaxWidth(), label = { Text("Or paste pairing code") }, maxLines = 4)
                    if (input.isNotBlank()) TextButton(enabled = !busy, onClick = {
                        val codeToUse = input
                        perform { nearby.join(codeToUse) }
                    }) { Text("Connect") }
                }
            }
        }
        if (pairing) TrustedDevices(status, visible, busy) { revoking = it }
        if (status.enabled && !status.joining && status.code == null) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Bluetooth sync", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(checked = status.bluetoothEnabled, enabled = !busy,
                    onCheckedChange = { enable ->
                        bluetoothDenied = false
                        if (enable && !context.bluetoothAllowed()) permissions.launch(bluetoothPermissions)
                        else perform { nearby.setBluetoothEnabled(enable) }
                    }, modifier = Modifier.semantics { contentDescription = "Bluetooth sync" })
            }
            Text("Enable on both devices to catch up when they’re nearby, even on different networks.",
                style = MaterialTheme.typography.bodyMedium)
            if (bluetoothDenied || status.bluetooth == BluetoothState.PERMISSION) {
                Text("Allow Nearby devices in Settings to use Bluetooth. Wi-Fi sync still works.",
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)))
                }) { Text("Open app settings") }
            } else if (status.bluetoothEnabled && status.bluetooth != BluetoothState.OFF) {
                Text(status.bluetooth.label, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (status.enabled && status.id != null && !status.joining && status.code == null) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Automatic links", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(checked = status.meshEnabled, enabled = !busy,
                    onCheckedChange = { confirmLinks = true },
                    modifier = Modifier.semantics { contentDescription = "Automatic links" })
            }
            Text("Turn this on across your own devices. A phone paired with a Mac and tablet can link them without another code.",
                style = MaterialTheme.typography.bodyMedium)
        }
        if (error) Text("Couldn’t complete that step. Check your code, storage or network, then try again.",
            color = MaterialTheme.colorScheme.error)
        if (status.canReset) TextButton(enabled = !busy, onClick = { resetting = true }) {
            Text("Reset pairing…", color = MaterialTheme.colorScheme.error)
        }
        if (status.enabled && status.code == null && !status.joining) {
            HorizontalDivider()
            OutlinedTextField(name, { name = it.take(32) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Device name") })
            if (name != status.name) TextButton(enabled = !busy, onClick = { perform { nearby.rename(name) } }) { Text("Save name") }
            Text("Only the device that started a timer normally gives its completion alert.", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (confirmLinks) {
        val enable = snapshot?.meshEnabled != true
        AlertDialog(onDismissRequest = { confirmLinks = false },
            title = { Text(if (enable) "Enable automatic links?" else "Remove automatic links?") },
            text = { Text(if (enable) "Devices you paired directly can introduce other devices you own. They exchange names, IDs and local connection addresses. Each linked device can change the timer and exchange screen time if both opt in."
                else "This device will keep only the devices you paired manually. It will stop introducing them to one another.",
                Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = {
                confirmLinks = false
                perform { nearby.setMeshEnabled(enable) }
            }) { Text(if (enable) "Enable" else "Remove links") } },
            dismissButton = { TextButton(onClick = { confirmLinks = false }) { Text("Cancel") } })
    }
    revoking?.let { device ->
        AlertDialog(onDismissRequest = { revoking = null }, title = { Text("Revoke " + device.displayName + "?") },
            text = { Text("Removes this device and links it introduced. To add it again, pair manually. Copies on other devices remain.",
                Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { revoking = null; perform { nearby.revoke(device.id) } }) { Text("Revoke", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { revoking = null }) { Text("Cancel") } })
    }
    if (resetting) AlertDialog(
        onDismissRequest = { resetting = false },
        title = { Text("Reset pairing?") },
        text = { Text("Forget all pairings and remove this device’s ID? Timers and progress stay here. Remove the old pairing on each other device before pairing again.",
                Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { resetting = false; perform { nearby.resetPairing() } }) {
            Text("Reset pairing", color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { resetting = false }) { Text("Cancel") } })
}

@Composable
private fun StartupSetting(status: NearbyStatus, revision: Int) {
    val context = LocalContext.current
    val startup = remember(context) { NearbyStartup(context) }
    var enabled by remember(startup, revision) { mutableStateOf(startup.enabled) }
    var showResult by remember { mutableStateOf(false) }
    val label = "Start sync after restart"
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(enabled, role = Role.Switch) {
            startup.enabled = it
            enabled = it
            showResult = it
        }
        .semantics { contentDescription = label }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleMedium)
        Switch(checked = enabled, onCheckedChange = null)
    }
    Text("Reconnect to trusted devices after the first unlock or an app update.",
        style = MaterialTheme.typography.bodyMedium)
    if (!enabled) return
    val restriction = if (status.enabled && status.devices.isNotEmpty())
        remember(revision) { startup.restriction() } else null
    val message = when {
        !status.enabled -> "Turn on local sync to use this setting."
        status.devices.isEmpty() -> "Pair a device first."
        restriction == StartupRestriction.NOTIFICATIONS -> "Allow notifications for Time Left, including the Nearby devices channel."
        restriction == StartupRestriction.BATTERY -> "Android restricts background activity. Check battery settings or open Time Left after restarting."
        status.id == null -> "Setting saved. Tap Retry above to start sync now."
        else -> "Look for the sync notification. Battery restrictions or a force stop can delay sync until you open Time Left."
    }
    val result = remember { BringIntoViewRequester() }
    LaunchedEffect(showResult) {
        if (showResult) {
            result.bringIntoView()
            showResult = false
        }
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(result)) {
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (restriction != null) StartupSettingsLink(restriction, revision)
    }
}

@Composable
private fun StartupSettingsLink(restriction: StartupRestriction, revision: Int) {
    val context = LocalContext.current
    val notifications = restriction == StartupRestriction.NOTIFICATIONS
    var unavailable by remember(restriction, revision) { mutableStateOf(false) }
    TextButton(onClick = {
        val intent = if (notifications) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            unavailable = true
        } catch (_: SecurityException) {
            unavailable = true
        }
    }) { Text(if (notifications) "Notification settings" else "App settings") }
    if (unavailable) Text("Open Settings → Apps → Time Left.", style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun TrustedDevices(status: NearbyStatus, visible: Boolean, busy: Boolean, revoke: (Device) -> Unit) {
    if (status.devices.isEmpty()) return
    HorizontalDivider()
    Text("Trusted devices", style = MaterialTheme.typography.titleLarge)
    if (status.enabled && status.devices.any { !it.online }) {
        Text(if (status.bluetoothEnabled) "Changes sync when your devices reconnect over Bluetooth or Wi-Fi."
            else "Changes sync automatically when your devices share a local network again.",
            style = MaterialTheme.typography.bodySmall)
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(visible) {
        while (visible) {
            now = System.currentTimeMillis()
            delay(dev.calendarquiet.core.MINUTE)
        }
    }
    status.devices.forEach { device ->
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(device.displayName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(enabled = !busy, onClick = { revoke(device) },
                        modifier = Modifier.semantics { contentDescription = "Revoke ${device.displayName}" }) {
                        Text("Revoke", color = MaterialTheme.colorScheme.error)
                    }
                }
                Text(device.stateLabel(status.enabled), color = if (device.blocked && status.enabled)
                    MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                device.introducedBy?.let { Text("Linked through $it", style = MaterialTheme.typography.bodySmall) }
                Text(device.lastUpdate(maxOf(now, device.lastSync)), style = MaterialTheme.typography.bodySmall)
                if (!device.online) device.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun DeviceSheet(snapshot: NearbyStatus?, busy: Boolean, onClose: () -> Unit,
    content: @Composable ColumnScope.(NearbyStatus) -> Unit) {
    SettingsPanel("Nearby devices", onClose, closeLabel = "Close") {
        if (busy || snapshot == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        snapshot?.let { status ->
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) { content(status) }
        }
    }
}

@Composable
private fun PairingStep(id: String, content: @Composable ColumnScope.() -> Unit) {
    val reveal = remember { BringIntoViewRequester() }
    // The trusted list moves below the active step. Preserve manual scrolling on status refresh.
    LaunchedEffect(id) { reveal.bringIntoView() }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(reveal),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
private fun ColumnScope.PairingImage(code: String, visible: Boolean) {
    var qr by remember { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible && qr == null) {
            qr = withContext(Dispatchers.Default) {
                runCatching {
                    val pixels = PairingQr.pixels(code, 480)
                    Bitmap.createBitmap(pixels, 480, 480, Bitmap.Config.ARGB_8888).asImageBitmap()
                }.getOrNull()
            }
            failed = qr == null
        }
    }
    if (failed) Text("Couldn’t draw the QR. Copy the code below.")
    else Box(Modifier.size(230.dp).align(Alignment.CenterHorizontally), contentAlignment = Alignment.Center) {
        qr?.let { Image(it, "Pairing QR", Modifier.fillMaxSize()) } ?: CircularProgressIndicator()
    }
}
