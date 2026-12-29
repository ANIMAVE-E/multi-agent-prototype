package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

@Immutable
data class SemanticColors(
    val isDark: Boolean,
    val drawerContainer: Color,
    val cardContainer: Color,
    val shelfContainer: Color,
    val shelfBorder: Color,
    val shelfText: Color,
    val inputContainer: Color,
    val composerStart: Color,
    val composerEnd: Color,
    val composerText: Color,
    val menuContainer: Color,
    val menuBorder: Color,
    val pillContainer: Color,
    val frostedContainer: Color,
    val borderSubtle: Color,
    val borderStrong: Color,
    val composerBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val green: Color,
    val greenBright: Color,
    val greenContainer: Color,
    val amber: Color,
    val amberContainer: Color,
    val purple: Color,
    val red: Color,
    val redContainer: Color,
    val userBubbleContainer: Color,
    val userBubbleContent: Color,
    val trackBackground: Color
)

private val DarkSemanticColors = SemanticColors(
    isDark = true,
    drawerContainer = ObsidianDrawer,
    cardContainer = ObsidianSurface,
    shelfContainer = ObsidianShelf,
    shelfBorder = ObsidianShelfBorder,
    shelfText = ObsidianTextShelf,
    inputContainer = ObsidianSurfaceElevated,
    composerStart = ObsidianSurfaceHighest,
    composerEnd = ObsidianComposerEnd,
    composerText = ObsidianTextComposer,
    menuContainer = ObsidianSurfaceHighest,
    menuBorder = ObsidianMenuBorder,
    pillContainer = ObsidianSurfaceElevated,
    frostedContainer = Color(0xDB111116), // rgba(17,17,22,.86)
    borderSubtle = ObsidianBorder,
    borderStrong = ObsidianBorderStrong,
    composerBorder = ObsidianComposerBorder,
    textPrimary = ObsidianTextPrimary,
    textSecondary = ObsidianTextSecondary,
    textTertiary = ObsidianTextTertiary,
    green = StatusGreen,
    greenBright = StatusGreenBright,
    greenContainer = StatusGreenDimDark,
    amber = StatusAmberSoft,
    amberContainer = StatusAmberDimDark,
    purple = StatusPurple,
    red = StatusRedText,
    redContainer = StatusRedDimDark,
    userBubbleContainer = Color.White,
    userBubbleContent = ObsidianBlack,
    trackBackground = Color(0xFF232329)
)

private val LightSemanticColors = SemanticColors(
    isDark = false,
    drawerContainer = LightDrawer,
    cardContainer = LightSurface,
    shelfContainer = LightShelf,
    shelfBorder = LightShelfBorder,
    shelfText = LightTextSecondary,
    inputContainer = LightSurfaceElevated,
    composerStart = LightSurfaceElevated,
    composerEnd = LightComposerEnd,
    composerText = LightTextPrimary,
    menuContainer = LightSurface,
    menuBorder = LightBorderStrong,
    pillContainer = LightSurfaceHighest,
    frostedContainer = Color(0xDBFFFFFF),
    borderSubtle = LightBorder,
    borderStrong = LightBorderStrong,
    composerBorder = LightBorderStrong,
    textPrimary = LightTextPrimary,
    textSecondary = LightTextSecondary,
    textTertiary = LightTextTertiary,
    green = Color(0xFF16A34A),
    greenBright = StatusGreen,
    greenContainer = StatusGreenDimLight,
    amber = Color(0xFFD97706),
    amberContainer = StatusAmberDimLight,
    purple = StatusPurpleDark,
    red = Color(0xFFDC2626),
    redContainer = StatusRedDimLight,
    userBubbleContainer = LightTextPrimary,
    userBubbleContent = Color.White,
    trackBackground = Color(0xFFE7E7ED)
)

val LocalSemanticColors = staticCompositionLocalOf { DarkSemanticColors }

private val DarkColorScheme = darkColorScheme(
    primary = Color.White,
    onPrimary = ObsidianBlack,
    primaryContainer = ObsidianSurfaceElevated,
    onPrimaryContainer = ObsidianTextPrimary,
    secondary = ObsidianTextSecondary,
    onSecondary = ObsidianBlack,
    secondaryContainer = ObsidianSurfaceHighest,
    onSecondaryContainer = ObsidianTextPrimary,
    tertiary = StatusPurple,
    onTertiary = ObsidianBlack,
    background = ObsidianBlack,
    onBackground = ObsidianTextPrimary,
    surface = ObsidianSurface,
    onSurface = ObsidianTextPrimary,
    surfaceVariant = ObsidianSurfaceElevated,
    onSurfaceVariant = ObsidianTextSecondary,
    outline = ObsidianBorderStrong,
    outlineVariant = ObsidianBorder,
    error = StatusRed,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = LightTextPrimary,
    onPrimary = Color.White,
    primaryContainer = LightSurfaceHighest,
    onPrimaryContainer = LightTextPrimary,
    secondary = LightTextSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightSurfaceElevated,
    onSecondaryContainer = LightTextPrimary,
    tertiary = StatusPurpleDark,
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    outline = LightBorderStrong,
    outlineVariant = LightBorder,
    error = Color(0xFFDC2626),
    onError = Color.White
)

val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
)

@Composable
fun MultiAgentTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val semanticColors = if (darkTheme) DarkSemanticColors else LightSemanticColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    CompositionLocalProvider(LocalSemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content
        )
    }
}

object MultiAgentThemeTokens {
    val semantic: SemanticColors
        @Composable get() = LocalSemanticColors.current
}
