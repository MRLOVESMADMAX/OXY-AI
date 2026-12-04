package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class OxyPalette(
    val bg: Color,
    val sidebarBg: Color,
    val surface: Color,
    val composerBg: Color,
    val surfaceHigh: Color,
    val border: Color,
    val borderSubtle: Color,
    val accentCta: Color,
    val onAccentCta: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val codeBg: Color,
    val codeHeader: Color,
    val green: Color,
    val greenSoft: Color,
    val blue: Color,
    val amber: Color,
    val red: Color,
    val redContainer: Color,
    val isLight: Boolean
)

val DarkOxyPalette = OxyPalette(
    bg = Color(0xFF212121),
    sidebarBg = Color(0xFF171717),
    surface = Color(0xFF2A2A2A),
    composerBg = Color(0xFF2F2F2F),
    surfaceHigh = Color(0xFF383838),
    border = Color(0xFF363636),
    borderSubtle = Color(0xFF2C2C2C),
    accentCta = Color(0xFFFFFFFF),
    onAccentCta = Color(0xFF0D0D0D),
    textPrimary = Color(0xFFECECEC),
    textSecondary = Color(0xFF9B9B9B),
    textTertiary = Color(0xFF737373),
    codeBg = Color(0xFF0D0D0D),
    codeHeader = Color(0xFF2F2F2F),
    green = Color(0xFF10A37F),
    greenSoft = Color(0xFF15382E),
    blue = Color(0xFF60A5FA),
    amber = Color(0xFFF59E0B),
    red = Color(0xFFEF4444),
    redContainer = Color(0xFF3A1A1A),
    isLight = false
)

val OledOxyPalette = DarkOxyPalette.copy(
    bg = Color(0xFF000000),
    sidebarBg = Color(0xFF080808),
    surface = Color(0xFF121212),
    composerBg = Color(0xFF161616),
    surfaceHigh = Color(0xFF202020),
    border = Color(0xFF262626),
    borderSubtle = Color(0xFF1C1C1C),
    codeBg = Color(0xFF060606),
    codeHeader = Color(0xFF181818),
    isLight = false
)

val LightOxyPalette = OxyPalette(
    bg = Color(0xFFFFFFFF),
    sidebarBg = Color(0xFFF9F9F9),
    surface = Color(0xFFF3F4F6),
    composerBg = Color(0xFFF4F4F4),
    surfaceHigh = Color(0xFFE5E7EB),
    border = Color(0xFFD9DCE0),
    borderSubtle = Color(0xFFEAECEF),
    accentCta = Color(0xFF0D0D0D),
    onAccentCta = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF0D0D0D),
    textSecondary = Color(0xFF5D636D),
    textTertiary = Color(0xFF8E95A0),
    codeBg = Color(0xFF111318),
    codeHeader = Color(0xFF1E222A),
    green = Color(0xFF10A37F),
    greenSoft = Color(0xFFE3F5EF),
    blue = Color(0xFF2563EB),
    amber = Color(0xFFD97706),
    red = Color(0xFFDC2626),
    redContainer = Color(0xFFFEE2E2),
    isLight = true
)

// Static compatibility constants (Charcoal Dark baseline)
val ChatGptBg = DarkOxyPalette.bg
val ChatGptSidebarBg = DarkOxyPalette.sidebarBg
val ChatGptSurface = DarkOxyPalette.surface
val ChatGptComposerBg = DarkOxyPalette.composerBg
val ChatGptSurfaceHigh = DarkOxyPalette.surfaceHigh
val ChatGptBorder = DarkOxyPalette.border
val ChatGptBorderSubtle = DarkOxyPalette.borderSubtle

val ChatGptWhite = DarkOxyPalette.accentCta
val ChatGptOnWhite = DarkOxyPalette.onAccentCta
val ChatGptTextPrimary = DarkOxyPalette.textPrimary
val ChatGptTextSecondary = DarkOxyPalette.textSecondary
val ChatGptTextTertiary = DarkOxyPalette.textTertiary

val ChatGptCodeBg = DarkOxyPalette.codeBg
val ChatGptCodeHeader = DarkOxyPalette.codeHeader

val ChatGptGreen = DarkOxyPalette.green
val ChatGptGreenSoft = DarkOxyPalette.greenSoft
val ChatGptBlue = DarkOxyPalette.blue
val ChatGptAmber = DarkOxyPalette.amber
val ChatGptRed = DarkOxyPalette.red
val ChatGptRedContainer = DarkOxyPalette.redContainer

val OxyObsidianBg = ChatGptBg
val OxyObsidianSurface = ChatGptSidebarBg
val OxyObsidianElevated = ChatGptComposerBg
val OxyObsidianCardHigh = ChatGptSurfaceHigh
val OxyOutlineSubtle = ChatGptBorderSubtle
val OxyOutlineStrong = ChatGptBorder
val OxyCyan = ChatGptWhite
val OxyCyanMuted = ChatGptTextSecondary
val OxyCyanContainer = ChatGptSurfaceHigh
val OxyOnCyan = ChatGptOnWhite
val OxyTeal = ChatGptGreen
val OxyTealContainer = ChatGptGreenSoft
val OxyOnTeal = ChatGptWhite
val OxyIndigo = ChatGptBlue
val OxyIndigoContainer = Color(0xFF1E2B3A)
val OxyOnIndigo = ChatGptWhite
val OxyAmber = ChatGptAmber
val OxyCoralError = ChatGptRed
val OxyCoralContainer = ChatGptRedContainer
val OxyOnCoral = ChatGptWhite
val OxyTextPrimary = ChatGptTextPrimary
val OxyTextSecondary = ChatGptTextSecondary
val OxyTextTertiary = ChatGptTextTertiary
val OxyUserBubbleBg = ChatGptComposerBg
val OxyAssistantBubbleBg = ChatGptBg
val OxyCodeBg = ChatGptCodeBg
val OxyCodeHeaderBg = ChatGptCodeHeader
