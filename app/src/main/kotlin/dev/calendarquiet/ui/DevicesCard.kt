package dev.calendarquiet.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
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
import dev.calendarquiet.core.PairingQr
import dev.calendarquiet.quietApp
import kotlinx.coroutines.*
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
internal fun DevicesCard() {
    val context = LocalContext.current
    val nearby = context.quietApp.timers.nearby
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(nearby.status()) }
    var name by remember { mutableStateOf(status.name) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var revoking by remember { mutableStateOf<Device?>(null) }
    val visible = rememberUiStarted(context)
    LaunchedEffect(visible, status.enabled) {
        while (visible && nearby.enabled) {
            status = nearby.status()
            delay(600)
        }
    }
    fun perform(block: () -> Unit) {
        scope.launch {
            error = runCatching { withContext(Dispatchers.IO) { block() } }.isFailure
            status = nearby.status()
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
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Nearby devices", style = MaterialTheme.typography.titleMedium)
            Text("Share one timer, durations, daily goal and recent focus progress. Titles and app usage stay private. Local sync runs with an ongoing notification.",
                style = MaterialTheme.typography.bodySmall)
            Text(status.message)
            OutlinedButton(onClick = {
                val enable = !status.enabled
                perform {
                    nearby.enable(enable, connect = false)
                    if (enable) NearbyService.start(context)
                    else context.stopService(Intent(context, NearbyService::class.java))
                }
            }) { Text(if (status.enabled) "Turn off local sync" else "Turn on local sync") }
            if (status.enabled && status.id == null) {
                TextButton(onClick = { perform { NearbyService.start(context) } }) { Text("Retry") }
            }
            status.id?.let { id ->
                OutlinedTextField(name, { name = it.take(32) }, singleLine = true, label = { Text("Device name") })
                if (name != status.name) TextButton(onClick = { perform { nearby.rename(name) } }) { Text("Save name") }
                Text("Your device ID · " + id.take(10))
                val code = status.code
                val request = status.request
                when {
                    request != null -> {
                        Text("Pair with " + request.name + "? Check the other device shows " + request.id.take(10))
                        Row {
                            Button(onClick = { perform { nearby.approve(request.id) } }) { Text("Approve") }
                            TextButton(onClick = { nearby.cancel() }) { Text("Decline") }
                        }
                    }
                    code != null -> {
                        Text("Scan within two minutes on your other device, or copy this code.")
                        val qr = remember(code) {
                            Bitmap.createBitmap(PairingQr.pixels(code, 480), 480, 480, Bitmap.Config.ARGB_8888).asImageBitmap()
                        }
                        Image(qr, "Pairing QR", Modifier.size(230.dp))
                        SelectionContainer { Text(code, style = MaterialTheme.typography.bodySmall) }
                        TextButton(onClick = { nearby.cancel() }) { Text("Cancel pairing") }
                    }
                    status.joining -> TextButton(onClick = { nearby.cancel() }) { Text("Cancel request") }
                    else -> {
                        Text("Only scan a code you generated on your own device.")
                        Row {
                            TextButton(onClick = { perform { nearby.invite() } }) { Text("Show QR") }
                            TextButton(onClick = {
                                error = runCatching {
                                    photo.parentFile!!.mkdirs()
                                    camera.launch(FileProvider.getUriForFile(context, context.packageName + ".pairing", photo))
                                }.isFailure
                            }) { Text("Scan QR") }
                        }
                        OutlinedTextField(input, { input = it.take(100) }, label = { Text("Or paste pairing code") })
                        if (input.isNotBlank()) TextButton(onClick = {
                            val codeToUse = input
                            input = ""
                            perform { nearby.join(codeToUse) }
                        }) { Text("Request pairing") }
                    }
                }
            }
            if (error) Text("Couldn’t complete that step. Check your code, camera or network and try again.",
                color = MaterialTheme.colorScheme.error)
            status.devices.forEach { device ->
                HorizontalDivider()
                Text(device.name + if (device.online) " · Connected" else " · Offline")
                Text("Last sync · " + if (device.lastSync == 0L) "Never" else DateFormat.getDateTimeInstance().format(Date(device.lastSync)))
                TextButton(onClick = { revoking = device }) { Text("Revoke") }
            }
        }
    }
    revoking?.let { device ->
        AlertDialog(onDismissRequest = { revoking = null }, title = { Text("Revoke " + device.name + "?") },
            text = { Text("Stops direct sync with this device. Existing copies remain.") },
            confirmButton = { TextButton(onClick = { revoking = null; perform { nearby.revoke(device.id) } }) { Text("Revoke") } },
            dismissButton = { TextButton(onClick = { revoking = null }) { Text("Cancel") } })
    }
}
