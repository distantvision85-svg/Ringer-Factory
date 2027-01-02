package com.distantvision.ringerfactory.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Dark-studio Material 3 palette tokens (obsidian surfaces, forged-amber accents, cyan playhead, coral record). */
val StudioObsidian = Color(0xFF0E1014)
val StudioSurface = Color(0xFF171B22)
val StudioPanel = Color(0xFF202631)
val StudioOutline = Color(0xFF2E3746)
val ForgedAmber = Color(0xFFF59E0B)
val ForgedAmberDark = Color(0xFFB45309)
val SignalCyan = Color(0xFF22D3EE)
val RecordCoral = Color(0xFFF43F5E)
val StudioTextPrimary = Color(0xFFF3F4F6)
val StudioTextMuted = Color(0xFF9CA3AF)

private val RingerFactoryColorScheme = darkColorScheme(
    primary = ForgedAmber,
    onPrimary = Color(0xFF111318),
    primaryContainer = Color(0xFF3A2708),
    onPrimaryContainer = Color(0xFFFDE68A),
    secondary = SignalCyan,
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF0E3A46),
    onSecondaryContainer = Color(0xFFA5F3FC),
    tertiary = RecordCoral,
    onTertiary = Color.White,
    background = StudioObsidian,
    onBackground = StudioTextPrimary,
    surface = StudioSurface,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioPanel,
    onSurfaceVariant = StudioTextMuted,
    outline = StudioOutline
)

private val RingerFactoryTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp
    )
)

/** Applies Ringer-Factory's dark studio color scheme and monospace-accented typography. */
@Composable
fun RingerFactoryTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = RingerFactoryColorScheme,
        typography = RingerFactoryTypography,
        content = content
    )
}
