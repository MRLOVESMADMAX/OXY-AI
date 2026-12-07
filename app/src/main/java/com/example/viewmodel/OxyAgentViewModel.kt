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
import com.example.agent.OxyMasterPromptArchitect
import com.example.agent.OxyMediaCache
import com.example.agent.OxyOnDeviceRunner
import com.example.agent.OxyProjectFolder
import com.example.agent.OxyProjectWorkspaceManager
import com.example.agent.OxyPromptUnderstanding
import com.example.agent.OxyWebDevIdeaRecipe
import com.example.agent.GeminiSideBrainState
import com.example.agent.OxyGeminiSideBrain
import com.example.agent.PatchApplyResult
import com.example.agent.ProjectSaveSummary
import com.example.agent.ResearchBrowserPane
import com.example.agent.ResearchBrowserState
import com.example.agent.ResearchPageEntry
import com.example.agent.ResearchPageStatus
import com.example.agent.SideBrainResult
import com.example.agent.SingleTurnResponseGuard
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.example.core.OxyApiServerRuntime
import com.example.core.OxyApiServerState
import com.example.core.OxyBackgroundTaskRuntime
import com.example.core.OxyLocationService
import com.example.core.OxyNetworkMonitor
import com.example.core.OxyOwnerAccessPolicy
import com.example.core.OxyOwnerTerminalEngine
import com.example.core.OxyRemoteApiClient
import com.example.core.OxyRemoteModelInfo
import com.example.core.OxyServerAccessRepository
import com.example.core.OxyServerPingResult
import com.example.core.OxyTerminalHostBridge
import com.example.core.OxyTerminalInstallStatus
import com.example.core.OxyTerminalLine
import com.example.core.ServerAccessGrant
import com.example.core.TerminalLineKind
import com.example.core.TermuxLaunchOutcome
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
import com.example.data.model.OxyResponseStyle
import com.example.data.model.OxySettings
import com.example.data.model.OxyThemeMode
import com.example.data.model.OxyTokenUsageStats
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
    val browsedPages: List<ResearchPageEntry> = emptyList(),
    val thinkingText: String = "",
    val thinkingElapsedMs: Long = 0L
)

data class ComposerState(
    val text: String = "",
    val selectedToolMode: OxyToolMode = OxyToolMode.AUTO,
    val deepThinkEnabled: Boolean = false,
    val responseStyle: OxyResponseStyle = OxyResponseStyle.NORMAL,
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

enum class ActiveTaskConflictTrigger {
    NEW_CHAT,
    SEND_IN_NEW_CHAT
}

data class ActiveTaskPopupState(
    val runningConversationId: String,
    val runningConversationTitle: String,
    val engineLabel: String,
    val trigger: ActiveTaskConflictTrigger,
    val pendingPromptToSend: String? = null
)

data class RemotePairUiState(
    val isPairing: Boolean = false,
    val statusMessage: String? = null,
    val isError: Boolean = false
)

data class AutoEndpointSetupState(
    val isRunning: Boolean = false,
    val stepLabel: String = "",
    val localHealthy: Boolean = false,
    val localLatencyMs: Long = 0L,
    val publicHealthy: Boolean = false,
    val publicLatencyMs: Long = 0L,
    val isVerifyingPublic: Boolean = false,
    val statusMessage: String? = null,
    val isError: Boolean = false,
    val termuxCommand: String = ""
)

@OptIn(ExperimentalCoroutinesApi::class)
class OxyAgentViewModel(
    private val firestoreRepository: OxyDataRepository,
    private val settingsRepository: OxySettingsRepository,
    private val agentTools: OxyAgentTools = OxyAgentTools(),
    private val aiEngine: OxyAiEngine = OxyAiEngine(),
    private val localModelManager: OxyLocalModelManager? = null,
    private val mediaCache: OxyMediaCache? = null,
    private val networkMonitor: OxyNetworkMonitor? = null,
    private val projectWorkspaceManager: OxyProjectWorkspaceManager? = null,
    private val appContext: Context? = null,
    private val userEmail: String? = null,
    private val isLocalAccount: Boolean = false,
    private val serverAccessRepository: OxyServerAccessRepository? = null,
    private val currentUserId: String = ""
) : ViewModel() {

    private val tokenOwnerUid: String
        get() = if (isLocalAccount) "" else currentUserId.trim()

    val isSuperOwner: Boolean = OxyOwnerAccessPolicy.isSuperOwner(userEmail, isLocalAccount)

    // Server creation is open to all users; Owner Terminal stays restricted to ffonlypro@gmail.com
    val canCreateServer: StateFlow<Boolean> = MutableStateFlow(true)

    val serverAccessGrants: StateFlow<List<ServerAccessGrant>> =
        if (isSuperOwner && serverAccessRepository != null) {
            serverAccessRepository.observeAllGrants()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())
        } else {
            MutableStateFlow(emptyList())
        }

    private val _autoSetupState = MutableStateFlow(AutoEndpointSetupState())
    val autoSetupState: StateFlow<AutoEndpointSetupState> = _autoSetupState.asStateFlow()

    private val _terminalInstallStatus = MutableStateFlow(
        if (isSuperOwner && appContext != null) OxyOwnerTerminalEngine.inspectInstallStatus(appContext)
        else OxyTerminalInstallStatus(isInstalled = false)
    )
    val terminalInstallStatus: StateFlow<OxyTerminalInstallStatus> = _terminalInstallStatus.asStateFlow()

    private val _terminalLines = MutableStateFlow<List<OxyTerminalLine>>(
        if (isSuperOwner) {
            listOf(
                OxyTerminalLine(
                    kind = TerminalLineKind.INFO,
                    text = "OXY Owner Terminal ready (${OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL}). Type `help` or enable AI Auto to issue plain-English tasks."
                )
            )
        } else {
            emptyList()
        }
    )
    val terminalLines: StateFlow<List<OxyTerminalLine>> = _terminalLines.asStateFlow()

    private val _isTerminalRunning = MutableStateFlow(false)
    val isTerminalRunning: StateFlow<Boolean> = _isTerminalRunning.asStateFlow()

    val hasTermuxInstalled: Boolean
        get() = isSuperOwner && appContext != null && OxyOwnerTerminalEngine.isTermuxInstalled(appContext)

    private val taskScope get() = if (appContext != null) OxyBackgroundTaskRuntime.scope else viewModelScope
    private val geminiSideBrain by lazy { OxyGeminiSideBrain() }

    private val _selectedConversationId = MutableStateFlow<String?>(null)
    val selectedConversationId: StateFlow<String?> = _selectedConversationId.asStateFlow()

    private val _composerState = MutableStateFlow(ComposerState())
    val composerState: StateFlow<ComposerState> = _composerState.asStateFlow()

    private val _streamingDraft: MutableStateFlow<StreamingDraft?> =
        if (appContext != null) OxyBackgroundTaskRuntime.streamingDraft else MutableStateFlow(null)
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

    private val _activeTaskPopup = MutableStateFlow<ActiveTaskPopupState?>(null)
    val activeTaskPopup: StateFlow<ActiveTaskPopupState?> = _activeTaskPopup.asStateFlow()

    private val _userLocationFix = MutableStateFlow<UserLocationFix?>(null)
    val userLocationFix: StateFlow<UserLocationFix?> = _userLocationFix.asStateFlow()

    private val _projects = MutableStateFlow<List<OxyProjectFolder>>(emptyList())
    val projects: StateFlow<List<OxyProjectFolder>> = _projects.asStateFlow()

    private val _activeProject = MutableStateFlow<OxyProjectFolder?>(null)
    val activeProject: StateFlow<OxyProjectFolder?> = _activeProject.asStateFlow()

    private val _focusedProjectFilePath = MutableStateFlow<String?>(null)
    val focusedProjectFilePath: StateFlow<String?> = _focusedProjectFilePath.asStateFlow()

    private val _isProjectWorkspaceOpen = MutableStateFlow(false)
    val isProjectWorkspaceOpen: StateFlow<Boolean> = _isProjectWorkspaceOpen.asStateFlow()

    private val _lastProjectSaveUndo = MutableStateFlow<ProjectSaveSummary?>(null)
    val lastProjectSaveUndo: StateFlow<ProjectSaveSummary?> = _lastProjectSaveUndo.asStateFlow()

    private val _projectPreviewHtml = MutableStateFlow<String?>(null)
    val projectPreviewHtml: StateFlow<String?> = _projectPreviewHtml.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private var localGenerationJob: Job? = null
    private var localDownloadJob: Job? = null
    private var activeGenerationJob: Job?
        get() = if (appContext != null) OxyBackgroundTaskRuntime.activeGenerationJob else localGenerationJob
        set(value) {
            if (appContext != null) OxyBackgroundTaskRuntime.activeGenerationJob = value else localGenerationJob = value
        }
    private var activeDownloadJob: Job?
        get() = if (appContext != null) OxyBackgroundTaskRuntime.activeDownloadJob else localDownloadJob
        set(value) {
            if (appContext != null) OxyBackgroundTaskRuntime.activeDownloadJob = value else localDownloadJob = value
        }
    private var activeTurnGuard: SingleTurnResponseGuard? = null

    val isOnline: StateFlow<Boolean> = networkMonitor?.isOnline
        ?: MutableStateFlow(true).asStateFlow()

    val installedLocalModels: StateFlow<List<InstalledLocalModel>> =
        localModelManager?.installedModels ?: MutableStateFlow<List<InstalledLocalModel>>(emptyList()).asStateFlow()

    val modelDownloadProgress: StateFlow<ModelDownloadProgress?> =
        localModelManager?.downloadProgress ?: MutableStateFlow<ModelDownloadProgress?>(null).asStateFlow()

    private val _settingsLoaded = MutableStateFlow(false)
    val settingsLoaded: StateFlow<Boolean> = _settingsLoaded.asStateFlow()

    val settings: StateFlow<OxySettings> = settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), OxySettings())

    val tokenUsage: StateFlow<OxyTokenUsageStats> = settingsRepository.tokenUsageFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), OxyTokenUsageStats())

    val apiServerState: StateFlow<OxyApiServerState> = OxyApiServerRuntime.state

    private val _remotePairState = MutableStateFlow(RemotePairUiState())
    val remotePairState: StateFlow<RemotePairUiState> = _remotePairState.asStateFlow()

    private val _remotePingResult = MutableStateFlow<OxyServerPingResult?>(null)
    val remotePingResult: StateFlow<OxyServerPingResult?> = _remotePingResult.asStateFlow()

    private val _isPingingRemote = MutableStateFlow(false)
    val isPingingRemote: StateFlow<Boolean> = _isPingingRemote.asStateFlow()

    private val _remoteHostModels = MutableStateFlow<List<OxyRemoteModelInfo>>(emptyList())
    val remoteHostModels: StateFlow<List<OxyRemoteModelInfo>> = _remoteHostModels.asStateFlow()

    private val _isSwitchingRemoteModel = MutableStateFlow(false)
    val isSwitchingRemoteModel: StateFlow<Boolean> = _isSwitchingRemoteModel.asStateFlow()

    val hasReadyOfflineModel: StateFlow<Boolean> =
        combine(settings, installedLocalModels) { cfg, installed ->
            cfg.isRemoteServerConfigured || (
                cfg.onDeviceModelPath.isNotBlank() &&
                    installed.any { it.absolutePath == cfg.onDeviceModelPath }
                )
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
        // Restore active background generation / last coding thread immediately so screen-off never resets the chat view
        val activeBgDraft = OxyBackgroundTaskRuntime.streamingDraft.value
        val restoredConvId = activeBgDraft?.takeIf { it.active && it.conversationId.isNotBlank() }?.conversationId
            ?: OxyBackgroundTaskRuntime.lastActiveConversationId?.takeIf { it.isNotBlank() }
        if (restoredConvId != null && _selectedConversationId.value.isNullOrBlank()) {
            _selectedConversationId.value = restoredConvId
        }

        refreshStorageStats()
        refreshProjects()
        viewModelScope.launch {
            settingsRepository.ensureMaxContextLimitOnce()
            val saved = runCatching { settingsRepository.settingsFlow.first() }.getOrDefault(OxySettings())
            _composerState.update {
                it.copy(
                    deepThinkEnabled = saved.deepThinkEnabled,
                    responseStyle = saved.responseStyle
                )
            }
            val fileName = saved.onDeviceModelPath.substringAfterLast('/')
            if (OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(fileName)) {
                val fallback = localModelManager?.installedModels?.value
                    ?.firstOrNull { !OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(it.fileName) }
                    ?.absolutePath
                    .orEmpty()
                settingsRepository.updateOnDeviceModelPath(fallback)
            }
            val ensuredApiKey = saved.apiServerKey.ifBlank {
                OxyApiServerRuntime.generateSecureApiKey().also {
                    settingsRepository.updateApiServerKey(it)
                }
            }
            if (saved.localDeviceId.isBlank()) {
                settingsRepository.updateLocalDeviceId(OxyApiServerRuntime.generateDeviceId())
            }
            val savedPairedRaw = runCatching { settingsRepository.pairedDevicesJsonFlow.first() }.getOrDefault("")
            OxyApiServerRuntime.restorePairedDevices(
                devices = OxyApiServerRuntime.deserializePairedDevices(savedPairedRaw),
                onChanged = { updatedList ->
                    taskScope.launch {
                        settingsRepository.updatePairedDevicesJson(
                            OxyApiServerRuntime.serializePairedDevices(updatedList)
                        )
                    }
                }
            )
            OxyApiServerRuntime.syncConfig(
                apiKey = ensuredApiKey,
                port = saved.apiServerPort,
                requireApproval = saved.apiRequireApproval
            )
            _settingsLoaded.value = true
        }
        // Sync token usage counter with signed-in Gmail account in Firestore so reinstalls never reset it
        startCloudTokenUsageSyncIfSignedIn()
        // Silently warm the user's real live location on startup so EVERY prompt has location ready immediately
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { warmUserLocationSilently() }
        }
    }

    private fun startCloudTokenUsageSyncIfSignedIn() {
        val uid = tokenOwnerUid
        if (isLocalAccount || uid.isBlank()) return
        viewModelScope.launch {
            var didInitialReconcile = false
            firestoreRepository.observeCloudTokenUsage()
                .catch { err ->
                    Log.w(TAG, "Cloud token usage sync unavailable: ${err.message}")
                }
                .collect { cloudSnap ->
                    val localPair = runCatching { settingsRepository.readLocalTokenUsageSnapshot() }.getOrNull()
                    val localOwnerUid = localPair?.first.orEmpty()
                    val localSnap = localPair?.second
                    val todayStr = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                        .format(java.util.Date())
                    if (!didInitialReconcile) {
                        didInitialReconcile = true
                        val localBelongsToDifferentUser = localOwnerUid.isNotBlank() && localOwnerUid != uid
                        val effectiveLocal = if (localBelongsToDifferentUser || localSnap == null) {
                            com.example.data.model.TokenUsageSnapshot(userId = uid)
                        } else {
                            localSnap
                        }
                        val effectiveCloud = cloudSnap ?: com.example.data.model.TokenUsageSnapshot(userId = uid)
                        val merged = OxySettingsRepository.mergeTokenUsageSnapshots(
                            local = effectiveLocal,
                            cloud = effectiveCloud,
                            todayDateStr = todayStr
                        )
                        settingsRepository.applySyncedTokenUsageSnapshot(uid, merged)
                        val cloudLifetime = (cloudSnap?.lifetimeInputTokens ?: 0L) + (cloudSnap?.lifetimeOutputTokens ?: 0L)
                        val mergedLifetime = merged.lifetimeInputTokens + merged.lifetimeOutputTokens
                        if (cloudSnap == null || mergedLifetime > cloudLifetime || merged.lifetimeTurns > cloudSnap.lifetimeTurns) {
                            if (mergedLifetime > 0L || merged.lifetimeTurns > 0L) {
                                firestoreRepository.syncTokenUsageSnapshot(merged)
                            }
                        }
                    } else if (cloudSnap != null) {
                        settingsRepository.applySyncedTokenUsageSnapshot(uid, cloudSnap)
                    }
                }
        }
    }

    private suspend fun recordTokenUsageSynced(inputTokens: Int, outputTokens: Int) {
        if (inputTokens <= 0 && outputTokens <= 0) return
        val uid = tokenOwnerUid
        val todayStr = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        runCatching {
            settingsRepository.recordTokenUsage(
                inputTokens = inputTokens,
                outputTokens = outputTokens,
                ownerUid = uid
            )
        }
        if (!isLocalAccount && uid.isNotBlank()) {
            taskScope.launch {
                runCatching {
                    firestoreRepository.recordCloudTokenUsageDelta(
                        inputTokens = inputTokens,
                        outputTokens = outputTokens,
                        todayDateKey = todayStr
                    )
                }.onFailure { err ->
                    Log.w(TAG, "Cloud token delta sync failed: ${err.message}")
                }
            }
        }
    }

    private suspend fun fetchAndEnrichGpsLocation(ctx: Context): UserLocationFix? {
        val rawFix = OxyLocationService.fetchCurrentLocation(ctx) ?: return null
        val areaLabel = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                agentTools.reverseGeocodeArea(rawFix.latitude, rawFix.longitude)
            }.orEmpty()
        }.getOrDefault("")
            .ifBlank {
                runCatching {
                    OxyLocationService.reverseGeocodeWithDeviceGeocoder(ctx, rawFix.latitude, rawFix.longitude)
                }.getOrDefault("")
            }
        return rawFix.copy(label = areaLabel)
    }

    private suspend fun warmUserLocationSilently() {
        val ctx = appContext
        if (ctx != null && OxyLocationService.hasLocationPermission(ctx) && OxyLocationService.isLocationEnabled(ctx)) {
            val gpsFix = fetchAndEnrichGpsLocation(ctx)
            if (gpsFix != null) {
                _userLocationFix.value = gpsFix
                return
            }
        }
        if (isOnline.value && _userLocationFix.value == null) {
            val ipFix = kotlinx.coroutines.withTimeoutOrNull(2_500L) {
                agentTools.lookupApproxLocationByIp()
            }
            if (ipFix != null && _userLocationFix.value == null) {
                _userLocationFix.value = ipFix
            }
        }
    }

    private suspend fun resolveUserLocationForTurn(
        explicitFix: UserLocationFix?,
        needsExactGps: Boolean
    ): UserLocationFix? {
        if (explicitFix != null) return explicitFix
        val cached = _userLocationFix.value
        if (cached != null && !cached.isApproximate && cached.isFresh(5 * 60 * 1000L)) {
            return cached
        }
        val ctx = appContext
        if (ctx != null && OxyLocationService.hasLocationPermission(ctx) && OxyLocationService.isLocationEnabled(ctx)) {
            val timeoutMs = if (needsExactGps) 4_500L else 1_600L
            val freshGps = runCatching {
                kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { fetchAndEnrichGpsLocation(ctx) }
            }.getOrNull()
            if (freshGps != null) {
                _userLocationFix.value = freshGps
                return freshGps
            }
            // Keep refreshing in background so the next turn has instant GPS
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    fetchAndEnrichGpsLocation(ctx)?.let { _userLocationFix.value = it }
                }
            }
            // Reuse slightly older GPS fix (up to 30 min) rather than dropping location
            if (cached != null && !cached.isApproximate && cached.isFresh(30 * 60 * 1000L)) {
                return cached
            }
        }
        if (cached != null && cached.isFresh(15 * 60 * 1000L)) {
            return cached
        }
        if (isOnline.value) {
            val ipFix = runCatching {
                kotlinx.coroutines.withTimeoutOrNull(1_800L) { agentTools.lookupApproxLocationByIp() }
            }.getOrNull()
            if (ipFix != null) {
                if (_userLocationFix.value == null || _userLocationFix.value?.isApproximate == true) {
                    _userLocationFix.value = ipFix
                }
                return ipFix
            }
        }
        return cached
    }

    override fun onCleared() {
        runCatching { networkMonitor?.unregister() }
        // Keep active AI generations and model downloads alive when the user minimizes or closes the app!
        if (appContext == null) {
            activeGenerationJob?.cancel()
            activeDownloadJob?.cancel()
            runCatching { aiEngine.shutdown() }
        }
        super.onCleared()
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

    fun selectResponseStyle(style: OxyResponseStyle) {
        _composerState.update { it.copy(responseStyle = style) }
        viewModelScope.launch {
            settingsRepository.updateResponseStyle(style)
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

    private fun resolveConversationTitle(conversationId: String): String {
        val list = (conversationsState.value as? DataLoadState.Success)?.data.orEmpty()
        return list.firstOrNull { it.id == conversationId }
            ?.title
            ?.takeIf { it.isNotBlank() }
            ?: "Previous chat"
    }

    private fun clearStreamingDraft(completedConvId: String? = null) {
        val prev = _streamingDraft.value
        _streamingDraft.value = null
        if (prev == null || _activeTaskPopup.value?.runningConversationId == prev.conversationId) {
            _activeTaskPopup.value = null
        }
        if (!completedConvId.isNullOrBlank() && _selectedConversationId.value != completedConvId) {
            val title = resolveConversationTitle(completedConvId)
            _snackbarEvents.tryEmit("Old task finished in \"$title\"")
        }
    }

    val backgroundActiveTask: StateFlow<ActiveTaskPopupState?> =
        combine(_streamingDraft, _selectedConversationId, conversationsState) { draft, selectedId, convs ->
            val runningId = draft?.conversationId?.takeIf { it.isNotBlank() }
            if (draft != null && draft.active && shouldWarnActiveBackgroundTask(true, runningId, selectedId) && runningId != null) {
                val title = (convs as? DataLoadState.Success)?.data
                    ?.firstOrNull { it.id == runningId }
                    ?.title
                    ?.takeIf { it.isNotBlank() }
                    ?: "Previous chat"
                ActiveTaskPopupState(
                    runningConversationId = runningId,
                    runningConversationTitle = title,
                    engineLabel = draft.engineLabel,
                    trigger = ActiveTaskConflictTrigger.NEW_CHAT
                )
            } else {
                null
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    fun dismissActiveTaskPopup() {
        _activeTaskPopup.value = null
    }

    fun returnToRunningTaskChat() {
        val targetId = _activeTaskPopup.value?.runningConversationId
            ?: _streamingDraft.value?.conversationId
        _activeTaskPopup.value = null
        if (!targetId.isNullOrBlank()) {
            _selectedConversationId.value = targetId
            _followUpSuggestions.value = emptyList()
            _composerState.update { it.copy(errorMessage = null, missingModelRequired = false) }
        }
    }

    fun stopOldTaskAndContinue() {
        val pendingPrompt = _activeTaskPopup.value?.pendingPromptToSend
        _activeTaskPopup.value = null
        stopStreaming()
        if (!pendingPrompt.isNullOrBlank()) {
            if (_composerState.value.text.isBlank()) {
                _composerState.update { it.copy(text = pendingPrompt) }
            }
            sendMessage()
        } else {
            _snackbarEvents.tryEmit("Old task stopped — ready for your new chat")
        }
    }

    fun startNewChat() {
        // Keep active background generation safe, switch to new chat, and warn user if old task is still working
        val activeDraft = _streamingDraft.value
        val previousSelectedId = _selectedConversationId.value?.takeIf { it.isNotBlank() }
        val isStillWorking = activeDraft?.active == true || activeGenerationJob?.isActive == true
        val runningConvId = activeDraft?.conversationId?.takeIf { it.isNotBlank() } ?: previousSelectedId

        _selectedConversationId.value = null
        _activeProject.value = null
        _focusedProjectFilePath.value = null
        _followUpSuggestions.value = emptyList()
        _composerState.update { it.copy(errorMessage = null, lastFailedPrompt = null, missingModelRequired = false) }

        if (shouldWarnActiveBackgroundTask(isStillWorking, runningConvId, targetConversationId = null) && runningConvId != null) {
            val fallbackEngine = resolveInitialExecutionModelName(
                isOnline = isOnline.value,
                settings = settings.value,
                hasReadyOfflineModel = hasReadyOfflineModel.value
            )
            _activeTaskPopup.value = ActiveTaskPopupState(
                runningConversationId = runningConvId,
                runningConversationTitle = resolveConversationTitle(runningConvId),
                engineLabel = activeDraft?.engineLabel?.ifBlank { fallbackEngine } ?: fallbackEngine,
                trigger = ActiveTaskConflictTrigger.NEW_CHAT
            )
        }
    }

    fun selectConversation(conversationId: String) {
        if (_selectedConversationId.value != conversationId) {
            // Do not abort active background generation for prior chat
            _selectedConversationId.value = conversationId
            OxyBackgroundTaskRuntime.lastActiveConversationId = conversationId
            if (_activeTaskPopup.value?.runningConversationId == conversationId) {
                _activeTaskPopup.value = null
            }
            _followUpSuggestions.value = emptyList()
            _focusedProjectFilePath.value = null
            _composerState.update { it.copy(errorMessage = null, missingModelRequired = false) }
            viewModelScope.launch {
                val linked = projectWorkspaceManager?.findProjectForConversation(conversationId)
                _activeProject.value = linked
            }
        }
    }

    // --- ON-DEVICE PROJECT WORKSPACE ACTIONS ---

    fun refreshProjects() {
        val manager = projectWorkspaceManager ?: return
        viewModelScope.launch {
            val all = manager.listProjects()
            _projects.value = all
            val activeId = _activeProject.value?.id
            if (activeId != null) {
                _activeProject.value = all.firstOrNull { it.id == activeId }
            }
        }
    }

    fun openProjectWorkspace(projectId: String? = null) {
        viewModelScope.launch {
            val manager = projectWorkspaceManager
            if (manager != null) {
                val all = manager.listProjects()
                _projects.value = all
                if (projectId != null) {
                    _activeProject.value = all.firstOrNull { it.id == projectId }
                } else if (_activeProject.value == null && all.isNotEmpty()) {
                    val convId = _selectedConversationId.value
                    _activeProject.value = all.firstOrNull { it.linkedConversationId == convId } ?: all.first()
                }
            }
            _isProjectWorkspaceOpen.value = true
        }
    }

    fun closeProjectWorkspace() {
        _isProjectWorkspaceOpen.value = false
    }

    fun selectActiveProject(projectId: String?) {
        if (projectId == null) {
            _activeProject.value = null
            _focusedProjectFilePath.value = null
            _snackbarEvents.tryEmit("Detached project folder from chat")
            return
        }
        val manager = projectWorkspaceManager ?: return
        viewModelScope.launch {
            val convId = _selectedConversationId.value
            val loaded = if (!convId.isNullOrBlank()) {
                manager.linkProjectToConversation(projectId, convId)
            } else {
                manager.getProject(projectId)
            }
            if (loaded != null) {
                _activeProject.value = loaded
                _focusedProjectFilePath.value = null
                _projects.value = manager.listProjects()
                _snackbarEvents.tryEmit("Active project: ${loaded.name}")
            }
        }
    }

    fun createProjectFolder(name: String, description: String = "", template: String = "web") {
        val manager = projectWorkspaceManager ?: return
        viewModelScope.launch {
            val starterFiles = when (template) {
                "web" -> mapOf(
                    "index.html" to """<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover, interactive-widget=resizes-content">
  <title>${name.trim().ifBlank { "OXY App" }}</title>
  <link rel="stylesheet" href="styles.css">
</head>
<body>
  <main class="card">
    <h1>${name.trim().ifBlank { "OXY App" }}</h1>
    <p id="status">Ready to build with OXY AI.</p>
    <button id="actionBtn" type="button">Run Action</button>
  </main>
  <script src="app.js"></script>
</body>
</html>""",
                    "styles.css" to """:root {
  --safe-bottom: env(safe-area-inset-bottom, 0px);
  --kb-inset: var(--oxy-kb-inset, 0px);
}
*, *::before, *::after {
  box-sizing: border-box;
  -webkit-tap-highlight-color: transparent;
}
html {
  height: 100%;
  -webkit-text-size-adjust: 100%;
  overscroll-behavior-y: contain;
}
body {
  margin: 0;
  min-height: 100dvh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
  line-height: 1.45;
  -webkit-font-smoothing: antialiased;
  background: #0f172a;
  color: #f8fafc;
  padding: 16px 16px calc(32px + var(--safe-bottom) + var(--kb-inset));
  overscroll-behavior-y: contain;
  touch-action: manipulation;
}
.card {
  width: 100%;
  max-width: 420px;
  background: #1e293b;
  border: 1px solid #334155;
  border-radius: 20px;
  padding: 20px;
  box-shadow: 0 16px 38px rgba(0, 0, 0, 0.35);
}
button, input, textarea, select {
  min-height: 48px;
  min-width: 48px;
  font-size: 16px;
  touch-action: manipulation;
}
button {
  width: 100%;
  padding: 14px 18px;
  border: none;
  border-radius: 14px;
  background: #10a37f;
  color: #fff;
  font-weight: 600;
  cursor: pointer;
  user-select: none;
  transition: transform 0.12s ease, opacity 0.12s ease;
}
button:active {
  transform: scale(0.97);
  opacity: 0.9;
}""",
                    "app.js" to """const statusEl = document.getElementById('status');
const actionBtn = document.getElementById('actionBtn');
let clicks = 0;
actionBtn.addEventListener('click', () => {
  clicks += 1;
  statusEl.textContent = 'Clicked ' + clicks + ' time(s)';
});"""
                )
                "python" -> mapOf(
                    "main.py" to "# ${name.trim().ifBlank { "OXY Project" }}\n\ndef main():\n    print(\"Hello from OXY Project Workspace\")\n\nif __name__ == \"__main__\":\n    main()\n"
                )
                "kotlin" -> mapOf(
                    "Main.kt" to "// ${name.trim().ifBlank { "OXY Project" }}\n\nfun main() {\n    println(\"Hello from OXY Project Workspace\")\n}\n"
                )
                else -> emptyMap()
            }
            val created = manager.createProject(
                name = name,
                description = description,
                linkedConversationId = _selectedConversationId.value,
                initialFiles = starterFiles
            )
            _activeProject.value = created
            _focusedProjectFilePath.value = null
            _projects.value = manager.listProjects()
            _snackbarEvents.tryEmit("Created folder '${created.name}' (${created.files.size} files)")
        }
    }

    fun renameProjectFolder(projectId: String, newName: String) {
        val manager = projectWorkspaceManager ?: return
        viewModelScope.launch {
            val updated = manager.renameProject(projectId, newName)
            if (updated != null) {
                if (_activeProject.value?.id == projectId) _activeProject.value = updated
                _projects.value = manager.listProjects()
                _snackbarEvents.tryEmit("Project renamed to '${updated.name}'")
            }
        }
    }

    fun deleteProjectFolder(projectId: String) {
        val manager = projectWorkspaceManager ?: return
        viewModelScope.launch {
            if (manager.deleteProject(projectId)) {
                val all = manager.listProjects()
                _projects.value = all
                if (_activeProject.value?.id == projectId) {
                    _activeProject.value = all.firstOrNull()
                    _focusedProjectFilePath.value = null
                }
                _snackbarEvents.tryEmit("Project folder deleted")
            }
        }
    }

    fun saveProjectFile(projectId: String, relativePath: String, content: String) {
        val manager = projectWorkspaceManager ?: return
        viewModelScope.launch {
            val updated = manager.saveFile(projectId, relativePath, content)
            if (updated != null) {
                if (_activeProject.value?.id == projectId) _activeProject.value = updated
                _projects.value = manager.listProjects()
                _snackbarEvents.tryEmit("Saved $relativePath")
            } else {
                _snackbarEvents.tryEmit("Invalid file path: $relativePath")
            }
        }
    }

    fun deleteProjectFile(projectId: String, relativePath: String) {
        val manager = projectWorkspaceManager ?: return
        viewModelScope.launch {
            val updated = manager.deleteFile(projectId, relativePath)
            if (updated != null) {
                if (_activeProject.value?.id == projectId) _activeProject.value = updated
                if (_focusedProjectFilePath.value == relativePath) _focusedProjectFilePath.value = null
                _projects.value = manager.listProjects()
                _snackbarEvents.tryEmit("Deleted $relativePath")
            }
        }
    }

    fun undoLastAiProjectEdit() {
        val manager = projectWorkspaceManager ?: return
        val undo = _lastProjectSaveUndo.value ?: return
        viewModelScope.launch {
            val restored = manager.restoreSnapshots(undo.projectId, undo.previousFileContents)
            if (restored != null) {
                if (_activeProject.value?.id == restored.id) _activeProject.value = restored
                _projects.value = manager.listProjects()
                _lastProjectSaveUndo.value = null
                _snackbarEvents.tryEmit("Restored previous version of ${undo.projectName}")
            }
        }
    }

    fun openProjectLivePreview(projectId: String? = null) {
        val manager = projectWorkspaceManager ?: return
        val target = if (projectId != null) {
            _projects.value.firstOrNull { it.id == projectId } ?: _activeProject.value
        } else {
            _activeProject.value
        }
        if (target == null) {
            _snackbarEvents.tryEmit("Select a project folder first")
            return
        }
        val bundled = manager.buildBundledProjectHtml(target)
        if (bundled == null) {
            _snackbarEvents.tryEmit("No HTML or SVG entry file found in ${target.name}")
            return
        }
        _isProjectWorkspaceOpen.value = false
        _projectPreviewHtml.value = bundled
    }

    fun closeProjectLivePreview() {
        _projectPreviewHtml.value = null
    }

    fun exportProjectBundleText(projectId: String? = null): String? {
        val manager = projectWorkspaceManager ?: return null
        val target = if (projectId != null) {
            _projects.value.firstOrNull { it.id == projectId } ?: _activeProject.value
        } else {
            _activeProject.value
        } ?: return null
        return manager.exportProjectAsBundleText(target)
    }

    fun focusFileAndAskAi(projectId: String, relativePath: String?, prefillPrompt: String = "", sendImmediately: Boolean = false) {
        viewModelScope.launch {
            val manager = projectWorkspaceManager
            val target = if (manager != null) manager.getProject(projectId) else _activeProject.value
            if (target != null) {
                _activeProject.value = target
            }
            _focusedProjectFilePath.value = relativePath
            _isProjectWorkspaceOpen.value = false
            if (prefillPrompt.isNotBlank()) {
                _composerState.update {
                    it.copy(
                        text = prefillPrompt,
                        selectedToolMode = OxyToolMode.AUTO,
                        errorMessage = null,
                        missingModelRequired = false
                    )
                }
                if (sendImmediately) {
                    sendMessage()
                }
            } else if (!relativePath.isNullOrBlank()) {
                _snackbarEvents.tryEmit("OXY focused on $relativePath — tell it what to improve")
            }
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
                appendLine(msg.activeBranch()?.content ?: msg.content)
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
            val targetContent = target.activeBranch()?.content ?: target.content
            when (val res = OxyDiffPatchEngine.applyPatchToMessage(targetContent, patch)) {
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
                val targetActiveText = targetMsg?.let { it.activeBranch()?.content ?: it.content }
                val updatedMsgText = if (targetActiveText != null) {
                    OxyDiffPatchEngine.replaceCodeBlockInMessage(targetActiveText, openCanvas.editedCode, patchedCanvas)
                } else null
                val patchKey = "${sourceAssistantMsgId}_${patch.id}"
                viewModelScope.launch {
                    if (targetMsg != null && updatedMsgText != null) {
                        firestoreRepository.updateMessageContent(convId, targetMsg.id, updatedMsgText)
                    }
                    _appliedPatches.update {
                        it + (patchKey to AppliedPatchSnapshot(openCanvas.messageId, targetActiveText ?: openCanvas.editedCode))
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
        val targetContent = targetMsg.activeBranch()?.content ?: targetMsg.content
        val updatedContent = OxyDiffPatchEngine.replaceCodeBlockInMessage(
            messageContent = targetContent,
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
            val openUnreadSideBrain = resolvedUrl == null && cur.sideBrain.hasUnreadResult
            cur.copy(
                isOpen = true,
                activePane = if (openUnreadSideBrain) ResearchBrowserPane.SIDE_BRAIN else ResearchBrowserPane.BROWSER,
                watchLiveEnabled = enableWatchLive ?: cur.watchLiveEnabled,
                currentUrl = targetUrl,
                pageTitle = title?.takeIf { it.isNotBlank() } ?: cur.pageTitle,
                visitedPages = updatedPages,
                errorMessage = null,
                navigationNonce = cur.navigationNonce + 1L,
                sideBrain = if (openUnreadSideBrain) cur.sideBrain.copy(hasUnreadResult = false) else cur.sideBrain
            )
        }
    }

    fun openGeminiSideBrain() {
        _researchBrowserState.update { cur ->
            cur.copy(
                isOpen = true,
                activePane = ResearchBrowserPane.SIDE_BRAIN,
                sideBrain = cur.sideBrain.copy(hasUnreadResult = false)
            )
        }
    }

    fun selectResearchBrowserPane(pane: ResearchBrowserPane) {
        _researchBrowserState.update { cur ->
            cur.copy(
                activePane = pane,
                sideBrain = if (pane == ResearchBrowserPane.SIDE_BRAIN) {
                    cur.sideBrain.copy(hasUnreadResult = false)
                } else {
                    cur.sideBrain
                }
            )
        }
    }

    fun toggleGeminiSideBrain(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateGeminiSideBrainEnabled(enabled)
            if (!enabled) {
                stopGeminiSideBrain()
                _snackbarEvents.tryEmit("Background AI Research paused")
            } else {
                _snackbarEvents.tryEmit("Background AI Research enabled")
            }
        }
    }

    fun stopGeminiSideBrain() {
        OxyBackgroundTaskRuntime.activeSideBrainJob?.cancel()
        OxyBackgroundTaskRuntime.activeSideBrainJob = null
        OxyBackgroundTaskRuntime.finishTask(appContext, "side_brain")
        _researchBrowserState.update { cur ->
            cur.copy(
                isAiBrowsing = false,
                sideBrain = cur.sideBrain.copy(
                    isRunning = false,
                    statusText = "Stopped"
                )
            )
        }
    }

    fun runGeminiSideBrainMission(
        goal: String,
        includeCurrentPage: Boolean = true,
        forceWebBrowse: Boolean = false,
        keepInBackground: Boolean = false
    ) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isBlank()) {
            _snackbarEvents.tryEmit("Enter a topic, URL, or coding goal for OXY Research.")
            return
        }
        if (!isOnline.value) {
            _researchBrowserState.update { cur ->
                cur.copy(
                    activePane = ResearchBrowserPane.SIDE_BRAIN,
                    sideBrain = cur.sideBrain.copy(
                        isRunning = false,
                        activeGoal = cleanGoal,
                        statusText = "Offline",
                        errorMessage = "Device is offline. Reconnect to run OXY Research."
                    )
                )
            }
            return
        }

        val currentBrowser = _researchBrowserState.value
        if (keepInBackground) {
            _researchBrowserState.update { it.copy(isOpen = false) }
            _snackbarEvents.tryEmit("OXY Research running in background…")
        }

        launchSideBrainJob(
            goal = cleanGoal,
            currentUrl = if (includeCurrentPage) currentBrowser.currentUrl else null,
            currentTitle = if (includeCurrentPage) currentBrowser.pageTitle else null,
            currentPageText = if (includeCurrentPage) currentBrowser.extractedPageText else "",
            forceWebBrowse = forceWebBrowse,
            userLocation = _userLocationFix.value?.takeIf { it.isFresh() },
            openSideBrainPane = !keepInBackground
        )
    }

    fun analyzeBrowserPageWithGeminiSideBrain(
        url: String,
        title: String,
        domText: String,
        customQuestion: String? = null
    ) {
        val cleanTitle = title.ifBlank { OxyBrowserUrlSanitizer.extractDisplayDomain(url) }
        val mission = customQuestion?.trim()?.takeIf { it.isNotBlank() }
            ?: "Analyze this webpage ($cleanTitle) with crisp key takeaways, important facts/numbers, and actionable insights."
        if (!isOnline.value) {
            _researchBrowserState.update { cur ->
                cur.copy(
                    activePane = ResearchBrowserPane.SIDE_BRAIN,
                    extractedPageText = domText.take(16_000),
                    sideBrain = cur.sideBrain.copy(
                        isRunning = false,
                        activeGoal = mission,
                        statusText = "Offline",
                        errorMessage = "Device is offline. Reconnect to analyze pages with OXY Research."
                    )
                )
            }
            return
        }
        _researchBrowserState.update { cur ->
            cur.copy(
                activePane = ResearchBrowserPane.SIDE_BRAIN,
                extractedPageText = domText.take(16_000)
            )
        }
        launchSideBrainJob(
            goal = mission,
            currentUrl = url,
            currentTitle = cleanTitle,
            currentPageText = domText,
            forceWebBrowse = false,
            userLocation = _userLocationFix.value?.takeIf { it.isFresh() },
            openSideBrainPane = true
        )
    }

    fun sendSideBrainOutputToChat() {
        val sb = _researchBrowserState.value.sideBrain
        val output = sb.displayOutput.trim()
        if (output.isBlank()) {
            _snackbarEvents.tryEmit("No OXY Research output ready yet.")
            return
        }
        viewModelScope.launch {
            val convId = _selectedConversationId.value ?: run {
                val title = sb.activeGoal.ifBlank { "OXY Research" }.take(48)
                val created = firestoreRepository.createConversation(
                    title = title,
                    personaId = activePersona.value.id,
                    lastMessagePreview = output.replace("\n", " ").take(120)
                ).getOrNull() ?: return@launch
                _selectedConversationId.value = created
                OxyBackgroundTaskRuntime.lastActiveConversationId = created
                created
            }
            val userPrompt = sb.activeGoal.trim()
            if (userPrompt.isNotBlank()) {
                val existing = (messagesState.value as? DataLoadState.Success)?.data.orEmpty()
                val alreadyLastUser = existing.lastOrNull { it.role == "user" }
                    ?.content?.trim().equals(userPrompt, ignoreCase = true)
                if (!alreadyLastUser) {
                    firestoreRepository.addMessage(
                        conversationId = convId,
                        role = "user",
                        content = userPrompt,
                        toolMode = OxyToolMode.AUTO,
                        engineUsed = "User"
                    )
                }
            }
            val trace = listOf(
                AgentTraceStep(
                    title = "OXY Research",
                    detail = "Background AI Browser • ${sb.sources.size} sources",
                    status = TraceStepStatus.DONE,
                    durationMs = 1L
                )
            )
            firestoreRepository.addMessage(
                conversationId = convId,
                role = "assistant",
                content = output,
                toolMode = OxyToolMode.AUTO,
                engineUsed = "OXY 4.1 • Research",
                traceSteps = trace,
                sources = sb.sources
            )
            firestoreRepository.updateConversationMeta(
                conversationId = convId,
                lastMessagePreview = output.replace("\n", " ").take(120)
            )
            _researchBrowserState.update { cur ->
                cur.copy(
                    isOpen = false,
                    sideBrain = cur.sideBrain.copy(hasUnreadResult = false)
                )
            }
            _snackbarEvents.tryEmit("Added OXY Research output to chat")
        }
    }

    private fun launchSideBrainJob(
        goal: String,
        currentUrl: String?,
        currentTitle: String?,
        currentPageText: String,
        forceWebBrowse: Boolean,
        userLocation: UserLocationFix?,
        openSideBrainPane: Boolean,
        preFetchedWebEvidence: String? = null,
        preFetchedSources: List<CitedSource> = emptyList()
    ) {
        OxyBackgroundTaskRuntime.activeSideBrainJob?.cancel()
        val taskId = "side_brain"
        _researchBrowserState.update { cur ->
            cur.copy(
                activePane = if (openSideBrainPane) ResearchBrowserPane.SIDE_BRAIN else cur.activePane,
                sideBrain = cur.sideBrain.copy(
                    isRunning = true,
                    activeGoal = goal,
                    statusText = "Starting OXY Research…",
                    streamingOutput = "",
                    errorMessage = null,
                    hasUnreadResult = false
                )
            )
        }

        OxyBackgroundTaskRuntime.beginTask(
            context = appContext,
            taskId = taskId,
            title = "OXY Research active",
            detail = goal.take(64)
        )

        OxyBackgroundTaskRuntime.activeSideBrainJob = taskScope.launch {
            try {
                val resolvedLoc = userLocation ?: resolveUserLocationForTurn(
                    explicitFix = _userLocationFix.value,
                    needsExactGps = false
                )
                val result = geminiSideBrain.runBackgroundMission(
                    goal = goal,
                    agentTools = agentTools,
                    currentBrowserUrl = currentUrl,
                    currentBrowserTitle = currentTitle,
                    currentBrowserText = currentPageText,
                    userLocation = resolvedLoc,
                    forceWebBrowse = forceWebBrowse,
                    preFetchedWebEvidence = preFetchedWebEvidence,
                    preFetchedSources = preFetchedSources,
                    onStatus = { status ->
                        OxyBackgroundTaskRuntime.updateTaskProgress(
                            context = appContext,
                            title = "OXY Research",
                            detail = status
                        )
                        _researchBrowserState.update { cur ->
                            cur.copy(
                                aiActivityBanner = status,
                                sideBrain = cur.sideBrain.copy(statusText = status)
                            )
                        }
                    },
                    onBrowserEvent = { event ->
                        handleBrowserResearchEvent(event, autoOpenLiveBrowser = false)
                    },
                    onStreamText = { partial, _ ->
                        _researchBrowserState.update { cur ->
                            cur.copy(
                                sideBrain = cur.sideBrain.copy(
                                    isRunning = true,
                                    modelUsed = "OXY 4.1",
                                    streamingOutput = partial,
                                    statusText = "OXY Research streaming…"
                                )
                            )
                        }
                    }
                )

                when (result) {
                    is SideBrainResult.Success -> {
                        val unread = !_researchBrowserState.value.isOpen ||
                            _researchBrowserState.value.activePane != ResearchBrowserPane.SIDE_BRAIN
                        _researchBrowserState.update { cur ->
                            cur.copy(
                                isAiBrowsing = false,
                                aiActivityBanner = "OXY Research ready",
                                sideBrain = cur.sideBrain.copy(
                                    isRunning = false,
                                    modelUsed = "OXY 4.1",
                                    statusText = "Ready • OXY 4.1",
                                    streamingOutput = "",
                                    completedOutput = result.text,
                                    sources = result.sources,
                                    errorMessage = null,
                                    hasUnreadResult = unread,
                                    lastUpdatedMs = System.currentTimeMillis()
                                )
                            )
                        }
                        val estIn = (goal.length / 3.5f).toInt().coerceAtLeast(1)
                        val estOut = (result.text.length / 3.5f).toInt().coerceAtLeast(1)
                        recordTokenUsageSynced(estIn, estOut)
                        OxyBackgroundTaskRuntime.finishTask(
                            context = appContext,
                            taskId = taskId,
                            completedTitle = "OXY Research finished",
                            completedDetail = result.text.replace("\n", " ").take(120),
                            notifyIfBackground = true
                        )
                    }
                    is SideBrainResult.Error -> {
                        val currentSettings = settings.value
                        val localReady = !currentSettings.onDeviceModelPath.isNullOrBlank() &&
                            java.io.File(currentSettings.onDeviceModelPath).exists() &&
                            activeGenerationJob?.isActive != true
                        val fallbackContext = result.webEvidence.ifBlank { currentPageText.take(12_000) }.trim()
                        val localModelLabel = currentSettings.activeModelDisplayName
                        val localAnswer = if (localReady && !OxyDiffPatchEngine.isSimpleGreetingOrAck(goal)) {
                            runCatching {
                                _researchBrowserState.update { cur ->
                                    cur.copy(
                                        sideBrain = cur.sideBrain.copy(
                                            isRunning = true,
                                            modelUsed = localModelLabel,
                                            statusText = "Synthesizing locally ($localModelLabel)…"
                                        )
                                    )
                                }
                                val localOutcome = aiEngine.generateReplyStream(
                                    userPrompt = goal,
                                    toolMode = if (fallbackContext.isNotBlank()) OxyToolMode.DEEP_RESEARCH else OxyToolMode.AUTO,
                                    toolContext = fallbackContext,
                                    persona = activePersona.value,
                                    activeMemories = emptyList(),
                                    recentHistory = emptyList(),
                                    settings = currentSettings,
                                    deepThinkEnabled = false,
                                    turnId = "sb_${System.currentTimeMillis()}",
                                    activeProjectContext = null,
                                    userLocation = resolvedLoc,
                                    onTokenDelta = { partial ->
                                        _researchBrowserState.update { cur ->
                                            cur.copy(
                                                sideBrain = cur.sideBrain.copy(
                                                    isRunning = true,
                                                    modelUsed = localModelLabel,
                                                    streamingOutput = partial,
                                                    statusText = "Local Research streaming…"
                                                )
                                            )
                                        }
                                    }
                                )
                                localOutcome.fullText.trim().takeIf { it.isNotBlank() }
                            }.getOrNull()
                        } else {
                            null
                        }
                        val liveWebDigest = if (localAnswer.isNullOrBlank() && fallbackContext.isNotBlank()) {
                            OxyAiEngine.buildFallbackFromLiveFacts(fallbackContext)
                        } else {
                            null
                        }
                        val resolvedFallbackText = localAnswer ?: liveWebDigest
                        val unread = resolvedFallbackText != null && (
                            !_researchBrowserState.value.isOpen ||
                                _researchBrowserState.value.activePane != ResearchBrowserPane.SIDE_BRAIN
                            )
                        _researchBrowserState.update { cur ->
                            cur.copy(
                                isAiBrowsing = false,
                                aiActivityBanner = if (resolvedFallbackText != null) "OXY Research ready" else cur.aiActivityBanner,
                                sideBrain = cur.sideBrain.copy(
                                    isRunning = false,
                                    modelUsed = when {
                                        localAnswer != null -> localModelLabel
                                        liveWebDigest != null -> "Live Web"
                                        else -> cur.sideBrain.modelUsed
                                    },
                                    statusText = when {
                                        localAnswer != null -> "Ready • $localModelLabel"
                                        liveWebDigest != null -> "Ready • Live Web Digest"
                                        else -> "Failed"
                                    },
                                    streamingOutput = "",
                                    completedOutput = resolvedFallbackText ?: cur.sideBrain.completedOutput,
                                    errorMessage = result.message,
                                    sources = result.sources.ifEmpty { cur.sideBrain.sources },
                                    hasUnreadResult = unread || cur.sideBrain.hasUnreadResult,
                                    lastUpdatedMs = System.currentTimeMillis()
                                )
                            )
                        }
                        OxyBackgroundTaskRuntime.finishTask(
                            context = appContext,
                            taskId = taskId,
                            completedTitle = if (resolvedFallbackText != null) "OXY Research finished" else null,
                            completedDetail = resolvedFallbackText?.replace("\n", " ")?.take(120),
                            notifyIfBackground = resolvedFallbackText != null
                        )
                    }
                }
            } catch (e: CancellationException) {
                OxyBackgroundTaskRuntime.finishTask(appContext, taskId)
                throw e
            } catch (e: Exception) {
                Log.e("OxyAgentViewModel", "OXY Research background mission failed", e)
                _researchBrowserState.update { cur ->
                    cur.copy(
                        isAiBrowsing = false,
                        sideBrain = cur.sideBrain.copy(
                            isRunning = false,
                            statusText = "Error",
                            errorMessage = "OXY Research failed. Check your connection and retry.",
                            lastUpdatedMs = System.currentTimeMillis()
                        )
                    )
                }
                OxyBackgroundTaskRuntime.finishTask(appContext, taskId)
            }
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

    private fun handleBrowserResearchEvent(
        event: BrowserResearchEvent,
        autoOpenLiveBrowser: Boolean = false
    ) {
        when (event) {
            is BrowserResearchEvent.SearchStarted -> {
                val status = "Searching web: \"${event.query.take(48)}\""
                _streamingDraft.update {
                    it?.copy(isBrowsingWeb = true, browsingStatus = status)
                }
                _researchBrowserState.update { cur ->
                    val shouldOpenNow = autoOpenLiveBrowser || cur.isOpen
                    val shouldWatchLive = autoOpenLiveBrowser || cur.watchLiveEnabled
                    cur.copy(
                        isOpen = shouldOpenNow,
                        watchLiveEnabled = shouldWatchLive,
                        isAiBrowsing = true,
                        aiActivityBanner = status,
                        currentUrl = if (shouldWatchLive || !cur.isOpen) event.searchUrl else cur.currentUrl,
                        pageTitle = "Research: ${event.query.take(36)}",
                        navigationNonce = if (shouldWatchLive) cur.navigationNonce + 1L else cur.navigationNonce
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

        val activeExisting = assistantMessage.activeBranch()?.content ?: assistantMessage.content
        val cleanedExisting = activeExisting
            .replace("\n\n_(Generation stopped — tap Continue to finish)_", "")
            .trimEnd()
        val priorHistory = currentMessages.subList(0, idx)
        val originalUserGoal = priorHistory.asReversed()
            .firstOrNull { it.role == "user" && it.content.isNotBlank() }
            ?.content
            ?.trim()
            .orEmpty()
        val currentSettings = settings.value
        val useSecretCloud = isOnline.value && !currentSettings.isRemoteServerConfigured
        val localDisplayModelName = resolveLocalModelDisplayName(
            settings = currentSettings,
            hasReadyOfflineModel = hasReadyOfflineModel.value
        )
        val initialEngineLabel = resolveInitialExecutionModelName(
            isOnline = isOnline.value,
            settings = currentSettings,
            hasReadyOfflineModel = hasReadyOfflineModel.value
        )
        _followUpSuggestions.value = emptyList()
        val bgTaskId = "continue_${assistantMessage.id}"
        OxyBackgroundTaskRuntime.lastActiveConversationId = convId
        activeGenerationJob = taskScope.launch {
            var completedReplyPreview: String? = null
            OxyBackgroundTaskRuntime.beginTask(
                context = appContext,
                taskId = bgTaskId,
                title = "OXY is finishing your reply…",
                detail = initialEngineLabel
            )
            try {
                val liveSteps = mutableListOf(
                    AgentTraceStep(
                        title = "Continue Reply",
                        detail = "Resuming from cutoff ($initialEngineLabel)",
                        status = TraceStepStatus.RUNNING
                    )
                )
                _streamingDraft.value = StreamingDraft(
                    conversationId = convId,
                    toolMode = OxyToolMode.safeValueOf(assistantMessage.toolMode),
                    engineLabel = initialEngineLabel,
                    traceSteps = liveSteps.toList(),
                    partialText = cleanedExisting,
                    active = true
                )

                val secretCloudOutcome = if (useSecretCloud) {
                    runCatching {
                        val cloud = geminiSideBrain.streamContinuationReply(
                            originalGoal = originalUserGoal,
                            existingText = cleanedExisting,
                            useFastModel = true,
                            onStatsUpdate = { tps, elapsed ->
                                _streamingDraft.update { it?.copy(tokensPerSec = tps, elapsedMs = elapsed) }
                                val sec = String.format(java.util.Locale.US, "%.0fs", elapsed / 1000f)
                                OxyBackgroundTaskRuntime.updateTaskProgress(
                                    context = appContext,
                                    title = "OXY is finishing your reply…",
                                    detail = "$CLOUD_MODEL_DISPLAY_NAME • ${tps.toInt().coerceAtLeast(1)} tok/s • $sec"
                                )
                            },
                            onMergedDelta = { stitched ->
                                _streamingDraft.update { it?.copy(partialText = stitched) }
                            }
                        )
                        com.example.agent.GenerationOutcome(
                            fullText = cloud.fullText,
                            engineUsedLabel = "$CLOUD_MODEL_DISPLAY_NAME • ${cloud.tokensPerSec.toInt().coerceAtLeast(1)} tok/s",
                            tokensPerSec = cloud.tokensPerSec,
                            elapsedMs = cloud.elapsedMs,
                            wasTruncated = cloud.wasTruncated,
                            inputTokens = cloud.inputTokens,
                            outputTokens = cloud.outputTokens
                        )
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        _streamingDraft.update { it?.copy(engineLabel = localDisplayModelName, partialText = cleanedExisting) }
                        val traceDetail = com.example.agent.OxyGeminiSideBrain.sanitizeCloudErrorForTrace(err)
                        liveSteps.add(AgentTraceStep(title = "Cloud Route Fallback", detail = traceDetail, status = TraceStepStatus.DONE))
                        _streamingDraft.update { it?.copy(traceSteps = liveSteps.toList()) }
                        Log.w(TAG, "Primary continuation fell back cleanly: ${err.message}")
                    }.getOrNull()
                } else {
                    null
                }

                val outcome = secretCloudOutcome ?: aiEngine.continueReplyStream(
                    originalGoal = originalUserGoal,
                    existingText = cleanedExisting,
                    settings = currentSettings,
                    onEngineNotice = { notice ->
                        liveSteps.add(AgentTraceStep(title = "OXY Engine", detail = notice, status = TraceStepStatus.DONE))
                        _streamingDraft.update { it?.copy(traceSteps = liveSteps.toList()) }
                    },
                    onStatsUpdate = { tps, elapsed ->
                        _streamingDraft.update { it?.copy(engineLabel = localDisplayModelName, tokensPerSec = tps, elapsedMs = elapsed) }
                        val sec = String.format(java.util.Locale.US, "%.0fs", elapsed / 1000f)
                        OxyBackgroundTaskRuntime.updateTaskProgress(
                            context = appContext,
                            title = "OXY is finishing your reply…",
                            detail = "$localDisplayModelName • ${tps.toInt().coerceAtLeast(1)} tok/s • $sec"
                        )
                    },
                    onMergedDelta = { stitched ->
                        _streamingDraft.update { it?.copy(partialText = stitched) }
                    }
                )

                val merged = outcome.fullText.trim()
                if (outcome.inputTokens > 0 || outcome.outputTokens > 0) {
                    recordTokenUsageSynced(outcome.inputTokens, outcome.outputTokens)
                }
                if (merged.isNotBlank()) {
                    completedReplyPreview = merged.replace(Regex("[#*`\\n]+"), " ").trim().take(120)
                    firestoreRepository.updateMessageContent(convId, assistantMessage.id, merged)
                    firestoreRepository.updateConversationMeta(
                        conversationId = convId,
                        lastMessagePreview = merged.replace(Regex("[#*`\\n]+"), " ").trim().take(160)
                    )
                    if (outcome.wasTruncated) {
                        _snackbarEvents.tryEmit("Reached context cap — tap Continue again if needed")
                    }
                }
                clearStreamingDraft(completedConvId = convId)
            } catch (e: CancellationException) {
                clearStreamingDraft()
                throw e
            } catch (e: MissingOfflineModelException) {
                clearStreamingDraft()
                _composerState.update {
                    it.copy(
                        errorMessage = e.message,
                        missingModelRequired = true
                    )
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                Log.e(TAG, "Continuation failed", e)
                if (e is OutOfMemoryError) {
                    aiEngine.releaseLoadedModelIfDifferent("")
                }
                clearStreamingDraft()
                _composerState.update {
                    it.copy(
                        errorMessage = OxyOnDeviceRunner.formatFriendlyModelError(
                            throwable = e,
                            fallbackMessage = "Failed to continue response."
                        )
                    )
                }
            } finally {
                OxyBackgroundTaskRuntime.finishTask(
                    context = appContext,
                    taskId = bgTaskId,
                    completedTitle = if (completedReplyPreview != null) "Reply ready" else null,
                    completedDetail = completedReplyPreview,
                    notifyIfBackground = completedReplyPreview != null
                )
            }
        }
    }

    fun stopStreaming() {
        val draftSnapshot = _streamingDraft.value
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        clearStreamingDraft()
        OxyBackgroundTaskRuntime.finishTask(appContext, "gen_${draftSnapshot?.turnId.orEmpty()}")

        val partial = draftSnapshot?.partialText?.trim().orEmpty()
        val convId = draftSnapshot?.conversationId.orEmpty()
        if (convId.isNotBlank() && partial.length >= 24) {
            viewModelScope.launch {
                val approxOutTokens = (partial.length / 3.5f).toInt().coerceAtLeast(1)
                recordTokenUsageSynced(inputTokens = 16, outputTokens = approxOutTokens)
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
            try {
                val appCtx = context.applicationContext
                val rawFix = OxyLocationService.fetchCurrentLocation(appCtx)
                if (rawFix == null) {
                    val hint = if (!OxyLocationService.isLocationEnabled(appCtx)) {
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
                    .ifBlank { OxyLocationService.reverseGeocodeWithDeviceGeocoder(appCtx, rawFix.latitude, rawFix.longitude) }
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
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                Log.w(TAG, "GPS resolution failed cleanly", e)
                _pendingLocationRequest.update {
                    it?.copy(
                        isLocating = false,
                        statusMessage = "Location lookup failed. Enter your area or city below to continue."
                    )
                }
            }
        }
    }

    fun submitManualAreaForPendingLocation(areaInput: String) {
        val pending = _pendingLocationRequest.value ?: return
        val cleanArea = areaInput.trim()
        if (cleanArea.isBlank()) return
        val selfLocRegex = Regex(
            """\b(closest\s+to\s+me|nearest\s+to\s+me|close\s+to\s+me|near\s+to\s+me|near\s+my\s+current\s+location|around\s+my\s+current\s+location|near\s+my\s+location|around\s+my\s+location|my\s+current\s+location|current\s+location|my\s+location|in\s+my\s+area|my\s+area|this\s+area|near\s+me|around\s+me|to\s+me|by\s+me|from\s+me|near\s+here|around\s+here|from\s+here|right\s+here)\b""",
            RegexOption.IGNORE_CASE
        )
        val isWeather = OxyPromptUnderstanding.isWeatherQuery(pending.prompt)
        val rewrittenPrompt = when {
            isWeather -> "Weather in $cleanArea"
            selfLocRegex.containsMatchIn(pending.prompt) -> {
                pending.prompt.replace(selfLocRegex, "near $cleanArea")
                    .replace(Regex("""\s{2,}"""), " ")
                    .trim()
            }
            else -> "${pending.prompt.trimEnd('?', '.', ' ')} near $cleanArea"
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
        val activeDraft = _streamingDraft.value
        val isStillWorking = activeDraft?.active == true || activeGenerationJob?.isActive == true
        if (isStillWorking) {
            val draftConvId = activeDraft?.conversationId?.takeIf { it.isNotBlank() }
            if (shouldWarnActiveBackgroundTask(isStillWorking, draftConvId, _selectedConversationId.value) && draftConvId != null) {
                _activeTaskPopup.value = ActiveTaskPopupState(
                    runningConversationId = draftConvId,
                    runningConversationTitle = resolveConversationTitle(draftConvId),
                    engineLabel = activeDraft.engineLabel.ifBlank { settings.value.activeModelDisplayName },
                    trigger = ActiveTaskConflictTrigger.SEND_IN_NEW_CHAT,
                    pendingPromptToSend = rawPrompt
                )
                return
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

        // Route typed continuation phrases ("continue", "oxy loop", "finish the code", "resume")
        // straight to continueFromMessage so coding NEVER restarts from zero as a fresh turn!
        if (!bypassLocationCheck &&
            attachedImage == null &&
            attachedDoc == null &&
            OxyAiEngine.isContinuationRequest(finalPrompt)
        ) {
            val lastAssistant = priorMessages.asReversed()
                .firstOrNull { it.role == "assistant" && it.id.isNotBlank() }
            if (lastAssistant != null) {
                val prevContent = (lastAssistant.activeBranch()?.content ?: lastAssistant.content).trim()
                val looksIncomplete = prevContent.contains("tap Continue to finish", ignoreCase = true) ||
                    com.example.agent.OxyGeminiSideBrain.isLikelyTruncatedResponse(prevContent) ||
                    com.example.agent.OxyOnDeviceRunner.looksTruncatedMidReply(prevContent) ||
                    finalPrompt.contains("loop", ignoreCase = true) ||
                    finalPrompt.contains("continue", ignoreCase = true) ||
                    finalPrompt.contains("resume", ignoreCase = true)
                if (looksIncomplete && prevContent.isNotBlank()) {
                    _composerState.update {
                        it.copy(
                            text = "",
                            errorMessage = null,
                            lastFailedPrompt = null,
                            missingModelRequired = false
                        )
                    }
                    continueFromMessage(lastAssistant)
                    return
                }
            }
        }

        // Ask for GPS permission ONLY when an explicit location query needs GPS AND permission/Location is not enabled yet.
        // If permission is already granted & Location is on, fetch fresh GPS automatically without interrupting the user!
        val activeGpsFix = explicitLocationFix ?: _userLocationFix.value?.takeIf { !it.isApproximate && it.isFresh() }
        val canAutoFetchGps = appContext != null &&
            OxyLocationService.hasLocationPermission(appContext) &&
            OxyLocationService.isLocationEnabled(appContext)
        if (!bypassLocationCheck &&
            isOnline.value &&
            attachedImage == null &&
            attachedDoc == null &&
            activeGpsFix == null &&
            !canAutoFetchGps &&
            agentTools.needsUserLocationForPrompt(finalPrompt, priorMessages)
        ) {
            _pendingLocationRequest.value = PendingLocationRequest(
                prompt = finalPrompt,
                toolMode = requestedToolMode,
                fromVoiceMode = fromVoiceMode
            )
            return
        }
        val activeFix = activeGpsFix ?: _userLocationFix.value?.takeIf { it.isFresh(15 * 60 * 1000L) }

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

        activeGenerationJob = taskScope.launch {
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
                clearStreamingDraft()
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
        activeGenerationJob = taskScope.launch {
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

        val localDisplayModelName = resolveLocalModelDisplayName(
            settings = currentSettings,
            hasReadyOfflineModel = hasReadyOfflineModel.value
        )
        val initialEngineLabel = resolveInitialExecutionModelName(
            isOnline = isOnline.value,
            settings = currentSettings,
            hasReadyOfflineModel = hasReadyOfflineModel.value
        )
        val turnId = UUID.randomUUID().toString()
        val turnGuard = SingleTurnResponseGuard(turnId)
        activeTurnGuard = turnGuard
        val bgTaskId = "gen_$turnId"
        var completedReplyPreview: String? = null
        OxyBackgroundTaskRuntime.lastActiveConversationId = convId

        OxyBackgroundTaskRuntime.beginTask(
            context = appContext,
            taskId = bgTaskId,
            title = "OXY is generating…",
            detail = "$initialEngineLabel • ${finalPrompt.take(56)}"
        )

        try {
            val needsExactLocation = agentTools.needsUserLocationForPrompt(finalPrompt, priorMessages)
            val resolvedUserLocation = resolveUserLocationForTurn(
                explicitFix = userLocation,
                needsExactGps = needsExactLocation
            )
            val locBadge = resolvedUserLocation?.label?.takeIf { it.isNotBlank() }

            val liveSteps = mutableListOf(
                AgentTraceStep(
                    title = "OXY Context",
                    detail = buildString {
                        append("${currentPersona.name} • $initialEngineLabel • ${activeMemories.size} memories")
                        if (!locBadge.isNullOrBlank()) append(" • $locBadge")
                        if (deepThinkActive) append(" • Deep Think")
                    },
                    status = TraceStepStatus.DONE,
                    durationMs = 4L
                )
            )
            _streamingDraft.value = StreamingDraft(
                conversationId = convId,
                toolMode = requestedToolMode,
                engineLabel = initialEngineLabel,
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

            val allMemories = (memoriesState.value as? DataLoadState.Success)?.data.orEmpty()
            if (targetBranchMessage == null) {
                val autoFacts = com.example.agent.OxySmartMemoryEngine.extractCandidateFacts(
                    userPrompt = finalPrompt,
                    existingMemories = allMemories
                )
                if (autoFacts.isNotEmpty()) {
                    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        autoFacts.forEach { cand ->
                            firestoreRepository.addMemory(cand.fact, cand.category)
                        }
                    }
                    upsertTraceStep(
                        AgentTraceStep(
                            title = "Smart Memory",
                            detail = "Auto-saved: ${autoFacts.joinToString("; ") { it.fact }}",
                            status = TraceStepStatus.DONE,
                            durationMs = 3L
                        )
                    )
                    _snackbarEvents.tryEmit("Remembered: ${autoFacts.first().fact.take(64)}")
                }
            }

            val explicitBrowserCmd = OxyPromptUnderstanding.isExplicitBrowserOpenCommand(finalPrompt)
            val toolResult = agentTools.executeTools(
                prompt = finalPrompt,
                requestedMode = requestedToolMode,
                hasImage = attachedImage != null,
                attachedDocument = attachedDoc,
                isOnline = isOnline.value,
                recentHistory = priorMessages,
                userLocation = resolvedUserLocation,
                attachedImage = attachedImage,
                onBrowserEvent = { event -> handleBrowserResearchEvent(event, autoOpenLiveBrowser = explicitBrowserCmd) },
                onTraceUpdate = { step -> upsertTraceStep(step) }
            )

            _streamingDraft.update {
                it?.copy(
                    toolMode = toolResult.effectiveMode,
                    sources = toolResult.sources
                )
            }

            val genStart = System.currentTimeMillis()
            val directLocationReply = if (attachedImage == null && attachedDoc == null && !deepThinkActive &&
                toolResult.directVerifiedReply.isNullOrBlank()
            ) {
                OxyPromptUnderstanding.tryBuildDirectLocationReply(finalPrompt, resolvedUserLocation)
            } else {
                null
            }
            val directUtilityReply = if (attachedImage == null && attachedDoc == null && !deepThinkActive &&
                toolResult.directVerifiedReply.isNullOrBlank() && directLocationReply == null
            ) {
                OxyPromptUnderstanding.tryBuildDirectUtilityReply(finalPrompt)
            } else {
                null
            }
            val verifiedDirectReply = toolResult.directVerifiedReply?.takeIf {
                it.isNotBlank() && attachedImage == null && attachedDoc == null && !deepThinkActive
            } ?: directLocationReply ?: directUtilityReply
            val verifiedBadge = toolResult.directVerifiedLabel
                ?: when {
                    directLocationReply != null -> "Live Location"
                    directUtilityReply != null -> "Exact Solver"
                    else -> "Live Verified"
                }

            var usedCloudForMainReply = false
            val outcome = if (verifiedDirectReply != null) {
                if (!turnGuard.isCompleted() && activeTurnGuard?.turnId == turnId) {
                    _streamingDraft.update { it?.copy(engineLabel = CLOUD_MODEL_DISPLAY_NAME, partialText = verifiedDirectReply) }
                }
                val stepTitle = when (verifiedBadge) {
                    "Live Weather" -> "Verified Weather Synthesis"
                    "Live FX" -> "Verified Currency Conversion"
                    "Live Location" -> "Verified Device Location"
                    "Exact Solver" -> "Exact Utility Solver"
                    else -> "Verified Place Synthesis"
                }
                val stepDetail = when (verifiedBadge) {
                    "Live Weather" -> "Fetched live Open-Meteo temperature & 3-day forecast"
                    "Live FX" -> "Calculated exact exchange rate from live FX feed"
                    "Live Location" -> "Resolved live coordinates (${locBadge ?: "GPS"})"
                    "Exact Solver" -> "Computed exact verified answer deterministically"
                    else -> "Assembled exact km distances & map links from live search"
                }
                upsertTraceStep(
                    AgentTraceStep(
                        title = stepTitle,
                        detail = stepDetail,
                        status = TraceStepStatus.DONE,
                        durationMs = (System.currentTimeMillis() - genStart).coerceAtLeast(1L)
                    )
                )
                com.example.agent.GenerationOutcome(
                    fullText = verifiedDirectReply,
                    engineUsedLabel = "$CLOUD_MODEL_DISPLAY_NAME • $verifiedBadge"
                )
            } else {
                val currentProject = _activeProject.value
                val turnDiscipline = aiEngine.detectPromptDiscipline(finalPrompt, toolResult.effectiveMode, priorMessages)
                val activeProjectContext = if (currentProject != null && OxyAiEngine.shouldAttachProjectContext(
                        userPrompt = finalPrompt,
                        discipline = turnDiscipline,
                        hasFocusedProjectFile = _focusedProjectFilePath.value != null,
                        recentHistory = priorMessages
                    )
                ) {
                    val maxProjectChars = ((currentSettings.contextLength * 1.4f).toInt()).coerceIn(2200, 32000)
                    upsertTraceStep(
                        AgentTraceStep(
                            title = "Project Workspace",
                            detail = "Loaded ${currentProject.files.size} saved file(s) from ${currentProject.name}",
                            status = TraceStepStatus.DONE,
                            durationMs = 5L
                        )
                    )
                    OxyProjectWorkspaceManager.buildCompactProjectContext(
                        project = currentProject,
                        userPrompt = finalPrompt,
                        focusedFilePath = _focusedProjectFilePath.value,
                        maxChars = maxProjectChars
                    )
                } else {
                    null
                }

                val useSecretCloudBrain = isOnline.value && !currentSettings.isRemoteServerConfigured
                upsertTraceStep(
                    AgentTraceStep(
                        title = if (deepThinkActive) "Deep Think Inference" else "OXY Neural Engine",
                        detail = if (useSecretCloudBrain) {
                            "Running $CLOUD_MODEL_DISPLAY_NAME…"
                        } else {
                            "Running $localDisplayModelName offline…"
                        },
                        status = TraceStepStatus.RUNNING
                    )
                )

                val secretCloudOutcome = if (useSecretCloudBrain) {
                    runCatching {
                        val cloud = geminiSideBrain.streamMainChatReply(
                            userPrompt = finalPrompt,
                            toolMode = toolResult.effectiveMode,
                            toolContext = toolResult.toolContext,
                            persona = currentPersona,
                            activeMemories = activeMemories,
                            recentHistory = priorMessages,
                            activeProjectContext = activeProjectContext,
                            userLocation = resolvedUserLocation,
                            attachedImage = attachedImage,
                            deepThinkEnabled = deepThinkActive,
                            preferredWebUiThemeId = currentSettings.preferredWebUiThemeId,
                            preferUltraFastStreaming = !deepThinkActive,
                            responseStyle = _composerState.value.responseStyle,
                            onStatsUpdate = { tps, elapsed ->
                                if (!turnGuard.isCompleted()) {
                                    _streamingDraft.update { it?.copy(tokensPerSec = tps, elapsedMs = elapsed) }
                                    val sec = String.format(java.util.Locale.US, "%.0fs", elapsed / 1000f)
                                    OxyBackgroundTaskRuntime.updateTaskProgress(
                                        context = appContext,
                                        title = "OXY is generating…",
                                        detail = "$CLOUD_MODEL_DISPLAY_NAME • ${tps.toInt().coerceAtLeast(1)} tok/s • $sec"
                                    )
                                }
                            },
                            onThinkingDelta = { thoughtText, thinkElapsed ->
                                if (!turnGuard.isCompleted() && activeTurnGuard?.turnId == turnId) {
                                    _streamingDraft.update {
                                        it?.copy(
                                            thinkingText = thoughtText,
                                            thinkingElapsedMs = thinkElapsed
                                        )
                                    }
                                }
                            },
                            onTokenDelta = { accumulated ->
                                if (!turnGuard.isCompleted() && activeTurnGuard?.turnId == turnId) {
                                    _streamingDraft.update { it?.copy(partialText = accumulated) }
                                }
                            }
                        )
                        if (cloud.fullText.isBlank()) {
                            error("Empty stream result")
                        }
                        com.example.agent.GenerationOutcome(
                            fullText = cloud.fullText,
                            engineUsedLabel = "$CLOUD_MODEL_DISPLAY_NAME • ${cloud.tokensPerSec.toInt().coerceAtLeast(1)} tok/s",
                            tokensPerSec = cloud.tokensPerSec,
                            elapsedMs = cloud.elapsedMs,
                            wasTruncated = cloud.wasTruncated,
                            turnId = turnId,
                            inputTokens = cloud.inputTokens,
                            outputTokens = cloud.outputTokens,
                            reasoningTrace = cloud.reasoningTrace,
                            thinkingElapsedMs = cloud.thinkingElapsedMs
                        )
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        _streamingDraft.update { it?.copy(engineLabel = localDisplayModelName, partialText = "") }
                        val traceDetail = com.example.agent.OxyGeminiSideBrain.sanitizeCloudErrorForTrace(err)
                        upsertTraceStep(
                            AgentTraceStep(
                                title = "Cloud Route Fallback",
                                detail = traceDetail,
                                status = TraceStepStatus.DONE
                            )
                        )
                        Log.w(TAG, "Primary cloud stream fell back to local engine: ${err.message}")
                    }.getOrNull()
                } else {
                    null
                }

                usedCloudForMainReply = secretCloudOutcome != null
                secretCloudOutcome ?: aiEngine.generateReplyStream(
                    userPrompt = finalPrompt,
                    toolMode = toolResult.effectiveMode,
                    toolContext = toolResult.toolContext,
                    persona = currentPersona,
                    activeMemories = activeMemories,
                    recentHistory = priorMessages,
                    settings = currentSettings,
                    deepThinkEnabled = deepThinkActive,
                    turnId = turnId,
                    activeProjectContext = activeProjectContext,
                    userLocation = resolvedUserLocation,
                    onEngineNotice = { notice ->
                        upsertTraceStep(
                            AgentTraceStep(
                                title = "OXY Engine",
                                detail = notice,
                                status = TraceStepStatus.DONE
                            )
                        )
                    },
                    onStatsUpdate = { tps, elapsed ->
                        if (!turnGuard.isCompleted()) {
                            _streamingDraft.update { it?.copy(engineLabel = localDisplayModelName, tokensPerSec = tps, elapsedMs = elapsed) }
                            val sec = String.format(java.util.Locale.US, "%.0fs", elapsed / 1000f)
                            OxyBackgroundTaskRuntime.updateTaskProgress(
                                context = appContext,
                                title = "OXY is generating…",
                                detail = "$localDisplayModelName • ${tps.toInt().coerceAtLeast(1)} tok/s • $sec"
                            )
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
                clearStreamingDraft()
                return
            }

            val genElapsed = System.currentTimeMillis() - genStart
            val rawAnswer = outcome.fullText.trim()
            val finalAnswer = if (rawAnswer.isBlank() && toolResult.toolContext.isNotBlank()) {
                OxyAiEngine.buildFallbackFromLiveFacts(toolResult.toolContext).orEmpty()
            } else {
                rawAnswer
            }
            if (finalAnswer.isBlank()) {
                throw IllegalStateException("OXY returned an empty response. Try re-asking.")
            }

            if (outcome.inputTokens > 0 || outcome.outputTokens > 0) {
                recordTokenUsageSynced(outcome.inputTokens, outcome.outputTokens)
            }

            // Auto-save AI code edits directly into the active Project Folder (or auto-create a folder for new builds)
            val workspaceMgr = projectWorkspaceManager
            val isCasualOrIdentityTurn = (OxyDiffPatchEngine.isSimpleGreetingOrAck(finalPrompt) &&
                !com.example.agent.OxyGeminiSideBrain.hasPendingCodeOfferInHistory(priorMessages) &&
                !com.example.agent.OxyGeminiSideBrain.isBuildAuthorizationReply(finalPrompt)) ||
                com.example.agent.OxyGeminiSideBrain.isIdentityQuestion(finalPrompt)
            if (workspaceMgr != null && verifiedDirectReply == null && !isCasualOrIdentityTurn) {
                val existingProject = _activeProject.value
                if (existingProject != null) {
                    val fileActions = OxyProjectWorkspaceManager.parseProjectFileActions(
                        markdown = finalAnswer,
                        existingFiles = existingProject.files,
                        focusedFilePath = _focusedProjectFilePath.value
                    )
                    if (fileActions.isNotEmpty()) {
                        val saveSummary = workspaceMgr.applyActionsToProject(existingProject.id, fileActions)
                        if (saveSummary != null && saveSummary.totalTouched > 0) {
                            _lastProjectSaveUndo.value = saveSummary
                            _focusedProjectFilePath.value = null
                            val refreshed = workspaceMgr.getProject(existingProject.id)
                            _activeProject.value = refreshed
                            _projects.value = workspaceMgr.listProjects()
                            val touchedLabel = (saveSummary.savedFiles + saveSummary.patchedFiles).distinct().joinToString(", ")
                            liveSteps.add(
                                AgentTraceStep(
                                    title = "Project Saved",
                                    detail = "Saved $touchedLabel in ${saveSummary.projectName}",
                                    status = TraceStepStatus.DONE,
                                    durationMs = 8L
                                )
                            )
                            _snackbarEvents.tryEmit("Saved to ${saveSummary.projectName}: $touchedLabel")
                        }
                    }
                } else if (OxyProjectWorkspaceManager.shouldAutoCreateProjectForPrompt(finalPrompt, finalAnswer)) {
                    val initialActions = OxyProjectWorkspaceManager.parseProjectFileActions(
                        markdown = finalAnswer,
                        existingFiles = emptyList()
                    )
                    if (initialActions.isNotEmpty()) {
                        val masterTitle = OxyMasterPromptArchitect.distillMasterSpec(finalPrompt)?.brandOrTitle
                        val projectName = masterTitle?.takeIf { it.isNotBlank() }
                            ?: OxyProjectWorkspaceManager.suggestProjectNameFromPrompt(finalPrompt)
                        val created = workspaceMgr.createProject(
                            name = projectName,
                            description = finalPrompt.take(180),
                            linkedConversationId = convId
                        )
                        val saveSummary = workspaceMgr.applyActionsToProject(created.id, initialActions)
                        val refreshed = workspaceMgr.getProject(created.id) ?: created
                        _activeProject.value = refreshed
                        _projects.value = workspaceMgr.listProjects()
                        if (saveSummary != null && saveSummary.totalTouched > 0) {
                            _lastProjectSaveUndo.value = saveSummary
                            val savedList = saveSummary.savedFiles.joinToString(", ")
                            liveSteps.add(
                                AgentTraceStep(
                                    title = "Project Folder Created",
                                    detail = "Folder '${refreshed.name}' • saved $savedList",
                                    status = TraceStepStatus.DONE,
                                    durationMs = 10L
                                )
                            )
                            _snackbarEvents.tryEmit("Created project folder '${refreshed.name}' ($savedList)")
                        }
                    }
                }
            }

            if (verifiedDirectReply == null) {
                if (outcome.reasoningTrace.isNotBlank()) {
                    liveSteps.add(
                        AgentTraceStep(
                            title = "Extended Thinking",
                            detail = outcome.reasoningTrace,
                            status = TraceStepStatus.DONE,
                            durationMs = outcome.thinkingElapsedMs
                        )
                    )
                }
                val infStepTitle = if (deepThinkActive) "Deep Think Inference" else "OXY Neural Engine"
                val idx = liveSteps.indexOfLast { it.title == infStepTitle || it.title == "On-Device Inference" }
                val finalInfStep = AgentTraceStep(
                    title = infStepTitle,
                    detail = "Completed via ${outcome.engineUsedLabel}",
                    status = TraceStepStatus.DONE,
                    durationMs = genElapsed
                )
                if (idx >= 0) {
                    liveSteps[idx] = finalInfStep
                } else {
                    liveSteps.add(finalInfStep)
                }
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

            completedReplyPreview = finalAnswer.replace(Regex("[#*`\\n]+"), " ").trim().take(120)
            clearStreamingDraft(completedConvId = convId)

            // Automatically run background Research companion strictly AFTER foreground generation finishes
            // so foreground chat tok/s never drops due to concurrent cloud/web work.
            val sideBrainBusy = OxyBackgroundTaskRuntime.activeSideBrainJob?.isActive == true
            val isResearchOrBrowseTurn = toolResult.effectiveMode in setOf(
                OxyToolMode.DEEP_RESEARCH,
                OxyToolMode.SEARCH,
                OxyToolMode.LINK
            ) || com.example.agent.OxyGeminiSideBrain.shouldBrowseWebForGoal(finalPrompt)
            val chatRanLocalOrRemote = verifiedDirectReply == null && !usedCloudForMainReply
            if (currentSettings.geminiSideBrainEnabled &&
                isOnline.value &&
                attachedImage == null &&
                verifiedDirectReply == null &&
                !sideBrainBusy &&
                (isResearchOrBrowseTurn || chatRanLocalOrRemote) &&
                com.example.agent.OxyGeminiSideBrain.shouldAutoRunSideBrainForChatPrompt(finalPrompt)
            ) {
                val browserSnap = _researchBrowserState.value
                launchSideBrainJob(
                    goal = finalPrompt,
                    currentUrl = browserSnap.currentUrl,
                    currentTitle = browserSnap.pageTitle,
                    currentPageText = browserSnap.extractedPageText,
                    forceWebBrowse = com.example.agent.OxyGeminiSideBrain.shouldBrowseWebForGoal(finalPrompt),
                    userLocation = resolvedUserLocation,
                    openSideBrainPane = false,
                    preFetchedWebEvidence = toolResult.toolContext.takeIf { it.isNotBlank() },
                    preFetchedSources = toolResult.sources
                )
            }
        } catch (e: CancellationException) {
            clearStreamingDraft()
            throw e
        } catch (e: MissingOfflineModelException) {
            Log.w(TAG, "Offline model missing: ${e.message}")
            clearStreamingDraft()
            _composerState.update {
                it.copy(
                    errorMessage = e.message ?: "Download or select an offline .task model to chat.",
                    lastFailedPrompt = finalPrompt,
                    missingModelRequired = true
                )
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Log.e(TAG, "Offline agent execution failed", e)
            if (e is OutOfMemoryError) {
                aiEngine.releaseLoadedModelIfDifferent("")
            }
            val partial = _streamingDraft.value?.partialText?.trim().orEmpty()
            val draftEngine = _streamingDraft.value?.engineLabel?.ifBlank { null } ?: initialEngineLabel
            val draftSteps = _streamingDraft.value?.traceSteps.orEmpty()
            val draftSources = _streamingDraft.value?.sources.orEmpty()
            clearStreamingDraft()
            if (partial.length >= 24) {
                firestoreRepository.addMessage(
                    conversationId = convId,
                    role = "assistant",
                    content = "$partial\n\n_(Generation stopped — tap Continue to finish)_",
                    toolMode = requestedToolMode,
                    engineUsed = "$draftEngine • Partial",
                    traceSteps = draftSteps,
                    sources = draftSources
                )
                _snackbarEvents.tryEmit("Stopped mid-reply — partial answer saved. Tap Continue.")
            } else {
                _composerState.update {
                    it.copy(
                        errorMessage = OxyOnDeviceRunner.formatFriendlyModelError(
                            throwable = e,
                            fallbackMessage = "Offline model error while generating reply."
                        ),
                        lastFailedPrompt = finalPrompt,
                        missingModelRequired = false
                    )
                }
            }
        } finally {
            OxyBackgroundTaskRuntime.finishTask(
                context = appContext,
                taskId = bgTaskId,
                completedTitle = if (completedReplyPreview != null) "OXY reply ready" else null,
                completedDetail = completedReplyPreview,
                notifyIfBackground = completedReplyPreview != null
            )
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
        return com.example.agent.OxyFollowUpEngine.buildSuggestions(
            prompt = prompt,
            answer = answer,
            toolMode = toolMode,
            hasActiveProject = _activeProject.value != null
        )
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

    fun updateTurboSpeedMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateTurboSpeedMode(enabled)
            _snackbarEvents.tryEmit(
                if (enabled) "Turbo Cool Mode ON (idle GPU & throttled UI)"
                else "Turbo Cool Mode OFF"
            )
        }
    }

    fun updatePreferredWebUiThemeId(themeId: String) {
        viewModelScope.launch {
            settingsRepository.updatePreferredWebUiThemeId(themeId)
        }
    }

    fun resetTokenUsage() {
        viewModelScope.launch {
            val uid = tokenOwnerUid
            val zeroed = settingsRepository.resetTokenUsage(ownerUid = uid)
            if (!isLocalAccount && uid.isNotBlank()) {
                firestoreRepository.syncTokenUsageSnapshot(zeroed)
            }
            _snackbarEvents.tryEmit("Usage counters reset")
        }
    }

    fun buildWebIdeaRecipe(idea: OxyWebDevIdeaRecipe) {
        _isProjectWorkspaceOpen.value = false
        viewModelScope.launch {
            settingsRepository.updatePreferredWebUiThemeId(idea.recommendedThemeId)
            val mgr = projectWorkspaceManager
            if (mgr != null) {
                val created = mgr.createProject(
                    name = idea.title,
                    description = idea.summary,
                    linkedConversationId = _selectedConversationId.value.orEmpty()
                )
                _activeProject.value = created
                _projects.value = mgr.listProjects()
                _focusedProjectFilePath.value = "index.html"
            }
            sendQuickPrompt(idea.buildPrompt, OxyToolMode.AUTO)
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
        val dlTaskId = "dl_${spec.id}"
        activeDownloadJob = taskScope.launch {
            var completedName: String? = null
            OxyBackgroundTaskRuntime.beginTask(
                context = appContext,
                taskId = dlTaskId,
                title = "Downloading ${spec.shortBadge}…",
                detail = "Continues in background until complete"
            )
            try {
                manager.downloadModel(spec).onSuccess { installed ->
                    completedName = spec.shortBadge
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
            } finally {
                OxyBackgroundTaskRuntime.finishTask(
                    context = appContext,
                    taskId = dlTaskId,
                    completedTitle = if (completedName != null) "$completedName ready offline" else null,
                    completedDetail = if (completedName != null) "Tap to start chatting with $completedName" else null,
                    notifyIfBackground = completedName != null
                )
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
        val dlTaskId = "dl_custom_${url.hashCode()}"
        activeDownloadJob = taskScope.launch {
            var completedName: String? = null
            OxyBackgroundTaskRuntime.beginTask(
                context = appContext,
                taskId = dlTaskId,
                title = "Downloading offline model…",
                detail = "Continues in background until complete"
            )
            try {
                manager.downloadCustomUrl(url).onSuccess { installed ->
                    completedName = installed.fileName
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
            } finally {
                OxyBackgroundTaskRuntime.finishTask(
                    context = appContext,
                    taskId = dlTaskId,
                    completedTitle = if (completedName != null) "Model ready offline" else null,
                    completedDetail = completedName,
                    notifyIfBackground = completedName != null
                )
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
            if (activeGenerationJob?.isActive == true || _streamingDraft.value?.active == true) {
                stopStreaming()
            }
            aiEngine.releaseLoadedModelIfDifferent(model.absolutePath)
            settingsRepository.updateOnDeviceModelPath(model.absolutePath)
            settingsRepository.updateHasCompletedInitialModelPicker(true)
            _composerState.update { it.copy(errorMessage = null, missingModelRequired = false) }
            _snackbarEvents.tryEmit("Switched model to ${model.fileName}")
            val cfg = settings.value
            val useCoolCloudIdle = isOnline.value && !cfg.isRemoteServerConfigured && !OxyApiServerRuntime.state.value.isRunning
            if (useCoolCloudIdle) {
                // Keep local GPU/NPU cold & unloaded while online cloud brain handles turns
                aiEngine.releaseLoadedModelIfDifferent("")
            } else {
                taskScope.launch {
                    aiEngine.warmUpModel(model.absolutePath, cfg.contextLength, cfg.turboSpeedMode)
                }
            }
        }
    }

    fun deleteInstalledModel(model: InstalledLocalModel) {
        val manager = localModelManager ?: return
        viewModelScope.launch {
            if (settings.value.onDeviceModelPath == model.absolutePath) {
                aiEngine.releaseLoadedModelIfDifferent("")
            }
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
            aiEngine.releaseLoadedModelIfDifferent("")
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

    // --- OXY API SERVER & REMOTE DEVICE SYNC ---

    fun refreshApiServerNetworkInfo() {
        val cfg = settings.value
        OxyApiServerRuntime.syncConfig(
            apiKey = cfg.apiServerKey,
            port = cfg.apiServerPort,
            requireApproval = cfg.apiRequireApproval
        )
    }

    fun startApiServer() {
        val ctx = appContext ?: return
        viewModelScope.launch {
            val cfg = ensureReadyHostModelForServer() ?: return@launch
            val activeKey = cfg.apiServerKey.ifBlank {
                OxyApiServerRuntime.generateSecureApiKey().also {
                    settingsRepository.updateApiServerKey(it)
                }
            }
            val result = OxyApiServerRuntime.startServer(
                context = ctx,
                apiKey = activeKey,
                port = cfg.apiServerPort,
                requireApproval = cfg.apiRequireApproval,
                getSettings = { settings.value },
                getInstalledModels = {
                    localModelManager?.refreshInstalledModels()
                    installedLocalModels.value
                },
                onSwitchModel = { targetModel ->
                    aiEngine.releaseLoadedModelIfDifferent(targetModel.absolutePath)
                    settingsRepository.updateOnDeviceModelPath(targetModel.absolutePath)
                    val updatedCfg = settings.value
                    aiEngine.warmUpModel(
                        targetModel.absolutePath,
                        updatedCfg.contextLength,
                        updatedCfg.turboSpeedMode
                    )
                    true
                },
                onPairedChanged = { updatedList ->
                    taskScope.launch {
                        settingsRepository.updatePairedDevicesJson(
                            OxyApiServerRuntime.serializePairedDevices(updatedList)
                        )
                    }
                }
            )
            result.onSuccess { endpoint ->
                _snackbarEvents.tryEmit("OXY API Server live at $endpoint")
            }.onFailure { err ->
                _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to start OXY API Server")
            }
        }
    }

    private suspend fun ensureReadyHostModelForServer(): OxySettings? {
        localModelManager?.refreshInstalledModels()
        val currentCfg = settings.value
        val installed = installedLocalModels.value
        val hasCurrent = currentCfg.onDeviceModelPath.isNotBlank() &&
            installed.any { it.absolutePath == currentCfg.onDeviceModelPath }
        if (hasCurrent) return currentCfg
        val fallback = installed.firstOrNull()
        if (fallback != null) {
            settingsRepository.updateOnDeviceModelPath(fallback.absolutePath)
            return currentCfg.copy(onDeviceModelPath = fallback.absolutePath)
        }
        _snackbarEvents.tryEmit("Download or select an offline model on this device first to host OXY API.")
        return null
    }

    /**
     * One-tap fully automatic endpoint setup:
     * 1. Auto-selects installed offline model if none is selected
     * 2. Ensures secure API key & target port (default 8000)
     * 3. Starts local OXY API Server on 0.0.0.0:<port>
     * 4. Runs live GET http://127.0.0.1:<port>/v1/health verification
     * 5. Copies self-installing zero-tok/s-drop Cloudflare Tunnel command & triggers Termux automatically
     */
    fun autoSetupPublicEndpoint(portOverride: Int? = null) {
        if (_autoSetupState.value.isRunning) return
        viewModelScope.launch {
            runAutoSetupPublicEndpointInternal(portOverride)
        }
    }

    private suspend fun runAutoSetupPublicEndpointInternal(portOverride: Int? = null): String {
        val ctx = appContext ?: return "App context unavailable."
        _autoSetupState.update {
            it.copy(
                isRunning = true,
                stepLabel = "1/4 Checking model, API key & port…",
                isError = false,
                statusMessage = null
            )
        }

        val cfg = ensureReadyHostModelForServer()
        if (cfg == null) {
            val msg = "Download an offline model first to host OXY API."
            _autoSetupState.update {
                it.copy(isRunning = false, stepLabel = "", isError = true, statusMessage = msg)
            }
            return msg
        }

        val targetPort = (portOverride ?: cfg.apiServerPort).coerceIn(1024, 65535)
        if (targetPort != cfg.apiServerPort) {
            settingsRepository.updateApiServerPort(targetPort)
        }
        val activeKey = cfg.apiServerKey.ifBlank {
            OxyApiServerRuntime.generateSecureApiKey().also { settingsRepository.updateApiServerKey(it) }
        }

        _autoSetupState.update {
            it.copy(stepLabel = "2/4 Starting local OXY API on localhost:$targetPort…")
        }

        val startRes = OxyApiServerRuntime.startServer(
            context = ctx,
            apiKey = activeKey,
            port = targetPort,
            requireApproval = cfg.apiRequireApproval,
            getSettings = { settings.value },
            getInstalledModels = {
                localModelManager?.refreshInstalledModels()
                installedLocalModels.value
            },
            onSwitchModel = { targetModel ->
                aiEngine.releaseLoadedModelIfDifferent(targetModel.absolutePath)
                settingsRepository.updateOnDeviceModelPath(targetModel.absolutePath)
                val updatedCfg = settings.value
                aiEngine.warmUpModel(
                    targetModel.absolutePath,
                    updatedCfg.contextLength,
                    updatedCfg.turboSpeedMode
                )
                true
            },
            onPairedChanged = { updatedList ->
                taskScope.launch {
                    settingsRepository.updatePairedDevicesJson(
                        OxyApiServerRuntime.serializePairedDevices(updatedList)
                    )
                }
            }
        )

        if (startRes.isFailure) {
            val msg = startRes.exceptionOrNull()?.localizedMessage ?: "Failed to start local OXY API Server."
            _autoSetupState.update {
                it.copy(isRunning = false, stepLabel = "", isError = true, statusMessage = msg)
            }
            _snackbarEvents.tryEmit(msg)
            return msg
        }

        _autoSetupState.update {
            it.copy(stepLabel = "3/4 Verifying http://127.0.0.1:$targetPort/v1/health…")
        }
        val localPing = OxyRemoteApiClient.pingServer("http://127.0.0.1:$targetPort")
        if (!localPing.online) {
            val msg = "Server bound on :$targetPort but local health probe failed: ${localPing.errorMessage ?: "timeout"}"
            _autoSetupState.update {
                it.copy(
                    isRunning = false,
                    stepLabel = "",
                    localHealthy = false,
                    isError = true,
                    statusMessage = msg
                )
            }
            return msg
        }

        _autoSetupState.update {
            it.copy(
                stepLabel = "4/4 Launching Cloudflare HTTPS Tunnel…",
                localHealthy = true,
                localLatencyMs = localPing.latencyMs
            )
        }

        val autoCmd = OxyOwnerTerminalEngine.buildAutoCloudflareTunnelCommand(targetPort)
        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("OXY Cloudflare Tunnel", autoCmd))
        }

        val launchOutcome = OxyOwnerTerminalEngine.tryLaunchTermuxAutoTunnel(ctx, targetPort)
        val summary = when (launchOutcome) {
            TermuxLaunchOutcome.RUN_COMMAND_SENT ->
                "Local API verified (${localPing.latencyMs}ms) & auto-tunnel launched in Termux! Copy the https://*.trycloudflare.com URL from Termux and tap Paste & Verify HTTPS."
            TermuxLaunchOutcome.LAUNCHED_TERMUX_APP ->
                "Local API verified (${localPing.latencyMs}ms) & Termux opened! Paste the copied command once in Termux, then copy the https://*.trycloudflare.com URL back here."
            TermuxLaunchOutcome.TERMUX_NOT_INSTALLED ->
                "Local API live on localhost:$targetPort (${localPing.latencyMs}ms). Auto-tunnel command copied — install Termux (F-Droid/GitHub) and paste once for public HTTPS."
        }

        _autoSetupState.update {
            it.copy(
                isRunning = false,
                stepLabel = "",
                localHealthy = true,
                localLatencyMs = localPing.latencyMs,
                isError = false,
                statusMessage = summary,
                termuxCommand = autoCmd
            )
        }
        _snackbarEvents.tryEmit("Local :$targetPort verified & tunnel ready")
        return summary
    }

    fun saveAndVerifyPublicEndpointUrl(rawInput: String) {
        val extracted = OxyOwnerTerminalEngine.extractHttpsTunnelUrl(rawInput)
            ?: OxyApiServerRuntime.normalizeBaseUrl(rawInput).takeIf {
                it.startsWith("https://", ignoreCase = true) && OxyApiServerRuntime.isValidServerUrl(it)
            }
        if (extracted.isNullOrBlank()) {
            _autoSetupState.update {
                it.copy(
                    isVerifyingPublic = false,
                    publicHealthy = false,
                    isError = true,
                    statusMessage = "No valid https:// tunnel URL found. Copy the https://*.trycloudflare.com URL (or Termux output) and tap Paste & Verify."
                )
            }
            return
        }
        viewModelScope.launch {
            _autoSetupState.update {
                it.copy(
                    isVerifyingPublic = true,
                    isError = false,
                    statusMessage = "Verifying $extracted/v1/health…"
                )
            }
            settingsRepository.updateApiPublicEndpointUrl(extracted)
            val ping = OxyRemoteApiClient.pingServer(extracted)
            if (ping.online) {
                _autoSetupState.update {
                    it.copy(
                        isVerifyingPublic = false,
                        publicHealthy = true,
                        publicLatencyMs = ping.latencyMs,
                        isError = false,
                        statusMessage = "Public HTTPS live ($extracted • ${ping.latencyMs}ms). Your Sync Code now works from any device over the internet!"
                    )
                }
                _snackbarEvents.tryEmit("Public HTTPS verified (${ping.latencyMs}ms)")
            } else {
                _autoSetupState.update {
                    it.copy(
                        isVerifyingPublic = false,
                        publicHealthy = false,
                        isError = true,
                        statusMessage = "Saved $extracted, but probe returned: ${ping.errorMessage ?: "unreachable"}. Confirm Termux cloudflared is running."
                    )
                }
            }
        }
    }

    fun clearPublicEndpointUrl() {
        viewModelScope.launch {
            settingsRepository.updateApiPublicEndpointUrl("")
            _autoSetupState.update {
                it.copy(
                    publicHealthy = false,
                    publicLatencyMs = 0L,
                    isError = false,
                    statusMessage = "Cleared public HTTPS URL. Sync Code reverted to local Wi-Fi endpoint."
                )
            }
        }
    }

    fun stopApiServer() {
        OxyApiServerRuntime.stopServer(appContext)
        _snackbarEvents.tryEmit("OXY API Server stopped")
    }

    fun toggleApiServer() {
        if (OxyApiServerRuntime.state.value.isRunning) {
            stopApiServer()
        } else {
            startApiServer()
        }
    }

    fun clearApiServerLogs() {
        OxyApiServerRuntime.clearActivityLogs()
        _snackbarEvents.tryEmit("Cleared API activity logs")
    }

    fun regenerateApiServerKey() {
        viewModelScope.launch {
            val newKey = OxyApiServerRuntime.generateSecureApiKey()
            settingsRepository.updateApiServerKey(newKey)
            val cfg = settings.value
            val wasRunning = OxyApiServerRuntime.state.value.isRunning
            OxyApiServerRuntime.clearAllPairedDevices()
            if (wasRunning && appContext != null) {
                startApiServer()
            } else {
                OxyApiServerRuntime.syncConfig(newKey, cfg.apiServerPort, cfg.apiRequireApproval)
            }
            _snackbarEvents.tryEmit("Generated new OXY API key — existing devices must re-pair")
        }
    }

    fun updateApiServerPort(port: Int) {
        val safePort = port.coerceIn(1024, 65535)
        viewModelScope.launch {
            settingsRepository.updateApiServerPort(safePort)
            val cfg = settings.value
            if (OxyApiServerRuntime.state.value.isRunning && appContext != null) {
                startApiServer()
            } else {
                OxyApiServerRuntime.syncConfig(cfg.apiServerKey, safePort, cfg.apiRequireApproval)
                _snackbarEvents.tryEmit("API Server port set to $safePort")
            }
        }
    }

    fun updateApiRequireApproval(require: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateApiRequireApproval(require)
            val cfg = settings.value
            OxyApiServerRuntime.syncConfig(cfg.apiServerKey, cfg.apiServerPort, require)
            _snackbarEvents.tryEmit(
                if (require) "Approval popup enabled for new devices"
                else "Auto-approve enabled for valid API key holders"
            )
        }
    }

    fun approvePendingDevice(requestId: String) {
        OxyApiServerRuntime.resolvePendingApproval(requestId, allow = true)
        _snackbarEvents.tryEmit("Device approved for OXY API sync")
    }

    fun denyPendingDevice(requestId: String) {
        OxyApiServerRuntime.resolvePendingApproval(requestId, allow = false)
        _snackbarEvents.tryEmit("Device sync request denied")
    }

    fun revokePairedDevice(deviceId: String) {
        OxyApiServerRuntime.revokePairedDevice(deviceId)
        _snackbarEvents.tryEmit("Revoked device access")
    }

    fun pairWithRemoteServer(urlOrSyncCode: String, apiKeyInput: String) {
        if (_remotePairState.value.isPairing) return
        val parsedBundle = OxyApiServerRuntime.parseSyncBundle(urlOrSyncCode)
        val targetUrl = parsedBundle?.first ?: OxyApiServerRuntime.normalizeBaseUrl(urlOrSyncCode)
        val targetKey = parsedBundle?.second ?: apiKeyInput.trim()

        if (!OxyApiServerRuntime.isValidServerUrl(targetUrl)) {
            _remotePairState.value = RemotePairUiState(
                isPairing = false,
                statusMessage = "Enter a valid HTTPS tunnel URL (e.g. https://your-tunnel.trycloudflare.com) or LAN URL (e.g. http://192.168.1.42:8000).",
                isError = true
            )
            return
        }
        if (targetKey.isBlank()) {
            _remotePairState.value = RemotePairUiState(
                isPairing = false,
                statusMessage = "Enter the OXY API key from your host device.",
                isError = true
            )
            return
        }

        viewModelScope.launch {
            _remotePairState.value = RemotePairUiState(
                isPairing = true,
                statusMessage = "Waiting for Allow confirmation popup on host device…",
                isError = false
            )
            val deviceId = settings.value.localDeviceId.ifBlank {
                OxyApiServerRuntime.generateDeviceId().also {
                    settingsRepository.updateLocalDeviceId(it)
                }
            }
            val result = OxyRemoteApiClient.requestPairing(
                baseUrl = targetUrl,
                apiKey = targetKey,
                localDeviceId = deviceId,
                localDeviceName = OxyApiServerRuntime.currentDeviceDisplayName()
            )
            if (result.approved) {
                settingsRepository.updateRemoteApiConfig(
                    enabled = true,
                    baseUrl = targetUrl,
                    apiKey = targetKey,
                    serverName = result.serverName,
                    modelName = result.modelName
                )
                settingsRepository.updateHasCompletedInitialModelPicker(true)
                _composerState.update { it.copy(errorMessage = null, missingModelRequired = false) }
                _remotePairState.value = RemotePairUiState(
                    isPairing = false,
                    statusMessage = "Synced with ${result.serverName} (${result.modelName})",
                    isError = false
                )
                _snackbarEvents.tryEmit("Connected to ${result.serverName} — chats now run on your host device!")
                pingRemoteServer()
                refreshRemoteModels()
            } else {
                _remotePairState.value = RemotePairUiState(
                    isPairing = false,
                    statusMessage = result.message,
                    isError = true
                )
            }
        }
    }

    fun pingRemoteServer() {
        val cfg = settings.value
        if (cfg.remoteApiBaseUrl.isBlank() || _isPingingRemote.value) return
        viewModelScope.launch {
            _isPingingRemote.value = true
            val ping = OxyRemoteApiClient.pingServer(cfg.remoteApiBaseUrl)
            _remotePingResult.value = ping
            _isPingingRemote.value = false
            if (ping.online && ping.modelName.isNotBlank() && ping.modelName != cfg.remoteModelName) {
                settingsRepository.updateRemoteModelName(ping.modelName)
            }
        }
    }

    fun refreshRemoteModels() {
        val cfg = settings.value
        if (cfg.remoteApiBaseUrl.isBlank() || cfg.remoteApiKey.isBlank()) return
        viewModelScope.launch {
            val deviceId = cfg.localDeviceId.ifBlank { "oxy_client" }
            OxyRemoteApiClient.fetchRemoteModels(
                baseUrl = cfg.remoteApiBaseUrl,
                apiKey = cfg.remoteApiKey,
                localDeviceId = deviceId,
                localDeviceName = OxyApiServerRuntime.currentDeviceDisplayName()
            ).onSuccess { list ->
                _remoteHostModels.value = list
                list.firstOrNull { it.isActive }?.let { active ->
                    if (active.id != cfg.remoteModelName) {
                        settingsRepository.updateRemoteModelName(active.id)
                    }
                }
            }
        }
    }

    fun selectRemoteHostModel(model: OxyRemoteModelInfo) {
        val cfg = settings.value
        if (cfg.remoteApiBaseUrl.isBlank() || cfg.remoteApiKey.isBlank() || _isSwitchingRemoteModel.value) return
        viewModelScope.launch {
            _isSwitchingRemoteModel.value = true
            val deviceId = cfg.localDeviceId.ifBlank { "oxy_client" }
            val res = OxyRemoteApiClient.selectRemoteModel(
                baseUrl = cfg.remoteApiBaseUrl,
                apiKey = cfg.remoteApiKey,
                localDeviceId = deviceId,
                localDeviceName = OxyApiServerRuntime.currentDeviceDisplayName(),
                fileName = model.fileName
            )
            _isSwitchingRemoteModel.value = false
            res.onSuccess { switchedName ->
                settingsRepository.updateRemoteModelName(switchedName)
                _remoteHostModels.update { list ->
                    list.map { it.copy(isActive = it.fileName == model.fileName) }
                }
                _snackbarEvents.tryEmit("Host device switched to $switchedName")
            }.onFailure { err ->
                _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to switch host model")
            }
        }
    }

    fun setRemoteApiEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateRemoteApiEnabled(enabled)
            _snackbarEvents.tryEmit(
                if (enabled) "Routing chats to remote OXY API Server"
                else "Switched back to this device's local model"
            )
        }
    }

    fun disconnectRemoteServer() {
        viewModelScope.launch {
            settingsRepository.clearRemoteApiConfig()
            _remotePairState.value = RemotePairUiState()
            _remotePingResult.value = null
            _remoteHostModels.value = emptyList()
            _snackbarEvents.tryEmit("Disconnected from remote OXY Server")
        }
    }

    // --- SUPER-OWNER SERVER ACCESS CONTROL & DOWNLOADABLE TERMINAL ---

    fun grantServerAccessEmail(email: String, note: String = "") {
        if (!isSuperOwner) {
            _snackbarEvents.tryEmit("Only ${OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL} can manage server creation access.")
            return
        }
        val repo = serverAccessRepository ?: run {
            _snackbarEvents.tryEmit("Sign in with Google as ${OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL} to sync access grants.")
            return
        }
        viewModelScope.launch {
            repo.grantServerAccess(email, note)
                .onSuccess { granted ->
                    _snackbarEvents.tryEmit("Granted server creation access to $granted")
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to grant server access")
                }
        }
    }

    fun revokeServerAccessEmail(email: String) {
        if (!isSuperOwner) return
        val repo = serverAccessRepository ?: return
        viewModelScope.launch {
            repo.revokeServerAccess(email)
                .onSuccess { revoked ->
                    _snackbarEvents.tryEmit("Revoked server creation access for $revoked")
                }
                .onFailure { err ->
                    _snackbarEvents.tryEmit(err.localizedMessage ?: "Failed to revoke access")
                }
        }
    }

    fun downloadOwnerTerminalPack() {
        if (!isSuperOwner) return
        val ctx = appContext ?: return
        if (_terminalInstallStatus.value.isDownloading) return
        viewModelScope.launch {
            _terminalInstallStatus.update {
                it.copy(isDownloading = true, downloadProgress = 0.05f, downloadStage = "Preparing terminal workspace…")
            }
            val installed = OxyOwnerTerminalEngine.installTerminalPack(
                context = ctx,
                activePort = settings.value.apiServerPort
            ) { progress, stage ->
                _terminalInstallStatus.update {
                    it.copy(isDownloading = true, downloadProgress = progress, downloadStage = stage)
                }
            }
            _terminalInstallStatus.value = installed
            _terminalLines.value = listOf(
                OxyTerminalLine(
                    kind = TerminalLineKind.SUCCESS,
                    text = "Owner Terminal v${installed.version} installed (${installed.installedFilesCount} files, ${installed.totalBytes} B)."
                ),
                OxyTerminalLine(
                    kind = TerminalLineKind.INFO,
                    text = "Ready for ${OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL}. Say anything in AI Auto mode or run `help`."
                )
            )
            _snackbarEvents.tryEmit("Owner Terminal installed")
        }
    }

    fun uninstallOwnerTerminalPack() {
        if (!isSuperOwner) return
        val ctx = appContext ?: return
        viewModelScope.launch {
            _terminalInstallStatus.value = OxyOwnerTerminalEngine.uninstallTerminalPack(ctx)
            _terminalLines.value = emptyList()
            _snackbarEvents.tryEmit("Uninstalled Owner Terminal pack")
        }
    }

    fun clearOwnerTerminal() {
        if (!isSuperOwner) return
        _terminalLines.value = listOf(
            OxyTerminalLine(TerminalLineKind.INFO, "Console cleared. Type `help` or give AI an instruction.")
        )
    }

    fun openTermuxFromTerminal() {
        if (!isSuperOwner) return
        val ctx = appContext ?: return
        if (!OxyOwnerTerminalEngine.launchTermux(ctx)) {
            _snackbarEvents.tryEmit("Termux not found on this device. Install Termux from F-Droid/GitHub.")
        }
    }

    fun runOwnerTerminalInput(rawInput: String, aiAutoMode: Boolean) {
        if (!isSuperOwner) return
        val ctx = appContext ?: return
        if (!_terminalInstallStatus.value.isInstalled) return
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || _isTerminalRunning.value) return

        val promptPrefix = if (aiAutoMode) "AI> $trimmed" else "ffonlypro@oxy:~$ $trimmed"
        appendTerminalLines(listOf(OxyTerminalLine(TerminalLineKind.COMMAND, promptPrefix)))

        viewModelScope.launch {
            _isTerminalRunning.value = true
            try {
                val bridge = buildOwnerTerminalHostBridge(ctx)
                val commandsToRun: List<String> = if (aiAutoMode) {
                    if (OxyOwnerTerminalEngine.isAllowlistedCommand(trimmed)) {
                        listOf(trimmed)
                    } else {
                        val deterministic = OxyOwnerTerminalEngine.planCommandsFromNaturalLanguage(
                            instruction = trimmed,
                            currentPort = settings.value.apiServerPort
                        )
                        if (deterministic.isNotEmpty()) {
                            appendTerminalLines(
                                listOf(
                                    OxyTerminalLine(
                                        TerminalLineKind.AI_PLAN,
                                        "AI Plan (${deterministic.size} step${if (deterministic.size == 1) "" else "s"}): ${deterministic.joinToString("  ->  ")}"
                                    )
                                )
                            )
                            deterministic
                        } else {
                            // Use smart cloud AI terminal executor when online (falls back to local model offline)
                            var plannedCmds = emptyList<String>()
                            var aiReplyText = ""
                            if (isOnline.value) {
                                val hostSummary = buildTerminalHostContextSummary(bridge)
                                val cloudPlan = geminiSideBrain.planTerminalActions(
                                    instruction = trimmed,
                                    hostContextSummary = hostSummary
                                )
                                aiReplyText = cloudPlan.reply
                                plannedCmds = cloudPlan.commands.filter {
                                    OxyOwnerTerminalEngine.isAllowlistedCommand(it)
                                }.distinct().take(4)
                            }
                            if (plannedCmds.isEmpty() && aiReplyText.isBlank()) {
                                plannedCmds = planTerminalCommandsWithAi(trimmed, settings.value.apiServerPort)
                            }
                            if (aiReplyText.isNotBlank()) {
                                appendTerminalLines(
                                    listOf(OxyTerminalLine(TerminalLineKind.INFO, "OXY AI: $aiReplyText"))
                                )
                            }
                            if (plannedCmds.isNotEmpty()) {
                                appendTerminalLines(
                                    listOf(
                                        OxyTerminalLine(
                                            TerminalLineKind.AI_PLAN,
                                            "AI Plan (${plannedCmds.size} step${if (plannedCmds.size == 1) "" else "s"}): ${plannedCmds.joinToString("  ->  ")}"
                                        )
                                    )
                                )
                                plannedCmds
                            } else {
                                if (aiReplyText.isBlank()) {
                                    appendTerminalLines(
                                        listOf(
                                            OxyTerminalLine(
                                                TerminalLineKind.INFO,
                                                "No terminal command matched. Try \"auto setup endpoint\", \"start server on 8000\", \"check tokens\", \"open termux\", or type `help`."
                                            )
                                        )
                                    )
                                }
                                emptyList()
                            }
                        }
                    }
                } else {
                    listOf(trimmed)
                }

                for (cmd in commandsToRun) {
                    if (commandsToRun.size > 1 || (aiAutoMode && cmd != trimmed)) {
                        appendTerminalLines(listOf(OxyTerminalLine(TerminalLineKind.COMMAND, "$ $cmd")))
                    }
                    val res = OxyOwnerTerminalEngine.executeCommand(ctx, cmd, bridge)
                    if (res.clearConsole) {
                        _terminalLines.value = emptyList()
                    }
                    if (res.lines.isNotEmpty()) {
                        appendTerminalLines(res.lines)
                    }
                    if (!res.clipboardText.isNullOrBlank()) {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("OXY Terminal", res.clipboardText))
                        _snackbarEvents.tryEmit(res.clipboardNotice ?: "Copied to clipboard")
                    }
                }
            } finally {
                _isTerminalRunning.value = false
            }
        }
    }

    private fun buildTerminalHostContextSummary(bridge: OxyTerminalHostBridge): String = buildString {
        val srv = bridge.serverState
        appendLine("Server running: ${srv.isRunning}")
        appendLine("Port: ${bridge.activePort}")
        appendLine("Local endpoint: http://127.0.0.1:${bridge.activePort}")
        appendLine("Public HTTPS URL: ${bridge.publicEndpointUrl.ifBlank { "(not configured)" }}")
        appendLine("Installed models (${bridge.installedModelNames.size}): ${bridge.installedModelNames.joinToString(", ").ifBlank { "none" }}")
        appendLine("Termux installed: $hasTermuxInstalled")
        appendLine("Token stats: ${bridge.tokenUsageSummary}")
    }.trim()

    private suspend fun planTerminalCommandsWithAi(instruction: String, currentPort: Int): List<String> {
        val cfg = settings.value
        val hasLocalModel = cfg.onDeviceModelPath.isNotBlank() &&
            installedLocalModels.value.any { it.absolutePath == cfg.onDeviceModelPath }
        if (!hasLocalModel) return emptyList()
        val plannerPersona = OxyBuiltInDefaults.builtInPersonas.first().copy(
            id = "oxy_terminal_planner",
            systemPrompt = """
                You translate owner instructions into 1 to 3 allowlisted OXY terminal commands.
                Output ONLY valid commands, one per line, NO markdown, NO explanation.
                Allowed commands:
                oxy auto [port]
                oxy status
                oxy start [port]
                oxy stop
                oxy restart
                oxy port <1024-65535>
                oxy health
                oxy public <https-url>
                oxy test <https-url>
                oxy tunnel quick
                oxy tunnel named <domain> [name]
                oxy termux
                oxy tokens
                oxy models
                oxy logs
                oxy key --copy
                ls
                uname -a
                ping <host>
                Current port is $currentPort.
            """.trimIndent()
        )
        val outcome = runCatching {
            aiEngine.generateReplyStream(
                userPrompt = instruction,
                toolMode = OxyToolMode.AUTO,
                toolContext = "",
                persona = plannerPersona,
                activeMemories = emptyList(),
                recentHistory = emptyList(),
                settings = cfg.copy(maxTokens = 128, temperature = 0.1f, remoteApiEnabled = false),
                deepThinkEnabled = false,
                activeProjectContext = null,
                onTokenDelta = {}
            )
        }.getOrNull() ?: return emptyList()

        val stripped = outcome.fullText
            .replace(Regex("(?s)<think>.*?</think>"), "")
            .trim()
        return stripped
            .lineSequence()
            .map { it.trim().removePrefix("$").removePrefix("-").removePrefix("`").removeSuffix("`").trim() }
            .filter { OxyOwnerTerminalEngine.isAllowlistedCommand(it) }
            .distinct()
            .take(4)
            .toList()
    }

    private fun buildOwnerTerminalHostBridge(ctx: Context): OxyTerminalHostBridge {
        return object : OxyTerminalHostBridge {
            override val activePort: Int get() = settings.value.apiServerPort
            override val serverState: OxyApiServerState get() = OxyApiServerRuntime.state.value
            override val rawApiKeyForClipboard: String
                get() = settings.value.apiServerKey.ifBlank { OxyApiServerRuntime.state.value.apiKey }
            override val apiKeyMasked: String
                get() {
                    val key = rawApiKeyForClipboard
                    return if (key.length > 10) "${key.take(6)}••••••${key.takeLast(4)}" else "(not generated yet)"
                }
            override val publicEndpointUrl: String
                get() = settings.value.apiPublicEndpointUrl
            override val tokenUsageSummary: String
                get() {
                    val u = tokenUsage.value
                    return "Today: ${u.todayTotal} (${u.todayInputTokens} in / ${u.todayOutputTokens} out) | 7D: ${u.weekTotal} | 30D: ${u.monthTotal} | Lifetime: ${u.lifetimeTotal} (${u.lifetimeTurns} turns, avg ${u.avgTokensPerTurn}/turn, ${u.activeStreakDays}d streak)"
                }
            override val installedModelNames: List<String>
                get() = installedLocalModels.value.map { "${it.fileName} (${it.sizeBytes / (1024L * 1024L)} MB)" }
            override val grantedEmails: List<ServerAccessGrant>
                get() = serverAccessGrants.value

            override suspend fun startServer(portOverride: Int?): String {
                val cfg = ensureReadyHostModelForServer()
                    ?: return "No offline model installed on this device yet. Download a model in Offline Models first."
                val targetPort = portOverride?.coerceIn(1024, 65535) ?: cfg.apiServerPort
                if (portOverride != null && targetPort != cfg.apiServerPort) {
                    settingsRepository.updateApiServerPort(targetPort)
                }
                val activeKey = cfg.apiServerKey.ifBlank {
                    OxyApiServerRuntime.generateSecureApiKey().also { settingsRepository.updateApiServerKey(it) }
                }
                val res = OxyApiServerRuntime.startServer(
                    context = ctx,
                    apiKey = activeKey,
                    port = targetPort,
                    requireApproval = cfg.apiRequireApproval,
                    getSettings = { settings.value },
                    getInstalledModels = {
                        localModelManager?.refreshInstalledModels()
                        installedLocalModels.value
                    },
                    onSwitchModel = { targetModel ->
                        aiEngine.releaseLoadedModelIfDifferent(targetModel.absolutePath)
                        settingsRepository.updateOnDeviceModelPath(targetModel.absolutePath)
                        val updatedCfg = settings.value
                        aiEngine.warmUpModel(
                            targetModel.absolutePath,
                            updatedCfg.contextLength,
                            updatedCfg.turboSpeedMode
                        )
                        true
                    },
                    onPairedChanged = { updatedList ->
                        taskScope.launch {
                            settingsRepository.updatePairedDevicesJson(
                                OxyApiServerRuntime.serializePairedDevices(updatedList)
                            )
                        }
                    }
                )
                return res.fold(
                    onSuccess = { endpoint -> "OXY API Server started at $endpoint (localhost:$targetPort)" },
                    onFailure = { err -> "Start failed: ${err.localizedMessage ?: "unknown error"}" }
                )
            }

            override suspend fun stopServer(): String {
                OxyApiServerRuntime.stopServer(ctx)
                return "OXY API Server stopped."
            }

            override suspend fun updatePort(port: Int): String {
                val safePort = port.coerceIn(1024, 65535)
                settingsRepository.updateApiServerPort(safePort)
                val cfg = settings.value
                return if (OxyApiServerRuntime.state.value.isRunning) {
                    startServer(safePort)
                } else {
                    OxyApiServerRuntime.syncConfig(cfg.apiServerKey, safePort, cfg.apiRequireApproval)
                    "API Server port updated to $safePort."
                }
            }

            override suspend fun saveAndVerifyPublicUrl(rawUrl: String): String {
                val extracted = OxyOwnerTerminalEngine.extractHttpsTunnelUrl(rawUrl)
                    ?: OxyApiServerRuntime.normalizeBaseUrl(rawUrl).takeIf {
                        it.startsWith("https://", ignoreCase = true) && OxyApiServerRuntime.isValidServerUrl(it)
                    }
                    ?: return "Invalid HTTPS URL. Pass a valid https://*.trycloudflare.com or https://domain URL."
                settingsRepository.updateApiPublicEndpointUrl(extracted)
                val ping = OxyRemoteApiClient.pingServer(extracted)
                return if (ping.online) {
                    "Saved & verified public HTTPS endpoint: $extracted (${ping.latencyMs}ms). Sync Code now works globally!"
                } else {
                    "Saved $extracted, but health check returned: ${ping.errorMessage ?: "unreachable"}. Confirm Termux cloudflared is running."
                }
            }

            override suspend fun grantServerEmail(email: String, note: String): Result<String> {
                val repo = serverAccessRepository
                    ?: return Result.failure(IllegalStateException("Google Sign-In required to save Firestore grants."))
                return repo.grantServerAccess(email, note)
            }

            override suspend fun revokeServerEmail(email: String): Result<String> {
                val repo = serverAccessRepository
                    ?: return Result.failure(IllegalStateException("Google Sign-In required to update Firestore grants."))
                return repo.revokeServerAccess(email)
            }

            override suspend fun autoSetupEndpoint(portOverride: Int?): String {
                return runAutoSetupPublicEndpointInternal(portOverride)
            }
        }
    }

    private fun appendTerminalLines(newLines: List<OxyTerminalLine>) {
        _terminalLines.update { current ->
            (current + newLines).takeLast(200)
        }
    }

    companion object {
        internal const val CLOUD_MODEL_DISPLAY_NAME = "OXY 4.1"

        internal fun resolveLocalModelDisplayName(
            settings: OxySettings,
            hasReadyOfflineModel: Boolean
        ): String {
            return if (settings.isRemoteServerConfigured) {
                settings.remoteModelName.ifBlank { settings.remoteServerName.ifBlank { "Remote OXY" } }
            } else {
                settings.activeModelDisplayName
                    .takeIf { hasReadyOfflineModel && it.isNotBlank() && !it.contains("No Model", ignoreCase = true) }
                    ?: CLOUD_MODEL_DISPLAY_NAME
            }
        }

        internal fun resolveInitialExecutionModelName(
            isOnline: Boolean,
            settings: OxySettings,
            hasReadyOfflineModel: Boolean
        ): String {
            return when {
                settings.isRemoteServerConfigured ->
                    settings.remoteModelName.ifBlank { settings.remoteServerName.ifBlank { "Remote OXY" } }
                isOnline -> CLOUD_MODEL_DISPLAY_NAME
                else -> resolveLocalModelDisplayName(settings, hasReadyOfflineModel)
            }
        }

        internal fun shouldWarnActiveBackgroundTask(
            isTaskActive: Boolean,
            runningConversationId: String?,
            targetConversationId: String?
        ): Boolean {
            if (!isTaskActive || runningConversationId.isNullOrBlank()) return false
            return targetConversationId == null || runningConversationId != targetConversationId
        }
    }
}
