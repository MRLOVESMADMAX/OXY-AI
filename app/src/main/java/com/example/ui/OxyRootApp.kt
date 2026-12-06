package com.example.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.agent.OxyAiEngine
import com.example.agent.OxyLocalModelManager
import com.example.agent.OxyMediaCache
import com.example.agent.OxyOnDeviceRunner
import com.example.agent.OxyProjectWorkspaceManager
import com.example.agent.OxyTtsController
import com.example.core.OxyBackgroundTaskRuntime
import com.example.core.OxyNetworkMonitor
import com.example.data.OxyFirestoreRepository
import com.example.data.OxyLocalGuestRepository
import com.example.data.OxySettingsRepository
import com.example.data.model.Conversation
import com.example.data.model.OxyToolMode
import com.example.ui.auth.signOutUser
import com.example.ui.components.LiveHtmlPreviewSheet
import com.example.ui.components.ProjectWorkspaceSheet
import com.example.ui.components.SidebarTokenUsageCard
import com.example.ui.components.rememberGeminiGlowBrush
import com.example.ui.screens.AgentChatScreen
import com.example.ui.screens.AgentStudioScreen
import com.example.ui.screens.EngineSettingsScreen
import com.example.ui.screens.ModelPickerScreen
import com.example.ui.screens.OxyApiHubScreen
import com.example.ui.screens.OxyDeviceApprovalDialog
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.ActiveTaskConflictTrigger
import com.example.viewmodel.DataLoadState
import com.example.viewmodel.OxyAgentViewModel
import kotlinx.coroutines.launch

private enum class OxyDestination {
    MODEL_PICKER, CHAT, STUDIO, SETTINGS, API_HUB
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OxyRootApp(
    currentUserId: String,
    isLocalAccount: Boolean,
    userEmail: String?,
    userDisplayName: String?,
    settingsRepository: OxySettingsRepository = OxySettingsRepository(LocalContext.current.applicationContext),
    onGoogleSignInFromLocal: () -> Unit,
    onSignedOut: () -> Unit
) {
    val palette = OxyTheme.palette
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val scope = rememberCoroutineScope()

    val mediaCache = remember(appContext) { OxyMediaCache(appContext) }
    val ttsController = remember(appContext) { OxyTtsController(appContext) }

    DisposableEffect(ttsController) {
        onDispose {
            ttsController.shutdown()
        }
    }

    val viewModel: OxyAgentViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val repo = if (isLocalAccount) {
                    OxyLocalGuestRepository(appContext, "oxy_local_${currentUserId}.json")
                } else {
                    OxyFirestoreRepository(appContext)
                }
                val localModelManager = OxyBackgroundTaskRuntime.getOrCreateModelManager(appContext)
                val networkMonitor = OxyNetworkMonitor(appContext)
                val onDeviceRunner = OxyBackgroundTaskRuntime.getOrCreateRunner(appContext)
                val projectWorkspaceManager = OxyBackgroundTaskRuntime.getOrCreateProjectManager(appContext)
                OxyAgentViewModel(
                    firestoreRepository = repo,
                    settingsRepository = settingsRepository,
                    aiEngine = OxyAiEngine(onDeviceRunner = onDeviceRunner),
                    localModelManager = localModelManager,
                    mediaCache = mediaCache,
                    networkMonitor = networkMonitor,
                    projectWorkspaceManager = projectWorkspaceManager,
                    appContext = appContext
                )
            }
        }
    )

    val credentialManager = remember(context) { CredentialManager.create(context) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val tokenUsage by viewModel.tokenUsage.collectAsStateWithLifecycle()
    val hasReadyOfflineModel by viewModel.hasReadyOfflineModel.collectAsStateWithLifecycle()
    val settingsLoaded by viewModel.settingsLoaded.collectAsStateWithLifecycle()

    var destination by rememberSaveable { mutableStateOf(OxyDestination.CHAT) }
    var hasAppliedInitialDestination by rememberSaveable { mutableStateOf(false) }
    var hasVisitedChat by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(settingsLoaded, settings.hasCompletedInitialModelPicker, hasReadyOfflineModel, settings.onDeviceModelPath) {
        if (settingsLoaded && !hasAppliedInitialDestination) {
            hasAppliedInitialDestination = true
            val shouldOpenPicker = !settings.hasCompletedInitialModelPicker &&
                !hasReadyOfflineModel &&
                settings.onDeviceModelPath.isBlank()
            if (shouldOpenPicker) {
                hasVisitedChat = false
                destination = OxyDestination.MODEL_PICKER
            }
        }
    }
    var historySearch by remember { mutableStateOf("") }
    var renamingConv by remember { mutableStateOf<Conversation?>(null) }
    var showModelSwitcherSheet by remember { mutableStateOf(false) }

    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val conversationsState by viewModel.conversationsState.collectAsStateWithLifecycle()
    val selectedConversationId by viewModel.selectedConversationId.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val composerState by viewModel.composerState.collectAsStateWithLifecycle()
    val streamingDraft by viewModel.streamingDraft.collectAsStateWithLifecycle()
    val activePersona by viewModel.activePersona.collectAsStateWithLifecycle()
    val personasState by viewModel.personasState.collectAsStateWithLifecycle()
    val templatesState by viewModel.templatesState.collectAsStateWithLifecycle()
    val memoriesState by viewModel.memoriesState.collectAsStateWithLifecycle()
    val installedLocalModels by viewModel.installedLocalModels.collectAsStateWithLifecycle()
    val modelDownloadProgress by viewModel.modelDownloadProgress.collectAsStateWithLifecycle()
    val followUpSuggestions by viewModel.followUpSuggestions.collectAsStateWithLifecycle()
    val latestCompletedVoiceReply by viewModel.latestCompletedVoiceReply.collectAsStateWithLifecycle()
    val storageStats by viewModel.storageStats.collectAsStateWithLifecycle()
    val speakingMessageId by ttsController.speakingMessageId.collectAsStateWithLifecycle()
    val deviceRamInfo by viewModel.deviceRamInfo.collectAsStateWithLifecycle()
    val appliedPatches by viewModel.appliedPatches.collectAsStateWithLifecycle()
    val activeCanvas by viewModel.activeCanvas.collectAsStateWithLifecycle()
    val researchBrowserState by viewModel.researchBrowserState.collectAsStateWithLifecycle()
    val pendingLocationRequest by viewModel.pendingLocationRequest.collectAsStateWithLifecycle()
    val activeTaskPopup by viewModel.activeTaskPopup.collectAsStateWithLifecycle()
    val backgroundActiveTask by viewModel.backgroundActiveTask.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val activeProject by viewModel.activeProject.collectAsStateWithLifecycle()
    val focusedProjectFilePath by viewModel.focusedProjectFilePath.collectAsStateWithLifecycle()
    val isProjectWorkspaceOpen by viewModel.isProjectWorkspaceOpen.collectAsStateWithLifecycle()
    val lastProjectSaveUndo by viewModel.lastProjectSaveUndo.collectAsStateWithLifecycle()
    val projectPreviewHtml by viewModel.projectPreviewHtml.collectAsStateWithLifecycle()
    val apiServerState by viewModel.apiServerState.collectAsStateWithLifecycle()
    val remotePairState by viewModel.remotePairState.collectAsStateWithLifecycle()
    val remotePingResult by viewModel.remotePingResult.collectAsStateWithLifecycle()
    val isPingingRemote by viewModel.isPingingRemote.collectAsStateWithLifecycle()
    val remoteHostModels by viewModel.remoteHostModels.collectAsStateWithLifecycle()
    val isSwitchingRemoteModel by viewModel.isSwitchingRemoteModel.collectAsStateWithLifecycle()
    val hasLocalOfflineModel = remember(settings.onDeviceModelPath, installedLocalModels) {
        settings.onDeviceModelPath.isNotBlank() &&
            installedLocalModels.any { it.absolutePath == settings.onDeviceModelPath }
    }

    LaunchedEffect(viewModel) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val accountTitle = remember(isLocalAccount, userDisplayName, userEmail) {
        when {
            !userDisplayName.isNullOrBlank() -> userDisplayName
            !userEmail.isNullOrBlank() -> userEmail
            isLocalAccount -> "Local Profile"
            else -> "Account"
        }
    }

    val performSignOut = {
        ttsController.stop()
        viewModel.stopStreaming()
        signOutUser(
            credentialManager = credentialManager,
            scope = scope,
            onSignOutComplete = onSignedOut
        )
    }

    val allConversations = (conversationsState as? DataLoadState.Success)?.data.orEmpty()
    val filteredConversations = remember(allConversations, historySearch) {
        if (historySearch.isBlank()) allConversations
        else allConversations.filter {
            it.title.contains(historySearch, ignoreCase = true) ||
                it.lastMessagePreview.contains(historySearch, ignoreCase = true)
        }
    }
    val allPersonas = (personasState as? DataLoadState.Success)?.data.orEmpty()
    val allTemplates = (templatesState as? DataLoadState.Success)?.data.orEmpty()
    val allMemories = (memoriesState as? DataLoadState.Success)?.data.orEmpty()

    when (destination) {
        OxyDestination.MODEL_PICKER -> {
            ModelPickerScreen(
                settings = settings,
                accountLabel = accountTitle,
                installedModels = installedLocalModels,
                downloadProgress = modelDownloadProgress,
                canNavigateBackToChat = hasVisitedChat || settings.hasCompletedInitialModelPicker || hasReadyOfflineModel,
                deviceRamInfo = deviceRamInfo,
                onBackToChat = {
                    viewModel.markInitialModelPickerCompleted()
                    destination = OxyDestination.CHAT
                },
                onEnterChat = {
                    hasVisitedChat = true
                    viewModel.markInitialModelPickerCompleted()
                    destination = OxyDestination.CHAT
                },
                onDownloadSpec = {
                    viewModel.markInitialModelPickerCompleted()
                    viewModel.downloadLocalModel(it)
                },
                onDownloadCustomUrl = {
                    viewModel.markInitialModelPickerCompleted()
                    viewModel.downloadCustomModelUrl(it)
                },
                onCancelDownload = { viewModel.cancelModelDownload() },
                onActivateModel = {
                    viewModel.markInitialModelPickerCompleted()
                    viewModel.activateInstalledModel(it)
                },
                onDeleteModel = { viewModel.deleteInstalledModel(it) },
                onSignOut = performSignOut
            )
        }

        OxyDestination.STUDIO -> {
            AgentStudioScreen(
                personas = allPersonas,
                activePersonaId = activePersona.id,
                templates = allTemplates,
                memories = allMemories,
                onBack = { destination = OxyDestination.CHAT },
                onSelectPersona = { viewModel.selectActivePersona(it) },
                onSavePersona = { id, name, tagline, prompt, tool, accent ->
                    viewModel.savePersona(id, name, tagline, prompt, tool, accent)
                },
                onDeletePersona = { viewModel.deletePersona(it) },
                onUseTemplateInChat = { tpl ->
                    viewModel.applyPromptTemplate(tpl)
                    hasVisitedChat = true
                    destination = OxyDestination.CHAT
                },
                onSaveTemplate = { id, title, cat, promptText, tool ->
                    viewModel.saveTemplate(id, title, cat, promptText, tool)
                },
                onDeleteTemplate = { viewModel.deleteTemplate(it) },
                onAddMemory = { fact, cat -> viewModel.addMemory(fact, cat) },
                onToggleMemory = { viewModel.toggleMemory(it) },
                onDeleteMemory = { viewModel.deleteMemory(it) }
            )
        }

        OxyDestination.SETTINGS -> {
            EngineSettingsScreen(
                settings = settings,
                isLocalAccount = isLocalAccount,
                userEmail = userEmail,
                userDisplayName = userDisplayName,
                installedModelCount = installedLocalModels.size,
                storageStats = storageStats,
                tokenUsage = tokenUsage,
                onBack = { destination = OxyDestination.CHAT },
                onOpenModelPicker = { destination = OxyDestination.MODEL_PICKER },
                onUpdateTtsRate = { viewModel.updateTtsSpeechRate(it) },
                onGoogleSignInSuccess = {
                    ttsController.stop()
                    viewModel.stopStreaming()
                    onGoogleSignInFromLocal()
                },
                onSignOut = performSignOut,
                onSelectThemeMode = { viewModel.updateThemeMode(it) },
                onUpdateContextLength = { viewModel.updateContextLength(it) },
                onUpdateTemperature = { viewModel.updateTemperature(it) },
                onUpdateMaxTokens = { viewModel.updateMaxTokens(it) },
                onToggleTurboSpeedMode = { viewModel.updateTurboSpeedMode(it) },
                onSelectWebUiTheme = { viewModel.updatePreferredWebUiThemeId(it) },
                onResetTokenUsage = { viewModel.resetTokenUsage() },
                onExportWorkspaceBackupJson = { viewModel.exportWorkspaceBackupJson() },
                onImportWorkspaceBackupJson = { viewModel.importWorkspaceBackupJson(it) },
                onClearImageCache = { viewModel.clearImageCache() },
                onClearAllLocalModels = { viewModel.clearAllLocalModels() },
                onClearAllConversations = { viewModel.clearAllConversations() },
                onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
            )
        }

        OxyDestination.API_HUB -> {
            OxyApiHubScreen(
                settings = settings,
                serverState = apiServerState,
                remotePairState = remotePairState,
                remotePingResult = remotePingResult,
                isPingingRemote = isPingingRemote,
                remoteHostModels = remoteHostModels,
                isSwitchingRemoteModel = isSwitchingRemoteModel,
                hasLocalOfflineModel = hasLocalOfflineModel,
                onBack = { destination = OxyDestination.CHAT },
                onRefreshNetwork = { viewModel.refreshApiServerNetworkInfo() },
                onOpenModelPicker = { destination = OxyDestination.MODEL_PICKER },
                onToggleServer = { viewModel.toggleApiServer() },
                onRegenerateKey = { viewModel.regenerateApiServerKey() },
                onUpdatePort = { viewModel.updateApiServerPort(it) },
                onToggleRequireApproval = { viewModel.updateApiRequireApproval(it) },
                onRevokeDevice = { viewModel.revokePairedDevice(it) },
                onClearLogs = { viewModel.clearApiServerLogs() },
                onPairRemote = { urlOrCode, key -> viewModel.pairWithRemoteServer(urlOrCode, key) },
                onToggleRemoteEnabled = { viewModel.setRemoteApiEnabled(it) },
                onDisconnectRemote = { viewModel.disconnectRemoteServer() },
                onPingRemote = { viewModel.pingRemoteServer() },
                onRefreshRemoteModels = { viewModel.refreshRemoteModels() },
                onSelectRemoteModel = { viewModel.selectRemoteHostModel(it) },
                onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
            )
        }

        OxyDestination.CHAT -> {
            BackHandler(enabled = drawerState.isOpen) {
                scope.launch { drawerState.close() }
            }

            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = palette.sidebarBg,
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(304.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = palette.composerBg,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = null,
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Box(modifier = Modifier.weight(1f)) {
                                        if (historySearch.isEmpty()) {
                                            Text(
                                                text = "Search",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = palette.textSecondary
                                            )
                                        }
                                        BasicTextField(
                                            value = historySearch,
                                            onValueChange = { historySearch = it },
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                                            cursorBrush = SolidColor(palette.accentCta),
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(4.dp))

                            SidebarNavRow(
                                icon = Icons.Rounded.EditNote,
                                label = "New chat",
                                palette = palette,
                                onClick = {
                                    viewModel.startNewChat()
                                    scope.launch { drawerState.close() }
                                },
                                tag = "drawer_new_chat_button"
                            )

                            SidebarNavRow(
                                icon = Icons.Rounded.FolderOpen,
                                label = if (projects.isEmpty()) "Project Workspace" else "Project Workspace (${projects.size})",
                                palette = palette,
                                onClick = {
                                    scope.launch { drawerState.close() }
                                    viewModel.openProjectWorkspace()
                                },
                                tag = "drawer_projects_button"
                            )

                            SidebarNavRow(
                                icon = Icons.Rounded.TravelExplore,
                                label = "AI Research Browser",
                                badgeText = if (researchBrowserState.isAiBrowsing) "Live" else null,
                                palette = palette,
                                onClick = {
                                    scope.launch { drawerState.close() }
                                    viewModel.openResearchBrowser()
                                },
                                tag = "drawer_browser_button"
                            )

                            SidebarNavRow(
                                icon = Icons.Rounded.AutoAwesome,
                                label = "Gemini Side Brain",
                                badgeText = when {
                                    researchBrowserState.sideBrain.isRunning -> "Active"
                                    researchBrowserState.sideBrain.hasUnreadResult -> "Ready"
                                    settings.geminiSideBrainEnabled -> "On"
                                    else -> "Off"
                                },
                                palette = palette,
                                onClick = {
                                    scope.launch { drawerState.close() }
                                    viewModel.openGeminiSideBrain()
                                },
                                tag = "drawer_side_brain_button"
                            )

                            SidebarNavRow(
                                icon = Icons.Rounded.Memory,
                                label = "Offline Models",
                                palette = palette,
                                onClick = {
                                    scope.launch { drawerState.close() }
                                    destination = OxyDestination.MODEL_PICKER
                                },
                                tag = "drawer_models_button"
                            )

                            SidebarNavRow(
                                icon = Icons.Rounded.AutoAwesome,
                                label = "Agent Studio",
                                palette = palette,
                                onClick = {
                                    scope.launch { drawerState.close() }
                                    destination = OxyDestination.STUDIO
                                },
                                tag = "drawer_studio_button"
                            )

                            SidebarNavRow(
                                icon = Icons.Rounded.Dns,
                                label = "OXY API Server",
                                badgeText = when {
                                    apiServerState.isRunning -> "Live"
                                    settings.isRemoteServerConfigured -> "Synced"
                                    else -> null
                                },
                                palette = palette,
                                onClick = {
                                    scope.launch { drawerState.close() }
                                    destination = OxyDestination.API_HUB
                                },
                                tag = "drawer_api_hub_button"
                            )

                            SidebarNavRow(
                                icon = Icons.Rounded.Tune,
                                label = "Settings",
                                palette = palette,
                                onClick = {
                                    scope.launch { drawerState.close() }
                                    destination = OxyDestination.SETTINGS
                                },
                                tag = "drawer_settings_button"
                            )

                            HorizontalDivider(
                                color = palette.borderSubtle,
                                modifier = Modifier.padding(vertical = 6.dp)
                            )

                            Text(
                                text = if (isLocalAccount) "Chats (On-Device)" else "Chats",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textTertiary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                            )

                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                items(filteredConversations, key = { it.id }) { conv ->
                                    val selected = conv.id == selectedConversationId
                                    var menuExpanded by remember { mutableStateOf(false) }

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) palette.surface else Color.Transparent)
                                            .clickable {
                                                viewModel.selectConversation(conv.id)
                                                scope.launch { drawerState.close() }
                                            }
                                            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                                    ) {
                                        if (conv.pinned) {
                                            Icon(
                                                imageVector = Icons.Rounded.PushPin,
                                                contentDescription = "Pinned",
                                                tint = palette.textSecondary,
                                                modifier = Modifier
                                                    .padding(end = 6.dp)
                                                    .size(13.dp)
                                            )
                                        }
                                        Text(
                                            text = conv.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (selected) palette.textPrimary else palette.textPrimary.copy(alpha = 0.88f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Box {
                                            IconButton(
                                                onClick = { menuExpanded = true },
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.MoreVert,
                                                    contentDescription = "Chat options",
                                                    tint = palette.textTertiary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = menuExpanded,
                                                onDismissRequest = { menuExpanded = false },
                                                containerColor = palette.composerBg
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text(if (conv.pinned) "Unpin" else "Pin", color = palette.textPrimary) },
                                                    leadingIcon = {
                                                        Icon(Icons.Rounded.PushPin, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(17.dp))
                                                    },
                                                    onClick = {
                                                        menuExpanded = false
                                                        viewModel.togglePinConversation(conv)
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Rename", color = palette.textPrimary) },
                                                    leadingIcon = {
                                                        Icon(Icons.Rounded.Edit, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(17.dp))
                                                    },
                                                    onClick = {
                                                        menuExpanded = false
                                                        renamingConv = conv
                                                    }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Delete", color = palette.red) },
                                                    leadingIcon = {
                                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = palette.red, modifier = Modifier.size(17.dp))
                                                    },
                                                    onClick = {
                                                        menuExpanded = false
                                                        viewModel.deleteConversation(conv.id)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            SidebarTokenUsageCard(
                                usage = tokenUsage,
                                palette = palette,
                                onClick = {
                                    scope.launch { drawerState.close() }
                                    destination = OxyDestination.SETTINGS
                                },
                                modifier = Modifier.padding(vertical = 4.dp)
                            )

                            HorizontalDivider(color = palette.borderSubtle)

                            val initial = accountTitle.firstOrNull()?.uppercaseChar()?.toString() ?: "O"

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        scope.launch { drawerState.close() }
                                        destination = OxyDestination.SETTINGS
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = palette.surfaceHigh,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = initial,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = palette.textPrimary
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = accountTitle,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "OXY 4.1 • MR_GAMING1141",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textTertiary
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = "Settings",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            ) {
                Scaffold(
                    containerColor = palette.bg,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    topBar = {
                        Column(modifier = Modifier.background(palette.bg)) {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = palette.bg
                                ),
                                navigationIcon = {
                                    IconButton(
                                        onClick = { scope.launch { drawerState.open() } },
                                        modifier = Modifier.testTag("open_drawer_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Menu,
                                            contentDescription = "Open sidebar",
                                            tint = palette.textPrimary
                                        )
                                    }
                                },
                                title = {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = palette.surface,
                                        border = BorderStroke(1.dp, palette.borderSubtle),
                                        modifier = Modifier
                                            .clickable { showModelSwitcherSheet = true }
                                            .testTag("engine_badge_button")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        when {
                                                            researchBrowserState.isAiBrowsing -> palette.blue
                                                            hasReadyOfflineModel -> palette.green
                                                            else -> palette.amber
                                                        }
                                                    )
                                            )
                                            Spacer(modifier = Modifier.width(7.dp))
                                            Text(
                                                text = if (hasReadyOfflineModel) settings.activeModelDisplayName else "OXY AI",
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = palette.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = "Switch offline model or persona",
                                                tint = palette.textSecondary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                },
                                actions = {
                                    IconButton(
                                        onClick = { viewModel.openProjectWorkspace() },
                                        modifier = Modifier.testTag("top_projects_button")
                                    ) {
                                        Icon(
                                            imageVector = if (activeProject != null) Icons.Rounded.FolderOpen else Icons.Rounded.Folder,
                                            contentDescription = "Open Project Workspace",
                                            tint = if (activeProject != null) palette.green else palette.textSecondary,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            if (researchBrowserState.sideBrain.isRunning || researchBrowserState.sideBrain.hasUnreadResult) {
                                                viewModel.openGeminiSideBrain()
                                            } else {
                                                viewModel.openResearchBrowser()
                                            }
                                        },
                                        modifier = Modifier.testTag("top_browser_button")
                                    ) {
                                        Box {
                                            Icon(
                                                imageVector = Icons.Rounded.TravelExplore,
                                                contentDescription = "Open AI Research Browser & Gemini Side Brain",
                                                tint = when {
                                                    researchBrowserState.sideBrain.isRunning -> palette.geminiCyan
                                                    researchBrowserState.isAiBrowsing -> palette.blue
                                                    researchBrowserState.sideBrain.hasUnreadResult -> palette.geminiCyan
                                                    else -> palette.textSecondary
                                                },
                                                modifier = Modifier.size(21.dp)
                                            )
                                            if (researchBrowserState.sideBrain.isRunning || researchBrowserState.sideBrain.hasUnreadResult) {
                                                Box(
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .size(7.dp)
                                                        .clip(CircleShape)
                                                        .background(palette.geminiCyan)
                                                )
                                            }
                                        }
                                    }

                                    IconButton(
                                        onClick = { viewModel.startNewChat() },
                                        modifier = Modifier.testTag("top_new_chat_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.EditNote,
                                            contentDescription = "New Chat",
                                            tint = palette.textPrimary
                                        )
                                    }
                                }
                            )
                            HorizontalDivider(color = palette.borderSubtle, thickness = 0.75.dp)

                            AnimatedVisibility(visible = activeProject != null) {
                                val proj = activeProject
                                if (proj != null) {
                                    Surface(
                                        color = palette.surface,
                                        border = BorderStroke(0.5.dp, palette.borderSubtle),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { viewModel.openProjectWorkspace(proj.id) }
                                            .testTag("active_project_banner")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.FolderOpen,
                                                contentDescription = null,
                                                tint = palette.geminiCyan,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = buildString {
                                                    append(proj.name)
                                                    append(" • ${proj.files.size} file")
                                                    if (proj.files.size != 1) append("s")
                                                    if (!focusedProjectFilePath.isNullOrBlank()) {
                                                        append(" • $focusedProjectFilePath")
                                                    }
                                                },
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                                color = palette.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (proj.hasWebPreview) {
                                                Surface(
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = palette.green.copy(alpha = 0.16f),
                                                    modifier = Modifier
                                                        .clickable { viewModel.openProjectLivePreview(proj.id) }
                                                        .testTag("banner_preview_project_button")
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.PlayArrow,
                                                            contentDescription = "Preview project",
                                                            tint = palette.green,
                                                            modifier = Modifier.size(13.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(2.dp))
                                                        Text(
                                                            text = "Run",
                                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                            color = palette.green
                                                        )
                                                    }
                                                }
                                            }
                                            IconButton(
                                                onClick = { viewModel.selectActiveProject(null) },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "Detach project folder",
                                                    tint = palette.textTertiary,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(visible = backgroundActiveTask != null) {
                                val bgTask = backgroundActiveTask
                                if (bgTask != null) {
                                    Surface(
                                        color = palette.geminiCyan.copy(alpha = 0.14f),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { viewModel.selectConversation(bgTask.runningConversationId) }
                                            .testTag("background_task_banner")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                color = palette.geminiCyan,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Old task still working: ${bgTask.runningConversationTitle}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                                color = palette.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = "Open",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = palette.geminiCyan
                                            )
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(
                                visible = researchBrowserState.sideBrain.isRunning || researchBrowserState.sideBrain.hasUnreadResult
                            ) {
                                val sb = researchBrowserState.sideBrain
                                Surface(
                                    color = palette.geminiSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.openGeminiSideBrain() }
                                        .testTag("side_brain_background_banner")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    ) {
                                        if (sb.isRunning) {
                                            CircularProgressIndicator(
                                                color = palette.geminiCyan,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.AutoAwesome,
                                                contentDescription = null,
                                                tint = palette.geminiCyan,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                        Text(
                                            text = if (sb.isRunning) {
                                                "Gemini Side Brain (Background): ${sb.statusText}"
                                            } else {
                                                "Gemini Side Brain ready • ${sb.activeGoal.take(36)}"
                                            },
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (!sb.isRunning && sb.displayOutput.isNotBlank()) {
                                            Text(
                                                text = "Use",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = palette.green,
                                                modifier = Modifier
                                                    .clickable { viewModel.sendSideBrainOutputToChat() }
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        Text(
                                            text = "Open",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = palette.geminiCyan
                                        )
                                    }
                                }
                            }

                            AnimatedVisibility(visible = !isOnline) {
                                Surface(
                                    color = palette.amber.copy(alpha = 0.16f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("offline_status_banner")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CloudOff,
                                            contentDescription = null,
                                            tint = palette.amber,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (hasReadyOfflineModel) {
                                                "Offline mode — ${settings.activeModelDisplayName} runs on-device"
                                            } else {
                                                "Offline mode — select or download a .task model to chat"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    AgentChatScreen(
                        messagesState = messagesState,
                        composerState = composerState,
                        streamingDraft = streamingDraft,
                        activePersona = activePersona,
                        settings = settings,
                        templates = allTemplates,
                        speakingMessageId = speakingMessageId,
                        hasReadyOfflineModel = hasReadyOfflineModel,
                        appliedPatches = appliedPatches,
                        activeCanvas = activeCanvas,
                        onToggleDeepThink = { viewModel.toggleDeepThink() },
                        onSwitchBranch = { msg, idx -> viewModel.switchMessageBranch(msg, idx) },
                        onApplyPatch = { msgId, patch -> viewModel.applyDiffPatch(msgId, patch) },
                        onUndoPatch = { msgId, patchId -> viewModel.undoDiffPatch(msgId, patchId) },
                        onOpenCanvas = { msgId, lang, code -> viewModel.openCanvasArtifact(msgId, lang, code) },
                        onUpdateCanvasCode = { code -> viewModel.updateCanvasCode(code) },
                        onSaveCanvasEdits = { viewModel.saveCanvasEditsToChat() },
                        onCloseCanvas = { viewModel.closeCanvas() },
                        onTextChange = { viewModel.updateComposerText(it) },
                        onVoiceResult = { viewModel.appendVoiceInput(it) },
                        onSelectToolMode = { viewModel.selectToolMode(it) },
                        onAttachImage = { uri, bmp -> viewModel.attachImage(uri, bmp) },
                        onClearImage = { viewModel.clearAttachedImage() },
                        onAttachDocument = { viewModel.attachDocument(it) },
                        onClearDocument = { viewModel.clearAttachedDocument() },
                        onSend = { viewModel.sendMessage() },
                        onStopStreaming = { viewModel.stopStreaming() },
                        onQuickPrompt = { prompt, mode -> viewModel.sendQuickPrompt(prompt, mode) },
                        onRetryFailed = { viewModel.retryLastFailedPrompt() },
                        onDismissError = { viewModel.dismissComposerError() },
                        onRegenerateLast = { viewModel.regenerateLastResponse() },
                        onApplyTemplate = { viewModel.applyPromptTemplate(it) },
                        onSaveMemory = { fact -> viewModel.addMemory(fact, "Saved") },
                        onToggleSpeak = { msgId, text ->
                            ttsController.toggleSpeak(msgId, text, settings.ttsSpeechRate)
                        },
                        onShowToast = { text ->
                            scope.launch { snackbarHostState.showSnackbar(text) }
                        },
                        onOpenStudio = { destination = OxyDestination.STUDIO },
                        followUpSuggestions = followUpSuggestions,
                        latestCompletedVoiceReply = latestCompletedVoiceReply,
                        getThumbnailFile = { msgId -> mediaCache.getThumbnailFile(msgId) },
                        onEditMessage = { msg, edited -> viewModel.editAndResendMessage(msg, edited) },
                        onRegenerateMessage = { msg -> viewModel.regenerateFromMessage(msg) },
                        onContinueMessage = { msg -> viewModel.continueFromMessage(msg) },
                        onVoiceModePrompt = { spoken ->
                            viewModel.updateComposerText(spoken)
                            viewModel.sendMessage(fromVoiceMode = true)
                        },
                        onConsumeVoiceReply = { viewModel.consumeLatestVoiceReply() },
                        onSpeakReplyFresh = { msgId, text, onDone ->
                            ttsController.speakFresh(msgId, text, settings.ttsSpeechRate, onDone)
                        },
                        onStopSpeak = { ttsController.stop() },
                        onOpenModelSwitcher = { destination = OxyDestination.MODEL_PICKER },
                        isOnline = isOnline,
                        researchBrowserState = researchBrowserState,
                        onOpenResearchBrowser = { url, title, enableWatchLive ->
                            viewModel.openResearchBrowser(url, title, enableWatchLive)
                        },
                        onCloseResearchBrowser = { viewModel.closeResearchBrowser() },
                        onToggleBrowserWatchLive = { viewModel.toggleBrowserWatchLive() },
                        onNavigateResearchBrowser = { raw -> viewModel.navigateResearchBrowser(raw) },
                        onBrowserPageUpdate = { url, title, isLoading, progress, canBack, canFwd, err, clearErr ->
                            viewModel.onResearchBrowserPageUpdate(
                                url = url,
                                title = title,
                                isLoading = isLoading,
                                progress = progress,
                                canGoBack = canBack,
                                canGoForward = canFwd,
                                errorMessage = err,
                                clearError = clearErr
                            )
                        },
                        onSummarizeBrowserPage = { url, title, domText ->
                            viewModel.summarizeBrowserPage(url, title, domText)
                        },
                        onAskAboutBrowserPage = { url, title, domText ->
                            viewModel.askAboutBrowserPage(url, title, domText)
                        },
                        onFetchBrowserReaderText = { url ->
                            viewModel.fetchReadablePageForBrowser(url)
                        },
                        onToggleSideBrainEnabled = { enabled ->
                            viewModel.toggleGeminiSideBrain(enabled)
                        },
                        onSelectBrowserPane = { pane ->
                            viewModel.selectResearchBrowserPane(pane)
                        },
                        onRunSideBrainMission = { goal, includePage, forceWeb, keepInBg ->
                            viewModel.runGeminiSideBrainMission(
                                goal = goal,
                                includeCurrentPage = includePage,
                                forceWebBrowse = forceWeb,
                                keepInBackground = keepInBg
                            )
                        },
                        onAnalyzeBrowserPageWithSideBrain = { url, title, domText ->
                            viewModel.analyzeBrowserPageWithGeminiSideBrain(url, title, domText)
                        },
                        onStopSideBrain = { viewModel.stopGeminiSideBrain() },
                        onSendSideBrainToChat = { viewModel.sendSideBrainOutputToChat() },
                        pendingLocationRequest = pendingLocationRequest,
                        onResolveLocationWithGps = {
                            viewModel.resolvePendingLocationWithGps(appContext)
                        },
                        onLocationPermissionDenied = {
                            viewModel.onLocationPermissionDenied()
                        },
                        onSubmitManualLocationArea = { area ->
                            viewModel.submitManualAreaForPendingLocation(area)
                        },
                        onDismissLocationRequest = {
                            viewModel.dismissPendingLocationRequest()
                        },
                        modifier = Modifier.padding(top = innerPadding.calculateTopPadding())
                    )
                }
            }
        }
    }

    if (showModelSwitcherSheet) {
        ModalBottomSheet(
            onDismissRequest = { showModelSwitcherSheet = false },
            containerColor = palette.sidebarBg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Offline .task Model (${settings.contextLength / 1024}K KV)",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )

                if (installedLocalModels.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.composerBg,
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "No offline .task model downloaded yet",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary
                            )
                            Text(
                                text = "Download an in-app model once to run 100% offline with zero cloud dependencies.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                            Button(
                                onClick = {
                                    showModelSwitcherSheet = false
                                    destination = OxyDestination.MODEL_PICKER
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accentCta,
                                    contentColor = palette.onAccentCta
                                ),
                                shape = RoundedCornerShape(22.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Open Model Picker")
                            }
                        }
                    }
                } else {
                    installedLocalModels.forEach { model ->
                        val selected = settings.onDeviceModelPath == model.absolutePath
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) palette.composerBg else Color.Transparent)
                                .clickable {
                                    viewModel.activateInstalledModel(model)
                                    showModelSwitcherSheet = false
                                }
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = model.fileName,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (selected) "Active offline model" else "Tap to switch",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) palette.green else palette.textSecondary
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

                    OutlinedButton(
                        onClick = {
                            showModelSwitcherSheet = false
                            destination = OxyDestination.MODEL_PICKER
                        },
                        border = BorderStroke(1.dp, palette.border),
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Download or Manage .task Models", color = palette.textPrimary)
                    }
                }

                HorizontalDivider(
                    color = palette.borderSubtle,
                    modifier = Modifier.padding(vertical = 2.dp)
                )

                Text(
                    text = "Persona",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )

                allPersonas.take(4).forEach { persona ->
                    val selected = persona.id == activePersona.id
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) palette.composerBg else Color.Transparent)
                            .clickable {
                                viewModel.selectActivePersona(persona.id)
                                showModelSwitcherSheet = false
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = persona.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary
                            )
                            if (persona.tagline.isNotBlank()) {
                                Text(
                                    text = persona.tagline,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Active persona",
                                tint = palette.accentCta,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(
                        onClick = {
                            showModelSwitcherSheet = false
                            destination = OxyDestination.API_HUB
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("OXY API", color = palette.textPrimary)
                    }
                    TextButton(
                        onClick = {
                            showModelSwitcherSheet = false
                            destination = OxyDestination.SETTINGS
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Settings", color = palette.textPrimary)
                    }
                    TextButton(
                        onClick = {
                            showModelSwitcherSheet = false
                            destination = OxyDestination.STUDIO
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Studio", color = palette.textPrimary)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    if (renamingConv != null) {
        var newTitle by remember(renamingConv) { mutableStateOf(renamingConv?.title.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renamingConv = null },
            containerColor = palette.composerBg,
            title = { Text("Rename Chat", color = palette.textPrimary) },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it.take(160) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.renameConversation(renamingConv!!.id, newTitle)
                        renamingConv = null
                    },
                    enabled = newTitle.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accentCta, contentColor = palette.onAccentCta)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingConv = null }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }

    val activeTaskDialog = activeTaskPopup
    if (activeTaskDialog != null) {
        val isSendBlocked = activeTaskDialog.trigger == ActiveTaskConflictTrigger.SEND_IN_NEW_CHAT
        AlertDialog(
            onDismissRequest = { viewModel.dismissActiveTaskPopup() },
            containerColor = palette.composerBg,
            shape = RoundedCornerShape(22.dp),
            icon = {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(palette.geminiCyan.copy(alpha = 0.16f))
                ) {
                    CircularProgressIndicator(
                        color = palette.geminiCyan,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(22.dp)
                    )
                }
            },
            title = {
                Text(
                    text = "Old task is still in work",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (isSendBlocked) {
                            "Your previous chat \"${activeTaskDialog.runningConversationTitle}\" is still generating a reply (${activeTaskDialog.engineLabel}). Stop the old task to send your new message now, or return to the old chat."
                        } else {
                            "Your previous chat \"${activeTaskDialog.runningConversationTitle}\" is still generating a reply (${activeTaskDialog.engineLabel}). Offline models run one task at a time."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    ) {
                        Button(
                            onClick = { viewModel.returnToRunningTaskChat() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentCta,
                                contentColor = palette.onAccentCta
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("popup_return_old_chat_button")
                        ) {
                            Text("Go to Old Chat")
                        }
                        OutlinedButton(
                            onClick = { viewModel.stopOldTaskAndContinue() },
                            border = BorderStroke(1.dp, palette.red.copy(alpha = 0.55f)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("popup_stop_old_task_button")
                        ) {
                            Text(
                                text = if (isSendBlocked) "Stop Old Task & Send" else "Stop Old Task",
                                color = palette.red
                            )
                        }
                        TextButton(
                            onClick = { viewModel.dismissActiveTaskPopup() },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("popup_keep_waiting_button")
                        ) {
                            Text(
                                text = "Keep Running in Background",
                                color = palette.textSecondary
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {},
            modifier = Modifier.testTag("active_task_conflict_dialog")
        )
    }

    if (isProjectWorkspaceOpen) {
        ProjectWorkspaceSheet(
            projects = projects,
            activeProject = activeProject,
            focusedFilePath = focusedProjectFilePath,
            lastUndoSummary = lastProjectSaveUndo,
            selectedUiThemeId = settings.preferredWebUiThemeId,
            onDismiss = { viewModel.closeProjectWorkspace() },
            onSelectProject = { viewModel.selectActiveProject(it) },
            onCreateProject = { name, desc, tpl -> viewModel.createProjectFolder(name, desc, tpl) },
            onRenameProject = { id, newName -> viewModel.renameProjectFolder(id, newName) },
            onDeleteProject = { id -> viewModel.deleteProjectFolder(id) },
            onSaveFile = { id, path, content -> viewModel.saveProjectFile(id, path, content) },
            onDeleteFile = { id, path -> viewModel.deleteProjectFile(id, path) },
            onUndoLastAiEdit = { viewModel.undoLastAiProjectEdit() },
            onPreviewProject = { id -> viewModel.openProjectLivePreview(id) },
            onExportProject = { id ->
                val bundle = viewModel.exportProjectBundleText(id)
                if (!bundle.isNullOrBlank()) {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "OXY Project Export")
                        putExtra(Intent.EXTRA_TEXT, bundle)
                    }
                    context.startActivity(Intent.createChooser(intent, "Export Project Files"))
                }
            },
            onFocusFileAndAskAi = { id, path, prefill, sendNow ->
                viewModel.focusFileAndAskAi(id, path, prefill, sendNow)
            },
            onSelectUiTheme = { themeId -> viewModel.updatePreferredWebUiThemeId(themeId) },
            onBuildWebIdea = { idea -> viewModel.buildWebIdeaRecipe(idea) }
        )
    }

    val previewBundleHtml = projectPreviewHtml
    if (previewBundleHtml != null) {
        LiveHtmlPreviewSheet(
            htmlContent = previewBundleHtml,
            onDismiss = { viewModel.closeProjectLivePreview() },
            onCopiedHtml = { scope.launch { snackbarHostState.showSnackbar("Bundled HTML copied") } },
            onAutoFixError = { jsErr ->
                viewModel.closeProjectLivePreview()
                viewModel.sendQuickPrompt(
                    "Fix this JavaScript error in our saved project files: $jsErr. Emit ONLY the fixed file(s) with ```lang file=\"path\".",
                    OxyToolMode.AUTO
                )
            }
        )
    }

    val pendingDeviceApproval = apiServerState.pendingRequest
    if (pendingDeviceApproval != null) {
        OxyDeviceApprovalDialog(
            request = pendingDeviceApproval,
            onAllow = { viewModel.approvePendingDevice(pendingDeviceApproval.requestId) },
            onDeny = { viewModel.denyPendingDevice(pendingDeviceApproval.requestId) }
        )
    }
}

@Composable
private fun SidebarNavRow(
    icon: ImageVector,
    label: String,
    palette: OxyPalette,
    onClick: () -> Unit,
    tag: String,
    badgeText: String? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag(tag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.textPrimary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = palette.textPrimary,
            modifier = Modifier.weight(1f)
        )
        if (!badgeText.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = palette.green.copy(alpha = 0.16f)
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.green,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }
    }
}
