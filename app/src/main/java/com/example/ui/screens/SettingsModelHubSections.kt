package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.DownloadableModelSpec
import com.example.data.model.InstalledLocalModel
import com.example.data.model.LocalModelFormat
import com.example.data.model.ModelDownloadProgress
import com.example.data.model.OxyOpenSourceModelSpec
import com.example.data.model.OxySettings
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.OxyPalette
import com.example.viewmodel.StorageStats
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelTuningSection(
    settings: OxySettings,
    palette: OxyPalette,
    onUpdateContextLength: (Int) -> Unit,
    onUpdateTemperature: (Float) -> Unit,
    onUpdateMaxTokens: (Int) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.composerBg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Tune, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Device Context & Inference Tuning",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Context Window (Editable)", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                Text(
                    text = "${settings.contextLength / 1024}K (${settings.contextLength} tokens)",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.green,
                    modifier = Modifier.testTag("context_length_value_label")
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OxySettings.CONTEXT_PRESETS.forEach { preset ->
                    val selected = settings.contextLength == preset
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (selected) palette.accentCta else palette.surface,
                        border = BorderStroke(1.dp, if (selected) palette.accentCta else palette.border),
                        modifier = Modifier
                            .clickable { onUpdateContextLength(preset) }
                            .testTag("context_preset_${preset / 1024}k")
                    ) {
                        Text(
                            text = if (preset == OxySettings.DEFAULT_CONTEXT_LENGTH) "16K (Default)" else "${preset / 1024}K",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = if (selected) palette.onAccentCta else palette.textPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            Slider(
                value = settings.contextLength.toFloat(),
                onValueChange = { raw ->
                    val snapped = ((raw / 2048f).roundToInt() * 2048)
                        .coerceIn(OxySettings.MIN_CONTEXT_LENGTH, OxySettings.MAX_CONTEXT_LENGTH)
                    onUpdateContextLength(snapped)
                },
                valueRange = OxySettings.MIN_CONTEXT_LENGTH.toFloat()..OxySettings.MAX_CONTEXT_LENGTH.toFloat(),
                steps = 14,
                colors = SliderDefaults.colors(
                    thumbColor = palette.accentCta,
                    activeTrackColor = palette.accentCta,
                    inactiveTrackColor = palette.surfaceHigh
                ),
                modifier = Modifier.testTag("context_length_slider")
            )

            Text(
                text = "16K context is active by default across Ollama, llama.cpp & Modelfile. Lower to 4K–8K on 4GB RAM devices if needed.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )

            HorizontalDivider(color = palette.borderSubtle)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Temperature", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                Text(
                    text = String.format(Locale.US, "%.2f", settings.temperature),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )
            }
            Slider(
                value = settings.temperature,
                onValueChange = onUpdateTemperature,
                valueRange = 0.0f..1.5f,
                colors = SliderDefaults.colors(
                    thumbColor = palette.accentCta,
                    activeTrackColor = palette.accentCta,
                    inactiveTrackColor = palette.surfaceHigh
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Max Output Tokens", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                Text(
                    text = "${settings.maxTokens}",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )
            }
            Slider(
                value = settings.maxTokens.toFloat(),
                onValueChange = { raw ->
                    val snapped = ((raw / 512f).roundToInt() * 512)
                        .coerceIn(OxySettings.MIN_OUTPUT_TOKENS, OxySettings.MAX_OUTPUT_TOKENS)
                    onUpdateMaxTokens(snapped)
                },
                valueRange = OxySettings.MIN_OUTPUT_TOKENS.toFloat()..OxySettings.MAX_OUTPUT_TOKENS.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = palette.accentCta,
                    activeTrackColor = palette.accentCta,
                    inactiveTrackColor = palette.surfaceHigh
                )
            )
        }
    }
}

@Composable
fun OnDeviceModelDownloaderSection(
    settings: OxySettings,
    installedModels: List<InstalledLocalModel>,
    downloadProgress: ModelDownloadProgress?,
    palette: OxyPalette,
    onDownloadSpec: (DownloadableModelSpec) -> Unit,
    onDownloadCustomUrl: (String) -> Unit,
    onCancelDownload: () -> Unit,
    onActivateModel: (InstalledLocalModel) -> Unit,
    onDeleteModel: (InstalledLocalModel) -> Unit
) {
    var customUrl by remember { mutableStateOf("") }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.composerBg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Download open-source `.task` weights to run 100% offline directly inside OXY 4.1, or `.gguf` weights for Termux 16K llama-server.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )

            if (downloadProgress != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = downloadProgress.fileName,
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (downloadProgress.isDownloading) {
                                TextButton(onClick = onCancelDownload) {
                                    Text("Cancel", color = palette.red)
                                }
                            }
                        }

                        if (downloadProgress.isDownloading) {
                            val total = downloadProgress.totalBytes
                            val downloaded = downloadProgress.bytesDownloaded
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
                            val speedMb = downloadProgress.speedBytesPerSec / (1024f * 1024f)
                            val dlMb = downloaded / (1024f * 1024f)
                            val totalText = if (total > 0L) String.format(Locale.US, " / %.0f MB", total / (1024f * 1024f)) else ""
                            Text(
                                text = String.format(Locale.US, "%.1f MB%s • %.2f MB/s", dlMb, totalText, speedMb),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary
                            )
                        } else if (downloadProgress.error != null) {
                            Text(
                                text = downloadProgress.error,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.red
                            )
                        }
                    }
                }
            }

            if (installedModels.isNotEmpty()) {
                Text(
                    text = "Installed on Device (${installedModels.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.green
                )

                installedModels.forEach { model ->
                    val isActive = settings.onDeviceModelPath == model.absolutePath ||
                        settings.localModelName == model.fileName
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, if (isActive) palette.green else palette.borderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = model.fileName,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatBytesHuman(model.sizeBytes)} • ${model.format.label}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                            IconButton(onClick = { onActivateModel(model) }) {
                                Icon(
                                    imageVector = if (isActive) Icons.Rounded.CheckCircle else Icons.Rounded.PlayArrow,
                                    contentDescription = "Activate model",
                                    tint = if (isActive) palette.green else palette.textPrimary
                                )
                            }
                            IconButton(onClick = { onDeleteModel(model) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete model",
                                    tint = palette.red
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = palette.borderSubtle)
            }

            Text(
                text = "Open-Source Model Catalog (No API Key)",
                style = MaterialTheme.typography.labelMedium,
                color = palette.textSecondary
            )

            OxyOpenSourceModelSpec.curatedDownloadableModels.forEach { spec ->
                val installed = installedModels.any { it.fileName == spec.fileName }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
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
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = palette.composerBg
                            ) {
                                Text(
                                    text = "${spec.approxSizeLabel} • ${spec.recommendedRamGb}GB+ RAM",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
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
                                color = if (spec.format == LocalModelFormat.MEDIAPIPE_TASK) palette.green else palette.blue,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { onDownloadSpec(spec) },
                                enabled = downloadProgress?.isDownloading != true && !installed,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (installed) palette.greenSoft else palette.accentCta,
                                    contentColor = if (installed) palette.green else palette.onAccentCta
                                ),
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.testTag("download_model_${spec.id}")
                            ) {
                                Icon(
                                    imageVector = if (installed) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (installed) "Installed" else "Download")
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = palette.borderSubtle)

            Text(
                text = "Custom HuggingFace / Direct Model URL (.task or .gguf)",
                style = MaterialTheme.typography.labelMedium,
                color = palette.textSecondary
            )
            OutlinedTextField(
                value = customUrl,
                onValueChange = { customUrl = it },
                placeholder = { Text("https://huggingface.co/.../model.task") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_model_url_input")
            )
            OutlinedButton(
                onClick = { onDownloadCustomUrl(customUrl) },
                enabled = customUrl.isNotBlank() && downloadProgress?.isDownloading != true,
                border = BorderStroke(1.dp, palette.border),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("download_custom_url_button")
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Download From URL", color = palette.textPrimary)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OxyModelHubExportSection(
    settings: OxySettings,
    installedGgufPath: String?,
    palette: OxyPalette,
    onSaveScriptFile: (suggestedFileName: String, content: String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var modelHubTab by remember { mutableIntStateOf(0) }
    var copiedNotice by remember { mutableStateOf<String?>(null) }

    val (snippetHeader, fileName, snippetBody) = remember(
        modelHubTab,
        settings.contextLength,
        settings.temperature,
        installedGgufPath
    ) {
        when (modelHubTab) {
            0 -> Triple(
                "Modelfile (oxy-4.1 • ${settings.contextLength / 1024}K ctx)",
                "Modelfile",
                OxyOpenSourceModelSpec.buildModelfile(settings.contextLength, settings.temperature)
            )
            1 -> Triple(
                "SKILL.md • OXY 4.1 Frontier Spec",
                "SKILL.md",
                OxyOpenSourceModelSpec.buildSkillMd(settings.contextLength)
            )
            2 -> Triple(
                "bash • Ollama Setup",
                "setup_oxy_ollama.sh",
                OxyOpenSourceModelSpec.buildOllamaSetupCommands(settings.contextLength)
            )
            else -> Triple(
                "bash • Termux 16K Offline",
                "launch_oxy_termux.sh",
                OxyOpenSourceModelSpec.buildTermuxScript(settings.contextLength, installedGgufPath)
            )
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.composerBg,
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
                    tint = palette.textPrimary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Export `oxy-4.1` Modelfile, SKILL.md & Scripts",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Synced to ${settings.contextLength / 1024}K context • Owned by MR_GAMING1141",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("Modelfile", "SKILL.md", "Ollama CLI", "Termux Script").forEachIndexed { idx, label ->
                    val active = modelHubTab == idx
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (active) palette.accentCta else palette.surface,
                        modifier = Modifier
                            .clickable { modelHubTab = idx }
                            .testTag("model_hub_tab_$idx")
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (active) palette.onAccentCta else palette.textPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.codeBg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.codeHeader)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = snippetHeader,
                            style = MaterialTheme.typography.labelSmall,
                            color = androidx.compose.ui.graphics.Color(0xFFB3B9C5)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clickable {
                                        clipboard.setText(AnnotatedString(snippetBody))
                                        copiedNotice = "Copied $fileName"
                                    }
                                    .padding(horizontal = 4.dp, vertical = 3.dp)
                                    .testTag("copy_oxy_model_snippet")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy snippet",
                                    tint = androidx.compose.ui.graphics.Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Copy",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = androidx.compose.ui.graphics.Color.White
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clickable { onSaveScriptFile(fileName, snippetBody) }
                                    .padding(horizontal = 4.dp, vertical = 3.dp)
                                    .testTag("export_oxy_model_snippet")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SaveAlt,
                                    contentDescription = "Export file",
                                    tint = palette.green,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Save",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.green
                                )
                            }
                            IconButton(
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, fileName)
                                        putExtra(Intent.EXTRA_TEXT, snippetBody)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share $fileName"))
                                },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "Share snippet",
                                    tint = androidx.compose.ui.graphics.Color(0xFFB3B9C5),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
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
                            color = androidx.compose.ui.graphics.Color(0xFFE6EDF3)
                        )
                    }
                }
            }

            if (copiedNotice != null) {
                Text(
                    text = copiedNotice!!,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.green
                )
            }
        }
    }
}

@Composable
fun BackupAndStorageSection(
    storageStats: StorageStats,
    lastCrashLog: String?,
    palette: OxyPalette,
    onExportWorkspaceBackup: () -> Unit,
    onImportWorkspaceBackup: () -> Unit,
    onClearImageCache: () -> Unit,
    onClearAllModels: () -> Unit,
    onClearAllChats: () -> Unit,
    onDismissCrashLog: () -> Unit,
    onSaveApkToDriveOrFiles: () -> Unit = {},
    onShareApkToDrive: () -> Unit = {}
) {
    val clipboard = LocalClipboardManager.current
    var showConfirmClearChats by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.composerBg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Storage, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Backup, APK Export & Storage", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
            }

            Text(
                text = "Downloaded Models (${storageStats.installedModelCount}): ${formatBytesHuman(storageStats.localModelsBytes)} • Image Thumbnails: ${formatBytesHuman(storageStats.imageCacheBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onSaveApkToDriveOrFiles,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.greenSoft,
                        contentColor = palette.green
                    ),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("save_apk_to_drive_button")
                ) {
                    Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save APK to Drive", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = onShareApkToDrive,
                    border = BorderStroke(1.dp, palette.border),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("share_apk_button")
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share APK", color = palette.textPrimary, maxLines = 1)
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onExportWorkspaceBackup,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentCta,
                        contentColor = palette.onAccentCta
                    ),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("export_workspace_backup_button")
                ) {
                    Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Export JSON")
                }

                OutlinedButton(
                    onClick = onImportWorkspaceBackup,
                    border = BorderStroke(1.dp, palette.border),
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("import_workspace_backup_button")
                ) {
                    Icon(Icons.Rounded.FileOpen, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Restore JSON", color = palette.textPrimary)
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onClearImageCache,
                    border = BorderStroke(1.dp, palette.border),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Clear Cache", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                }
                if (storageStats.installedModelCount > 0) {
                    OutlinedButton(
                        onClick = onClearAllModels,
                        border = BorderStroke(1.dp, palette.red.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Remove Models", style = MaterialTheme.typography.labelSmall, color = palette.red)
                    }
                }
                OutlinedButton(
                    onClick = { showConfirmClearChats = true },
                    border = BorderStroke(1.dp, palette.red.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Clear Chats", style = MaterialTheme.typography.labelSmall, color = palette.red)
                }
            }

            if (!lastCrashLog.isNullOrBlank()) {
                HorizontalDivider(color = palette.borderSubtle)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.redContainer,
                    border = BorderStroke(1.dp, palette.red.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.BugReport, contentDescription = null, tint = palette.red, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Last Crash Diagnostic", style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
                            }
                            Row {
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(lastCrashLog)) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy crash log", tint = palette.textPrimary, modifier = Modifier.size(15.dp))
                                }
                                IconButton(onClick = onDismissCrashLog, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Clear crash log", tint = palette.textSecondary, modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                        Text(
                            text = lastCrashLog.take(360),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = palette.textPrimary
                        )
                    }
                }
            }
        }
    }

    if (showConfirmClearChats) {
        AlertDialog(
            onDismissRequest = { showConfirmClearChats = false },
            containerColor = palette.sidebarBg,
            title = { Text("Delete all conversations?", color = palette.textPrimary) },
            text = { Text("This clears all chat threads from your current workspace.", color = palette.textSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmClearChats = false
                        onClearAllChats()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.red, contentColor = androidx.compose.ui.graphics.Color.White)
                ) {
                    Text("Delete All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmClearChats = false }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }
}

private fun formatBytesHuman(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024f * 1024f * 1024f))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024f)
    else -> "$bytes B"
}
