package com.example

import com.example.data.preferences.UserPreferences
import com.example.ui.navigation.PdaPrimaryDestinations
import com.example.ui.theme.AccentPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PdaPrimaryNavigationTest {

    @Test
    fun primaryNavigationHasThreeUniqueCanonicalDestinations() {
        assertEquals(
            listOf("Messages", "Tasks", "Settings"),
            PdaPrimaryDestinations.map { it.label }
        )
        assertEquals(
            PdaPrimaryDestinations.size,
            PdaPrimaryDestinations.map { it.route::class }.distinct().size
        )
        assertEquals(
            PdaPrimaryDestinations.size,
            PdaPrimaryDestinations.map { it.testTag }.distinct().size
        )
    }

    @Test
    fun newPreferencesUseDroyBlueWithoutChangingOtherSavedPaletteIds() {
        assertEquals(AccentPalette.DROY_BLUE, UserPreferences().accentPalette)
        assertEquals(AccentPalette.INDIGO_NEURAL, AccentPalette.fromId("indigo"))
        assertNotEquals(AccentPalette.DROY_BLUE, AccentPalette.fromId("indigo"))
    }
}
