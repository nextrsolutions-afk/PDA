package com.example.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.preferences.DashboardWidgetId
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.WidgetSize
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.components.PdaStatusDot
import com.example.ui.components.PdaWidgetCard
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onNavigate: (PdaRoute) -> Unit,
    onAskPda: (String, Boolean) -> Unit,
    onQuickCreateTask: () -> Unit,
    onQuickCreateNote: () -> Unit,
    onQuickCreateReminder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(LocalDateTime.now()) }

    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(30_000L)
        }
    }

    val visibleWidgets = remember(state.preferences.dashboardWidgets) {
        state.preferences.dashboardWidgets.filter { it.visible }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("home_screen_list"),
        contentPadding = PaddingValues(
            horizontal = PdaSpacing.md,
            vertical = PdaSpacing.md
        ),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        item(key = "header") {
            HomeGreetingHeader(
                userName = state.preferences.userName,
                now = now,
                privacyMode = state.preferences.privacyMode,
                isLockdown = state.preferences.masterExternalLockdown,
                onPrivacyClick = { onNavigate(PdaRoute.PrivacyCenter) }
            )
        }

        if (visibleWidgets.isEmpty()) {
            item(key = "no_widgets") {
                PdaCard {
                    Text(
                        text = "All dashboard widgets are hidden.",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    Text(
                        text = "Add or enable widgets from Edit Dashboard to customize your workspace.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.sm))
                    PdaSecondaryButton(
                        label = "Edit Dashboard",
                        icon = Icons.Rounded.DashboardCustomize,
                        onClick = { onNavigate(PdaRoute.EditDashboard) }
                    )
                }
            }
        }

        itemsIndexed(
            items = visibleWidgets,
            key = { _, w -> w.id }
        ) { _, widgetConfig ->
            val widgetId = runCatching { DashboardWidgetId.valueOf(widgetConfig.id) }.getOrNull()
            val isCompact = widgetConfig.size == WidgetSize.COMPACT.name
            when (widgetId) {
                DashboardWidgetId.HERO_AI_ASSISTANT -> HeroAssistantWidget(
                    state = state,
                    isCompact = isCompact,
                    showSubtitle = widgetConfig.showSubtitle,
                    onAsk = { query, voice -> onAskPda(query, voice) },
                    onOpenAssistant = { onNavigate(PdaRoute.Assistant) }
                )
                DashboardWidgetId.TODAY_OVERVIEW -> TodayOverviewWidget(
                    state = state,
                    isCompact = isCompact,
                    showSubtitle = widgetConfig.showSubtitle,
                    onToggleTask = viewModel::toggleTaskComplete,
                    onOpenTasks = { onNavigate(PdaRoute.Tasks) },
                    onOpenPlanner = { onNavigate(PdaRoute.Planner) }
                )
                DashboardWidgetId.QUICK_ACTIONS -> QuickActionsWidget(
                    isCompact = isCompact,
                    onCreateTask = onQuickCreateTask,
                    onCreateReminder = onQuickCreateReminder,
                    onAddNote = onQuickCreateNote,
                    onStartPlanning = { onNavigate(PdaRoute.Planner) },
                    onAskPda = { onNavigate(PdaRoute.Assistant) }
                )
                DashboardWidgetId.AUTOMATION_STATUS -> AutomationStatusWidget(
                    state = state,
                    isCompact = isCompact,
                    onOpenAutomations = { onNavigate(PdaRoute.Automations) },
                    onOpenPrivacy = { onNavigate(PdaRoute.PrivacyCenter) }
                )
                DashboardWidgetId.PRODUCTIVITY_STATS -> ProductivityOverviewWidget(
                    state = state,
                    isCompact = isCompact,
                    showSubtitle = widgetConfig.showSubtitle,
                    onOpenGoals = { onNavigate(PdaRoute.Goals) },
                    onOpenHabits = { onNavigate(PdaRoute.Habits) },
                    onOpenProjects = { onNavigate(PdaRoute.Projects) }
                )
                DashboardWidgetId.CALENDAR_UPCOMING -> CalendarUpcomingWidget(
                    state = state,
                    isCompact = isCompact,
                    onOpenPlanner = { onNavigate(PdaRoute.Planner) }
                )
                DashboardWidgetId.REMINDERS_ACTIVE -> RemindersActiveWidget(
                    state = state,
                    isCompact = isCompact,
                    onOpenReminders = { onNavigate(PdaRoute.Reminders) }
                )
                DashboardWidgetId.GOALS_PROGRESS -> GoalsProgressWidget(
                    state = state,
                    isCompact = isCompact,
                    onOpenGoals = { onNavigate(PdaRoute.Goals) }
                )
                DashboardWidgetId.HABITS_TRACKER -> HabitsTrackerWidget(
                    state = state,
                    isCompact = isCompact,
                    onToggleHabit = viewModel::toggleHabitToday,
                    onOpenHabits = { onNavigate(PdaRoute.Habits) }
                )
                DashboardWidgetId.RECENT_PROJECTS -> RecentProjectsWidget(
                    state = state,
                    isCompact = isCompact,
                    onOpenProjects = { onNavigate(PdaRoute.Projects) }
                )
                DashboardWidgetId.RECENT_NOTES -> RecentNotesWidget(
                    state = state,
                    isCompact = isCompact,
                    onOpenNotes = { onNavigate(PdaRoute.Notes) }
                )
                DashboardWidgetId.FINANCE_SNAPSHOT -> FinanceSnapshotWidget(
                    state = state,
                    isCompact = isCompact,
                    onOpenFinance = { onNavigate(PdaRoute.Finance) }
                )
                DashboardWidgetId.LEARNING_PULSE -> LearningPulseWidget(
                    state = state,
                    isCompact = isCompact,
                    onOpenLearning = { onNavigate(PdaRoute.Learning) }
                )
                DashboardWidgetId.NOTIFICATIONS_FEED -> NotificationsFeedWidget(
                    state = state,
                    isCompact = isCompact,
                    onOpenAutomations = { onNavigate(PdaRoute.Automations) }
                )
                null -> Unit
            }
        }

        item(key = "customize_footer") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = PdaSpacing.xs, bottom = PdaSpacing.sm),
                horizontalArrangement = Arrangement.Center
            ) {
                PdaSecondaryButton(
                    label = "Edit Dashboard",
                    icon = Icons.Rounded.DashboardCustomize,
                    onClick = { onNavigate(PdaRoute.EditDashboard) },
                    modifier = Modifier.testTag("customize_dashboard_button")
                )
            }
        }
    }
}

@Composable
private fun HomeGreetingHeader(
    userName: String,
    now: LocalDateTime,
    privacyMode: PrivacyMode,
    isLockdown: Boolean,
    onPrivacyClick: () -> Unit
) {
    val greeting = when (now.hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..21 -> "Good evening"
        else -> "Working late"
    }
    val dateLabel = remember(now) {
        now.format(DateTimeFormatter.ofPattern("EEEE, MMM d"))
    }
    val pdaColors = LocalPdaColors.current
    val privacyLabel = if (isLockdown) "Lockdown" else privacyMode.label.removeSuffix(" Mode")
    val chipColors = when {
        isLockdown || privacyMode == PrivacyMode.LOCAL_PRIVATE ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        privacyMode == PrivacyMode.CONTROLLED_CLOUD ->
            pdaColors.warningContainer to MaterialTheme.colorScheme.onSurface
        else ->
            pdaColors.successContainer to MaterialTheme.colorScheme.onSurface
    }

    val initial = userName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "P"
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(end = PdaSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.tertiary
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$greeting, $userName",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Surface(
            onClick = onPrivacyClick,
            shape = RoundedCornerShape(50),
            color = chipColors.first,
            border = BorderStroke(1.dp, chipColors.second.copy(alpha = 0.18f)),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("home_privacy_badge")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = "Privacy posture",
                    tint = chipColors.second,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = privacyLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = chipColors.second,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun HeroAssistantWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    showSubtitle: Boolean,
    onAsk: (String, Boolean) -> Unit,
    onOpenAssistant: () -> Unit
) {
    var quickInput by remember { mutableStateOf("") }
    val pdaColors = LocalPdaColors.current

    PdaCard(
        modifier = Modifier.testTag("widget_hero_assistant"),
        borderColor = pdaColors.glassBorder,
        contentPadding = PaddingValues(0.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isCompact) 78.dp else 108.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_hero_banner),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0x77080E1A),
                                MaterialTheme.colorScheme.surfaceContainerLow
                            )
                        )
                    )
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    PdaStatusChip(
                        label = if (state.preferences.inAppWakePhraseEnabled) {
                            "\"Hello PDA\" Active"
                        } else {
                            "\"Hello PDA\" Assistant"
                        },
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        icon = Icons.Rounded.AutoAwesome
                    )
                    if (showSubtitle && !isCompact) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = state.activeProviderLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                FilledTonalIconButton(
                    onClick = { onAsk("", true) },
                    modifier = Modifier
                        .size(48.dp)
                        .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape)
                        .testTag("home_voice_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = "Start Hello PDA voice input"
                    )
                }
            }
        }

        Column(
            modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
        ) {
            OutlinedTextField(
                value = quickInput,
                onValueChange = { quickInput = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_quick_ask_input"),
                placeholder = { Text("Ask PDA anything or issue a command...") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                ),
                shape = RoundedCornerShape(18.dp),
                trailingIcon = {
                    IconButton(
                        onClick = {
                            if (quickInput.isNotBlank()) {
                                val prompt = quickInput
                                quickInput = ""
                                onAsk(prompt, false)
                            } else {
                                onOpenAssistant()
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("home_quick_ask_send")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send to PDA",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            )

            state.recentConversation?.let { recent ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(MaterialTheme.shapes.small)
                        .clickable(onClick = onOpenAssistant)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Resume: ${recent.title}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Open recent conversation",
                        tint = pdaColors.success,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TodayOverviewWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    showSubtitle: Boolean,
    onToggleTask: (com.example.data.local.entity.TaskEntity) -> Unit,
    onOpenTasks: () -> Unit,
    onOpenPlanner: () -> Unit
) {
    PdaWidgetCard(
        title = "Today's Overview",
        icon = Icons.Rounded.CheckCircle,
        subtitle = if (showSubtitle) {
            "${state.openTasksCount} open tasks • ${state.upcomingReminders.size} reminders • ${state.todayEvents.size} events"
        } else null,
        actionLabel = "Tasks",
        onActionClick = onOpenTasks,
        modifier = Modifier.testTag("widget_today_overview")
    ) {
        if (state.todayTasks.isEmpty() && state.todayEvents.isEmpty() && state.upcomingReminders.isEmpty()) {
            Text(
                text = "Your schedule is clear today. Add a task or ask PDA to plan your day.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val limit = if (isCompact) 2 else 4
            state.todayTasks.take(limit).forEach { task ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onToggleTask(task) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (task.isCompleted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = "Toggle task ${task.title}",
                        tint = if (task.isCompleted) LocalPdaColors.current.success else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(PdaSpacing.xs))
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    PdaStatusChip(
                        label = task.priority,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (!isCompact && state.todayEvents.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(MaterialTheme.shapes.small)
                        .clickable(onClick = onOpenPlanner)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CalendarMonth,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(PdaSpacing.xs))
                    Text(
                        text = "Next: ${state.todayEvents.first().title} at %02d:%02d".format(
                            state.todayEvents.first().startMinuteOfDay / 60,
                            state.todayEvents.first().startMinuteOfDay % 60
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickActionsWidget(
    isCompact: Boolean,
    onCreateTask: () -> Unit,
    onCreateReminder: () -> Unit,
    onAddNote: () -> Unit,
    onStartPlanning: () -> Unit,
    onAskPda: () -> Unit
) {
    PdaCard(modifier = Modifier.testTag("widget_quick_actions")) {
        PdaSectionHeader(title = "Quick Actions")
        Spacer(modifier = Modifier.height(PdaSpacing.xs))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
        ) {
            QuickActionChip("New Task", Icons.Rounded.Add, onCreateTask)
            QuickActionChip("Reminder", Icons.Rounded.Alarm, onCreateReminder)
            QuickActionChip("Add Note", Icons.Rounded.EditNote, onAddNote)
            QuickActionChip("Plan Day", Icons.Rounded.CalendarMonth, onStartPlanning)
            if (!isCompact) {
                QuickActionChip("Ask PDA", Icons.Rounded.AutoAwesome, onAskPda)
            }
        }
    }
}

@Composable
private fun QuickActionChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    AssistChip(
        onClick = onClick,
        modifier = Modifier.minimumInteractiveComponentSize(),
        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
        leadingIcon = {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    )
}

@Composable
private fun ProductivityOverviewWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    showSubtitle: Boolean,
    onOpenGoals: () -> Unit,
    onOpenHabits: () -> Unit,
    onOpenProjects: () -> Unit
) {
    PdaCard(modifier = Modifier.testTag("widget_productivity_overview")) {
        PdaSectionHeader(
            title = "Productivity Overview",
            subtitle = if (showSubtitle) "Goals, daily habits, and active projects" else null
        )
        Spacer(modifier = Modifier.height(PdaSpacing.sm))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
        ) {
            StatTile(
                icon = Icons.Rounded.Flag,
                label = "Goals",
                value = "${state.activeGoals.size} active",
                tintColor = MaterialTheme.colorScheme.primary,
                onClick = onOpenGoals,
                modifier = Modifier.weight(1f)
            )
            StatTile(
                icon = Icons.Rounded.Loop,
                label = "Habits",
                value = "${state.completedHabitsToday}/${state.habits.size}",
                tintColor = LocalPdaColors.current.success,
                onClick = onOpenHabits,
                modifier = Modifier.weight(1f)
            )
            StatTile(
                icon = Icons.Rounded.FolderSpecial,
                label = "Projects",
                value = "${state.activeProjects.size} active",
                tintColor = MaterialTheme.colorScheme.tertiary,
                onClick = onOpenProjects,
                modifier = Modifier.weight(1f)
            )
        }
        if (!isCompact && state.activeGoals.isNotEmpty()) {
            Spacer(modifier = Modifier.height(PdaSpacing.sm))
            val topGoal = state.activeGoals.first()
            Text(
                text = "Focus goal: ${topGoal.title} (${topGoal.progressPercent}%)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { topGoal.progressPercent / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
            )
        }
    }
}

@Composable
private fun StatTile(
    icon: ImageVector,
    label: String,
    value: String,
    tintColor: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, tintColor.copy(alpha = 0.22f))
    ) {
        Column(
            modifier = Modifier.padding(PdaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = tintColor.copy(alpha = 0.14f),
                modifier = Modifier.size(30.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = tintColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AutomationStatusWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    onOpenAutomations: () -> Unit,
    onOpenPrivacy: () -> Unit
) {
    val activeRules = state.automationRules.count { it.isEnabled }
    val pdaColors = LocalPdaColors.current
    PdaWidgetCard(
        title = "Automation & Agent",
        icon = Icons.Rounded.Bolt,
        subtitle = "$activeRules of ${state.automationRules.size} rules active",
        actionLabel = "Open",
        onActionClick = onOpenAutomations,
        modifier = Modifier.testTag("widget_automation_status")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PdaStatusDot(active = !state.preferences.emergencyAutomationShutdown)
            Text(
                text = if (state.preferences.emergencyAutomationShutdown) {
                    "Emergency Shutdown Active"
                } else {
                    "Automation Engine Ready"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (state.preferences.emergencyAutomationShutdown) {
                    MaterialTheme.colorScheme.error
                } else {
                    pdaColors.success
                },
                modifier = Modifier.weight(1f)
            )
            PdaStatusChip(
                label = if (state.preferences.isExternalAiPermitted()) "AI Active" else "Local Only",
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable(onClick = onOpenPrivacy)
            )
        }
        if (!isCompact && state.automationRules.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            state.automationRules.take(2).forEach { rule ->
                Text(
                    text = "• ${rule.name} (${rule.lastRunStatus})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CalendarUpcomingWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    onOpenPlanner: () -> Unit
) {
    PdaWidgetCard(
        title = "Upcoming Schedule",
        icon = Icons.Rounded.CalendarMonth,
        subtitle = "${state.todayEvents.size} events today",
        actionLabel = "Planner",
        onActionClick = onOpenPlanner,
        modifier = Modifier.testTag("widget_calendar_upcoming")
    ) {
        if (state.todayEvents.isEmpty()) {
            Text(
                text = "No events scheduled for today.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            state.todayEvents.take(if (isCompact) 2 else 4).forEach { event ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = event.title,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "%02d:%02d".format(event.startMinuteOfDay / 60, event.startMinuteOfDay % 60),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun RemindersActiveWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    onOpenReminders: () -> Unit
) {
    PdaWidgetCard(
        title = "Active Reminders",
        icon = Icons.Rounded.NotificationsActive,
        subtitle = "${state.upcomingReminders.size} pending alerts",
        actionLabel = "View",
        onActionClick = onOpenReminders,
        modifier = Modifier.testTag("widget_reminders_active")
    ) {
        if (state.upcomingReminders.isEmpty()) {
            Text(
                text = "No active reminders.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            state.upcomingReminders.take(if (isCompact) 2 else 4).forEach { rem ->
                Text(
                    text = "• ${rem.title} (${rem.status})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun GoalsProgressWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    onOpenGoals: () -> Unit
) {
    PdaWidgetCard(
        title = "Goals Progress",
        icon = Icons.Rounded.Flag,
        subtitle = "${state.activeGoals.size} active goals",
        actionLabel = "Goals",
        onActionClick = onOpenGoals,
        modifier = Modifier.testTag("widget_goals_progress")
    ) {
        if (state.activeGoals.isEmpty()) {
            Text(
                text = "No active goals yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.activeGoals.take(if (isCompact) 1 else 3).forEach { goal ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = goal.title,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${goal.progressPercent}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { goal.progressPercent / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HabitsTrackerWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    onToggleHabit: (Long, Boolean) -> Unit,
    onOpenHabits: () -> Unit
) {
    PdaWidgetCard(
        title = "Habits Streak",
        icon = Icons.Rounded.Loop,
        subtitle = "${state.completedHabitsToday} of ${state.habits.size} done today",
        actionLabel = "Habits",
        onActionClick = onOpenHabits,
        modifier = Modifier.testTag("widget_habits_tracker")
    ) {
        if (state.habits.isEmpty()) {
            Text(
                text = "Create daily habits to track streaks.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            state.habits.take(if (isCompact) 2 else 4).forEach { habit ->
                val done = habit.id in state.completedHabitIdsToday
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onToggleHabit(habit.id, done) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = "Toggle habit ${habit.title}",
                        tint = if (done) LocalPdaColors.current.success else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = habit.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentProjectsWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    onOpenProjects: () -> Unit
) {
    PdaWidgetCard(
        title = "Active Projects",
        icon = Icons.Rounded.FolderSpecial,
        subtitle = "${state.activeProjects.size} ongoing",
        actionLabel = "Projects",
        onActionClick = onOpenProjects,
        modifier = Modifier.testTag("widget_recent_projects")
    ) {
        if (state.activeProjects.isEmpty()) {
            Text(
                text = "No active projects yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            state.activeProjects.take(if (isCompact) 2 else 3).forEach { project ->
                Text(
                    text = "• ${project.title} (${project.status})",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun RecentNotesWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    onOpenNotes: () -> Unit
) {
    PdaWidgetCard(
        title = "Recent Notes",
        icon = Icons.Rounded.Description,
        subtitle = "${state.recentNotes.size} notes available",
        actionLabel = "Notes",
        onActionClick = onOpenNotes,
        modifier = Modifier.testTag("widget_recent_notes")
    ) {
        if (state.recentNotes.isEmpty()) {
            Text(
                text = "Capture quick thoughts or meeting summaries.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            state.recentNotes.take(if (isCompact) 2 else 3).forEach { note ->
                Text(
                    text = "• ${note.title}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun FinanceSnapshotWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    onOpenFinance: () -> Unit
) {
    val summary = state.financeSummary
    val budget = state.preferences.monthlyBudgetPkr.toDouble().coerceAtLeast(1.0)
    val usedRatio = (summary.monthlyExpensePkr / budget).toFloat().coerceIn(0f, 1f)
    PdaWidgetCard(
        title = "Finance Snapshot",
        icon = Icons.Rounded.AccountBalanceWallet,
        actionLabel = "Finance",
        onActionClick = onOpenFinance,
        modifier = Modifier.testTag("widget_finance_snapshot")
    ) {
        Text(
            text = "Net Balance: PKR %,.0f".format(summary.netBalancePkr),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        if (!isCompact) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Month Income PKR %,.0f • Expense PKR %,.0f".format(
                    summary.monthlyIncomePkr,
                    summary.monthlyExpensePkr
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { usedRatio },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun LearningPulseWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    onOpenLearning: () -> Unit
) {
    PdaWidgetCard(
        title = "Learning & Focus",
        icon = Icons.Rounded.School,
        actionLabel = "Study",
        onActionClick = onOpenLearning,
        modifier = Modifier.testTag("widget_learning_pulse")
    ) {
        Text(
            text = "${state.subjectCount} subjects • ${state.studyMinutesThisWeek} mins studied this week",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!isCompact && state.subjectCount == 0) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Add subjects in Library -> Learning to track study sessions.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NotificationsFeedWidget(
    state: HomeDashboardUiState,
    isCompact: Boolean,
    onOpenAutomations: () -> Unit
) {
    PdaWidgetCard(
        title = "Recent Alerts & Runs",
        icon = Icons.Rounded.NotificationsActive,
        actionLabel = "History",
        onActionClick = onOpenAutomations,
        modifier = Modifier.testTag("widget_notifications_feed")
    ) {
        if (state.recentAutomationLogs.isEmpty()) {
            Text(
                text = "No recent automation digests or system alerts.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            state.recentAutomationLogs.take(if (isCompact) 2 else 4).forEach { log ->
                Text(
                    text = "• [${log.status}] ${log.ruleName}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
