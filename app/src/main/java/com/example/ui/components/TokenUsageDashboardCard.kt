package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.OxyTokenUsageStats
import com.example.ui.theme.OxyPalette
import java.util.Locale

internal fun formatCompactTokens(tokens: Long): String {
    val safe = tokens.coerceAtLeast(0L)
    return when {
        safe >= 1_000_000L -> String.format(Locale.US, "%.2fM", safe / 1_000_000.0)
        safe >= 10_000L -> String.format(Locale.US, "%.1fK", safe / 1_000.0)
        safe >= 1_000L -> String.format(Locale.US, "%.2fK", safe / 1_000.0)
        else -> safe.toString()
    }
}

private enum class UsageWindow(val label: String) {
    TODAY("Today"),
    WEEK("7D"),
    MONTH("30D"),
    LIFETIME("All")
}

@Composable
fun TokenUsageDashboardCard(
    usage: OxyTokenUsageStats,
    palette: OxyPalette,
    onResetUsage: () -> Unit,
    @Suppress("UNUSED_PARAMETER") syncedAccountEmail: String? = null,
    modifier: Modifier = Modifier
) {
    var confirmReset by remember { mutableStateOf(false) }
    var selectedWindow by remember { mutableStateOf(UsageWindow.TODAY) }
    var selectedDayIndex by remember(usage.last7Days) {
        mutableIntStateOf((usage.last7Days.lastIndex).coerceAtLeast(0))
    }

    val scaleDenominator = usage.lifetimeTotal.coerceAtLeast(1L).toFloat()
    val focusedStats = when (selectedWindow) {
        UsageWindow.TODAY -> usage.todayInputTokens to usage.todayOutputTokens
        UsageWindow.WEEK -> usage.weekInputTokens to usage.weekOutputTokens
        UsageWindow.MONTH -> usage.monthInputTokens to usage.monthOutputTokens
        UsageWindow.LIFETIME -> usage.lifetimeInputTokens to usage.lifetimeOutputTokens
    }
    val focusedTotal = (focusedStats.first + focusedStats.second).coerceAtLeast(0L)
    val inRatio = if (focusedTotal > 0L) {
        (focusedStats.first.toFloat() / focusedTotal.toFloat()).coerceIn(0f, 1f)
    } else {
        0.5f
    }
    val inPct = if (focusedTotal > 0L) (inRatio * 100f).toInt() else 0
    val outPct = if (focusedTotal > 0L) (100 - inPct).coerceAtLeast(0) else 0

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.composerBg,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = modifier
            .fillMaxWidth()
            .testTag("token_usage_dashboard_card")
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
                    Surface(
                        shape = CircleShape,
                        color = palette.green.copy(alpha = 0.14f),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.BarChart,
                                contentDescription = "Usage analytics",
                                tint = palette.green,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Usage Analytics",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary
                        )
                        Text(
                            text = "${usage.lifetimeTurns} turns • Avg ${formatCompactTokens(usage.avgTokensPerTurn)} / turn",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (usage.activeStreakDays > 0) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.35f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.LocalFireDepartment,
                                    contentDescription = "Active usage streak",
                                    tint = Color(0xFFF59E0B),
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "${usage.activeStreakDays}d",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }

                    if (usage.lifetimeTotal > 0L) {
                        IconButton(
                            onClick = { confirmReset = true },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("reset_token_usage_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = "Reset usage counters",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // Interactive Timeframe Filter Pills
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                UsageWindow.entries.forEach { window ->
                    val active = selectedWindow == window
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (active) palette.green.copy(alpha = 0.16f) else palette.surface,
                        border = BorderStroke(
                            1.dp,
                            if (active) palette.green.copy(alpha = 0.55f) else palette.borderSubtle
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedWindow = window }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 6.dp)
                        ) {
                            Text(
                                text = window.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (active) palette.green else palette.textSecondary
                            )
                        }
                    }
                }
            }

            // 2x2 Summary Metric Tiles
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                UsageMetricTile(
                    label = "Today",
                    totalTokens = usage.todayTotal,
                    inputTokens = usage.todayInputTokens,
                    outputTokens = usage.todayOutputTokens,
                    accent = palette.green,
                    ratio = (usage.todayTotal / scaleDenominator).coerceIn(0f, 1f),
                    highlighted = selectedWindow == UsageWindow.TODAY,
                    palette = palette,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { selectedWindow = UsageWindow.TODAY }
                        .testTag("usage_tile_today")
                )
                UsageMetricTile(
                    label = "Last 7 Days",
                    totalTokens = usage.weekTotal,
                    inputTokens = usage.weekInputTokens,
                    outputTokens = usage.weekOutputTokens,
                    accent = palette.blue,
                    ratio = (usage.weekTotal / scaleDenominator).coerceIn(0f, 1f),
                    highlighted = selectedWindow == UsageWindow.WEEK,
                    palette = palette,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { selectedWindow = UsageWindow.WEEK }
                        .testTag("usage_tile_week")
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                UsageMetricTile(
                    label = "Last 30 Days",
                    totalTokens = usage.monthTotal,
                    inputTokens = usage.monthInputTokens,
                    outputTokens = usage.monthOutputTokens,
                    accent = Color(0xFFF59E0B),
                    ratio = (usage.monthTotal / scaleDenominator).coerceIn(0f, 1f),
                    highlighted = selectedWindow == UsageWindow.MONTH,
                    palette = palette,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { selectedWindow = UsageWindow.MONTH }
                        .testTag("usage_tile_month")
                )
                UsageMetricTile(
                    label = "Lifetime",
                    totalTokens = usage.lifetimeTotal,
                    inputTokens = usage.lifetimeInputTokens,
                    outputTokens = usage.lifetimeOutputTokens,
                    accent = palette.geminiBlue,
                    ratio = if (usage.lifetimeTotal > 0L) 1f else 0f,
                    highlighted = selectedWindow == UsageWindow.LIFETIME,
                    palette = palette,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { selectedWindow = UsageWindow.LIFETIME }
                        .testTag("usage_tile_lifetime")
                )
            }

            // 7-Day Activity Bar Chart
            if (usage.last7Days.isNotEmpty()) {
                val maxDayTotal = usage.last7Days.maxOfOrNull { it.totalTokens }?.coerceAtLeast(1L) ?: 1L
                val safeSelectedIdx = selectedDayIndex.coerceIn(0, usage.last7Days.lastIndex)
                val inspectedDay = usage.last7Days[safeSelectedIdx]

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "7-Day Activity",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.textPrimary
                            )
                            Text(
                                text = "${inspectedDay.dayLabel}: ${formatCompactTokens(inspectedDay.totalTokens)} (${formatCompactTokens(inspectedDay.inputTokens)} in • ${formatCompactTokens(inspectedDay.outputTokens)} out)",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.Bottom,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                        ) {
                            usage.last7Days.forEachIndexed { idx, entry ->
                                val barFraction = if (entry.totalTokens > 0L) {
                                    (entry.totalTokens.toFloat() / maxDayTotal.toFloat()).coerceIn(0.14f, 1f)
                                } else {
                                    0.06f
                                }
                                val isSelected = idx == safeSelectedIdx
                                val isToday = idx == usage.last7Days.lastIndex
                                val barColor = when {
                                    entry.totalTokens == 0L -> palette.surfaceHigh
                                    isSelected || isToday -> palette.green
                                    else -> palette.blue.copy(alpha = 0.72f)
                                }
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Bottom,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { selectedDayIndex = idx }
                                ) {
                                    Box(
                                        contentAlignment = Alignment.BottomCenter,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .fillMaxHeight(barFraction)
                                                .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                                                .background(barColor)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = entry.dayLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Normal
                                        ),
                                        color = if (isSelected || isToday) palette.textPrimary else palette.textTertiary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = palette.borderSubtle)

            // Input vs Output Proportion Split + Peak Day
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "${selectedWindow.label} mix: In $inPct% (${formatCompactTokens(focusedStats.first)}) • Out $outPct% (${formatCompactTokens(focusedStats.second)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (usage.peakDayTokens > 0L) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Peak ${formatCompactTokens(usage.peakDayTokens)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = palette.textTertiary
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.surfaceHigh)
                ) {
                    if (focusedTotal > 0L) {
                        Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                            Box(
                                modifier = Modifier
                                    .weight(inRatio.coerceIn(0.05f, 0.95f))
                                    .fillMaxHeight()
                                    .background(palette.blue)
                            )
                            Box(
                                modifier = Modifier
                                    .weight((1f - inRatio).coerceIn(0.05f, 0.95f))
                                    .fillMaxHeight()
                                    .background(palette.green)
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = palette.surface,
            title = {
                Text(
                    text = "Reset Usage Counters?",
                    color = palette.textPrimary,
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = "This clears your Today, 7-Day, 30-Day, and Lifetime usage analytics.",
                    color = palette.textSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        onResetUsage()
                    },
                    modifier = Modifier.testTag("confirm_reset_usage_button")
                ) {
                    Text("Reset", color = palette.red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun UsageMetricTile(
    label: String,
    totalTokens: Long,
    inputTokens: Long,
    outputTokens: Long,
    accent: Color,
    ratio: Float,
    highlighted: Boolean,
    palette: OxyPalette,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surface,
        border = BorderStroke(
            width = if (highlighted) 1.5.dp else 1.dp,
            color = if (highlighted) accent.copy(alpha = 0.7f) else palette.borderSubtle
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (highlighted) palette.textPrimary else palette.textSecondary
                )
            }
            Text(
                text = formatCompactTokens(totalTokens),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = palette.textPrimary
            )
            Text(
                text = "${formatCompactTokens(inputTokens)} in • ${formatCompactTokens(outputTokens)} out",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(palette.surfaceHigh)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(ratio.coerceIn(if (totalTokens > 0L) 0.08f else 0f, 1f))
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(accent)
                )
            }
        }
    }
}

@Composable
fun SidebarTokenUsageCard(
    usage: OxyTokenUsageStats,
    palette: OxyPalette,
    onClick: () -> Unit,
    @Suppress("UNUSED_PARAMETER") syncedAccountEmail: String? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.composerBg,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("sidebar_token_usage_card")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.DataUsage,
                        contentDescription = "Token usage overview",
                        tint = palette.green,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Usage",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                }
                Text(
                    text = "Today ${formatCompactTokens(usage.todayTotal)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = palette.green
                )
            }
            Text(
                text = "7D ${formatCompactTokens(usage.weekTotal)} • 30D ${formatCompactTokens(usage.monthTotal)} • Avg ${formatCompactTokens(usage.avgTokensPerTurn)}/turn",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
