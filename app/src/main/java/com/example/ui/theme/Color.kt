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
    val isLight: Boolean,
    val geminiBlue: Color = Color(0xFF8AB4F8),
    val geminiCyan: Color = Color(0xFF78D9EC),
    val geminiViolet: Color = Color(0xFFC58AF9),
    val geminiSurface: Color = Color(0xFF1A2332),
    val glassFill: Color = Color(0xD61B1C1E),
    val glassFillElevated: Color = Color(0xE6222326),
    val glassSpecularTop: Color = Color(0x26FFFFFF),
    val glassSpecularBottom: Color = Color(0x0AFFFFFF),
    val glassBorder: Color = Color(0x1FFFFFFF)
)

// Authentic Gemini Android + ChatGPT dark neutral charcoal palette (zero muddy purple/neon tint)
val DarkOxyPalette = OxyPalette(
    bg = Color(0xFF131314),
    sidebarBg = Color(0xFF0E0E10),
    surface = Color(0xFF1E1F20),
    composerBg = Color(0xFF1E1F20),
    surfaceHigh = Color(0xFF282A2C),
    border = Color(0xFF333538),
    borderSubtle = Color(0xFF26272A),
    accentCta = Color(0xFFFFFFFF),
    onAccentCta = Color(0xFF131314),
    textPrimary = Color(0xFFE8EAED),
    textSecondary = Color(0xFF9AA0A6),
    textTertiary = Color(0xFF6E7379),
    codeBg = Color(0xFF0D0E10),
    codeHeader = Color(0xFF1E1F22),
    green = Color(0xFF10A37F),
    greenSoft = Color(0xFF112922),
    blue = Color(0xFF8AB4F8),
    amber = Color(0xFFFBBF24),
    red = Color(0xFFF28B82),
    redContainer = Color(0xFF331B1B),
    isLight = false,
    geminiBlue = Color(0xFF8AB4F8),
    geminiCyan = Color(0xFF78D9EC),
    geminiViolet = Color(0xFFC58AF9),
    geminiSurface = Color(0xFF1A222E),
    glassFill = Color(0xD41B1C1E),
    glassFillElevated = Color(0xE6232427),
    glassSpecularTop = Color(0x26FFFFFF),
    glassSpecularBottom = Color(0x08FFFFFF),
    glassBorder = Color(0x1EFFFFFF)
)

val OledOxyPalette = DarkOxyPalette.copy(
    bg = Color(0xFF000000),
    sidebarBg = Color(0xFF080808),
    surface = Color(0xFF121214),
    composerBg = Color(0xFF141416),
    surfaceHigh = Color(0xFF1E1F22),
    border = Color(0xFF2A2B2E),
    borderSubtle = Color(0xFF1D1E21),
    codeBg = Color(0xFF08080A),
    codeHeader = Color(0xFF16171A),
    isLight = false,
    geminiSurface = Color(0xFF111924),
    glassFill = Color(0xCF101113),
    glassFillElevated = Color(0xE018191C),
    glassSpecularTop = Color(0x22FFFFFF),
    glassSpecularBottom = Color(0x06FFFFFF),
    glassBorder = Color(0x1CFFFFFF)
)

val LightOxyPalette = OxyPalette(
    bg = Color(0xFFFFFFFF),
    sidebarBg = Color(0xFFF8F9FA),
    surface = Color(0xFFF0F4F9),
    composerBg = Color(0xFFF0F4F9),
    surfaceHigh = Color(0xFFE3E8EF),
    border = Color(0xFFDADCE0),
    borderSubtle = Color(0xFFE8EAED),
    accentCta = Color(0xFF131314),
    onAccentCta = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF1F1F1F),
    textSecondary = Color(0xFF5F6368),
    textTertiary = Color(0xFF80868B),
    codeBg = Color(0xFF131314),
    codeHeader = Color(0xFF1E1F22),
    green = Color(0xFF0F9D58),
    greenSoft = Color(0xFFE6F4EA),
    blue = Color(0xFF1A73E8),
    amber = Color(0xFFE37400),
    red = Color(0xFFD93025),
    redContainer = Color(0xFFFCE8E6),
    isLight = true,
    geminiBlue = Color(0xFF1A73E8),
    geminiCyan = Color(0xFF00838F),
    geminiViolet = Color(0xFF7B1FA2),
    geminiSurface = Color(0xFFE8F0FE),
    glassFill = Color(0xE6F4F6F9),
    glassFillElevated = Color(0xF2FFFFFF),
    glassSpecularTop = Color(0xFFFFFFFF),
    glassSpecularBottom = Color(0x14000000),
    glassBorder = Color(0x1F000000)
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
