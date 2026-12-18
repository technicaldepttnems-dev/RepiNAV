package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkCockpitScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = OnElectricCyan,
    primaryContainer = ElectricCyanContainer,
    onPrimaryContainer = ElectricCyan,
    secondary = EmeraldPulse,
    onSecondary = OnEmerald,
    secondaryContainer = EmeraldContainer,
    onSecondaryContainer = EmeraldPulse,
    tertiary = SignalAmber,
    onTertiary = OnSignalAmber,
    tertiaryContainer = SignalAmberContainer,
    onTertiaryContainer = SignalAmber,
    error = AlertRed,
    onError = Color.White,
    errorContainer = AlertRedContainer,
    onErrorContainer = AlertRed,
    background = ObsidianBg,
    onBackground = TextPrimaryDark,
    surface = CockpitSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = CockpitSurfaceHigh,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLow = CockpitSurface,
    surfaceContainer = CockpitSurfaceHigh,
    surfaceContainerHigh = CockpitSurfaceHighest,
    outline = CockpitOutline,
    outlineVariant = Color(0xFF1F2B38)
)

private val DaylightLightScheme = lightColorScheme(
    primary = DeepCyan,
    onPrimary = Color.White,
    primaryContainer = DeepCyanContainer,
    onPrimaryContainer = Color(0xFF002026),
    secondary = DeepEmerald,
    onSecondary = Color.White,
    secondaryContainer = DeepEmeraldContainer,
    onSecondaryContainer = Color(0xFF00210F),
    tertiary = DeepAmber,
    onTertiary = Color.White,
    tertiaryContainer = DeepAmberContainer,
    onTertiaryContainer = Color(0xFF281600),
    error = Color(0xFFC62828),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = DaylightBg,
    onBackground = TextPrimaryLight,
    surface = DaylightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = DaylightSurfaceHigh,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLow = DaylightSurface,
    surfaceContainer = DaylightSurfaceHigh,
    surfaceContainerHigh = Color(0xFFDCE7F0),
    outline = DaylightOutline,
    outlineVariant = Color(0xFFD9E3EC)
)

val RepiNavShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun RepiNavTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkCockpitScheme else DaylightLightScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = RepiNavShapes,
        content = content
    )
}
