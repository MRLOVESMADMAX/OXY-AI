package com.example.ui

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.example.agent.OxyTtsController
import com.example.core.OxyNetworkMonitor
import com.example.data.OxyFirestoreRepository
import com.example.data.OxyLocalGuestRepository
import com.example.data.OxySettingsRepository
import com.example.data.model.Conversation
import com.example.data.model.LocalModelFormat
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxyOpenSourceModelSpec
import com.example.ui.auth.signOutUser
import com.example.ui.screens.AgentChatScreen
import com.example.ui.screens.AgentStudioScreen
import com.example.ui.screens.EngineSettingsScreen
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.DataLoadState
import com.example.viewmodel.OxyAgentViewModel
import kotlinx.coroutines.launch

private enum class OxyDestination {
    CHAT, STUDIO, SETTINGS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OxyRootApp(
    currentUserId: String,
    isGuestMode: Boolean,
    userEmail: String?,
    userDisplayName: String?,
    settingsRepository: OxySettingsRepository = OxySettingsRepository(LocalContext.current.applicationContext),
    onGoogleSignInFromGuest: () -> Unit,
    onExitGuestMode: () -> Unit,
    onSignedOut: () -> Unit
) {
    val palette = OxyTheme.palette
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val scope = rememberCoroutineScope()

    val localModelManager = remember(appContext) { OxyLocalModelManager(appContext) }
    val mediaCache = remember(appContext) { OxyMediaCache(appContext) }
    val networkMonitor = remember(appContext) { OxyNetworkMonitor(appContext) }
    val onDeviceRunner = remember(appContext) { OxyOnDeviceRunner(appContext) }
    val ttsController = remember(appContext) { OxyTtsController(appContext) }

    DisposableEffect(ttsController, networkMonitor, onDeviceRunner) {
        onDispose {
            ttsController.shutdown()
            networkMonitor.unregister()
            onDeviceRunner.shutdown()
        }
    }

    val viewModel: OxyAgentViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val repo = if (isGuestMode) {
                    OxyLocalGuestRepository(appContext)
                } else {
                    OxyFirestoreRepository(appContext)
                }
                OxyAgentViewModel(
                    firestoreRepository = repo,
                    settingsRepository = settingsRepository,
                    aiEngine = OxyAiEngine(onDeviceRunner = onDeviceRunner),
                    localModelManager = localModelManager,
                    mediaCache = mediaCache,
                    networkMonitor = networkMonitor
                )
            }
        }
    )

    val credentialManager = remember(context) { CredentialManager.create(context) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }

    var destination by remember { mutableStateOf(OxyDestination.CHAT) }
    var historySearch by remember { mutableStateOf("") }
    var renamingConv by remember { mutableStateOf<Conversation?>(null) }
    var showModelSwitcherSheet by remember { mutableStateOf(false) }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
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
    val pingResult by viewModel.serverPingState.collectAsStateWithLifecycle()
    val discoveredLocalModels by viewModel.discoveredLocalModels.collectAsStateWithLifecycle()
    val testingConnection by viewModel.testingConnection.collectAsStateWithLifecycle()
    val installedLocalModels by viewModel.installedLocalModels.collectAsStateWithLifecycle()
    val modelDownloadProgress by viewModel.modelDownloadProgress.collectAsStateWithLifecycle()
    val lanDiscoveredServers by viewModel.lanDiscoveredServers.collectAsStateWithLifecycle()
    val scanningLan by viewModel.scanningLan.collectAsStateWithLifecycle()
    val followUpSuggestions by viewModel.followUpSuggestions.collectAsStateWithLifecycle()
    val latestCompletedVoiceReply by viewModel.latestCompletedVoiceReply.collectAsStateWithLifecycle()
    val storageStats by viewModel.storageStats.collectAsStateWithLifecycle()
    val speakingMessageId by ttsController.speakingMessageId.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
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
                isGuestMode = isGuestMode,
                userEmail = userEmail,
                userDisplayName = userDisplayName,
                pingResult = pingResult,
                discoveredModels = discoveredLocalModels,
                testingConnection = testingConnection,
                onBack = { destination = OxyDestination.CHAT },
                onSelectEngineMode = { viewModel.updateEngineMode(it) },
                onSaveLocalServerConfig = { url, type, model ->
                    viewModel.updateLocalServerConfig(url, type, model)
                },
                onToggleAutoFallback = { viewModel.updateAutoFallbackToCloud(it) },
                onTestConnection = { url, type ->
                    viewModel.testLocalServerConnection(url, type)
                },
                onUpdateTtsRate = { viewModel.updateTtsSpeechRate(it) },
                onGoogleSignInSuccess = {
                    ttsController.stop()
                    viewModel.stopStreaming()
                    onGoogleSignInFromGuest()
                },
                onExitGuestMode = {
                    ttsController.stop()
                    viewModel.stopStreaming()
                    onExitGuestMode()
                },
                onSignOut = {
                    ttsController.stop()
                    viewModel.stopStreaming()
                    signOutUser(
                        credentialManager = credentialManager,
                        scope = scope,
                        onSignOutComplete = onSignedOut
                    )
                },
                installedLocalModels = installedLocalModels,
                modelDownloadProgress = modelDownloadProgress,
                lanDiscoveredServers = lanDiscoveredServers,
                scanningLan = scanningLan,
                storageStats = storageStats,
                onSelectThemeMode = { viewModel.updateThemeMode(it) },
                onUpdateContextLength = { viewModel.updateContextLength(it) },
                onUpdateTemperature = { viewModel.updateTemperature(it) },
                onUpdateMaxTokens = { viewModel.updateMaxTokens(it) },
                onScanLanServers = { viewModel.scanLanForServers() },
                onConnectDiscoveredServer = { viewModel.connectDiscoveredServer(it) },
                onDownloadLocalModel = { viewModel.downloadLocalModel(it) },
                onDownloadCustomModelUrl = { viewModel.downloadCustomModelUrl(it) },
                onCancelModelDownload = { viewModel.cancelModelDownload() },
                onActivateInstalledModel = { viewModel.activateInstalledModel(it) },
                onDeleteInstalledModel = { viewModel.deleteInstalledModel(it) },
                onExportWorkspaceBackupJson = { viewModel.exportWorkspaceBackupJson() },
                onImportWorkspaceBackupJson = { viewModel.importWorkspaceBackupJson(it) },
                onClearImageCache = { viewModel.clearImageCache() },
                onClearAllLocalModels = { viewModel.clearAllLocalModels() },
                onClearAllConversations = { viewModel.clearAllConversations() },
                onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
            )
        }

        OxyDestination.CHAT -> {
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
                                label = "OXY Models & Server",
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
                                text = if (isGuestMode) "Chats (On-Device)" else "Chats",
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

                            HorizontalDivider(color = palette.borderSubtle)

                            val accountTitle = when {
                                isGuestMode -> "Guest Mode"
                                !userDisplayName.isNullOrBlank() -> userDisplayName
                                !userEmail.isNullOrBlank() -> userEmail
                                else -> "Account"
                            }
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
                        Column {
                            CenterAlignedTopAppBar(
                                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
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
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { showModelSwitcherSheet = true }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                            .testTag("engine_badge_button")
                                    ) {
                                        Text(
                                            text = when (settings.engineMode) {
                                                OxyEngineMode.LOCAL_SERVER -> "OXY 4.1"
                                                else -> settings.engineMode.shortLabel
                                            },
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = palette.textPrimary
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = "Switch model",
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                },
                                actions = {
                                    if (selectedConversationId != null) {
                                        IconButton(
                                            onClick = {
                                                val md = viewModel.buildExportMarkdown()
                                                val intent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_SUBJECT, "OXY 4.1 Chat Export")
                                                    putExtra(Intent.EXTRA_TEXT, md)
                                                }
                                                context.startActivity(Intent.createChooser(intent, "Export chat"))
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.IosShare,
                                                contentDescription = "Export chat",
                                                tint = palette.textSecondary,
                                                modifier = Modifier.size(20.dp)
                                            )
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
                                            text = "Offline — On-Device & localhost (127.0.0.1) models ready",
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
            val offlineTaskModels = installedLocalModels.filter { it.format == LocalModelFormat.MEDIAPIPE_TASK }
            val flagshipSpec = OxyOpenSourceModelSpec.curatedDownloadableModels.firstOrNull { it.id == "qwen25_1_5b_task" }
            val featherSpec = OxyOpenSourceModelSpec.curatedDownloadableModels.firstOrNull { it.id == "smollm_135m_task" }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Model (${settings.contextLength / 1024}K Context)",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )

                OxyEngineMode.entries.forEach { mode ->
                    val selected = mode == settings.engineMode
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) palette.composerBg else Color.Transparent)
                            .clickable {
                                viewModel.updateEngineMode(mode)
                                showModelSwitcherSheet = false
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.displayName,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = palette.textPrimary
                            )
                            Text(
                                text = mode.subtitle,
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

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (offlineTaskModels.isNotEmpty()) {
                                    "Offline OXY Model Ready (${offlineTaskModels.first().fileName})"
                                } else {
                                    "Download Local OXY 4.1 Model (No Cloud)"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (offlineTaskModels.isNotEmpty()) palette.green else palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        val activeDownload = modelDownloadProgress
                        if (activeDownload != null && activeDownload.isDownloading) {
                            val total = activeDownload.totalBytes
                            val downloaded = activeDownload.bytesDownloaded
                            if (total > 0L) {
                                LinearProgressIndicator(
                                    progress = { (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                                    color = palette.green,
                                    trackColor = palette.surfaceHigh,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                LinearProgressIndicator(
                                    color = palette.green,
                                    trackColor = palette.surfaceHigh,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Downloading ${activeDownload.fileName}…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { viewModel.cancelModelDownload() }) {
                                    Text("Cancel", color = palette.red)
                                }
                            }
                        } else if (offlineTaskModels.isEmpty()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (flagshipSpec != null) {
                                    Button(
                                        onClick = { viewModel.downloadLocalModel(flagshipSpec) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.accentCta,
                                            contentColor = palette.onAccentCta
                                        ),
                                        shape = RoundedCornerShape(18.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("quick_download_oxy_flagship")
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("1.5B (~1.6GB)", maxLines = 1)
                                    }
                                }
                                if (featherSpec != null) {
                                    Button(
                                        onClick = { viewModel.downloadLocalModel(featherSpec) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.surface,
                                            contentColor = palette.textPrimary
                                        ),
                                        shape = RoundedCornerShape(18.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("quick_download_oxy_feather")
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("135M (~180MB)", maxLines = 1)
                                    }
                                }
                            }
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Button(
                                    onClick = {
                                        viewModel.activateInstalledModel(offlineTaskModels.first())
                                        showModelSwitcherSheet = false
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.greenSoft,
                                        contentColor = palette.green
                                    ),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Use Offline Model", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(
                    color = palette.borderSubtle,
                    modifier = Modifier.padding(vertical = 4.dp)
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

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(
                        onClick = {
                            showModelSwitcherSheet = false
                            destination = OxyDestination.SETTINGS
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Local Model Hub", color = palette.textPrimary)
                    }
                    TextButton(
                        onClick = {
                            showModelSwitcherSheet = false
                            destination = OxyDestination.STUDIO
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Agent Studio", color = palette.textPrimary)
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
}

@Composable
private fun SidebarNavRow(
    icon: ImageVector,
    label: String,
    palette: OxyPalette,
    onClick: () -> Unit,
    tag: String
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
            color = palette.textPrimary
        )
    }
}
