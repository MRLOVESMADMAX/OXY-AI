package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.agent.ServerPingResult
import com.example.core.OxyCrashGuard
import com.example.data.model.DiscoveredLocalServer
import com.example.data.model.DownloadableModelSpec
import com.example.data.model.InstalledLocalModel
import com.example.data.model.LocalModelFormat
import com.example.data.model.LocalServerType
import com.example.data.model.ModelDownloadProgress
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxyOpenSourceModelSpec
import com.example.data.model.OxySettings
import com.example.data.model.OxyThemeMode
import com.example.ui.auth.onGoogleSignInClicked
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.StorageStats
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EngineSettingsScreen(
    settings: OxySettings,
    isGuestMode: Boolean,
    userEmail: String?,
    userDisplayName: String?,
    pingResult: ServerPingResult?,
    discoveredModels: List<String>,
    testingConnection: Boolean,
    onBack: () -> Unit,
    onSelectEngineMode: (OxyEngineMode) -> Unit,
    onSaveLocalServerConfig: (String, LocalServerType, String) -> Unit,
    onToggleAutoFallback: (Boolean) -> Unit,
    onTestConnection: (String, LocalServerType) -> Unit,
    onUpdateTtsRate: (Float) -> Unit,
    onGoogleSignInSuccess: () -> Unit,
    onExitGuestMode: () -> Unit,
    onSignOut: () -> Unit,
    installedLocalModels: List<InstalledLocalModel> = emptyList(),
    modelDownloadProgress: ModelDownloadProgress? = null,
    lanDiscoveredServers: List<DiscoveredLocalServer> = emptyList(),
    scanningLan: Boolean = false,
    storageStats: StorageStats = StorageStats(),
    onSelectThemeMode: (OxyThemeMode) -> Unit = {},
    onUpdateContextLength: (Int) -> Unit = {},
    onUpdateTemperature: (Float) -> Unit = {},
    onUpdateMaxTokens: (Int) -> Unit = {},
    onScanLanServers: () -> Unit = {},
    onConnectDiscoveredServer: (DiscoveredLocalServer) -> Unit = {},
    onDownloadLocalModel: (DownloadableModelSpec) -> Unit = {},
    onDownloadCustomModelUrl: (String) -> Unit = {},
    onCancelModelDownload: () -> Unit = {},
    onActivateInstalledModel: (InstalledLocalModel) -> Unit = {},
    onDeleteInstalledModel: (InstalledLocalModel) -> Unit = {},
    onExportWorkspaceBackupJson: suspend () -> Result<String> = { Result.success("{}") },
    onImportWorkspaceBackupJson: (String) -> Unit = {},
    onClearImageCache: () -> Unit = {},
    onClearAllLocalModels: () -> Unit = {},
    onClearAllConversations: () -> Unit = {},
    onShowMessage: (String) -> Unit = {}
) {
    BackHandler(onBack = onBack)

    val palette = OxyTheme.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var signingIn by remember { mutableStateOf(false) }
    var signInError by remember { mutableStateOf<String?>(null) }

    var serverUrl by remember(settings.localServerUrl) { mutableStateOf(settings.localServerUrl) }
    var serverType by remember(settings.localServerType) { mutableStateOf(settings.localServerType) }
    var localModel by remember(settings.localModelName) { mutableStateOf(settings.localModelName) }
    var lastCrashLog by remember { mutableStateOf(OxyCrashGuard.readLastCrash(context)) }

    var pendingFileContent by remember { mutableStateOf<String?>(null) }

    val saveTextDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val contentToWrite = pendingFileContent
        pendingFileContent = null
        if (uri != null && contentToWrite != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(contentToWrite.toByteArray(Charsets.UTF_8))
                        }
                    }.isSuccess
                }
                onShowMessage(if (ok) "File saved to device" else "Could not write file")
            }
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val jsonRes = onExportWorkspaceBackupJson()
                jsonRes.onSuccess { raw ->
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(raw.toByteArray(Charsets.UTF_8))
                            }
                        }.isSuccess
                    }
                    onShowMessage(if (ok) "Backup JSON exported" else "Failed writing backup file")
                }.onFailure { err ->
                    onShowMessage(err.localizedMessage ?: "Export failed")
                }
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    }.getOrNull()
                }
                if (!raw.isNullOrBlank()) {
                    onImportWorkspaceBackupJson(raw)
                } else {
                    onShowMessage("Selected backup file is empty")
                }
            }
        }
    }

    val saveApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val srcApk = File(context.applicationInfo.sourceDir)
                        require(srcApk.exists() && srcApk.canRead()) { "APK source unavailable" }
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            srcApk.inputStream().use { input ->
                                input.copyTo(out)
                            }
                        } ?: error("Cannot open destination")
                    }.isSuccess
                }
                onShowMessage(if (ok) "OXY-4.1.apk saved to Google Drive / Files" else "Could not export APK file")
            }
        }
    }

    val installedGgufPath = remember(installedLocalModels) {
        installedLocalModels.firstOrNull { it.format == LocalModelFormat.GGUF }?.absolutePath
    }

    Scaffold(
        containerColor = palette.bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Models & Settings",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = palette.textPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.bg)
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                SectionHeader("Appearance (3-Mode Theme)", palette)

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Palette, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Canvas Theme", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OxyThemeMode.entries.forEach { mode ->
                                val active = mode == settings.themeMode
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = if (active) palette.accentCta else palette.surface,
                                    border = BorderStroke(1.dp, if (active) palette.accentCta else palette.border),
                                    modifier = Modifier
                                        .clickable { onSelectThemeMode(mode) }
                                        .testTag("theme_mode_${mode.name.lowercase()}")
                                ) {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (active) palette.onAccentCta else palette.textPrimary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                SectionHeader("AI Engine (Zero API Keys)", palette)

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        OxyEngineMode.entries.forEachIndexed { idx, mode ->
                            val selected = mode == settings.engineMode
                            val icon = when (mode) {
                                OxyEngineMode.ON_DEVICE -> Icons.Rounded.Memory
                                OxyEngineMode.LOCAL_SERVER -> Icons.Rounded.Dns
                                OxyEngineMode.CLOUD_PRO -> Icons.Rounded.CloudDone
                                OxyEngineMode.CLOUD_FAST -> Icons.Rounded.FlashOn
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectEngineMode(mode) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                                    .testTag("engine_option_${mode.name.lowercase()}")
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = if (selected) palette.accentCta else palette.textSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mode.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary
                                    )
                                    Text(
                                        text = mode.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary
                                    )
                                }
                                RadioButton(
                                    selected = selected,
                                    onClick = { onSelectEngineMode(mode) },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = palette.accentCta,
                                        unselectedColor = palette.textSecondary
                                    )
                                )
                            }
                            if (idx < OxyEngineMode.entries.lastIndex) {
                                HorizontalDivider(color = palette.borderSubtle)
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-fallback if local model/server is offline",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary
                            )
                            Text(
                                text = if (settings.autoFallbackToCloud) {
                                    "Uses built-in zero-key backup automatically when offline local engine isn't active"
                                } else {
                                    "Strict 100% Local-Only mode (never uses cloud backup)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Switch(
                            checked = settings.autoFallbackToCloud,
                            onCheckedChange = onToggleAutoFallback,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = palette.onAccentCta,
                                checkedTrackColor = palette.accentCta,
                                uncheckedThumbColor = palette.textSecondary,
                                uncheckedTrackColor = palette.surfaceHigh
                            ),
                            modifier = Modifier.testTag("auto_fallback_switch")
                        )
                    }
                }

                SectionHeader("Context Size (16K Default) & Tuning", palette)

                ModelTuningSection(
                    settings = settings,
                    palette = palette,
                    onUpdateContextLength = onUpdateContextLength,
                    onUpdateTemperature = onUpdateTemperature,
                    onUpdateMaxTokens = onUpdateMaxTokens
                )

                SectionHeader("On-Device Offline Models (Download & Run)", palette)

                OnDeviceModelDownloaderSection(
                    settings = settings,
                    installedModels = installedLocalModels,
                    downloadProgress = modelDownloadProgress,
                    palette = palette,
                    onDownloadSpec = onDownloadLocalModel,
                    onDownloadCustomUrl = onDownloadCustomModelUrl,
                    onCancelDownload = onCancelModelDownload,
                    onActivateModel = onActivateInstalledModel,
                    onDeleteModel = onDeleteInstalledModel
                )

                SectionHeader("Local Open-Source Server & Auto-Scan LAN", palette)

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = onScanLanServers,
                            enabled = !scanningLan,
                            border = BorderStroke(1.dp, palette.border),
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("scan_lan_servers_button")
                        ) {
                            if (scanningLan) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = palette.textPrimary, strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Scanning localhost & LAN…", color = palette.textPrimary)
                            } else {
                                Icon(Icons.Rounded.Radar, contentDescription = null, tint = palette.green, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Auto-Scan Localhost & Wi-Fi LAN", color = palette.textPrimary)
                            }
                        }

                        if (lanDiscoveredServers.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                lanDiscoveredServers.forEach { srv ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = palette.greenSoft,
                                        border = BorderStroke(1.dp, palette.green.copy(alpha = 0.45f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                serverUrl = srv.url
                                                serverType = srv.serverType
                                                if (srv.models.isNotEmpty()) {
                                                    localModel = srv.models.first()
                                                }
                                                onConnectDiscoveredServer(srv)
                                            }
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            modifier = Modifier.padding(12.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(srv.label, style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                                                Text(
                                                    text = "${srv.latencyMs}ms • ${srv.models.size} model(s)",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = palette.textSecondary
                                                )
                                            }
                                            Text("Connect", style = MaterialTheme.typography.labelMedium, color = palette.green)
                                        }
                                    }
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LocalServerType.entries.forEach { type ->
                                val active = type == serverType
                                val shortPreset = when (type) {
                                    LocalServerType.OLLAMA -> "Ollama (11434)"
                                    LocalServerType.OPENAI_COMPAT -> "Termux llama.cpp (8080)"
                                    LocalServerType.OXY_SERVER -> "OXY Server (8000)"
                                }
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = if (active) palette.accentCta else palette.surface,
                                    border = BorderStroke(1.dp, if (active) palette.accentCta else palette.border),
                                    modifier = Modifier.clickable {
                                        serverType = type
                                        serverUrl = type.defaultEndpointHint
                                    }
                                ) {
                                    Text(
                                        text = shortPreset,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (active) palette.onAccentCta else palette.textPrimary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text("Server Endpoint URL") },
                            placeholder = { Text(serverType.defaultEndpointHint) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("local_server_url_input")
                        )

                        if (serverType != LocalServerType.OXY_SERVER) {
                            OutlinedTextField(
                                value = localModel,
                                onValueChange = { localModel = it },
                                label = { Text("Open-Source Model Name / Tag") },
                                placeholder = { Text("oxy-4.1, qwen2.5:3b, llama3.2:3b") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("local_model_name_input")
                            )
                        }

                        val quickModels = remember(discoveredModels) {
                            (discoveredModels + listOf("oxy-4.1", "qwen2.5:3b", "qwen2.5-coder:3b", "llama3.2:3b"))
                                .distinct()
                        }
                        if (serverType != LocalServerType.OXY_SERVER) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                quickModels.forEach { tag ->
                                    val picked = tag.equals(localModel.trim(), ignoreCase = true)
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (picked) palette.surfaceHigh else palette.sidebarBg,
                                        border = BorderStroke(
                                            1.dp,
                                            if (picked) palette.accentCta else palette.borderSubtle
                                        ),
                                        modifier = Modifier.clickable {
                                            localModel = tag
                                            onSaveLocalServerConfig(serverUrl, serverType, tag)
                                        }
                                    ) {
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (picked) palette.textPrimary else palette.textSecondary,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    onSaveLocalServerConfig(serverUrl, serverType, localModel)
                                    onSelectEngineMode(OxyEngineMode.LOCAL_SERVER)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accentCta,
                                    contentColor = palette.onAccentCta
                                ),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save & Activate", fontWeight = FontWeight.SemiBold)
                            }

                            OutlinedButton(
                                onClick = { onTestConnection(serverUrl, serverType) },
                                enabled = !testingConnection,
                                border = BorderStroke(1.dp, palette.border),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("test_connection_button")
                            ) {
                                if (testingConnection) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = palette.textPrimary,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        Icons.Rounded.NetworkCheck,
                                        contentDescription = null,
                                        tint = palette.textPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Ping Endpoint", color = palette.textPrimary)
                                }
                            }
                        }

                        if (pingResult != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (pingResult.reachable) palette.greenSoft else palette.redContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Icon(
                                        imageVector = if (pingResult.reachable) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (pingResult.reachable) palette.green else palette.red,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = pingResult.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textPrimary
                                    )
                                }
                            }
                        }
                    }
                }

                SectionHeader("OXY 4.1 Model Hub (by ${OxyOpenSourceModelSpec.CREATOR_HANDLE})", palette)

                OxyModelHubExportSection(
                    settings = settings,
                    installedGgufPath = installedGgufPath,
                    palette = palette,
                    onSaveScriptFile = { suggestedName, content ->
                        pendingFileContent = content
                        saveTextDocumentLauncher.launch(suggestedName)
                    }
                )

                SectionHeader("Voice & Hinglish Read-Aloud", palette)

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Rounded.RecordVoiceOver,
                                    contentDescription = null,
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Read-Aloud Speed", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                            }
                            Text(
                                text = String.format(Locale.US, "%.1fx", settings.ttsSpeechRate),
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary
                            )
                        }
                        Slider(
                            value = settings.ttsSpeechRate,
                            onValueChange = onUpdateTtsRate,
                            valueRange = 0.6f..1.8f,
                            colors = SliderDefaults.colors(
                                thumbColor = palette.accentCta,
                                activeTrackColor = palette.accentCta,
                                inactiveTrackColor = palette.surfaceHigh
                            )
                        )
                    }
                }

                SectionHeader("Data Management & Diagnostics", palette)

                BackupAndStorageSection(
                    storageStats = storageStats,
                    lastCrashLog = lastCrashLog,
                    palette = palette,
                    onExportWorkspaceBackup = { exportBackupLauncher.launch("oxy_workspace_backup.json") },
                    onImportWorkspaceBackup = {
                        importBackupLauncher.launch(arrayOf("application/json", "text/plain"))
                    },
                    onClearImageCache = onClearImageCache,
                    onClearAllModels = onClearAllLocalModels,
                    onClearAllChats = onClearAllConversations,
                    onDismissCrashLog = {
                        OxyCrashGuard.clearLastCrash(context)
                        lastCrashLog = null
                    },
                    onSaveApkToDriveOrFiles = { saveApkLauncher.launch("OXY-4.1.apk") },
                    onShareApkToDrive = {
                        scope.launch {
                            val shareUri = withContext(Dispatchers.IO) {
                                runCatching {
                                    val srcApk = File(context.applicationInfo.sourceDir)
                                    require(srcApk.exists() && srcApk.canRead())
                                    val shareDir = File(context.cacheDir, "shared_apks").apply { mkdirs() }
                                    val destApk = File(shareDir, "OXY-4.1.apk")
                                    srcApk.inputStream().use { input ->
                                        destApk.outputStream().use { out -> input.copyTo(out) }
                                    }
                                    FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        destApk
                                    )
                                }.getOrNull()
                            }
                            if (shareUri != null) {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/vnd.android.package-archive"
                                    putExtra(Intent.EXTRA_STREAM, shareUri)
                                    putExtra(Intent.EXTRA_SUBJECT, "OXY 4.1 APK")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, "Save or Share OXY 4.1 APK"))
                            } else {
                                onShowMessage("APK share unavailable in this environment")
                            }
                        }
                    }
                )

                SectionHeader(if (isGuestMode) "Guest Session (On-Device)" else "Account", palette)

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (isGuestMode) {
                            Column {
                                Text(
                                    text = "Guest Mode (No Login)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = "Chats, personas & memory are stored privately on your phone. Sign in with Google anytime to sync across devices.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                            if (signInError != null) {
                                Text(
                                    text = signInError!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.red
                                )
                            }
                            Button(
                                onClick = {
                                    signInError = null
                                    signingIn = true
                                    onGoogleSignInClicked(
                                        context = context,
                                        credentialManager = credentialManager,
                                        onAuthSuccess = {
                                            signingIn = false
                                            onGoogleSignInSuccess()
                                        },
                                        onAuthError = { msg ->
                                            signingIn = false
                                            signInError = msg
                                        },
                                        scope = scope,
                                        onAuthCancelled = { signingIn = false }
                                    )
                                },
                                enabled = !signingIn,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accentCta,
                                    contentColor = palette.onAccentCta
                                ),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_google_sign_in_button")
                            ) {
                                if (signingIn) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = palette.onAccentCta, strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Rounded.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Sign in with Google", fontWeight = FontWeight.SemiBold)
                                }
                            }
                            OutlinedButton(
                                onClick = onExitGuestMode,
                                border = BorderStroke(1.dp, palette.border),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("exit_guest_mode_button")
                            ) {
                                Text("Back to Welcome Screen", color = palette.textSecondary)
                            }
                        } else {
                            Column {
                                Text(
                                    text = userDisplayName?.takeIf { it.isNotBlank() } ?: "Google Account",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = userEmail ?: "Synced with Cloud",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                            OutlinedButton(
                                onClick = onSignOut,
                                border = BorderStroke(1.dp, palette.red.copy(alpha = 0.55f)),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sign_out_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, tint = palette.red, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Sign Out", color = palette.red)
                            }
                        }
                    }
                }

                Text(
                    text = "OXY 4.1 Open-Source AI • Created by MR_GAMING1141",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textTertiary,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, palette: OxyPalette) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = palette.textSecondary,
        modifier = Modifier.padding(start = 4.dp)
    )
}
