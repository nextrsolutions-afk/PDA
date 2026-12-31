package com.example.ui.theme

import androidx.compose.ui.graphics.Color

enum class ThemeMode(val label: String) {
    SYSTEM("System Default"),
    DARK("Dark"),
    LIGHT("Light")
}

enum class AccentPalette(
    val id: String,
    val displayName: String,
    val primaryLight: Color,
    val onPrimaryLight: Color,
    val primaryContainerLight: Color,
    val onPrimaryContainerLight: Color,
    val secondaryLight: Color,
    val tertiaryLight: Color,
    val primaryDark: Color,
    val onPrimaryDark: Color,
    val primaryContainerDark: Color,
    val onPrimaryContainerDark: Color,
    val secondaryDark: Color,
    val tertiaryDark: Color
) {
    CYAN_FOCUS(
        id = "cyan",
        displayName = "Ocean Teal",
        primaryLight = Color(0xFF0A6C74),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFD0F0F4),
        onPrimaryContainerLight = Color(0xFF04272B),
        secondaryLight = Color(0xFF476067),
        tertiaryLight = Color(0xFF3E5B7C),
        primaryDark = Color(0xFF56D4DF),
        onPrimaryDark = Color(0xFF00363C),
        primaryContainerDark = Color(0xFF0E4952),
        onPrimaryContainerDark = Color(0xFFC5F4F8),
        secondaryDark = Color(0xFFB1C8CF),
        tertiaryDark = Color(0xFFB5CCE8)
    ),
    DROY_BLUE(
        id = "droy-blue",
        displayName = "Droy Blue",
        primaryLight = Color(0xFF4F46E5),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFE8E9FF),
        onPrimaryContainerLight = Color(0xFF17134B),
        secondaryLight = Color(0xFF5B5B78),
        tertiaryLight = Color(0xFF8B5CF6),
        primaryDark = Color(0xFFA5B4FC),
        onPrimaryDark = Color(0xFF1E1B4B),
        primaryContainerDark = Color(0xFF312E81),
        onPrimaryContainerDark = Color(0xFFE0E7FF),
        secondaryDark = Color(0xFFC4C4DE),
        tertiaryDark = Color(0xFFD8B4FE)
    ),
    INDIGO_NEURAL(
        id = "indigo",
        displayName = "Indigo Slate",
        primaryLight = Color(0xFF3B4EC4),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFE1E4FF),
        onPrimaryContainerLight = Color(0xFF0B145C),
        secondaryLight = Color(0xFF585D72),
        tertiaryLight = Color(0xFF6B5474),
        primaryDark = Color(0xFFBAC3FF),
        onPrimaryDark = Color(0xFF102087),
        primaryContainerDark = Color(0xFF2838A3),
        onPrimaryContainerDark = Color(0xFFE1E4FF),
        secondaryDark = Color(0xFFC2C5D8),
        tertiaryDark = Color(0xFFD9BEDF)
    ),
    EMERALD_PULSE(
        id = "emerald",
        displayName = "Forest Emerald",
        primaryLight = Color(0xFF0B6B4E),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFC8F3DF),
        onPrimaryContainerLight = Color(0xFF04261B),
        secondaryLight = Color(0xFF4B6257),
        tertiaryLight = Color(0xFF3D6172),
        primaryDark = Color(0xFF6CD5A9),
        onPrimaryDark = Color(0xFF003826),
        primaryContainerDark = Color(0xFF0C503A),
        onPrimaryContainerDark = Color(0xFFC8F3DF),
        secondaryDark = Color(0xFFB2CABE),
        tertiaryDark = Color(0xFFA7CADC)
    ),
    AMBER_KINETIC(
        id = "amber",
        displayName = "Warm Amber",
        primaryLight = Color(0xFF8C5108),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFFE0BE),
        onPrimaryContainerLight = Color(0xFF2E1700),
        secondaryLight = Color(0xFF6F5944),
        tertiaryLight = Color(0xFF55623A),
        primaryDark = Color(0xFFF6B76F),
        onPrimaryDark = Color(0xFF4A2800),
        primaryContainerDark = Color(0xFF693C03),
        onPrimaryContainerDark = Color(0xFFFFE0BE),
        secondaryDark = Color(0xFFDCC0A6),
        tertiaryDark = Color(0xFFBECA9B)
    ),
    ROSE_SIGNAL(
        id = "rose",
        displayName = "Crimson Rose",
        primaryLight = Color(0xFFA9264C),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFFDCE2),
        onPrimaryContainerLight = Color(0xFF3C0416),
        secondaryLight = Color(0xFF72575C),
        tertiaryLight = Color(0xFF755834),
        primaryDark = Color(0xFFFFB2C0),
        onPrimaryDark = Color(0xFF610324),
        primaryContainerDark = Color(0xFF861037),
        onPrimaryContainerDark = Color(0xFFFFDCE2),
        secondaryDark = Color(0xFFE0BEC4),
        tertiaryDark = Color(0xFFE5BF94)
    );

    companion object {
        fun fromId(id: String): AccentPalette =
            entries.firstOrNull { it.id == id } ?: DROY_BLUE
    }
}

// Refined minimalist light porcelain surfaces (clean editorial contrast)
val LightBackground = Color(0xFFF6F8FC)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFECEFF5)
val LightSurfaceContainerLow = Color(0xFFFFFFFF)
val LightSurfaceContainer = Color(0xFFF1F4FA)
val LightSurfaceContainerHigh = Color(0xFFE7ECF5)
val LightOnSurface = Color(0xFF101828)
val LightOnSurfaceVariant = Color(0xFF4B5565)
val LightOutline = Color(0xFF98A2B3)
val LightOutlineVariant = Color(0xFFE4E9F2)

// Calm graphite-obsidian dark surfaces for expressive M3 tonal depth
val DarkBackground = Color(0xFF0B0F17)
val DarkSurface = Color(0xFF0F141E)
val DarkSurfaceVariant = Color(0xFF1A2232)
val DarkSurfaceContainerLow = Color(0xFF131926)
val DarkSurfaceContainer = Color(0xFF192132)
val DarkSurfaceContainerHigh = Color(0xFF212B40)
val DarkOnSurface = Color(0xFFF2F4F8)
val DarkOnSurfaceVariant = Color(0xFFA3B0C2)
val DarkOutline = Color(0xFF526079)
val DarkOutlineVariant = Color(0xFF253044)

// Semantic feedback colors
val SuccessLight = Color(0xFF0E7A50)
val SuccessContainerLight = Color(0xFFD7F5E8)
val SuccessDark = Color(0xFF3FD89E)
val SuccessContainerDark = Color(0xFF0B3D2C)

val WarningLight = Color(0xFFB45309)
val WarningContainerLight = Color(0xFFFEF3C7)
val WarningDark = Color(0xFFFBBF24)
val WarningContainerDark = Color(0xFF4D2B08)

val ErrorLight = Color(0xFFBA1A1A)
val ErrorContainerLight = Color(0xFFFFDAD6)
val ErrorDark = Color(0xFFFFB4AB)
val ErrorContainerDark = Color(0xFF690008)
