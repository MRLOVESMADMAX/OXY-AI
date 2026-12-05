package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.DeviceRamInfo
import com.example.data.model.DownloadableModelSpec
import com.example.data.model.InstalledLocalModel
import com.example.data.model.ModelDownloadPhase
import com.example.data.model.ModelDownloadProgress
import com.example.data.model.OxyOpenSourceModelSpec
import com.example.data.model.OxySettings
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerScreen(
    settings: OxySettings,
    accountLabel: String,
    installedModels: List<InstalledLocalModel>,
    downloadProgress: ModelDownloadProgress?,
    canNavigateBackToChat: Boolean,
    deviceRamInfo: DeviceRamInfo = DeviceRamInfo(),
    onBackToChat: () -> Unit,
    onEnterChat: () -> Unit,
    onDownloadSpec: (DownloadableModelSpec) -> Unit,
    onDownloadCustomUrl: (String) -> Unit,
    onCancelDownload: () -> Unit,
    onActivateModel: (InstalledLocalModel) -> Unit,
    onDeleteModel: (InstalledLocalModel) -> Unit,
    onSignOut: () -> Unit
) {
    val palette = OxyTheme.palette
    var showCustomUrlCard by remember { mutableStateOf(false) }
    var customUrl by remember { mutableStateOf("") }

    val activeInstalled = remember(installedModels, settings.onDeviceModelPath) {
        installedModels.firstOrNull { it.absolutePath == settings.onDeviceModelPath }
    }
    val hasAnyReadyModel = activeInstalled != null || installedModels.isNotEmpty()

    BackHandler {
        if (canNavigateBackToChat) {
            onBackToChat()
        } else {
            onSignOut()
        }
    }

    Scaffold(
        containerColor = palette.bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.bg),
                navigationIcon = {
                    if (canNavigateBackToChat) {
                        IconButton(
                            onClick = onBackToChat,
                            modifier = Modifier.testTag("model_picker_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back to chat",
                                tint = palette.textPrimary
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onSignOut,
                            modifier = Modifier.testTag("model_picker_signout_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Logout,
                                contentDescription = "Switch account",
                                tint = palette.textSecondary
                            )
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "Choose AI Model",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary
                        )
                        Text(
                            text = "$accountLabel • 100% Offline",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = palette.bg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier.widthIn(max = 720.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (activeInstalled != null) {
                            Button(
                                onClick = onEnterChat,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accentCta,
                                    contentColor = palette.onAccentCta
                                ),
                                shape = RoundedCornerShape(26.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("enter_chat_button")
                            ) {
                                Text(
                                    text = "Start Chatting (${settings.activeModelDisplayName})",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        } else if (installedModels.isNotEmpty()) {
                            Button(
                                onClick = {
                                    onActivateModel(installedModels.first())
                                    onEnterChat()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accentCta,
                                    contentColor = palette.onAccentCta
                                ),
                                shape = RoundedCornerShape(26.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("enter_chat_button")
                            ) {
                                Text(
                                    text = "Activate ${installedModels.first().fileName} & Chat",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = onEnterChat,
                                border = BorderStroke(1.dp, palette.border),
                                shape = RoundedCornerShape(26.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("skip_to_chat_button")
                            ) {
                                Text(
                                    text = "Open Workspace (Download Later)",
                                    color = palette.textSecondary,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }
            }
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
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (hasAnyReadyModel) palette.greenSoft else palette.composerBg,
                    border = BorderStroke(
                        1.dp,
                        if (hasAnyReadyModel) palette.green.copy(alpha = 0.45f) else palette.border
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (hasAnyReadyModel) palette.green.copy(alpha = 0.2f) else palette.surfaceHigh,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (hasAnyReadyModel) Icons.Rounded.CheckCircle else Icons.Rounded.Memory,
                                    contentDescription = null,
                                    tint = if (hasAnyReadyModel) palette.green else palette.textPrimary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (activeInstalled != null) {
                                    "Ready: ${settings.activeModelDisplayName}"
                                } else {
                                    "Download an offline .task / .litertlm model"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary
                            )
                            Text(
                                text = buildString {
                                    if (activeInstalled != null) {
                                        append("Runs privately on your phone with zero cloud AI.")
                                    } else {
                                        append("Pick a model below to download once and chat offline.")
                                    }
                                    append(" • ${deviceRamInfo.summaryLabel}")
                                    if (deviceRamInfo.isEightGbTier) {
                                        append(" (Qwen 2.5 3B 8GB ready)")
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = downloadProgress != null && downloadProgress.phase != ModelDownloadPhase.IDLE) {
                    downloadProgress?.let { dp ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.composerBg,
                            border = BorderStroke(
                                1.dp,
                                if (dp.phase == ModelDownloadPhase.ERROR) palette.red.copy(alpha = 0.5f) else palette.border
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("model_download_status_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = dp.fileName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (dp.isDownloading) {
                                        TextButton(
                                            onClick = onCancelDownload,
                                            modifier = Modifier.testTag("cancel_model_download_button")
                                        ) {
                                            Text("Cancel", color = palette.red)
                                        }
                                    }
                                }

                                when {
                                    dp.isDownloading -> {
                                        val total = dp.totalBytes
                                        val downloaded = dp.bytesDownloaded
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
                                        val speedMb = dp.speedBytesPerSec / (1024f * 1024f)
                                        val dlMb = downloaded / (1024f * 1024f)
                                        val totalText = if (total > 0L) {
                                            String.format(Locale.US, " / %.0f MB", total / (1024f * 1024f))
                                        } else ""
                                        Text(
                                            text = String.format(Locale.US, "%.1f MB%s • %.2f MB/s", dlMb, totalText, speedMb),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textSecondary
                                        )
                                    }
                                    dp.phase == ModelDownloadPhase.ERROR -> {
                                        Text(
                                            text = dp.error ?: "Download failed",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.red
                                        )
                                    }
                                    dp.phase == ModelDownloadPhase.CANCELLED -> {
                                        Text(
                                            text = "Download cancelled.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textSecondary
                                        )
                                    }
                                    dp.phase == ModelDownloadPhase.COMPLETED -> {
                                        Text(
                                            text = "Download complete and ready offline!",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.green
                                        )
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    }
                }

                if (installedModels.isNotEmpty()) {
                    Text(
                        text = "Downloaded on Phone (${installedModels.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.green,
                        modifier = Modifier.padding(start = 4.dp)
                    )

                    installedModels.forEachIndexed { idx, model ->
                        val isActive = settings.onDeviceModelPath == model.absolutePath
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.composerBg,
                            border = BorderStroke(1.dp, if (isActive) palette.green else palette.borderSubtle),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onActivateModel(model)
                                    onEnterChat()
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = model.fileName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "${formatPickerBytes(model.sizeBytes)} • ${if (isActive) "Active Model" else "Tap to use"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isActive) palette.green else palette.textSecondary
                                    )
                                }
                                Button(
                                    onClick = {
                                        onActivateModel(model)
                                        onEnterChat()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isActive) palette.greenSoft else palette.accentCta,
                                        contentColor = if (isActive) palette.green else palette.onAccentCta
                                    ),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.testTag("activate_and_enter_chat_$idx")
                                ) {
                                    Icon(
                                        imageVector = if (isActive) Icons.Rounded.CheckCircle else Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (isActive) "Chat" else "Use")
                                }
                                IconButton(onClick = { onDeleteModel(model) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete ${model.fileName}",
                                        tint = palette.red
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = palette.borderSubtle)
                }

                Text(
                    text = "Offline Catalog (.task & .litertlm)",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(start = 4.dp)
                )

                OxyOpenSourceModelSpec.curatedDownloadableModels.forEach { spec ->
                    val installedModel = installedModels.firstOrNull { it.fileName == spec.fileName }
                    val isInstalled = installedModel != null
                    val isActive = installedModel != null && settings.onDeviceModelPath == installedModel.absolutePath

                    ModelCatalogCard(
                        spec = spec,
                        isInstalled = isInstalled,
                        isActive = isActive,
                        isDownloadBusy = downloadProgress?.isDownloading == true,
                        isRecommendedForDeviceRam = deviceRamInfo.isEightGbTier && spec.recommendedRamGb >= 8,
                        palette = palette,
                        onDownload = { onDownloadSpec(spec) },
                        onUse = {
                            if (installedModel != null) {
                                onActivateModel(installedModel)
                                onEnterChat()
                            }
                        }
                    )
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.composerBg,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showCustomUrlCard = !showCustomUrlCard },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Custom HuggingFace / Direct .task URL",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary
                            )
                            Icon(
                                imageVector = if (showCustomUrlCard) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = "Toggle custom URL",
                                tint = palette.textSecondary
                            )
                        }

                        AnimatedVisibility(visible = showCustomUrlCard) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = customUrl,
                                    onValueChange = { customUrl = it },
                                    placeholder = { Text("https://huggingface.co/.../model.task") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("picker_custom_url_input")
                                )
                                OutlinedButton(
                                    onClick = { onDownloadCustomUrl(customUrl) },
                                    enabled = customUrl.isNotBlank() && downloadProgress?.isDownloading != true,
                                    border = BorderStroke(1.dp, palette.border),
                                    shape = RoundedCornerShape(22.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("picker_custom_url_button")
                                ) {
                                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Download .task Model", color = palette.textPrimary)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ModelCatalogCard(
    spec: DownloadableModelSpec,
    isInstalled: Boolean,
    isActive: Boolean,
    isDownloadBusy: Boolean,
    isRecommendedForDeviceRam: Boolean,
    palette: OxyPalette,
    onDownload: () -> Unit,
    onUse: () -> Unit
) {
    val isEightGbTierSpec = spec.recommendedRamGb >= 8
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.composerBg,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isActive -> palette.green
                isRecommendedForDeviceRam -> palette.blue.copy(alpha = 0.6f)
                else -> palette.borderSubtle
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = spec.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isEightGbTierSpec) palette.blue.copy(alpha = 0.16f) else palette.surface,
                    border = if (isEightGbTierSpec) BorderStroke(1.dp, palette.blue.copy(alpha = 0.45f)) else null
                ) {
                    Text(
                        text = "${spec.approxSizeLabel} • ${spec.recommendedRamGb}GB+ RAM",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isEightGbTierSpec) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (isEightGbTierSpec) palette.blue else palette.textSecondary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = spec.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = spec.supportsContextNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.green,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = if (isInstalled) onUse else onDownload,
                    enabled = isInstalled || !isDownloadBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isInstalled) palette.greenSoft else palette.accentCta,
                        contentColor = if (isInstalled) palette.green else palette.onAccentCta
                    ),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.testTag("picker_download_${spec.id}")
                ) {
                    Icon(
                        imageVector = if (isInstalled) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        when {
                            isActive -> "Active • Chat"
                            isInstalled -> "Use Model"
                            else -> "Download"
                        }
                    )
                }
            }
        }
    }
}

private fun formatPickerBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024f * 1024f * 1024f))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024f)
    else -> "$bytes B"
}
