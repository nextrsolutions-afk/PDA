package com.example.ui.settings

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.ChatMessageEntity
import com.example.ui.assistant.AssistantViewModel
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaSearchField
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.home.HomeViewModel
import com.example.ui.modules.LifeModulesViewModel
import com.example.ui.navigation.PdaRoute
import com.example.ui.productivity.ProductivityViewModel
import com.example.ui.theme.PdaSpacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private enum class GlobalSearchCategory(val label: String) {
    ALL("All"),
    TASKS("Tasks"),
    NOTES("Notes"),
    EVENTS("Events"),
    MEMORIES("Memories"),
    CHATS("Chats"),
    DOCS("Documents"),
    PROJECTS("Projects")
}

private data class GlobalSearchResult(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: GlobalSearchCategory,
    val icon: ImageVector,
    val onOpen: () -> Unit
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GlobalSearchScreen(
    homeViewModel: HomeViewModel,
    productivityViewModel: ProductivityViewModel,
    lifeModulesViewModel: LifeModulesViewModel,
    settingsViewModel: KnowledgeAndSettingsViewModel,
    assistantViewModel: AssistantViewModel,
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val prodState by productivityViewModel.uiState.collectAsStateWithLifecycle()
    val lifeState by lifeModulesViewModel.uiState.collectAsStateWithLifecycle()
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val assistantState by assistantViewModel.uiState.collectAsStateWithLifecycle()

    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(GlobalSearchCategory.ALL) }
    var matchedMessages by remember { mutableStateOf<List<ChatMessageEntity>>(emptyList()) }

    LaunchedEffect(query) {
        val clean = query.trim()
        matchedMessages = if (clean.length >= 2) {
            assistantViewModel.searchMessageMatches(clean)
        } else {
            emptyList()
        }
    }

    val allResults = remember(
        query,
        selectedCategory,
        prodState.tasks,
        prodState.notes,
        prodState.plannerEvents,
        settingsState.memories,
        settingsState.isCodeAUnlocked,
        assistantState.conversations,
        matchedMessages,
        settingsState.knowledgeDocs,
        lifeState.projects
    ) {
        val q = query.trim()
        if (q.isBlank()) emptyList() else buildList {
            if (selectedCategory == GlobalSearchCategory.ALL || selectedCategory == GlobalSearchCategory.TASKS) {
                prodState.tasks.filter {
                    it.title.contains(q, ignoreCase = true) ||
                        it.description.contains(q, ignoreCase = true) ||
                        it.category.contains(q, ignoreCase = true)
                }.forEach { task ->
                    add(
                        GlobalSearchResult(
                            id = "task_${task.id}",
                            title = task.title,
                            subtitle = "${task.priority} • ${task.category}" +
                                if (task.isCompleted) " • Completed" else "",
                            category = GlobalSearchCategory.TASKS,
                            icon = Icons.Rounded.CheckCircleOutline,
                            onOpen = { onNavigate(PdaRoute.Tasks) }
                        )
                    )
                }
            }
            if (selectedCategory == GlobalSearchCategory.ALL || selectedCategory == GlobalSearchCategory.NOTES) {
                prodState.notes.filter {
                    it.title.contains(q, ignoreCase = true) ||
                        it.content.contains(q, ignoreCase = true) ||
                        it.category.contains(q, ignoreCase = true)
                }.forEach { note ->
                    add(
                        GlobalSearchResult(
                            id = "note_${note.id}",
                            title = note.title,
                            subtitle = "${note.category} • ${note.content.take(70)}",
                            category = GlobalSearchCategory.NOTES,
                            icon = Icons.Rounded.EditNote,
                            onOpen = { onNavigate(PdaRoute.Notes) }
                        )
                    )
                }
            }
            if (selectedCategory == GlobalSearchCategory.ALL || selectedCategory == GlobalSearchCategory.EVENTS) {
                prodState.plannerEvents.filter {
                    it.title.contains(q, ignoreCase = true) ||
                        it.description.contains(q, ignoreCase = true) ||
                        it.category.contains(q, ignoreCase = true)
                }.forEach { ev ->
                    val dateStr = LocalDate.ofEpochDay(ev.dateEpochDay)
                        .format(DateTimeFormatter.ofPattern("MMM d"))
                    add(
                        GlobalSearchResult(
                            id = "event_${ev.id}",
                            title = ev.title,
                            subtitle = "$dateStr • ${"%02d:%02d".format(ev.startMinuteOfDay / 60, ev.startMinuteOfDay % 60)} • ${ev.category}",
                            category = GlobalSearchCategory.EVENTS,
                            icon = Icons.Rounded.Event,
                            onOpen = { onNavigate(PdaRoute.Planner) }
                        )
                    )
                }
            }
            if (settingsState.isCodeAUnlocked && (selectedCategory == GlobalSearchCategory.ALL || selectedCategory == GlobalSearchCategory.MEMORIES)) {
                settingsState.memories.filter {
                    it.title.contains(q, ignoreCase = true) ||
                        it.content.contains(q, ignoreCase = true)
                }.forEach { mem ->
                    add(
                        GlobalSearchResult(
                            id = "mem_${mem.id}",
                            title = mem.title,
                            subtitle = "${mem.category} • ${mem.content.take(70)}",
                            category = GlobalSearchCategory.MEMORIES,
                            icon = Icons.Rounded.Memory,
                            onOpen = { onNavigate(PdaRoute.Memory) }
                        )
                    )
                }
            }
            if (selectedCategory == GlobalSearchCategory.ALL || selectedCategory == GlobalSearchCategory.CHATS) {
                val convMap = assistantState.conversations.associateBy { it.id }
                val matchedByTitleIds = mutableSetOf<Long>()
                assistantState.conversations.filter {
                    it.title.contains(q, ignoreCase = true)
                }.forEach { conv ->
                    matchedByTitleIds.add(conv.id)
                    add(
                        GlobalSearchResult(
                            id = "chat_${conv.id}",
                            title = conv.title,
                            subtitle = "Conversation thread (${conv.languageCode})",
                            category = GlobalSearchCategory.CHATS,
                            icon = Icons.Rounded.ChatBubbleOutline,
                            onOpen = {
                                assistantViewModel.selectConversation(conv.id)
                                onNavigate(PdaRoute.Assistant)
                            }
                        )
                    )
                }
                matchedMessages
                    .distinctBy { it.conversationId }
                    .take(15)
                    .forEach { msg ->
                        val convTitle = convMap[msg.conversationId]?.title ?: "Conversation #${msg.conversationId}"
                        val keyPrefix = if (msg.conversationId in matchedByTitleIds) "chatmsg_${msg.id}" else "chat_${msg.conversationId}"
                        if (msg.conversationId !in matchedByTitleIds) {
                            add(
                                GlobalSearchResult(
                                    id = keyPrefix,
                                    title = convTitle,
                                    subtitle = "Message match: ${msg.content.take(80).replace('\n', ' ')}",
                                    category = GlobalSearchCategory.CHATS,
                                    icon = Icons.Rounded.ChatBubbleOutline,
                                    onOpen = {
                                        assistantViewModel.selectConversation(msg.conversationId)
                                        onNavigate(PdaRoute.Assistant)
                                    }
                                )
                            )
                        }
                    }
            }
            if (selectedCategory == GlobalSearchCategory.ALL || selectedCategory == GlobalSearchCategory.DOCS) {
                settingsState.knowledgeDocs.filter {
                    it.title.contains(q, ignoreCase = true) ||
                        it.extractedText.contains(q, ignoreCase = true)
                }.forEach { doc ->
                    add(
                        GlobalSearchResult(
                            id = "doc_${doc.id}",
                            title = doc.title,
                            subtitle = "${doc.pageCount} page(s) • ${doc.extractedText.take(70)}",
                            category = GlobalSearchCategory.DOCS,
                            icon = Icons.Rounded.Description,
                            onOpen = { onNavigate(PdaRoute.Research) }
                        )
                    )
                }
            }
            if (selectedCategory == GlobalSearchCategory.ALL || selectedCategory == GlobalSearchCategory.PROJECTS) {
                lifeState.projects.filter {
                    it.title.contains(q, ignoreCase = true) ||
                        it.description.contains(q, ignoreCase = true) ||
                        it.notes.contains(q, ignoreCase = true)
                }.forEach { proj ->
                    add(
                        GlobalSearchResult(
                            id = "proj_${proj.id}",
                            title = proj.title,
                            subtitle = "${proj.status} • ${proj.description.take(70)}",
                            category = GlobalSearchCategory.PROJECTS,
                            icon = Icons.Rounded.Folder,
                            onOpen = { onNavigate(PdaRoute.Projects) }
                        )
                    )
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("global_search_screen")
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(PdaSpacing.md),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            item(key = "search_header") {
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                    Text(
                        text = "Search across your PDA workspace",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    PdaSearchField(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = "Search tasks, notes, events, memories, chats, docs...",
                        testTag = "global_search_input"
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlobalSearchCategory.entries.forEach { cat ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat },
                                label = { Text(cat.label) }
                            )
                        }
                    }
                }
            }
    
            if (query.isBlank()) {
                item(key = "search_overview") {
                    PdaCard {
                        PdaSectionHeader(title = "Workspace Index")
                        Spacer(modifier = Modifier.height(PdaSpacing.xs))
                        val memorySummary = if (settingsState.isCodeAUnlocked) {
                            "${settingsState.memories.size} memories"
                        } else {
                            "memories locked (Code A)"
                        }
                        Text(
                            text = "${prodState.tasks.size} tasks • ${prodState.notes.size} notes • ${prodState.plannerEvents.size} events • $memorySummary • ${assistantState.conversations.size} conversations • ${settingsState.knowledgeDocs.size} documents • ${lifeState.projects.size} projects",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
    
                if (homeState.todayTasks.isNotEmpty()) {
                    item(key = "quick_tasks_hdr") {
                        PdaSectionHeader(
                            title = "Today's Focus Tasks",
                            actionLabel = "View All",
                            onActionClick = { onNavigate(PdaRoute.Tasks) }
                        )
                    }
                    items(items = homeState.todayTasks.take(3), key = { "qt_${it.id}" }) { task ->
                        PdaCard(onClick = { onNavigate(PdaRoute.Tasks) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(PdaSpacing.sm))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(task.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${task.priority} • ${task.category}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Open Tasks", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
    
                if (assistantState.conversations.isNotEmpty()) {
                    item(key = "quick_chats_hdr") {
                        PdaSectionHeader(
                            title = "Recent Conversations",
                            actionLabel = "Open Chat",
                            onActionClick = { onNavigate(PdaRoute.Assistant) }
                        )
                    }
                    items(items = assistantState.conversations.take(3), key = { "qc_${it.id}" }) { conv ->
                        PdaCard(
                            onClick = {
                                assistantViewModel.selectConversation(conv.id)
                                onNavigate(PdaRoute.Assistant)
                            }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(PdaSpacing.sm))
                                Text(conv.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Open conversation", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            } else if (allResults.isEmpty()) {
                item(key = "search_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.Search,
                        title = "No matching items",
                        description = "Nothing matched \"$query\". Try another keyword or ask PDA Assistant.",
                        actionLabel = "Ask PDA Assistant",
                        onAction = { onNavigate(PdaRoute.Assistant) }
                    )
                }
            } else {
                item(key = "results_header") {
                    PdaSectionHeader(title = "Matches (${allResults.size})")
                }
                items(items = allResults, key = { it.id }) { res ->
                    PdaCard(onClick = res.onOpen) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = res.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(PdaSpacing.sm))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = res.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = res.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(PdaSpacing.xs))
                            PdaStatusChip(
                                label = res.category.label,
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
