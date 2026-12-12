package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val PianoStudioDarkColorScheme = darkColorScheme(
    primary = MuseBlue,
    onPrimary = StudioTextPrimary,
    primaryContainer = MuseBlueContainer,
    onPrimaryContainer = MuseBlueBright,
    secondary = ChampagneGold,
    onSecondary = StudioBg,
    secondaryContainer = ChampagneGoldContainer,
    onSecondaryContainer = ChampagneGoldBright,
    tertiary = AccentIceBlue,
    onTertiary = StudioBg,
    background = StudioBg,
    onBackground = StudioTextPrimary,
    surface = StudioSurface,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = StudioTextSecondary,
    surfaceContainerLowest = StudioBg,
    surfaceContainerLow = StudioSurface,
    surfaceContainer = StudioSurfaceElevated,
    surfaceContainerHigh = StudioSurfaceHighest,
    outline = StudioBorder,
    outlineVariant = StudioBorder.copy(alpha = 0.55f),
    error = StudioError,
    onError = StudioBg
)

val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PianoStudioTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = PianoStudioDarkColorScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content
    )
}
