package dev.calendarquiet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.calendarquiet.R

@Composable
internal fun Segments(labels: List<String>, index: Int, modifier: Modifier = Modifier,
    enabled: Boolean = true, accent: Color = MaterialTheme.colorScheme.primary, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.selectableGroup().height(IntrinsicSize.Min)
        .background(colors.surfaceVariant, MaterialTheme.shapes.medium).padding(4.dp)) {
        labels.forEachIndexed { i, label ->
            val selected = index == i
            Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.small)
                .background(if (selected) colors.surface else Color.Transparent)
                .then(if (selected) Modifier.border(1.5.dp, accent, MaterialTheme.shapes.small) else Modifier)
                .selectable(selected, enabled = enabled, role = Role.Tab) { select(i) }
                .padding(horizontal = 4.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                    maxLines = if (labels.size == 2) 1 else 2, autoSize = TextAutoSize.StepBased(12.sp, 14.sp),
                    color = if (selected) accent else colors.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

private data class Destination(val page: Int, val title: String, val icon: Int)
private val destinations = listOf(
    Destination(0, "Timer", R.drawable.ic_timer), Destination(1, "Calendar", R.drawable.ic_calendar_outline),
    Destination(5, "Progress", R.drawable.ic_progress_outline), Destination(2, "Rules", R.drawable.ic_rules_outline),
    Destination(4, "Setup", R.drawable.ic_settings_outline)
)

@Composable
internal fun Navigation(page: Int, rail: Boolean, update: Boolean, open: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val smallest = with(density) { 10.dp.toSp() }
    val largest = with(density) { 12.sp.toDp().coerceIn(10.dp, 14.dp).toSp() }
    @Composable fun item(destination: Destination, modifier: Modifier) {
        val selected = page == destination.page || page == 3 && destination.page == 2
        val ink = if (selected) colors.primary else colors.onSurfaceVariant
        val badge = update && destination.page == 4
        Column(modifier.selectable(selected, role = Role.Tab) { open(destination.page) }
            .padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
            Box(Modifier.size(46.dp, 30.dp)
                .background(if (selected) colors.primaryContainer else Color.Transparent, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(destination.icon), if (badge) "Setup, update available" else null,
                    Modifier.size(22.dp), tint = ink)
                if (badge) Spacer(Modifier.size(8.dp).align(Alignment.TopEnd).background(colors.error, CircleShape))
            }
            Text(destination.title, Modifier.padding(horizontal = 3.dp), color = ink, maxLines = 1, style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                autoSize = TextAutoSize.StepBased(smallest, largest))
        }
    }
    if (rail) {
        Column(Modifier.fillMaxHeight().background(colors.surface).safeDrawingPadding().width(92.dp)
            .selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            destinations.forEach { item(it, Modifier.fillMaxWidth()) }
        }
    } else {
        Column(Modifier.background(colors.surface).navigationBarsPadding()) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                destinations.forEach { item(it, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
internal fun GoalTrack(completed: Int, target: Int) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(target) { index ->
            Spacer(Modifier.weight(1f).fillMaxHeight()
                .background(if (index < completed) colors.primary else colors.outlineVariant, CircleShape))
        }
    }
}

@Composable
internal fun PhaseAction(label: String, enabled: Boolean, modifier: Modifier, showPause: Boolean = false,
    accent: Color = MaterialTheme.colorScheme.primary, ink: Color = MaterialTheme.colorScheme.onPrimary, action: () -> Unit) {
    Button(onClick = action, enabled = enabled, modifier = modifier.heightIn(min = 56.dp),
        shape = MaterialTheme.shapes.large, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = ink)) {
        Icon(painterResource(if (showPause) R.drawable.ic_pause else R.drawable.ic_start), null, Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

/** Preference panels keep their close action reachable while the body scrolls or the keyboard opens. */
@Composable
internal fun SettingsPanel(title: String, onClose: () -> Unit, closeLabel: String = "Done",
    content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.imePadding().padding(12.dp).widthIn(max = 520.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.large) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                        autoSize = TextAutoSize.StepBased(14.sp, 20.sp), maxLines = 2)
                    TextButton(onClick = onClose) { Text(closeLabel) }
                }
                HorizontalDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), content = content)
            }
        }
    }
}
