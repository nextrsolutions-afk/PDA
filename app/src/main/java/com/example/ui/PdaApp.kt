package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.IncomingSharedContent
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.PdaAppContainer
import com.example.core.security.SecurityScope
import com.example.ui.assistant.AssistantScreen
import com.example.ui.assistant.AssistantViewModel
import com.example.ui.automation.AutomationScreen
import com.example.ui.automation.AutomationViewModel
import com.example.ui.features.ControlledDevScreen
import com.example.ui.features.DynamicPageDetailScreen
import com.example.ui.features.DynamicPagesScreen
import com.example.ui.features.ExamPlannerScreen
import com.example.ui.features.FocusModeScreen
import com.example.ui.features.ImageStudioScreen
import com.example.ui.features.OfflineMessageQueueScreen
import com.example.ui.features.OfflineSystemScreen
import com.example.ui.features.PermissionsCenterScreen
import com.example.ui.features.PhoneControlScreen
import com.example.ui.home.EditDashboardScreen
import com.example.ui.home.HomeScreen
import com.example.ui.home.HomeViewModel
import com.example.ui.modules.FinanceScreen
import com.example.ui.modules.LearningScreen
import com.example.ui.modules.LibraryScreen
import com.example.ui.modules.LifeModulesViewModel
import com.example.ui.modules.MoreHubScreen
import com.example.ui.modules.ProjectsScreen
import com.example.ui.modules.ProjectWorkspaceScreen
import com.example.ui.navigation.PdaDrawerContent
import com.example.ui.navigation.PdaEmblem
import com.example.ui.navigation.PdaRoute
import com.example.ui.productivity.GoalsScreen
import com.example.ui.productivity.HabitsScreen
import com.example.ui.productivity.NotesScreen
import com.example.ui.productivity.PlannerScreen
import com.example.ui.productivity.ProductivityViewModel
import com.example.ui.productivity.RemindersScreen
import com.example.ui.productivity.TasksScreen
import com.example.ui.settings.AgentAuditLogScreen
import com.example.ui.settings.ApiManagementScreen
import com.example.ui.settings.DeviceIntegrationsScreen
import com.example.ui.settings.GlobalSearchScreen
import com.example.ui.settings.HelpAboutScreen
import com.example.ui.settings.KnowledgeAndSettingsViewModel
import com.example.ui.settings.MemoryScreen
import com.example.ui.settings.PrivacyAndApiViewModel
import com.example.ui.settings.PrivacyCenterScreen
import com.example.ui.settings.ResearchScreen
import com.example.ui.settings.SecurityCenterScreen
import com.example.ui.settings.SecurityGateContainer
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.ToolManagementScreen
import com.example.ui.workspace.DriveWorkspaceScreen
import com.example.ui.workspace.GmailWorkspaceScreen
import com.example.ui.workspace.GoogleAccountsHubScreen
import com.example.ui.workspace.WorkspaceViewModel
import com.example.ui.components.PdaAmbientBackdrop
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import com.example.ui.theme.PdaTheme
import kotlinx.coroutines.launch

private data class TopLevelNavItem(
    val route: PdaRoute,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val topLevelDestinations = listOf(
    TopLevelNavItem(PdaRoute.Home, "Home", Icons.Rounded.Dashboard, Icons.Outlined.Dashboard, "nav_home"),
    TopLevelNavItem(PdaRoute.Assistant, "Chat", Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_assistant"),
    TopLevelNavItem(PdaRoute.Automations, "Automations", Icons.Rounded.Bolt, Icons.Outlined.Bolt, "nav_automations"),
    TopLevelNavItem(PdaRoute.Library, "Library", Icons.AutoMirrored.Rounded.MenuBook, Icons.AutoMirrored.Rounded.MenuBook, "nav_library"),
    TopLevelNavItem(PdaRoute.More, "More", Icons.Rounded.GridView, Icons.Outlined.GridView, "nav_more")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdaApp(
    container: PdaAppContainer,
    externalWakeCommand: String? = null,
    onConsumeExternalWakeCommand: () -> Unit = {},
    incomingSharedContent: IncomingSharedContent? = null,
    onConsumeIncomingShare: () -> Unit = {}
) {
    val prefs by container.preferencesRepository.preferencesFlow.collectAsStateWithLifecycle(
        initialValue = com.example.data.preferences.UserPreferences()
    )

    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.Factory(
            container.preferencesRepository,
            container.productivityRepository,
            container.lifeModulesRepository,
            container.aiAndMemoryRepository
        )
    )
    val assistantViewModel: AssistantViewModel = viewModel(
        factory = AssistantViewModel.Factory(
            appContext = container.appContext,
            aiProvider = container.aiProvider,
            toolRegistry = container.agentToolRegistry,
            aiMemoryRepo = container.aiAndMemoryRepository,
            productivityRepo = container.productivityRepository,
            lifeModulesRepo = container.lifeModulesRepository,
            preferencesRepo = container.preferencesRepository,
            voiceController = container.voiceController,
            offlineCommandProcessor = container.offlineCommandProcessor,
            keystoreCrypto = container.keystoreCryptoManager,
            deviceManager = container.deviceManager,
            securityCenterManager = container.securityCenterManager
        )
    )
    val productivityViewModel: ProductivityViewModel = viewModel(
        factory = ProductivityViewModel.Factory(
            container.productivityRepository,
            container.reminderScheduler,
            container.deviceManager,
            container.aiProvider
        )
    )
    val lifeModulesViewModel: LifeModulesViewModel = viewModel(
        factory = LifeModulesViewModel.Factory(
            container.lifeModulesRepository,
            container.productivityRepository,
            container.preferencesRepository,
            container.aiProvider
        )
    )
    val settingsViewModel: KnowledgeAndSettingsViewModel = viewModel(
        factory = KnowledgeAndSettingsViewModel.Factory(
            container.preferencesRepository,
            container.aiAndMemoryRepository,
            container.searchProvider,
            container.keystoreCryptoManager,
            container.backupRepository,
            container.aiProvider,
            container.externalConnectorService,
            container.securityCenterManager
        )
    )
    val privacyAndApiViewModel: PrivacyAndApiViewModel = viewModel(
        factory = PrivacyAndApiViewModel.Factory(
            container.preferencesRepository,
            container.aiAndMemoryRepository,
            container.aiRouter,
            container.keystoreCryptoManager,
            container.backupRepository,
            container.securityCenterManager
        )
    )
    val automationViewModel: AutomationViewModel = viewModel(
        factory = AutomationViewModel.Factory(
            container.aiAndMemoryRepository,
            container.preferencesRepository,
            container.automationEngine
        )
    )
    val workspaceViewModel: WorkspaceViewModel = viewModel(
        factory = WorkspaceViewModel.Factory(container)
    )

    val assistantUiState by assistantViewModel.uiState.collectAsStateWithLifecycle()

    var pendingAssistantPrompt by remember { mutableStateOf<String?>(null) }
    var pendingSharedContent by remember { mutableStateOf<IncomingSharedContent?>(null) }
    var triggerVoiceOnAssistant by remember { mutableStateOf(false) }
    var openCreateTask by remember { mutableStateOf(false) }
    var openCreateNote by remember { mutableStateOf(false) }
    var openCreateReminder by remember { mutableStateOf(false) }
    var showProfileMenu by remember { mutableStateOf(false) }

    PdaTheme(
        themeMode = prefs.themeMode,
        accentPalette = prefs.accentPalette,
        useDynamicColor = prefs.useDynamicColor
    ) {
        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = backStackEntry?.destination
        val isProjectWorkspace = currentDestination?.hasRoute<PdaRoute.ProjectWorkspace>() == true
        val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
        val coroutineScope = rememberCoroutineScope()

        val isTopLevel = topLevelDestinations.any { item ->
            currentDestination?.hasRoute(item.route::class) == true
        } || currentDestination == null

        val screenTitle = when {
            currentDestination == null || currentDestination.hasRoute<PdaRoute.Assistant>() -> "Assistant"
            currentDestination.hasRoute<PdaRoute.Home>() -> "PDA"
            currentDestination.hasRoute<PdaRoute.Automations>() -> "Automations"
            currentDestination.hasRoute<PdaRoute.Library>() -> "Library"
            currentDestination.hasRoute<PdaRoute.More>() -> "More"
            currentDestination.hasRoute<PdaRoute.Planner>() -> "Calendar & Planner"
            currentDestination.hasRoute<PdaRoute.Tasks>() -> "Tasks"
            currentDestination.hasRoute<PdaRoute.Goals>() -> "Goals"
            currentDestination.hasRoute<PdaRoute.Habits>() -> "Habits"
            currentDestination.hasRoute<PdaRoute.Notes>() -> "Notes"
            currentDestination.hasRoute<PdaRoute.Reminders>() -> "Reminders"
            currentDestination.hasRoute<PdaRoute.Finance>() -> "Finance"
            currentDestination.hasRoute<PdaRoute.Learning>() -> "Learning"
            currentDestination.hasRoute<PdaRoute.Projects>() -> "Projects"
            currentDestination.hasRoute<PdaRoute.ProjectWorkspace>() -> "Project Workspace"
            currentDestination.hasRoute<PdaRoute.Memory>() -> "Personal Memory"
            currentDestination.hasRoute<PdaRoute.Research>() -> "Knowledge & Research"
            currentDestination.hasRoute<PdaRoute.AuditLog>() -> "Agent Audit Log"
            currentDestination.hasRoute<PdaRoute.Integrations>() -> "Integrations"
            currentDestination.hasRoute<PdaRoute.Settings>() -> "Settings"
            currentDestination.hasRoute<PdaRoute.ApiManagement>() -> "API Management"
            currentDestination.hasRoute<PdaRoute.PrivacyCenter>() -> "Privacy & Security"
            currentDestination.hasRoute<PdaRoute.EditDashboard>() -> "Edit Dashboard"
            currentDestination.hasRoute<PdaRoute.GlobalSearch>() -> "Global Search"
            currentDestination.hasRoute<PdaRoute.HelpAbout>() -> "Help & About"
            currentDestination.hasRoute<PdaRoute.OfflineSystem>() -> "Offline System"
            currentDestination.hasRoute<PdaRoute.OfflineMessageQueue>() -> "Message Queue"
            currentDestination.hasRoute<PdaRoute.FocusMode>() -> "Focus Mode"
            currentDestination.hasRoute<PdaRoute.DynamicPages>() -> "Dynamic Pages"
            currentDestination.hasRoute<PdaRoute.DynamicPageDetail>() -> "Custom Page"
            currentDestination.hasRoute<PdaRoute.ControlledDev>() -> "Controlled Dev"
            currentDestination.hasRoute<PdaRoute.PhoneControl>() -> "Phone Control"
            currentDestination.hasRoute<PdaRoute.PermissionsCenter>() -> "Permissions Center"
            currentDestination.hasRoute<PdaRoute.ToolManagement>() -> "Agent Tools"
            currentDestination.hasRoute<PdaRoute.SecurityCenter>() -> "Owner Security Center"
            currentDestination.hasRoute<PdaRoute.ImageStudio>() -> "AI Image Studio"
            currentDestination.hasRoute<PdaRoute.ExamPlanner>() -> "Exam & Study Planner"
            currentDestination.hasRoute<PdaRoute.GoogleAccountsHub>() -> "Google Workspace"
            currentDestination.hasRoute<PdaRoute.GmailWorkspace>() -> "Gmail Workspace"
            currentDestination.hasRoute<PdaRoute.DriveWorkspace>() -> "Drive Storage"
            else -> "PDA"
        }

        val navigateTopLevel: (PdaRoute) -> Unit = { route ->
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }

        LaunchedEffect(externalWakeCommand) {
            if (!externalWakeCommand.isNullOrBlank()) {
                if (externalWakeCommand == "Hello PDA") {
                    triggerVoiceOnAssistant = true
                } else {
                    assistantViewModel.handleWakeCommand(externalWakeCommand)
                }
                onConsumeExternalWakeCommand()
                navigateTopLevel(PdaRoute.Assistant)
            }
        }

        LaunchedEffect(incomingSharedContent?.id) {
            val shared = incomingSharedContent ?: return@LaunchedEffect
            assistantViewModel.startNewConversation()
            pendingSharedContent = shared
            onConsumeIncomingShare()
            navigateTopLevel(PdaRoute.Assistant)
        }

        val navigateAny: (PdaRoute) -> Unit = { route ->
            if (topLevelDestinations.any { it.route == route }) {
                navigateTopLevel(route)
            } else {
                navController.navigate(route) {
                    launchSingleTop = true
                }
            }
        }

        val startNewChatAndOpen: () -> Unit = {
            assistantViewModel.startNewConversation()
            navigateTopLevel(PdaRoute.Assistant)
        }

        Box(modifier = Modifier.fillMaxSize()) {
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = !isProjectWorkspace,
            drawerContent = {
                PdaDrawerContent(
                    currentDestination = currentDestination,
                    preferences = prefs,
                    activeProviderLabel = assistantUiState.activeProviderLabel,
                    onNavigate = navigateAny,
                    onNewChat = startNewChatAndOpen,
                    onCloseDrawer = { coroutineScope.launch { drawerState.close() } }
                )
            }
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavRail = maxWidth >= 600.dp

                Scaffold(
                    contentWindowInsets = WindowInsets.safeDrawing,
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        Column {
                            if (isProjectWorkspace) {
                                TopAppBar(
                                    title = { Text("Project Workspace", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    navigationIcon = {
                                        IconButton(
                                            onClick = { navController.popBackStack() },
                                            modifier = Modifier.testTag("project_workspace_back")
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                                contentDescription = "Back to projects"
                                            )
                                        }
                                    },
                                    colors = TopAppBarDefaults.topAppBarColors(
                                        containerColor = MaterialTheme.colorScheme.surface,
                                        titleContentColor = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            } else {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                                    titleContentColor = MaterialTheme.colorScheme.onSurface
                                ),
                                navigationIcon = {
                                    if (isTopLevel) {
                                        IconButton(
                                            onClick = { coroutineScope.launch { drawerState.open() } },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("drawer_menu_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Menu,
                                                contentDescription = "Open navigation drawer"
                                            )
                                        }
                                    } else {
                                        IconButton(
                                            onClick = { navController.popBackStack() },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("top_back_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                                contentDescription = "Navigate back"
                                            )
                                        }
                                    }
                                },
                                title = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        if (isTopLevel) {
                                            PdaEmblem(size = 30.dp)
                                        }
                                        Column {
                                            Text(
                                                text = screenTitle,
                                                style = MaterialTheme.typography.titleMedium.copy(
                                                    fontWeight = FontWeight.Bold
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (isTopLevel) {
                                                Text(
                                                    text = if (prefs.masterExternalLockdown) "Lockdown Active" else assistantUiState.activeProviderLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                },
                                actions = {
                                    IconButton(
                                        onClick = startNewChatAndOpen,
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("topbar_new_chat_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AddComment,
                                            contentDescription = "New Chat"
                                        )
                                    }
                                    if (currentDestination?.hasRoute<PdaRoute.GlobalSearch>() != true) {
                                        IconButton(
                                            onClick = { navigateAny(PdaRoute.GlobalSearch) },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("topbar_search_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Search,
                                                contentDescription = "Global Search"
                                            )
                                        }
                                    }
                                    Box {
                                        IconButton(
                                            onClick = { showProfileMenu = true },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("topbar_profile_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.AccountCircle,
                                                contentDescription = "Account and settings"
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = showProfileMenu,
                                            onDismissRequest = { showProfileMenu = false }
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(
                                                    horizontal = PdaSpacing.md,
                                                    vertical = PdaSpacing.xs
                                                )
                                            ) {
                                                Text(
                                                    text = prefs.userName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = if (prefs.masterExternalLockdown) {
                                                        "External Lockdown Active"
                                                    } else {
                                                        prefs.privacyMode.label
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            HorizontalDivider()
                                            DropdownMenuItem(
                                                text = { Text("Edit Home Dashboard") },
                                                leadingIcon = {
                                                    Icon(Icons.Rounded.DashboardCustomize, contentDescription = null, modifier = Modifier.size(18.dp))
                                                },
                                                onClick = {
                                                    showProfileMenu = false
                                                    navigateAny(PdaRoute.EditDashboard)
                                                },
                                                modifier = Modifier.testTag("profile_menu_edit_dashboard")
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Owner Security Center") },
                                                leadingIcon = {
                                                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                                                },
                                                onClick = {
                                                    showProfileMenu = false
                                                    navigateAny(PdaRoute.SecurityCenter)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Settings") },
                                                leadingIcon = {
                                                    Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                                                },
                                                onClick = {
                                                    showProfileMenu = false
                                                    navigateAny(PdaRoute.Settings)
                                                },
                                                modifier = Modifier.testTag("profile_menu_settings")
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Help & About") },
                                                leadingIcon = {
                                                    Icon(Icons.AutoMirrored.Rounded.HelpOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                                },
                                                onClick = {
                                                    showProfileMenu = false
                                                    navigateAny(PdaRoute.HelpAbout)
                                                }
                                            )
                                        }
                                    }
                                }
                            )
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            )
                        }
                    },
                    bottomBar = {
                        if (!isProjectWorkspace && !useNavRail && isTopLevel) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                tonalElevation = 3.dp
                            ) {
                                Column {
                                    HorizontalDivider(
                                        color = LocalPdaColors.current.glassBorder.copy(alpha = 0.7f)
                                    )
                                    NavigationBar(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                        tonalElevation = 0.dp
                                    ) {
                                        topLevelDestinations.forEach { item ->
                                            val selected = currentDestination?.hasRoute(item.route::class) == true
                                            NavigationBarItem(
                                                selected = selected,
                                                onClick = { navigateTopLevel(item.route) },
                                                icon = {
                                                    Icon(
                                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                                        contentDescription = item.label
                                                    )
                                                },
                                                label = {
                                                    Text(
                                                        text = item.label,
                                                        style = MaterialTheme.typography.labelSmall.copy(
                                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                                        ),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                colors = NavigationBarItemDefaults.colors(
                                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                                ),
                                                modifier = Modifier.testTag(item.testTag)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (useNavRail && !isProjectWorkspace) {
                            NavigationRail(
                                modifier = Modifier.fillMaxHeight(),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                topLevelDestinations.forEach { item ->
                                    val selected = currentDestination?.hasRoute(item.route::class) == true
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { navigateTopLevel(item.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                                contentDescription = item.label
                                            )
                                        },
                                        label = { Text(item.label) },
                                        modifier = Modifier.testTag(item.testTag)
                                    )
                                }
                            }
                        }

                        PdaAmbientBackdrop(
                            modifier = Modifier.fillMaxSize(),
                            content = {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    NavHost(
                                navController = navController,
                                startDestination = PdaRoute.Assistant,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(if (isProjectWorkspace) Modifier else Modifier.widthIn(max = PdaSpacing.maxContentWidth))
                            ) {
                                composable<PdaRoute.Home> {
                                    HomeScreen(
                                        viewModel = homeViewModel,
                                        onNavigate = navigateAny,
                                        onAskPda = { prompt, useVoice ->
                                            pendingAssistantPrompt = prompt.ifBlank { null }
                                            triggerVoiceOnAssistant = useVoice
                                            navigateTopLevel(PdaRoute.Assistant)
                                        },
                                        onQuickCreateTask = {
                                            openCreateTask = true
                                            navigateAny(PdaRoute.Tasks)
                                        },
                                        onQuickCreateNote = {
                                            openCreateNote = true
                                            navigateAny(PdaRoute.Notes)
                                        },
                                        onQuickCreateReminder = {
                                            openCreateReminder = true
                                            navigateAny(PdaRoute.Reminders)
                                        }
                                    )
                                }
                                composable<PdaRoute.Assistant> {
                                    AssistantScreen(
                                        viewModel = assistantViewModel,
                                        initialPrompt = pendingAssistantPrompt,
                                        triggerVoiceOnStart = triggerVoiceOnAssistant,
                                        onConsumeInitialTrigger = {
                                            pendingAssistantPrompt = null
                                            triggerVoiceOnAssistant = false
                                        },
                                        incomingSharedContent = pendingSharedContent,
                                        onConsumeIncomingShare = { pendingSharedContent = null },
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.Automations> {
                                    AutomationScreen(viewModel = automationViewModel)
                                }
                                composable<PdaRoute.Library> {
                                    LibraryScreen(
                                        productivityViewModel = productivityViewModel,
                                        lifeModulesViewModel = lifeModulesViewModel,
                                        settingsViewModel = settingsViewModel,
                                        deviceManager = container.deviceManager,
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.More> {
                                    MoreHubScreen(onNavigate = navigateAny)
                                }
                                composable<PdaRoute.EditDashboard> {
                                    EditDashboardScreen(
                                        viewModel = homeViewModel,
                                        onBack = { navController.popBackStack() }
                                    )
                                }
                                composable<PdaRoute.GlobalSearch> {
                                    GlobalSearchScreen(
                                        homeViewModel = homeViewModel,
                                        productivityViewModel = productivityViewModel,
                                        lifeModulesViewModel = lifeModulesViewModel,
                                        settingsViewModel = settingsViewModel,
                                        assistantViewModel = assistantViewModel,
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.HelpAbout> {
                                    HelpAboutScreen(onNavigate = navigateAny)
                                }
                                composable<PdaRoute.Planner> {
                                    PlannerScreen(viewModel = productivityViewModel)
                                }
                                composable<PdaRoute.Tasks> {
                                    TasksScreen(
                                        viewModel = productivityViewModel,
                                        openCreateOnStart = openCreateTask,
                                        onConsumeCreateTrigger = { openCreateTask = false }
                                    )
                                }
                                composable<PdaRoute.Goals> {
                                    GoalsScreen(viewModel = productivityViewModel)
                                }
                                composable<PdaRoute.Habits> {
                                    HabitsScreen(viewModel = productivityViewModel)
                                }
                                composable<PdaRoute.Notes> {
                                    NotesScreen(
                                        viewModel = productivityViewModel,
                                        openCreateOnStart = openCreateNote,
                                        onConsumeCreateTrigger = { openCreateNote = false }
                                    )
                                }
                                composable<PdaRoute.Reminders> {
                                    RemindersScreen(
                                        viewModel = productivityViewModel,
                                        openCreateOnStart = openCreateReminder,
                                        onConsumeCreateTrigger = { openCreateReminder = false }
                                    )
                                }
                                composable<PdaRoute.Finance> {
                                    FinanceScreen(viewModel = lifeModulesViewModel)
                                }
                                composable<PdaRoute.Learning> {
                                    LearningScreen(viewModel = lifeModulesViewModel)
                                }
                                composable<PdaRoute.Projects> {
                                    ProjectsScreen(
                                        viewModel = lifeModulesViewModel,
                                        deviceManager = container.deviceManager,
                                        onOpenProject = { projectId ->
                                            navController.navigate(PdaRoute.ProjectWorkspace(projectId))
                                        }
                                    )
                                }
                                composable<PdaRoute.ProjectWorkspace> { entry ->
                                    val route = entry.toRoute<PdaRoute.ProjectWorkspace>()
                                    ProjectWorkspaceScreen(
                                        projectId = route.projectId,
                                        viewModel = lifeModulesViewModel
                                    )
                                }
                                composable<PdaRoute.Memory> {
                                    SecurityGateContainer(
                                        container = container,
                                        scope = SecurityScope.CODE_A,
                                        reasonTitle = "Unlock Personal Identity & Memory",
                                        onBack = { navController.popBackStack() }
                                    ) {
                                        MemoryScreen(viewModel = settingsViewModel)
                                    }
                                }
                                composable<PdaRoute.Research> {
                                    ResearchScreen(
                                        viewModel = settingsViewModel,
                                        deviceManager = container.deviceManager
                                    )
                                }
                                composable<PdaRoute.AuditLog> {
                                    AgentAuditLogScreen(viewModel = settingsViewModel)
                                }
                                composable<PdaRoute.Integrations> {
                                    DeviceIntegrationsScreen(
                                        deviceManager = container.deviceManager,
                                        settingsViewModel = settingsViewModel,
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.Settings> {
                                    SettingsScreen(
                                        viewModel = settingsViewModel,
                                        privacyAndApiViewModel = privacyAndApiViewModel,
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.ApiManagement> {
                                    SecurityGateContainer(
                                        container = container,
                                        scope = SecurityScope.CODE_B,
                                        reasonTitle = "Unlock AI API Management",
                                        onBack = { navController.popBackStack() }
                                    ) {
                                        ApiManagementScreen(viewModel = privacyAndApiViewModel)
                                    }
                                }
                                composable<PdaRoute.PrivacyCenter> {
                                    PrivacyCenterScreen(
                                        viewModel = privacyAndApiViewModel,
                                        securityCenterManager = container.securityCenterManager,
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.OfflineSystem> {
                                    OfflineSystemScreen(
                                        container = container,
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.OfflineMessageQueue> {
                                    OfflineMessageQueueScreen(container = container)
                                }
                                composable<PdaRoute.FocusMode> {
                                    FocusModeScreen(
                                        container = container,
                                        onOpenSettings = { navigateAny(PdaRoute.Settings) }
                                    )
                                }
                                composable<PdaRoute.DynamicPages> {
                                    DynamicPagesScreen(
                                        container = container,
                                        onOpenPage = { pageId -> navigateAny(PdaRoute.DynamicPageDetail(pageId)) }
                                    )
                                }
                                composable<PdaRoute.DynamicPageDetail> { entry ->
                                    val detail = entry.toRoute<PdaRoute.DynamicPageDetail>()
                                    DynamicPageDetailScreen(
                                        pageId = detail.pageId,
                                        container = container
                                    )
                                }
                                composable<PdaRoute.ControlledDev> {
                                    ControlledDevScreen(container = container)
                                }
                                composable<PdaRoute.PhoneControl> {
                                    PhoneControlScreen(container = container)
                                }
                                composable<PdaRoute.PermissionsCenter> {
                                    PermissionsCenterScreen(
                                        viewModel = privacyAndApiViewModel,
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.ToolManagement> {
                                    ToolManagementScreen(
                                        aiMemoryRepo = container.aiAndMemoryRepository,
                                        securityCenterManager = container.securityCenterManager,
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.SecurityCenter> {
                                    SecurityCenterScreen(container = container)
                                }
                                composable<PdaRoute.ImageStudio> {
                                    SecurityGateContainer(
                                        container = container,
                                        scope = SecurityScope.CODE_B,
                                        reasonTitle = "Unlock AI Image Studio & API Key",
                                        onBack = { navController.popBackStack() }
                                    ) {
                                        ImageStudioScreen(container = container)
                                    }
                                }
                                composable<PdaRoute.ExamPlanner> {
                                    ExamPlannerScreen(
                                        container = container,
                                        onOpenSettings = { navigateAny(PdaRoute.Settings) }
                                    )
                                }
                                composable<PdaRoute.GoogleAccountsHub> {
                                    GoogleAccountsHubScreen(
                                        viewModel = workspaceViewModel,
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.GmailWorkspace> { entry ->
                                    val route = entry.toRoute<PdaRoute.GmailWorkspace>()
                                    GmailWorkspaceScreen(
                                        viewModel = workspaceViewModel,
                                        initialAccountKey = route.accountKey,
                                        onNavigate = navigateAny
                                    )
                                }
                                composable<PdaRoute.DriveWorkspace> { entry ->
                                    val route = entry.toRoute<PdaRoute.DriveWorkspace>()
                                    DriveWorkspaceScreen(
                                        viewModel = workspaceViewModel,
                                        initialAccountKey = route.accountKey,
                                        onNavigate = navigateAny
                                    )
                                }
                            }
                        }
                            }
                        )
                    }
                }
            }
        }
        }
    }
}
