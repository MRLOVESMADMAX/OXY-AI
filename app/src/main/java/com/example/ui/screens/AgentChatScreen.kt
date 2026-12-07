package com.example.ui.screens

import android.Manifest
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
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.TravelExplore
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
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.agent.CodePatchBlock
import com.example.agent.OxyMediaLoader
import com.example.agent.OxyOnDeviceRunner
import com.example.agent.ResearchBrowserPane
import com.example.agent.ResearchBrowserState
import com.example.core.OxyLocationService
import com.example.data.model.AgentPersona
import com.example.data.model.AttachedDocument
import com.example.data.model.ChatMessage
import com.example.data.model.OxyResponseStyle
import com.example.data.model.OxySettings
import com.example.data.model.OxyToolMode
import com.example.data.model.PromptTemplate
import com.example.ui.components.AgentTraceAccordion
import com.example.ui.components.ArtifactsCanvasSheet
import com.example.ui.components.CitedSourcesRow
import com.example.ui.components.LiveAiBrowsingCard
import com.example.ui.components.LiveHtmlPreviewSheet
import com.example.ui.components.LiveThinkingCard
import com.example.ui.components.LocationRequestSheet
import com.example.ui.components.ResearchBrowserSheet
import com.example.ui.components.RichMarkdownContent
import com.example.ui.components.VoiceChatOverlay
import com.example.ui.components.rememberGeminiGlowBrush
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.AppliedPatchSnapshot
import com.example.viewmodel.CanvasArtifactState
import com.example.viewmodel.ComposerState
import com.example.viewmodel.DataLoadState
import com.example.viewmodel.PendingLocationRequest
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
            icon = Icons.Rounded.Code,
            label = "Build HTML app",
            prompt = "Build a sleek interactive scientific calculator in a single HTML file with clean CSS and JavaScript.",
            toolMode = OxyToolMode.AUTO,
            tint = palette.green
        ),
        StarterChipData(
            icon = Icons.Rounded.TravelExplore,
            label = "Web Research",
            prompt = "Research the latest breakthroughs in on-device AI models on Android and summarize key findings with sources.",
            toolMode = OxyToolMode.DEEP_RESEARCH,
            tint = palette.blue
        ),
        StarterChipData(
            icon = Icons.Rounded.Hub,
            label = "Analyze GitHub",
            prompt = "Read this GitHub: https://github.com/tashfeenahmed/freellmapi",
            toolMode = OxyToolMode.GITHUB,
            tint = palette.textSecondary
        ),
        StarterChipData(
            icon = Icons.Rounded.AutoAwesome,
            label = "Explain simply",
            prompt = "Explain how Wi-Fi 7 works in simple bullet points with real-world examples.",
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
    hasReadyOfflineModel: Boolean = settings.onDeviceModelPath.isNotBlank(),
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
    onStopSpeak: () -> Unit = {},
    onOpenModelSwitcher: () -> Unit = {},
    appliedPatches: Map<String, AppliedPatchSnapshot> = emptyMap(),
    activeCanvas: CanvasArtifactState? = null,
    onToggleDeepThink: () -> Unit = {},
    onSelectResponseStyle: (OxyResponseStyle) -> Unit = {},
    onSwitchBranch: (ChatMessage, Int) -> Unit = { _, _ -> },
    onApplyPatch: (String, CodePatchBlock) -> Unit = { _, _ -> },
    onUndoPatch: (String, String) -> Unit = { _, _ -> },
    onOpenCanvas: (messageId: String, language: String, code: String) -> Unit = { _, _, _ -> },
    onUpdateCanvasCode: (String) -> Unit = {},
    onSaveCanvasEdits: () -> Unit = {},
    onCloseCanvas: () -> Unit = {},
    isOnline: Boolean = true,
    researchBrowserState: ResearchBrowserState = ResearchBrowserState(),
    onOpenResearchBrowser: (url: String?, title: String?, enableWatchLive: Boolean?) -> Unit = { _, _, _ -> },
    onCloseResearchBrowser: () -> Unit = {},
    onToggleBrowserWatchLive: () -> Unit = {},
    onNavigateResearchBrowser: (String) -> Unit = {},
    onBrowserPageUpdate: (
        url: String?,
        title: String?,
        isLoading: Boolean?,
        progress: Int?,
        canGoBack: Boolean?,
        canGoForward: Boolean?,
        errorMessage: String?,
        clearError: Boolean
    ) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onSummarizeBrowserPage: (url: String, title: String, domText: String) -> Unit = { _, _, _ -> },
    onAskAboutBrowserPage: (url: String, title: String, domText: String) -> Unit = { _, _, _ -> },
    onFetchBrowserReaderText: (suspend (String) -> Pair<String, String>?)? = null,
    onToggleSideBrainEnabled: (Boolean) -> Unit = {},
    onSelectBrowserPane: (ResearchBrowserPane) -> Unit = {},
    onRunSideBrainMission: (goal: String, includeCurrentPage: Boolean, forceWebBrowse: Boolean, keepInBackground: Boolean) -> Unit = { _, _, _, _ -> },
    onAnalyzeBrowserPageWithSideBrain: (url: String, title: String, domText: String) -> Unit = { _, _, _ -> },
    onStopSideBrain: () -> Unit = {},
    onSendSideBrainToChat: () -> Unit = {},
    pendingLocationRequest: PendingLocationRequest? = null,
    onResolveLocationWithGps: () -> Unit = {},
    onLocationPermissionDenied: () -> Unit = {},
    onSubmitManualLocationArea: (String) -> Unit = {},
    onDismissLocationRequest: () -> Unit = {}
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
    var showStyleSheet by remember { mutableStateOf(false) }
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

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            onResolveLocationWithGps()
        } else {
            onLocationPermissionDenied()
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
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    messagesState is DataLoadState.Loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                color = palette.green,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }

                    messagesState is DataLoadState.Error -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp, vertical = 24.dp),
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
                            hasReadyOfflineModel = hasReadyOfflineModel,
                            palette = palette,
                            onOpenModels = onOpenModelSwitcher,
                            onChipClick = { chip -> onQuickPrompt(chip.prompt, chip.toolMode) }
                        )
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 14.dp,
                                bottom = 20.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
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
                                        val activeBranchContent = msg.activeBranch()?.content ?: msg.content
                                        ChatGptAssistantRow(
                                            message = msg,
                                            isLastAssistant = idx == messages.lastIndex,
                                            isSpeaking = speakingMessageId == msg.id,
                                            appliedPatches = appliedPatches,
                                            palette = palette,
                                            onCopyMessage = {
                                                clipboard.setText(AnnotatedString(activeBranchContent))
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
                                            onToggleSpeak = { onToggleSpeak(msg.id, activeBranchContent) },
                                            onRemember = {
                                                val snippet = activeBranchContent
                                                    .replace(Regex("```[\\s\\S]*?```"), "")
                                                    .replace(Regex("\\s+"), " ")
                                                    .trim()
                                                    .take(220)
                                                if (snippet.isNotBlank()) onSaveMemory(snippet)
                                            },
                                            onRegenerate = { onRegenerateMessage(msg) },
                                            onContinue = { onContinueMessage(msg) },
                                            onSwitchBranch = { newIndex -> onSwitchBranch(msg, newIndex) },
                                            onApplyPatch = { patch -> onApplyPatch(msg.id, patch) },
                                            onUndoPatch = { patchId -> onUndoPatch(msg.id, patchId) },
                                            onOpenCanvas = { lang, code -> onOpenCanvas(msg.id, lang, code) },
                                            onOpenSourceUrl = { url, title ->
                                                onOpenResearchBrowser(url, title, false)
                                            }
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
                                                        border = BorderStroke(1.dp, palette.borderSubtle),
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
                                        watchLiveEnabled = researchBrowserState.watchLiveEnabled,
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
                                        onPreviewHtml = { html -> previewHtmlCode = html },
                                        onWatchLiveClick = {
                                            val latestPage = streamingDraft.browsedPages.lastOrNull()
                                            onOpenResearchBrowser(latestPage?.url, latestPage?.title, true)
                                        },
                                        onOpenSourceUrl = { url, title ->
                                            onOpenResearchBrowser(url, title, false)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.bg)
            ) {
                HorizontalDivider(color = palette.borderSubtle, thickness = 0.75.dp)
                AnimatedVisibility(visible = composerState.errorMessage != null) {
                    val errText = composerState.errorMessage.orEmpty()
                    val showOfflineModelsShortcut = composerState.missingModelRequired ||
                        errText.contains("Offline", ignoreCase = true) ||
                        errText.contains("Model", ignoreCase = true) ||
                        errText.contains("Download", ignoreCase = true) ||
                        errText.contains(".task", ignoreCase = true) ||
                        errText.contains(".litertlm", ignoreCase = true)

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.redContainer.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, palette.red.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = palette.red,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = errText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = onDismissError, modifier = Modifier.size(32.dp)) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Dismiss error",
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            if (showOfflineModelsShortcut || composerState.lastFailedPrompt != null) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (showOfflineModelsShortcut) {
                                        Button(
                                            onClick = onOpenModelSwitcher,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = palette.accentCta,
                                                contentColor = palette.onAccentCta
                                            ),
                                            shape = RoundedCornerShape(18.dp),
                                            modifier = Modifier.testTag("error_open_models_button")
                                        ) {
                                            Text("Choose Offline Model", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                    if (composerState.lastFailedPrompt != null) {
                                        TextButton(
                                            onClick = onRetryFailed,
                                            colors = ButtonDefaults.textButtonColors(contentColor = palette.textPrimary)
                                        ) {
                                            Text("Retry")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                ChatGptFloatingComposer(
                    composerState = composerState,
                    isStreaming = streamingDraft?.active == true,
                    isAiBrowsing = researchBrowserState.isAiBrowsing,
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
                    onToggleDeepResearch = {
                        val next = if (composerState.selectedToolMode == OxyToolMode.DEEP_RESEARCH) {
                            OxyToolMode.AUTO
                        } else {
                            OxyToolMode.DEEP_RESEARCH
                        }
                        onSelectToolMode(next)
                    },
                    onOpenBrowser = {
                        onOpenResearchBrowser(null, null, null)
                    },
                    onToggleDeepThink = onToggleDeepThink,
                    onOpenStylePicker = { showStyleSheet = true },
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
    }

    if (pendingLocationRequest != null) {
        LocationRequestSheet(
            pendingQuery = pendingLocationRequest.prompt,
            isLocating = pendingLocationRequest.isLocating,
            statusMessage = pendingLocationRequest.statusMessage,
            onUseCurrentLocation = {
                if (OxyLocationService.hasLocationPermission(context)) {
                    onResolveLocationWithGps()
                } else {
                    locationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION
                        )
                    )
                }
            },
            onSubmitManualArea = onSubmitManualLocationArea,
            onDismiss = onDismissLocationRequest
        )
    }

    if (researchBrowserState.isOpen) {
        ResearchBrowserSheet(
            state = researchBrowserState,
            isOnline = isOnline,
            onDismiss = onCloseResearchBrowser,
            onToggleWatchLive = onToggleBrowserWatchLive,
            onNavigate = onNavigateResearchBrowser,
            onPageUpdate = onBrowserPageUpdate,
            onSummarizePage = onSummarizeBrowserPage,
            onAskAboutPage = onAskAboutBrowserPage,
            onFetchReaderText = onFetchBrowserReaderText,
            sideBrainEnabled = settings.geminiSideBrainEnabled,
            onToggleSideBrainEnabled = onToggleSideBrainEnabled,
            onSelectPane = onSelectBrowserPane,
            onRunSideBrainMission = onRunSideBrainMission,
            onAnalyzePageWithSideBrain = onAnalyzeBrowserPageWithSideBrain,
            onStopSideBrain = onStopSideBrain,
            onSendSideBrainToChat = onSendSideBrainToChat
        )
    }

    if (previewHtmlCode != null) {
        LiveHtmlPreviewSheet(
            htmlContent = previewHtmlCode!!,
            onDismiss = { previewHtmlCode = null },
            onCopiedHtml = { onShowToast("HTML copied") },
            onAutoFixError = { jsError ->
                previewHtmlCode = null
                onQuickPrompt(
                    "Fix this JavaScript runtime error in the HTML app above: $jsError. Output ONLY the complete fixed single-file ```html code.",
                    OxyToolMode.AUTO
                )
            }
        )
    }

    if (activeCanvas != null) {
        ArtifactsCanvasSheet(
            canvas = activeCanvas,
            onUpdateCode = onUpdateCanvasCode,
            onSaveToChat = onSaveCanvasEdits,
            onCopiedCode = { onShowToast("Canvas code copied") },
            onDismiss = onCloseCanvas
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

    if (showStyleSheet) {
        ModalBottomSheet(
            onDismissRequest = { showStyleSheet = false },
            containerColor = palette.sidebarBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Response Style",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary
                )
                Text(
                    text = "Shape how OXY 4.1 writes and reasons — zero extra latency.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
                Spacer(modifier = Modifier.height(2.dp))
                OxyResponseStyle.entries.forEach { style ->
                    val selected = composerState.responseStyle == style
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) palette.greenSoft else palette.composerBg,
                        border = BorderStroke(
                            1.dp,
                            if (selected) palette.green.copy(alpha = 0.50f) else palette.borderSubtle
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                onSelectResponseStyle(style)
                                showStyleSheet = false
                            }
                            .testTag("response_style_option_${style.name.lowercase()}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = style.label,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                                    color = if (selected) palette.green else palette.textPrimary
                                )
                                Text(
                                    text = style.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Selected",
                                    tint = palette.green,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatGptZeroState(
    activePersona: AgentPersona,
    settings: OxySettings,
    hasReadyOfflineModel: Boolean,
    palette: OxyPalette,
    onOpenModels: () -> Unit,
    onChipClick: (StarterChipData) -> Unit
) {
    val starterPills = rememberStarterPills(palette)
    val glowBrush = rememberGeminiGlowBrush(palette)
    val ctxK = "${settings.contextLength / 1024}K"
    val activeSubtitle = if (hasReadyOfflineModel) {
        "${settings.activeModelDisplayName} • $ctxK KV • On-Device"
    } else {
        "No offline model active — tap to download"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.size(64.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.oxy_ai_logo),
                        contentDescription = "Oxy AI",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(18.dp))
                    )
                }
                Text(
                    text = "What can I help with?",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Medium),
                    color = palette.textPrimary,
                    textAlign = TextAlign.Center
                )
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = palette.surface,
                    border = BorderStroke(
                        1.dp,
                        if (hasReadyOfflineModel) palette.borderSubtle else palette.amber.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier
                        .clickable(onClick = onOpenModels)
                        .testTag("zero_state_model_pill")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (hasReadyOfflineModel) palette.green else palette.amber)
                        )
                        Text(
                            text = if (activePersona.id == "builtin_oxy_core") {
                                activeSubtitle
                            } else {
                                "${activePersona.name} • $activeSubtitle"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (hasReadyOfflineModel) palette.textSecondary else palette.amber,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                starterPills.forEach { chip ->
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.borderSubtle),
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

        // Authentic ChatGPT / Gemini user bubble: calm neutral rounded pill, zero neon borders
        Surface(
            shape = RoundedCornerShape(
                topStart = 22.dp,
                topEnd = 22.dp,
                bottomStart = 22.dp,
                bottomEnd = 6.dp
            ),
            color = palette.surfaceHigh,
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
    appliedPatches: Map<String, AppliedPatchSnapshot>,
    palette: OxyPalette,
    onCopyMessage: () -> Unit,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onPreviewHtml: (String) -> Unit,
    onToggleSpeak: () -> Unit,
    onRemember: () -> Unit,
    onRegenerate: () -> Unit,
    onContinue: () -> Unit,
    onSwitchBranch: (Int) -> Unit,
    onApplyPatch: (CodePatchBlock) -> Unit,
    onUndoPatch: (String) -> Unit,
    onOpenCanvas: (language: String, code: String) -> Unit,
    onOpenSourceUrl: (url: String, title: String) -> Unit
) {
    val branches = remember(message.branches, message.content, message.engineUsed, message.traceSteps, message.sources) {
        message.parsedBranches()
    }
    val safeBranchIdx = remember(branches.size, message.activeBranchIndex) {
        if (branches.isEmpty()) 0 else message.activeBranchIndex.coerceIn(0, branches.lastIndex)
    }
    val activeBranch = branches.getOrNull(safeBranchIdx)
    val displayContent = activeBranch?.content ?: message.content
    val displayEngine = activeBranch?.engineUsed?.ifBlank { message.engineUsed } ?: message.engineUsed

    val parsedTrace = remember(message.traceSteps, activeBranch) { message.parsedTraceSteps() }
    val parsedSources = remember(message.sources, activeBranch) { message.parsedSources() }
    val looksIncomplete = remember(displayContent) {
        OxyOnDeviceRunner.looksTruncatedMidReply(displayContent) ||
            displayContent.contains("tap Continue to finish", ignoreCase = true)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (parsedTrace.isNotEmpty()) {
            AgentTraceAccordion(steps = parsedTrace, isRunning = false)
        }

        RichMarkdownContent(
            markdown = displayContent,
            onCopyCode = onCopyCode,
            onShareCode = onShareCode,
            onPreviewHtml = onPreviewHtml,
            messageId = message.id,
            appliedPatches = appliedPatches,
            onApplyPatch = onApplyPatch,
            onUndoPatch = onUndoPatch,
            onOpenCanvas = onOpenCanvas
        )

        if (parsedSources.isNotEmpty()) {
            CitedSourcesRow(
                sources = parsedSources,
                onOpenUrl = onOpenSourceUrl
            )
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
                        imageVector = if (isSpeaking) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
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
                if (branches.size > 1) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier.padding(horizontal = 2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp)
                        ) {
                            IconButton(
                                onClick = { if (safeBranchIdx > 0) onSwitchBranch(safeBranchIdx - 1) },
                                enabled = safeBranchIdx > 0,
                                modifier = Modifier
                                    .size(28.dp)
                                    .testTag("branch_prev_${message.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ChevronLeft,
                                    contentDescription = "Previous branch",
                                    tint = if (safeBranchIdx > 0) palette.textPrimary else palette.textTertiary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text(
                                text = "${safeBranchIdx + 1}/${branches.size}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = palette.textPrimary,
                                modifier = Modifier.testTag("branch_counter_${message.id}")
                            )
                            IconButton(
                                onClick = { if (safeBranchIdx < branches.lastIndex) onSwitchBranch(safeBranchIdx + 1) },
                                enabled = safeBranchIdx < branches.lastIndex,
                                modifier = Modifier
                                    .size(28.dp)
                                    .testTag("branch_next_${message.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = "Next branch",
                                    tint = if (safeBranchIdx < branches.lastIndex) palette.textPrimary else palette.textTertiary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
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

            if (displayEngine.isNotBlank()) {
                Text(
                    text = displayEngine,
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
    watchLiveEnabled: Boolean,
    palette: OxyPalette,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onPreviewHtml: (String) -> Unit,
    onWatchLiveClick: () -> Unit,
    onOpenSourceUrl: (url: String, title: String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val statsText = if (draft.elapsedMs > 250L || draft.tokensPerSec > 0f) {
            buildString {
                if (draft.tokensPerSec > 0f) {
                    append(String.format(Locale.US, "%.1f tok/s", draft.tokensPerSec))
                    append(" • ")
                }
                append(String.format(Locale.US, "%.1fs", draft.elapsedMs / 1000f))
            }
        } else {
            null
        }
        AgentTraceAccordion(
            steps = draft.traceSteps,
            isRunning = true,
            liveStatsBadge = statsText
        )

        if (draft.isBrowsingWeb || !draft.browsingStatus.isNullOrBlank() || draft.browsedPages.isNotEmpty()) {
            LiveAiBrowsingCard(
                statusText = draft.browsingStatus ?: "Browsing live sources...",
                isBrowsing = draft.isBrowsingWeb,
                browsedPages = draft.browsedPages,
                watchLiveEnabled = watchLiveEnabled,
                onWatchLiveClick = onWatchLiveClick,
                onOpenPage = onOpenSourceUrl
            )
        }

        if (draft.thinkingText.isNotBlank()) {
            LiveThinkingCard(
                thinkingText = draft.thinkingText,
                thinkingElapsedMs = draft.thinkingElapsedMs,
                isStillThinking = draft.partialText.isBlank()
            )
        }

        if (draft.partialText.isNotBlank()) {
            RichMarkdownContent(
                markdown = draft.partialText,
                onCopyCode = onCopyCode,
                onShareCode = onShareCode,
                onPreviewHtml = onPreviewHtml,
                isStreaming = true
            )
        }

        if (draft.sources.isNotEmpty()) {
            CitedSourcesRow(
                sources = draft.sources,
                onOpenUrl = onOpenSourceUrl
            )
        }
    }
}

@Composable
private fun ChatGptFloatingComposer(
    composerState: ComposerState,
    isStreaming: Boolean,
    isAiBrowsing: Boolean,
    palette: OxyPalette,
    onTextChange: (String) -> Unit,
    onOpenAttachSheet: () -> Unit,
    onToggleWebSearch: () -> Unit,
    onToggleDeepResearch: () -> Unit,
    onOpenBrowser: () -> Unit,
    onToggleDeepThink: () -> Unit,
    onOpenStylePicker: () -> Unit,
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
    val isLiveActivity = isStreaming || isAiBrowsing || composerState.selectedToolMode == OxyToolMode.DEEP_RESEARCH

    val capsuleShape = RoundedCornerShape(22.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)
    ) {
        Surface(
            shape = capsuleShape,
            color = palette.composerBg,
            shadowElevation = if (palette.isLight) 2.dp else 0.dp,
            border = BorderStroke(
                width = 1.dp,
                color = if (isLiveActivity) palette.green.copy(alpha = 0.55f) else palette.border
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                color = palette.surfaceHigh,
                                border = BorderStroke(1.dp, palette.borderSubtle)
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
                                color = palette.surfaceHigh,
                                border = BorderStroke(1.dp, palette.borderSubtle)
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
                            text = when (composerState.selectedToolMode) {
                                OxyToolMode.DEEP_RESEARCH -> "Research any topic with AI Browser…"
                                OxyToolMode.SEARCH -> "Search the web…"
                                else -> "Ask OXY 4.1"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textSecondary
                        )
                    }
                    BasicTextField(
                        value = composerState.text,
                        onValueChange = onTextChange,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.textPrimary),
                        cursorBrush = SolidColor(palette.geminiBlue),
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_composer_input")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = palette.surfaceHigh,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(40.dp)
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

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                    ) {
                        val searchActive = composerState.selectedToolMode == OxyToolMode.SEARCH
                        val researchActive = composerState.selectedToolMode == OxyToolMode.DEEP_RESEARCH
                        val customToolMode = composerState.selectedToolMode != OxyToolMode.AUTO &&
                            composerState.selectedToolMode != OxyToolMode.SEARCH &&
                            composerState.selectedToolMode != OxyToolMode.DEEP_RESEARCH

                        if (customToolMode) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = palette.geminiSurface,
                                border = BorderStroke(1.dp, palette.blue.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clickable(onClick = onResetToolMode)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)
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
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (searchActive) palette.geminiSurface else palette.surfaceHigh.copy(alpha = 0.55f),
                            border = BorderStroke(
                                1.dp,
                                if (searchActive) palette.blue.copy(alpha = 0.50f) else palette.borderSubtle
                            ),
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clickable(onClick = onToggleWebSearch)
                                .testTag("composer_search_toggle")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)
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
                                    color = if (searchActive) palette.blue else palette.textPrimary
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (researchActive) palette.geminiSurface else palette.surfaceHigh.copy(alpha = 0.55f),
                            border = BorderStroke(
                                1.dp,
                                if (researchActive) palette.blue.copy(alpha = 0.55f) else palette.borderSubtle
                            ),
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clickable(onClick = onToggleDeepResearch)
                                .testTag("composer_research_toggle")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.TravelExplore,
                                    contentDescription = "Toggle Deep Research",
                                    tint = if (researchActive) palette.blue else palette.textSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "Research",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (researchActive) palette.blue else palette.textPrimary
                                )
                            }
                        }

                        val deepThinkActive = composerState.deepThinkEnabled
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (deepThinkActive) palette.greenSoft else palette.surfaceHigh.copy(alpha = 0.55f),
                            border = BorderStroke(
                                1.dp,
                                if (deepThinkActive) palette.green.copy(alpha = 0.55f) else palette.borderSubtle
                            ),
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clickable(onClick = onToggleDeepThink)
                                .testTag("composer_deep_think_toggle")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Psychology,
                                    contentDescription = "Toggle Deep Think",
                                    tint = if (deepThinkActive) palette.green else palette.textSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "Think",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (deepThinkActive) palette.green else palette.textPrimary
                                )
                            }
                        }

                        val customStyleActive = composerState.responseStyle != OxyResponseStyle.NORMAL
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (customStyleActive) palette.greenSoft else palette.surfaceHigh.copy(alpha = 0.55f),
                            border = BorderStroke(
                                1.dp,
                                if (customStyleActive) palette.green.copy(alpha = 0.55f) else palette.borderSubtle
                            ),
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clickable(onClick = onOpenStylePicker)
                                .testTag("composer_style_picker")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = "Choose response style",
                                    tint = if (customStyleActive) palette.green else palette.textSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = composerState.responseStyle.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (customStyleActive) palette.green else palette.textPrimary
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = onVoiceClick,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(40.dp)
                                .testTag("voice_input_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = "Voice dictation",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        IconButton(
                            onClick = onOpenVoiceMode,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(40.dp)
                                .testTag("hands_free_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = "Hands-free voice chat",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        // Authentic ChatGPT / Gemini solid high-contrast send button
                        val sendEnabled = isStreaming || canSend
                        Surface(
                            shape = CircleShape,
                            color = if (sendEnabled) palette.accentCta else palette.surfaceHigh,
                            modifier = Modifier
                                .padding(start = 2.dp)
                                .minimumInteractiveComponentSize()
                                .size(42.dp)
                                .clickable(enabled = sendEnabled) {
                                    if (isStreaming) onStop() else onSend()
                                }
                                .testTag(if (isStreaming) "stop_stream_button" else "send_message_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isStreaming) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                                    contentDescription = if (isStreaming) "Stop generating" else "Send message",
                                    tint = if (sendEnabled) palette.onAccentCta else palette.textTertiary,
                                    modifier = Modifier.size(21.dp)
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
