package dev.calendarquiet.ui

import android.os.SystemClock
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.calendarquiet.core.TimerKind
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.calendarquiet.core.Countdown
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.SessionPlan
import java.time.LocalDate

@Composable
internal fun CountdownFullScreen(timer: Countdown, boot: Int, foreground: Boolean, busy: Boolean, environmentRevision: Int,
    lifecycle: androidx.lifecycle.Lifecycle, plan: SessionPlan?, onClose: () -> Unit, onPauseResume: () -> Unit, onExtend: () -> Unit, onStop: () -> Unit, onExpired: () -> Unit) {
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
        val accent = if (timer.kind == TimerKind.BREAK || timer.kind == TimerKind.LONG_BREAK) NightColors.tertiary else NightColors.primary
        val muted = NightColors.onSurfaceVariant
        Surface(Modifier.fillMaxSize(), color = NightColors.background, contentColor = NightColors.onSurface) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
                val scale = LocalDensity.current.fontScale
                val wide = maxWidth >= 480.dp * scale
                val columns = if (timer.durationMillis >= HOUR) 4.8f else 3.1f
                val clockHeight = minOf(maxWidth / columns, maxHeight * .3f).coerceIn(32.dp, 128.dp)
                val screenSwitch: @Composable () -> Unit = {
                    Row(Modifier.toggleable(keepAwake, role = Role.Switch, onValueChange = { keepAwake = it })
                        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Keep screen on", color = muted, style = MaterialTheme.typography.bodySmall)
                        Switch(keepAwake, onCheckedChange = null, colors = SwitchDefaults.colors(
                            checkedTrackColor = accent, checkedThumbColor = NightColors.onPrimary,
                            uncheckedTrackColor = NightColors.surfaceVariant))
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
                    val left = rememberRemaining(timer, boot, lifecycle, foreground, onExpired)
                    Box(Modifier.fillMaxWidth().height(clockHeight * 1.35f), contentAlignment = Alignment.Center) {
                        CountdownDigits({ left.longValue }, NightColors.onSurface, clockHeight * 2.75f)
                    }
                    Text(if (timer.isPaused) "Remaining time saved" else "Ends $endLabel",
                        color = muted, style = MaterialTheme.typography.bodyMedium)
                    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SessionRail({ left.longValue }, timer.durationMillis, plan, accent, NightColors)
                        plan?.let {
                            Text(it.summary, color = if ((it.spare ?: 0) < 0) NightColors.tertiary else muted,
                                style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    FlowRow(Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        itemVerticalAlignment = Alignment.CenterVertically) {
                        if (timer.canPause) {
                            Button(onClick = onPauseResume, enabled = !busy, shape = MaterialTheme.shapes.medium,
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = NightColors.onPrimary),
                                modifier = Modifier.widthIn(min = 128.dp).heightIn(min = 52.dp)) {
                                Text(if (timer.isPaused) "Resume" else "Pause", fontWeight = FontWeight.Medium)
                            }
                            OutlinedButton(onClick = onExtend, enabled = !busy && timer.canExtendBy(1),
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
