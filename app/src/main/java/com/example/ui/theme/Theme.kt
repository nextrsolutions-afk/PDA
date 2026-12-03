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
    val isDark: Boolean
)

val LocalPdaColors = staticCompositionLocalOf {
    PdaExtendedColors(
        success = SuccessDark,
        successContainer = SuccessContainerDark,
        warning = WarningDark,
        warningContainer = WarningContainerDark,
        codeBackground = Color(0xFF0D111A),
        codeOnBackground = Color(0xFFE2E8F0),
        isDark = true
    )
}

val PdaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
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
            codeBackground = Color(0xFF0A0D14),
            codeOnBackground = Color(0xFFE2E8F0),
            isDark = true
        )
    } else {
        PdaExtendedColors(
            success = SuccessLight,
            successContainer = SuccessContainerLight,
            warning = WarningLight,
            warningContainer = WarningContainerLight,
            codeBackground = Color(0xFF0F172A),
            codeOnBackground = Color(0xFFF1F5F9),
            isDark = false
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
