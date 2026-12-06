package com.alliance.shieldpet.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val CreamBackground = Color(0xFFFAF7F2)
val CreamSurface = Color(0xFFF3EFE6)
val CharcoalText = Color(0xFF1F2421)
val MutedSage = Color(0xFF4A6B5D)
val AmberWarning = Color(0xFFD97706)
val SoftError = Color(0xFFB91C1C)

val BedtimeDarkBackground = Color(0xFF0F1419)
val BedtimeDarkSurface = Color(0xFF182028)
val BedtimeDarkText = Color(0xFFE6EDF3)
val BedtimeDarkSage = Color(0xFF6B9E8B)

private val WarmLightColors = lightColorScheme(
    primary = MutedSage,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE7E1),
    onPrimaryContainer = CharcoalText,
    secondary = AmberWarning,
    onSecondary = Color.White,
    background = CreamBackground,
    onBackground = CharcoalText,
    surface = CreamSurface,
    onSurface = CharcoalText,
    surfaceVariant = Color(0xFFE8E2D5),
    onSurfaceVariant = Color(0xFF4B5563),
    error = SoftError,
    onError = Color.White
)

private val BedtimeDarkColors = darkColorScheme(
    primary = BedtimeDarkSage,
    onPrimary = Color(0xFF081C15),
    primaryContainer = Color(0xFF233831),
    onPrimaryContainer = BedtimeDarkText,
    secondary = Color(0xFFF59E0B),
    onSecondary = Color(0xFF1F2421),
    background = BedtimeDarkBackground,
    onBackground = BedtimeDarkText,
    surface = BedtimeDarkSurface,
    onSurface = BedtimeDarkText,
    surfaceVariant = Color(0xFF222D38),
    onSurfaceVariant = Color(0xFF9CA3AF),
    error = Color(0xFFFCA5A5),
    onError = Color(0xFF450A0A)
)

@Composable
fun PlannerTheme(
    darkBedtimeTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkBedtimeTheme) BedtimeDarkColors else WarmLightColors,
        content = content
    )
}
