package dev.calendarquiet.ui

import android.graphics.Typeface
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.widget.Chronometer
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.MINUTE
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.calendarquiet.core.Countdown
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.countdownChronometerBase
import dev.calendarquiet.core.formatCountdown
import java.time.LocalDate

@Composable
internal fun CountdownFullScreen(timer: Countdown, boot: Int, foreground: Boolean, busy: Boolean, environmentRevision: Int,
    onClose: () -> Unit, onPauseResume: () -> Unit, onExtend: () -> Unit, onStop: () -> Unit, onExpired: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        var keepAwake by rememberSaveable { mutableStateOf(false) }
        var confirmStop by remember { mutableStateOf(false) }
        DisposableEffect(view) {
            val window = (view.parent as DialogWindowProvider).window
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
        }
        DisposableEffect(view, keepAwake, foreground, timer.isPaused) {
            view.keepScreenOn = keepAwake && foreground && !timer.isPaused
            onDispose { view.keepScreenOn = false }
        }
        BackHandler { onClose() }
        val endLabel = remember(timer, environmentRevision) {
            dayTime(timer.finishTime(System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot), LocalDate.now())
        }
        val accent = if (timer.kind == TimerKind.BREAK || timer.kind == TimerKind.LONG_BREAK) Color(0xFFF0C48C) else Color(0xFFA6E5C8)
        val muted = Color(0xFFACB9A9)
        Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color(0xFFF1F5ED)) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
                val scale = LocalDensity.current.fontScale
                val wide = maxWidth >= 480.dp * scale
                val columns = if (timer.durationMillis >= HOUR) 4.8f else 3.1f
                val clockHeight = minOf(maxWidth / columns, maxHeight * .3f).coerceIn(32.dp, 128.dp)
                val clockSp = with(LocalDensity.current) { clockHeight.toSp().value }
                val screenSwitch: @Composable () -> Unit = {
                    Row(Modifier.toggleable(keepAwake, role = Role.Switch, onValueChange = { keepAwake = it })
                        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Keep screen on", color = muted, style = MaterialTheme.typography.bodySmall)
                        Switch(keepAwake, onCheckedChange = null, colors = SwitchDefaults.colors(
                            checkedTrackColor = accent, checkedThumbColor = Color(0xFF17291A),
                            uncheckedTrackColor = Color(0xFF27372C)))
                    }
                }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onClose) { Text("Back to timers", color = muted, style = MaterialTheme.typography.labelMedium) }
                        Text(if (timer.isPaused) "PAUSED" else "TIME REMAINING", color = accent,
                            style = MaterialTheme.typography.labelMedium, letterSpacing = 1.sp)
                        if (wide) screenSwitch()
                    }
                    Spacer(Modifier.weight(1f))
                    Text(timer.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    NativeCountdown(timer, boot, foreground, environmentRevision, clockSp,
                        Modifier.fillMaxWidth().height(clockHeight * 1.35f), onExpired)
                    Text(if (timer.isPaused) "Remaining time saved" else "Ends $endLabel",
                        color = muted, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.weight(1f))
                    FlowRow(Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        if (timer.canPause) {
                            Button(onClick = onPauseResume, enabled = !busy, shape = MaterialTheme.shapes.medium,
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF17291A)),
                                modifier = Modifier.widthIn(min = 128.dp).heightIn(min = 52.dp)) {
                                Text(if (timer.isPaused) "Resume" else "Pause", fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(onClick = onExtend, enabled = !busy && timer.durationMillis + MINUTE <= 180 * MINUTE,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = accent, disabledContentColor = muted.copy(alpha = .5f)),
                                shape = MaterialTheme.shapes.medium, modifier = Modifier.heightIn(min = 52.dp)) { Text("+1 min") }
                        }
                        TextButton(onClick = { confirmStop = true }, enabled = !busy) { Text("End", color = muted) }
                    }
                    if (!wide) screenSwitch()
                }
            }
        }
        if (confirmStop) AlertDialog(onDismissRequest = { confirmStop = false }, title = { Text("End this timer?") },
            text = { Text("This session will not count as completed.") },
            confirmButton = { TextButton(onClick = { confirmStop = false; onStop() }) { Text("End timer") } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Keep going") } })
    }
}

private data class ClockBinding(val timer: Countdown, val boot: Int, val foreground: Boolean, val environmentRevision: Int)

/** Android owns the one-second text ticks; no Compose loop, service or wake lock. */
@Composable
private fun NativeCountdown(timer: Countdown, boot: Int, foreground: Boolean, environmentRevision: Int, sizeSp: Float, modifier: Modifier,
    onExpired: () -> Unit) {
    val expired by rememberUpdatedState(onExpired)
    AndroidView(factory = { context ->
        Chronometer(context).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextColor(Color(0xFFF1F5ED).toArgb())
            fontFeatureSettings = "tnum"
            setSingleLine(true)
        }
    }, modifier = modifier, onRelease = { it.stop(); it.onChronometerTickListener = null }, update = { clock ->
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        val binding = ClockBinding(timer, boot, foreground, environmentRevision)
        if (clock.tag != binding) {
            clock.tag = binding
            clock.onChronometerTickListener = null
            clock.stop()
            val remaining = timer.remaining(System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot).coerceAtLeast(0)
            clock.isCountDown = true
            clock.base = countdownChronometerBase(remaining, SystemClock.elapsedRealtime(), android.os.Build.VERSION.SDK_INT >= 36)
            if (timer.isPaused || remaining == 0L) clock.text = formatCountdown(remaining)
            var delivered = false
            clock.setOnChronometerTickListener {
                if (timer.remaining(System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot) <= 0) {
                    clock.stop()
                    clock.text = formatCountdown(0)
                    if (!delivered) { delivered = true; expired() }
                }
            }
            if (foreground && !timer.isPaused && remaining > 0) clock.start()
        }
    })
}
