package com.example.ui.home

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.preferences.DashboardWidgetConfig
import com.example.data.preferences.DashboardWidgetId
import com.example.data.preferences.WidgetSize
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaDestructiveButton
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing

@Composable
fun EditDashboardScreen(
    viewModel: HomeViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val widgets = state.preferences.dashboardWidgets
    val configuredIds = remember(widgets) { widgets.map { it.id }.toSet() }
    val widgetById = remember(widgets) { widgets.associateBy { it.id } }

    var selectedCategory by remember { mutableStateOf("All") }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var removeWidgetTarget by remember { mutableStateOf<DashboardWidgetConfig?>(null) }

    val categories = remember {
        listOf("All") + DashboardWidgetId.entries.map { it.category }.distinct()
    }
    val catalogWidgets = remember(selectedCategory) {
        if (selectedCategory == "All") DashboardWidgetId.entries
        else DashboardWidgetId.entries.filter { it.category == selectedCategory }
    }

    val stepPx = with(LocalDensity.current) { 108.dp.toPx() }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("edit_dashboard_screen"),
        contentPadding = PaddingValues(PdaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        item(key = "intro") {
            PdaCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Customize Home Dashboard",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Drag the handle or use Move Up/Down to reorder. Changes save automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(PdaSpacing.sm))
                    PdaPrimaryButton(
                        label = "Done",
                        onClick = onBack,
                        modifier = Modifier.testTag("edit_dashboard_done_button")
                    )
                }
            }
        }

        item(key = "active_header") {
            PdaSectionHeader(
                title = "Your Dashboard Widgets (${widgets.size})",
                subtitle = "${widgets.count { it.visible }} visible • ${widgets.count { !it.visible }} hidden"
            )
        }

        if (widgets.isEmpty()) {
            item(key = "empty_active") {
                PdaCard {
                    Text(
                        text = "No widgets added yet. Pick any widget from the catalog below or restore defaults.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        itemsIndexed(
            items = widgets,
            key = { _, item -> "active_${item.id}" }
        ) { index, config ->
            ActiveWidgetEditorCard(
                index = index,
                totalCount = widgets.size,
                config = config,
                previewText = widgetPreviewSummary(config.id, state),
                stepPx = stepPx,
                onToggleVisible = { viewModel.toggleWidgetVisibility(config.id) },
                onMoveUp = { viewModel.moveWidget(config.id, -1) },
                onMoveDown = { viewModel.moveWidget(config.id, 1) },
                onDragStep = { delta ->
                    val target = (index + delta).coerceIn(0, widgets.lastIndex)
                    if (target != index) {
                        viewModel.reorderWidget(index, target)
                    }
                },
                onToggleSize = { viewModel.toggleWidgetSize(config.id) },
                onToggleSubtitle = { viewModel.toggleWidgetSubtitle(config.id) },
                onRemove = { removeWidgetTarget = config }
            )
        }

        item(key = "catalog_header") {
            Spacer(modifier = Modifier.height(PdaSpacing.xs))
            PdaSectionHeader(
                title = "Widget Catalog",
                subtitle = "Preview and add widgets to your Home screen"
            )
            Spacer(modifier = Modifier.height(PdaSpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
            ) {
                androidx.compose.foundation.lazy.LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    items(categories.size) { idx ->
                        val cat = categories[idx]
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
            }
        }

        itemsIndexed(
            items = catalogWidgets,
            key = { _, item -> "catalog_${item.name}" }
        ) { _, widgetMeta ->
            val existing = widgetById[widgetMeta.name]
            val isAdded = widgetMeta.name in configuredIds
            val isVisible = existing?.visible == true

            WidgetCatalogCard(
                meta = widgetMeta,
                livePreview = widgetPreviewSummary(widgetMeta.name, state),
                isAdded = isAdded,
                isVisible = isVisible,
                onAdd = { viewModel.addMissingWidget(widgetMeta) },
                onShow = { viewModel.setWidgetVisibility(widgetMeta.name, true) }
            )
        }

        item(key = "restore_footer") {
            Spacer(modifier = Modifier.height(PdaSpacing.xs))
            PdaDestructiveButton(
                label = "Restore Default Dashboard",
                icon = Icons.Rounded.RestartAlt,
                onClick = { showRestoreConfirm = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("restore_default_dashboard_button")
            )
            Spacer(modifier = Modifier.height(PdaSpacing.lg))
        }
    }

    removeWidgetTarget?.let { target ->
        val targetName = runCatching { DashboardWidgetId.valueOf(target.id).defaultTitle }
            .getOrDefault(target.id)
        PdaConfirmDialog(
            title = "Remove dashboard widget?",
            message = "\"$targetName\" will be removed from your Home dashboard. You can add it again from the Widget Catalog.",
            confirmLabel = "Remove",
            isDestructive = true,
            onConfirm = {
                viewModel.removeWidget(target.id)
                removeWidgetTarget = null
            },
            onDismiss = { removeWidgetTarget = null }
        )
    }

    if (showRestoreConfirm) {
        PdaConfirmDialog(
            title = "Restore Default Layout?",
            message = "This replaces your current widget order and visibility with PDA's clean 5-widget default layout.",
            confirmLabel = "Restore",
            isDestructive = false,
            onConfirm = {
                viewModel.restoreDefaultDashboard()
                showRestoreConfirm = false
            },
            onDismiss = { showRestoreConfirm = false }
        )
    }
}

@Composable
private fun ActiveWidgetEditorCard(
    index: Int,
    totalCount: Int,
    config: DashboardWidgetConfig,
    previewText: String,
    stepPx: Float,
    onToggleVisible: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDragStep: (Int) -> Unit,
    onToggleSize: () -> Unit,
    onToggleSubtitle: () -> Unit,
    onRemove: () -> Unit
) {
    val meta = runCatching { DashboardWidgetId.valueOf(config.id) }.getOrNull()
    val title = meta?.defaultTitle ?: config.id
    val description = meta?.description ?: ""
    val sizeLabel = if (config.size == WidgetSize.COMPACT.name) "Compact" else "Expanded"
    var dragAccumulated by remember(config.id, index) { mutableFloatStateOf(0f) }

    PdaCard(
        modifier = Modifier.testTag("editor_widget_${config.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.DragHandle,
                contentDescription = "Drag to reorder $title",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .padding(end = 4.dp)
                    .pointerInput(index, totalCount) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { dragAccumulated = 0f },
                            onDragEnd = { dragAccumulated = 0f },
                            onDragCancel = { dragAccumulated = 0f },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragAccumulated += dragAmount.y
                                if (dragAccumulated >= stepPx && index < totalCount - 1) {
                                    dragAccumulated = 0f
                                    onDragStep(1)
                                } else if (dragAccumulated <= -stepPx && index > 0) {
                                    dragAccumulated = 0f
                                    onDragStep(-1)
                                }
                            }
                        )
                    }
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${index + 1}. $title",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!config.visible) {
                        PdaStatusChip(
                            label = "Hidden",
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (description.isNotBlank()) {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Switch(
                checked = config.visible,
                onCheckedChange = { onToggleVisible() },
                modifier = Modifier.testTag("widget_visible_${config.id}")
            )
        }

        Spacer(modifier = Modifier.height(PdaSpacing.xs))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onToggleSize,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("widget_size_${config.id}")
                ) {
                    Text("Size: $sizeLabel")
                }
                TextButton(
                    onClick = onToggleSubtitle,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text(if (config.showSubtitle) "Sub: On" else "Sub: Off")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onMoveUp,
                    enabled = index > 0,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("widget_up_${config.id}")
                ) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move $title up")
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = index < totalCount - 1,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("widget_down_${config.id}")
                ) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move $title down")
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("widget_remove_${config.id}")
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove $title",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun WidgetCatalogCard(
    meta: DashboardWidgetId,
    livePreview: String,
    isAdded: Boolean,
    isVisible: Boolean,
    onAdd: () -> Unit,
    onShow: () -> Unit
) {
    val pdaColors = LocalPdaColors.current
    PdaCard(modifier = Modifier.testTag("catalog_widget_${meta.name}")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = PdaSpacing.sm)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = meta.defaultTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    PdaStatusChip(
                        label = meta.category,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = meta.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Preview: $livePreview",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(PdaSpacing.xs))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            when {
                isAdded && isVisible -> {
                    PdaStatusChip(
                        label = "On Dashboard",
                        containerColor = pdaColors.successContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        icon = Icons.Rounded.Check
                    )
                }
                isAdded && !isVisible -> {
                    PdaSecondaryButton(
                        label = "Show Widget",
                        icon = Icons.Rounded.Visibility,
                        onClick = onShow,
                        modifier = Modifier.testTag("show_widget_${meta.name}")
                    )
                }
                else -> {
                    PdaPrimaryButton(
                        label = "Add Widget",
                        icon = Icons.Rounded.Add,
                        onClick = onAdd,
                        modifier = Modifier.testTag("add_widget_${meta.name}")
                    )
                }
            }
        }
    }
}

private fun widgetPreviewSummary(widgetId: String, state: HomeDashboardUiState): String {
    return when (runCatching { DashboardWidgetId.valueOf(widgetId) }.getOrNull()) {
        DashboardWidgetId.HERO_AI_ASSISTANT -> state.activeProviderLabel
        DashboardWidgetId.TODAY_OVERVIEW -> "${state.openTasksCount} open tasks, ${state.todayEvents.size} events"
        DashboardWidgetId.QUICK_ACTIONS -> "Task, Reminder, Note, Plan Day, Ask PDA"
        DashboardWidgetId.AUTOMATION_STATUS -> "${state.automationRules.count { it.isEnabled }} active automation rules"
        DashboardWidgetId.PRODUCTIVITY_STATS -> "${state.activeGoals.size} goals • ${state.completedHabitsToday}/${state.habits.size} habits"
        DashboardWidgetId.CALENDAR_UPCOMING -> "${state.todayEvents.size} events scheduled today"
        DashboardWidgetId.REMINDERS_ACTIVE -> "${state.upcomingReminders.size} active reminders"
        DashboardWidgetId.GOALS_PROGRESS -> if (state.activeGoals.isEmpty()) "No active goals" else "${state.activeGoals.first().title} (${state.activeGoals.first().progressPercent}%)"
        DashboardWidgetId.HABITS_TRACKER -> "${state.completedHabitsToday} of ${state.habits.size} completed today"
        DashboardWidgetId.RECENT_PROJECTS -> "${state.activeProjects.size} active projects"
        DashboardWidgetId.RECENT_NOTES -> "${state.recentNotes.size} recent notes"
        DashboardWidgetId.FINANCE_SNAPSHOT -> "Balance PKR %,.0f".format(state.financeSummary.netBalancePkr)
        DashboardWidgetId.LEARNING_PULSE -> "${state.subjectCount} subjects • ${state.studyMinutesThisWeek}m this week"
        DashboardWidgetId.NOTIFICATIONS_FEED -> "${state.recentAutomationLogs.size} recent runs logged"
        null -> "Widget"
    }
}
