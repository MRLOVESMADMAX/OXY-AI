package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Authentic ChatGPT Matte Charcoal Dark Palette — Zero Neon Slop
val ChatGptBg = Color(0xFF212121)            // Primary chat canvas
val ChatGptSidebarBg = Color(0xFF171717)     // Sidebar drawer & deep header
val ChatGptSurface = Color(0xFF2A2A2A)       // Subtle hover / selected row
val ChatGptComposerBg = Color(0xFF2F2F2F)    // Floating composer pill & user bubble
val ChatGptSurfaceHigh = Color(0xFF383838)   // Elevated chips & menus
val ChatGptBorder = Color(0xFF363636)        // Hairline neutral border
val ChatGptBorderSubtle = Color(0xFF2C2C2C)  // Ultra-subtle divider

val ChatGptWhite = Color(0xFFFFFFFF)         // Primary crisp CTA button
val ChatGptOnWhite = Color(0xFF0D0D0D)       // Ink on white CTA
val ChatGptTextPrimary = Color(0xFFECECEC)   // Clean readable body text
val ChatGptTextSecondary = Color(0xFF9B9B9B) // Muted metadata & placeholders
val ChatGptTextTertiary = Color(0xFF737373)  // Subtle captions

val ChatGptCodeBg = Color(0xFF0D0D0D)        // Matte terminal code background
val ChatGptCodeHeader = Color(0xFF2F2F2F)    // Slim code block header bar

val ChatGptGreen = Color(0xFF10A37F)         // Subtle status accent (connected / active)
val ChatGptGreenSoft = Color(0xFF15382E)
val ChatGptBlue = Color(0xFF60A5FA)          // Subtle link/tool tint
val ChatGptAmber = Color(0xFFF59E0B)         // Subtle warning/persona dot
val ChatGptRed = Color(0xFFEF4444)           // Error text/icon
val ChatGptRedContainer = Color(0xFF3A1A1A)

// Compatibility aliases mapped cleanly to ChatGPT neutral palette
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
