package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Immutable
data class PdaExtendedColors(
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val codeBackground: Color,
    val codeOnBackground: Color,
    val isDark: Boolean,
    val glowPrimary: Color = Color(0xFF22D3EE),
    val glowSecondary: Color = Color(0xFF818CF8),
    val glassSurface: Color = Color(0xCC111928),
    val glassBorder: Color = Color(0x4456D4DF),
    val heroGradientStart: Color = Color(0xFF0C2438),
    val heroGradientEnd: Color = Color(0xFF141B34)
)

val LocalPdaColors = staticCompositionLocalOf {
    PdaExtendedColors(
        success = SuccessDark,
        successContainer = SuccessContainerDark,
        warning = WarningDark,
        warningContainer = WarningContainerDark,
        codeBackground = Color(0xFF0A0F1A),
        codeOnBackground = Color(0xFFE2E8F0),
        isDark = true
    )
}

val PdaShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PdaTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentPalette: AccentPalette = AccentPalette.CYAN_FOCUS,
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    val colorScheme = when {
        useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> darkColorScheme(
            primary = accentPalette.primaryDark,
            onPrimary = accentPalette.onPrimaryDark,
            primaryContainer = accentPalette.primaryContainerDark,
            onPrimaryContainer = accentPalette.onPrimaryContainerDark,
            secondary = accentPalette.secondaryDark,
            tertiary = accentPalette.tertiaryDark,
            background = DarkBackground,
            onBackground = DarkOnSurface,
            surface = DarkSurface,
            onSurface = DarkOnSurface,
            surfaceVariant = DarkSurfaceVariant,
            onSurfaceVariant = DarkOnSurfaceVariant,
            surfaceContainerLow = DarkSurfaceContainerLow,
            surfaceContainer = DarkSurfaceContainer,
            surfaceContainerHigh = DarkSurfaceContainerHigh,
            outline = DarkOutline,
            outlineVariant = DarkOutlineVariant,
            error = ErrorDark,
            errorContainer = ErrorContainerDark
        )
        else -> lightColorScheme(
            primary = accentPalette.primaryLight,
            onPrimary = accentPalette.onPrimaryLight,
            primaryContainer = accentPalette.primaryContainerLight,
            onPrimaryContainer = accentPalette.onPrimaryContainerLight,
            secondary = accentPalette.secondaryLight,
            tertiary = accentPalette.tertiaryLight,
            background = LightBackground,
            onBackground = LightOnSurface,
            surface = LightSurface,
            onSurface = LightOnSurface,
            surfaceVariant = LightSurfaceVariant,
            onSurfaceVariant = LightOnSurfaceVariant,
            surfaceContainerLow = LightSurfaceContainerLow,
            surfaceContainer = LightSurfaceContainer,
            surfaceContainerHigh = LightSurfaceContainerHigh,
            outline = LightOutline,
            outlineVariant = LightOutlineVariant,
            error = ErrorLight,
            errorContainer = ErrorContainerLight
        )
    }

    val extendedColors = if (darkTheme) {
        PdaExtendedColors(
            success = SuccessDark,
            successContainer = SuccessContainerDark,
            warning = WarningDark,
            warningContainer = WarningContainerDark,
            codeBackground = Color(0xFF0A0E17),
            codeOnBackground = Color(0xFFE6ECF5),
            isDark = true,
            glowPrimary = colorScheme.primary,
            glowSecondary = colorScheme.tertiary,
            glassSurface = Color(0xE6131926),
            glassBorder = colorScheme.outlineVariant.copy(alpha = 0.72f),
            heroGradientStart = accentPalette.primaryContainerDark.copy(alpha = 0.42f),
            heroGradientEnd = DarkSurfaceContainerLow
        )
    } else {
        PdaExtendedColors(
            success = SuccessLight,
            successContainer = SuccessContainerLight,
            warning = WarningLight,
            warningContainer = WarningContainerLight,
            codeBackground = Color(0xFF101828),
            codeOnBackground = Color(0xFFF2F4F8),
            isDark = false,
            glowPrimary = colorScheme.primary,
            glowSecondary = colorScheme.tertiary,
            glassSurface = Color(0xF5FFFFFF),
            glassBorder = colorScheme.outlineVariant.copy(alpha = 0.9f),
            heroGradientStart = accentPalette.primaryContainerLight.copy(alpha = 0.50f),
            heroGradientEnd = LightSurface
        )
    }

    CompositionLocalProvider(LocalPdaColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = PdaTypography,
            shapes = PdaShapes,
            content = content
        )
    }
}
