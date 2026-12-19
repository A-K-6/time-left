package dev.calendarquiet.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.calendarquiet.NearbyService
import dev.calendarquiet.core.Device
import dev.calendarquiet.core.NearbyStatus
import dev.calendarquiet.core.PairingQr
import dev.calendarquiet.quietApp
import kotlinx.coroutines.*
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
internal fun DevicesDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val nearby = context.quietApp.timers.nearby
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<NearbyStatus?>(null) }
    var busy by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var revoking by remember { mutableStateOf<Device?>(null) }
    val visible = rememberUiStarted(context)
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
                error = withContext(Dispatchers.IO) { runCatching(block).isFailure }
                snapshot = withContext(Dispatchers.IO) { nearby.status() }
            } finally { busy = false }
        }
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
    DeviceSheet(snapshot, busy, onClose) { status ->
        var name by remember(status.name) { mutableStateOf(status.name) }
        Text("Sync timers, presets, goals and recent progress on your local network. Titles and app usage stay private. Sync uses an ongoing notification.",
            style = MaterialTheme.typography.bodyMedium)
        Text(status.message)
        OutlinedButton(enabled = !busy, onClick = {
            val enable = !status.enabled
            perform {
                nearby.enable(enable, connect = false)
                if (enable) NearbyService.start(context)
                else context.stopService(Intent(context, NearbyService::class.java))
            }
        }) { Text(if (status.enabled) "Turn off local sync" else "Turn on local sync") }
        if (status.enabled && status.id == null) {
            TextButton(enabled = !busy, onClick = { perform { NearbyService.start(context) } }) { Text("Retry") }
        }
        status.devices.forEach { device ->
            HorizontalDivider()
            Text(device.name, style = MaterialTheme.typography.titleMedium)
            Text(when {
                !status.enabled -> "Sync off"
                device.online -> "Connected"
                else -> "Not connected"
            }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Last sync · " + if (device.lastSync == 0L) "Never" else DateFormat.getDateTimeInstance().format(Date(device.lastSync)),
                style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !busy, onClick = { revoking = device }) { Text("Revoke", color = MaterialTheme.colorScheme.error) }
        }
        status.id?.let { id ->
            HorizontalDivider()
            OutlinedTextField(name, { name = it.take(32) }, singleLine = true, label = { Text("Device name") })
            if (name != status.name) TextButton(enabled = !busy, onClick = { perform { nearby.rename(name) } }) { Text("Save name") }
            Text("Your device ID · " + id.take(10))
            val code = status.code
            val request = status.request
            when {
                request != null -> {
                    Text("Pairing request", style = MaterialTheme.typography.titleMedium)
                    Text(request.name)
                    Text("Check the ID on your other device · " + request.id.take(10))
                    FlowRow {
                        Button(enabled = !busy, onClick = { perform { nearby.approve(request.id) } }) { Text("Approve") }
                        TextButton(enabled = !busy, onClick = { perform { nearby.cancel() } }) { Text("Decline") }
                    }
                }
                code != null -> {
                    Text("Scan within two minutes on your other device, or copy this code.")
                    key(code) { PairingImage(code, visible) }
                    SelectionContainer { Text(code, style = MaterialTheme.typography.bodySmall) }
                    TextButton(enabled = !busy, onClick = { perform { nearby.cancel() } }) { Text("Cancel pairing") }
                }
                status.joining -> TextButton(enabled = !busy, onClick = { perform { nearby.cancel() } }) { Text("Cancel request") }
                else -> {
                    Text("Only scan a code you generated on your own device.")
                    FlowRow {
                        TextButton(enabled = !busy, onClick = { perform { nearby.invite() } }) { Text("Show QR") }
                        TextButton(enabled = !busy, onClick = {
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
                        input = ""
                        perform { nearby.join(codeToUse) }
                    }) { Text("Request pairing") }
                }
            }
        }
        if (error) Text("Couldn’t complete that step. Check your code, camera or network and try again.",
            color = MaterialTheme.colorScheme.error)
    }
    revoking?.let { device ->
        AlertDialog(onDismissRequest = { revoking = null }, title = { Text("Revoke " + device.name + "?") },
            text = { Text("Stops direct sync with this device. Existing copies remain.") },
            confirmButton = { TextButton(onClick = { revoking = null; perform { nearby.revoke(device.id) } }) { Text("Revoke") } },
            dismissButton = { TextButton(onClick = { revoking = null }) { Text("Cancel") } })
    }
}

@Composable
private fun DeviceSheet(snapshot: NearbyStatus?, busy: Boolean, onClose: () -> Unit,
    content: @Composable ColumnScope.(NearbyStatus) -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(12.dp).widthIn(max = 520.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large) {
            Column(Modifier.imePadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Nearby devices", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onClose) { Text("Close") }
                }
                if (busy || snapshot == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                snapshot?.let { status ->
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        content(status)
                    }
                }
            }
        }
    }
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
