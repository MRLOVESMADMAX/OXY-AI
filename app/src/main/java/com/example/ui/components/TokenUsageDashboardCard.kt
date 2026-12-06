package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DataUsage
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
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

@Composable
fun TokenUsageDashboardCard(
    usage: OxyTokenUsageStats,
    palette: OxyPalette,
    onResetUsage: () -> Unit,
    modifier: Modifier = Modifier
) {
    var confirmReset by remember { mutableStateOf(false) }
    val scaleDenominator = usage.lifetimeTotal.coerceAtLeast(1L).toFloat()

    Surface(
        shape = RoundedCornerShape(16.dp),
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.DataUsage,
                        contentDescription = null,
                        tint = palette.green,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Token Usage",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary
                        )
                        Text(
                            text = "${usage.lifetimeTurns} on-device generation${if (usage.lifetimeTurns == 1L) "" else "s"} • 100% Free Offline",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary
                        )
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
                            contentDescription = "Reset token usage counters",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // 2x2 Claude-style metric tiles: Today, This Week, This Month, Lifetime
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
                    palette = palette,
                    modifier = Modifier.weight(1f).testTag("usage_tile_today")
                )
                UsageMetricTile(
                    label = "This Week",
                    totalTokens = usage.weekTotal,
                    inputTokens = usage.weekInputTokens,
                    outputTokens = usage.weekOutputTokens,
                    accent = palette.blue,
                    ratio = (usage.weekTotal / scaleDenominator).coerceIn(0f, 1f),
                    palette = palette,
                    modifier = Modifier.weight(1f).testTag("usage_tile_week")
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                UsageMetricTile(
                    label = "This Month",
                    totalTokens = usage.monthTotal,
                    inputTokens = usage.monthInputTokens,
                    outputTokens = usage.monthOutputTokens,
                    accent = Color(0xFFF59E0B),
                    ratio = (usage.monthTotal / scaleDenominator).coerceIn(0f, 1f),
                    palette = palette,
                    modifier = Modifier.weight(1f).testTag("usage_tile_month")
                )
                UsageMetricTile(
                    label = "Lifetime",
                    totalTokens = usage.lifetimeTotal,
                    inputTokens = usage.lifetimeInputTokens,
                    outputTokens = usage.lifetimeOutputTokens,
                    accent = palette.geminiBlue,
                    ratio = if (usage.lifetimeTotal > 0L) 1f else 0f,
                    palette = palette,
                    modifier = Modifier.weight(1f).testTag("usage_tile_lifetime")
                )
            }

            HorizontalDivider(color = palette.borderSubtle)

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Lifetime split: ${formatCompactTokens(usage.lifetimeInputTokens)} input • ${formatCompactTokens(usage.lifetimeOutputTokens)} output",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary
                )
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = palette.surface,
            title = {
                Text(
                    text = "Reset Token Counters?",
                    color = palette.textPrimary,
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = "This clears your Today, Week, Month, and Lifetime token usage stats on this device.",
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
    palette: OxyPalette,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.borderSubtle),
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
                    color = palette.textSecondary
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
                maxLines = 1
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
                        contentDescription = null,
                        tint = palette.green,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Token Usage",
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
                text = "Wk ${formatCompactTokens(usage.weekTotal)} • Mo ${formatCompactTokens(usage.monthTotal)} • Life ${formatCompactTokens(usage.lifetimeTotal)}",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary,
                maxLines = 1
            )
        }
    }
}
