package com.example.ui.workspace

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.components.PdaEmptyState
import com.example.ui.theme.LocalPdaColors
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.core.integrations.GmailAttachmentMeta
import com.example.core.integrations.GmailMailbox
import com.example.core.integrations.GmailMessageDetail
import com.example.data.local.entity.GoogleAccountEntity
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.PdaSpacing
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GmailWorkspaceScreen(
    viewModel: WorkspaceViewModel,
    initialAccountKey: String = "",
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(initialAccountKey, state.accounts) {
        val target = initialAccountKey.ifBlank { state.selectedAccountKey }
        if (target.isNotBlank() && state.selectedAccountKey != target) {
            viewModel.selectAccount(target)
        }
        if (target.isNotBlank() && state.gmailMessages.isEmpty() && !state.gmailLoading) {
            viewModel.loadGmailMessages(target, resetPagination = true)
        }
    }

    var saveToDeviceFile by remember { mutableStateOf<File?>(null) }
    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val src = saveToDeviceFile
        if (uri != null && src != null) {
            viewModel.exportFileToSafUri(context, src, uri)
        }
        saveToDeviceFile = null
    }

    var previewImageFile by remember { mutableStateOf<Pair<String, File>?>(null) }
    var previewVideoFile by remember { mutableStateOf<Pair<String, File>?>(null) }
    var saveToDriveTarget by remember { mutableStateOf<Pair<String, GmailAttachmentMeta>?>(null) }

    val detail = state.selectedEmailDetail
    if (detail != null) {
        BackHandler { viewModel.closeEmailDetail() }
        GmailDetailView(
            detail = detail,
            accountKey = state.selectedAccountKey,
            accounts = state.accounts,
            showExternalImages = state.showExternalEmailImages,
            cachedAttachments = state.cachedAttachments,
            attachmentProgress = state.attachmentProgress,
            progressKeyOf = viewModel::attachmentProgressKey,
            onBack = viewModel::closeEmailDetail,
            onToggleExternalImages = viewModel::toggleExternalEmailImages,
            onDownloadAttachment = { att -> viewModel.downloadAttachment(state.selectedAccountKey, detail.id, att) },
            onCancelDownload = { att -> viewModel.cancelAttachmentDownload(detail.id, att) },
            onPreviewImage = { att, file -> previewImageFile = att.filename to file },
            onPlayVideo = { att, file -> previewVideoFile = att.filename to file },
            onOpenExternal = { att, file -> viewModel.openFileWithExternalApp(context, file, att.mimeType) },
            onSaveToDevice = { att, file ->
                saveToDeviceFile = file
                saveDocumentLauncher.launch(att.filename)
            },
            onSaveToDrive = { att -> saveToDriveTarget = detail.id to att },
            modifier = modifier
        )
    } else {
        Column(
            modifier = modifier
                .fillMaxSize()
                .testTag("gmail_workspace_screen")
        ) {
            // Account & Search Bar Header
            PdaCard(modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.xs)) {
                if (state.accounts.isEmpty()) {
                    Text("No Google account connected.", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(6.dp))
                    PdaPrimaryButton(
                        label = "Connect Google Account",
                        icon = Icons.Rounded.Folder,
                        onClick = { onNavigate(PdaRoute.GoogleAccountsHub) }
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        state.accounts.forEach { acct ->
                            FilterChip(
                                selected = state.selectedAccountKey == acct.accountKey,
                                onClick = {
                                    viewModel.selectAccount(acct.accountKey)
                                    viewModel.loadGmailMessages(acct.accountKey, resetPagination = true)
                                },
                                shape = androidx.compose.foundation.shape.CircleShape,
                                label = { Text(acct.email, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GmailMailbox.entries.forEach { mb ->
                            FilterChip(
                                selected = state.gmailMailbox == mb,
                                onClick = { viewModel.selectMailbox(mb, state.selectedAccountKey) },
                                shape = androidx.compose.foundation.shape.CircleShape,
                                label = { Text(mb.displayName) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = state.gmailQuery,
                            onValueChange = viewModel::updateGmailQuery,
                            placeholder = { Text("Search Gmail messages...") },
                            singleLine = true,
                            shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("gmail_search_input")
                        )
                        IconButton(
                            onClick = { viewModel.loadGmailMessages(state.selectedAccountKey, resetPagination = true) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = "Search Gmail")
                        }
                        IconButton(
                            onClick = { viewModel.loadGmailMessages(state.selectedAccountKey, resetPagination = true) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Gmail")
                        }
                    }
                }
                state.statusMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (state.gmailLoading) {
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(PdaSpacing.md),
                verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
            ) {
                if (state.accounts.isNotEmpty() && state.gmailMessages.isEmpty() && !state.gmailLoading) {
                    item(key = "gmail_empty") {
                        PdaEmptyState(
                            icon = Icons.Rounded.Email,
                            title = "No messages loaded",
                            description = "Tap Refresh or enter a search query to browse ${state.gmailMailbox.displayName}.",
                            actionLabel = "Refresh Mailbox",
                            onAction = { viewModel.loadGmailMessages(state.selectedAccountKey, resetPagination = true) }
                        )
                    }
                }
                items(items = state.gmailMessages, key = { it.id }) { msg ->
                    val senderInitial = msg.from.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "M"
                    PdaCard(
                        onClick = { viewModel.openEmailDetail(state.selectedAccountKey, msg.id) },
                        modifier = Modifier.testTag("gmail_message_${msg.id}")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.85f)
                                            )
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = senderInitial,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = msg.from.ifBlank { "Unknown Sender" },
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (msg.hasAttachments) {
                                        Icon(
                                            imageVector = Icons.Rounded.AttachFile,
                                            contentDescription = "Has attachments",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = msg.subject,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (msg.snippet.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = msg.snippet,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                if (state.gmailNextPageToken != null) {
                    item(key = "gmail_load_more") {
                        PdaSecondaryButton(
                            label = "Load More Emails",
                            icon = Icons.Rounded.Refresh,
                            onClick = { viewModel.loadGmailMessages(state.selectedAccountKey, resetPagination = false) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    previewImageFile?.let { (name, file) ->
        AlertDialog(
            onDismissRequest = { previewImageFile = null },
            title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                AsyncImage(
                    model = file,
                    contentDescription = "Image preview $name",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 380.dp)
                )
            },
            confirmButton = {
                PdaSecondaryButton(
                    label = "Open With",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = { viewModel.openFileWithExternalApp(context, file, "image/*") }
                )
            },
            dismissButton = { TextButton(onClick = { previewImageFile = null }) { Text("Close") } }
        )
    }

    previewVideoFile?.let { (name, file) ->
        AlertDialog(
            onDismissRequest = { previewVideoFile = null },
            title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp)
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    val controller = MediaController(ctx)
                                    controller.setAnchorView(this)
                                    setMediaController(controller)
                                    setVideoPath(file.absolutePath)
                                    setOnPreparedListener { mp ->
                                        mp.isLooping = false
                                        start()
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Text(
                        text = "Tip: Tap 'Open With System Player' for full-screen hardware player or unsupported codecs.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                PdaSecondaryButton(
                    label = "Open With System Player",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = { viewModel.openFileWithExternalApp(context, file, "video/*") }
                )
            },
            dismissButton = { TextButton(onClick = { previewVideoFile = null }) { Text("Close") } }
        )
    }

    saveToDriveTarget?.let { (msgId, att) ->
        SaveAttachmentToDriveDialog(
            attachment = att,
            accounts = state.accounts,
            initialAccountKey = state.selectedAccountKey,
            onDismiss = { saveToDriveTarget = null },
            onSave = { targetAcctKey, folderId ->
                saveToDriveTarget = null
                viewModel.saveAttachmentToDriveAccount(
                    sourceAccountKey = state.selectedAccountKey,
                    targetDriveAccountKey = targetAcctKey,
                    messageId = msgId,
                    attachment = att,
                    folderId = folderId
                )
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GmailDetailView(
    detail: GmailMessageDetail,
    accountKey: String,
    accounts: List<GoogleAccountEntity>,
    showExternalImages: Boolean,
    cachedAttachments: Map<String, File>,
    attachmentProgress: Map<String, Float>,
    progressKeyOf: (String, GmailAttachmentMeta) -> String,
    onBack: () -> Unit,
    onToggleExternalImages: (Boolean) -> Unit,
    onDownloadAttachment: (GmailAttachmentMeta) -> Unit,
    onCancelDownload: (GmailAttachmentMeta) -> Unit,
    onPreviewImage: (GmailAttachmentMeta, File) -> Unit,
    onPlayVideo: (GmailAttachmentMeta, File) -> Unit,
    onOpenExternal: (GmailAttachmentMeta, File) -> Unit,
    onSaveToDevice: (GmailAttachmentMeta, File) -> Unit,
    onSaveToDrive: (GmailAttachmentMeta) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var renderHtmlMode by remember(detail.id) { mutableStateOf(detail.sanitizedHtmlBody.isNotBlank()) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Inbox")
            }
            Text(
                text = detail.subject,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        PdaCard {
            Text("From: ${detail.from}", style = MaterialTheme.typography.labelLarge)
            if (detail.to.isNotBlank()) Text("To: ${detail.to}", style = MaterialTheme.typography.bodySmall)
            if (detail.date.isNotBlank()) Text("Date: ${detail.date}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (detail.sanitizedHtmlBody.isNotBlank()) {
                    FilterChip(
                        selected = renderHtmlMode,
                        onClick = { renderHtmlMode = true },
                        label = { Text("Rich HTML") }
                    )
                }
                FilterChip(
                    selected = !renderHtmlMode,
                    onClick = { renderHtmlMode = false },
                    label = { Text("Plain Text") }
                )
                if (detail.hasExternalImages && renderHtmlMode) {
                    FilterChip(
                        selected = showExternalImages,
                        onClick = { onToggleExternalImages(!showExternalImages) },
                        label = { Text(if (showExternalImages) "External Images ON" else "Show External Images") }
                    )
                }
            }
        }

        PdaCard {
            if (renderHtmlMode && detail.sanitizedHtmlBody.isNotBlank()) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.loadsImagesAutomatically = true
                            settings.blockNetworkImage = !showExternalImages
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val url = request?.url?.toString().orEmpty()
                                    if (url.startsWith("https://", ignoreCase = true)) {
                                        pendingExternalUrl = url
                                    }
                                    return true
                                }
                            }
                            loadDataWithBaseURL(null, detail.sanitizedHtmlBody, "text/html", "UTF-8", null)
                        }
                    },
                    update = { webView ->
                        webView.settings.blockNetworkImage = !showExternalImages
                        webView.loadDataWithBaseURL(null, detail.sanitizedHtmlBody, "text/html", "UTF-8", null)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 420.dp)
                )
            } else {
                Text(
                    text = detail.plainTextBody.ifBlank { detail.snippet },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        if (detail.attachments.isNotEmpty()) {
            PdaSectionHeader(
                title = "Attachments (${detail.attachments.size})",
                subtitle = "On-demand download; play videos/images inline or save to Drive"
            )
            detail.attachments.forEach { att ->
                val pKey = progressKeyOf(detail.id, att)
                val cachedFile = cachedAttachments[pKey]?.takeIf { it.exists() }
                val progress = attachmentProgress[pKey]

                PdaCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            imageVector = when {
                                att.isVideo -> Icons.Rounded.PlayCircle
                                att.isImage -> Icons.Rounded.Image
                                else -> Icons.Rounded.AttachFile
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(att.filename, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${att.mimeType} • ${Formatter.formatShortFileSize(context, att.sizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (cachedFile != null) {
                            PdaStatusChip(
                                label = "Cached",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    if (progress != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (progress != null) {
                            PdaSecondaryButton(
                                label = "Cancel",
                                icon = Icons.Rounded.Cancel,
                                onClick = { onCancelDownload(att) }
                            )
                        } else if (cachedFile == null) {
                            PdaPrimaryButton(
                                label = "Download",
                                icon = Icons.Rounded.Download,
                                onClick = { onDownloadAttachment(att) }
                            )
                        } else {
                            if (att.isImage) {
                                PdaPrimaryButton(
                                    label = "Preview Image",
                                    icon = Icons.Rounded.Visibility,
                                    onClick = { onPreviewImage(att, cachedFile) }
                                )
                            } else if (att.isVideo) {
                                PdaPrimaryButton(
                                    label = "Play Video",
                                    icon = Icons.Rounded.PlayCircle,
                                    onClick = { onPlayVideo(att, cachedFile) }
                                )
                            }
                            PdaSecondaryButton(
                                label = "Open With",
                                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                onClick = { onOpenExternal(att, cachedFile) }
                            )
                            PdaSecondaryButton(
                                label = "Save to Device",
                                icon = Icons.Rounded.SaveAlt,
                                onClick = { onSaveToDevice(att, cachedFile) }
                            )
                        }
                        if (accounts.isNotEmpty()) {
                            PdaSecondaryButton(
                                label = "Save to Drive",
                                icon = Icons.Rounded.CloudUpload,
                                onClick = { onSaveToDrive(att) }
                            )
                        }
                    }
                }
            }
        }
    }

    pendingExternalUrl?.let { url ->
        AlertDialog(
            onDismissRequest = { pendingExternalUrl = null },
            title = { Text("Open External Link?") },
            text = { Text(url, style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                PdaPrimaryButton(
                    label = "Open in Browser",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    onClick = {
                        pendingExternalUrl = null
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                )
            },
            dismissButton = { TextButton(onClick = { pendingExternalUrl = null }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SaveAttachmentToDriveDialog(
    attachment: GmailAttachmentMeta,
    accounts: List<GoogleAccountEntity>,
    initialAccountKey: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var targetAccount by remember { mutableStateOf(initialAccountKey.ifBlank { accounts.firstOrNull()?.accountKey.orEmpty() }) }
    var folderId by remember { mutableStateOf("root") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save Attachment to Drive") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("File: ${attachment.filename}", style = MaterialTheme.typography.titleSmall)
                Text("Target Google Account:", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    accounts.forEach { a ->
                        FilterChip(
                            selected = targetAccount == a.accountKey,
                            onClick = { targetAccount = a.accountKey },
                            label = { Text(a.email, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
                OutlinedTextField(
                    value = folderId,
                    onValueChange = { folderId = it },
                    label = { Text("Drive Folder ID (root or target folder)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            PdaPrimaryButton(
                label = "Save to Drive",
                icon = Icons.Rounded.CloudUpload,
                enabled = targetAccount.isNotBlank(),
                onClick = { onSave(targetAccount, folderId.ifBlank { "root" }) }
            )
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
