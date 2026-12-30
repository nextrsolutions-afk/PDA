package com.example.ui.navigation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import com.example.R
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.UserPreferences
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaRadii
import com.example.ui.theme.PdaSpacing

private data class DrawerNavItem(
    val route: PdaRoute,
    val label: String,
    val icon: ImageVector,
    val testTag: String
)

private data class DrawerNavSection(
    val title: String,
    val items: List<DrawerNavItem>
)

private val drawerSections = listOf(
    DrawerNavSection(
        title = "Workspace",
        items = listOf(
            DrawerNavItem(PdaRoute.Assistant, "Assistant", Icons.Rounded.AutoAwesome, "drawer_chat"),
            DrawerNavItem(PdaRoute.Home, "Home", Icons.Rounded.Dashboard, "drawer_home"),
            DrawerNavItem(PdaRoute.Automations, "Automations", Icons.Rounded.Bolt, "drawer_automations"),
            DrawerNavItem(PdaRoute.Library, "Library", Icons.AutoMirrored.Rounded.MenuBook, "drawer_library"),
            DrawerNavItem(PdaRoute.More, "All Modules", Icons.Rounded.GridView, "drawer_more")
        )
    ),
    DrawerNavSection(
        title = "Connected",
        items = listOf(
            DrawerNavItem(PdaRoute.GoogleAccountsHub, "Google Workspace", Icons.Rounded.CloudQueue, "drawer_google_workspace"),
            DrawerNavItem(PdaRoute.CloudSync, "Cloud Sync", Icons.Rounded.CloudSync, "drawer_cloud_sync"),
            DrawerNavItem(PdaRoute.Projects, "Projects", Icons.Rounded.FolderSpecial, "drawer_projects"),
            DrawerNavItem(PdaRoute.FocusMode, "Focus Mode", Icons.Rounded.DoNotDisturbOn, "drawer_focus_mode"),
            DrawerNavItem(PdaRoute.OfflineSystem, "Local Models", Icons.Rounded.CloudOff, "drawer_offline_system")
        )
    ),
    DrawerNavSection(
        title = "System",
        items = listOf(
            DrawerNavItem(PdaRoute.ApiManagement, "AI Providers", Icons.Rounded.Key, "drawer_api"),
            DrawerNavItem(PdaRoute.PrivacyCenter, "Privacy", Icons.Rounded.Security, "drawer_privacy"),
            DrawerNavItem(PdaRoute.SecurityCenter, "Security Center", Icons.Rounded.VerifiedUser, "drawer_security_center"),
            DrawerNavItem(PdaRoute.Settings, "Settings", Icons.Rounded.Settings, "drawer_settings"),
            DrawerNavItem(PdaRoute.HelpAbout, "Help & About", Icons.AutoMirrored.Rounded.HelpOutline, "drawer_help")
        )
    )
)

@Composable
fun PdaDrawerContent(
    currentDestination: NavDestination?,
    preferences: UserPreferences,
    activeProviderLabel: String,
    onNavigate: (PdaRoute) -> Unit,
    onNewChat: () -> Unit,
    onCloseDrawer: () -> Unit
) {
    val pdaColors = LocalPdaColors.current
    val privacyChipColors = when {
        preferences.masterExternalLockdown || preferences.privacyMode == PrivacyMode.LOCAL_PRIVATE ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        preferences.privacyMode == PrivacyMode.CONTROLLED_CLOUD ->
            pdaColors.warningContainer to MaterialTheme.colorScheme.onSurface
        else ->
            pdaColors.successContainer to MaterialTheme.colorScheme.onSurface
    }

    ModalDrawerSheet(
        modifier = Modifier
            .widthIn(max = 312.dp)
            .testTag("pda_navigation_drawer"),
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        drawerTonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = PdaSpacing.lg)
        ) {
            // Minimal, calm expressive drawer header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.md),
                verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.sm),
                        modifier = Modifier.weight(1f)
                    ) {
                        PdaEmblem(size = 40.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "PDA",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                            Text(
                                text = preferences.userName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            onCloseDrawer()
                            onNavigate(PdaRoute.Settings)
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("drawer_header_settings")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Open Settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Quiet status summary card
                Surface(
                    shape = RoundedCornerShape(PdaRadii.control),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        PdaSpacing.cardBorderWidth,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = PdaSpacing.sm, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Active Model",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = activeProviderLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        PdaStatusChip(
                            label = if (preferences.masterExternalLockdown) "Lockdown"
                            else preferences.privacyMode.label.removeSuffix(" Mode"),
                            containerColor = privacyChipColors.first,
                            contentColor = privacyChipColors.second
                        )
                    }
                }

                // Pill primary action
                Surface(
                    onClick = {
                        onCloseDrawer()
                        onNewChat()
                    },
                    shape = RoundedCornerShape(PdaRadii.pill),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = PdaSpacing.minTouchTarget)
                        .testTag("drawer_new_chat")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "New Chat",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(horizontal = PdaSpacing.md),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            Spacer(modifier = Modifier.height(PdaSpacing.xs))

            drawerSections.forEachIndexed { index, section ->
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                )

                section.items.forEach { item ->
                    val selected = currentDestination?.hasRoute(item.route::class) == true
                    NavigationDrawerItem(
                        label = {
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        icon = {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        selected = selected,
                        onClick = {
                            onCloseDrawer()
                            onNavigate(item.route)
                        },
                        shape = RoundedCornerShape(PdaRadii.pill),
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f),
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                            .testTag(item.testTag)
                    )
                }

                if (index < drawerSections.lastIndex) {
                    Spacer(modifier = Modifier.height(PdaSpacing.xxs))
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.xxs),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                }
            }
        }
    }
}

@Composable
fun PdaEmblem(
    size: Dp = 30.dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .border(
                width = 1.5.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.tertiary
                    )
                ),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_pda_emblem),
            contentDescription = "PDA emblem",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
        )
    }
}
