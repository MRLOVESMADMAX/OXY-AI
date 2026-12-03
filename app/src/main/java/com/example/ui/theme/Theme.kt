package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val ChatGptDarkColorScheme = darkColorScheme(
    primary = ChatGptWhite,
    onPrimary = ChatGptOnWhite,
    primaryContainer = ChatGptSurfaceHigh,
    onPrimaryContainer = ChatGptTextPrimary,
    secondary = ChatGptGreen,
    onSecondary = ChatGptWhite,
    secondaryContainer = ChatGptGreenSoft,
    onSecondaryContainer = ChatGptGreen,
    tertiary = ChatGptBlue,
    onTertiary = ChatGptOnWhite,
    tertiaryContainer = Color(0xFF1E2B3A),
    onTertiaryContainer = ChatGptBlue,
    background = ChatGptBg,
    onBackground = ChatGptTextPrimary,
    surface = ChatGptSidebarBg,
    onSurface = ChatGptTextPrimary,
    surfaceVariant = ChatGptComposerBg,
    onSurfaceVariant = ChatGptTextSecondary,
    surfaceContainerLowest = ChatGptCodeBg,
    surfaceContainerLow = ChatGptSidebarBg,
    surfaceContainer = ChatGptBg,
    surfaceContainerHigh = ChatGptComposerBg,
    outline = ChatGptBorder,
    outlineVariant = ChatGptBorderSubtle,
    error = ChatGptRed,
    onError = ChatGptWhite,
    errorContainer = ChatGptRedContainer,
    onErrorContainer = Color(0xFFFCA5A5),
)

private val OxyShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun OxyTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = ChatGptDarkColorScheme,
        typography = OxyTypography,
        shapes = OxyShapes,
        content = content
    )
}
