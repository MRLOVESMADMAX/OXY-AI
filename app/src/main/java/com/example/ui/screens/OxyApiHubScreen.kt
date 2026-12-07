package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import com.example.core.OxyApiRequestLog
import com.example.core.OxyApiServerRuntime
import com.example.core.OxyApiServerState
import com.example.core.OxyPairedDevice
import com.example.core.OxyPendingPairRequest
import com.example.core.OxyRemoteModelInfo
import com.example.core.OxyServerPingResult
import com.example.data.model.OxySettings
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.RemotePairUiState
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Terminal
import com.example.viewmodel.AutoEndpointSetupState
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OxyApiHubScreen(
    settings: OxySettings,
    serverState: OxyApiServerState,
    autoSetupState: AutoEndpointSetupState = AutoEndpointSetupState(),
    remotePairState: RemotePairUiState,
    remotePingResult: OxyServerPingResult?,
    isPingingRemote: Boolean,
    remoteHostModels: List<OxyRemoteModelInfo>,
    isSwitchingRemoteModel: Boolean,
    hasLocalOfflineModel: Boolean,
    isSuperOwner: Boolean = false,
    onAutoSetupEndpoint: () -> Unit = {},
    onSaveAndVerifyPublicUrl: (String) -> Unit = {},
    onClearPublicUrl: () -> Unit = {},
    onOpenOwnerTerminal: () -> Unit = {},
    onBack: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onToggleServer: () -> Unit,
    onRegenerateKey: () -> Unit,
    onUpdatePort: (Int) -> Unit,
    onToggleRequireApproval: (Boolean) -> Unit,
    onRevokeDevice: (String) -> Unit,
    onClearLogs: () -> Unit,
    onPairRemote: (urlOrSyncCode: String, apiKey: String) -> Unit,
    onToggleRemoteEnabled: (Boolean) -> Unit,
    onDisconnectRemote: () -> Unit,
    onPingRemote: () -> Unit,
    onRefreshRemoteModels: () -> Unit,
    onSelectRemoteModel: (OxyRemoteModelInfo) -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler(onBack = onBack)

    LaunchedEffect(Unit) {
        onRefreshNetwork()
    }

    val palette = OxyTheme.palette
    val clipboard = LocalClipboardManager.current
    var selectedTab by rememberSaveable {
        mutableIntStateOf(if (settings.remoteApiEnabled && !serverState.isRunning) 1 else 0)
    }
    val effectiveShareEndpoint = settings.apiPublicEndpointUrl
        .takeIf { it.isNotBlank() }
        ?: serverState.endpointUrl

    LaunchedEffect(selectedTab, settings.remoteApiBaseUrl) {
        if (selectedTab == 1 && settings.remoteApiBaseUrl.isNotBlank()) {
            onPingRemote()
            onRefreshRemoteModels()
        }
    }

    Scaffold(
        containerColor = palette.bg,
        topBar = {
            Column(modifier = Modifier.background(palette.bg)) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.bg),
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("api_hub_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back to chat",
                                tint = palette.textPrimary
                            )
                        }
                    },
                    title = {
                        Text(
                            text = "OXY API Server",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary
                        )
                    },
                    actions = {
                        if (isSuperOwner) {
                            IconButton(
                                onClick = onOpenOwnerTerminal,
                                modifier = Modifier.testTag("api_hub_owner_terminal_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Terminal,
                                    contentDescription = "Open Owner Terminal",
                                    tint = palette.accentCta
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                onRefreshNetwork()
                                onShowMessage("Refreshed Wi-Fi address")
                            },
                            modifier = Modifier.testTag("api_hub_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh local IP address",
                                tint = palette.textSecondary
                            )
                        }
                    }
                )
                HorizontalDivider(color = palette.borderSubtle, thickness = 0.75.dp)
            }
        }
    ) { innerPadding ->
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .navigationBarsPadding()
            ) {
                item {
                    ApiModeTabSwitcher(
                        selectedTab = selectedTab,
                        isHosting = serverState.isRunning,
                        isRemoteConnected = settings.isRemoteServerConfigured,
                        palette = palette,
                        onSelectTab = { selectedTab = it }
                    )
                }

                if (selectedTab == 0) {
                    item {
                        AutoHttpsEndpointCard(
                            activePort = settings.apiServerPort,
                            publicUrl = settings.apiPublicEndpointUrl,
                            autoSetupState = autoSetupState,
                            palette = palette,
                            onAutoSetup = onAutoSetupEndpoint,
                            onPasteAndVerify = {
                                val clip = clipboard.getText()?.text.orEmpty()
                                onSaveAndVerifyPublicUrl(clip)
                            },
                            onSaveAndVerifyManual = onSaveAndVerifyPublicUrl,
                            onClearPublicUrl = onClearPublicUrl,
                            onCopyTunnelCommand = { cmd ->
                                clipboard.setText(AnnotatedString(cmd))
                                onShowMessage("Copied auto Cloudflare Tunnel command")
                            }
                        )
                    }

                    item {
                        HostServerStatusCard(
                            settings = settings,
                            serverState = serverState,
                            hasLocalOfflineModel = hasLocalOfflineModel,
                            palette = palette,
                            onToggleServer = onToggleServer,
                            onOpenModelPicker = onOpenModelPicker,
                            onCopyEndpoint = {
                                clipboard.setText(AnnotatedString(effectiveShareEndpoint))
                                onShowMessage("Copied server URL")
                            }
                        )
                    }

                    item {
                        HostApiKeyAndSyncCard(
                            endpointUrl = effectiveShareEndpoint,
                            apiKey = settings.apiServerKey.ifBlank { serverState.apiKey },
                            palette = palette,
                            onCopyKey = { key ->
                                clipboard.setText(AnnotatedString(key))
                                onShowMessage("Copied OXY API key")
                            },
                            onCopySyncCode = { syncCode ->
                                clipboard.setText(AnnotatedString(syncCode))
                                onShowMessage(
                                    if (effectiveShareEndpoint.startsWith("https://", ignoreCase = true)) {
                                        "Copied HTTPS Sync Code — works from any network!"
                                    } else {
                                        "Copied Sync Code — paste on your other device"
                                    }
                                )
                            },
                            onRegenerateKey = onRegenerateKey
                        )
                    }

                    item {
                        HostSecurityAndPortCard(
                            port = settings.apiServerPort,
                            requireApproval = settings.apiRequireApproval,
                            palette = palette,
                            onToggleRequireApproval = onToggleRequireApproval,
                            onUpdatePort = onUpdatePort
                        )
                    }

                    item {
                        PairedDevicesCard(
                            devices = serverState.pairedDevices,
                            palette = palette,
                            onRevoke = onRevokeDevice
                        )
                    }

                    item {
                        LiveApiActivityLogCard(
                            logs = serverState.recentLogs,
                            palette = palette,
                            onClear = onClearLogs
                        )
                    }

                    item {
                        OpenAiEndpointReferenceCard(
                            endpointUrl = effectiveShareEndpoint,
                            modelName = settings.localModelDisplayName,
                            palette = palette,
                            onCopySnippet = { snippet ->
                                clipboard.setText(AnnotatedString(snippet))
                                onShowMessage("Copied API integration snippet")
                            }
                        )
                    }
                } else {
                    if (settings.remoteApiBaseUrl.isNotBlank()) {
                        item {
                            ActiveRemoteConnectionCard(
                                settings = settings,
                                pingResult = remotePingResult,
                                isPinging = isPingingRemote,
                                remoteModels = remoteHostModels,
                                isSwitchingModel = isSwitchingRemoteModel,
                                palette = palette,
                                onToggleEnabled = onToggleRemoteEnabled,
                                onPing = onPingRemote,
                                onRefreshModels = onRefreshRemoteModels,
                                onSelectModel = onSelectRemoteModel,
                                onDisconnect = onDisconnectRemote
                            )
                        }
                    }

                    item {
                        ConnectRemoteDeviceCard(
                            initialUrl = settings.remoteApiBaseUrl,
                            initialKey = settings.remoteApiKey,
                            pairState = remotePairState,
                            palette = palette,
                            onPasteClipboard = {
                                clipboard.getText()?.text.orEmpty()
                            },
                            onPair = onPairRemote,
                            onShowMessage = onShowMessage
                        )
                    }

                    item {
                        HowItWorksInfoCard(palette = palette)
                    }
                }
            }
        }
    }
}

@Composable
private fun ApiModeTabSwitcher(
    selectedTab: Int,
    isHosting: Boolean,
    isRemoteConnected: Boolean,
    palette: OxyPalette,
    onSelectTab: (Int) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ApiTabSegment(
                label = if (isHosting) "Host Server • Live" else "Host Server",
                selected = selectedTab == 0,
                dotColor = if (isHosting) palette.green else null,
                palette = palette,
                tag = "api_tab_host",
                onClick = { onSelectTab(0) },
                modifier = Modifier.weight(1f)
            )
            ApiTabSegment(
                label = if (isRemoteConnected) "Connect • Synced" else "Connect Device",
                selected = selectedTab == 1,
                dotColor = if (isRemoteConnected) palette.green else null,
                palette = palette,
                tag = "api_tab_connect",
                onClick = { onSelectTab(1) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ApiTabSegment(
    label: String,
    selected: Boolean,
    dotColor: androidx.compose.ui.graphics.Color?,
    palette: OxyPalette,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) palette.accentCta else androidx.compose.ui.graphics.Color.Transparent,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 10.dp)
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = if (selected) palette.onAccentCta else palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HostServerStatusCard(
    settings: OxySettings,
    serverState: OxyApiServerState,
    hasLocalOfflineModel: Boolean,
    palette: OxyPalette,
    onToggleServer: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onCopyEndpoint: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (serverState.isRunning) palette.green.copy(alpha = 0.55f) else palette.borderSubtle
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (serverState.isRunning) palette.green.copy(alpha = 0.16f) else palette.surfaceHigh)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Dns,
                        contentDescription = null,
                        tint = if (serverState.isRunning) palette.green else palette.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (serverState.isRunning) palette.green else palette.textTertiary)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (serverState.isRunning) "Server Running on Wi-Fi" else "Server Stopped",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary
                        )
                    }
                    Text(
                        text = if (hasLocalOfflineModel) {
                            "Serving ${settings.localModelDisplayName} in background"
                        } else {
                            "Select an offline model first to host"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
                if (serverState.isRunning) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (serverState.isModelWarm) {
                            palette.green.copy(alpha = 0.14f)
                        } else {
                            palette.surfaceHigh
                        },
                        border = BorderStroke(
                            1.dp,
                            if (serverState.isModelWarm) palette.green.copy(alpha = 0.45f) else palette.borderSubtle
                        )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = if (serverState.isModelWarm) palette.green else palette.textTertiary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (serverState.isModelWarm) {
                                    "${serverState.activeBackend} • Warm"
                                } else {
                                    "Warming…"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = if (serverState.isModelWarm) palette.green else palette.textSecondary
                            )
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.composerBg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "HOST ENDPOINT",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textTertiary
                        )
                        Text(
                            text = serverState.endpointUrl,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium
                            ),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onCopyEndpoint,
                        modifier = Modifier.testTag("copy_server_endpoint_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy server URL",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (serverState.isRunning) {
                val activeDisplay = if (serverState.queuedRequests > 0) {
                    "${serverState.activeRequests}+${serverState.queuedRequests}"
                } else {
                    serverState.activeRequests.toString()
                }
                val tpsDisplay = if (serverState.avgTokensPerSec > 0f) {
                    String.format(Locale.US, "%.1f", serverState.avgTokensPerSec)
                } else {
                    "—"
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    StatPill(
                        label = if (serverState.queuedRequests > 0) "Active+Q" else "Active",
                        value = activeDisplay,
                        palette = palette,
                        modifier = Modifier.weight(1f)
                    )
                    StatPill(
                        label = "Served",
                        value = serverState.totalServedRequests.toString(),
                        palette = palette,
                        modifier = Modifier.weight(1f)
                    )
                    StatPill(
                        label = "Avg tok/s",
                        value = tpsDisplay,
                        palette = palette,
                        modifier = Modifier.weight(1f)
                    )
                    StatPill(
                        label = "Paired",
                        value = serverState.pairedDevices.size.toString(),
                        palette = palette,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (!serverState.lastError.isNullOrBlank()) {
                Text(
                    text = serverState.lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.red
                )
            }

            if (!hasLocalOfflineModel) {
                OutlinedButton(
                    onClick = onOpenModelPicker,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("api_open_model_picker_button")
                ) {
                    Text("Download / Select Offline Model", color = palette.textPrimary)
                }
            }

            Button(
                onClick = onToggleServer,
                enabled = hasLocalOfflineModel || serverState.isRunning,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (serverState.isRunning) palette.red else palette.accentCta,
                    contentColor = if (serverState.isRunning) androidx.compose.ui.graphics.Color.White else palette.onAccentCta
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("toggle_api_server_button")
            ) {
                Icon(
                    imageVector = if (serverState.isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (serverState.isRunning) "Stop OXY API Server" else "Start OXY API Server",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                )
            }
        }
    }
}

@Composable
private fun HostApiKeyAndSyncCard(
    endpointUrl: String,
    apiKey: String,
    palette: OxyPalette,
    onCopyKey: (String) -> Unit,
    onCopySyncCode: (String) -> Unit,
    onRegenerateKey: () -> Unit
) {
    var revealKey by remember { mutableStateOf(false) }
    val maskedKey = remember(apiKey, revealKey) {
        when {
            apiKey.isBlank() -> "Generating…"
            revealKey -> apiKey
            apiKey.length <= 12 -> "•".repeat(apiKey.length)
            else -> "${apiKey.take(8)}••••••••••••${apiKey.takeLast(4)}"
        }
    }
    val syncCode = remember(endpointUrl, apiKey) {
        if (apiKey.isBlank()) "" else OxyApiServerRuntime.encodeSyncBundle(endpointUrl, apiKey)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Key,
                    contentDescription = null,
                    tint = palette.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "OXY API Key & Sync Code",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary
                )
            }

            Text(
                text = "Share the 1-tap Sync Code with your other phone so it can send prompts here while this device runs the offline model.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.composerBg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                ) {
                    Text(
                        text = maskedKey,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { revealKey = !revealKey },
                        modifier = Modifier.testTag("toggle_reveal_api_key_button")
                    ) {
                        Icon(
                            imageVector = if (revealKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (revealKey) "Hide API key" else "Show API key",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { if (apiKey.isNotBlank()) onCopyKey(apiKey) },
                        modifier = Modifier.testTag("copy_api_key_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy API key",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = { if (syncCode.isNotBlank()) onCopySyncCode(syncCode) },
                    enabled = syncCode.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.surfaceHigh,
                        contentColor = palette.textPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("copy_sync_code_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy Sync Code", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = onRegenerateKey,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("regenerate_api_key_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = palette.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Rotate", color = palette.textPrimary)
                }
            }
        }
    }
}

@Composable
private fun HostSecurityAndPortCard(
    port: Int,
    requireApproval: Boolean,
    palette: OxyPalette,
    onToggleRequireApproval: (Boolean) -> Unit,
    onUpdatePort: (Int) -> Unit
) {
    var portText by remember(port) { mutableStateOf(port.toString()) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = palette.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Sync Approval & Port",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Require Allow Popup",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Ask for confirmation on this screen before a new device can sync via OXY API.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
                Switch(
                    checked = requireApproval,
                    onCheckedChange = onToggleRequireApproval,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = palette.onAccentCta,
                        checkedTrackColor = palette.green
                    ),
                    modifier = Modifier.testTag("require_approval_switch")
                )
            }

            HorizontalDivider(color = palette.borderSubtle)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { next -> portText = next.filter { it.isDigit() }.take(5) },
                    label = { Text("Server Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        focusedBorderColor = palette.accentCta,
                        unfocusedBorderColor = palette.borderSubtle
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("api_port_input")
                )
                OutlinedButton(
                    onClick = {
                        val parsed = portText.toIntOrNull()
                        if (parsed != null && parsed in 1024..65535) {
                            onUpdatePort(parsed)
                        }
                    },
                    enabled = (portText.toIntOrNull() ?: 0) in 1024..65535 && portText.toIntOrNull() != port,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("apply_api_port_button")
                ) {
                    Text("Apply", color = palette.textPrimary)
                }
            }
        }
    }
}

@Composable
private fun PairedDevicesCard(
    devices: List<OxyPairedDevice>,
    palette: OxyPalette,
    onRevoke: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Devices,
                    contentDescription = null,
                    tint = palette.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Approved Devices (${devices.size})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textPrimary
                )
            }

            if (devices.isEmpty()) {
                Text(
                    text = "No paired devices yet. Start the server, paste the Sync Code on your other phone, and tap Allow when the popup appears.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            } else {
                devices.forEachIndexed { idx, device ->
                    if (idx > 0) HorizontalDivider(color = palette.borderSubtle)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = device.deviceName,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${device.ipAddress} • ${device.requestCount} req",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = palette.textSecondary
                            )
                        }
                        IconButton(
                            onClick = { onRevoke(device.deviceId) },
                            modifier = Modifier.testTag("revoke_device_${device.deviceId}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Revoke ${device.deviceName}",
                                tint = palette.red,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveApiActivityLogCard(
    logs: List<OxyApiRequestLog>,
    palette: OxyPalette,
    onClear: () -> Unit
) {
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Live API Activity (${logs.size})",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                }
                if (logs.isNotEmpty()) {
                    TextButton(
                        onClick = onClear,
                        modifier = Modifier.testTag("clear_api_logs_button")
                    ) {
                        Text("Clear", color = palette.textSecondary)
                    }
                }
            }

            if (logs.isEmpty()) {
                Text(
                    text = "Incoming API calls, pairings, and speeds appear here in real time. Prompts and keys are never logged.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            } else {
                logs.take(8).forEachIndexed { idx, entry ->
                    if (idx > 0) HorizontalDivider(color = palette.borderSubtle)
                    val statusColor = when {
                        entry.statusCode in 200..299 -> palette.green
                        entry.statusCode == 429 || entry.statusCode == 403 || entry.statusCode == 401 -> palette.red
                        else -> palette.textSecondary
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = statusColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = entry.statusCode.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = statusColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${entry.method} ${entry.path}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val tpsPart = if (entry.tokensPerSec > 0f) {
                                " • ${String.format(Locale.US, "%.1f", entry.tokensPerSec)} tok/s"
                            } else ""
                            Text(
                                text = "${entry.deviceName} • ${entry.latencyMs}ms$tpsPart",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = timeFormat.format(Date(entry.timestampMs)),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = palette.textTertiary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OpenAiEndpointReferenceCard(
    endpointUrl: String,
    modelName: String,
    palette: OxyPalette,
    onCopySnippet: (String) -> Unit
) {
    var snippetTab by rememberSaveable { mutableIntStateOf(0) }
    val safeModel = modelName.ifBlank { "oxy-local" }

    val snippet = remember(endpointUrl, safeModel, snippetTab) {
        when (snippetTab) {
            1 -> """from openai import OpenAI

client = OpenAI(
    base_url="$endpointUrl/v1",
    api_key="<OXY_API_KEY>",
    default_headers={"X-Oxy-Device-Id": "my-pc"}
)
res = client.chat.completions.create(
    model="$safeModel",
    messages=[{"role": "user", "content": "Hello OXY!"}]
)
print(res.choices[0].message.content)"""
            2 -> """const res = await fetch("$endpointUrl/v1/chat/completions", {
  method: "POST",
  headers: {
    "Content-Type": "application/json",
    "Authorization": "Bearer <OXY_API_KEY>",
    "X-Oxy-Device-Id": "web-client"
  },
  body: JSON.stringify({
    model: "$safeModel",
    messages: [{ role: "user", content: "Hello OXY!" }]
  })
});
console.log(await res.json());"""
            else -> """curl -X POST "$endpointUrl/v1/chat/completions" \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer <OXY_API_KEY>" \
  -H "X-Oxy-Device-Id: cli-device" \
  -d '{"model":"$safeModel","messages":[{"role":"user","content":"Hello OXY!"}]}'"""
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "OpenAI-Compatible API",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                }
                IconButton(
                    onClick = { onCopySnippet(snippet) },
                    modifier = Modifier.testTag("copy_api_snippet_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy API snippet",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf("cURL", "Python", "JS").forEachIndexed { idx, label ->
                    val selected = snippetTab == idx
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (selected) palette.accentCta else palette.composerBg,
                        border = BorderStroke(1.dp, if (selected) palette.accentCta else palette.borderSubtle),
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { snippetTab = idx }
                            .testTag("api_snippet_tab_${label.lowercase(Locale.US)}")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selected) palette.onAccentCta else palette.textSecondary
                            )
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.codeBg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = palette.textSecondary,
                    modifier = Modifier.padding(12.dp)
                )
            }

            Text(
                text = "Endpoints: GET /v1/health • GET /v1/status • GET /v1/models • POST /v1/models/select • POST /v1/chat/completions",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = palette.textTertiary
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveRemoteConnectionCard(
    settings: OxySettings,
    pingResult: OxyServerPingResult?,
    isPinging: Boolean,
    remoteModels: List<OxyRemoteModelInfo>,
    isSwitchingModel: Boolean,
    palette: OxyPalette,
    onToggleEnabled: (Boolean) -> Unit,
    onPing: () -> Unit,
    onRefreshModels: () -> Unit,
    onSelectModel: (OxyRemoteModelInfo) -> Unit,
    onDisconnect: () -> Unit
) {
    val active = settings.isRemoteServerConfigured

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (active) palette.green.copy(alpha = 0.55f) else palette.borderSubtle
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = if (active) palette.green else palette.textTertiary,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = settings.remoteServerName.ifBlank { "Paired OXY Server" },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                    Text(
                        text = "${settings.remoteModelName.ifBlank { "Offline Model" }} • ${settings.remoteApiBaseUrl}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (pingResult != null) {
                val pingColor = if (pingResult.online) palette.green else palette.red
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = pingColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, pingColor.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val statusLine = if (pingResult.online) {
                        val warmTag = if (pingResult.isModelWarm) "Warm" else "Cold"
                        val speedTag = if (pingResult.avgTokensPerSec > 0f) {
                            " • ${String.format(Locale.US, "%.1f", pingResult.avgTokensPerSec)} tok/s"
                        } else ""
                        "Online • ${pingResult.latencyMs} ms • ${pingResult.backend} ($warmTag)$speedTag"
                    } else {
                        "Offline • ${pingResult.errorMessage ?: "Host unreachable"}"
                    }
                    Text(
                        text = statusLine,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = pingColor,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Use Remote Server for Chat",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = palette.textPrimary
                    )
                    Text(
                        text = if (active) "Chats run on your host device and stream live here" else "Paused — using this device's local model",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
                Switch(
                    checked = settings.remoteApiEnabled,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = palette.onAccentCta,
                        checkedTrackColor = palette.green
                    ),
                    modifier = Modifier.testTag("toggle_remote_routing_switch")
                )
            }

            HorizontalDivider(color = palette.borderSubtle)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Host Device Models",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary
                        )
                    }
                    if (isSwitchingModel) {
                        CircularProgressIndicator(
                            color = palette.green,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        IconButton(
                            onClick = onRefreshModels,
                            modifier = Modifier.testTag("refresh_remote_models_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh host models",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                if (remoteModels.isEmpty()) {
                    Text(
                        text = "Tap Refresh or Test Ping to load models installed on your host device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textTertiary
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        remoteModels.forEach { model ->
                            FilterChip(
                                selected = model.isActive,
                                enabled = !isSwitchingModel,
                                onClick = { if (!model.isActive) onSelectModel(model) },
                                label = {
                                    val sizeLabel = if (model.sizeMb > 0) " (${model.sizeMb} MB)" else ""
                                    Text(
                                        text = "${model.id}$sizeLabel",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.green.copy(alpha = 0.16f),
                                    selectedLabelColor = palette.green,
                                    containerColor = palette.composerBg,
                                    labelColor = palette.textPrimary
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = !isSwitchingModel,
                                    selected = model.isActive,
                                    borderColor = palette.borderSubtle,
                                    selectedBorderColor = palette.green.copy(alpha = 0.55f)
                                ),
                                modifier = Modifier.testTag("remote_model_chip_${model.fileName}")
                            )
                        }
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onPing,
                    enabled = !isPinging,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("ping_remote_server_button")
                ) {
                    if (isPinging) {
                        CircularProgressIndicator(
                            color = palette.textPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.NetworkCheck,
                            contentDescription = null,
                            tint = palette.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test Ping", color = palette.textPrimary, maxLines = 1)
                }

                OutlinedButton(
                    onClick = onDisconnect,
                    border = BorderStroke(1.dp, palette.red.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("disconnect_remote_server_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LinkOff,
                        contentDescription = null,
                        tint = palette.red,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Disconnect", color = palette.red, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ConnectRemoteDeviceCard(
    initialUrl: String,
    initialKey: String,
    pairState: RemotePairUiState,
    palette: OxyPalette,
    onPasteClipboard: () -> String,
    onPair: (String, String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    var urlInput by rememberSaveable(initialUrl) { mutableStateOf(initialUrl) }
    var keyInput by rememberSaveable(initialKey) { mutableStateOf(initialKey) }
    var showKey by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Pair with Host Device",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                }

                TextButton(
                    onClick = {
                        val pasted = onPasteClipboard().trim()
                        val bundle = OxyApiServerRuntime.parseSyncBundle(pasted)
                        if (bundle != null) {
                            urlInput = bundle.first
                            keyInput = bundle.second
                            onShowMessage("Filled Host URL & API Key from Sync Code")
                        } else if (pasted.isNotBlank()) {
                            urlInput = pasted
                            onShowMessage("Pasted into Host URL field")
                        } else {
                            onShowMessage("Clipboard is empty")
                        }
                    },
                    modifier = Modifier.testTag("paste_sync_code_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentPaste,
                        contentDescription = null,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Paste Sync Code", color = palette.textPrimary)
                }
            }

            OutlinedTextField(
                value = urlInput,
                onValueChange = { next ->
                    val parsed = OxyApiServerRuntime.parseSyncBundle(next)
                    if (parsed != null) {
                        urlInput = parsed.first
                        keyInput = parsed.second
                    } else {
                        urlInput = next
                    }
                },
                label = { Text("Host URL or Sync Code") },
                placeholder = { Text("https://your-tunnel.trycloudflare.com") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    focusedBorderColor = palette.accentCta,
                    unfocusedBorderColor = palette.borderSubtle
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("remote_url_input")
            )

            OutlinedTextField(
                value = keyInput,
                onValueChange = { keyInput = it.trim() },
                label = { Text("OXY API Key") },
                placeholder = { Text("oxy_...") },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showKey) "Hide key" else "Show key",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    focusedBorderColor = palette.accentCta,
                    unfocusedBorderColor = palette.borderSubtle
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("remote_api_key_input")
            )

            if (!pairState.statusMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (pairState.isError) palette.red.copy(alpha = 0.14f) else palette.surfaceHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        if (pairState.isPairing) {
                            CircularProgressIndicator(
                                color = palette.green,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = pairState.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (pairState.isError) palette.red else palette.textPrimary
                        )
                    }
                }
            }

            Button(
                onClick = { onPair(urlInput, keyInput) },
                enabled = !pairState.isPairing && urlInput.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accentCta,
                    contentColor = palette.onAccentCta
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("request_sync_pair_button")
            ) {
                if (pairState.isPairing) {
                    CircularProgressIndicator(
                        color = palette.onAccentCta,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Waiting for Host Approval…")
                } else {
                    Text(
                        text = "Request Sync & Pair",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
        }
    }
}

@Composable
private fun HowItWorksInfoCard(palette: OxyPalette) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = "Run OXY as a Home Server",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = palette.textPrimary
            )
            Text(
                text = "1. Connect both phones to the same Wi-Fi or mobile hotspot.\n" +
                    "2. On your old device, open OXY API → Host Server and tap Start.\n" +
                    "3. Copy the Sync Code, paste it here, and tap Request Sync & Pair.\n" +
                    "4. Tap Allow on the old device's popup — your chats now stream directly from it without draining this phone's battery or storage.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
        }
    }
}

@Composable
private fun StatPill(
    label: String,
    value: String,
    palette: OxyPalette,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = palette.composerBg,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = modifier
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = palette.textPrimary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary
            )
        }
    }
}

/**
 * Global host-side approval popup shown on any screen when another device requests sync via OXY API.
 */
@Composable
fun OxyDeviceApprovalDialog(
    request: OxyPendingPairRequest,
    onAllow: () -> Unit,
    onDeny: () -> Unit
) {
    val palette = OxyTheme.palette
    AlertDialog(
        onDismissRequest = onDeny,
        containerColor = palette.composerBg,
        shape = RoundedCornerShape(22.dp),
        icon = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(palette.green.copy(alpha = 0.16f))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Devices,
                    contentDescription = null,
                    tint = palette.green,
                    modifier = Modifier.size(22.dp)
                )
            }
        },
        title = {
            Text(
                text = "Allow Device API Sync?",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = palette.textPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Another device wants to connect using your OXY API key and run prompts on this device's offline model.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = request.deviceName,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary
                        )
                        Text(
                            text = "IP: ${request.ipAddress}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = palette.textSecondary
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onAllow,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.green,
                    contentColor = androidx.compose.ui.graphics.Color.White
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("approve_device_sync_button")
            ) {
                Text("Allow Sync", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDeny,
                border = BorderStroke(1.dp, palette.borderSubtle),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("deny_device_sync_button")
            ) {
                Text("Deny", color = palette.textSecondary)
            }
        },
        modifier = Modifier.testTag("device_sync_approval_dialog")
    )
}

@Composable
private fun AutoHttpsEndpointCard(
    activePort: Int,
    publicUrl: String,
    autoSetupState: AutoEndpointSetupState,
    palette: OxyPalette,
    onAutoSetup: () -> Unit,
    onPasteAndVerify: () -> Unit,
    onSaveAndVerifyManual: (String) -> Unit,
    onClearPublicUrl: () -> Unit,
    onCopyTunnelCommand: (String) -> Unit
) {
    var manualUrlInput by rememberSaveable(publicUrl) { mutableStateOf(publicUrl) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (autoSetupState.publicHealthy) palette.green.copy(alpha = 0.55f) else palette.accentCta.copy(alpha = 0.4f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (autoSetupState.publicHealthy) palette.green.copy(alpha = 0.16f)
                            else palette.accentCta.copy(alpha = 0.15f)
                        )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Public,
                        contentDescription = null,
                        tint = if (autoSetupState.publicHealthy) palette.green else palette.accentCta,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "1-Tap Automatic HTTPS Endpoint",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Auto-starts port $activePort, checks health & launches Cloudflare Tunnel at low CPU priority",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }

            Button(
                onClick = onAutoSetup,
                enabled = !autoSetupState.isRunning,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accentCta,
                    contentColor = palette.onAccentCta
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("auto_setup_https_endpoint_button")
            ) {
                if (autoSetupState.isRunning) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = palette.onAccentCta,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = autoSetupState.stepLabel.ifBlank { "Setting up endpoint…" },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Auto-Setup Endpoint & Tunnel",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }

            if (autoSetupState.localHealthy || autoSetupState.publicHealthy) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (autoSetupState.localHealthy) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.green.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, palette.green.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = "Local :$activePort OK (${autoSetupState.localLatencyMs}ms)",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = palette.green,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    if (autoSetupState.publicHealthy) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.green.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, palette.green.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = "HTTPS Live (${autoSetupState.publicLatencyMs}ms)",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = palette.green,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            if (!autoSetupState.statusMessage.isNullOrBlank()) {
                Text(
                    text = autoSetupState.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (autoSetupState.isError) palette.red else palette.textSecondary
                )
            }

            HorizontalDivider(color = palette.borderSubtle, thickness = 0.75.dp)

            OutlinedTextField(
                value = manualUrlInput,
                onValueChange = { manualUrlInput = it },
                label = { Text("Public HTTPS Tunnel URL") },
                placeholder = { Text("https://your-tunnel.trycloudflare.com") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    focusedBorderColor = palette.accentCta,
                    unfocusedBorderColor = palette.borderSubtle
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("public_https_url_input")
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    enabled = !autoSetupState.isVerifyingPublic,
                    onClick = onPasteAndVerify,
                    border = BorderStroke(1.dp, palette.accentCta.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("paste_verify_https_button")
                ) {
                    Text(
                        text = if (autoSetupState.isVerifyingPublic) "Verifying…" else "Paste & Verify HTTPS",
                        color = palette.accentCta,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (manualUrlInput.isNotBlank() && manualUrlInput != publicUrl) {
                    Button(
                        enabled = !autoSetupState.isVerifyingPublic,
                        onClick = { onSaveAndVerifyManual(manualUrlInput) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.green,
                            contentColor = androidx.compose.ui.graphics.Color.White
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("save_verify_https_button")
                    ) {
                        Text("Verify", fontWeight = FontWeight.SemiBold)
                    }
                } else if (publicUrl.isNotBlank()) {
                    TextButton(
                        onClick = {
                            manualUrlInput = ""
                            onClearPublicUrl()
                        },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("clear_public_https_button")
                    ) {
                        Text("Reset", color = palette.textSecondary)
                    }
                }
            }

            if (autoSetupState.termuxCommand.isNotBlank()) {
                TextButton(
                    onClick = { onCopyTunnelCommand(autoSetupState.termuxCommand) },
                    modifier = Modifier.testTag("copy_auto_tunnel_cmd_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = palette.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy Termux auto-tunnel command again", color = palette.textSecondary)
                }
            }
        }
    }
}


