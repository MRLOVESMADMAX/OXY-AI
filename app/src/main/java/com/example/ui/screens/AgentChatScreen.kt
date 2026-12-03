package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.agent.OxyMediaLoader
import com.example.data.model.AgentPersona
import com.example.data.model.ChatMessage
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxySettings
import com.example.data.model.OxyToolMode
import com.example.data.model.PromptTemplate
import com.example.ui.components.AgentTraceAccordion
import com.example.ui.components.CitedSourcesRow
import com.example.ui.components.LiveHtmlPreviewSheet
import com.example.ui.components.RichMarkdownContent
import com.example.ui.theme.ChatGptBg
import com.example.ui.theme.ChatGptBlue
import com.example.ui.theme.ChatGptBorder
import com.example.ui.theme.ChatGptBorderSubtle
import com.example.ui.theme.ChatGptComposerBg
import com.example.ui.theme.ChatGptGreen
import com.example.ui.theme.ChatGptOnWhite
import com.example.ui.theme.ChatGptRed
import com.example.ui.theme.ChatGptRedContainer
import com.example.ui.theme.ChatGptSidebarBg
import com.example.ui.theme.ChatGptSurface
import com.example.ui.theme.ChatGptSurfaceHigh
import com.example.ui.theme.ChatGptTextPrimary
import com.example.ui.theme.ChatGptTextSecondary
import com.example.ui.theme.ChatGptTextTertiary
import com.example.ui.theme.ChatGptWhite
import com.example.viewmodel.ComposerState
import com.example.viewmodel.DataLoadState
import com.example.viewmodel.StreamingDraft
import kotlinx.coroutines.launch

private data class StarterChipData(
    val icon: ImageVector,
    val label: String,
    val prompt: String,
    val toolMode: OxyToolMode,
    val tint: Color
)

private val chatGptStarterPills = listOf(
    StarterChipData(
        icon = Icons.Rounded.Language,
        label = "Search AI news",
        prompt = "Search latest AI news today and summarize the top highlights with sources",
        toolMode = OxyToolMode.SEARCH,
        tint = ChatGptBlue
    ),
    StarterChipData(
        icon = Icons.Rounded.Hub,
        label = "Analyze GitHub",
        prompt = "Read this GitHub: https://github.com/tashfeenahmed/freellmapi",
        toolMode = OxyToolMode.GITHUB,
        tint = ChatGptGreen
    ),
    StarterChipData(
        icon = Icons.Rounded.Code,
        label = "Build HTML app",
        prompt = "Build a sleek dark-mode interactive scientific calculator in a single HTML file with modern CSS and JavaScript so I can test it in Live Preview.",
        toolMode = OxyToolMode.AUTO,
        tint = ChatGptTextPrimary
    ),
    StarterChipData(
        icon = Icons.Rounded.AutoAwesome,
        label = "Hinglish ideas",
        prompt = "Give me 5 viral Hinglish content & startup ideas for MR_GAMING1141's OXY 4.1 open-source AI launch",
        toolMode = OxyToolMode.AUTO,
        tint = ChatGptTextSecondary
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentChatScreen(
    messagesState: DataLoadState<List<ChatMessage>>,
    composerState: ComposerState,
    streamingDraft: StreamingDraft?,
    activePersona: AgentPersona,
    settings: OxySettings,
    templates: List<PromptTemplate>,
    speakingMessageId: String?,
    onTextChange: (String) -> Unit,
    onVoiceResult: (String) -> Unit,
    onSelectToolMode: (OxyToolMode) -> Unit,
    onAttachImage: (android.net.Uri, android.graphics.Bitmap) -> Unit,
    onClearImage: () -> Unit,
    onAttachDocument: (com.example.data.model.AttachedDocument) -> Unit,
    onClearDocument: () -> Unit,
    onSend: () -> Unit,
    onStopStreaming: () -> Unit,
    onQuickPrompt: (String, OxyToolMode) -> Unit,
    onRetryFailed: () -> Unit,
    onDismissError: () -> Unit,
    onRegenerateLast: () -> Unit,
    onApplyTemplate: (PromptTemplate) -> Unit,
    onSaveMemory: (String) -> Unit,
    onToggleSpeak: (String, String) -> Unit,
    onShowToast: (String) -> Unit,
    onOpenStudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var previewHtmlCode by remember { mutableStateOf<String?>(null) }
    var showAttachToolsSheet by remember { mutableStateOf(false) }
    var showTemplateSheet by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val bmp = OxyMediaLoader.loadScaledBitmap(context, uri)
                if (bmp != null) {
                    onAttachImage(uri, bmp)
                } else {
                    onShowToast("Could not load selected image")
                }
            }
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val doc = OxyMediaLoader.readAttachedDocument(context, uri)
                if (doc != null) {
                    onAttachDocument(doc)
                } else {
                    onShowToast("Selected file is empty or unreadable as text")
                }
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                onVoiceResult(spoken)
            }
        }
    }

    val messages = (messagesState as? DataLoadState.Success)?.data.orEmpty()

    LaunchedEffect(messages.size, streamingDraft?.partialText?.length) {
        val total = messages.size + if (streamingDraft != null) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ChatGptBg),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .imePadding()
        ) {
            // Main Chat Canvas
            Box(modifier = Modifier.weight(1f)) {
                when {
                    messagesState is DataLoadState.Loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                color = ChatGptTextSecondary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }

                    messagesState is DataLoadState.Error -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ChatGptRedContainer,
                                border = BorderStroke(1.dp, ChatGptRed.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = messagesState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ChatGptTextPrimary,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    }

                    messages.isEmpty() && streamingDraft == null -> {
                        ChatGptZeroState(
                            activePersona = activePersona,
                            settings = settings,
                            onChipClick = { chip -> onQuickPrompt(chip.prompt, chip.toolMode) }
                        )
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(22.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("chat_message_list")
                        ) {
                            items(
                                items = messages,
                                key = { it.id.ifBlank { "${it.role}_${it.hashCode()}" } }
                            ) { msg ->
                                if (msg.role == "user") {
                                    ChatGptUserBubble(message = msg)
                                } else {
                                    ChatGptAssistantRow(
                                        message = msg,
                                        isSpeaking = speakingMessageId == msg.id,
                                        onCopyMessage = {
                                            clipboard.setText(AnnotatedString(msg.content))
                                            onShowToast("Copied")
                                        },
                                        onCopyCode = { code ->
                                            clipboard.setText(AnnotatedString(code))
                                            onShowToast("Code copied")
                                        },
                                        onShareCode = { code ->
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, code)
                                            }
                                            context.startActivity(Intent.createChooser(shareIntent, "Share code"))
                                        },
                                        onPreviewHtml = { html -> previewHtmlCode = html },
                                        onToggleSpeak = { onToggleSpeak(msg.id, msg.content) },
                                        onRemember = {
                                            val snippet = msg.content
                                                .replace(Regex("```[\\s\\S]*?```"), "")
                                                .replace(Regex("\\s+"), " ")
                                                .trim()
                                                .take(220)
                                            if (snippet.isNotBlank()) onSaveMemory(snippet)
                                        },
                                        onRegenerate = onRegenerateLast
                                    )
                                }
                            }

                            if (streamingDraft != null) {
                                item(key = "streaming_draft_row") {
                                    ChatGptStreamingRow(
                                        draft = streamingDraft,
                                        onCopyCode = { code ->
                                            clipboard.setText(AnnotatedString(code))
                                            onShowToast("Code copied")
                                        },
                                        onShareCode = { code ->
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, code)
                                            }
                                            context.startActivity(Intent.createChooser(shareIntent, "Share code"))
                                        },
                                        onPreviewHtml = { html -> previewHtmlCode = html }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Inline Error Banner with Retry
            AnimatedVisibility(visible = composerState.errorMessage != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ChatGptRedContainer,
                    border = BorderStroke(1.dp, ChatGptRed.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = ChatGptRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = composerState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = ChatGptTextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        if (composerState.lastFailedPrompt != null) {
                            TextButton(
                                onClick = onRetryFailed,
                                colors = ButtonDefaults.textButtonColors(contentColor = ChatGptWhite)
                            ) {
                                Text("Retry")
                            }
                        }
                        IconButton(onClick = onDismissError, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss error",
                                tint = ChatGptTextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Authentic ChatGPT Single Floating Pill Composer
            ChatGptFloatingComposer(
                composerState = composerState,
                isStreaming = streamingDraft?.active == true,
                onTextChange = onTextChange,
                onOpenAttachSheet = { showAttachToolsSheet = true },
                onToggleWebSearch = {
                    val next = if (composerState.selectedToolMode == OxyToolMode.SEARCH) {
                        OxyToolMode.AUTO
                    } else {
                        OxyToolMode.SEARCH
                    }
                    onSelectToolMode(next)
                },
                onResetToolMode = { onSelectToolMode(OxyToolMode.AUTO) },
                onVoiceClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to OXY 4.1 (English / Hinglish)")
                    }
                    runCatching { voiceLauncher.launch(intent) }
                        .onFailure { onShowToast("Voice input service not available on this device") }
                },
                onClearImage = onClearImage,
                onClearDocument = onClearDocument,
                onSend = onSend,
                onStop = onStopStreaming
            )
        }
    }

    if (previewHtmlCode != null) {
        LiveHtmlPreviewSheet(
            htmlContent = previewHtmlCode!!,
            onDismiss = { previewHtmlCode = null },
            onCopiedHtml = { onShowToast("HTML copied") }
        )
    }

    // ChatGPT-style "+" Attachments & Tools Sheet
    if (showAttachToolsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachToolsSheet = false },
            containerColor = ChatGptSidebarBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    AttachTileButton(
                        icon = Icons.Rounded.Image,
                        label = "Photos",
                        onClick = {
                            showAttachToolsSheet = false
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier.weight(1f),
                        tag = "attach_image_button"
                    )
                    AttachTileButton(
                        icon = Icons.Rounded.Description,
                        label = "Code / File",
                        onClick = {
                            showAttachToolsSheet = false
                            documentPickerLauncher.launch(
                                arrayOf(
                                    "text/*",
                                    "application/json",
                                    "application/xml",
                                    "application/javascript",
                                    "application/octet-stream"
                                )
                            )
                        },
                        modifier = Modifier.weight(1f),
                        tag = "attach_file_button"
                    )
                    AttachTileButton(
                        icon = Icons.Rounded.AutoAwesome,
                        label = "Prompts",
                        onClick = {
                            showAttachToolsSheet = false
                            showTemplateSheet = true
                        },
                        modifier = Modifier.weight(1f),
                        tag = "open_templates_button"
                    )
                }

                HorizontalDivider(color = ChatGptBorderSubtle)

                Text(
                    text = "Agent Tools",
                    style = MaterialTheme.typography.labelMedium,
                    color = ChatGptTextSecondary
                )

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OxyToolMode.entries.forEach { mode ->
                        val active = mode == composerState.selectedToolMode
                        val icon = when (mode) {
                            OxyToolMode.AUTO -> Icons.Rounded.AutoAwesome
                            OxyToolMode.SEARCH -> Icons.Rounded.Language
                            OxyToolMode.LINK -> Icons.Rounded.Link
                            OxyToolMode.GITHUB -> Icons.Rounded.Hub
                            OxyToolMode.IMAGE -> Icons.Rounded.Image
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) ChatGptComposerBg else Color.Transparent)
                                .clickable {
                                    onSelectToolMode(mode)
                                    showAttachToolsSheet = false
                                }
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                                .testTag("tool_mode_${mode.name.lowercase()}")
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (active) ChatGptWhite else ChatGptTextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (active) ChatGptWhite else ChatGptTextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            if (active) {
                                Text(
                                    text = "Active",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChatGptGreen
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }

    if (showTemplateSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTemplateSheet = false },
            containerColor = ChatGptSidebarBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Prompt Templates",
                        style = MaterialTheme.typography.titleMedium,
                        color = ChatGptTextPrimary
                    )
                    TextButton(
                        onClick = {
                            showTemplateSheet = false
                            onOpenStudio()
                        }
                    ) {
                        Text("Manage in Studio", color = ChatGptTextSecondary)
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.height(320.dp)
                ) {
                    items(templates, key = { it.id }) { tpl ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ChatGptComposerBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onApplyTemplate(tpl)
                                    showTemplateSheet = false
                                }
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = tpl.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = ChatGptTextPrimary
                                    )
                                    Text(
                                        text = tpl.category,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ChatGptTextSecondary
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = tpl.promptText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ChatGptTextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatGptZeroState(
    activePersona: AgentPersona,
    settings: OxySettings,
    onChipClick: (StarterChipData) -> Unit
) {
    val activeSubtitle = when (settings.engineMode) {
        OxyEngineMode.LOCAL_SERVER -> "${settings.localModelName.ifBlank { "oxy-4.1" }} • Open-Source Local"
        OxyEngineMode.CLOUD_PRO -> "OXY 4.1 Cloud Backup"
        OxyEngineMode.CLOUD_FAST -> "OXY 4.1 Mini Backup"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "What can I help with?",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = ChatGptTextPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = if (activePersona.id == "builtin_oxy_core") {
                        activeSubtitle
                    } else {
                        "${activePersona.name} • $activeSubtitle"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = ChatGptTextTertiary,
                    textAlign = TextAlign.Center
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                chatGptStarterPills.forEach { chip ->
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, ChatGptBorder),
                        modifier = Modifier
                            .clickable { onChipClick(chip) }
                            .testTag("starter_chip_${chip.label.lowercase().replace(" ", "_")}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                imageVector = chip.icon,
                                contentDescription = null,
                                tint = chip.tint,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = chip.label,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = ChatGptTextPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatGptUserBubble(message: ChatMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = ChatGptComposerBg,
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!message.attachmentSummary.isNullOrBlank()) {
                    Text(
                        text = message.attachmentSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatGptTextSecondary
                    )
                }
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = ChatGptTextPrimary
                )
            }
        }
    }
}

@Composable
private fun ChatGptAssistantRow(
    message: ChatMessage,
    isSpeaking: Boolean,
    onCopyMessage: () -> Unit,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onPreviewHtml: (String) -> Unit,
    onToggleSpeak: () -> Unit,
    onRemember: () -> Unit,
    onRegenerate: () -> Unit
) {
    val parsedTrace = remember(message.traceSteps) { message.parsedTraceSteps() }
    val parsedSources = remember(message.sources) { message.parsedSources() }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (parsedTrace.isNotEmpty()) {
            AgentTraceAccordion(steps = parsedTrace, isRunning = false)
        }

        RichMarkdownContent(
            markdown = message.content,
            onCopyCode = onCopyCode,
            onShareCode = onShareCode,
            onPreviewHtml = onPreviewHtml
        )

        if (parsedSources.isNotEmpty()) {
            CitedSourcesRow(sources = parsedSources)
        }

        // Minimal ChatGPT icon action strip under response
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(onClick = onCopyMessage, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy response",
                        tint = ChatGptTextSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(onClick = onToggleSpeak, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (isSpeaking) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                        contentDescription = if (isSpeaking) "Stop read aloud" else "Read aloud",
                        tint = if (isSpeaking) ChatGptWhite else ChatGptTextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onRemember, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.BookmarkBorder,
                        contentDescription = "Save to memory",
                        tint = ChatGptTextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onRegenerate, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Regenerate response",
                        tint = ChatGptTextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (message.engineUsed.isNotBlank()) {
                Text(
                    text = message.engineUsed,
                    style = MaterialTheme.typography.labelSmall,
                    color = ChatGptTextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ChatGptStreamingRow(
    draft: StreamingDraft,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onPreviewHtml: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AgentTraceAccordion(steps = draft.traceSteps, isRunning = true)

        if (draft.partialText.isNotBlank()) {
            RichMarkdownContent(
                markdown = draft.partialText,
                onCopyCode = onCopyCode,
                onShareCode = onShareCode,
                onPreviewHtml = onPreviewHtml
            )
        }

        if (draft.sources.isNotEmpty()) {
            CitedSourcesRow(sources = draft.sources)
        }
    }
}

@Composable
private fun ChatGptFloatingComposer(
    composerState: ComposerState,
    isStreaming: Boolean,
    onTextChange: (String) -> Unit,
    onOpenAttachSheet: () -> Unit,
    onToggleWebSearch: () -> Unit,
    onResetToolMode: () -> Unit,
    onVoiceClick: () -> Unit,
    onClearImage: () -> Unit,
    onClearDocument: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val canSend = composerState.text.isNotBlank() ||
        composerState.attachedImageBitmap != null ||
        composerState.attachedDocument != null

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(ChatGptBg)
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = ChatGptComposerBg,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Attached Image / File preview strip
                AnimatedVisibility(
                    visible = composerState.attachedImageBitmap != null || composerState.attachedDocument != null
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        composerState.attachedImageBitmap?.let { bmp ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = ChatGptSurfaceHigh
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(4.dp)
                                ) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Attached image",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                    )
                                    IconButton(
                                        onClick = onClearImage,
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove image",
                                            tint = ChatGptTextSecondary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }

                        composerState.attachedDocument?.let { doc ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = ChatGptSurfaceHigh
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Description,
                                        contentDescription = null,
                                        tint = ChatGptTextPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = doc.fileName.take(20),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ChatGptTextPrimary
                                    )
                                    IconButton(
                                        onClick = onClearDocument,
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove file",
                                            tint = ChatGptTextSecondary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Clean borderless ChatGPT text input
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    if (composerState.text.isEmpty()) {
                        Text(
                            text = "Ask OXY 4.1",
                            style = MaterialTheme.typography.bodyLarge,
                            color = ChatGptTextSecondary
                        )
                    }
                    BasicTextField(
                        value = composerState.text,
                        onValueChange = onTextChange,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = ChatGptTextPrimary),
                        cursorBrush = SolidColor(ChatGptWhite),
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_composer_input")
                    )
                }

                // Sleek ChatGPT bottom action row inside the floating pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // "+" Attach & Tools button
                        Surface(
                            shape = CircleShape,
                            color = ChatGptSurfaceHigh,
                            modifier = Modifier
                                .size(36.dp)
                                .clickable(onClick = onOpenAttachSheet)
                                .testTag("composer_plus_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Attachments and tools",
                                    tint = ChatGptTextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        // Subtle ChatGPT "Search" toggle or active tool pill
                        val searchActive = composerState.selectedToolMode == OxyToolMode.SEARCH
                        val nonDefaultTool = composerState.selectedToolMode != OxyToolMode.AUTO &&
                            composerState.selectedToolMode != OxyToolMode.SEARCH

                        if (nonDefaultTool) {
                            Surface(
                                shape = CircleShape,
                                color = ChatGptBlue.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, ChatGptBlue.copy(alpha = 0.4f)),
                                modifier = Modifier.clickable(onClick = onResetToolMode)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = composerState.selectedToolMode.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ChatGptBlue
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Clear tool mode",
                                        tint = ChatGptBlue,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        } else {
                            Surface(
                                shape = CircleShape,
                                color = if (searchActive) ChatGptBlue.copy(alpha = 0.18f) else Color.Transparent,
                                border = BorderStroke(
                                    1.dp,
                                    if (searchActive) ChatGptBlue.copy(alpha = 0.45f) else ChatGptBorder
                                ),
                                modifier = Modifier
                                    .clickable(onClick = onToggleWebSearch)
                                    .testTag("composer_search_toggle")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Language,
                                        contentDescription = "Toggle web search",
                                        tint = if (searchActive) ChatGptBlue else ChatGptTextSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "Search",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (searchActive) ChatGptBlue else ChatGptTextSecondary
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = onVoiceClick,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("voice_input_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = "Voice input",
                                tint = ChatGptTextSecondary,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        // Iconic ChatGPT pure white circular Up-Arrow Send / Stop button
                        Surface(
                            shape = CircleShape,
                            color = when {
                                isStreaming -> ChatGptWhite
                                canSend -> ChatGptWhite
                                else -> ChatGptSurfaceHigh
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .clickable(enabled = isStreaming || canSend) {
                                    if (isStreaming) onStop() else onSend()
                                }
                                .testTag(if (isStreaming) "stop_stream_button" else "send_message_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isStreaming) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                                    contentDescription = if (isStreaming) "Stop generating" else "Send message",
                                    tint = if (isStreaming || canSend) ChatGptOnWhite else ChatGptTextTertiary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachTileButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ChatGptComposerBg,
        modifier = modifier
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(vertical = 14.dp, horizontal = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = ChatGptTextPrimary,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = ChatGptTextPrimary
            )
        }
    }
}
