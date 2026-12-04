package com.example.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.agent.OxyAgentTools
import com.example.agent.OxyAiEngine
import com.example.agent.OxyLocalModelManager
import com.example.agent.OxyMediaCache
import com.example.agent.ServerPingResult
import com.example.core.OxyNetworkMonitor
import com.example.data.OxyDataRepository
import com.example.data.OxySettingsRepository
import com.example.data.model.AccentColorKey
import com.example.data.model.AgentPersona
import com.example.data.model.AgentTraceStep
import com.example.data.model.AttachedDocument
import com.example.data.model.ChatMessage
import com.example.data.model.CitedSource
import com.example.data.model.Conversation
import com.example.data.model.DiscoveredLocalServer
import com.example.data.model.DownloadableModelSpec
import com.example.data.model.InstalledLocalModel
import com.example.data.model.LocalModelFormat
import com.example.data.model.LocalServerType
import com.example.data.model.MemoryFact
import com.example.data.model.ModelDownloadProgress
import com.example.data.model.OxyBuiltInDefaults
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxySettings
import com.example.data.model.OxyThemeMode
import com.example.data.model.OxyToolMode
import com.example.data.model.PromptTemplate
import com.example.data.model.TraceStepStatus
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    val active: Boolean = true
)

data class ComposerState(
    val text: String = "",
    val selectedToolMode: OxyToolMode = OxyToolMode.AUTO,
    val attachedImageUri: Uri? = null,
    val attachedImageBitmap: Bitmap? = null,
    val attachedDocument: AttachedDocument? = null,
    val errorMessage: String? = null,
    val lastFailedPrompt: String? = null
)

data class StorageStats(
    val imageCacheBytes: Long = 0L,
    val localModelsBytes: Long = 0L,
    val installedModelCount: Int = 0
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
    val streamingDraft: StateFlow<StreamingDraft?> = _streamingDraft.asStateFlow()

    private val _serverPingState = MutableStateFlow<ServerPingResult?>(null)
    val serverPingState: StateFlow<ServerPingResult?> = _serverPingState.asStateFlow()

    private val _discoveredLocalModels = MutableStateFlow<List<String>>(emptyList())
    val discoveredLocalModels: StateFlow<List<String>> = _discoveredLocalModels.asStateFlow()

    private val _lanDiscoveredServers = MutableStateFlow<List<DiscoveredLocalServer>>(emptyList())
    val lanDiscoveredServers: StateFlow<List<DiscoveredLocalServer>> = _lanDiscoveredServers.asStateFlow()

    private val _scanningLan = MutableStateFlow(false)
    val scanningLan: StateFlow<Boolean> = _scanningLan.asStateFlow()

    private val _testingConnection = MutableStateFlow(false)
    val testingConnection: StateFlow<Boolean> = _testingConnection.asStateFlow()

    private val _followUpSuggestions = MutableStateFlow<List<String>>(emptyList())
    val followUpSuggestions: StateFlow<List<String>> = _followUpSuggestions.asStateFlow()

    private val _latestCompletedVoiceReply = MutableStateFlow<Pair<String, String>?>(null)
    val latestCompletedVoiceReply: StateFlow<Pair<String, String>?> = _latestCompletedVoiceReply.asStateFlow()

    private val _storageStats = MutableStateFlow(StorageStats())
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private var activeGenerationJob: Job? = null
    private var activeDownloadJob: Job? = null

    val isOnline: StateFlow<Boolean> = networkMonitor?.isOnline
        ?: MutableStateFlow(true).asStateFlow()

    val installedLocalModels: StateFlow<List<InstalledLocalModel>> =
        localModelManager?.installedModels ?: MutableStateFlow<List<InstalledLocalModel>>(emptyList()).asStateFlow()

    val modelDownloadProgress: StateFlow<ModelDownloadProgress?> =
        localModelManager?.downloadProgress ?: MutableStateFlow<ModelDownloadProgress?>(null).asStateFlow()

    val settings: StateFlow<OxySettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), OxySettings())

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
        _storageStats.value = StorageStats(
            imageCacheBytes = mediaCache?.totalCacheBytes() ?: 0L,
            localModelsBytes = localModelManager?.totalStorageBytes() ?: 0L,
            installedModelCount = localModelManager?.installedModels?.value?.size ?: 0
        )
    }

    // --- COMPOSER ACTIONS ---

    fun updateComposerText(value: String) {
        _composerState.update { it.copy(text = value, errorMessage = null) }
    }

    fun appendVoiceInput(spokenText: String) {
        if (spokenText.isBlank()) return
        _composerState.update { current ->
            val joined = if (current.text.isBlank()) spokenText.trim() else "${current.text.trim()} ${spokenText.trim()}"
            current.copy(text = joined, errorMessage = null)
        }
    }

    fun selectToolMode(mode: OxyToolMode) {
        _composerState.update { it.copy(selectedToolMode = mode) }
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
                errorMessage = null
            )
        }
    }

    fun dismissComposerError() {
        _composerState.update { it.copy(errorMessage = null) }
    }

    fun consumeLatestVoiceReply() {
        _latestCompletedVoiceReply.value = null
    }

    // --- CONVERSATION MANAGEMENT ---

    fun startNewChat() {
        stopStreaming()
        _selectedConversationId.value = null
        _followUpSuggestions.value = emptyList()
        _composerState.update { it.copy(errorMessage = null, lastFailedPrompt = null) }
    }

    fun selectConversation(conversationId: String) {
        if (_selectedConversationId.value != conversationId) {
            stopStreaming()
            _selectedConversationId.value = conversationId
            _followUpSuggestions.value = emptyList()
            _composerState.update { it.copy(errorMessage = null) }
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
            appendLine("_Exported from OXY 4.1 Open-Source AI by MR_GAMING1141_")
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

    // --- AGENT EXECUTION ENGINE + EDIT / REGENERATE ---

    fun sendQuickPrompt(promptText: String, toolMode: OxyToolMode = OxyToolMode.AUTO) {
        _composerState.update { it.copy(text = promptText, selectedToolMode = toolMode, errorMessage = null) }
        sendMessage()
    }

    fun retryLastFailedPrompt() {
        val last = _composerState.value.lastFailedPrompt ?: return
        _composerState.update { it.copy(text = last, errorMessage = null) }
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
                errorMessage = null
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
        val idsToDelete = currentMessages.subList(idx, currentMessages.size).map { it.id }.filter { it.isNotBlank() }

        viewModelScope.launch {
            firestoreRepository.deleteMessages(convId, idsToDelete)
            executeTurnOnExistingUserMessage(
                convId = convId,
                finalPrompt = precedingUser.content,
                requestedToolMode = OxyToolMode.safeValueOf(precedingUser.toolMode),
                priorMessages = priorHistory,
                attachedImage = null,
                attachedDoc = null
            )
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
                        detail = "Resuming from ${cleanedExisting.length} chars (${currentSettings.contextLength / 1024}K ctx)",
                        status = TraceStepStatus.RUNNING
                    )
                )
                _streamingDraft.value = StreamingDraft(
                    conversationId = convId,
                    toolMode = OxyToolMode.safeValueOf(assistantMessage.toolMode),
                    engineLabel = currentSettings.engineMode.shortLabel,
                    traceSteps = liveSteps.toList(),
                    partialText = cleanedExisting,
                    active = true
                )

                val continuePrompt =
                    "Continue immediately from the exact character or line where your previous message stopped. " +
                        "Do NOT repeat any already written text or headings.\n\n" +
                        "TAIL OF PREVIOUS MESSAGE:\n${cleanedExisting.takeLast(1800)}"

                val outcome = aiEngine.generateReplyStream(
                    userPrompt = continuePrompt,
                    toolMode = OxyToolMode.AUTO,
                    toolContext = "",
                    persona = currentPersona,
                    activeMemories = activeMemories,
                    recentHistory = continuationHistory,
                    attachedImage = null,
                    settings = currentSettings,
                    onEngineNotice = { notice ->
                        liveSteps.add(AgentTraceStep(title = "Engine Route", detail = notice, status = TraceStepStatus.DONE))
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
                        _snackbarEvents.tryEmit("Still hit output limit — tap Continue again for more")
                    }
                }
                _streamingDraft.value = null
            } catch (e: CancellationException) {
                _streamingDraft.value = null
                throw e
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

    fun sendMessage(fromVoiceMode: Boolean = false) {
        val snap = _composerState.value
        val rawPrompt = snap.text.trim()
        if (rawPrompt.isBlank() && snap.attachedImageBitmap == null && snap.attachedDocument == null) return
        if (_streamingDraft.value?.active == true) return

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
                lastFailedPrompt = null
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
                    engineUsed = currentSettings.engineMode.shortLabel,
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
                    fromVoiceMode = fromVoiceMode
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
        attachedDoc: AttachedDocument?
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
                fromVoiceMode = false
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
        fromVoiceMode: Boolean
    ) {
        val currentSettings = settings.value
        val currentPersona = activePersona.value
        val activeMemories = (memoriesState.value as? DataLoadState.Success)?.data
            ?.filter { it.enabled }.orEmpty()

        try {
            val liveSteps = mutableListOf(
                AgentTraceStep(
                    title = "Agent Setup",
                    detail = "${currentPersona.name} • ${currentSettings.contextLength / 1024}K ctx • ${activeMemories.size} memories",
                    status = TraceStepStatus.DONE,
                    durationMs = 4L
                )
            )
            _streamingDraft.value = StreamingDraft(
                conversationId = convId,
                toolMode = requestedToolMode,
                engineLabel = currentSettings.engineMode.shortLabel,
                traceSteps = liveSteps.toList(),
                partialText = "",
                active = true
            )

            fun upsertTraceStep(step: AgentTraceStep) {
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
                onTraceUpdate = { step -> upsertTraceStep(step) }
            )

            _streamingDraft.update {
                it?.copy(
                    toolMode = toolResult.effectiveMode,
                    sources = toolResult.sources
                )
            }

            val genStart = System.currentTimeMillis()
            val engineTitle = when (currentSettings.engineMode) {
                OxyEngineMode.ON_DEVICE -> "On-Device Model"
                OxyEngineMode.LOCAL_SERVER -> "Local Model (${currentSettings.localModelName.ifBlank { "oxy-4.1" }})"
                else -> currentSettings.engineMode.shortLabel
            }
            upsertTraceStep(
                AgentTraceStep(
                    title = "Thinking",
                    detail = "Streaming from $engineTitle…",
                    status = TraceStepStatus.RUNNING
                )
            )

            val outcome = aiEngine.generateReplyStream(
                userPrompt = finalPrompt,
                toolMode = toolResult.effectiveMode,
                toolContext = toolResult.toolContext,
                persona = currentPersona,
                activeMemories = activeMemories,
                recentHistory = priorMessages,
                attachedImage = attachedImage,
                settings = currentSettings,
                onEngineNotice = { notice ->
                    upsertTraceStep(
                        AgentTraceStep(
                            title = "Engine Route",
                            detail = notice,
                            status = TraceStepStatus.DONE
                        )
                    )
                },
                onStatsUpdate = { tps, elapsed ->
                    _streamingDraft.update { it?.copy(tokensPerSec = tps, elapsedMs = elapsed) }
                },
                onTokenDelta = { accumulated ->
                    _streamingDraft.update { it?.copy(partialText = accumulated) }
                }
            )

            val genElapsed = System.currentTimeMillis() - genStart
            val finalAnswer = outcome.fullText.trim()
            if (finalAnswer.isBlank()) {
                throw IllegalStateException("AI engine returned an empty response. Please try again.")
            }

            upsertTraceStep(
                AgentTraceStep(
                    title = "Thinking",
                    detail = "Completed via ${outcome.engineUsedLabel}",
                    status = TraceStepStatus.DONE,
                    durationMs = genElapsed
                )
            )

            val assistantMsgId = firestoreRepository.addMessage(
                conversationId = convId,
                role = "assistant",
                content = finalAnswer,
                toolMode = toolResult.effectiveMode,
                engineUsed = outcome.engineUsedLabel,
                traceSteps = liveSteps.toList(),
                sources = toolResult.sources
            ).onFailure { err ->
                _snackbarEvents.tryEmit("Reply generated but failed to sync: ${err.localizedMessage}")
            }.getOrNull()

            if (outcome.wasTruncated) {
                _snackbarEvents.tryEmit("Long reply paused at context limit — tap Continue to finish")
            }

            val updatedTitle = if (isFirstTurn) generateSmartTitle(finalPrompt, finalAnswer) else null
            firestoreRepository.updateConversationMeta(
                conversationId = convId,
                title = updatedTitle,
                personaId = currentPersona.id,
                lastMessagePreview = finalAnswer.replace(Regex("[#*`\\n]+"), " ").trim().take(160)
            )

            _followUpSuggestions.value = buildFollowUpSuggestions(
                prompt = finalPrompt,
                answer = finalAnswer,
                toolMode = toolResult.effectiveMode
            )

            if (fromVoiceMode && assistantMsgId != null) {
                _latestCompletedVoiceReply.value = assistantMsgId to finalAnswer
            }

            _streamingDraft.value = null
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI generation timed out", e)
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
                    engineUsed = "${currentSettings.engineMode.shortLabel} • Partial",
                    traceSteps = draftSteps,
                    sources = draftSources
                )
                _snackbarEvents.tryEmit("Connection timed out mid-reply — partial answer saved. Tap Continue.")
            } else {
                _composerState.update {
                    it.copy(
                        errorMessage = "Request timed out. Tap Retry or try On-Device / Mini mode.",
                        lastFailedPrompt = finalPrompt
                    )
                }
            }
        } catch (e: CancellationException) {
            _streamingDraft.value = null
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Agent execution failed", e)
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
                    engineUsed = "${currentSettings.engineMode.shortLabel} • Partial",
                    traceSteps = draftSteps,
                    sources = draftSources
                )
                _snackbarEvents.tryEmit("Interrupted mid-reply — partial answer saved. Tap Continue.")
            } else {
                _composerState.update {
                    it.copy(
                        errorMessage = e.localizedMessage ?: "OXY 4.1 encountered an error while generating a reply.",
                        lastFailedPrompt = finalPrompt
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
                "Add dark/light theme toggle & polish",
                "Make layout responsive for phones",
                "Add local storage persistence"
            )
            codeLang.isNotBlank() -> listOf(
                "Add unit tests & edge-case checks",
                "Audit for bugs, race conditions & speed",
                "Explain the ${codeLang.uppercase()} architecture"
            )
            toolMode == OxyToolMode.GITHUB -> listOf(
                "Audit architecture & key dependencies",
                "Generate quick-start setup commands",
                "Summarize pros, risks & open issues"
            )
            toolMode == OxyToolMode.DEEP_RESEARCH || toolMode == OxyToolMode.SEARCH -> listOf(
                "Compare top options in a Markdown table",
                "Fact-check risks & limitations",
                "Summarize takeaways in Hinglish"
            )
            "|" in answer && "---" in answer -> listOf(
                "Pick the best option for my use case",
                "Turn this into a step-by-step action plan",
                "Show cost & complexity breakdown"
            )
            lowerPrompt.length < 40 -> listOf(
                "Go deeper with concrete examples",
                "Turn into an actionable checklist",
                "Explain in crisp Hinglish"
            )
            else -> listOf(
                "Summarize in 3 sharp bullet points",
                "Challenge assumptions & edge cases",
                "Give next concrete steps"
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

    // --- ENGINE, 16K CONTEXT, TUNING, LAN SCAN, ON-DEVICE MODELS, THEME & BACKUP ---

    fun updateEngineMode(mode: OxyEngineMode) {
        viewModelScope.launch {
            settingsRepository.updateEngineMode(mode)
            _snackbarEvents.tryEmit("Switched to ${mode.shortLabel}")
        }
    }

    fun updateLocalServerConfig(url: String, serverType: LocalServerType, modelName: String) {
        viewModelScope.launch {
            settingsRepository.updateLocalServerConfig(url, serverType, modelName)
            _snackbarEvents.tryEmit("Local model config saved")
        }
    }

    fun updateAutoFallbackToCloud(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateAutoFallbackToCloud(enabled)
            _snackbarEvents.tryEmit(
                if (enabled) "Auto-fallback backup enabled" else "Strict 100% Local-Only mode enabled"
            )
        }
    }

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

    fun testLocalServerConnection(url: String, serverType: LocalServerType) {
        viewModelScope.launch {
            _testingConnection.value = true
            val result = aiEngine.testLocalServerConnection(url, serverType)
            _serverPingState.value = result
            if (result.discoveredModels.isNotEmpty()) {
                _discoveredLocalModels.value = result.discoveredModels
            }
            _testingConnection.value = false
        }
    }

    fun scanLanForServers() {
        if (_scanningLan.value) return
        viewModelScope.launch {
            _scanningLan.value = true
            val servers = aiEngine.scanLocalAiServers()
            _lanDiscoveredServers.value = servers
            _scanningLan.value = false
            if (servers.isEmpty()) {
                _snackbarEvents.tryEmit("No Ollama or llama.cpp server found on localhost or LAN")
            } else {
                _snackbarEvents.tryEmit("Found ${servers.size} local AI server(s)")
            }
        }
    }

    fun connectDiscoveredServer(server: DiscoveredLocalServer) {
        viewModelScope.launch {
            val pickedModel = server.models.firstOrNull { it.contains("oxy", ignoreCase = true) }
                ?: server.models.firstOrNull()
                ?: settings.value.localModelName
            settingsRepository.updateLocalServerConfig(server.url, server.serverType, pickedModel)
            settingsRepository.updateEngineMode(OxyEngineMode.LOCAL_SERVER)
            if (server.models.isNotEmpty()) {
                _discoveredLocalModels.value = server.models
            }
            _snackbarEvents.tryEmit("Connected to ${server.label}")
        }
    }

    fun downloadLocalModel(spec: DownloadableModelSpec) {
        val manager = localModelManager ?: return
        activeDownloadJob?.cancel()
        activeDownloadJob = viewModelScope.launch {
            manager.downloadModel(spec).onSuccess { installed ->
                refreshStorageStats()
                if (installed.format == LocalModelFormat.MEDIAPIPE_TASK) {
                    settingsRepository.updateOnDeviceModelPath(installed.absolutePath)
                    settingsRepository.updateEngineMode(OxyEngineMode.ON_DEVICE)
                    _snackbarEvents.tryEmit("${spec.title} ready & activated offline!")
                } else {
                    _snackbarEvents.tryEmit("${installed.fileName} downloaded for Termux llama-server (16K ctx)")
                }
            }.onFailure { err ->
                if (err !is CancellationException) {
                    _snackbarEvents.tryEmit(err.localizedMessage ?: "Model download failed")
                }
            }
        }
    }

    fun downloadCustomModelUrl(url: String) {
        val manager = localModelManager ?: return
        activeDownloadJob?.cancel()
        activeDownloadJob = viewModelScope.launch {
            manager.downloadCustomUrl(url).onSuccess { installed ->
                refreshStorageStats()
                if (installed.format == LocalModelFormat.MEDIAPIPE_TASK) {
                    settingsRepository.updateOnDeviceModelPath(installed.absolutePath)
                    settingsRepository.updateEngineMode(OxyEngineMode.ON_DEVICE)
                }
                _snackbarEvents.tryEmit("Downloaded ${installed.fileName}")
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
            if (model.format == LocalModelFormat.MEDIAPIPE_TASK) {
                settingsRepository.updateOnDeviceModelPath(model.absolutePath)
                settingsRepository.updateEngineMode(OxyEngineMode.ON_DEVICE)
                _snackbarEvents.tryEmit("Activated ${model.fileName} offline")
            } else {
                settingsRepository.updateLocalServerConfig(
                    url = "http://127.0.0.1:8080/v1/chat/completions",
                    serverType = LocalServerType.OPENAI_COMPAT,
                    modelName = model.fileName
                )
                settingsRepository.updateEngineMode(OxyEngineMode.LOCAL_SERVER)
                _snackbarEvents.tryEmit("Configured Termux llama-server endpoint for ${model.fileName}")
            }
        }
    }

    fun deleteInstalledModel(model: InstalledLocalModel) {
        val manager = localModelManager ?: return
        viewModelScope.launch {
            manager.deleteModel(model.fileName)
            if (settings.value.onDeviceModelPath == model.absolutePath) {
                val remainingTask = manager.installedModels.value
                    .firstOrNull { it.format == LocalModelFormat.MEDIAPIPE_TASK }
                    ?.absolutePath.orEmpty()
                settingsRepository.updateOnDeviceModelPath(remainingTask)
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
