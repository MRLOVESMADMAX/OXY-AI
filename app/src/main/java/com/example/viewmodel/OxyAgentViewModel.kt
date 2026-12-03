package com.example.viewmodel

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.agent.OxyAgentTools
import com.example.agent.OxyAiEngine
import com.example.agent.ServerPingResult
import com.example.data.OxyDataRepository
import com.example.data.OxySettingsRepository
import com.example.data.model.AccentColorKey
import com.example.data.model.AgentPersona
import com.example.data.model.AgentTraceStep
import com.example.data.model.AttachedDocument
import com.example.data.model.ChatMessage
import com.example.data.model.CitedSource
import com.example.data.model.Conversation
import com.example.data.model.LocalServerType
import com.example.data.model.MemoryFact
import com.example.data.model.OxyBuiltInDefaults
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxySettings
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

@OptIn(ExperimentalCoroutinesApi::class)
class OxyAgentViewModel(
    private val firestoreRepository: OxyDataRepository,
    private val settingsRepository: OxySettingsRepository,
    private val agentTools: OxyAgentTools = OxyAgentTools(),
    private val aiEngine: OxyAiEngine = OxyAiEngine()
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

    private val _testingConnection = MutableStateFlow(false)
    val testingConnection: StateFlow<Boolean> = _testingConnection.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private var activeGenerationJob: Job? = null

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

    // --- CONVERSATION MANAGEMENT ---

    fun startNewChat() {
        stopStreaming()
        _selectedConversationId.value = null
        _composerState.update { it.copy(errorMessage = null, lastFailedPrompt = null) }
    }

    fun selectConversation(conversationId: String) {
        if (_selectedConversationId.value != conversationId) {
            stopStreaming()
            _selectedConversationId.value = conversationId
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

    // --- AGENT EXECUTION ENGINE ---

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

    fun stopStreaming() {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _streamingDraft.value = null
    }

    fun sendMessage() {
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
        val activeMemories = (memoriesState.value as? DataLoadState.Success)?.data
            ?.filter { it.enabled }.orEmpty()
        val priorMessages = (messagesState.value as? DataLoadState.Success)?.data.orEmpty()

        val attachedImage = snap.attachedImageBitmap
        val attachedDoc = snap.attachedDocument
        val requestedToolMode = snap.selectedToolMode

        val attachmentSummary = buildList {
            if (attachedImage != null) add("Image attached")
            if (attachedDoc != null) add("File: ${attachedDoc.fileName}")
        }.joinToString(" • ").takeIf { it.isNotBlank() }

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
                if (convId.isNullOrBlank()) {
                    val autoTitle = finalPrompt
                        .replace(Regex("https?://\\S+"), "")
                        .trim()
                        .ifBlank { finalPrompt }
                        .take(56)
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

                firestoreRepository.addMessage(
                    conversationId = convId,
                    role = "user",
                    content = finalPrompt,
                    toolMode = requestedToolMode,
                    engineUsed = currentSettings.engineMode.shortLabel,
                    attachmentSummary = attachmentSummary
                ).onFailure { err ->
                    _snackbarEvents.tryEmit("Sync warning: ${err.localizedMessage ?: "Could not save message"}")
                }

                val liveSteps = mutableListOf(
                    AgentTraceStep(
                        title = "Agent Setup",
                        detail = "${currentPersona.name} • ${activeMemories.size} active memories",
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
                val engineTitle = if (currentSettings.engineMode == OxyEngineMode.LOCAL_SERVER) {
                    "Local Model (${currentSettings.localModelName.ifBlank { "oxy-4.1" }})"
                } else {
                    currentSettings.engineMode.shortLabel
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

                firestoreRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = finalAnswer,
                    toolMode = toolResult.effectiveMode,
                    engineUsed = outcome.engineUsedLabel,
                    traceSteps = liveSteps.toList(),
                    sources = toolResult.sources
                ).onFailure { err ->
                    _snackbarEvents.tryEmit("Reply generated but failed to sync: ${err.localizedMessage}")
                }

                firestoreRepository.updateConversationMeta(
                    conversationId = convId,
                    personaId = currentPersona.id,
                    lastMessagePreview = finalAnswer.replace(Regex("[#*`\\n]+"), " ").trim().take(160)
                )

                _streamingDraft.value = null
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI generation timed out", e)
                _streamingDraft.value = null
                _composerState.update {
                    it.copy(
                        errorMessage = "Request timed out. Tap Retry to try again.",
                        lastFailedPrompt = finalPrompt
                    )
                }
            } catch (e: CancellationException) {
                _streamingDraft.value = null
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Agent execution failed", e)
                _streamingDraft.value = null
                _composerState.update {
                    it.copy(
                        errorMessage = e.localizedMessage ?: "OXY 4.1 encountered an error while generating a reply.",
                        lastFailedPrompt = finalPrompt
                    )
                }
            }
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

    // --- ENGINE & SERVER SETTINGS ---

    fun updateEngineMode(mode: OxyEngineMode) {
        viewModelScope.launch {
            settingsRepository.updateEngineMode(mode)
            _snackbarEvents.tryEmit("Switched to ${mode.shortLabel}")
        }
    }

    fun updateLocalServerConfig(url: String, serverType: LocalServerType, modelName: String) {
        viewModelScope.launch {
            settingsRepository.updateLocalServerConfig(url, serverType, modelName)
            _snackbarEvents.tryEmit("Local open-source model config saved")
        }
    }

    fun updateAutoFallbackToCloud(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateAutoFallbackToCloud(enabled)
            _snackbarEvents.tryEmit(
                if (enabled) "Auto-fallback backup enabled" else "Strict Local-Only mode enabled"
            )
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

    fun updateTtsSpeechRate(rate: Float) {
        viewModelScope.launch {
            settingsRepository.updateTtsSpeechRate(rate)
        }
    }
}
