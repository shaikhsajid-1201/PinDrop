package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val PinDropLightColorScheme = lightColorScheme(
    primary = StudioCrimson,
    onPrimary = Color.White,
    primaryContainer = StudioCrimsonContainer,
    onPrimaryContainer = StudioOnCrimsonContainer,
    secondary = StudioInk,
    onSecondary = Color.White,
    secondaryContainer = StudioSurfaceMuted,
    onSecondaryContainer = StudioInk,
    tertiary = StudioSuccess,
    onTertiary = Color.White,
    tertiaryContainer = StudioSuccessContainer,
    onTertiaryContainer = StudioSuccess,
    background = StudioCanvas,
    onBackground = StudioInk,
    surface = StudioSurface,
    onSurface = StudioInk,
    surfaceVariant = StudioSurfaceMuted,
    onSurfaceVariant = StudioInkSecondary,
    surfaceContainerLowest = StudioSurface,
    surfaceContainerLow = StudioCanvas,
    surfaceContainer = StudioSurfaceMuted,
    surfaceContainerHigh = StudioSurfaceHigh,
    outline = StudioOutlineStrong,
    outlineVariant = StudioOutline,
    error = StudioError,
    onError = Color.White,
    errorContainer = StudioErrorContainer,
    onErrorContainer = StudioError,
)

private val PinDropDarkColorScheme = darkColorScheme(
    primary = DarkCrimson,
    onPrimary = Color.White,
    primaryContainer = DarkCrimsonContainer,
    onPrimaryContainer = DarkOnCrimsonContainer,
    secondary = DarkInk,
    onSecondary = DarkCanvas,
    secondaryContainer = DarkSurfaceMuted,
    onSecondaryContainer = DarkInk,
    tertiary = StudioSuccess,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF0E3330),
    onTertiaryContainer = Color(0xFF99F6E4),
    background = DarkCanvas,
    onBackground = DarkInk,
    surface = DarkSurface,
    onSurface = DarkInk,
    surfaceVariant = DarkSurfaceMuted,
    onSurfaceVariant = DarkInkSecondary,
    surfaceContainerLowest = DarkCanvas,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurfaceMuted,
    surfaceContainerHigh = Color(0xFF2B2B32),
    outline = Color(0xFF44444F),
    outlineVariant = DarkOutline,
)

val PinDropShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun PinDropTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    // Keep intentional crisp light studio & crimson brand palette (bypass dynamic color)
    val colorScheme = if (darkTheme) PinDropDarkColorScheme else PinDropLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = PinDropTypography,
        shapes = PinDropShapes,
        content = content,
    )
}
