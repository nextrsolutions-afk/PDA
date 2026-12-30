package com.example.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PermDeviceInformation
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.navigation.PdaEmblem
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.PdaSpacing

@Composable
fun HelpAboutScreen(
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val versionInfo = remember(context) {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.versionName ?: "1.0"
        }.getOrDefault("1.0")
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("help_about_screen"),
        contentPadding = PaddingValues(PdaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        item(key = "about_identity") {
            PdaCard(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PdaEmblem(size = 40.dp)
                    Spacer(modifier = Modifier.width(PdaSpacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("PDA — Personal Digital Assistant", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Version $versionInfo • ${context.packageName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.height(PdaSpacing.sm))
                Text(
                    text = "Native Kotlin & Jetpack Compose personal management, automation, research, and AI assistant engineered for privacy-first local storage.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "about_voice") {
            PdaCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(PdaSpacing.sm))
                    Text("Voice Activation & Speech", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PdaStatusChip(
                        label = "Phrase: \"Hello PDA\"",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    PdaStatusChip(
                        label = "EN • UR • Roman UR",
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                Text(
                    text = "Tap the Microphone button in Chat or on the Home Assistant card to speak naturally. Enable hands-free in-app listening in Settings > Voice & Speech.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "about_privacy") {
            PdaCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(PdaSpacing.sm))
                    Text("Privacy-First Guarantees", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                Text(
                    text = "• Local Room SQLite storage for tasks, notes, planner, finance, learning, and personal memory.\n" +
                        "• Android Keystore AES encryption for optional custom API keys and connector tokens.\n" +
                        "• Explicit human confirmation before high-risk autonomous agent tools execute.\n" +
                        "• Local Private Mode and External Lockdown block all outbound AI and web calls immediately.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "about_shortcuts_header") {
            PdaSectionHeader(title = "Quick Navigation")
        }

        item(key = "about_shortcuts") {
            Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                HelpNavCard("Privacy & Security Center", "Modes, PII redaction, lockdown & access log", Icons.Rounded.Security) {
                    onNavigate(PdaRoute.PrivacyCenter)
                }
                HelpNavCard("API Management", "Configure Gemini, OpenAI, Anthropic, or local endpoints", Icons.Rounded.Key) {
                    onNavigate(PdaRoute.ApiManagement)
                }
                HelpNavCard("Edit Dashboard", "Reorder, resize, show/hide, or reset dashboard widgets", Icons.Rounded.DashboardCustomize) {
                    onNavigate(PdaRoute.EditDashboard)
                }
                HelpNavCard("Integrations & Device Tools", "GitHub, webhooks, email/SMS drafts & permissions", Icons.Rounded.PermDeviceInformation) {
                    onNavigate(PdaRoute.Integrations)
                }
                HelpNavCard("Settings & Backup", "Appearance, voice, memory, JSON export & restore", Icons.Rounded.Settings) {
                    onNavigate(PdaRoute.Settings)
                }
            }
        }
    }
}

@Composable
private fun HelpNavCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    PdaCard(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.width(PdaSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Open $title", modifier = Modifier.size(18.dp))
        }
    }
}
