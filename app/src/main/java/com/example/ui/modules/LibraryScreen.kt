package com.example.ui.modules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.device.DeviceIntegrationManager
import com.example.ui.components.PdaSegmentedControl
import com.example.ui.navigation.PdaRoute
import com.example.ui.productivity.NotesScreen
import com.example.ui.productivity.ProductivityViewModel
import com.example.ui.settings.KnowledgeAndSettingsViewModel
import com.example.ui.settings.ResearchScreen
import com.example.ui.theme.PdaSpacing

enum class LibraryTab(val label: String) {
    DOCUMENTS("Docs"),
    RESEARCH("Research"),
    NOTES("Notes"),
    LEARNING("Learning")
}

@Composable
fun LibraryScreen(
    productivityViewModel: ProductivityViewModel,
    lifeModulesViewModel: LifeModulesViewModel,
    settingsViewModel: KnowledgeAndSettingsViewModel,
    deviceManager: DeviceIntegrationManager,
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by rememberSaveable { mutableStateOf(LibraryTab.DOCUMENTS) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("library_screen")
    ) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = PdaSpacing.sm, vertical = PdaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Your Library",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = { onNavigate(PdaRoute.Memory) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("library_memory_button")
                    ) {
                        Icon(Icons.Rounded.Psychology, contentDescription = null)
                        Text(" Memory")
                    }
                }
                PdaSegmentedControl(
                    options = LibraryTab.entries,
                    selectedOption = selectedTab,
                    labelProvider = { it.label },
                    onOptionSelected = { selectedTab = it },
                    modifier = Modifier.testTag("library_tab_selector")
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("library_content_${selectedTab.name.lowercase()}")
        ) {
            when (selectedTab) {
                LibraryTab.DOCUMENTS -> ResearchScreen(
                    viewModel = settingsViewModel,
                    deviceManager = deviceManager,
                    initialTab = 0,
                    showHeader = false
                )
                LibraryTab.RESEARCH -> ResearchScreen(
                    viewModel = settingsViewModel,
                    deviceManager = deviceManager,
                    initialTab = 1,
                    showHeader = false
                )
                LibraryTab.NOTES -> NotesScreen(
                    viewModel = productivityViewModel,
                    showTitle = false
                )
                LibraryTab.LEARNING -> LearningScreen(
                    viewModel = lifeModulesViewModel,
                    showTitle = false
                )
            }
        }
    }
}
