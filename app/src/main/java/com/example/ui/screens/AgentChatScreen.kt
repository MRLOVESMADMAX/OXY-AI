package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.window.Dialog
import com.example.agent.OxyMediaLoader
import com.example.agent.OxyOnDeviceRunner
import com.example.data.model.AgentPersona
import com.example.data.model.AttachedDocument
import com.example.data.model.ChatMessage
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxySettings
import com.example.data.model.OxyToolMode
import com.example.data.model.PromptTemplate
import com.example.ui.components.AgentTraceAccordion
import com.example.ui.components.CitedSourcesRow
import com.example.ui.components.LiveHtmlPreviewSheet
import com.example.ui.components.RichMarkdownContent
import com.example.ui.components.VoiceChatOverlay
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.ComposerState
import com.example.viewmodel.DataLoadState
import com.example.viewmodel.StreamingDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private data class StarterChipData(
    val icon: ImageVector,
    val label: String,
    val prompt: String,
    val toolMode: OxyToolMode,
    val tint: Color
)

@Composable
private fun rememberStarterPills(palette: OxyPalette): List<StarterChipData> = remember(palette) {
    listOf(
        StarterChipData(
            icon = Icons.Rounded.TravelExplore,
            label = "Deep research",
            prompt = "Deep research the best open-source 16K context LLMs for Android & Termux with a comparison table and sources",
            toolMode = OxyToolMode.DEEP_RESEARCH,
            tint = palette.blue
        ),
        StarterChipData(
            icon = Icons.Rounded.Hub,
            label = "Analyze GitHub",
            prompt = "Read this GitHub: https://github.com/tashfeenahmed/freellmapi",
            toolMode = OxyToolMode.GITHUB,
            tint = palette.green
        ),
        StarterChipData(
            icon = Icons.Rounded.Code,
            label = "Build HTML app",
            prompt = "Build a sleek interactive scientific calculator in a single HTML file with modern CSS and JavaScript so I can run Live Preview.",
            toolMode = OxyToolMode.AUTO,
            tint = palette.textPrimary
        ),
        StarterChipData(
            icon = Icons.Rounded.AutoAwesome,
            label = "Hinglish ideas",
            prompt = "Give me 5 viral Hinglish content & startup ideas for MR_GAMING1141's OXY 4.1 open-source AI launch",
            toolMode = OxyToolMode.AUTO,
            tint = palette.amber
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    onAttachImage: (Uri, Bitmap) -> Unit,
    onClearImage: () -> Unit,
    onAttachDocument: (AttachedDocument) -> Unit,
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
    modifier: Modifier = Modifier,
    followUpSuggestions: List<String> = emptyList(),
    latestCompletedVoiceReply: Pair<String, String>? = null,
    getThumbnailFile: (String) -> File? = { null },
    onEditMessage: (ChatMessage, String) -> Unit = { _, _ -> },
    onRegenerateMessage: (ChatMessage) -> Unit = { onRegenerateLast() },
    onContinueMessage: (ChatMessage) -> Unit = {},
    onVoiceModePrompt: (String) -> Unit = {},
    onConsumeVoiceReply: () -> Unit = {},
    onSpeakReplyFresh: (String, String, () -> Unit) -> Unit = { _, _, _ -> },
    onStopSpeak: () -> Unit = {}
) {
    val palette = OxyTheme.palette
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var previewHtmlCode by remember { mutableStateOf<String?>(null) }
    var expandedImageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var editingUserMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var showAttachToolsSheet by remember { mutableStateOf(false) }
    var showTemplateSheet by remember { mutableStateOf(false) }
    var showVoiceOverlay by remember { mutableStateOf(false) }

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
            .background(palette.bg),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .imePadding()
        ) {
            Box(modifier = Modifier.weight(1f)) {
                when {
                    messagesState is DataLoadState.Loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                color = palette.textSecondary,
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
                                color = palette.redContainer,
                                border = BorderStroke(1.dp, palette.red.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = messagesState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textPrimary,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    }

                    messages.isEmpty() && streamingDraft == null -> {
                        ChatGptZeroState(
                            activePersona = activePersona,
                            settings = settings,
                            palette = palette,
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
                            itemsIndexed(
                                items = messages,
                                key = { _, it -> it.id.ifBlank { "${it.role}_${it.hashCode()}" } }
                            ) { idx, msg ->
                                if (msg.role == "user") {
                                    ChatGptUserBubble(
                                        message = msg,
                                        thumbFile = getThumbnailFile(msg.id),
                                        palette = palette,
                                        onExpandImage = { expandedImageBitmap = it },
                                        onEditClick = { editingUserMessage = msg }
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        ChatGptAssistantRow(
                                            message = msg,
                                            isLastAssistant = idx == messages.lastIndex,
                                            isSpeaking = speakingMessageId == msg.id,
                                            palette = palette,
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
                                            onRegenerate = { onRegenerateMessage(msg) },
                                            onContinue = { onContinueMessage(msg) }
                                        )

                                        if (idx == messages.lastIndex &&
                                            streamingDraft == null &&
                                            followUpSuggestions.isNotEmpty()
                                        ) {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 2.dp)
                                            ) {
                                                followUpSuggestions.forEachIndexed { chipIdx, suggestion ->
                                                    Surface(
                                                        shape = RoundedCornerShape(18.dp),
                                                        color = palette.surface,
                                                        border = BorderStroke(1.dp, palette.border),
                                                        modifier = Modifier
                                                            .clickable {
                                                                onQuickPrompt(suggestion, OxyToolMode.AUTO)
                                                            }
                                                            .testTag("followup_chip_$chipIdx")
                                                    ) {
                                                        Text(
                                                            text = suggestion,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            color = palette.textPrimary,
                                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (streamingDraft != null) {
                                item(key = "streaming_draft_row") {
                                    ChatGptStreamingRow(
                                        draft = streamingDraft,
                                        palette = palette,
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

            AnimatedVisibility(visible = composerState.errorMessage != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.redContainer,
                    border = BorderStroke(1.dp, palette.red.copy(alpha = 0.45f)),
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
                            tint = palette.red,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = composerState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        if (composerState.lastFailedPrompt != null) {
                            TextButton(
                                onClick = onRetryFailed,
                                colors = ButtonDefaults.textButtonColors(contentColor = palette.textPrimary)
                            ) {
                                Text("Retry")
                            }
                        }
                        IconButton(onClick = onDismissError, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss error",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            ChatGptFloatingComposer(
                composerState = composerState,
                isStreaming = streamingDraft?.active == true,
                palette = palette,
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
                onOpenVoiceMode = { showVoiceOverlay = true },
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

    if (expandedImageBitmap != null) {
        Dialog(onDismissRequest = { expandedImageBitmap = null }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.sidebarBg,
                border = BorderStroke(1.dp, palette.border)
            ) {
                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.padding(10.dp)
                ) {
                    IconButton(onClick = { expandedImageBitmap = null }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close image", tint = palette.textPrimary)
                    }
                    Image(
                        bitmap = expandedImageBitmap!!.asImageBitmap(),
                        contentDescription = "Full attached image preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }
            }
        }
    }

    if (editingUserMessage != null) {
        var editedText by remember(editingUserMessage) { mutableStateOf(editingUserMessage!!.content) }
        AlertDialog(
            onDismissRequest = { editingUserMessage = null },
            containerColor = palette.sidebarBg,
            title = { Text("Edit Message & Regenerate", color = palette.textPrimary) },
            text = {
                OutlinedTextField(
                    value = editedText,
                    onValueChange = { editedText = it },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_message_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = editingUserMessage!!
                        editingUserMessage = null
                        onEditMessage(target, editedText)
                    },
                    enabled = editedText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentCta,
                        contentColor = palette.onAccentCta
                    ),
                    modifier = Modifier.testTag("save_edit_message_button")
                ) {
                    Text("Save & Send")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingUserMessage = null }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }

    if (showVoiceOverlay) {
        VoiceChatOverlay(
            isThinking = streamingDraft?.active == true,
            isSpeaking = speakingMessageId != null,
            latestVoiceReply = latestCompletedVoiceReply,
            autoListenLoop = settings.autoReadAloudVoiceMode,
            onSubmitSpokenPrompt = onVoiceModePrompt,
            onConsumeVoiceReply = onConsumeVoiceReply,
            onSpeakReply = onSpeakReplyFresh,
            onStopAudio = onStopSpeak,
            onDismiss = { showVoiceOverlay = false }
        )
    }

    if (showAttachToolsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachToolsSheet = false },
            containerColor = palette.sidebarBg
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
                        palette = palette,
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
                        palette = palette,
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
                        palette = palette,
                        onClick = {
                            showAttachToolsSheet = false
                            showTemplateSheet = true
                        },
                        modifier = Modifier.weight(1f),
                        tag = "open_templates_button"
                    )
                }

                HorizontalDivider(color = palette.borderSubtle)

                Text(
                    text = "Agent Tools",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OxyToolMode.entries.forEach { mode ->
                        val active = mode == composerState.selectedToolMode
                        val icon = when (mode) {
                            OxyToolMode.AUTO -> Icons.Rounded.AutoAwesome
                            OxyToolMode.SEARCH -> Icons.Rounded.Language
                            OxyToolMode.DEEP_RESEARCH -> Icons.Rounded.TravelExplore
                            OxyToolMode.LINK -> Icons.Rounded.Link
                            OxyToolMode.GITHUB -> Icons.Rounded.Hub
                            OxyToolMode.IMAGE -> Icons.Rounded.Image
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) palette.composerBg else Color.Transparent)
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
                                tint = if (active) palette.accentCta else palette.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            if (active) {
                                Text(
                                    text = "Active",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.green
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
            containerColor = palette.sidebarBg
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
                        color = palette.textPrimary
                    )
                    TextButton(
                        onClick = {
                            showTemplateSheet = false
                            onOpenStudio()
                        }
                    ) {
                        Text("Manage in Studio", color = palette.textSecondary)
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.height(320.dp)
                ) {
                    items(templates, key = { it.id }) { tpl ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.composerBg,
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
                                        color = palette.textPrimary
                                    )
                                    Text(
                                        text = tpl.category,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textSecondary
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = tpl.promptText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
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
    palette: OxyPalette,
    onChipClick: (StarterChipData) -> Unit
) {
    val starterPills = rememberStarterPills(palette)
    val ctxK = "${settings.contextLength / 1024}K"
    val activeSubtitle = when (settings.engineMode) {
        OxyEngineMode.ON_DEVICE -> {
            val fileLabel = settings.onDeviceModelPath
                .substringAfterLast('/')
                .ifBlank { "No .task downloaded yet" }
            "$fileLabel • On-Device Offline"
        }
        OxyEngineMode.LOCAL_SERVER -> "${settings.localModelName.ifBlank { "oxy-4.1" }} • $ctxK Context • Local"
        OxyEngineMode.CLOUD_PRO -> "OXY 4.1 Cloud Backup • $ctxK Context"
        OxyEngineMode.CLOUD_FAST -> "OXY 4.1 Mini Backup • $ctxK Context"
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
                    color = palette.textPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = if (activePersona.id == "builtin_oxy_core") {
                        activeSubtitle
                    } else {
                        "${activePersona.name} • $activeSubtitle"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textTertiary,
                    textAlign = TextAlign.Center
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                starterPills.forEach { chip ->
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, palette.border),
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
                                color = palette.textPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatGptUserBubble(
    message: ChatMessage,
    thumbFile: File?,
    palette: OxyPalette,
    onExpandImage: (Bitmap) -> Unit,
    onEditClick: () -> Unit
) {
    val thumbBitmap by produceState<Bitmap?>(initialValue = null, thumbFile?.absolutePath) {
        value = if (thumbFile != null && thumbFile.exists()) {
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(thumbFile.absolutePath) }.getOrNull()
            }
        } else {
            null
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.Bottom
    ) {
        if (message.id.isNotBlank()) {
            IconButton(
                onClick = onEditClick,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(32.dp)
                    .testTag("edit_message_button_${message.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = "Edit sent message",
                    tint = palette.textTertiary,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.composerBg,
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                thumbBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Attached thumbnail",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 170.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onExpandImage(bmp) }
                    )
                }

                if (!message.attachmentSummary.isNullOrBlank()) {
                    Text(
                        text = message.attachmentSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                }
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.textPrimary
                )
            }
        }
    }
}

@Composable
private fun ChatGptAssistantRow(
    message: ChatMessage,
    isLastAssistant: Boolean,
    isSpeaking: Boolean,
    palette: OxyPalette,
    onCopyMessage: () -> Unit,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onPreviewHtml: (String) -> Unit,
    onToggleSpeak: () -> Unit,
    onRemember: () -> Unit,
    onRegenerate: () -> Unit,
    onContinue: () -> Unit
) {
    val parsedTrace = remember(message.traceSteps) { message.parsedTraceSteps() }
    val parsedSources = remember(message.sources) { message.parsedSources() }
    val looksIncomplete = remember(message.content) {
        OxyOnDeviceRunner.looksTruncatedMidReply(message.content) ||
            message.content.contains("tap Continue to finish", ignoreCase = true)
    }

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
                        tint = palette.textSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(onClick = onToggleSpeak, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (isSpeaking) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                        contentDescription = if (isSpeaking) "Stop read aloud" else "Read aloud",
                        tint = if (isSpeaking) palette.accentCta else palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onRemember, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.BookmarkBorder,
                        contentDescription = "Save to memory",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onRegenerate,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("regenerate_button_${message.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Regenerate response",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (isLastAssistant || looksIncomplete) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (looksIncomplete) palette.accentCta else palette.surface,
                        border = if (looksIncomplete) null else BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .clickable(onClick = onContinue)
                            .testTag("continue_button_${message.id}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Continue generating",
                                tint = if (looksIncomplete) palette.onAccentCta else palette.textPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "Continue",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = if (looksIncomplete) palette.onAccentCta else palette.textPrimary
                            )
                        }
                    }
                }
            }

            if (message.engineUsed.isNotBlank()) {
                Text(
                    text = message.engineUsed,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary,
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
    palette: OxyPalette,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onPreviewHtml: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(modifier = Modifier.weight(1f)) {
                AgentTraceAccordion(steps = draft.traceSteps, isRunning = true)
            }
            if (draft.elapsedMs > 250L || draft.tokensPerSec > 0f) {
                val statsText = buildString {
                    if (draft.tokensPerSec > 0f) {
                        append(String.format(Locale.US, "%.1f tok/s", draft.tokensPerSec))
                        append(" • ")
                    }
                    append(String.format(Locale.US, "%.1fs", draft.elapsedMs / 1000f))
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.borderSubtle)
                ) {
                    Text(
                        text = statsText,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }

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
    palette: OxyPalette,
    onTextChange: (String) -> Unit,
    onOpenAttachSheet: () -> Unit,
    onToggleWebSearch: () -> Unit,
    onResetToolMode: () -> Unit,
    onVoiceClick: () -> Unit,
    onOpenVoiceMode: () -> Unit,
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
            .background(palette.bg)
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = palette.composerBg,
            border = if (palette.isLight) BorderStroke(1.dp, palette.border) else null,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
                                color = palette.surfaceHigh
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
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }

                        composerState.attachedDocument?.let { doc ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.surfaceHigh
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Description,
                                        contentDescription = null,
                                        tint = palette.textPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = doc.fileName.take(20),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textPrimary
                                    )
                                    IconButton(
                                        onClick = onClearDocument,
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove file",
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                    if (composerState.text.isEmpty()) {
                        Text(
                            text = "Ask OXY 4.1",
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textSecondary
                        )
                    }
                    BasicTextField(
                        value = composerState.text,
                        onValueChange = onTextChange,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.textPrimary),
                        cursorBrush = SolidColor(palette.accentCta),
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_composer_input")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = palette.surfaceHigh,
                            modifier = Modifier
                                .size(36.dp)
                                .clickable(onClick = onOpenAttachSheet)
                                .testTag("composer_plus_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Attachments and tools",
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        val searchActive = composerState.selectedToolMode == OxyToolMode.SEARCH
                        val nonDefaultTool = composerState.selectedToolMode != OxyToolMode.AUTO &&
                            composerState.selectedToolMode != OxyToolMode.SEARCH

                        if (nonDefaultTool) {
                            Surface(
                                shape = CircleShape,
                                color = palette.blue.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, palette.blue.copy(alpha = 0.4f)),
                                modifier = Modifier.clickable(onClick = onResetToolMode)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = composerState.selectedToolMode.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.blue
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Clear tool mode",
                                        tint = palette.blue,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        } else {
                            Surface(
                                shape = CircleShape,
                                color = if (searchActive) palette.blue.copy(alpha = 0.16f) else Color.Transparent,
                                border = BorderStroke(
                                    1.dp,
                                    if (searchActive) palette.blue.copy(alpha = 0.45f) else palette.border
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
                                        tint = if (searchActive) palette.blue else palette.textSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "Search",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (searchActive) palette.blue else palette.textSecondary
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = onVoiceClick,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("voice_input_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = "Voice dictation",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        IconButton(
                            onClick = onOpenVoiceMode,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("hands_free_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = "Hands-free voice chat",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = when {
                                isStreaming -> palette.accentCta
                                canSend -> palette.accentCta
                                else -> palette.surfaceHigh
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
                                    tint = if (isStreaming || canSend) palette.onAccentCta else palette.textTertiary,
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
    palette: OxyPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.composerBg,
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
                tint = palette.textPrimary,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textPrimary
            )
        }
    }
}
