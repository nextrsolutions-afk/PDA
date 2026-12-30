package com.example.ui.settings

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.ToolCategory
import com.example.core.ai.ToolRiskLevel
import com.example.core.security.SecurityCenterManager
import com.example.core.security.SecurityScope
import com.example.data.local.entity.ToolConfigEntity
import com.example.data.repository.AiAndMemoryRepository
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolManagementScreen(
    aiMemoryRepo: AiAndMemoryRepository,
    securityCenterManager: SecurityCenterManager? = null,
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val configs by aiMemoryRepo.toolConfigs.collectAsStateWithLifecycle(initialValue = emptyList())
    val configMap = remember(configs) { configs.associateBy { it.toolName } }
    val scope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<ToolCategory?>(null) }
    var securityLockMessage by remember { mutableStateOf<String?>(null) }

    val catalog = AgentToolRegistry.toolCatalog
    val filteredTools = remember(catalog, searchQuery, selectedCategory) {
        val q = searchQuery.trim().lowercase()
        catalog.filter { desc ->
            (selectedCategory == null || desc.category == selectedCategory) &&
                (q.isEmpty() ||
                    desc.displayName.lowercase().contains(q) ||
                    desc.name.lowercase().contains(q) ||
                    desc.description.lowercase().contains(q))
        }
    }

    val enabledCount = remember(catalog, configMap) {
        catalog.count { desc -> configMap[desc.name]?.enabled ?: true }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("tool_management_screen"),
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(PdaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            item(key = "tools_header") {
                PdaCard {
                    PdaSectionHeader(
                        title = "Agent Tools & Capabilities",
                        subtitle = "$enabledCount of ${catalog.size} tools enabled for the AI agent"
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search tools") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.testTag("tool_search_clear")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Clear tool search"
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tool_search_input")
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = selectedCategory == null,
                            onClick = { selectedCategory = null },
                            label = { Text("All (${catalog.size})") },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                        ToolCategory.entries.forEach { cat ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = {
                                    selectedCategory = if (selectedCategory == cat) null else cat
                                },
                                label = { Text(cat.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onNavigate(PdaRoute.PermissionsCenter) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(" Permissions Center")
                        }
                        OutlinedButton(
                            onClick = { onNavigate(PdaRoute.AuditLog) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(" Audit Log")
                        }
                    }
                    securityLockMessage?.let { lockMsg ->
                        Spacer(modifier = Modifier.height(8.dp))
                        PdaStatusChip(
                            label = lockMsg,
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        PdaSecondaryButton(
                            label = "Open Security Center",
                            icon = Icons.Rounded.Shield,
                            onClick = { onNavigate(PdaRoute.SecurityCenter) },
                            modifier = Modifier.testTag("tools_open_security_center_button")
                        )
                    }
                }
            }

            if (filteredTools.isEmpty()) {
                item(key = "tools_empty_state") {
                    PdaCard(modifier = Modifier.testTag("tools_empty_state")) {
                        Text(
                            text = "No matching tools",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = "Try another search phrase or clear the selected category.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = {
                                searchQuery = ""
                                selectedCategory = null
                            }
                        ) {
                            Text("Clear filters")
                        }
                    }
                }
            } else items(items = filteredTools, key = { it.name }) { desc ->
                val cfg = configMap[desc.name] ?: ToolConfigEntity(toolName = desc.name)
                val pdaColors = LocalPdaColors.current
                val riskColors = when (desc.riskLevel) {
                    ToolRiskLevel.LOW -> pdaColors.successContainer to pdaColors.success
                    ToolRiskLevel.MEDIUM -> pdaColors.warningContainer to pdaColors.warning
                    ToolRiskLevel.HIGH -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.error
                }

                PdaCard(modifier = Modifier.testTag("tool_card_${desc.name}")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = desc.displayName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = desc.name,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = cfg.enabled,
                            onCheckedChange = { enabled ->
                                if (securityCenterManager?.isScopeUnlockedInSession(SecurityScope.CODE_B) != true) {
                                    securityLockMessage = "Locked: Unlock Owner Code B in Security Center before modifying tool access."
                                } else {
                                    securityLockMessage = null
                                    scope.launch {
                                        aiMemoryRepo.setToolEnabled(desc.name, enabled)
                                    }
                                }
                            },
                            modifier = Modifier.testTag("tool_toggle_${desc.name}")
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = desc.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        PdaStatusChip(
                            label = desc.riskLevel.label,
                            containerColor = riskColors.first,
                            contentColor = riskColors.second
                        )
                        PdaStatusChip(
                            label = if (desc.isReadOnly) "Read-Only" else "Action",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        PdaStatusChip(
                            label = desc.category.label,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (cfg.lastStatus != "NEVER") {
                            PdaStatusChip(
                                label = "Last: ${cfg.lastStatus}",
                                containerColor = if (cfg.lastStatus == "SUCCESS") {
                                    pdaColors.successContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                },
                                contentColor = if (cfg.lastStatus == "SUCCESS") {
                                    pdaColors.success
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                    }
                    cfg.lastExecutedAtMillis?.let { ts ->
                        val dateText = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ts))
                        Text(
                            text = "Last executed: $dateText" +
                                if (cfg.lastError.isNotBlank()) " • Error: ${cfg.lastError}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = if (cfg.lastError.isNotBlank()) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        }
    }
}
