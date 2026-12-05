package com.example.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.agent.BrowserResearchEvent
import com.example.agent.CodePatchBlock
import com.example.agent.MissingOfflineModelException
import com.example.agent.OxyAgentTools
import com.example.agent.OxyAiEngine
import com.example.agent.OxyBrowserUrlSanitizer
import com.example.agent.OxyDiffPatchEngine
import com.example.agent.OxyLocalModelManager
import com.example.agent.OxyMediaCache
import com.example.agent.PatchApplyResult
import com.example.agent.ResearchBrowserState
import com.example.agent.ResearchPageEntry
import com.example.agent.ResearchPageStatus
import com.example.agent.SingleTurnResponseGuard
import android.content.Context
import com.example.core.OxyLocationService
import com.example.core.OxyNetworkMonitor
import com.example.core.UserLocationFix
import com.example.data.OxyDataRepository
import com.example.data.OxySettingsRepository
import com.example.data.model.AccentColorKey
import com.example.data.model.AgentPersona
import com.example.data.model.AgentTraceStep
import com.example.data.model.AttachedDocument
import com.example.data.model.ChatMessage
import com.example.data.model.CitedSource
import com.example.data.model.Conversation
import com.example.data.model.DeviceRamInfo
import com.example.data.model.DownloadableModelSpec
import com.example.data.model.InstalledLocalModel
import com.example.data.model.MemoryFact
import com.example.data.model.MessageBranch
import com.example.data.model.ModelDownloadProgress
import com.example.data.model.OxyBuiltInDefaults
import com.example.data.model.OxyOpenSourceModelSpec
import com.example.data.model.OxySettings
import com.example.data.model.OxyThemeMode
import com.example.data.model.OxyToolMode
import com.example.data.model.PromptTemplate
import com.example.data.model.TraceStepStatus
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

private const val TAG = "OxyAgentViewModel"

sealed interface DataLoadState<out T> {
    data object Loading : DataLoadState<Nothing>
    data class Success<T>(val data: T) : DataLoadState<T>
    data class Error(val message: String) : DataLoadState<Nothing>
}

data class StreamingDraft(
    val conversationId: String,
    val toolMode: OxyToolMode,
    val engineLabel: String,
    val traceSteps: List<AgentTraceStep> = emptyList(),
    val partialText: String = "",
    val sources: List<CitedSource> = emptyList(),
    val tokensPerSec: Float = 0f,
    val elapsedMs: Long = 0L,
    val active: Boolean = true,
    val turnId: String = "",
    val isBrowsingWeb: Boolean = false,
    val browsingStatus: String? = null,
    val browsedPages: List<ResearchPageEntry> = emptyList()
)

data class ComposerState(
    val text: String = "",
    val selectedToolMode: OxyToolMode = OxyToolMode.AUTO,
    val deepThinkEnabled: Boolean = false,
    val attachedImageUri: Uri? = null,
    val attachedImageBitmap: Bitmap? = null,
    val attachedDocument: AttachedDocument? = null,
    val errorMessage: String? = null,
    val lastFailedPrompt: String? = null,
    val missingModelRequired: Boolean = false
)

data class AppliedPatchSnapshot(
    val targetMessageId: String,
    val previousContent: String
)

data class CanvasArtifactState(
    val messageId: String,
    val language: String,
    val originalCode: String,
    val editedCode: String,
    val version: Int = 1
)

data class StorageStats(
    val imageCacheBytes: Long = 0L,
    val localModelsBytes: Long = 0L,
    val installedModelCount: Int = 0
)

data class PendingLocationRequest(
    val prompt: String,
    val toolMode: OxyToolMode,
    val fromVoiceMode: Boolean = false,
    val isLocating: Boolean = false,
    val statusMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class OxyAgentViewModel(
    private val firestoreRepository: OxyDataRepository,
    private val settingsRepository: OxySettingsRepository,
    private val agentTools: OxyAgentTools = OxyAgentTools(),
    private val aiEngine: OxyAiEngine = OxyAiEngine(),
    private val localModelManager: OxyLocalModelManager? = null,
    private val mediaCache: OxyMediaCache? = null,
    private val networkMonitor: OxyNetworkMonitor? = null
) : ViewModel() {

    private val _selectedConversationId = MutableStateFlow<String?>(null)
    val selectedConversationId: StateFlow<String?> = _selectedConversationId.asStateFlow()

    private val _composerState = MutableStateFlow(ComposerState())
    val composerState: StateFlow<ComposerState> = _composerState.asStateFlow()

    private val _streamingDraft = MutableStateFlow<StreamingDraft?>(null)
    val streamingDraft: StateFlow<StreamingDraft?> =
        combine(_streamingDraft, _selectedConversationId) { draft, selectedId ->
            if (draft != null && draft.conversationId == selectedId) draft else null
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    private val _followUpSuggestions = MutableStateFlow<List<String>>(emptyList())
    val followUpSuggestions: StateFlow<List<String>> = _followUpSuggestions.asStateFlow()

    private val _latestCompletedVoiceReply = MutableStateFlow<Pair<String, String>?>(null)
    val latestCompletedVoiceReply: StateFlow<Pair<String, String>?> = _latestCompletedVoiceReply.asStateFlow()

    private val _storageStats = MutableStateFlow(StorageStats())
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    private val _deviceRamInfo = MutableStateFlow(localModelManager?.inspectDeviceRam() ?: DeviceRamInfo())
    val deviceRamInfo: StateFlow<DeviceRamInfo> = _deviceRamInfo.asStateFlow()

    private val _appliedPatches = MutableStateFlow<Map<String, AppliedPatchSnapshot>>(emptyMap())
    val appliedPatches: StateFlow<Map<String, AppliedPatchSnapshot>> = _appliedPatches.asStateFlow()

    private val _activeCanvas = MutableStateFlow<CanvasArtifactState?>(null)
    val activeCanvas: StateFlow<CanvasArtifactState?> = _activeCanvas.asStateFlow()

    private val _researchBrowserState = MutableStateFlow(ResearchBrowserState())
    val researchBrowserState: StateFlow<ResearchBrowserState> = _researchBrowserState.asStateFlow()

    private val _pendingLocationRequest = MutableStateFlow<PendingLocationRequest?>(null)
    val pendingLocationRequest: StateFlow<PendingLocationRequest?> = _pendingLocationRequest.asStateFlow()

    private val _userLocationFix = MutableStateFlow<UserLocationFix?>(null)
    val userLocationFix: StateFlow<UserLocationFix?> = _userLocationFix.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private var activeGenerationJob: Job? = null
    private var activeDownloadJob: Job? = null
    private var activeTurnGuard: SingleTurnResponseGuard? = null

    val isOnline: StateFlow<Boolean> = networkMonitor?.isOnline
        ?: MutableStateFlow(true).asStateFlow()

    val installedLocalModels: StateFlow<List<InstalledLocalModel>> =
        localModelManager?.installedModels ?: MutableStateFlow<List<InstalledLocalModel>>(emptyList()).asStateFlow()

    val modelDownloadProgress: StateFlow<ModelDownloadProgress?> =
        localModelManager?.downloadProgress ?: MutableStateFlow<ModelDownloadProgress?>(null).asStateFlow()

    val settings: StateFlow<OxySettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), OxySettings())

    val hasReadyOfflineModel: StateFlow<Boolean> =
        combine(settings, installedLocalModels) { cfg, installed ->
            cfg.onDeviceModelPath.isNotBlank() &&
                installed.any { it.absolutePath == cfg.onDeviceModelPath }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)

    val conversationsState: StateFlow<DataLoadState<List<Conversation>>> =
        firestoreRepository.observeConversations()
            .map<List<Conversation>, DataLoadState<List<Conversation>>> { DataLoadState.Success(it) }
            .catch { error -> emit(unwrapFirestoreFlowError(error, "Failed to sync conversations")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DataLoadState.Loading)

    val messagesState: StateFlow<DataLoadState<List<ChatMessage>>> =
        _selectedConversationId
            .flatMapLatest { convId ->
                if (convId.isNullOrBlank()) {
                    flowOf<DataLoadState<List<ChatMessage>>>(DataLoadState.Success(emptyList()))
                } else {
                    firestoreRepository.observeMessages(convId)
                        .map<List<ChatMessage>, DataLoadState<List<ChatMessage>>> { DataLoadState.Success(it) }
                        .catch { error -> emit(unwrapFirestoreFlowError(error, "Failed to load messages")) }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DataLoadState.Success(emptyList()))

    val personasState: StateFlow<DataLoadState<List<AgentPersona>>> =
        firestoreRepository.observePersonas()
            .map<List<AgentPersona>, DataLoadState<List<AgentPersona>>> { custom ->
                DataLoadState.Success(OxyBuiltInDefaults.builtInPersonas + custom)
            }
            .catch { error -> emit(unwrapFirestoreFlowError(error, "Failed to load personas")) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000L),
                DataLoadState.Success(OxyBuiltInDefaults.builtInPersonas)
            )

    val templatesState: StateFlow<DataLoadState<List<PromptTemplate>>> =
        firestoreRepository.observeTemplates()
            .map<List<PromptTemplate>, DataLoadState<List<PromptTemplate>>> { custom ->
                DataLoadState.Success(custom + OxyBuiltInDefaults.builtInTemplates)
            }
            .catch { error -> emit(unwrapFirestoreFlowError(error, "Failed to load templates")) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000L),
                DataLoadState.Success(OxyBuiltInDefaults.builtInTemplates)
            )

    val memoriesState: StateFlow<DataLoadState<List<MemoryFact>>> =
        firestoreRepository.observeMemories()
            .map<List<MemoryFact>, DataLoadState<List<MemoryFact>>> { DataLoadState.Success(it) }
            .catch { error -> emit(unwrapFirestoreFlowError(error, "Failed to load memories")) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DataLoadState.Loading)

    val activePersona: StateFlow<AgentPersona> =
        combine(personasState, settings) { pState, cfg ->
            val all = (pState as? DataLoadState.Success)?.data ?: OxyBuiltInDefaults.builtInPersonas
            all.firstOrNull { it.id == cfg.activePersonaId } ?: OxyBuiltInDefaults.builtInPersonas.first()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), OxyBuiltInDefaults.builtInPersonas.first())

    init {
        refreshStorageStats()
        viewModelScope.launch {
            val saved = settingsRepository.settingsFlow.first()
            _composerState.update { it.copy(deepThinkEnabled = saved.deepThinkEnabled) }
            val fileName = saved.onDeviceModelPath.substringAfterLast('/')
            if (OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(fileName)) {
                val fallback = localModelManager?.installedModels?.value?.firstOrNull()?.absolutePath.orEmpty()
                settingsRepository.updateOnDeviceModelPath(fallback)
            }
        }
    }

    private fun unwrapFirestoreFlowError(error: Throwable, fallback: String): DataLoadState.Error {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) {
            throw error
        }
        val root = firestoreError ?: error
        return DataLoadState.Error(root.message ?: fallback)
    }

    fun refreshStorageStats() {
        localModelManager?.refreshInstalledModels()
        localModelManager?.inspectDeviceRam()?.let { _deviceRamInfo.value = it }
        _storageStats.value = StorageStats(
            imageCacheBytes = mediaCache?.totalCacheBytes() ?: 0L,
            localModelsBytes = localModelManager?.totalStorageBytes() ?: 0L,
            installedModelCount = localModelManager?.installedModels?.value?.size ?: 0
        )
    }

    // --- COMPOSER ACTIONS ---

    fun updateComposerText(value: String) {
        _composerState.update { it.copy(text = value, errorMessage = null, missingModelRequired = false) }
    }

    fun appendVoiceInput(spokenText: String) {
        if (spokenText.isBlank()) return
        _composerState.update { current ->
            val joined = if (current.text.isBlank()) spokenText.trim() else "${current.text.trim()} ${spokenText.trim()}"
            current.copy(text = joined, errorMessage = null, missingModelRequired = false)
        }
    }

    fun selectToolMode(mode: OxyToolMode) {
        _composerState.update { it.copy(selectedToolMode = mode) }
    }

    fun toggleDeepThink() {
        val next = !_composerState.value.deepThinkEnabled
        _composerState.update { it.copy(deepThinkEnabled = next) }
        viewModelScope.launch {
            settingsRepository.updateDeepThinkEnabled(next)
        }
    }

    fun attachImage(uri: Uri, bitmap: Bitmap) {
        _composerState.update {
            it.copy(
                attachedImageUri = uri,
                attachedImageBitmap = bitmap,
                selectedToolMode = if (it.selectedToolMode == OxyToolMode.AUTO) OxyToolMode.IMAGE else it.selectedToolMode
            )
        }
    }

    fun clearAttachedImage() {
        _composerState.update { it.copy(attachedImageUri = null, attachedImageBitmap = null) }
    }

    fun attachDocument(doc: AttachedDocument) {
        _composerState.update { it.copy(attachedDocument = doc) }
        _snackbarEvents.tryEmit("Attached ${doc.fileName}")
    }

    fun clearAttachedDocument() {
        _composerState.update { it.copy(attachedDocument = null) }
    }

    fun applyPromptTemplate(template: PromptTemplate) {
        _composerState.update {
            it.copy(
                text = template.promptText,
                selectedToolMode = OxyToolMode.safeValueOf(template.recommendedTool),
                errorMessage = null,
                missingModelRequired = false
            )
        }
    }

    fun dismissComposerError() {
        _composerState.update { it.copy(errorMessage = null, missingModelRequired = false) }
    }

    fun consumeLatestVoiceReply() {
        _latestCompletedVoiceReply.value = null
    }

    // --- CONVERSATION MANAGEMENT ---

    fun startNewChat() {
        // Do not abort active background generation for prior chat
        _selectedConversationId.value = null
        _followUpSuggestions.value = emptyList()
        _composerState.update { it.copy(errorMessage = null, lastFailedPrompt = null, missingModelRequired = false) }
    }

    fun selectConversation(conversationId: String) {
        if (_selectedConversationId.value != conversationId) {
            // Do not abort active background generation for prior chat
            _selectedConversationId.value = conversationId
            _followUpSuggestions.value = emptyList()
            _composerState.update { it.copy(errorMessage = null, missingModelRequired = false) }
        }
    }

    fun togglePinConversation(conversation: Conversation) {
        viewModelScope.launch {
            firestoreRepository.updateConversationMeta(
                conversationId = conversation.id,
                pinned = !conversation.pinned
            ).onFailure { err ->
                _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to update pin")
            }
        }
    }

    fun renameConversation(conversationId: String, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            firestoreRepository.updateConversationMeta(
                conversationId = conversationId,
                title = clean
            ).onSuccess {
                _snackbarEvents.tryEmit("Conversation renamed")
            }.onFailure { err ->
                _snackbarEvents.tryEmit(err.localizedMessage ?: "Rename failed")
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            if (_selectedConversationId.value == conversationId) {
                stopStreaming()
                _selectedConversationId.value = null
                _followUpSuggestions.value = emptyList()
            }
            firestoreRepository.deleteConversation(conversationId)
                .onSuccess { _snackbarEvents.tryEmit("Conversation deleted") }
                .onFailure { err -> _snackbarEvents.tryEmit(err.localizedMessage ?: "Delete failed") }
        }
    }

    fun buildExportMarkdown(): String {
        val messages = (messagesState.value as? DataLoadState.Success)?.data.orEmpty()
        val convId = _selectedConversationId.value
        val title = (conversationsState.value as? DataLoadState.Success)?.data
            ?.firstOrNull { it.id == convId }?.title ?: "OXY 4.1 Conversation"
        return buildString {
            appendLine("# $title")
            appendLine("_Exported from OXY 4.1 Offline AI by MR_GAMING1141_")
            appendLine()
            messages.forEach { msg ->
                val header = if (msg.role == "assistant") "## OXY 4.1 (${msg.engineUsed})" else "## You"
                appendLine(header)
                if (!msg.attachmentSummary.isNullOrBlank()) {
                    appendLine("> ${msg.attachmentSummary}")
                    appendLine()
                }
                appendLine(msg.content)
                appendLine()
            }
        }
    }

    // --- OFFLINE AGENT EXECUTION + EDIT / REGENERATE ---

    fun sendQuickPrompt(promptText: String, toolMode: OxyToolMode = OxyToolMode.AUTO) {
        _composerState.update {
            it.copy(text = promptText, selectedToolMode = toolMode, errorMessage = null, missingModelRequired = false)
        }
        sendMessage()
    }

    fun retryLastFailedPrompt() {
        val last = _composerState.value.lastFailedPrompt ?: return
        _composerState.update { it.copy(text = last, errorMessage = null, missingModelRequired = false) }
        sendMessage()
    }

    fun regenerateLastResponse() {
        val currentMessages = (messagesState.value as? DataLoadState.Success)?.data.orEmpty()
        val lastAssistant = currentMessages.lastOrNull { it.role == "assistant" }
        if (lastAssistant != null) {
            regenerateFromMessage(lastAssistant)
            return
        }
        val lastUserMsg = currentMessages.lastOrNull { it.role == "user" } ?: return
        _composerState.update {
            it.copy(
                text = lastUserMsg.content,
                selectedToolMode = OxyToolMode.safeValueOf(lastUserMsg.toolMode),
                errorMessage = null,
                missingModelRequired = false
            )
        }
        sendMessage()
    }

    fun regenerateFromMessage(assistantMessage: ChatMessage) {
        if (_streamingDraft.value?.active == true) return
        val convId = _selectedConversationId.value ?: return
        val currentMessages = (messagesState.value as? DataLoadState.Success)?.data.orEmpty()
        val idx = currentMessages.indexOfFirst { it.id == assistantMessage.id }
        if (idx < 0) return

        val precedingUser = currentMessages.subList(0, idx).lastOrNull { it.role == "user" } ?: return
        val userIdx = currentMessages.indexOfFirst { it.id == precedingUser.id }.coerceAtLeast(0)
        val priorHistory = currentMessages.subList(0, userIdx)
        val idsStrictlyAfter = if (idx + 1 < currentMessages.size) {
            currentMessages.subList(idx + 1, currentMessages.size).map { it.id }.filter { it.isNotBlank() }
        } else {
            emptyList()
        }

        viewModelScope.launch {
            if (idsStrictlyAfter.isNotEmpty()) {
                firestoreRepository.deleteMessages(convId, idsStrictlyAfter)
            }
            executeTurnOnExistingUserMessage(
                convId = convId,
                finalPrompt = precedingUser.content,
                requestedToolMode = OxyToolMode.safeValueOf(precedingUser.toolMode),
                priorMessages = priorHistory,
                attachedImage = null,
                attachedDoc = null,
                targetBranchMessage = assistantMessage
            )
        }
    }

    fun switchMessageBranch(assistantMessage: ChatMessage, newIndex: Int) {
        val convId = _selectedConversationId.value ?: return
        if (assistantMessage.id.isBlank()) return
        val branches = assistantMessage.parsedBranches()
        if (branches.isEmpty()) return
        val safeIdx = newIndex.coerceIn(0, branches.lastIndex)
        if (safeIdx == assistantMessage.activeBranchIndex) return

        viewModelScope.launch {
            firestoreRepository.updateMessageBranches(
                conversationId = convId,
                messageId = assistantMessage.id,
                branches = branches,
                activeBranchIndex = safeIdx
            ).onFailure { err ->
                _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to switch response branch")
            }
        }
    }

    fun applyDiffPatch(sourceAssistantMsgId: String, patch: CodePatchBlock) {
        val convId = _selectedConversationId.value ?: return
        val messages = (messagesState.value as? DataLoadState.Success)?.data.orEmpty()
        val sourceIdx = messages.indexOfFirst { it.id == sourceAssistantMsgId }
            .let { if (it >= 0) it else messages.lastIndex }

        // Locate the most recent earlier assistant message containing matching target code
        val candidateTargets = messages.subList(0, sourceIdx.coerceAtLeast(0))
            .asReversed()
            .filter { it.role == "assistant" }

        for (target in candidateTargets) {
            when (val res = OxyDiffPatchEngine.applyPatchToMessage(target.content, patch)) {
                is PatchApplyResult.Success -> {
                    val patchKey = "${sourceAssistantMsgId}_${patch.id}"
                    viewModelScope.launch {
                        firestoreRepository.updateMessageContent(convId, target.id, res.updatedMessageContent)
                            .onSuccess {
                                _appliedPatches.update {
                                    it + (patchKey to AppliedPatchSnapshot(target.id, res.previousMessageContent))
                                }
                                _activeCanvas.update { canvas ->
                                    if (canvas != null && canvas.messageId == target.id) {
                                        canvas.copy(
                                            originalCode = res.updatedCodeBlock,
                                            editedCode = res.updatedCodeBlock,
                                            version = canvas.version + 1
                                        )
                                    } else canvas
                                }
                                _snackbarEvents.tryEmit("Surgical patch applied cleanly!")
                            }
                            .onFailure { err ->
                                _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to save patched code")
                            }
                    }
                    return
                }
                is PatchApplyResult.NotMatched -> Unit
            }
        }

        // Also try active Canvas directly if open
        val openCanvas = _activeCanvas.value
        if (openCanvas != null) {
            val patchedCanvas = OxyDiffPatchEngine.applyPatchToCode(openCanvas.editedCode, patch)
            if (patchedCanvas != null) {
                val targetMsg = messages.firstOrNull { it.id == openCanvas.messageId }
                val updatedMsgText = if (targetMsg != null) {
                    OxyDiffPatchEngine.replaceCodeBlockInMessage(targetMsg.content, openCanvas.editedCode, patchedCanvas)
                } else null
                val patchKey = "${sourceAssistantMsgId}_${patch.id}"
                viewModelScope.launch {
                    if (targetMsg != null && updatedMsgText != null) {
                        firestoreRepository.updateMessageContent(convId, targetMsg.id, updatedMsgText)
                    }
                    _appliedPatches.update {
                        it + (patchKey to AppliedPatchSnapshot(openCanvas.messageId, targetMsg?.content ?: openCanvas.editedCode))
                    }
                    _activeCanvas.value = openCanvas.copy(
                        originalCode = patchedCanvas,
                        editedCode = patchedCanvas,
                        version = openCanvas.version + 1
                    )
                    _snackbarEvents.tryEmit("Patched live Canvas artifact!")
                }
                return
            }
        }

        _snackbarEvents.tryEmit("Could not match patch lines to prior code. Open Canvas to edit directly.")
    }

    fun undoDiffPatch(sourceAssistantMsgId: String, patchId: String) {
        val convId = _selectedConversationId.value ?: return
        val patchKey = "${sourceAssistantMsgId}_$patchId"
        val snapshot = _appliedPatches.value[patchKey] ?: return
        viewModelScope.launch {
            firestoreRepository.updateMessageContent(convId, snapshot.targetMessageId, snapshot.previousContent)
                .onSuccess {
                    _appliedPatches.update { it - patchKey }
                    _snackbarEvents.tryEmit("Reverted patch cleanly")
                }
        }
    }

    fun openCanvasArtifact(messageId: String, language: String, code: String) {
        val current = _activeCanvas.value
        val nextVer = if (current != null && current.messageId == messageId) current.version else 1
        _activeCanvas.value = CanvasArtifactState(
            messageId = messageId,
            language = language,
            originalCode = code,
            editedCode = code,
            version = nextVer
        )
    }

    fun updateCanvasCode(newCode: String) {
        _activeCanvas.update { it?.copy(editedCode = newCode) }
    }

    fun saveCanvasEditsToChat() {
        val canvas = _activeCanvas.value ?: return
        val convId = _selectedConversationId.value ?: return
        val messages = (messagesState.value as? DataLoadState.Success)?.data.orEmpty()
        val targetMsg = messages.firstOrNull { it.id == canvas.messageId } ?: return
        val updatedContent = OxyDiffPatchEngine.replaceCodeBlockInMessage(
            messageContent = targetMsg.content,
            oldCode = canvas.originalCode,
            newCode = canvas.editedCode
        )
        viewModelScope.launch {
            firestoreRepository.updateMessageContent(convId, targetMsg.id, updatedContent)
                .onSuccess {
                    _activeCanvas.value = canvas.copy(
                        originalCode = canvas.editedCode,
                        version = canvas.version + 1
                    )
                    _snackbarEvents.tryEmit("Canvas changes saved to chat (v${canvas.version + 1})")
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to save Canvas edits")
                }
        }
    }

    fun closeCanvas() {
        _activeCanvas.value = null
    }

    // --- LIVE AI RESEARCH BROWSER ACTIONS ---

    fun openResearchBrowser(initialUrl: String? = null, title: String? = null, enableWatchLive: Boolean? = null) {
        val resolvedUrl = if (!initialUrl.isNullOrBlank()) {
            OxyBrowserUrlSanitizer.resolveOmniboxInput(initialUrl)
        } else {
            null
        }
        _researchBrowserState.update { cur ->
            val targetUrl = resolvedUrl
                ?: cur.visitedPages.lastOrNull()?.url
                ?: cur.currentUrl.ifBlank { ResearchBrowserState.DEFAULT_HOME_URL }
            val updatedPages = if (resolvedUrl != null) {
                OxyBrowserUrlSanitizer.mergeVisitedPage(
                    cur.visitedPages,
                    ResearchPageEntry(
                        url = resolvedUrl,
                        title = title?.takeIf { it.isNotBlank() } ?: OxyBrowserUrlSanitizer.extractDisplayDomain(resolvedUrl),
                        status = ResearchPageStatus.READING
                    )
                )
            } else {
                cur.visitedPages
            }
            cur.copy(
                isOpen = true,
                watchLiveEnabled = enableWatchLive ?: cur.watchLiveEnabled,
                currentUrl = targetUrl,
                pageTitle = title?.takeIf { it.isNotBlank() } ?: cur.pageTitle,
                visitedPages = updatedPages,
                errorMessage = null,
                navigationNonce = cur.navigationNonce + 1L
            )
        }
    }

    fun closeResearchBrowser() {
        _researchBrowserState.update { it.copy(isOpen = false) }
    }

    fun toggleBrowserWatchLive() {
        _researchBrowserState.update { cur ->
            val next = !cur.watchLiveEnabled
            cur.copy(
                watchLiveEnabled = next,
                isOpen = if (next) true else cur.isOpen
            )
        }
    }

    fun navigateResearchBrowser(rawInput: String) {
        val resolved = OxyBrowserUrlSanitizer.resolveOmniboxInput(rawInput)
        if (resolved == null) {
            _researchBrowserState.update {
                it.copy(errorMessage = "Only safe https:// or http:// web addresses are supported.")
            }
            return
        }
        _researchBrowserState.update { cur ->
            cur.copy(
                currentUrl = resolved,
                isLoading = true,
                loadProgress = 15,
                errorMessage = null,
                visitedPages = OxyBrowserUrlSanitizer.mergeVisitedPage(
                    cur.visitedPages,
                    ResearchPageEntry(
                        url = resolved,
                        title = OxyBrowserUrlSanitizer.extractDisplayDomain(resolved),
                        status = ResearchPageStatus.READING
                    )
                ),
                navigationNonce = cur.navigationNonce + 1L
            )
        }
    }

    fun onResearchBrowserPageUpdate(
        url: String? = null,
        title: String? = null,
        isLoading: Boolean? = null,
        progress: Int? = null,
        canGoBack: Boolean? = null,
        canGoForward: Boolean? = null,
        errorMessage: String? = null,
        clearError: Boolean = false
    ) {
        _researchBrowserState.update { cur ->
            val safeUrl = url?.takeIf { OxyBrowserUrlSanitizer.isSafeHttpUrl(it) } ?: cur.currentUrl
            val cleanTitle = title?.trim()?.takeIf { it.isNotBlank() } ?: cur.pageTitle
            val updatedPages = if (url != null && OxyBrowserUrlSanitizer.isSafeHttpUrl(url)) {
                OxyBrowserUrlSanitizer.mergeVisitedPage(
                    cur.visitedPages,
                    ResearchPageEntry(
                        url = safeUrl,
                        title = cleanTitle,
                        status = if (isLoading == false) ResearchPageStatus.READ else ResearchPageStatus.READING
                    )
                )
            } else {
                cur.visitedPages
            }
            cur.copy(
                currentUrl = safeUrl,
                pageTitle = cleanTitle,
                isLoading = isLoading ?: cur.isLoading,
                loadProgress = progress ?: cur.loadProgress,
                canGoBack = canGoBack ?: cur.canGoBack,
                canGoForward = canGoForward ?: cur.canGoForward,
                visitedPages = updatedPages,
                errorMessage = if (clearError) null else (errorMessage ?: cur.errorMessage)
            )
        }
    }

    suspend fun fetchReadablePageForBrowser(url: String): Pair<String, String>? {
        return agentTools.fetchReadableWebPageForBrowser(url)
    }

    fun summarizeBrowserPage(url: String, title: String, domText: String) {
        viewModelScope.launch {
            val cleanedDom = domText.trim()
            val finalTitle = title.ifBlank { OxyBrowserUrlSanitizer.extractDisplayDomain(url) }
            val pageContent = if (cleanedDom.length >= 120) {
                "TITLE: $finalTitle\nURL: $url\n\nCONTENT:\n${cleanedDom.take(16_000)}"
            } else {
                agentTools.fetchReadableWebPageForBrowser(url)?.second ?: cleanedDom
            }

            if (pageContent.isBlank()) {
                _snackbarEvents.tryEmit("Could not read page text yet — wait for page load and retry.")
                return@launch
            }

            val domain = OxyBrowserUrlSanitizer.extractDisplayDomain(url)
            val attachedPage = AttachedDocument(
                fileName = "Web: ${finalTitle.take(36)}",
                mimeType = "text/plain",
                sizeBytes = pageContent.length.toLong(),
                extractedText = pageContent
            )
            _researchBrowserState.update {
                it.copy(
                    isOpen = false,
                    extractedPageText = pageContent
                )
            }
            _composerState.update {
                it.copy(
                    text = "Summarize this webpage ($domain) clearly with key takeaways and bullet points.",
                    attachedDocument = attachedPage,
                    selectedToolMode = OxyToolMode.AUTO,
                    errorMessage = null,
                    missingModelRequired = false
                )
            }
            sendMessage()
        }
    }

    fun askAboutBrowserPage(url: String, title: String, domText: String) {
        viewModelScope.launch {
            val cleanedDom = domText.trim()
            val finalTitle = title.ifBlank { OxyBrowserUrlSanitizer.extractDisplayDomain(url) }
            val pageContent = if (cleanedDom.length >= 120) {
                "TITLE: $finalTitle\nURL: $url\n\nCONTENT:\n${cleanedDom.take(16_000)}"
            } else {
                agentTools.fetchReadableWebPageForBrowser(url)?.second
                    ?: "URL: $url\nTITLE: $finalTitle"
            }

            val attachedPage = AttachedDocument(
                fileName = "Web: ${finalTitle.take(36)}",
                mimeType = "text/plain",
                sizeBytes = pageContent.length.toLong(),
                extractedText = pageContent
            )
            _researchBrowserState.update {
                it.copy(
                    isOpen = false,
                    extractedPageText = pageContent
                )
            }
            _composerState.update {
                it.copy(
                    attachedDocument = attachedPage,
                    selectedToolMode = OxyToolMode.AUTO,
                    errorMessage = null
                )
            }
            _snackbarEvents.tryEmit("Page attached to chat — ask OXY anything about it")
        }
    }

    private fun handleBrowserResearchEvent(event: BrowserResearchEvent) {
        when (event) {
            is BrowserResearchEvent.SearchStarted -> {
                val status = "Searching web: \"${event.query.take(48)}\""
                _streamingDraft.update {
                    it?.copy(isBrowsingWeb = true, browsingStatus = status)
                }
                _researchBrowserState.update { cur ->
                    cur.copy(
                        isAiBrowsing = true,
                        aiActivityBanner = status,
                        currentUrl = if (cur.watchLiveEnabled || !cur.isOpen) event.searchUrl else cur.currentUrl,
                        pageTitle = "Research: ${event.query.take(36)}",
                        navigationNonce = if (cur.watchLiveEnabled) cur.navigationNonce + 1L else cur.navigationNonce
                    )
                }
            }
            is BrowserResearchEvent.SourcesDiscovered -> {
                val status = "Found ${event.pages.size} sources • preparing reader"
                _streamingDraft.update {
                    it?.copy(
                        isBrowsingWeb = true,
                        browsingStatus = status,
                        browsedPages = event.pages
                    )
                }
                _researchBrowserState.update { cur ->
                    val merged = event.pages.fold(cur.visitedPages) { acc, entry ->
                        OxyBrowserUrlSanitizer.mergeVisitedPage(acc, entry)
                    }
                    val firstUrl = event.pages.firstOrNull()?.url
                    cur.copy(
                        isAiBrowsing = true,
                        aiActivityBanner = status,
                        visitedPages = merged,
                        currentUrl = if (firstUrl != null && (cur.watchLiveEnabled || !cur.isOpen)) firstUrl else cur.currentUrl,
                        navigationNonce = if (firstUrl != null && cur.watchLiveEnabled) cur.navigationNonce + 1L else cur.navigationNonce
                    )
                }
            }
            is BrowserResearchEvent.ReadingPage -> {
                val domain = OxyBrowserUrlSanitizer.extractDisplayDomain(event.url)
                val status = "Reading $domain…"
                _streamingDraft.update { draft ->
                    draft?.copy(
                        isBrowsingWeb = true,
                        browsingStatus = status,
                        browsedPages = OxyBrowserUrlSanitizer.mergeVisitedPage(
                            draft.browsedPages,
                            ResearchPageEntry(event.url, event.title, domain, ResearchPageStatus.READING)
                        )
                    )
                }
                _researchBrowserState.update { cur ->
                    val entry = ResearchPageEntry(event.url, event.title, domain, ResearchPageStatus.READING)
                    cur.copy(
                        isAiBrowsing = true,
                        aiActivityBanner = "AI is reading $domain…",
                        visitedPages = OxyBrowserUrlSanitizer.mergeVisitedPage(cur.visitedPages, entry),
                        currentUrl = if (cur.watchLiveEnabled) event.url else cur.currentUrl,
                        pageTitle = if (cur.watchLiveEnabled) event.title.ifBlank { domain } else cur.pageTitle,
                        navigationNonce = if (cur.watchLiveEnabled) cur.navigationNonce + 1L else cur.navigationNonce
                    )
                }
            }
            is BrowserResearchEvent.PageExtracted -> {
                val domain = OxyBrowserUrlSanitizer.extractDisplayDomain(event.url)
                val entry = ResearchPageEntry(event.url, event.title, domain, ResearchPageStatus.READ)
                _streamingDraft.update { draft ->
                    draft?.copy(
                        browsedPages = OxyBrowserUrlSanitizer.mergeVisitedPage(draft.browsedPages, entry)
                    )
                }
                _researchBrowserState.update { cur ->
                    cur.copy(
                        visitedPages = OxyBrowserUrlSanitizer.mergeVisitedPage(cur.visitedPages, entry),
                        extractedPageText = event.extractedText.take(16_000)
                    )
                }
            }
            is BrowserResearchEvent.PageFailed -> {
                val domain = OxyBrowserUrlSanitizer.extractDisplayDomain(event.url)
                val entry = ResearchPageEntry(event.url, domain, domain, ResearchPageStatus.FAILED)
                _streamingDraft.update { draft ->
                    draft?.copy(
                        browsedPages = OxyBrowserUrlSanitizer.mergeVisitedPage(draft.browsedPages, entry)
                    )
                }
                _researchBrowserState.update { cur ->
                    cur.copy(visitedPages = OxyBrowserUrlSanitizer.mergeVisitedPage(cur.visitedPages, entry))
                }
            }
            is BrowserResearchEvent.ResearchFinished -> {
                _streamingDraft.update {
                    it?.copy(isBrowsingWeb = false, browsingStatus = event.summaryStatus)
                }
                _researchBrowserState.update {
                    it.copy(isAiBrowsing = false, aiActivityBanner = event.summaryStatus)
                }
            }
        }
    }

    fun editAndResendMessage(userMessage: ChatMessage, newContent: String) {
        val clean = newContent.trim()
        if (clean.isBlank() || _streamingDraft.value?.active == true) return
        val convId = _selectedConversationId.value ?: return
        val currentMessages = (messagesState.value as? DataLoadState.Success)?.data.orEmpty()
        val idx = currentMessages.indexOfFirst { it.id == userMessage.id }
        if (idx < 0) return

        val priorHistory = currentMessages.subList(0, idx)
        val idsToDelete = if (idx + 1 < currentMessages.size) {
            currentMessages.subList(idx + 1, currentMessages.size).map { it.id }.filter { it.isNotBlank() }
        } else {
            emptyList()
        }

        viewModelScope.launch {
            firestoreRepository.updateMessageContent(convId, userMessage.id, clean)
            if (idsToDelete.isNotEmpty()) {
                firestoreRepository.deleteMessages(convId, idsToDelete)
            }
            executeTurnOnExistingUserMessage(
                convId = convId,
                finalPrompt = clean,
                requestedToolMode = OxyToolMode.safeValueOf(userMessage.toolMode),
                priorMessages = priorHistory,
                attachedImage = null,
                attachedDoc = null
            )
        }
    }

    fun continueFromMessage(assistantMessage: ChatMessage) {
        if (_streamingDraft.value?.active == true) return
        val convId = _selectedConversationId.value ?: return
        if (assistantMessage.id.isBlank()) return
        val currentMessages = (messagesState.value as? DataLoadState.Success)?.data.orEmpty()
        val idx = currentMessages.indexOfFirst { it.id == assistantMessage.id }
        if (idx < 0) return

        val cleanedExisting = assistantMessage.content
            .replace("\n\n_(Generation stopped — tap Continue to finish)_", "")
            .trimEnd()
        val priorHistory = currentMessages.subList(0, idx)
        val continuationHistory = priorHistory + assistantMessage.copy(content = cleanedExisting)
        val currentSettings = settings.value
        val currentPersona = activePersona.value
        val activeMemories = (memoriesState.value as? DataLoadState.Success)?.data
            ?.filter { it.enabled }.orEmpty()

        _followUpSuggestions.value = emptyList()
        activeGenerationJob = viewModelScope.launch {
            try {
                val liveSteps = mutableListOf(
                    AgentTraceStep(
                        title = "Continue Reply",
                        detail = "Resuming offline (${currentSettings.activeModelDisplayName})",
                        status = TraceStepStatus.RUNNING
                    )
                )
                _streamingDraft.value = StreamingDraft(
                    conversationId = convId,
                    toolMode = OxyToolMode.safeValueOf(assistantMessage.toolMode),
                    engineLabel = currentSettings.activeModelDisplayName,
                    traceSteps = liveSteps.toList(),
                    partialText = cleanedExisting,
                    active = true
                )

                val continuePrompt =
                    "Continue immediately from where your previous message stopped without repeating prior lines.\n\n" +
                        "PREVIOUS ENDING:\n${cleanedExisting.takeLast(900)}"

                val outcome = aiEngine.generateReplyStream(
                    userPrompt = continuePrompt,
                    toolMode = OxyToolMode.AUTO,
                    toolContext = "",
                    persona = currentPersona,
                    activeMemories = activeMemories,
                    recentHistory = continuationHistory,
                    settings = currentSettings,
                    onEngineNotice = { notice ->
                        liveSteps.add(AgentTraceStep(title = "Offline Engine", detail = notice, status = TraceStepStatus.DONE))
                        _streamingDraft.update { it?.copy(traceSteps = liveSteps.toList()) }
                    },
                    onStatsUpdate = { tps, elapsed ->
                        _streamingDraft.update { it?.copy(tokensPerSec = tps, elapsedMs = elapsed) }
                    },
                    onTokenDelta = { added ->
                        val stitched = OxyAiEngine.mergeContinuationOverlap(cleanedExisting, added)
                        _streamingDraft.update { it?.copy(partialText = stitched) }
                    }
                )

                val merged = OxyAiEngine.mergeContinuationOverlap(cleanedExisting, outcome.fullText).trim()
                if (merged.isNotBlank()) {
                    firestoreRepository.updateMessageContent(convId, assistantMessage.id, merged)
                    firestoreRepository.updateConversationMeta(
                        conversationId = convId,
                        lastMessagePreview = merged.replace(Regex("[#*`\\n]+"), " ").trim().take(160)
                    )
                    if (outcome.wasTruncated) {
                        _snackbarEvents.tryEmit("Reached context cap — tap Continue again if needed")
                    }
                }
                _streamingDraft.value = null
            } catch (e: CancellationException) {
                _streamingDraft.value = null
                throw e
            } catch (e: MissingOfflineModelException) {
                _streamingDraft.value = null
                _composerState.update {
                    it.copy(
                        errorMessage = e.message,
                        missingModelRequired = true
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Continuation failed", e)
                _streamingDraft.value = null
                _composerState.update {
                    it.copy(errorMessage = e.localizedMessage ?: "Failed to continue response.")
                }
            }
        }
    }

    fun stopStreaming() {
        val draftSnapshot = _streamingDraft.value
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _streamingDraft.value = null

        val partial = draftSnapshot?.partialText?.trim().orEmpty()
        val convId = draftSnapshot?.conversationId.orEmpty()
        if (convId.isNotBlank() && partial.length >= 24) {
            viewModelScope.launch {
                val savedContent = "$partial\n\n_(Generation stopped — tap Continue to finish)_"
                firestoreRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = savedContent,
                    toolMode = draftSnapshot?.toolMode ?: OxyToolMode.AUTO,
                    engineUsed = "${draftSnapshot?.engineLabel ?: "OXY 4.1"} • Stopped",
                    traceSteps = draftSnapshot?.traceSteps.orEmpty(),
                    sources = draftSnapshot?.sources.orEmpty()
                )
            }
        }
    }

    private fun gracefullyCommitBackgroundDraft() {
        val draftSnapshot = _streamingDraft.value ?: return
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _streamingDraft.value = null

        val partial = draftSnapshot.partialText.trim()
        val convId = draftSnapshot.conversationId
        if (convId.isNotBlank() && partial.isNotBlank()) {
            viewModelScope.launch {
                firestoreRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = partial,
                    toolMode = draftSnapshot.toolMode,
                    engineUsed = draftSnapshot.engineLabel,
                    traceSteps = draftSnapshot.traceSteps,
                    sources = draftSnapshot.sources
                )
            }
        }
    }

    fun dismissPendingLocationRequest() {
        _pendingLocationRequest.value = null
    }

    fun onLocationPermissionDenied() {
        _pendingLocationRequest.update {
            it?.copy(
                isLocating = false,
                statusMessage = "Location permission was denied. Enter your area or city below to get accurate nearby results."
            )
        }
    }

    fun resolvePendingLocationWithGps(context: Context) {
        val pending = _pendingLocationRequest.value ?: return
        if (pending.isLocating) return
        _pendingLocationRequest.update {
            it?.copy(isLocating = true, statusMessage = null)
        }
        viewModelScope.launch {
            val rawFix = OxyLocationService.fetchCurrentLocation(context)
            if (rawFix == null) {
                val hint = if (!OxyLocationService.isLocationEnabled(context)) {
                    "Device Location / GPS is turned off. Turn on Location or enter your area below."
                } else {
                    "Couldn't get a live GPS signal right now. Enter your area or city below for exact results."
                }
                _pendingLocationRequest.update {
                    it?.copy(isLocating = false, statusMessage = hint)
                }
                return@launch
            }
            val areaLabel = agentTools.reverseGeocodeArea(rawFix.latitude, rawFix.longitude)
            val enrichedFix = rawFix.copy(label = areaLabel)
            _userLocationFix.value = enrichedFix
            _pendingLocationRequest.value = null
            if (areaLabel.isNotBlank()) {
                _snackbarEvents.tryEmit("Location set: $areaLabel")
            }
            _composerState.update {
                it.copy(
                    text = pending.prompt,
                    selectedToolMode = pending.toolMode,
                    errorMessage = null,
                    missingModelRequired = false
                )
            }
            sendMessage(fromVoiceMode = pending.fromVoiceMode, bypassLocationCheck = true, explicitLocationFix = enrichedFix)
        }
    }

    fun submitManualAreaForPendingLocation(areaInput: String) {
        val pending = _pendingLocationRequest.value ?: return
        val cleanArea = areaInput.trim()
        if (cleanArea.isBlank()) return
        val rewrittenPrompt = if (Regex("""\b(near\s+me|around\s+me|to\s+me|by\s+me|near\s+here|around\s+here|my\s+location)\b""", RegexOption.IGNORE_CASE).containsMatchIn(pending.prompt)) {
            pending.prompt.replace(
                Regex("""\b(near\s+me|around\s+me|to\s+me|by\s+me|near\s+here|around\s+here|my\s+location)\b""", RegexOption.IGNORE_CASE),
                "near $cleanArea"
            )
        } else {
            "${pending.prompt.trimEnd('?', '.', ' ')} near $cleanArea"
        }
        _pendingLocationRequest.value = null
        _composerState.update {
            it.copy(
                text = rewrittenPrompt,
                selectedToolMode = pending.toolMode,
                errorMessage = null,
                missingModelRequired = false
            )
        }
        sendMessage(fromVoiceMode = pending.fromVoiceMode, bypassLocationCheck = true)
    }

    fun sendMessage(
        fromVoiceMode: Boolean = false,
        bypassLocationCheck: Boolean = false,
        explicitLocationFix: UserLocationFix? = null
    ) {
        val snap = _composerState.value
        val rawPrompt = snap.text.trim()
        if (rawPrompt.isBlank() && snap.attachedImageBitmap == null && snap.attachedDocument == null) return
        if (_streamingDraft.value?.active == true) {
            val draftConvId = _streamingDraft.value?.conversationId
            if (draftConvId != null && draftConvId != _selectedConversationId.value) {
                gracefullyCommitBackgroundDraft()
            } else {
                return
            }
        }

        val finalPrompt = rawPrompt.ifBlank {
            when {
                snap.attachedImageBitmap != null -> "Analyze this image in detail."
                snap.attachedDocument != null -> "Analyze and summarize the attached file."
                else -> return
            }
        }

        val currentSettings = settings.value
        val currentPersona = activePersona.value
        val priorMessages = (messagesState.value as? DataLoadState.Success)?.data.orEmpty()

        val attachedImage = snap.attachedImageBitmap
        val attachedDoc = snap.attachedDocument
        val requestedToolMode = snap.selectedToolMode

        // Google Maps-style location prompt before searching "nearest <anything>" with no city/area
        val activeFix = explicitLocationFix ?: _userLocationFix.value?.takeIf { it.isFresh() }
        if (!bypassLocationCheck &&
            isOnline.value &&
            attachedImage == null &&
            attachedDoc == null &&
            activeFix == null &&
            agentTools.needsUserLocationForPrompt(finalPrompt, priorMessages)
        ) {
            _pendingLocationRequest.value = PendingLocationRequest(
                prompt = finalPrompt,
                toolMode = requestedToolMode,
                fromVoiceMode = fromVoiceMode
            )
            return
        }

        val attachmentSummary = buildList {
            if (attachedImage != null) add("Image attached")
            if (attachedDoc != null) add("File: ${attachedDoc.fileName}")
        }.joinToString(" • ").takeIf { it.isNotBlank() }

        _followUpSuggestions.value = emptyList()
        _composerState.update {
            it.copy(
                text = "",
                attachedImageUri = null,
                attachedImageBitmap = null,
                attachedDocument = null,
                errorMessage = null,
                lastFailedPrompt = null,
                missingModelRequired = false
            )
        }

        activeGenerationJob = viewModelScope.launch {
            try {
                var convId = _selectedConversationId.value
                val isFirstTurn = convId.isNullOrBlank() || priorMessages.isEmpty()
                if (convId.isNullOrBlank()) {
                    val autoTitle = generateSmartTitle(finalPrompt, "")
                    val createResult = firestoreRepository.createConversation(
                        title = autoTitle,
                        personaId = currentPersona.id,
                        lastMessagePreview = finalPrompt.take(120)
                    )
                    convId = createResult.getOrElse { err ->
                        _composerState.update {
                            it.copy(
                                errorMessage = err.localizedMessage ?: "Failed to create conversation",
                                lastFailedPrompt = finalPrompt
                            )
                        }
                        return@launch
                    }
                    _selectedConversationId.value = convId
                }

                val addedMsgId = firestoreRepository.addMessage(
                    conversationId = convId,
                    role = "user",
                    content = finalPrompt,
                    toolMode = requestedToolMode,
                    engineUsed = currentSettings.activeModelDisplayName,
                    attachmentSummary = attachmentSummary
                ).onFailure { err ->
                    _snackbarEvents.tryEmit("Sync warning: ${err.localizedMessage ?: "Could not save message"}")
                }.getOrNull()

                if (addedMsgId != null && attachedImage != null) {
                    mediaCache?.saveThumbnail(addedMsgId, attachedImage)
                    refreshStorageStats()
                }

                runAgentGenerationInternal(
                    convId = convId,
                    finalPrompt = finalPrompt,
                    requestedToolMode = requestedToolMode,
                    priorMessages = priorMessages,
                    attachedImage = attachedImage,
                    attachedDoc = attachedDoc,
                    isFirstTurn = isFirstTurn,
                    fromVoiceMode = fromVoiceMode,
                    userLocation = activeFix
                )
            } catch (e: CancellationException) {
                _streamingDraft.value = null
                throw e
            }
        }
    }

    private fun executeTurnOnExistingUserMessage(
        convId: String,
        finalPrompt: String,
        requestedToolMode: OxyToolMode,
        priorMessages: List<ChatMessage>,
        attachedImage: Bitmap?,
        attachedDoc: AttachedDocument?,
        targetBranchMessage: ChatMessage? = null
    ) {
        _followUpSuggestions.value = emptyList()
        activeGenerationJob = viewModelScope.launch {
            runAgentGenerationInternal(
                convId = convId,
                finalPrompt = finalPrompt,
                requestedToolMode = requestedToolMode,
                priorMessages = priorMessages,
                attachedImage = attachedImage,
                attachedDoc = attachedDoc,
                isFirstTurn = priorMessages.isEmpty(),
                fromVoiceMode = false,
                targetBranchMessage = targetBranchMessage
            )
        }
    }

    private suspend fun runAgentGenerationInternal(
        convId: String,
        finalPrompt: String,
        requestedToolMode: OxyToolMode,
        priorMessages: List<ChatMessage>,
        attachedImage: Bitmap?,
        attachedDoc: AttachedDocument?,
        isFirstTurn: Boolean,
        fromVoiceMode: Boolean,
        targetBranchMessage: ChatMessage? = null,
        userLocation: UserLocationFix? = _userLocationFix.value?.takeIf { it.isFresh() }
    ) {
        val currentSettings = settings.value
        val currentPersona = activePersona.value
        val deepThinkActive = _composerState.value.deepThinkEnabled
        val activeMemories = (memoriesState.value as? DataLoadState.Success)?.data
            ?.filter { it.enabled }.orEmpty()

        val turnId = UUID.randomUUID().toString()
        val turnGuard = SingleTurnResponseGuard(turnId)
        activeTurnGuard = turnGuard

        try {
            val liveSteps = mutableListOf(
                AgentTraceStep(
                    title = "Offline Setup",
                    detail = buildString {
                        append("${currentPersona.name} • ${currentSettings.activeModelDisplayName} • ${activeMemories.size} memories")
                        if (deepThinkActive) append(" • Deep Think")
                    },
                    status = TraceStepStatus.DONE,
                    durationMs = 4L
                )
            )
            _streamingDraft.value = StreamingDraft(
                conversationId = convId,
                toolMode = requestedToolMode,
                engineLabel = currentSettings.activeModelDisplayName,
                traceSteps = liveSteps.toList(),
                partialText = "",
                active = true,
                turnId = turnId
            )

            fun upsertTraceStep(step: AgentTraceStep) {
                if (turnGuard.isCompleted()) return
                val idx = liveSteps.indexOfLast { it.title == step.title }
                if (idx >= 0 && liveSteps[idx].status == TraceStepStatus.RUNNING) {
                    liveSteps[idx] = step
                } else {
                    liveSteps.add(step)
                }
                _streamingDraft.update { it?.copy(traceSteps = liveSteps.toList()) }
            }

            val toolResult = agentTools.executeTools(
                prompt = finalPrompt,
                requestedMode = requestedToolMode,
                hasImage = attachedImage != null,
                attachedDocument = attachedDoc,
                isOnline = isOnline.value,
                recentHistory = priorMessages,
                userLocation = userLocation,
                onBrowserEvent = { event -> handleBrowserResearchEvent(event) },
                onTraceUpdate = { step -> upsertTraceStep(step) }
            )

            _streamingDraft.update {
                it?.copy(
                    toolMode = toolResult.effectiveMode,
                    sources = toolResult.sources
                )
            }

            val genStart = System.currentTimeMillis()
            val verifiedLocalReply = toolResult.directVerifiedReply?.takeIf {
                it.isNotBlank() && attachedImage == null && attachedDoc == null && !deepThinkActive
            }

            val outcome = if (verifiedLocalReply != null) {
                if (!turnGuard.isCompleted() && activeTurnGuard?.turnId == turnId) {
                    _streamingDraft.update { it?.copy(partialText = verifiedLocalReply) }
                }
                upsertTraceStep(
                    AgentTraceStep(
                        title = "Verified Place Synthesis",
                        detail = "Assembled exact km distances & map links from live search",
                        status = TraceStepStatus.DONE,
                        durationMs = (System.currentTimeMillis() - genStart).coerceAtLeast(1L)
                    )
                )
                com.example.agent.GenerationOutcome(
                    fullText = verifiedLocalReply,
                    engineUsedLabel = "${currentSettings.activeModelDisplayName} • Live Maps"
                )
            } else {
                upsertTraceStep(
                    AgentTraceStep(
                        title = if (deepThinkActive) "Deep Think Inference" else "On-Device Inference",
                        detail = "Running ${currentSettings.activeModelDisplayName} offline…",
                        status = TraceStepStatus.RUNNING
                    )
                )

                aiEngine.generateReplyStream(
                    userPrompt = finalPrompt,
                    toolMode = toolResult.effectiveMode,
                    toolContext = toolResult.toolContext,
                    persona = currentPersona,
                    activeMemories = activeMemories,
                    recentHistory = priorMessages,
                    settings = currentSettings,
                    deepThinkEnabled = deepThinkActive,
                    turnId = turnId,
                    onEngineNotice = { notice ->
                        upsertTraceStep(
                            AgentTraceStep(
                                title = "On-Device Engine",
                                detail = notice,
                                status = TraceStepStatus.DONE
                            )
                        )
                    },
                    onStatsUpdate = { tps, elapsed ->
                        if (!turnGuard.isCompleted()) {
                            _streamingDraft.update { it?.copy(tokensPerSec = tps, elapsedMs = elapsed) }
                        }
                    },
                    onTokenDelta = { accumulated ->
                        if (!turnGuard.isCompleted() && activeTurnGuard?.turnId == turnId) {
                            _streamingDraft.update { it?.copy(partialText = accumulated) }
                        }
                    }
                )
            }

            // Single-turn completion flag check: guarantee only one finalized commit per turn
            if (!turnGuard.tryMarkCompleted()) {
                _streamingDraft.value = null
                return
            }

            val genElapsed = System.currentTimeMillis() - genStart
            val finalAnswer = outcome.fullText.trim()
            if (finalAnswer.isBlank()) {
                throw IllegalStateException("Offline model returned an empty response. Try adjusting temperature or re-asking.")
            }

            if (verifiedLocalReply == null) {
                upsertTraceStep(
                    AgentTraceStep(
                        title = if (deepThinkActive) "Deep Think Inference" else "On-Device Inference",
                        detail = "Completed via ${outcome.engineUsedLabel}",
                        status = TraceStepStatus.DONE,
                        durationMs = genElapsed
                    )
                )
            }

            val traceMaps = liveSteps.take(20).map { it.toMap() }
            val sourceMaps = toolResult.sources.take(20).map { it.toMap() }

            val assistantMsgId = if (targetBranchMessage != null && targetBranchMessage.id.isNotBlank()) {
                val updatedBranches = targetBranchMessage.parsedBranches() + MessageBranch(
                    content = finalAnswer,
                    engineUsed = outcome.engineUsedLabel,
                    traceSteps = traceMaps,
                    sources = sourceMaps,
                    createdAtMs = System.currentTimeMillis()
                )
                firestoreRepository.updateMessageBranches(
                    conversationId = convId,
                    messageId = targetBranchMessage.id,
                    branches = updatedBranches,
                    activeBranchIndex = updatedBranches.lastIndex
                ).onFailure { err ->
                    _snackbarEvents.tryEmit("Branch ready but failed to save: ${err.localizedMessage}")
                }
                targetBranchMessage.id
            } else {
                firestoreRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = finalAnswer,
                    toolMode = toolResult.effectiveMode,
                    engineUsed = outcome.engineUsedLabel,
                    traceSteps = liveSteps.toList(),
                    sources = toolResult.sources
                ).onFailure { err ->
                    _snackbarEvents.tryEmit("Reply ready but failed to save: ${err.localizedMessage}")
                }.getOrNull()
            }

            if (outcome.wasTruncated) {
                _snackbarEvents.tryEmit("Reached KV limit — tap Continue to generate more")
            }

            val updatedTitle = if (isFirstTurn) generateSmartTitle(finalPrompt, finalAnswer) else null
            firestoreRepository.updateConversationMeta(
                conversationId = convId,
                title = updatedTitle,
                personaId = currentPersona.id,
                lastMessagePreview = finalAnswer.replace(Regex("[#*`\\n]+"), " ").trim().take(160)
            )

            if (_selectedConversationId.value == convId) {
                _followUpSuggestions.value = buildFollowUpSuggestions(
                    prompt = finalPrompt,
                    answer = finalAnswer,
                    toolMode = toolResult.effectiveMode
                )
            }

            if (fromVoiceMode && assistantMsgId != null) {
                _latestCompletedVoiceReply.value = assistantMsgId to finalAnswer
            }

            _streamingDraft.value = null
        } catch (e: CancellationException) {
            _streamingDraft.value = null
            throw e
        } catch (e: MissingOfflineModelException) {
            Log.w(TAG, "Offline model missing: ${e.message}")
            _streamingDraft.value = null
            _composerState.update {
                it.copy(
                    errorMessage = e.message ?: "Download or select an offline .task model to chat.",
                    lastFailedPrompt = finalPrompt,
                    missingModelRequired = true
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Offline agent execution failed", e)
            val partial = _streamingDraft.value?.partialText?.trim().orEmpty()
            val draftSteps = _streamingDraft.value?.traceSteps.orEmpty()
            val draftSources = _streamingDraft.value?.sources.orEmpty()
            _streamingDraft.value = null
            if (partial.length >= 24) {
                firestoreRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = "$partial\n\n_(Generation stopped — tap Continue to finish)_",
                    toolMode = requestedToolMode,
                    engineUsed = "${currentSettings.activeModelDisplayName} • Partial",
                    traceSteps = draftSteps,
                    sources = draftSources
                )
                _snackbarEvents.tryEmit("Stopped mid-reply — partial answer saved. Tap Continue.")
            } else {
                _composerState.update {
                    it.copy(
                        errorMessage = e.localizedMessage ?: "Offline model error while generating reply.",
                        lastFailedPrompt = finalPrompt,
                        missingModelRequired = false
                    )
                }
            }
        }
    }

    private fun generateSmartTitle(prompt: String, answer: String): String {
        val cleaned = prompt
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("^(please|can you|could you|hey oxy|hi oxy|tell me|explain how to|explain|write|make|build|create)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('?', '.', '!')
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        if (cleaned.length in 4..44) return cleaned
        val heading = Regex("(?m)^#{1,3}\\s+(.+)$").find(answer)?.groupValues?.getOrNull(1)
            ?.replace("*", "")?.trim()
        if (!heading.isNullOrBlank() && heading.length in 4..48) return heading
        return cleaned.split(" ").take(6).joinToString(" ").ifBlank { "OXY 4.1 Chat" }.take(52)
    }

    private fun buildFollowUpSuggestions(
        prompt: String,
        answer: String,
        toolMode: OxyToolMode
    ): List<String> {
        val lowerAnswer = answer.lowercase()
        val lowerPrompt = prompt.lowercase()
        val codeLang = Regex("```([a-zA-Z0-9_+#.-]+)").find(lowerAnswer)?.groupValues?.getOrNull(1).orEmpty()
        return when {
            codeLang == "html" || codeLang == "htm" -> listOf(
                "Add dark/light theme toggle",
                "Make layout mobile responsive",
                "Add local storage saving"
            )
            codeLang.isNotBlank() -> listOf(
                "Add unit tests & edge checks",
                "Explain how this code works",
                "Optimize speed and readability"
            )
            toolMode == OxyToolMode.DEEP_RESEARCH || toolMode == OxyToolMode.SEARCH -> listOf(
                "Summarize top takeaways",
                "Compare options in a table",
                "Explain in simple Hinglish"
            )
            lowerPrompt.length < 40 -> listOf(
                "Give concrete examples",
                "Turn into a short checklist",
                "Explain in Hinglish"
            )
            else -> listOf(
                "Summarize in 3 key points",
                "Show potential edge cases",
                "Suggest next steps"
            )
        }
    }

    // --- AGENT STUDIO: PERSONAS, TEMPLATES, MEMORIES ---

    fun selectActivePersona(personaId: String) {
        viewModelScope.launch {
            settingsRepository.updateActivePersonaId(personaId)
            val all = (personasState.value as? DataLoadState.Success)?.data ?: OxyBuiltInDefaults.builtInPersonas
            val picked = all.firstOrNull { it.id == personaId }
            if (picked != null) {
                _composerState.update { it.copy(selectedToolMode = OxyToolMode.safeValueOf(picked.defaultToolMode)) }
                _snackbarEvents.tryEmit("Switched to ${picked.name}")
            }
        }
    }

    fun savePersona(
        existingId: String?,
        name: String,
        tagline: String,
        systemPrompt: String,
        defaultToolMode: OxyToolMode,
        accentColorKey: AccentColorKey
    ) {
        viewModelScope.launch {
            firestoreRepository.savePersona(
                existingId = existingId,
                name = name,
                tagline = tagline,
                systemPrompt = systemPrompt,
                defaultToolMode = defaultToolMode,
                accentColorKey = accentColorKey
            ).onSuccess { savedId ->
                settingsRepository.updateActivePersonaId(savedId)
                _snackbarEvents.tryEmit("Persona \"$name\" saved & activated")
            }.onFailure { err ->
                _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to save persona")
            }
        }
    }

    fun deletePersona(personaId: String) {
        viewModelScope.launch {
            if (settings.value.activePersonaId == personaId) {
                settingsRepository.updateActivePersonaId("builtin_oxy_core")
            }
            firestoreRepository.deletePersona(personaId)
                .onSuccess { _snackbarEvents.tryEmit("Persona deleted") }
                .onFailure { err -> _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to delete persona") }
        }
    }

    fun saveTemplate(
        existingId: String?,
        title: String,
        category: String,
        promptText: String,
        recommendedTool: OxyToolMode
    ) {
        viewModelScope.launch {
            firestoreRepository.saveTemplate(
                existingId = existingId,
                title = title,
                category = category,
                promptText = promptText,
                recommendedTool = recommendedTool
            ).onSuccess {
                _snackbarEvents.tryEmit("Template \"$title\" saved")
            }.onFailure { err ->
                _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to save template")
            }
        }
    }

    fun deleteTemplate(templateId: String) {
        viewModelScope.launch {
            firestoreRepository.deleteTemplate(templateId)
                .onSuccess { _snackbarEvents.tryEmit("Template deleted") }
                .onFailure { err -> _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to delete template") }
        }
    }

    fun addMemory(fact: String, category: String = "Preference") {
        val clean = fact.trim().take(500)
        if (clean.isBlank()) return
        viewModelScope.launch {
            firestoreRepository.addMemory(clean, category)
                .onSuccess { _snackbarEvents.tryEmit("Saved to Memory") }
                .onFailure { err -> _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to save memory") }
        }
    }

    fun toggleMemory(memory: MemoryFact) {
        viewModelScope.launch {
            firestoreRepository.toggleMemory(memory.id, !memory.enabled)
                .onFailure { err -> _snackbarEvents.tryEmit(err.localizedMessage ?: "Update failed") }
        }
    }

    fun deleteMemory(memoryId: String) {
        viewModelScope.launch {
            firestoreRepository.deleteMemory(memoryId)
                .onSuccess { _snackbarEvents.tryEmit("Memory removed") }
                .onFailure { err -> _snackbarEvents.tryEmit(err.localizedMessage ?: "Delete failed") }
        }
    }

    // --- OFFLINE MODEL PICKER, TUNING, THEME & BACKUP ---

    fun updateThemeMode(mode: OxyThemeMode) {
        viewModelScope.launch {
            settingsRepository.updateThemeMode(mode)
        }
    }

    fun updateContextLength(contextLength: Int) {
        viewModelScope.launch {
            settingsRepository.updateContextLength(contextLength)
        }
    }

    fun updateTemperature(temperature: Float) {
        viewModelScope.launch {
            settingsRepository.updateTemperature(temperature)
        }
    }

    fun updateMaxTokens(maxTokens: Int) {
        viewModelScope.launch {
            settingsRepository.updateMaxTokens(maxTokens)
        }
    }

    fun updateTtsSpeechRate(rate: Float) {
        viewModelScope.launch {
            settingsRepository.updateTtsSpeechRate(rate)
        }
    }

    fun markInitialModelPickerCompleted() {
        viewModelScope.launch {
            settingsRepository.updateHasCompletedInitialModelPicker(true)
        }
    }

    fun downloadLocalModel(spec: DownloadableModelSpec) {
        val manager = localModelManager ?: return
        if (modelDownloadProgress.value?.isDownloading == true) {
            _snackbarEvents.tryEmit("Wait for current model download to finish or cancel it first.")
            return
        }
        activeDownloadJob?.cancel()
        activeDownloadJob = viewModelScope.launch {
            manager.downloadModel(spec).onSuccess { installed ->
                refreshStorageStats()
                aiEngine.releaseLoadedModelIfDifferent(installed.absolutePath)
                settingsRepository.updateOnDeviceModelPath(installed.absolutePath)
                settingsRepository.updateHasCompletedInitialModelPicker(true)
                _composerState.update { it.copy(errorMessage = null, missingModelRequired = false) }
                _snackbarEvents.tryEmit("${spec.shortBadge} downloaded & activated offline!")
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _snackbarEvents.tryEmit(err.localizedMessage ?: "Model download failed")
                }
            }
        }
    }

    fun downloadCustomModelUrl(url: String) {
        val manager = localModelManager ?: return
        if (modelDownloadProgress.value?.isDownloading == true) {
            _snackbarEvents.tryEmit("Wait for current model download to finish or cancel it first.")
            return
        }
        activeDownloadJob?.cancel()
        activeDownloadJob = viewModelScope.launch {
            manager.downloadCustomUrl(url).onSuccess { installed ->
                refreshStorageStats()
                aiEngine.releaseLoadedModelIfDifferent(installed.absolutePath)
                settingsRepository.updateOnDeviceModelPath(installed.absolutePath)
                settingsRepository.updateHasCompletedInitialModelPicker(true)
                _composerState.update { it.copy(errorMessage = null, missingModelRequired = false) }
                _snackbarEvents.tryEmit("Downloaded & activated ${installed.fileName}")
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _snackbarEvents.tryEmit(err.localizedMessage ?: "Download failed")
                }
            }
        }
    }

    fun cancelModelDownload() {
        activeDownloadJob?.cancel()
        localModelManager?.cancelDownload()
        _snackbarEvents.tryEmit("Download cancelled")
    }

    fun activateInstalledModel(model: InstalledLocalModel) {
        viewModelScope.launch {
            aiEngine.releaseLoadedModelIfDifferent(model.absolutePath)
            settingsRepository.updateOnDeviceModelPath(model.absolutePath)
            settingsRepository.updateHasCompletedInitialModelPicker(true)
            _composerState.update { it.copy(errorMessage = null, missingModelRequired = false) }
            _snackbarEvents.tryEmit("Swapped smoothly to ${model.fileName} offline")
        }
    }

    fun deleteInstalledModel(model: InstalledLocalModel) {
        val manager = localModelManager ?: return
        viewModelScope.launch {
            manager.deleteModel(model.fileName)
            if (settings.value.onDeviceModelPath == model.absolutePath) {
                val remaining = manager.installedModels.value.firstOrNull()?.absolutePath.orEmpty()
                settingsRepository.updateOnDeviceModelPath(remaining)
            }
            refreshStorageStats()
            _snackbarEvents.tryEmit("Deleted ${model.fileName}")
        }
    }

    fun clearImageCache() {
        val count = mediaCache?.clearCache() ?: 0
        refreshStorageStats()
        _snackbarEvents.tryEmit("Cleared $count cached image thumbnails")
    }

    fun clearAllLocalModels() {
        viewModelScope.launch {
            val count = localModelManager?.clearAllModels() ?: 0
            settingsRepository.updateOnDeviceModelPath("")
            refreshStorageStats()
            _snackbarEvents.tryEmit("Removed $count downloaded model files")
        }
    }

    fun clearAllConversations() {
        viewModelScope.launch {
            stopStreaming()
            _selectedConversationId.value = null
            _followUpSuggestions.value = emptyList()
            firestoreRepository.clearAllConversations()
                .onSuccess { _snackbarEvents.tryEmit("All conversations cleared") }
                .onFailure { err -> _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to clear chats") }
        }
    }

    suspend fun exportWorkspaceBackupJson(): Result<String> = firestoreRepository.exportWorkspaceJson()

    fun importWorkspaceBackupJson(rawJson: String) {
        viewModelScope.launch {
            firestoreRepository.importWorkspaceJson(rawJson)
                .onSuccess { count ->
                    _snackbarEvents.tryEmit("Imported $count item(s) from backup")
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(err.localizedMessage ?: "Invalid backup JSON file")
                }
        }
    }
}
