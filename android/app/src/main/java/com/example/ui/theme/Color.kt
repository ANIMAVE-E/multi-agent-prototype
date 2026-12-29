package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Dark Design 1 Palette (exact match to multi-agent-prototype.vercel.app/#mainAgent)
val ObsidianBlack = Color(0xFF000000)         // --bg / --surface
val ObsidianDrawer = Color(0xFF050507)        // .drawer background
val ObsidianSurface = Color(0xFF111116)       // --paper (cards, agent bubbles, top frosted base)
val ObsidianShelf = Color(0xFF202025)         // --kc-shelf
val ObsidianSurfaceElevated = Color(0xFF18181F) // --paper-raised (selected drawer item, buttons)
val ObsidianSurfaceHighest = Color(0xFF29292F)  // --kc-menu / composer gradient start
val ObsidianComposerEnd = Color(0xFF242429)     // --kc-card gradient end
val ObsidianBorder = Color(0xFF27272A)        // --border-soft / --line
val ObsidianBorderStrong = Color(0xFF3F3F46)  // --border
val ObsidianComposerBorder = Color(0xFF404048) // --kc-edge
val ObsidianShelfBorder = Color(0xFF323239)   // --kc-shelf-edge
val ObsidianMenuBorder = Color(0xFF44444E)    // --kc-menu-edge
val ObsidianTextPrimary = Color(0xFFF5F5F7)   // --ink
val ObsidianTextComposer = Color(0xFFEEEEF2)  // --kc-text
val ObsidianTextSecondary = Color(0xFFA1A1AA) // --ink-3 / --ink-muted
val ObsidianTextShelf = Color(0xFFA3A3AE)     // .as-shelf color
val ObsidianTextTertiary = Color(0xFF94949F)  // composer textarea placeholder

// Exact Composer Send & Accent Tokens
val ComposerSendEnabled = Color(0xFF9B7BE1)      // --kc-send
val ComposerSendEnabledText = Color(0xFF171220)  // --kc-send-text
val ComposerSendDisabled = Color(0xFF42404A)     // --kc-send-disabled
val ComposerSendDisabledText = Color(0xFF787580) // --kc-send-disabled-text
val ComposerContextPurple = Color(0xFFA58AEB)    // context ring / --accent

// Glossy Blue-Grey Orb Tones (.composer-orb::before)
val BlueGreyHighlight = Color(0xFF7D879C)
val BlueGreyMid = Color(0xFF374359)
val BlueGreyDeep = Color(0xFF1B2535)
val BlueGreyBorder = Color(0xFF9590B5)

// Light High-Contrast Palette (optional light mode toggle)
val LightBackground = Color(0xFFF6F6F8)
val LightDrawer = Color(0xFFFFFFFF)
val LightSurface = Color(0xFFFFFFFF)
val LightShelf = Color(0xFFECECF1)
val LightSurfaceElevated = Color(0xFFFFFFFF)
val LightSurfaceHighest = Color(0xFFE5E5EC)
val LightComposerEnd = Color(0xFFF7F7FA)
val LightBorder = Color(0xFFE0E0E6)
val LightBorderStrong = Color(0xFFC7C7D0)
val LightShelfBorder = Color(0xFFD5D5DE)
val LightTextPrimary = Color(0xFF111114)
val LightTextSecondary = Color(0xFF5A5A63)
val LightTextTertiary = Color(0xFF7B7B85)

// Shared Functional Accents
val StatusGreen = Color(0xFF22C55E)
val StatusGreenBright = Color(0xFF4ADE80)
val StatusGreenDimDark = Color(0xFF0F291A)
val StatusGreenDimLight = Color(0xFFE6F9EE)

val StatusAmber = Color(0xFFF59E0B)
val StatusAmberSoft = Color(0xFFFBBF24)
val StatusAmberDimDark = Color(0xFF271D0B)
val StatusAmberDimLight = Color(0xFFFEF5E4)

val StatusPurple = Color(0xFFA58AEB)
val StatusPurpleDark = Color(0xFF7C3AED)

val StatusRed = Color(0xFFEF4444)
val StatusRedText = Color(0xFFF87171) // .msg.is-error .text
val StatusRedDimDark = Color(0xFF2B1113)
val StatusRedDimLight = Color(0xFFFDECEC)
