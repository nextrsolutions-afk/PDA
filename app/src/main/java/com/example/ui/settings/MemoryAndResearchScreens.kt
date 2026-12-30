package com.example.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.device.DeviceIntegrationManager
import com.example.data.local.entity.KnowledgeDocumentEntity
import com.example.data.local.entity.MemoryCategory
import com.example.data.local.entity.MemoryEntity
import com.example.data.preferences.SearchProviderType
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaErrorBanner
import com.example.ui.components.PdaLoadingRow
import com.example.ui.components.PdaSearchField
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.PdaSpacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryScreen(
    viewModel: KnowledgeAndSettingsViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<MemoryCategory?>(null) }
    var editingMemory by remember { mutableStateOf<MemoryEntity?>(null) }
    var showCreate by remember { mutableStateOf(false) }

    val filtered = remember(state.memories, query, selectedCategory) {
        state.memories.filter { mem ->
            val catOk = selectedCategory == null || mem.category == selectedCategory!!.name
            val qOk = query.isBlank() ||
                mem.title.contains(query, ignoreCase = true) ||
                mem.content.contains(query, ignoreCase = true)
            catOk && qOk
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreate = true },
                modifier = Modifier.testTag("add_memory_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add personal memory")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(PdaSpacing.md),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            item(key = "memory_header") {
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)) {
                    com.example.ui.components.PdaHeaderSummaryCard(
                        title = "Personal Memory",
                        subtitle = if (state.preferences.memoryEnabled) {
                            "Separate from chat history. Sensitive items stay excluded unless permitted."
                        } else {
                            "Persistent AI memory is disabled in Privacy Center."
                        },
                        icon = Icons.Rounded.Memory,
                        badgeLabel = "${state.memories.size} saved",
                        badgeContainerColor = if (state.preferences.memoryEnabled) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        badgeContentColor = if (state.preferences.memoryEnabled) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    PdaSearchField(query = query, onQueryChange = { query = it }, placeholder = "Search saved memories...")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = selectedCategory == null,
                            onClick = { selectedCategory = null },
                            shape = androidx.compose.foundation.shape.CircleShape,
                            label = { Text("All") },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                        MemoryCategory.entries.forEach { cat ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat },
                                shape = androidx.compose.foundation.shape.CircleShape,
                                label = { Text(cat.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item(key = "memory_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.Memory,
                        title = "No saved memories",
                        description = "Add preferences, ongoing goals, or instructions so PDA remembers what matters to you.",
                        actionLabel = "Add Memory",
                        onAction = { showCreate = true }
                    )
                }
            } else {
                items(items = filtered, key = { it.id }) { mem ->
                    val catLabel = runCatching { MemoryCategory.valueOf(mem.category).label }.getOrDefault(mem.category)
                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mem.title, style = MaterialTheme.typography.titleMedium)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PdaStatusChip(
                                        label = catLabel,
                                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    if (!mem.userApproved) {
                                        PdaStatusChip(
                                            label = "Pending Approval",
                                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                    }
                                    if (mem.isSensitive) {
                                        PdaStatusChip(
                                            label = "Sensitive",
                                            containerColor = MaterialTheme.colorScheme.errorContainer,
                                            contentColor = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                            Row {
                                IconButton(
                                    onClick = { editingMemory = mem },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit memory")
                                }
                                IconButton(
                                    onClick = { viewModel.deleteMemory(mem.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete memory")
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(mem.content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!mem.userApproved) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { viewModel.approveMemory(mem) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text("Approve for AI")
                                }
                                TextButton(
                                    onClick = { viewModel.deleteMemory(mem.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text("Dismiss")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate || editingMemory != null) {
        var title by remember(editingMemory) { mutableStateOf(editingMemory?.title.orEmpty()) }
        var content by remember(editingMemory) { mutableStateOf(editingMemory?.content.orEmpty()) }
        var isSensitive by remember(editingMemory) { mutableStateOf(editingMemory?.isSensitive ?: false) }
        var category by remember(editingMemory) {
            mutableStateOf(
                runCatching { MemoryCategory.valueOf(editingMemory?.category ?: MemoryCategory.PREFERENCE.name) }
                    .getOrDefault(MemoryCategory.PREFERENCE)
            )
        }
        AlertDialog(
            onDismissRequest = {
                showCreate = false
                editingMemory = null
            },
            title = { Text(if (editingMemory == null) "Save Personal Memory" else "Edit Memory") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Memory title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("Fact or preference (avoid raw passwords)") }, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MemoryCategory.entries.forEach { cat ->
                            FilterChip(selected = category == cat, onClick = { category = cat }, label = { Text(cat.label) })
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Mark as Sensitive", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = isSensitive, onCheckedChange = { isSensitive = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveMemory(editingMemory?.id ?: 0L, title, content, category, isSensitive)
                        showCreate = false
                        editingMemory = null
                    },
                    enabled = title.isNotBlank() && content.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showCreate = false
                    editingMemory = null
                }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResearchScreen(
    viewModel: KnowledgeAndSettingsViewModel,
    deviceManager: DeviceIntegrationManager,
    initialTab: Int = 0,
    showHeader: Boolean = true,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var activeTab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab) }
    var docQuery by remember { mutableStateOf("") }
    var askDocTarget by remember { mutableStateOf<KnowledgeDocumentEntity?>(null) }
    var webQuery by remember { mutableStateOf("") }

    val docPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            deviceManager.takePersistableUriPermission(uri)
            viewModel.importKnowledgeDocument(context, uri)
        }
    }

    val filteredDocs = remember(state.knowledgeDocs, docQuery) {
        if (docQuery.isBlank()) state.knowledgeDocs
        else state.knowledgeDocs.filter {
            it.title.contains(docQuery, ignoreCase = true) ||
                it.extractedText.contains(docQuery, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        if (showHeader) {
            item(key = "research_top") {
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                    Text("Knowledge Base & Research", style = MaterialTheme.typography.headlineMedium)
                    TabRow(selectedTabIndex = activeTab) {
                        Tab(selected = activeTab == 0, onClick = { activeTab = 0 }, text = { Text("Documents (${state.knowledgeDocs.size})") })
                        Tab(selected = activeTab == 1, onClick = { activeTab = 1 }, text = { Text("Web Research") })
                    }
                }
            }
        }

        if (activeTab == 0) {
            item(key = "docs_controls") {
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Import PDF or text files safely via Android SAF.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = { docPickerLauncher.launch(arrayOf("application/pdf", "text/*", "application/json")) }) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Import")
                        }
                    }
                    PdaSearchField(query = docQuery, onQueryChange = { docQuery = it }, placeholder = "Search imported documents...")
                }
            }

            if (state.docAiLoading || state.docAiText.isNotBlank() || state.docAiError != null) {
                item(key = "doc_ai_result") {
                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(state.docAiTitle.ifBlank { "Document AI Analysis" }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = viewModel::clearDocAiOutput) { Text("Close") }
                        }
                        Text(
                            text = "Prompt-injection isolation active: document content is treated strictly as untrusted data.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (state.docAiLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                        state.docAiError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        if (state.docAiText.isNotBlank()) Text(state.docAiText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            if (filteredDocs.isEmpty()) {
                item(key = "docs_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.Description,
                        title = "No knowledge documents",
                        description = "Import a PDF, Markdown, CSV, or plain text file to search, summarize, or ask AI questions.",
                        actionLabel = "Import Document",
                        onAction = { docPickerLauncher.launch(arrayOf("application/pdf", "text/*")) }
                    )
                }
            } else {
                items(items = filteredDocs, key = { "doc_${it.id}" }) { doc ->
                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(doc.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "${doc.pageCount} page(s) • ${doc.extractedText.length} chars",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { viewModel.deleteKnowledgeDocument(doc.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete document")
                            }
                        }
                        if (doc.summaryText.isNotBlank()) {
                            Text(doc.summaryText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                        } else {
                            Text(doc.extractedText.take(180), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            OutlinedButton(onClick = { viewModel.summarizeDocument(doc) }) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" Summarize")
                            }
                            OutlinedButton(onClick = { askDocTarget = doc }) {
                                Text("Ask AI")
                            }
                        }
                    }
                }
            }
        } else {
            item(key = "research_header") {
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                    Text(
                        text = "Verifiable sources with timestamps. Never generates fake URLs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SearchProviderType.entries.forEach { p ->
                            FilterChip(
                                selected = state.preferences.searchProvider == p,
                                onClick = { viewModel.updateSearchProvider(p) },
                                label = { Text(p.label) }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                        OutlinedTextField(value = webQuery, onValueChange = { webQuery = it }, label = { Text("Research topic...") }, singleLine = true, modifier = Modifier.weight(1f))
                        Button(onClick = { viewModel.performSearch(webQuery) }, enabled = webQuery.isNotBlank()) {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Search")
                        }
                    }
                }
            }

            when (val res = state.researchState) {
                ResearchUiState.Idle -> Unit
                ResearchUiState.Loading -> item(key = "res_loading") { PdaLoadingRow("Searching ${state.preferences.searchProvider.label}...") }
                is ResearchUiState.Unavailable -> item(key = "res_unavailable") {
                    PdaCard(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)) {
                        Text("Search Provider Unavailable", style = MaterialTheme.typography.titleMedium)
                        Text(res.reason, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                is ResearchUiState.Error -> item(key = "res_error") { PdaErrorBanner(message = res.message) }
                is ResearchUiState.Results -> {
                    item(key = "res_title") {
                        PdaSectionHeader(title = "Results (${res.hits.size})", subtitle = "Source: ${res.providerLabel}")
                    }
                    itemsIndexed(items = res.hits, key = { index, hit -> "${index}_${hit.url}" }) { _, hit ->
                        val ts = Instant.ofEpochMilli(hit.retrievedAtMillis)
                            .atZone(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("HH:mm"))
                        PdaCard(onClick = { deviceManager.openExternalUrl(hit.url) }) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(hit.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open link", modifier = Modifier.size(18.dp))
                            }
                            Text("${hit.url} • Retrieved $ts", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(hit.summary, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { viewModel.saveHitToKnowledgeBase(hit) }) { Text("Save to Knowledge Docs") }
                        }
                    }
                }
            }

            item(key = "history_header") {
                PdaSectionHeader(title = "Research History (${state.researchHistory.count { it.isSaved }} saved)")
            }
            items(items = state.researchHistory, key = { "hist_${it.id}" }) { item ->
                PdaCard {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.titleSmall)
                            Text("${item.providerName} • Query: ${item.query}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(
                            onClick = { deviceManager.openExternalUrl(item.url) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open source URL")
                        }
                        IconButton(
                            onClick = { viewModel.toggleResearchSaved(item) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(imageVector = if (item.isSaved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, contentDescription = "Bookmark source")
                        }
                        IconButton(
                            onClick = { viewModel.deleteResearchItem(item.id) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete research item")
                        }
                    }
                }
            }
        }
    }

    askDocTarget?.let { doc ->
        var q by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { askDocTarget = null },
            title = { Text("Ask AI • ${doc.title}") },
            text = {
                OutlinedTextField(
                    value = q,
                    onValueChange = { q = it },
                    label = { Text("Your question about this document") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.askDocumentQuestion(doc, q)
                        askDocTarget = null
                    },
                    enabled = q.isNotBlank()
                ) { Text("Ask") }
            },
            dismissButton = { TextButton(onClick = { askDocTarget = null }) { Text("Cancel") } }
        )
    }
}
