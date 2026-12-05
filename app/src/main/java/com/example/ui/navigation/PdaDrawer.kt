package com.example.ui.navigation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Outbox
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import com.example.R
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.UserPreferences
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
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
        title = "PRIMARY",
        items = listOf(
            DrawerNavItem(PdaRoute.Home, "Home", Icons.Rounded.Dashboard, "drawer_home"),
            DrawerNavItem(PdaRoute.Assistant, "Assistant Chat", Icons.Rounded.AutoAwesome, "drawer_chat"),
            DrawerNavItem(PdaRoute.GlobalSearch, "Global Search", Icons.Rounded.Search, "drawer_search")
        )
    ),
    DrawerNavSection(
        title = "WORKSPACE",
        items = listOf(
            DrawerNavItem(PdaRoute.Automations, "Automations", Icons.Rounded.Bolt, "drawer_automations"),
            DrawerNavItem(PdaRoute.Library, "Library", Icons.AutoMirrored.Rounded.MenuBook, "drawer_library"),
            DrawerNavItem(PdaRoute.ImageStudio, "AI Image Studio", Icons.Rounded.Image, "drawer_image_studio"),
            DrawerNavItem(PdaRoute.DynamicPages, "Dynamic Pages", Icons.Rounded.DynamicFeed, "drawer_dynamic_pages"),
            DrawerNavItem(PdaRoute.FocusMode, "Focus Mode", Icons.Rounded.DoNotDisturbOn, "drawer_focus_mode"),
            DrawerNavItem(PdaRoute.Projects, "Projects", Icons.Rounded.FolderSpecial, "drawer_projects"),
            DrawerNavItem(PdaRoute.AuditLog, "Agent Audit Log", Icons.Rounded.FactCheck, "drawer_audit")
        )
    ),
    DrawerNavSection(
        title = "PRODUCTIVITY",
        items = listOf(
            DrawerNavItem(PdaRoute.Tasks, "Tasks", Icons.Rounded.CheckCircle, "drawer_tasks"),
            DrawerNavItem(PdaRoute.Planner, "Calendar & Planner", Icons.Rounded.CalendarMonth, "drawer_planner"),
            DrawerNavItem(PdaRoute.ExamPlanner, "Exam & Study Planner", Icons.Rounded.School, "drawer_exam_planner"),
            DrawerNavItem(PdaRoute.Notes, "Notes", Icons.Rounded.Description, "drawer_notes"),
            DrawerNavItem(PdaRoute.Reminders, "Reminders", Icons.Rounded.NotificationsActive, "drawer_reminders"),
            DrawerNavItem(PdaRoute.Goals, "Goals", Icons.Rounded.Flag, "drawer_goals"),
            DrawerNavItem(PdaRoute.Habits, "Habits", Icons.Rounded.Loop, "drawer_habits"),
            DrawerNavItem(PdaRoute.Finance, "Finance", Icons.Rounded.AccountBalanceWallet, "drawer_finance")
        )
    ),
    DrawerNavSection(
        title = "CONNECTED & OFFLINE",
        items = listOf(
            DrawerNavItem(PdaRoute.GoogleAccountsHub, "Google Workspace", Icons.Rounded.CloudQueue, "drawer_google_workspace"),
            DrawerNavItem(PdaRoute.GmailWorkspace(), "Gmail Reader", Icons.Rounded.Email, "drawer_gmail_workspace"),
            DrawerNavItem(PdaRoute.DriveWorkspace(), "Drive Storage", Icons.Rounded.Folder, "drawer_drive_workspace"),
            DrawerNavItem(PdaRoute.OfflineSystem, "Offline System", Icons.Rounded.CloudOff, "drawer_offline_system"),
            DrawerNavItem(PdaRoute.OfflineMessageQueue, "Message Queue", Icons.Rounded.Outbox, "drawer_message_queue"),
            DrawerNavItem(PdaRoute.Integrations, "Integrations", Icons.Rounded.Extension, "drawer_integrations"),
            DrawerNavItem(PdaRoute.PhoneControl, "Phone Control", Icons.Rounded.AccessibilityNew, "drawer_phone_control"),
            DrawerNavItem(PdaRoute.ApiManagement, "API Management", Icons.Rounded.Key, "drawer_api")
        )
    ),
    DrawerNavSection(
        title = "SYSTEM",
        items = listOf(
            DrawerNavItem(PdaRoute.EditDashboard, "Edit Dashboard", Icons.Rounded.DashboardCustomize, "drawer_edit_dashboard"),
            DrawerNavItem(PdaRoute.Memory, "Memory", Icons.Rounded.Psychology, "drawer_memory"),
            DrawerNavItem(PdaRoute.SecurityCenter, "Security Center", Icons.Rounded.VerifiedUser, "drawer_security_center"),
            DrawerNavItem(PdaRoute.ToolManagement, "Agent Tools", Icons.Rounded.Build, "drawer_tool_management"),
            DrawerNavItem(PdaRoute.PermissionsCenter, "Permissions Center", Icons.Rounded.Shield, "drawer_permissions_center"),
            DrawerNavItem(PdaRoute.ControlledDev, "Controlled Dev", Icons.Rounded.Code, "drawer_controlled_dev"),
            DrawerNavItem(PdaRoute.PrivacyCenter, "Privacy & Security", Icons.Rounded.Security, "drawer_privacy"),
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
    val privacyChipColor = when {
        preferences.masterExternalLockdown || preferences.privacyMode == PrivacyMode.LOCAL_PRIVATE ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        preferences.privacyMode == PrivacyMode.CONTROLLED_CLOUD ->
            pdaColors.warningContainer to MaterialTheme.colorScheme.onSurface
        else ->
            pdaColors.successContainer to MaterialTheme.colorScheme.onSurface
    }

    ModalDrawerSheet(
        modifier = Modifier
            .widthIn(max = 316.dp)
            .testTag("pda_navigation_drawer"),
        drawerContainerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = PdaSpacing.lg)
        ) {
            // Drawer Hero Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    border = BorderStroke(1.dp, pdaColors.glassBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Image(
                            painter = painterResource(id = R.drawable.img_hero_banner),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color(0x99060B14),
                                            Color(0xEB0A111E)
                                        )
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(PdaSpacing.md),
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
                                    PdaEmblem(size = 42.dp)
                                    Column {
                                        Text(
                                            text = "PDA",
                                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                            color = Color.White
                                        )
                                        Text(
                                            text = "Personal Digital Assistant",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White.copy(alpha = 0.78f),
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
                                        tint = Color.White.copy(alpha = 0.88f)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = preferences.userName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = activeProviderLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF9BE7F0),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                PdaStatusChip(
                                    label = if (preferences.masterExternalLockdown) "Lockdown" else preferences.privacyMode.label.removeSuffix(" Mode"),
                                    containerColor = privacyChipColor.first,
                                    contentColor = privacyChipColor.second
                                )
                            }
                        }
                    }
                }

                Surface(
                    onClick = {
                        onCloseDrawer()
                        onNewChat()
                    },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primary,
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("drawer_new_chat")
                ) {
                    Row(
                        modifier = Modifier
                            .padding(horizontal = PdaSpacing.sm, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddComment,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "New Assistant Chat",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(PdaSpacing.xs))

            drawerSections.forEachIndexed { index, section ->
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                )

                section.items.forEach { item ->
                    val selected = currentDestination?.hasRoute(item.route::class) == true
                    NavigationDrawerItem(
                        label = {
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelLarge,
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
                        colors = NavigationDrawerItemDefaults.colors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 1.dp)
                            .testTag(item.testTag)
                    )
                }

                if (index < drawerSections.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.xs),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    )
                }
            }
        }
    }
}

@Composable
fun PdaEmblem(
    size: androidx.compose.ui.unit.Dp = 30.dp,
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
