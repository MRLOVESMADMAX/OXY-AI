package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.OxyOwnerAccessPolicy
import com.example.core.OxyTerminalInstallStatus
import com.example.core.OxyTerminalLine
import com.example.core.TerminalLineKind
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OxyOwnerTerminalScreen(
    ownerEmail: String,
    installStatus: OxyTerminalInstallStatus,
    lines: List<OxyTerminalLine>,
    isRunningCommand: Boolean,
    isServerRunning: Boolean,
    activePort: Int,
    hasTermuxInstalled: Boolean,
    onBack: () -> Unit,
    onInstallPack: () -> Unit,
    onUninstallPack: () -> Unit,
    onSubmitInput: (input: String, aiAutoMode: Boolean) -> Unit,
    onOpenTermux: () -> Unit,
    onClearConsole: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    BackHandler(onBack = onBack)

    val palette = OxyTheme.palette
    val clipboard = LocalClipboardManager.current
    var commandInput by rememberSaveable { mutableStateOf("") }
    var aiAutoMode by rememberSaveable { mutableStateOf(true) }
    val listState = rememberLazyListState()

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            listState.animateScrollToItem(lines.lastIndex)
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
                            modifier = Modifier.testTag("owner_terminal_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = palette.textPrimary
                            )
                        }
                    },
                    title = {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Owner Terminal",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = palette.textPrimary
                                )
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = palette.accentCta.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = "PRIVATE",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 0.6.sp
                                        ),
                                        color = palette.accentCta,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "$ownerEmail • port $activePort • ${if (isServerRunning) "API live" else "API idle"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        if (installStatus.isInstalled) {
                            IconButton(
                                onClick = onClearConsole,
                                modifier = Modifier.testTag("owner_terminal_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Clear console",
                                    tint = palette.textSecondary
                                )
                            }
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
                .imePadding()
                .navigationBarsPadding()
        ) {
            if (!installStatus.isInstalled) {
                TerminalDownloadGateCard(
                    ownerEmail = ownerEmail,
                    activePort = activePort,
                    installStatus = installStatus,
                    palette = palette,
                    onInstallPack = onInstallPack,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .padding(16.dp)
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 680.dp)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Quick Automation Action Bar
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        TerminalQuickChip(
                            label = "Auto Setup",
                            accent = true,
                            icon = Icons.Rounded.AutoAwesome,
                            palette = palette,
                            tag = "terminal_chip_auto_setup",
                            onClick = { onSubmitInput("oxy auto $activePort", false) }
                        )
                        TerminalQuickChip(
                            label = if (isServerRunning) "Health :$activePort" else "Start :$activePort",
                            palette = palette,
                            tag = "terminal_chip_start_health",
                            onClick = {
                                onSubmitInput(
                                    if (isServerRunning) "oxy health" else "oxy start $activePort",
                                    false
                                )
                            }
                        )
                        TerminalQuickChip(
                            label = "CF Tunnel",
                            palette = palette,
                            tag = "terminal_chip_tunnel",
                            onClick = { onSubmitInput("oxy tunnel quick", false) }
                        )
                        if (hasTermuxInstalled) {
                            TerminalQuickChip(
                                label = "Open Termux",
                                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                palette = palette,
                                tag = "terminal_chip_open_termux",
                                onClick = onOpenTermux
                            )
                        }
                        TerminalQuickChip(
                            label = "Tokens",
                            palette = palette,
                            tag = "terminal_chip_tokens",
                            onClick = { onSubmitInput("oxy tokens", false) }
                        )
                        TerminalQuickChip(
                            label = "Models",
                            palette = palette,
                            tag = "terminal_chip_models",
                            onClick = { onSubmitInput("oxy models", false) }
                        )
                        TerminalQuickChip(
                            label = "Status",
                            palette = palette,
                            tag = "terminal_chip_status",
                            onClick = { onSubmitInput("oxy status", false) }
                        )
                        TerminalQuickChip(
                            label = "Logs",
                            palette = palette,
                            tag = "terminal_chip_logs",
                            onClick = { onSubmitInput("oxy logs", false) }
                        )
                        TerminalQuickChip(
                            label = "Uninstall Pack",
                            palette = palette,
                            tag = "terminal_chip_uninstall",
                            onClick = onUninstallPack
                        )
                    }

                    // Console Output Surface
                    val consoleBg = Color(0xFF0A0E14)
                    val consoleBorder = palette.borderSubtle
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = consoleBg,
                        border = BorderStroke(1.dp, consoleBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(lines, key = { it.id }) { line ->
                                val textColor = when (line.kind) {
                                    TerminalLineKind.COMMAND -> Color(0xFF67E8F9)
                                    TerminalLineKind.SUCCESS -> Color(0xFF4ADE80)
                                    TerminalLineKind.ERROR -> Color(0xFFF87171)
                                    TerminalLineKind.AI_PLAN -> Color(0xFFFBBF24)
                                    TerminalLineKind.INFO -> Color(0xFF94A3B8)
                                    TerminalLineKind.OUTPUT -> Color(0xFFE2E8F0)
                                }
                                Text(
                                    text = line.text,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp
                                    ),
                                    color = textColor,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            clipboard.setText(AnnotatedString(line.text))
                                            onShowMessage("Copied terminal line")
                                        }
                                )
                            }
                            if (isRunningCommand) {
                                item(key = "running_indicator") {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(top = 4.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            color = Color(0xFF67E8F9),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (aiAutoMode) "AI thinking & executing…" else "Executing…",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = FontFamily.Monospace
                                            ),
                                            color = Color(0xFF94A3B8)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Input Bar with AI Auto Mode Switch
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.composerBg,
                        border = BorderStroke(
                            1.dp,
                            if (aiAutoMode) palette.accentCta.copy(alpha = 0.55f) else palette.borderSubtle
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (aiAutoMode) palette.accentCta.copy(alpha = 0.16f) else palette.surfaceHigh,
                                    border = BorderStroke(
                                        1.dp,
                                        if (aiAutoMode) palette.accentCta.copy(alpha = 0.5f) else palette.borderSubtle
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { aiAutoMode = !aiAutoMode }
                                        .testTag("owner_terminal_ai_toggle")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (aiAutoMode) Icons.Rounded.AutoAwesome else Icons.Rounded.Terminal,
                                            contentDescription = null,
                                            tint = if (aiAutoMode) palette.accentCta else palette.textSecondary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (aiAutoMode) "AI Auto ON" else "Shell CLI",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (aiAutoMode) palette.accentCta else palette.textSecondary
                                        )
                                    }
                                }

                                Text(
                                    text = if (aiAutoMode) {
                                        "Tell AI anything (e.g. \"auto setup endpoint\", \"check tokens\", \"start on 8000\")"
                                    } else {
                                        "Direct CLI mode (`oxy auto`, `oxy status`, `oxy tokens`, `help`)"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (aiAutoMode) "AI>" else "$",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = if (aiAutoMode) palette.accentCta else palette.green
                                )
                                Box(modifier = Modifier.weight(1f)) {
                                    if (commandInput.isEmpty()) {
                                        Text(
                                            text = if (aiAutoMode) {
                                                "auto setup endpoint, check tokens, or test https://…"
                                            } else {
                                                "oxy health"
                                            },
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontFamily = FontFamily.Monospace
                                            ),
                                            color = palette.textTertiary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    BasicTextField(
                                        value = commandInput,
                                        onValueChange = { commandInput = it },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = FontFamily.Monospace,
                                            color = palette.textPrimary
                                        ),
                                        cursorBrush = SolidColor(palette.accentCta),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                        keyboardActions = KeyboardActions(
                                            onSend = {
                                                val toRun = commandInput.trim()
                                                if (toRun.isNotEmpty() && !isRunningCommand) {
                                                    commandInput = ""
                                                    onSubmitInput(toRun, aiAutoMode)
                                                }
                                            }
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("owner_terminal_input")
                                    )
                                }
                                IconButton(
                                    enabled = commandInput.isNotBlank() && !isRunningCommand,
                                    onClick = {
                                        val toRun = commandInput.trim()
                                        if (toRun.isNotEmpty()) {
                                            commandInput = ""
                                            onSubmitInput(toRun, aiAutoMode)
                                        }
                                    },
                                    modifier = Modifier.testTag("owner_terminal_run_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = "Run command",
                                        tint = if (commandInput.isNotBlank() && !isRunningCommand) {
                                            palette.accentCta
                                        } else {
                                            palette.textTertiary
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalDownloadGateCard(
    ownerEmail: String,
    activePort: Int,
    installStatus: OxyTerminalInstallStatus,
    palette: OxyPalette,
    onInstallPack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = modifier
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(20.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.accentCta.copy(alpha = 0.14f))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = palette.accentCta,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Download Owner Terminal",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Exclusive to $ownerEmail",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }

            Text(
                text = "Install the private OXY Owner Terminal workspace to automate your port $activePort API server, generate Cloudflare Tunnel configs, run live HTTPS health tests, inspect token usage analytics, and tell AI to execute commands automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.composerBg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    TerminalModuleBullet("AI Auto-Executor — say plain English to run server & tunnel tasks", palette)
                    TerminalModuleBullet("One-step automatic endpoint & Cloudflare Tunnel setup (`oxy auto`)", palette)
                    TerminalModuleBullet("Public HTTPS URL verifier & token usage diagnostics", palette)
                    TerminalModuleBullet("Sandboxed diagnostics & zero-tok/s-drop health probes", palette)
                }
            }

            if (installStatus.isDownloading) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { installStatus.downloadProgress.coerceIn(0f, 1f) },
                        color = palette.accentCta,
                        trackColor = palette.surfaceHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                    Text(
                        text = installStatus.downloadStage.ifBlank { "Installing workspace…" },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary
                    )
                }
            }

            Button(
                onClick = onInstallPack,
                enabled = !installStatus.isDownloading,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accentCta,
                    contentColor = palette.onAccentCta
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("download_owner_terminal_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.CloudDownload,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (installStatus.isDownloading) "Installing Terminal Pack…" else "Download & Install Terminal",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = palette.green,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Hidden from all other accounts. Verified via ${OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL}.",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary
                )
            }
        }
    }
}

@Composable
private fun TerminalModuleBullet(text: String, palette: OxyPalette) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = palette.green,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = palette.textPrimary
        )
    }
}

@Composable
private fun TerminalQuickChip(
    label: String,
    palette: OxyPalette,
    tag: String,
    accent: Boolean = false,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (accent) palette.accentCta.copy(alpha = 0.16f) else palette.surface,
        border = BorderStroke(
            1.dp,
            if (accent) palette.accentCta.copy(alpha = 0.55f) else palette.borderSubtle
        ),
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (accent) palette.accentCta else palette.textSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = if (accent) palette.accentCta else palette.textPrimary
            )
        }
    }
}
