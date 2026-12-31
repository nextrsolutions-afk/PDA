package com.example.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * The compact, persistent navigation destinations shown at the bottom of PDA.
 * Secondary destinations remain available through the navigation drawer and More Hub.
 */
internal data class PdaPrimaryNavItem(
    val route: PdaRoute,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

internal val PdaPrimaryDestinations = listOf(
    PdaPrimaryNavItem(
        route = PdaRoute.Assistant,
        label = "Messages",
        selectedIcon = Icons.Rounded.AutoAwesome,
        unselectedIcon = Icons.Outlined.AutoAwesome,
        testTag = "nav_assistant"
    ),
    PdaPrimaryNavItem(
        route = PdaRoute.Tasks,
        label = "Tasks",
        selectedIcon = Icons.Rounded.CheckCircle,
        unselectedIcon = Icons.Rounded.CheckCircle,
        testTag = "nav_tasks"
    ),
    PdaPrimaryNavItem(
        route = PdaRoute.Settings,
        label = "Settings",
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Rounded.Settings,
        testTag = "nav_settings"
    )
)
