package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val ScxDarkColorScheme = darkColorScheme(
    primary = NeonCyan,
    onPrimary = ObsidianBg,
    primaryContainer = NeonCyanDim,
    onPrimaryContainer = NeonCyan,
    secondary = NeonEmerald,
    onSecondary = ObsidianBg,
    secondaryContainer = NeonEmeraldDim,
    onSecondaryContainer = NeonEmerald,
    tertiary = NeonViolet,
    onTertiary = Color.White,
    error = NeonCrimson,
    onError = Color.White,
    errorContainer = NeonCrimsonDim,
    onErrorContainer = NeonCrimson,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = ConsoleSurface,
    onSurface = TextPrimary,
    surfaceVariant = ElevatedSurface,
    onSurfaceVariant = TextSecondary,
    outline = BorderSubtle,
    outlineVariant = ConsoleHeaderBg
)

@Composable
fun ScxTermuxTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = ScxDarkColorScheme,
        typography = ScxTypography,
        content = content
    )
}
