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
    primary = Color(0xFF344EDE), onPrimary = Color.White,
    primaryContainer = Color(0xFFE5E9FF), onPrimaryContainer = Color(0xFF17203A),
    secondary = Color(0xFF4C5878), secondaryContainer = Color(0xFFE5E9FF), onSecondaryContainer = Color(0xFF17203A),
    tertiary = Color(0xFFA04B0F), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFE7D2), onTertiaryContainer = Color(0xFF603010),
    background = Color(0xFFF7F8FC), onBackground = Color(0xFF17203A),
    surface = Color.White, onSurface = Color(0xFF17203A), surfaceVariant = Color(0xFFE9ECF5), onSurfaceVariant = Color(0xFF576179),
    surfaceContainerLow = Color.White, surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE5E9FF), outline = Color(0xFF737F9C), outlineVariant = Color(0xFFDCE1ED),
    error = Color(0xFFB02437),
)
internal val NightColors = darkColorScheme(
    primary = Color(0xFFA9B5FF), onPrimary = Color(0xFF111739),
    primaryContainer = Color(0xFF273155), onPrimaryContainer = Color(0xFFF4F6FF),
    secondary = Color(0xFFBEC7E5), secondaryContainer = Color(0xFF273155), onSecondaryContainer = Color(0xFFF4F6FF),
    tertiary = Color(0xFFFFAC6F), onTertiary = Color(0xFF3B1A03), tertiaryContainer = Color(0xFF51331C), onTertiaryContainer = Color(0xFFFFE1C9),
    background = Color(0xFF111521), onBackground = Color(0xFFF4F6FF),
    surface = Color(0xFF1B2130), onSurface = Color(0xFFF4F6FF), surfaceVariant = Color(0xFF242B3B), onSurfaceVariant = Color(0xFFB0B8D1),
    surfaceContainerLow = Color(0xFF1B2130), surfaceContainer = Color(0xFF1B2130), surfaceContainerHigh = Color(0xFF242B3B),
    surfaceContainerHighest = Color(0xFF273155), outline = Color(0xFF8C97B5), outlineVariant = Color(0xFF30374A),
    error = Color(0xFFFFAFB4),
)
private val type = Typography(
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.8).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 25.sp, lineHeight = 30.sp, letterSpacing = (-0.5).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.35).sp, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.15).sp, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 14.sp),
)

@Composable
fun TimeLeftTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) NightColors else DayColors, typography = type,
        shapes = Shapes(extraSmall = RoundedCornerShape(12.dp), small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(20.dp)), content = content)
}
