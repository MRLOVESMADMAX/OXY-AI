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

// Crisp monochrome + emerald/slate editorial dark palette (zero purple/neon AI-slop tint)
val DarkOxyPalette = OxyPalette(
    bg = Color(0xFF111214),
    sidebarBg = Color(0xFF0C0D0F),
    surface = Color(0xFF1A1B1E),
    composerBg = Color(0xFF1B1C20),
    surfaceHigh = Color(0xFF25272C),
    border = Color(0xFF2F3238),
    borderSubtle = Color(0xFF23252A),
    accentCta = Color(0xFFF5F6F8),
    onAccentCta = Color(0xFF111214),
    textPrimary = Color(0xFFECEEF2),
    textSecondary = Color(0xFF9CA3AF),
    textTertiary = Color(0xFF6B7280),
    codeBg = Color(0xFF0B0C0E),
    codeHeader = Color(0xFF181A1E),
    green = Color(0xFF10B981),
    greenSoft = Color(0xFF0F2922),
    blue = Color(0xFF60A5FA),
    amber = Color(0xFFF59E0B),
    red = Color(0xFFF87171),
    redContainer = Color(0xFF311B1D),
    isLight = false,
    geminiBlue = Color(0xFF60A5FA),
    geminiCyan = Color(0xFF34D399),
    geminiViolet = Color(0xFF94A3B8),
    geminiSurface = Color(0xFF172230),
    glassFill = Color(0xFF1B1C20),
    glassFillElevated = Color(0xFF202226),
    glassSpecularTop = Color(0x18FFFFFF),
    glassSpecularBottom = Color(0x05FFFFFF),
    glassBorder = Color(0xFF2F3238)
)

val OledOxyPalette = DarkOxyPalette.copy(
    bg = Color(0xFF000000),
    sidebarBg = Color(0xFF060607),
    surface = Color(0xFF111214),
    composerBg = Color(0xFF131417),
    surfaceHigh = Color(0xFF1C1E22),
    border = Color(0xFF292B30),
    borderSubtle = Color(0xFF1C1E22),
    codeBg = Color(0xFF07080A),
    codeHeader = Color(0xFF141619),
    isLight = false,
    geminiSurface = Color(0xFF111A24),
    glassFill = Color(0xFF131417),
    glassFillElevated = Color(0xFF18191D),
    glassSpecularTop = Color(0x14FFFFFF),
    glassSpecularBottom = Color(0x04FFFFFF),
    glassBorder = Color(0xFF292B30)
)

val LightOxyPalette = OxyPalette(
    bg = Color(0xFFFAFAFA),
    sidebarBg = Color(0xFFF4F5F7),
    surface = Color(0xFFFFFFFF),
    composerBg = Color(0xFFFFFFFF),
    surfaceHigh = Color(0xFFECEEF2),
    border = Color(0xFFD6DAE1),
    borderSubtle = Color(0xFFE5E7EB),
    accentCta = Color(0xFF111214),
    onAccentCta = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF111827),
    textSecondary = Color(0xFF4B5563),
    textTertiary = Color(0xFF6B7280),
    codeBg = Color(0xFF111214),
    codeHeader = Color(0xFF1B1D21),
    green = Color(0xFF059669),
    greenSoft = Color(0xFFECFDF5),
    blue = Color(0xFF2563EB),
    amber = Color(0xFFD97706),
    red = Color(0xFFDC2626),
    redContainer = Color(0xFFFEF2F2),
    isLight = true,
    geminiBlue = Color(0xFF2563EB),
    geminiCyan = Color(0xFF0D9488),
    geminiViolet = Color(0xFF475569),
    geminiSurface = Color(0xFFEFF6FF),
    glassFill = Color(0xFFFFFFFF),
    glassFillElevated = Color(0xFFFFFFFF),
    glassSpecularTop = Color(0xFFFFFFFF),
    glassSpecularBottom = Color(0x0A000000),
    glassBorder = Color(0xFFD6DAE1)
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
