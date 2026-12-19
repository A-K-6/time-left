package dev.calendarquiet.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val DayColors = lightColorScheme(
    primary = Color(0xFF12634E), onPrimary = Color.White,
    primaryContainer = Color(0xFFE2F2E9), onPrimaryContainer = Color(0xFF152F29),
    secondary = Color(0xFF486359), secondaryContainer = Color(0xFFE2F2E9), onSecondaryContainer = Color(0xFF152F29),
    tertiary = Color(0xFF855824), onTertiary = Color.White, tertiaryContainer = Color(0xFFF9E8D0), onTertiaryContainer = Color(0xFF553710),
    background = Color(0xFFF5F8F5), onBackground = Color(0xFF152F29),
    surface = Color.White, onSurface = Color(0xFF152F29), surfaceVariant = Color(0xFFEAF1EC), onSurfaceVariant = Color(0xFF576D65),
    surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFEAF1EC), surfaceContainerHigh = Color(0xFFF5F8F5),
    surfaceContainerHighest = Color(0xFFE2F2E9), outline = Color(0xFF788E84), outlineVariant = Color(0xFFDAE5DF),
    error = Color(0xFF9F302A),
)
private val NightColors = darkColorScheme(
    primary = Color(0xFFA6E5C8), onPrimary = Color(0xFF103A2B),
    primaryContainer = Color(0xFF2F4439), onPrimaryContainer = Color(0xFFEEF2E6),
    secondary = Color(0xFFB9CBBF), secondaryContainer = Color(0xFF2F4439), onSecondaryContainer = Color(0xFFEEF2E6),
    tertiary = Color(0xFFF0C48C), onTertiary = Color(0xFF462C0A), tertiaryContainer = Color(0xFF533D24), onTertiaryContainer = Color(0xFFFFE3BC),
    background = Color(0xFF111A15), onBackground = Color(0xFFEEF2E6),
    surface = Color(0xFF1B281F), onSurface = Color(0xFFEEF2E6), surfaceVariant = Color(0xFF23352B), onSurfaceVariant = Color(0xFFACB9A9),
    surfaceContainerLow = Color(0xFF1B281F), surfaceContainer = Color(0xFF1B281F), surfaceContainerHigh = Color(0xFF23352B),
    surfaceContainerHighest = Color(0xFF2F4439), outline = Color(0xFF83988C), outlineVariant = Color(0xFF344B40),
    error = Color(0xFFFFB4AB),
)
private val type = Typography(
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.8).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.5).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 14.sp),
)

@Composable
fun TimeLeftTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) NightColors else DayColors, typography = type,
        shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(12.dp)), content = content)
}
