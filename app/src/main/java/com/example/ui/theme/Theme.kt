package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.model.OxyThemeMode

val LocalOxyPalette = staticCompositionLocalOf { DarkOxyPalette }

private fun buildColorScheme(palette: OxyPalette) = if (palette.isLight) {
    lightColorScheme(
        primary = palette.accentCta,
        onPrimary = palette.onAccentCta,
        primaryContainer = palette.surfaceHigh,
        onPrimaryContainer = palette.textPrimary,
        secondary = palette.green,
        onSecondary = Color.White,
        secondaryContainer = palette.greenSoft,
        onSecondaryContainer = palette.green,
        tertiary = palette.blue,
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFE0ECFF),
        onTertiaryContainer = palette.blue,
        background = palette.bg,
        onBackground = palette.textPrimary,
        surface = palette.sidebarBg,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.composerBg,
        onSurfaceVariant = palette.textSecondary,
        surfaceContainerLowest = palette.codeBg,
        surfaceContainerLow = palette.sidebarBg,
        surfaceContainer = palette.bg,
        surfaceContainerHigh = palette.composerBg,
        outline = palette.border,
        outlineVariant = palette.borderSubtle,
        error = palette.red,
        onError = Color.White,
        errorContainer = palette.redContainer,
        onErrorContainer = palette.red
    )
} else {
    darkColorScheme(
        primary = palette.accentCta,
        onPrimary = palette.onAccentCta,
        primaryContainer = palette.surfaceHigh,
        onPrimaryContainer = palette.textPrimary,
        secondary = palette.green,
        onSecondary = Color.White,
        secondaryContainer = palette.greenSoft,
        onSecondaryContainer = palette.green,
        tertiary = palette.blue,
        onTertiary = Color.Black,
        tertiaryContainer = Color(0xFF1E2B3A),
        onTertiaryContainer = palette.blue,
        background = palette.bg,
        onBackground = palette.textPrimary,
        surface = palette.sidebarBg,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.composerBg,
        onSurfaceVariant = palette.textSecondary,
        surfaceContainerLowest = palette.codeBg,
        surfaceContainerLow = palette.sidebarBg,
        surfaceContainer = palette.bg,
        surfaceContainerHigh = palette.composerBg,
        outline = palette.border,
        outlineVariant = palette.borderSubtle,
        error = palette.red,
        onError = Color.White,
        errorContainer = palette.redContainer,
        onErrorContainer = Color(0xFFFCA5A5)
    )
}

private val OxyShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

object OxyTheme {
    val palette: OxyPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalOxyPalette.current
}

@Composable
fun OxyTheme(
    themeMode: OxyThemeMode = OxyThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val activePalette = when (themeMode) {
        OxyThemeMode.DARK -> DarkOxyPalette
        OxyThemeMode.OLED_BLACK -> OledOxyPalette
        OxyThemeMode.LIGHT -> LightOxyPalette
    }
    CompositionLocalProvider(LocalOxyPalette provides activePalette) {
        MaterialTheme(
            colorScheme = buildColorScheme(activePalette),
            typography = OxyTypography,
            shapes = OxyShapes,
            content = content
        )
    }
}
