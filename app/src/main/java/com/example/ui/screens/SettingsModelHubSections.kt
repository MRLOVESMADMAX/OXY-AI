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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FileOpen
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.OxyOpenSourceModelSpec
import com.example.data.model.OxySettings
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.OxyPalette
import com.example.viewmodel.StorageStats
import java.util.Locale
import kotlin.math.abs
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
                    text = "On-Device KV Window & Sampling",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Context Window", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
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
                            text = if (preset == OxySettings.MAX_CONTEXT_LENGTH) "32K (Max)" else "${preset / 1024}K",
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
                    val snapped = OxySettings.CONTEXT_PRESETS.minByOrNull { abs(it - raw) }
                        ?: OxySettings.DEFAULT_CONTEXT_LENGTH
                    onUpdateContextLength(snapped)
                },
                valueRange = OxySettings.MIN_CONTEXT_LENGTH.toFloat()..OxySettings.MAX_CONTEXT_LENGTH.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = palette.accentCta,
                    activeTrackColor = palette.accentCta,
                    inactiveTrackColor = palette.surfaceHigh
                ),
                modifier = Modifier.testTag("context_length_slider")
            )

            Text(
                text = "Maximum 32K local KV (auto-scaled to RAM) & full 1M context online. Lower to 1K–4K offline only if low RAM.",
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
                    val step = if (raw <= 4096f) 256f else 2048f
                    val snapped = ((raw / step).roundToInt() * step.toInt())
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
fun OxySkillSpecSection(
    settings: OxySettings,
    palette: OxyPalette,
    onSaveSpecFile: (suggestedFileName: String, content: String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var copiedNotice by remember { mutableStateOf<String?>(null) }

    val skillMd = remember(settings.contextLength) {
        OxyOpenSourceModelSpec.buildSkillMd(settings.contextLength)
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
                        text = "OXY 4.1 Agent Specification (SKILL.md)",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Synced to ${settings.contextLength / 1024}K KV cache • By ${OxyOpenSourceModelSpec.CREATOR_HANDLE}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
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
                            text = "SKILL.md • OXY 4.1 Offline Agent",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFB3B9C5)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clickable {
                                        clipboard.setText(AnnotatedString(skillMd))
                                        copiedNotice = "Copied SKILL.md"
                                    }
                                    .padding(horizontal = 4.dp, vertical = 3.dp)
                                    .testTag("copy_oxy_model_snippet")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy SKILL.md",
                                    tint = Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Copy",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clickable { onSaveSpecFile("SKILL.md", skillMd) }
                                    .padding(horizontal = 4.dp, vertical = 3.dp)
                                    .testTag("export_oxy_model_snippet")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SaveAlt,
                                    contentDescription = "Save SKILL.md",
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
                                        putExtra(Intent.EXTRA_SUBJECT, "SKILL.md")
                                        putExtra(Intent.EXTRA_TEXT, skillMd)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share SKILL.md"))
                                },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "Share SKILL.md",
                                    tint = Color(0xFFB3B9C5),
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
                            text = skillMd,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = Color(0xFFE6EDF3)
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
    latestApkLabel: String = "",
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
                text = "Downloaded .task Models (${storageStats.installedModelCount}): ${formatBytesHuman(storageStats.localModelsBytes)} • Thumbnails: ${formatBytesHuman(storageStats.imageCacheBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )

            if (latestApkLabel.isNotBlank()) {
                Text(
                    text = latestApkLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.geminiCyan
                )
            }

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
                    colors = ButtonDefaults.buttonColors(containerColor = palette.red, contentColor = Color.White)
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
