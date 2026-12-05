package com.example.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.PdaAppContainer
import com.example.core.security.SecurityScope
import com.example.core.security.SecurityVerifyOutcome
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaDestructiveButton
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.components.PdaSwitchRow
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SecurityCenterScreen(
    container: PdaAppContainer,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val security = container.securityCenterManager
    val state by security.snapshot.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        security.refreshSnapshot()
    }

    var statusMessage by remember { mutableStateOf<String?>(null) }
    var editingScope by remember { mutableStateOf<SecurityScope?>(null) }
    var removingScope by remember { mutableStateOf<SecurityScope?>(null) }
    var showRecoveryDialog by remember { mutableStateOf(false) }
    var showRegenRecoveryDialog by remember { mutableStateOf(false) }
    var onceRecoveryCodeToDisplay by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("security_center_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        item(key = "sec_center_overview") {
            PdaCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Owner Authority & Security Center",
                        subtitle = "Zero-exposure salted PBKDF2-HMAC-SHA256 storage inside Android Keystore. Never shared with AI prompts, tools, logs, or backups.",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PdaStatusChip(
                        label = if (state.codeAConfigured) "Code A Set" else "Code A Not Set",
                        containerColor = if (state.codeAConfigured) LocalPdaColors.current.successContainer else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (state.codeAConfigured) LocalPdaColors.current.success else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    PdaStatusChip(
                        label = if (state.codeBConfigured) "Code B Set" else "Code B Not Set",
                        containerColor = if (state.codeBConfigured) LocalPdaColors.current.successContainer else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (state.codeBConfigured) LocalPdaColors.current.success else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    PdaStatusChip(
                        label = if (state.recoveryCodeConfigured) "Offline Recovery Ready" else "No Recovery Code",
                        containerColor = if (state.recoveryCodeConfigured) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (state.recoveryCodeConfigured) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                statusMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(8.dp))
                    PdaStatusChip(
                        label = msg,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        // Code A
        item(key = "sec_code_a") {
            SecurityScopeCard(
                scope = SecurityScope.CODE_A,
                configured = state.codeAConfigured,
                unlocked = state.codeASessionUnlocked,
                lockedUntilMillis = state.codeALockedUntilMillis,
                onSetupOrChange = { editingScope = SecurityScope.CODE_A },
                onRemove = { removingScope = SecurityScope.CODE_A }
            )
        }

        // Code B
        item(key = "sec_code_b") {
            SecurityScopeCard(
                scope = SecurityScope.CODE_B,
                configured = state.codeBConfigured,
                unlocked = state.codeBSessionUnlocked,
                lockedUntilMillis = state.codeBLockedUntilMillis,
                onSetupOrChange = { editingScope = SecurityScope.CODE_B },
                onRemove = { removingScope = SecurityScope.CODE_B }
            )
        }

        // Biometrics & Session Control
        item(key = "sec_biometrics") {
            PdaCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Fingerprint, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Biometric & Session Controls",
                        subtitle = if (state.biometricHardwareAvailable) {
                            "Device biometric hardware enrolled and ready"
                        } else {
                            "No biometric hardware/enrollment detected; PIN/passphrase fallback applies"
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                PdaSwitchRow(
                    title = "Allow Biometric Unlock for Protected Gates",
                    subtitle = "Uses Android BiometricPrompt before falling back to Code A / Code B",
                    checked = state.biometricEnabled,
                    onCheckedChange = { enabled ->
                        val res = security.setBiometricEnabled(enabled)
                        statusMessage = res.fold(
                            onSuccess = { if (it) "Biometric unlock enabled." else "Biometric unlock disabled." },
                            onFailure = { it.localizedMessage ?: "Biometric unavailable." }
                        )
                    },
                    switchTestTag = "biometric_unlock_switch"
                )
                Spacer(modifier = Modifier.height(6.dp))
                PdaSecondaryButton(
                    label = "Lock All Active Security Sessions Now",
                    icon = Icons.Rounded.Lock,
                    onClick = {
                        security.lockAllSessions()
                        statusMessage = "Locked all active Code A, Code B, and ordinary-setting authorizations."
                    },
                    modifier = Modifier.testTag("lock_all_sessions_button")
                )
            }
        }

        // Offline One-Time Recovery
        item(key = "sec_recovery") {
            PdaCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Offline One-Time Recovery Code",
                        subtitle = "Generated once locally as a salted hash. Use it offline if you forget Code A or Code B.",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PdaPrimaryButton(
                        label = "Recover Forgot Code",
                        enabled = state.recoveryCodeConfigured,
                        onClick = { showRecoveryDialog = true },
                        modifier = Modifier.testTag("recover_code_button")
                    )
                    PdaSecondaryButton(
                        label = "Rotate Recovery Code",
                        icon = Icons.Rounded.Refresh,
                        enabled = state.codeAConfigured || state.codeBConfigured,
                        onClick = { showRegenRecoveryDialog = true },
                        modifier = Modifier.testTag("rotate_recovery_button")
                    )
                }
            }
        }

        // Redacted Local Security Audit Log
        item(key = "sec_audit_log") {
            PdaCard {
                PdaSectionHeader(
                    title = "Security Audit Log (${state.auditEvents.size})",
                    subtitle = "Redacted local security events (session TTL ${state.sessionTtlMinutes}m + background lock). No PINs, hashes, or recovery codes are ever recorded."
                )
                Spacer(modifier = Modifier.height(6.dp))
                if (state.auditEvents.isEmpty()) {
                    Text(
                        "No security events recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val fmt = remember {
                        java.time.format.DateTimeFormatter.ofPattern("MMM dd HH:mm:ss")
                            .withZone(java.time.ZoneId.systemDefault())
                    }
                    state.auditEvents.take(15).forEach { ev ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "${ev.eventType} • ${ev.scopeLabel}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = ev.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = fmt.format(java.time.Instant.ofEpochMilli(ev.timestampMillis)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    // Set / Change Code Dialog
    editingScope?.let { targetScope ->
        val alreadySet = if (targetScope == SecurityScope.CODE_A) state.codeAConfigured else state.codeBConfigured
        var currentCode by remember { mutableStateOf("") }
        var newCode by remember { mutableStateOf("") }
        var confirmCode by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { editingScope = null },
            title = { Text(if (alreadySet) "Change ${targetScope.name}" else "Create ${targetScope.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(targetScope.description, style = MaterialTheme.typography.bodySmall)
                    if (alreadySet) {
                        OutlinedTextField(
                            value = currentCode,
                            onValueChange = { currentCode = it },
                            label = { Text("Current ${targetScope.name}") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("current_security_code_input")
                        )
                    }
                    OutlinedTextField(
                        value = newCode,
                        onValueChange = { newCode = it },
                        label = { Text("New Code (min 4 characters)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("new_security_code_input")
                    )
                    OutlinedTextField(
                        value = confirmCode,
                        onValueChange = { confirmCode = it },
                        label = { Text("Confirm New Code") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("confirm_security_code_input")
                    )
                    err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newCode.trim() != confirmCode.trim()) {
                            err = "Confirmation code does not match."
                            return@Button
                        }
                        val res = security.setOrChangeCode(targetScope, newCode, currentCode)
                        if (res.success) {
                            statusMessage = res.message
                            editingScope = null
                            if (!res.generatedRecoveryCodeOnce.isNullOrBlank()) {
                                onceRecoveryCodeToDisplay = res.generatedRecoveryCodeOnce
                            }
                        } else {
                            err = res.message
                        }
                    },
                    modifier = Modifier.testTag("save_security_code_button")
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingScope = null }) { Text("Cancel") } }
        )
    }

    // Remove Code Dialog
    removingScope?.let { targetScope ->
        var currentCode by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { removingScope = null },
            title = { Text("Remove ${targetScope.name}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter your current ${targetScope.name} to remove protection.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = currentCode,
                        onValueChange = { currentCode = it },
                        label = { Text("Current ${targetScope.name}") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val res = security.removeCode(targetScope, currentCode)
                        if (res.success) {
                            statusMessage = res.message
                            removingScope = null
                        } else {
                            err = res.message
                        }
                    }
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removingScope = null }) { Text("Cancel") } }
        )
    }

    // Recover Forgot Code Dialog
    if (showRecoveryDialog) {
        var recInput by remember { mutableStateOf("") }
        var targetScope by remember { mutableStateOf(SecurityScope.CODE_B) }
        var newCode by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showRecoveryDialog = false },
            title = { Text("Offline Code Recovery") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Verify with your one-time offline recovery code to reset Code A or Code B locally.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { targetScope = SecurityScope.CODE_A },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(if (targetScope == SecurityScope.CODE_A) "✓ Code A" else "Code A")
                        }
                        OutlinedButton(
                            onClick = { targetScope = SecurityScope.CODE_B },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(if (targetScope == SecurityScope.CODE_B) "✓ Code B" else "Code B")
                        }
                    }
                    OutlinedTextField(
                        value = recInput,
                        onValueChange = { recInput = it },
                        label = { Text("One-Time Recovery Code (e.g. PDA-...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("recovery_code_input")
                    )
                    OutlinedTextField(
                        value = newCode,
                        onValueChange = { newCode = it },
                        label = { Text("New ${targetScope.name}") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("recovery_new_code_input")
                    )
                    err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val res = security.recoverAndResetCode(recInput, targetScope, newCode)
                        if (res.success) {
                            statusMessage = res.message
                            showRecoveryDialog = false
                            if (!res.generatedRecoveryCodeOnce.isNullOrBlank()) {
                                onceRecoveryCodeToDisplay = res.generatedRecoveryCodeOnce
                            }
                        } else {
                            err = res.message
                        }
                    },
                    modifier = Modifier.testTag("confirm_recovery_button")
                ) { Text("Reset Code") }
            },
            dismissButton = { TextButton(onClick = { showRecoveryDialog = false }) { Text("Cancel") } }
        )
    }

    // Rotate Recovery Code Dialog
    if (showRegenRecoveryDialog) {
        var authCode by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showRegenRecoveryDialog = false },
            title = { Text("Rotate Offline Recovery Code") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter your active security code (${if (state.codeBConfigured) "Code B" else "Code A"}) to invalidate the old recovery code and generate a new one.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = authCode,
                        onValueChange = { authCode = it },
                        label = { Text("Active Security Code") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val res = security.regenerateRecoveryCode(authCode)
                        if (res.success) {
                            statusMessage = res.message
                            showRegenRecoveryDialog = false
                            onceRecoveryCodeToDisplay = res.generatedRecoveryCodeOnce
                        } else {
                            err = res.message
                        }
                    }
                ) { Text("Generate") }
            },
            dismissButton = { TextButton(onClick = { showRegenRecoveryDialog = false }) { Text("Cancel") } }
        )
    }

    // Once-only Offline Recovery Display Dialog
    onceRecoveryCodeToDisplay?.let { code ->
        RecoveryCodeOnceDialog(
            code = code,
            context = context,
            onDismiss = { onceRecoveryCodeToDisplay = null }
        )
    }

    if (activity != null && false) {
        // Keeps unused warning away if needed
    }
}

@Composable
private fun RecoveryCodeOnceDialog(
    code: String,
    context: Context,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Save Your One-Time Recovery Code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Write down or copy this recovery code now. PDA only stores its salted hash and will NEVER display this code again.",
                    style = MaterialTheme.typography.bodySmall
                )
                PdaCard(containerColor = MaterialTheme.colorScheme.surface) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = code,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val clip = ClipData.newPlainText("PDA Recovery Code", code).apply {
                                    description.extras = android.os.PersistableBundle().apply {
                                        val sensitiveKey = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                            android.content.ClipDescription.EXTRA_IS_SENSITIVE
                                        } else {
                                            "android.content.extra.IS_SENSITIVE"
                                        }
                                        putBoolean(sensitiveKey, true)
                                    }
                                }
                                cm?.setPrimaryClip(clip)
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.testTag("dismiss_recovery_code_once_button")
            ) {
                Text("I Saved It Offline")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SecurityScopeCard(
    scope: SecurityScope,
    configured: Boolean,
    unlocked: Boolean,
    lockedUntilMillis: Long,
    onSetupOrChange: () -> Unit,
    onRemove: () -> Unit
) {
    val now = System.currentTimeMillis()
    val lockedSecs = if (lockedUntilMillis > now) ((lockedUntilMillis - now) / 1000L).coerceAtLeast(1L) else 0L
    PdaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (configured && !unlocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                PdaSectionHeader(
                    title = scope.title,
                    subtitle = scope.description
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PdaStatusChip(
                label = when {
                    lockedSecs > 0L -> "Locked (${lockedSecs}s)"
                    !configured -> "Not Configured"
                    unlocked -> "Configured • Session Unlocked"
                    else -> "Configured • Protected"
                },
                containerColor = if (configured) LocalPdaColors.current.successContainer else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (configured) LocalPdaColors.current.success else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PdaPrimaryButton(
                label = if (configured) "Change Code" else "Create Code",
                icon = Icons.Rounded.Security,
                onClick = onSetupOrChange,
                modifier = Modifier.testTag("setup_${scope.name.lowercase()}_button")
            )
            if (configured) {
                PdaDestructiveButton(
                    label = "Remove",
                    onClick = onRemove
                )
            }
        }
    }
}

/**
 * Reusable fail-closed Compose gate requiring configured & active Code A, Code B, or BiometricPrompt
 * before revealing sensitive screens. If unconfigured, enforces inline Owner Security Setup first.
 */
@Composable
fun SecurityGateContainer(
    container: PdaAppContainer,
    scope: SecurityScope,
    reasonTitle: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val security = container.securityCenterManager
    val secState by security.snapshot.collectAsStateWithLifecycle()
    var pendingRecoveryCode by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        security.refreshSnapshot()
    }

    val isConfigured = when (scope) {
        SecurityScope.CODE_A -> secState.codeAConfigured
        SecurityScope.CODE_B -> secState.codeBConfigured
    }
    val isUnlocked = when (scope) {
        SecurityScope.CODE_A -> secState.codeASessionUnlocked
        SecurityScope.CODE_B -> secState.codeBSessionUnlocked
    }

    pendingRecoveryCode?.let { code ->
        RecoveryCodeOnceDialog(
            code = code,
            context = context,
            onDismiss = { pendingRecoveryCode = null }
        )
    }

    if (isConfigured && isUnlocked) {
        content()
        return
    }

    if (!isConfigured) {
        var newCode by remember { mutableStateOf("") }
        var confirmCode by remember { mutableStateOf("") }
        var setupError by remember { mutableStateOf<String?>(null) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("security_setup_gate_${scope.name.lowercase()}"),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PdaCard(modifier = Modifier.fillMaxWidth(0.92f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Required Security Setup",
                        subtitle = "$reasonTitle — create ${scope.name} first to unlock this protected area."
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = scope.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = newCode,
                    onValueChange = { newCode = it },
                    label = { Text("Create ${scope.name} (min 4 characters)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("gate_setup_new_code_${scope.name.lowercase()}")
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = confirmCode,
                    onValueChange = { confirmCode = it },
                    label = { Text("Confirm ${scope.name}") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("gate_setup_confirm_code_${scope.name.lowercase()}")
                )
                setupError?.let {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PdaPrimaryButton(
                        label = "Create & Unlock",
                        onClick = {
                            if (newCode.trim() != confirmCode.trim()) {
                                setupError = "Confirmation code does not match."
                                return@PdaPrimaryButton
                            }
                            val res = security.setOrChangeCode(scope, newCode)
                            if (res.success) {
                                newCode = ""
                                confirmCode = ""
                                setupError = null
                                if (!res.generatedRecoveryCodeOnce.isNullOrBlank()) {
                                    pendingRecoveryCode = res.generatedRecoveryCodeOnce
                                }
                            } else {
                                setupError = res.message
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("gate_setup_submit_${scope.name.lowercase()}")
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                TextButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Text("Go Back")
                }
            }
        }
        return
    }

    var codeInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("security_gate_${scope.name.lowercase()}"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        PdaCard(modifier = Modifier.fillMaxWidth(0.92f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                PdaSectionHeader(
                    title = reasonTitle,
                    subtitle = "Protected by ${scope.title}"
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = codeInput,
                onValueChange = { codeInput = it },
                label = { Text("Enter ${scope.name}") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("gate_code_input_${scope.name.lowercase()}")
            )
            errorMsg?.let {
                Spacer(modifier = Modifier.height(6.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PdaPrimaryButton(
                    label = "Unlock",
                    onClick = {
                        when (val outcome = security.verifyCode(scope, codeInput)) {
                            is SecurityVerifyOutcome.Verified -> {
                                codeInput = ""
                                errorMsg = null
                            }
                            is SecurityVerifyOutcome.InvalidCode ->
                                errorMsg = "Incorrect code (${outcome.attemptsRemaining} attempts left before lockout)."
                            is SecurityVerifyOutcome.LockedOut ->
                                errorMsg = "Too many failed attempts. Locked for ${outcome.remainingSeconds}s."
                            is SecurityVerifyOutcome.Error ->
                                errorMsg = outcome.message
                        }
                    },
                    modifier = Modifier.weight(1f).testTag("gate_unlock_button_${scope.name.lowercase()}")
                )
                if (secState.biometricEnabled && activity != null) {
                    PdaSecondaryButton(
                        label = "Biometric",
                        icon = Icons.Rounded.Fingerprint,
                        onClick = {
                            security.promptBiometric(
                                activity = activity,
                                scope = scope,
                                onVerified = { errorMsg = null },
                                onErrorOrFallback = { msg -> errorMsg = msg }
                            )
                        },
                        modifier = Modifier.testTag("gate_biometric_button_${scope.name.lowercase()}")
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            TextButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                Text("Go Back")
            }
        }
    }
}
