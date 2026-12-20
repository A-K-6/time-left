package dev.calendarquiet.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Reserve the width the two captions need inside a ring at the current text size. */
internal fun Dp.fitsDial(fontScale: Float) = this >= maxOf(232.dp, 210.dp * fontScale)

/** The dial always measures the session. The separate linear plan can also include rest and spare time. */
@Composable
internal fun SessionDial(left: () -> Long, total: Long, heading: String, detail: String,
    diameter: Dp, phase: Color, colors: ColorScheme) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, diameter)
        val compact = !width.fitsDial(LocalDensity.current.fontScale)
        if (!compact) {
            Canvas(Modifier.size(width, width * .86f)) {
                val middle = Offset(size.width / 2, size.width / 2)
                val thickness = 7.dp.toPx()
                val radius = middle.x - thickness
                val origin = Offset(thickness, thickness)
                val bounds = androidx.compose.ui.geometry.Size(radius * 2, radius * 2)
                val line = Stroke(thickness, cap = StrokeCap.Round)
                drawArc(colors.outlineVariant, 135f, 270f, false, origin, bounds, style = line)
                val remaining = (left().toFloat() / total).coerceIn(0f, 1f)
                drawArc(phase, 135f, 270f * remaining, false, origin, bounds, style = line)
                for (i in 0..60) rotate(-135f + i * 4.5f, middle) {
                    val major = i % 5 == 0
                    val top = Offset(middle.x, thickness + 8.dp.toPx())
                    drawLine(if (major) colors.outline else colors.outlineVariant, top,
                        top + Offset(0f, (if (major) 9.dp else 4.dp).toPx()), 1.5.dp.toPx(), StrokeCap.Round)
                }
                rotate(-135f + remaining * 270f, middle) {
                    val marker = Offset(middle.x, thickness)
                    drawCircle(phase, thickness, marker)
                    drawCircle(colors.surface, thickness * .48f, marker)
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = if (compact) Modifier else Modifier.padding(top = width * .10f)) {
            val label = if (compact) Modifier else Modifier.width(width * .65f)
            if (heading.isNotEmpty()) Text(heading, label, style = MaterialTheme.typography.labelLarge,
                color = phase, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            CountdownDigits(left, colors.onSurface, if (compact) width else width * .82f)
            Text(detail, label, style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}
