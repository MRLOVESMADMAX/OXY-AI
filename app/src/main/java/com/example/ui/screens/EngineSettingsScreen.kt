package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Terminal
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import com.example.agent.ServerPingResult
import com.example.data.model.LocalServerType
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxyOpenSourceModelSpec
import com.example.data.model.OxySettings
import com.example.ui.auth.onGoogleSignInClicked
import com.example.ui.theme.ChatGptBg
import com.example.ui.theme.ChatGptBorder
import com.example.ui.theme.ChatGptBorderSubtle
import com.example.ui.theme.ChatGptCodeBg
import com.example.ui.theme.ChatGptCodeHeader
import com.example.ui.theme.ChatGptComposerBg
import com.example.ui.theme.ChatGptGreen
import com.example.ui.theme.ChatGptGreenSoft
import com.example.ui.theme.ChatGptOnWhite
import com.example.ui.theme.ChatGptRed
import com.example.ui.theme.ChatGptRedContainer
import com.example.ui.theme.ChatGptSidebarBg
import com.example.ui.theme.ChatGptSurface
import com.example.ui.theme.ChatGptSurfaceHigh
import com.example.ui.theme.ChatGptTextPrimary
import com.example.ui.theme.ChatGptTextSecondary
import com.example.ui.theme.ChatGptTextTertiary
import com.example.ui.theme.ChatGptWhite
import com.example.ui.theme.JetBrainsMonoFontFamily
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
    onSignOut: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var signingIn by remember { mutableStateOf(false) }
    var signInError by remember { mutableStateOf<String?>(null) }

    var serverUrl by remember(settings.localServerUrl) { mutableStateOf(settings.localServerUrl) }
    var serverType by remember(settings.localServerType) { mutableStateOf(settings.localServerType) }
    var localModel by remember(settings.localModelName) { mutableStateOf(settings.localModelName) }

    var modelHubTab by remember { mutableIntStateOf(0) }
    var copiedNotice by remember { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = ChatGptBg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Models & Settings",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = ChatGptTextPrimary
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
                            tint = ChatGptTextPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ChatGptBg)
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
                SectionHeader("AI Engine (Zero API Keys)")

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ChatGptComposerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        OxyEngineMode.entries.forEachIndexed { idx, mode ->
                            val selected = mode == settings.engineMode
                            val icon = when (mode) {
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
                                    tint = if (selected) ChatGptWhite else ChatGptTextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mode.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = ChatGptTextPrimary
                                    )
                                    Text(
                                        text = mode.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ChatGptTextSecondary
                                    )
                                }
                                RadioButton(
                                    selected = selected,
                                    onClick = { onSelectEngineMode(mode) },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = ChatGptWhite,
                                        unselectedColor = ChatGptTextSecondary
                                    )
                                )
                            }
                            if (idx < OxyEngineMode.entries.lastIndex) {
                                HorizontalDivider(color = ChatGptBorderSubtle)
                            }
                        }
                    }
                }

                // Auto-Fallback Toggle
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ChatGptComposerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-fallback if local server is offline",
                                style = MaterialTheme.typography.titleSmall,
                                color = ChatGptTextPrimary
                            )
                            Text(
                                text = if (settings.autoFallbackToCloud) {
                                    "Uses built-in zero-key backup automatically when Ollama/Termux isn't running"
                                } else {
                                    "Strict 100% Local-Only mode (never uses cloud backup)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = ChatGptTextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Switch(
                            checked = settings.autoFallbackToCloud,
                            onCheckedChange = onToggleAutoFallback,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ChatGptOnWhite,
                                checkedTrackColor = ChatGptWhite,
                                uncheckedThumbColor = ChatGptTextSecondary,
                                uncheckedTrackColor = ChatGptSurfaceHigh
                            ),
                            modifier = Modifier.testTag("auto_fallback_switch")
                        )
                    }
                }

                // Local Open-Source Server Connection
                SectionHeader("Local Open-Source Model Server")

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ChatGptComposerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Run unlimited open-source models with zero rate limits via Ollama (PC/Termux), on-device llama.cpp GGUF, or oxy_server.py.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ChatGptTextSecondary
                        )

                        // Quick Backend Presets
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
                                    color = if (active) ChatGptWhite else ChatGptSurface,
                                    border = BorderStroke(1.dp, if (active) ChatGptWhite else ChatGptBorder),
                                    modifier = Modifier.clickable {
                                        serverType = type
                                        serverUrl = type.defaultEndpointHint
                                    }
                                ) {
                                    Text(
                                        text = shortPreset,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (active) ChatGptOnWhite else ChatGptTextPrimary,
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

                        // Quick Model Chips (discovered + recommended)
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
                                        color = if (picked) ChatGptSurfaceHigh else ChatGptSidebarBg,
                                        border = BorderStroke(
                                            1.dp,
                                            if (picked) ChatGptWhite else ChatGptBorderSubtle
                                        ),
                                        modifier = Modifier.clickable {
                                            localModel = tag
                                            onSaveLocalServerConfig(serverUrl, serverType, tag)
                                        }
                                    ) {
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (picked) ChatGptWhite else ChatGptTextSecondary,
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
                                    containerColor = ChatGptWhite,
                                    contentColor = ChatGptOnWhite
                                ),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save & Activate", fontWeight = FontWeight.SemiBold)
                            }

                            OutlinedButton(
                                onClick = { onTestConnection(serverUrl, serverType) },
                                enabled = !testingConnection,
                                border = BorderStroke(1.dp, ChatGptBorder),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("test_connection_button")
                            ) {
                                if (testingConnection) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = ChatGptTextPrimary,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        Icons.Rounded.NetworkCheck,
                                        contentDescription = null,
                                        tint = ChatGptTextPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Ping & Scan", color = ChatGptTextPrimary)
                                }
                            }
                        }

                        if (pingResult != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (pingResult.reachable) ChatGptGreenSoft else ChatGptRedContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(12.dp)
                                ) {
                                    Icon(
                                        imageVector = if (pingResult.reachable) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (pingResult.reachable) ChatGptGreen else ChatGptRed,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = pingResult.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ChatGptTextPrimary
                                    )
                                }
                            }
                        }
                    }
                }

                // OXY 4.1 Open-Source Model Hub (Created by MR_GAMING1141)
                SectionHeader("OXY 4.1 Open-Source Model Hub (by ${OxyOpenSourceModelSpec.CREATOR_HANDLE})")

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ChatGptComposerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = null,
                                tint = ChatGptWhite,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Build & Run Your Own `oxy-4.1` Open-Source Model",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ChatGptTextPrimary
                                )
                                Text(
                                    text = "100% open-source weights • Zero API keys • Owned by MR_GAMING1141",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ChatGptTextSecondary
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Modelfile", "Ollama CLI", "Termux On-Device").forEachIndexed { idx, label ->
                                val active = modelHubTab == idx
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = if (active) ChatGptWhite else ChatGptSurface,
                                    modifier = Modifier.clickable { modelHubTab = idx }
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                        ),
                                        color = if (active) ChatGptOnWhite else ChatGptTextPrimary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }

                        val (snippetHeader, snippetBody) = when (modelHubTab) {
                            0 -> "Modelfile (oxy-4.1)" to OxyOpenSourceModelSpec.ollamaModelfile
                            1 -> "bash • Ollama Setup" to OxyOpenSourceModelSpec.ollamaSetupCommands
                            else -> "bash • Termux Vivo T5x 5G Offline" to OxyOpenSourceModelSpec.termuxOnDeviceCommands
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ChatGptCodeBg,
                            border = BorderStroke(1.dp, ChatGptBorderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(ChatGptCodeHeader)
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = snippetHeader,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ChatGptTextSecondary
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clickable {
                                                clipboard.setText(AnnotatedString(snippetBody))
                                                copiedNotice = "Copied $snippetHeader"
                                            }
                                            .padding(horizontal = 6.dp, vertical = 3.dp)
                                            .testTag("copy_oxy_model_snippet")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ContentCopy,
                                            contentDescription = "Copy snippet",
                                            tint = ChatGptTextPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Copy",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ChatGptTextPrimary
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(12.dp)
                                ) {
                                    Text(
                                        text = snippetBody,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                        color = ChatGptTextPrimary
                                    )
                                }
                            }
                        }

                        if (copiedNotice != null) {
                            Text(
                                text = copiedNotice!!,
                                style = MaterialTheme.typography.labelSmall,
                                color = ChatGptGreen
                            )
                        }
                    }
                }

                // Voice Read-Aloud Settings
                SectionHeader("Voice & Hinglish Read-Aloud")

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ChatGptComposerBg,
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
                                    tint = ChatGptTextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Read-Aloud Speed", style = MaterialTheme.typography.titleSmall, color = ChatGptTextPrimary)
                            }
                            Text(
                                text = String.format(Locale.US, "%.1fx", settings.ttsSpeechRate),
                                style = MaterialTheme.typography.labelMedium,
                                color = ChatGptTextSecondary
                            )
                        }
                        Slider(
                            value = settings.ttsSpeechRate,
                            onValueChange = onUpdateTtsRate,
                            valueRange = 0.6f..1.8f,
                            colors = SliderDefaults.colors(
                                thumbColor = ChatGptWhite,
                                activeTrackColor = ChatGptWhite,
                                inactiveTrackColor = ChatGptSurfaceHigh
                            )
                        )
                    }
                }

                // Account & Sync
                SectionHeader(if (isGuestMode) "Guest Session (On-Device)" else "Account")

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ChatGptComposerBg,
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
                                    color = ChatGptTextPrimary
                                )
                                Text(
                                    text = "Chats, personas & memory are stored privately on your phone. Sign in with Google anytime to sync across devices.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ChatGptTextSecondary
                                )
                            }
                            if (signInError != null) {
                                Text(
                                    text = signInError!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ChatGptRed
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
                                    containerColor = ChatGptWhite,
                                    contentColor = ChatGptOnWhite
                                ),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_google_sign_in_button")
                            ) {
                                if (signingIn) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ChatGptOnWhite, strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Rounded.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Sign in with Google", fontWeight = FontWeight.SemiBold)
                                }
                            }
                            OutlinedButton(
                                onClick = onExitGuestMode,
                                border = BorderStroke(1.dp, ChatGptBorder),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("exit_guest_mode_button")
                            ) {
                                Text("Back to Welcome Screen", color = ChatGptTextSecondary)
                            }
                        } else {
                            Column {
                                Text(
                                    text = userDisplayName?.takeIf { it.isNotBlank() } ?: "Google Account",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ChatGptTextPrimary
                                )
                                Text(
                                    text = userEmail ?: "Synced with Cloud",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ChatGptTextSecondary
                                )
                            }
                            OutlinedButton(
                                onClick = onSignOut,
                                border = BorderStroke(1.dp, ChatGptRed.copy(alpha = 0.55f)),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sign_out_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, tint = ChatGptRed, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Sign Out", color = ChatGptRed)
                            }
                        }
                    }
                }

                Text(
                    text = "OXY 4.1 Open-Source AI • Created by MR_GAMING1141",
                    style = MaterialTheme.typography.bodySmall,
                    color = ChatGptTextTertiary,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = ChatGptTextSecondary,
        modifier = Modifier.padding(start = 4.dp)
    )
}
