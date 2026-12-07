package com.example.ui.screens

import android.content.ClipData
import android.content.Intent
import com.example.BuildConfig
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.core.content.FileProvider
import androidx.credentials.CredentialManager
import com.example.agent.OxyWebDevKnowledgeBase
import com.example.core.OxyCrashGuard
import com.example.data.model.OxyOpenSourceModelSpec
import com.example.data.model.OxySettings
import com.example.data.model.OxyThemeMode
import com.example.data.model.OxyTokenUsageStats
import com.example.ui.auth.onGoogleSignInClicked
import com.example.ui.components.TokenUsageDashboardCard
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.StorageStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EngineSettingsScreen(
    settings: OxySettings,
    isLocalAccount: Boolean,
    userEmail: String?,
    userDisplayName: String?,
    installedModelCount: Int = 0,
    storageStats: StorageStats = StorageStats(),
    tokenUsage: OxyTokenUsageStats = OxyTokenUsageStats(),
    onBack: () -> Unit,
    onOpenModelPicker: () -> Unit = {},
    onUpdateTtsRate: (Float) -> Unit,
    onGoogleSignInSuccess: () -> Unit,
    onSignOut: () -> Unit,
    onSelectThemeMode: (OxyThemeMode) -> Unit = {},
    onUpdateContextLength: (Int) -> Unit = {},
    onUpdateTemperature: (Float) -> Unit = {},
    onUpdateMaxTokens: (Int) -> Unit = {},
    onToggleTurboSpeedMode: (Boolean) -> Unit = {},
    onSelectWebUiTheme: (String) -> Unit = {},
    onResetTokenUsage: () -> Unit = {},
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
                onShowMessage(if (ok) "SKILL.md saved to device" else "Could not write file")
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

    val latestApkFileName = remember {
        "OXY-${BuildConfig.VERSION_NAME}-b${BuildConfig.VERSION_CODE}.apk"
    }
    val latestApkSourceFile = remember(context) {
        val publicSrc = context.applicationInfo.publicSourceDir?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
        publicSrc ?: File(context.applicationInfo.sourceDir)
    }
    val latestApkLabel = remember(latestApkSourceFile, latestApkFileName) {
        val sizeBytes = runCatching { if (latestApkSourceFile.exists()) latestApkSourceFile.length() else 0L }.getOrDefault(0L)
        if (sizeBytes > 0L) {
            val sizeMb = String.format(java.util.Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
            "Latest build ready: $latestApkFileName ($sizeMb)"
        } else {
            "Latest build ready: $latestApkFileName"
        }
    }

    val saveApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val exportedBytes = withContext(Dispatchers.IO) {
                    runCatching {
                        val srcApk = context.applicationInfo.publicSourceDir
                            ?.let { File(it) }
                            ?.takeIf { it.exists() && it.canRead() }
                            ?: File(context.applicationInfo.sourceDir)
                        require(srcApk.exists() && srcApk.canRead()) { "APK source unavailable" }
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            srcApk.inputStream().use { input ->
                                input.copyTo(out, bufferSize = 64 * 1024)
                            }
                            out.flush()
                        } ?: error("Cannot open destination")
                        srcApk.length()
                    }.getOrNull()
                }
                if (exportedBytes != null && exportedBytes > 0L) {
                    val mb = String.format(java.util.Locale.US, "%.1f MB", exportedBytes / (1024.0 * 1024.0))
                    onShowMessage("Saved latest $latestApkFileName ($mb) to Google Drive / Files")
                } else {
                    onShowMessage("Could not export latest APK file")
                }
            }
        }
    }

    Scaffold(
        containerColor = palette.bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Settings",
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
                    .widthIn(max = 720.dp)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                SectionHeader("Offline AI Model", palette)

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Memory,
                                contentDescription = null,
                                tint = palette.green,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = settings.activeModelDisplayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = "$installedModelCount .task model(s) installed • ${settings.contextLength / 1024}K KV • 100% Offline",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                        }

                        Button(
                            onClick = onOpenModelPicker,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentCta,
                                contentColor = palette.onAccentCta
                            ),
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_open_model_picker_button")
                        ) {
                            Text("Choose or Download Offline Model", fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                SectionHeader("Usage & Token Counter", palette)

                TokenUsageDashboardCard(
                    usage = tokenUsage,
                    palette = palette,
                    syncedAccountEmail = if (!isLocalAccount) userEmail else null,
                    onResetUsage = onResetTokenUsage
                )

                SectionHeader("Appearance", palette)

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

                SectionHeader("Context Window & Tuning", palette)

                ModelTuningSection(
                    settings = settings,
                    palette = palette,
                    onUpdateContextLength = onUpdateContextLength,
                    onUpdateTemperature = onUpdateTemperature,
                    onUpdateMaxTokens = onUpdateMaxTokens
                )

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Speed,
                                    contentDescription = null,
                                    tint = palette.green,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Turbo Cool Mode",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary
                                    )
                                    Text(
                                        text = "Keeps local GPU/NPU idle while online and throttles UI updates to reduce device heat.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary
                                    )
                                }
                            }
                            Switch(
                                checked = settings.turboSpeedMode,
                                onCheckedChange = onToggleTurboSpeedMode,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = palette.onAccentCta,
                                    checkedTrackColor = palette.green
                                ),
                                modifier = Modifier.testTag("settings_turbo_speed_switch")
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = palette.geminiBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Default Web Dev UI Theme",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OxyWebDevKnowledgeBase.builtInThemes.forEach { theme ->
                                val active = theme.id == settings.preferredWebUiThemeId
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = if (active) palette.accentCta else palette.surface,
                                    border = BorderStroke(1.dp, if (active) palette.accentCta else palette.border),
                                    modifier = Modifier
                                        .clickable { onSelectWebUiTheme(theme.id) }
                                        .testTag("settings_web_theme_${theme.id}")
                                ) {
                                    Text(
                                        text = theme.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (active) palette.onAccentCta else palette.textPrimary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                SectionHeader("Voice & Read-Aloud", palette)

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
                                Text("Speech Speed", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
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

                SectionHeader("Agent Spec (${OxyOpenSourceModelSpec.CREATOR_HANDLE})", palette)

                OxySkillSpecSection(
                    settings = settings,
                    palette = palette,
                    onSaveSpecFile = { suggestedName, content ->
                        pendingFileContent = content
                        saveTextDocumentLauncher.launch(suggestedName)
                    }
                )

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
                    latestApkLabel = latestApkLabel,
                    onSaveApkToDriveOrFiles = { saveApkLauncher.launch(latestApkFileName) },
                    onShareApkToDrive = {
                        scope.launch {
                            val shareUri = withContext(Dispatchers.IO) {
                                runCatching {
                                    val srcApk = context.applicationInfo.publicSourceDir
                                        ?.let { File(it) }
                                        ?.takeIf { it.exists() && it.canRead() }
                                        ?: File(context.applicationInfo.sourceDir)
                                    require(srcApk.exists() && srcApk.canRead()) { "APK source unavailable" }
                                    val shareDir = File(context.cacheDir, "shared_apks").apply { mkdirs() }
                                    // Purge any older cached APK files so only the latest build is shared.
                                    shareDir.listFiles()?.forEach { oldFile ->
                                        runCatching { oldFile.delete() }
                                    }
                                    val destApk = File(shareDir, latestApkFileName)
                                    srcApk.inputStream().use { input ->
                                        destApk.outputStream().use { out ->
                                            input.copyTo(out, bufferSize = 64 * 1024)
                                            out.flush()
                                        }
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
                                    putExtra(Intent.EXTRA_SUBJECT, "OXY ${BuildConfig.VERSION_NAME} Latest APK")
                                    clipData = ClipData.newUri(context.contentResolver, latestApkFileName, shareUri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, "Save or Share $latestApkFileName"))
                            } else {
                                onShowMessage("APK share unavailable in this environment")
                            }
                        }
                    }
                )

                SectionHeader(if (isLocalAccount) "Local Account" else "Google Account", palette)

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.composerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (isLocalAccount) {
                            Column {
                                Text(
                                    text = userDisplayName?.takeIf { it.isNotBlank() } ?: "Offline Builder",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = "Private local profile on this device. Optional Google Sign-In backs up chats & personas.",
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
                                    Icon(Icons.AutoMirrored.Rounded.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Sign in with Google", fontWeight = FontWeight.SemiBold)
                                }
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
                                Text("Switch Account / Sign Out", color = palette.red)
                            }
                        } else {
                            Column {
                                Text(
                                    text = userDisplayName?.takeIf { it.isNotBlank() } ?: "Google Account",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = userEmail ?: "Workspace backup active",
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
                    text = "OXY 4.1 Offline AI • Created by ${OxyOpenSourceModelSpec.CREATOR_HANDLE}",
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
