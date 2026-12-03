package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.model.AgentTraceStep
import com.example.data.model.CitedSource
import com.example.data.model.TraceStepStatus
import com.example.ui.theme.ChatGptBorder
import com.example.ui.theme.ChatGptBorderSubtle
import com.example.ui.theme.ChatGptCodeBg
import com.example.ui.theme.ChatGptCodeHeader
import com.example.ui.theme.ChatGptComposerBg
import com.example.ui.theme.ChatGptGreen
import com.example.ui.theme.ChatGptRed
import com.example.ui.theme.ChatGptSidebarBg
import com.example.ui.theme.ChatGptSurface
import com.example.ui.theme.ChatGptTextPrimary
import com.example.ui.theme.ChatGptTextSecondary
import com.example.ui.theme.ChatGptTextTertiary
import com.example.ui.theme.ChatGptWhite
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale

private sealed interface MarkdownBlock {
    data class TextBlock(val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
}

private fun parseMarkdownBlocks(raw: String): List<MarkdownBlock> {
    val result = mutableListOf<MarkdownBlock>()
    val regex = Regex("```([A-Za-z0-9_+\\-#.]*)\\n([\\s\\S]*?)(?:```|$)")
    var cursor = 0
    for (match in regex.findAll(raw)) {
        if (match.range.first > cursor) {
            val before = raw.substring(cursor, match.range.first).trim()
            if (before.isNotEmpty()) result.add(MarkdownBlock.TextBlock(before))
        }
        val lang = match.groupValues[1].trim().ifBlank { "text" }
        val code = match.groupValues[2].trimEnd()
        result.add(MarkdownBlock.CodeBlock(language = lang, code = code))
        cursor = match.range.last + 1
    }
    if (cursor < raw.length) {
        val tail = raw.substring(cursor).trim()
        if (tail.isNotEmpty()) result.add(MarkdownBlock.TextBlock(tail))
    }
    if (result.isEmpty() && raw.isNotBlank()) {
        result.add(MarkdownBlock.TextBlock(raw))
    }
    return result
}

private fun isHtmlPreviewable(language: String, code: String): Boolean {
    val l = language.lowercase()
    if (l in listOf("html", "htm", "svg")) return true
    val trimmed = code.trimStart().lowercase()
    return trimmed.startsWith("<!doctype html") || trimmed.startsWith("<html") || trimmed.startsWith("<svg")
}

@Composable
fun RichMarkdownContent(
    markdown: String,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onPreviewHtml: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        blocks.forEachIndexed { idx, block ->
            when (block) {
                is MarkdownBlock.TextBlock -> {
                    SelectionContainer {
                        MarkdownProseBlock(text = block.text)
                    }
                }
                is MarkdownBlock.CodeBlock -> {
                    CodeStudioCard(
                        language = block.language,
                        code = block.code,
                        canPreviewHtml = isHtmlPreviewable(block.language, block.code),
                        onCopy = { onCopyCode(block.code) },
                        onShare = { onShareCode(block.code) },
                        onPreviewHtml = { onPreviewHtml(block.code) },
                        cardIndex = idx
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownProseBlock(text: String) {
    val lines = text.lines()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEach { rawLine ->
            val trimmed = rawLine.trimStart()
            when {
                trimmed.startsWith("### ") -> {
                    Text(
                        text = formatInlineMarkdown(trimmed.removePrefix("### ")),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = ChatGptWhite
                        ),
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                trimmed.startsWith("## ") -> {
                    Text(
                        text = formatInlineMarkdown(trimmed.removePrefix("## ")),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = ChatGptWhite
                        ),
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                trimmed.startsWith("# ") -> {
                    Text(
                        text = formatInlineMarkdown(trimmed.removePrefix("# ")),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = ChatGptWhite
                        ),
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                trimmed.startsWith("- ") || trimmed.startsWith("• ") || trimmed.startsWith("* ") -> {
                    Row(modifier = Modifier.fillMaxWidth().padding(start = 4.dp)) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyLarge.copy(
                                color = ChatGptTextSecondary,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.padding(end = 10.dp)
                        )
                        Text(
                            text = formatInlineMarkdown(trimmed.drop(2)),
                            style = MaterialTheme.typography.bodyLarge,
                            color = ChatGptTextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                trimmed.isEmpty() -> {
                    Spacer(modifier = Modifier.height(2.dp))
                }
                else -> {
                    Text(
                        text = formatInlineMarkdown(rawLine),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ChatGptTextPrimary
                    )
                }
            }
        }
    }
}

private fun formatInlineMarkdown(line: String): AnnotatedString = buildAnnotatedString {
    val tokenRegex = Regex("(\\*\\*[^*]+\\*\\*|`[^`]+`|\\*[^*]+\\*)")
    var index = 0
    for (match in tokenRegex.findAll(line)) {
        if (match.range.first > index) {
            append(line.substring(index, match.range.first))
        }
        val token = match.value
        when {
            token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = ChatGptWhite)) {
                    append(token.substring(2, token.length - 2))
                }
            }
            token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                withStyle(
                    SpanStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        background = ChatGptComposerBg,
                        color = ChatGptTextPrimary,
                        fontSize = 13.sp
                    )
                ) {
                    append(" ${token.substring(1, token.length - 1)} ")
                }
            }
            token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = ChatGptTextSecondary)) {
                    append(token.substring(1, token.length - 1))
                }
            }
            else -> append(token)
        }
        index = match.range.last + 1
    }
    if (index < line.length) {
        append(line.substring(index))
    }
}

@Composable
private fun CodeStudioCard(
    language: String,
    code: String,
    canPreviewHtml: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onPreviewHtml: () -> Unit,
    cardIndex: Int
) {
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
                    text = language.lowercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = ChatGptTextSecondary
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (canPreviewHtml) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clickable(onClick = onPreviewHtml)
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                .testTag("live_preview_button_$cardIndex")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Live Preview",
                                tint = ChatGptWhite,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "Preview",
                                style = MaterialTheme.typography.labelSmall,
                                color = ChatGptWhite
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clickable(onClick = onCopy)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag("copy_code_button_$cardIndex")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy code",
                            tint = ChatGptTextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Copy code",
                            style = MaterialTheme.typography.labelSmall,
                            color = ChatGptTextSecondary
                        )
                    }

                    IconButton(
                        onClick = onShare,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share code",
                            tint = ChatGptTextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            SelectionContainer {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(14.dp)
                ) {
                    Text(
                        text = code,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = ChatGptTextPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun AgentTraceAccordion(
    steps: List<AgentTraceStep>,
    isRunning: Boolean,
    modifier: Modifier = Modifier
) {
    if (steps.isEmpty()) return
    var expanded by remember(isRunning) { mutableStateOf(isRunning) }
    val totalMs = steps.sumOf { it.durationMs }
    val durationLabel = if (totalMs >= 1000L) {
        String.format(Locale.US, "%.1fs", totalMs / 1000f)
    } else {
        "${totalMs}ms"
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp)
                .testTag("agent_trace_toggle"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isRunning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    color = ChatGptTextSecondary,
                    strokeWidth = 1.8.dp
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = if (isRunning) {
                    steps.lastOrNull()?.title ?: "Thinking…"
                } else {
                    "Thought for $durationLabel"
                },
                style = MaterialTheme.typography.labelMedium,
                color = ChatGptTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Hide reasoning trace" else "Show reasoning trace",
                tint = ChatGptTextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = spring()),
            exit = shrinkVertically(animationSpec = spring())
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .padding(start = 4.dp, end = 12.dp)
                        .width(2.dp)
                        .height((steps.size * 34).dp.coerceAtLeast(36.dp))
                        .background(ChatGptBorder)
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    steps.forEach { step ->
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            when (step.status) {
                                TraceStepStatus.RUNNING -> CircularProgressIndicator(
                                    modifier = Modifier
                                        .padding(top = 3.dp)
                                        .size(11.dp),
                                    color = ChatGptTextSecondary,
                                    strokeWidth = 1.5.dp
                                )
                                TraceStepStatus.DONE -> Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Done",
                                    tint = ChatGptGreen,
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .size(13.dp)
                                )
                                TraceStepStatus.ERROR -> Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = "Error",
                                    tint = ChatGptRed,
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .size(13.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = step.title,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ChatGptTextPrimary
                                    )
                                    if (step.durationMs > 0L) {
                                        Text(
                                            text = "${step.durationMs}ms",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ChatGptTextTertiary
                                        )
                                    }
                                }
                                if (step.detail.isNotBlank()) {
                                    Text(
                                        text = step.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ChatGptTextSecondary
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CitedSourcesRow(sources: List<CitedSource>) {
    if (sources.isEmpty()) return
    val context = LocalContext.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 4.dp)
    ) {
        sources.forEach { src ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = ChatGptSurface,
                border = BorderStroke(1.dp, ChatGptBorderSubtle),
                modifier = Modifier.clickable {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src.url)))
                    }
                }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Language,
                        contentDescription = "Open source",
                        tint = ChatGptTextSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = src.title.ifBlank { src.url }.take(30),
                        style = MaterialTheme.typography.labelSmall,
                        color = ChatGptTextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveHtmlPreviewSheet(
    htmlContent: String,
    onDismiss: () -> Unit,
    onCopiedHtml: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    var reloadKey by remember { mutableIntStateOf(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ChatGptSidebarBg,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ChatGptSidebarBg)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Live HTML Preview",
                    style = MaterialTheme.typography.titleSmall,
                    color = ChatGptTextPrimary
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { reloadKey++ }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reload preview",
                            tint = ChatGptTextPrimary
                        )
                    }
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(htmlContent))
                            onCopiedHtml()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy HTML",
                            tint = ChatGptTextSecondary
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_html_preview")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close preview",
                            tint = ChatGptTextPrimary
                        )
                    }
                }
            }

            HorizontalDivider(color = ChatGptBorderSubtle)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White)
            ) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            webViewClient = WebViewClient()
                            webChromeClient = WebChromeClient()
                            loadDataWithBaseURL(
                                "https://oxy.local/",
                                htmlContent,
                                "text/html",
                                "UTF-8",
                                null
                            )
                        }
                    },
                    update = { webView ->
                        if (webView.tag != reloadKey) {
                            webView.tag = reloadKey
                            webView.loadDataWithBaseURL(
                                "https://oxy.local/",
                                htmlContent,
                                "text/html",
                                "UTF-8",
                                null
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}
