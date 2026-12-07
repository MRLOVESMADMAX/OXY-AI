package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.WarningAmber
import kotlinx.coroutines.delay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.agent.CodePatchBlock
import com.example.agent.OxyDiffPatchEngine
import com.example.data.model.AgentTraceStep
import com.example.data.model.CitedSource
import com.example.data.model.TraceStepStatus
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme
import com.example.viewmodel.AppliedPatchSnapshot
import java.util.Locale

internal sealed interface MarkdownBlock {
    data class TextBlock(val text: String) : MarkdownBlock
    data class CodeBlock(
        val language: String,
        val code: String,
        val fileName: String? = null
    ) : MarkdownBlock
    data class PatchBlock(val patch: CodePatchBlock) : MarkdownBlock
    data class TableBlock(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
}

internal fun extractFenceFileName(headerAttr: String): String? {
    val attr = headerAttr.trim()
    if (attr.isEmpty()) return null
    val keyValue = Regex(
        """(?:file|path|filename)\s*=\s*(?:"([^"\r\n]+)"|'([^'\r\n]+)'|([^\s\r\n]+))""",
        RegexOption.IGNORE_CASE
    ).find(attr)
    if (keyValue != null) {
        return keyValue.groupValues[1]
            .ifBlank { keyValue.groupValues[2] }
            .ifBlank { keyValue.groupValues[3] }
            .trim()
            .ifBlank { null }
    }
    val bare = attr.split(Regex("\\s+")).firstOrNull { token ->
        token.contains('.') && !token.startsWith("<") && !token.startsWith("{") && !token.startsWith("(")
    }?.trim('"', '\'', '`', ',')
    return bare?.takeIf { it.isNotBlank() && it.length <= 80 }
}

internal fun extractArtifactTitle(
    language: String,
    fileName: String?,
    code: String
): String {
    val lowerLang = language.lowercase(Locale.US)
    if (lowerLang in setOf("html", "htm") || code.contains("<title", ignoreCase = true)) {
        val titleMatch = Regex(
            """<title\b[^>]*>(.*?)</title>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(code)
        val title = titleMatch?.groupValues?.getOrNull(1)
            ?.replace(Regex("<[^>]+>"), "")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
        if (!title.isNullOrBlank()) return title.take(56)
    }
    if (!fileName.isNullOrBlank()) return fileName
    return when (lowerLang) {
        "html", "htm" -> "Interactive Web App"
        "svg" -> "SVG Graphic"
        "kotlin", "kt", "kts" -> "Kotlin Module"
        "python", "py" -> "Python Script"
        "javascript", "js" -> "JavaScript Module"
        "typescript", "ts", "tsx" -> "TypeScript Module"
        "css" -> "Stylesheet"
        "json" -> "JSON Document"
        "sql" -> "SQL Script"
        "bash", "sh", "shell", "zsh" -> "Shell Script"
        else -> "${language.uppercase(Locale.US)} Artifact"
    }
}

internal fun parseMarkdownBlocks(rawInput: String): List<MarkdownBlock> {
    val raw = com.example.agent.OxyOnDeviceRunner.sanitizeEscapedModelOutput(rawInput)
        .replace("\r\n", "\n")
    val result = mutableListOf<MarkdownBlock>()
    // Supports ```lang\n..., ```lang file="index.html"\n..., ```lang path=app.js\n...,
    // and single-line ```html <!DOCTYPE html>...
    val regex = Regex(
        "```[ \\t]*([A-Za-z0-9_+\\-#.]*)(?:[ \\t]+(?!<|\\{|\\(|(?:import|def|fun|function|const|let|var)\\b)([^\\n]+))?(?:[ \\t]*\\n|[ \\t]+(?=<|\\{|\\(|import |def |fun |function |const |let |var ))([\\s\\S]*?)(?:```|$)"
    )
    var cursor = 0
    for (match in regex.findAll(raw)) {
        if (match.range.first > cursor) {
            val before = raw.substring(cursor, match.range.first).trim()
            if (before.isNotEmpty()) {
                result.addAll(splitProseAndTables(before))
            }
        }
        val lang = match.groupValues[1].trim().ifBlank { "text" }
        val fileName = extractFenceFileName(match.groupValues[2])
        val code = match.groupValues[3].trimEnd()
        val parsedPatches = if (lang.lowercase(Locale.US) in setOf("oxy-patch", "patch", "diff", "search-replace") ||
            code.contains("<<<<<<< SEARCH", ignoreCase = true)
        ) {
            OxyDiffPatchEngine.parsePatchBlocks(match.value)
        } else {
            emptyList()
        }
        if (parsedPatches.isNotEmpty()) {
            parsedPatches.forEachIndexed { localIdx, patch ->
                result.add(
                    MarkdownBlock.PatchBlock(
                        patch.copy(id = "patch_${result.size}_$localIdx")
                    )
                )
            }
        } else if (code.isNotBlank()) {
            result.add(MarkdownBlock.CodeBlock(language = lang, code = code, fileName = fileName))
        }
        cursor = match.range.last + 1
    }
    if (cursor < raw.length) {
        val tail = raw.substring(cursor).trim()
        if (tail.isNotEmpty()) {
            result.addAll(splitProseAndTables(tail))
        }
    }
    if (result.isEmpty() && raw.isNotBlank()) {
        result.addAll(splitProseAndTables(raw))
    }
    return result
}

private val TABLE_SEPARATOR_REGEX = Regex("^\\|?(\\s*:?-{2,}:?\\s*\\|)+(\\s*:?-{2,}:?\\s*\\|?)?$")

private fun splitProseAndTables(prose: String): List<MarkdownBlock> {
    val lines = prose.lines()
    val blocks = mutableListOf<MarkdownBlock>()
    val proseBuffer = mutableListOf<String>()
    var i = 0

    fun flushProse() {
        val joined = proseBuffer.joinToString("\n").trim()
        if (joined.isNotEmpty()) blocks.add(MarkdownBlock.TextBlock(joined))
        proseBuffer.clear()
    }

    while (i < lines.size) {
        val line = lines[i]
        val next = lines.getOrNull(i + 1)?.trim().orEmpty()
        if (line.contains("|") && next.isNotEmpty() && TABLE_SEPARATOR_REGEX.matches(next)) {
            val headers = parseTableRowCells(line)
            if (headers.isNotEmpty()) {
                flushProse()
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && lines[i].contains("|") && lines[i].isNotBlank()) {
                    val rowCells = parseTableRowCells(lines[i])
                    if (rowCells.isNotEmpty()) {
                        val normalized = List(headers.size) { col -> rowCells.getOrElse(col) { "" } }
                        rows.add(normalized)
                    }
                    i++
                }
                blocks.add(MarkdownBlock.TableBlock(headers = headers, rows = rows))
                continue
            }
        }
        proseBuffer.add(line)
        i++
    }
    flushProse()
    return blocks
}

private fun parseTableRowCells(line: String): List<String> {
    var trimmed = line.trim()
    if (trimmed.startsWith("|")) trimmed = trimmed.drop(1)
    if (trimmed.endsWith("|")) trimmed = trimmed.dropLast(1)
    return trimmed.split("|").map { it.trim() }
}

internal fun isHtmlPreviewable(language: String, code: String): Boolean {
    val l = language.lowercase()
    if (l in listOf("html", "htm", "svg")) return true
    val trimmed = code.trimStart().lowercase()
    return trimmed.startsWith("<!doctype html") || trimmed.startsWith("<html") || trimmed.startsWith("<svg")
}

internal fun highlightSyntax(language: String, code: String): AnnotatedString {
    val lang = language.lowercase(Locale.US)
    val kwSet = when (lang) {
        "kotlin", "kt", "kts", "java" -> setOf(
            "package", "import", "class", "interface", "object", "data", "sealed", "enum",
            "fun", "val", "var", "const", "private", "public", "internal", "protected",
            "override", "suspend", "inline", "return", "if", "else", "when", "for", "while",
            "try", "catch", "finally", "throw", "null", "true", "false", "this", "super",
            "companion", "init", "by", "in", "is", "as", "new", "void", "static", "final"
        )
        "python", "py" -> setOf(
            "import", "from", "as", "def", "class", "return", "if", "elif", "else",
            "for", "while", "in", "is", "not", "and", "or", "try", "except", "finally",
            "raise", "with", "yield", "lambda", "async", "await", "None", "True", "False", "pass"
        )
        "javascript", "js", "typescript", "ts", "jsx", "tsx" -> setOf(
            "import", "export", "from", "default", "function", "const", "let", "var",
            "return", "if", "else", "switch", "case", "for", "while", "try", "catch",
            "finally", "throw", "async", "await", "class", "extends", "new", "this",
            "null", "undefined", "true", "false", "typeof", "interface", "type"
        )
        "bash", "sh", "zsh", "shell" -> setOf(
            "if", "then", "else", "elif", "fi", "for", "do", "done", "while", "case", "esac",
            "export", "set", "pkg", "apt", "curl", "wget", "git", "cmake", "ollama", "echo", "cd"
        )
        "sql" -> setOf(
            "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET",
            "DELETE", "CREATE", "TABLE", "DROP", "JOIN", "LEFT", "RIGHT", "ON", "AND",
            "OR", "NOT", "NULL", "ORDER", "BY", "GROUP", "LIMIT", "AS",
            "select", "from", "where", "insert", "into", "values", "update", "set", "delete"
        )
        else -> emptySet()
    }

    val colorComment = Color(0xFF6E7681)
    val colorString = Color(0xFFA5D6FF)
    val colorKeyword = Color(0xFFFF7B72)
    val colorNumber = Color(0xFF79C0FF)
    val colorAnnotation = Color(0xFFD2A8FF)
    val colorTag = Color(0xFF7EE787)
    val colorBase = Color(0xFFE6EDF3)

    val tokenRegex = Regex(
        """(//[^\n]*|#[^\n]*|/\*[\s\S]*?\*/|<!--[\s\S]*?-->|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|@[A-Za-z_][A-Za-z0-9_]*|</?[A-Za-z][A-Za-z0-9\-]*|\b\d+(?:\.\d+)?[fFLu]?\b|\b[A-Za-z_][A-Za-z0-9_]*\b)"""
    )

    return buildAnnotatedString {
        withStyle(SpanStyle(color = colorBase)) {
            var cursor = 0
            for (match in tokenRegex.findAll(code)) {
                if (match.range.first > cursor) {
                    append(code.substring(cursor, match.range.first))
                }
                val token = match.value
                val style = when {
                    token.startsWith("//") ||
                        token.startsWith("/*") ||
                        token.startsWith("<!--") ||
                        (token.startsWith("#") && lang in setOf("python", "py", "bash", "sh", "zsh", "shell", "yaml", "yml", "dockerfile", "text")) ->
                        SpanStyle(color = colorComment, fontStyle = FontStyle.Italic)

                    token.startsWith("\"") || token.startsWith("'") ->
                        SpanStyle(color = colorString)

                    token.startsWith("@") ->
                        SpanStyle(color = colorAnnotation)

                    token.startsWith("<") && lang in setOf("html", "htm", "xml", "svg") ->
                        SpanStyle(color = colorTag, fontWeight = FontWeight.Medium)

                    token.first().isDigit() ->
                        SpanStyle(color = colorNumber)

                    token in kwSet ->
                        SpanStyle(color = colorKeyword, fontWeight = FontWeight.Medium)

                    lang == "json" && token in setOf("true", "false", "null") ->
                        SpanStyle(color = colorKeyword, fontWeight = FontWeight.Medium)

                    else -> SpanStyle(color = colorBase)
                }
                withStyle(style) {
                    append(token)
                }
                cursor = match.range.last + 1
            }
            if (cursor < code.length) {
                append(code.substring(cursor))
            }
        }
    }
}

@Composable
fun RichMarkdownContent(
    markdown: String,
    onCopyCode: (String) -> Unit,
    onShareCode: (String) -> Unit,
    onPreviewHtml: (String) -> Unit,
    modifier: Modifier = Modifier,
    messageId: String = "",
    appliedPatches: Map<String, AppliedPatchSnapshot> = emptyMap(),
    onApplyPatch: (CodePatchBlock) -> Unit = {},
    onUndoPatch: (String) -> Unit = {},
    onOpenCanvas: (language: String, code: String) -> Unit = { _, _ -> },
    isStreaming: Boolean = false
) {
    val palette = OxyTheme.palette
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        blocks.forEachIndexed { idx, block ->
            when (block) {
                is MarkdownBlock.TextBlock -> {
                    SelectionContainer {
                        MarkdownProseBlock(text = block.text, palette = palette)
                    }
                }
                is MarkdownBlock.TableBlock -> {
                    MarkdownTableCard(table = block, palette = palette)
                }
                is MarkdownBlock.PatchBlock -> {
                    val patchKey = "${messageId}_${block.patch.id}"
                    DiffPatchPreviewCard(
                        patch = block.patch,
                        appliedSnapshot = appliedPatches[patchKey],
                        onApplyPatch = { onApplyPatch(block.patch) },
                        onUndoPatch = { onUndoPatch(block.patch.id) },
                        palette = palette
                    )
                }
                is MarkdownBlock.CodeBlock -> {
                    CodeStudioCard(
                        language = block.language,
                        fileName = block.fileName,
                        code = block.code,
                        canPreviewHtml = isHtmlPreviewable(block.language, block.code),
                        onCopy = { onCopyCode(block.code) },
                        onShare = { onShareCode(block.code) },
                        onPreviewHtml = { onPreviewHtml(block.code) },
                        onOpenCanvas = { onOpenCanvas(block.language, block.code) },
                        cardIndex = idx,
                        palette = palette,
                        isStreaming = isStreaming
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownTableCard(
    table: MarkdownBlock.TableBlock,
    palette: OxyPalette
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            Row(
                modifier = Modifier
                    .background(palette.surfaceHigh)
                    .padding(vertical = 10.dp, horizontal = 8.dp)
            ) {
                table.headers.forEach { header ->
                    Text(
                        text = formatInlineMarkdown(header, palette),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary,
                        modifier = Modifier
                            .widthIn(min = 110.dp, max = 240.dp)
                            .padding(horizontal = 8.dp)
                    )
                }
            }
            HorizontalDivider(color = palette.border)
            table.rows.forEachIndexed { rowIdx, row ->
                Row(
                    modifier = Modifier
                        .background(if (rowIdx % 2 == 1) palette.composerBg.copy(alpha = 0.55f) else Color.Transparent)
                        .padding(vertical = 9.dp, horizontal = 8.dp)
                ) {
                    row.forEach { cell ->
                        Text(
                            text = formatInlineMarkdown(cell, palette),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary,
                            modifier = Modifier
                                .widthIn(min = 110.dp, max = 240.dp)
                                .padding(horizontal = 8.dp)
                        )
                    }
                }
                if (rowIdx < table.rows.lastIndex) {
                    HorizontalDivider(color = palette.borderSubtle)
                }
            }
        }
    }
}

@Composable
private fun MarkdownProseBlock(
    text: String,
    palette: OxyPalette
) {
    val lines = text.lines()
    val orderedListRegex = Regex("^(\\d+)\\.\\s+(.+)$")

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEach { rawLine ->
            val trimmed = rawLine.trimStart()
            val orderedMatch = orderedListRegex.matchEntire(trimmed)
            when {
                trimmed == "---" || trimmed == "***" -> {
                    HorizontalDivider(
                        color = palette.borderSubtle,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                trimmed.startsWith("### ") -> {
                    Text(
                        text = formatInlineMarkdown(trimmed.removePrefix("### "), palette),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        ),
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                trimmed.startsWith("## ") -> {
                    Text(
                        text = formatInlineMarkdown(trimmed.removePrefix("## "), palette),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        ),
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                trimmed.startsWith("# ") -> {
                    Text(
                        text = formatInlineMarkdown(trimmed.removePrefix("# "), palette),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        ),
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                trimmed.startsWith("> ") -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .background(palette.surface.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                            .padding(vertical = 8.dp, horizontal = 10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(palette.green, RoundedCornerShape(2.dp))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = formatInlineMarkdown(trimmed.removePrefix("> "), palette),
                            style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                            color = palette.textSecondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                trimmed.startsWith("- [x] ") || trimmed.startsWith("- [X] ") -> {
                    Row(
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckBox,
                            contentDescription = "Checked item",
                            tint = palette.green,
                            modifier = Modifier.padding(top = 2.dp, end = 8.dp).size(18.dp)
                        )
                        Text(
                            text = formatInlineMarkdown(trimmed.drop(6), palette),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                trimmed.startsWith("- [ ] ") -> {
                    Row(
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckBoxOutlineBlank,
                            contentDescription = "Unchecked item",
                            tint = palette.textSecondary,
                            modifier = Modifier.padding(top = 2.dp, end = 8.dp).size(18.dp)
                        )
                        Text(
                            text = formatInlineMarkdown(trimmed.drop(6), palette),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                orderedMatch != null -> {
                    Row(modifier = Modifier.fillMaxWidth().padding(start = 4.dp)) {
                        Text(
                            text = "${orderedMatch.groupValues[1]}.",
                            style = MaterialTheme.typography.bodyLarge.copy(
                                color = palette.textSecondary,
                                fontWeight = FontWeight.SemiBold
                            ),
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text(
                            text = formatInlineMarkdown(orderedMatch.groupValues[2], palette),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                trimmed.startsWith("- ") || trimmed.startsWith("• ") || trimmed.startsWith("* ") -> {
                    Row(modifier = Modifier.fillMaxWidth().padding(start = 4.dp)) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyLarge.copy(
                                color = palette.textSecondary,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.padding(end = 10.dp)
                        )
                        Text(
                            text = formatInlineMarkdown(trimmed.drop(2), palette),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                trimmed.isEmpty() -> {
                    Spacer(modifier = Modifier.height(2.dp))
                }
                else -> {
                    Text(
                        text = formatInlineMarkdown(rawLine, palette),
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textPrimary
                    )
                }
            }
        }
    }
}

private fun formatInlineMarkdown(line: String, palette: OxyPalette): AnnotatedString = buildAnnotatedString {
    val tokenRegex = Regex("(\\*\\*[^*]+\\*\\*|`[^`]+`|\\*[^*]+\\*|\\[[^\\]]+\\]\\([^)]+\\)|https?://[^\\s)<>\\]]+)")
    val linkStyle = TextLinkStyles(
        style = SpanStyle(
            color = palette.blue,
            textDecoration = TextDecoration.Underline,
            fontWeight = FontWeight.Medium
        )
    )
    var index = 0
    for (match in tokenRegex.findAll(line)) {
        if (match.range.first > index) {
            append(line.substring(index, match.range.first))
        }
        val token = match.value
        when {
            token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = palette.textPrimary)) {
                    append(token.substring(2, token.length - 2))
                }
            }
            token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                withStyle(
                    SpanStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        background = palette.surfaceHigh,
                        color = palette.textPrimary,
                        fontSize = 13.sp
                    )
                ) {
                    append(" ${token.substring(1, token.length - 1)} ")
                }
            }
            token.startsWith("[") && token.contains("](") && token.endsWith(")") -> {
                val closeBracket = token.indexOf("](")
                val label = token.substring(1, closeBracket)
                val targetUrl = token.substring(closeBracket + 2, token.length - 1).trim()
                if (targetUrl.startsWith("http://", ignoreCase = true) ||
                    targetUrl.startsWith("https://", ignoreCase = true)
                ) {
                    withLink(LinkAnnotation.Url(url = targetUrl, styles = linkStyle)) {
                        append(label)
                    }
                } else {
                    withStyle(
                        SpanStyle(
                            color = palette.blue,
                            textDecoration = TextDecoration.Underline,
                            fontWeight = FontWeight.Medium
                        )
                    ) {
                        append(label)
                    }
                }
            }
            token.startsWith("http://", ignoreCase = true) || token.startsWith("https://", ignoreCase = true) -> {
                val cleanUrl = token.trimEnd('.', ',', ';')
                val trailingPunct = token.removePrefix(cleanUrl)
                withLink(LinkAnnotation.Url(url = cleanUrl, styles = linkStyle)) {
                    append(cleanUrl)
                }
                if (trailingPunct.isNotEmpty()) {
                    append(trailingPunct)
                }
            }
            token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = palette.textSecondary)) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CodeStudioCard(
    language: String,
    fileName: String?,
    code: String,
    canPreviewHtml: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onPreviewHtml: () -> Unit,
    onOpenCanvas: () -> Unit,
    cardIndex: Int,
    palette: OxyPalette,
    isStreaming: Boolean = false
) {
    val lineCount = remember(code) { code.lines().size.coerceAtLeast(1) }
    val isSubstantialArtifact = lineCount >= 6 || code.length >= 200 || !fileName.isNullOrBlank()
    var userToggledCode by remember { mutableStateOf(false) }
    var codeExpanded by remember { mutableStateOf(!isSubstantialArtifact) }
    var copiedRecently by remember { mutableStateOf(false) }
    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(1600L)
            copiedRecently = false
        }
    }
    LaunchedEffect(isSubstantialArtifact) {
        if (!userToggledCode && isSubstantialArtifact) {
            codeExpanded = false
        }
    }
    val artifactTitle = remember(language, fileName, code) {
        extractArtifactTitle(language, fileName, code)
    }

    // Only syntax-highlight when the inline code view is actually visible & finished streaming
    // so GPU/CPU stays focused on token decoding and scrolling stays silky smooth.
    val highlighted = remember(language, code, isStreaming, codeExpanded) {
        if (!codeExpanded) {
            AnnotatedString("")
        } else if (isStreaming) {
            AnnotatedString(code, spanStyle = SpanStyle(color = Color(0xFFE6EDF3)))
        } else {
            highlightSyntax(language, code)
        }
    }

    if (isSubstantialArtifact) {
        val cardBorder = if (isStreaming) {
            palette.green.copy(alpha = 0.55f)
        } else {
            palette.border
        }
        val primaryAccent = if (canPreviewHtml) palette.green else Color(0xFF60A5FA)

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, cardBorder),
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
        ) {
            Column {
                // Claude-style Artifact Hero Card — tap to open interactive Preview / Canvas (or toggle code while streaming)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    palette.surfaceHigh.copy(alpha = 0.92f),
                                    palette.surface
                                )
                            )
                        )
                        .clickable {
                            when {
                                canPreviewHtml -> onPreviewHtml()
                                isStreaming -> {
                                    userToggledCode = true
                                    codeExpanded = !codeExpanded
                                }
                                else -> onOpenCanvas()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = primaryAccent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.35f)),
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isStreaming) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = primaryAccent,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = if (canPreviewHtml) Icons.Rounded.Language else Icons.Rounded.Code,
                                    contentDescription = "Artifact",
                                    tint = primaryAccent,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = artifactTitle,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = palette.composerBg,
                                border = BorderStroke(1.dp, palette.borderSubtle)
                            ) {
                                Text(
                                    text = language.uppercase(Locale.US),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = primaryAccent,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Text(
                                text = if (isStreaming) {
                                    "Writing • $lineCount lines…"
                                } else {
                                    "$lineCount lines • Tap to open"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isStreaming) palette.green else palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                HorizontalDivider(color = palette.borderSubtle)

                // Compact interactive action bar — Preview, Open Canvas, Show/Hide Code, Copy, Share
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.composerBg.copy(alpha = 0.72f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (canPreviewHtml) {
                        ArtifactActionChip(
                            label = "Preview",
                            icon = Icons.Rounded.PlayArrow,
                            accent = palette.green,
                            emphasized = true,
                            palette = palette,
                            onClick = onPreviewHtml,
                            modifier = Modifier.testTag("live_preview_button_$cardIndex")
                        )
                    }

                    if (!isStreaming) {
                        ArtifactActionChip(
                            label = "Canvas",
                            icon = Icons.Rounded.Edit,
                            accent = Color(0xFF60A5FA),
                            emphasized = !canPreviewHtml,
                            palette = palette,
                            onClick = onOpenCanvas,
                            modifier = Modifier.testTag("open_canvas_button_$cardIndex")
                        )
                    }

                    ArtifactActionChip(
                        label = if (codeExpanded) "Hide Code" else "Code",
                        icon = if (codeExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        accent = palette.textSecondary,
                        emphasized = false,
                        palette = palette,
                        onClick = {
                            userToggledCode = true
                            codeExpanded = !codeExpanded
                        },
                        modifier = Modifier.testTag("toggle_code_button_$cardIndex")
                    )

                    ArtifactActionChip(
                        label = if (copiedRecently) "Copied" else "Copy",
                        icon = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        accent = if (copiedRecently) palette.green else palette.textSecondary,
                        emphasized = copiedRecently,
                        palette = palette,
                        onClick = {
                            copiedRecently = true
                            onCopy()
                        },
                        modifier = Modifier.testTag("copy_code_button_$cardIndex")
                    )

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.surfaceHigh,
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onShare)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = "Share code",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = codeExpanded,
                    enter = expandVertically(animationSpec = spring()),
                    exit = shrinkVertically(animationSpec = spring())
                ) {
                    Column {
                        HorizontalDivider(color = palette.borderSubtle)
                        SelectionContainer {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(palette.codeBg)
                                    .heightIn(max = 360.dp)
                                    .verticalScroll(rememberScrollState())
                                    .horizontalScroll(rememberScrollState())
                                    .padding(14.dp)
                            ) {
                                Text(
                                    text = highlighted,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    } else {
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
                        text = language.lowercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFB3B9C5)
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!isStreaming) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clickable(onClick = onOpenCanvas)
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                                    .testTag("open_canvas_button_$cardIndex")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Open in Canvas",
                                    tint = Color(0xFF60A5FA),
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "Canvas",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }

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
                                    tint = Color(0xFF10A37F),
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "Preview",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clickable {
                                    copiedRecently = true
                                    onCopy()
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                .testTag("copy_code_button_$cardIndex")
                        ) {
                            Icon(
                                imageVector = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = "Copy code",
                                tint = if (copiedRecently) Color(0xFF10A37F) else Color(0xFFB3B9C5),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (copiedRecently) "Copied" else "Copy",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (copiedRecently) Color(0xFF10A37F) else Color(0xFFB3B9C5)
                            )
                        }

                        IconButton(
                            onClick = onShare,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = "Share code",
                                tint = Color(0xFFB3B9C5),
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
                            text = highlighted,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtifactActionChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    emphasized: Boolean,
    palette: OxyPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (emphasized) accent.copy(alpha = 0.16f) else palette.surfaceHigh,
        border = BorderStroke(
            width = 1.dp,
            color = if (emphasized) accent.copy(alpha = 0.45f) else palette.borderSubtle
        ),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (emphasized) accent else palette.textSecondary,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (emphasized) palette.textPrimary else palette.textSecondary
            )
        }
    }
}

@Composable
fun LiveThinkingCard(
    thinkingText: String,
    thinkingElapsedMs: Long,
    isStillThinking: Boolean,
    modifier: Modifier = Modifier
) {
    if (thinkingText.isBlank()) return
    val palette = OxyTheme.palette
    var expanded by remember { mutableStateOf(true) }
    val durationLabel = if (thinkingElapsedMs >= 1000L) {
        String.format(Locale.US, "%.1fs", thinkingElapsedMs / 1000f)
    } else if (thinkingElapsedMs > 0L) {
        "${thinkingElapsedMs}ms"
    } else {
        ""
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.surface,
        border = BorderStroke(
            1.dp,
            if (isStillThinking) palette.green.copy(alpha = 0.40f) else palette.borderSubtle
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_thinking_card")
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (isStillThinking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            color = palette.green,
                            strokeWidth = 1.8.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Psychology,
                            contentDescription = "Extended Thinking",
                            tint = palette.green,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Text(
                        text = when {
                            isStillThinking && durationLabel.isNotBlank() -> "Thinking… $durationLabel"
                            isStillThinking -> "Thinking…"
                            durationLabel.isNotBlank() -> "Thought for $durationLabel"
                            else -> "Thought process"
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (isStillThinking) palette.green else palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse thinking" else "Expand thinking",
                    tint = palette.textTertiary,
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
                        .padding(top = 8.dp)
                        .height(IntrinsicSize.Min)
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.5.dp)
                            .fillMaxHeight()
                            .background(palette.green.copy(alpha = 0.45f), RoundedCornerShape(2.dp))
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(max = 180.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = thinkingText,
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                            color = palette.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AgentTraceAccordion(
    steps: List<AgentTraceStep>,
    isRunning: Boolean,
    modifier: Modifier = Modifier,
    liveStatsBadge: String? = null
) {
    if (steps.isEmpty()) return
    val palette = OxyTheme.palette
    var expanded by remember(isRunning) { mutableStateOf(isRunning) }
    val reasoningStep = steps.firstOrNull { step ->
        step.title.contains("Extended Thinking", ignoreCase = true) ||
            step.title.contains("Reasoning", ignoreCase = true)
    }
    val hasReasoningTrace = reasoningStep != null || steps.any { step ->
        step.title.contains("Deep Think", ignoreCase = true) ||
            step.detail.contains("Deep Think", ignoreCase = true)
    }
    val displayDurationMs = if (reasoningStep != null && reasoningStep.durationMs > 0L) {
        reasoningStep.durationMs
    } else {
        steps.sumOf { it.durationMs }
    }
    val durationLabel = if (displayDurationMs >= 1000L) {
        String.format(Locale.US, "%.1fs", displayDurationMs / 1000f)
    } else {
        "${displayDurationMs}ms"
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp)
                .testTag("agent_trace_toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                if (isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        color = palette.green,
                        strokeWidth = 1.8.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else if (hasReasoningTrace) {
                    Icon(
                        imageVector = Icons.Rounded.Psychology,
                        contentDescription = null,
                        tint = palette.green,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = when {
                        isRunning -> steps.lastOrNull()?.title ?: "Thinking…"
                        hasReasoningTrace -> "Thought for $durationLabel"
                        else -> "Completed in $durationLabel"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Hide reasoning trace" else "Show reasoning trace",
                    tint = palette.textTertiary,
                    modifier = Modifier.size(18.dp)
                )
            }

            if (!liveStatsBadge.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.borderSubtle)
                ) {
                    Text(
                        text = liveStatsBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = spring()),
            exit = shrinkVertically(animationSpec = spring())
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 4.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    steps.forEach { step ->
                        val isThinkingStep = step.title.contains("Extended Thinking", ignoreCase = true) ||
                            step.title.contains("Reasoning", ignoreCase = true)
                        if (isThinkingStep && step.detail.isNotBlank()) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Psychology,
                                        contentDescription = "Extended Thinking",
                                        tint = palette.green,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = step.title,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = palette.textPrimary
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Min)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(2.5.dp)
                                            .fillMaxHeight()
                                            .background(palette.green.copy(alpha = 0.45f), RoundedCornerShape(2.dp))
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    SelectionContainer(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = step.detail,
                                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                                            color = palette.textSecondary
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.Top,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                when (step.status) {
                                    TraceStepStatus.RUNNING -> CircularProgressIndicator(
                                        modifier = Modifier
                                            .padding(top = 3.dp)
                                            .size(11.dp),
                                        color = palette.green,
                                        strokeWidth = 1.6.dp
                                    )
                                    TraceStepStatus.DONE -> Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Done",
                                        tint = palette.green,
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(13.dp)
                                    )
                                    TraceStepStatus.ERROR -> Icon(
                                        imageVector = Icons.Rounded.ErrorOutline,
                                        contentDescription = "Error",
                                        tint = palette.red,
                                        modifier = Modifier
                                            .padding(top = 2.dp)
                                            .size(13.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = step.title,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (step.durationMs > 0L) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = if (step.durationMs >= 1000L) {
                                                    String.format(Locale.US, "%.1fs", step.durationMs / 1000f)
                                                } else {
                                                    "${step.durationMs}ms"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.textTertiary
                                            )
                                        }
                                    }
                                    if (step.detail.isNotBlank()) {
                                        Text(
                                            text = step.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textSecondary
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CitedSourcesRow(
    sources: List<CitedSource>,
    onOpenUrl: ((url: String, title: String) -> Unit)? = null
) {
    if (sources.isEmpty()) return
    val context = LocalContext.current
    val palette = OxyTheme.palette
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 4.dp)
    ) {
        sources.forEachIndexed { idx, src ->
            val isMapChip = src.url.contains("openstreetmap.org", ignoreCase = true) ||
                src.url.contains("maps.google", ignoreCase = true) ||
                src.url.contains("google.com/maps", ignoreCase = true)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier
                    .clickable {
                        if (onOpenUrl != null) {
                            onOpenUrl(src.url, src.title)
                        } else {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src.url)))
                            }
                        }
                    }
                    .testTag("cited_source_chip_$idx")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = if (isMapChip) Icons.Rounded.LocationOn else Icons.Rounded.Language,
                        contentDescription = if (isMapChip) "Open map location in Research Browser" else "Open source in Research Browser",
                        tint = palette.geminiBlue,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = src.title.ifBlank { src.url }.take(34),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

internal object OxyWebViewRuntime {
    // Hardware acceleration renders CSS backdrop-filter, SVG, transforms, and 100vh cleanly inside
    // ModalBottomSheet; software layer is only engaged automatically if onRenderProcessGone fires.
    @Volatile
    var preferSoftwareLayer: Boolean = false

    @Volatile
    var rendererCrashCount: Int = 0

    @Volatile
    var browserCrashDetected: Boolean = false

    private val destroyedViews = java.util.Collections.newSetFromMap(
        java.util.WeakHashMap<WebView, Boolean>()
    )

    fun safeDestroyWebView(target: WebView?) {
        if (target == null) return
        val shouldDestroy = synchronized(destroyedViews) {
            destroyedViews.add(target)
        }
        if (!shouldDestroy) return
        runCatching {
            target.stopLoading()
            target.onPause()
            target.webChromeClient = null
            target.webViewClient = WebViewClient()
            target.clearHistory()
            target.clearCache(true)
            (target.parent as? ViewGroup)?.removeView(target)
            target.removeAllViews()
            target.destroy()
        }
    }
}

internal fun isAllowedHtmlPreviewUrl(url: String): Boolean {
    val normalized = url.trim().lowercase(Locale.US)
    return normalized.startsWith("https://oxy.local/") ||
        normalized == "https://oxy.local" ||
        normalized.startsWith("about:") ||
        normalized.startsWith("data:") ||
        normalized.startsWith("blob:")
}

private data class TopLevelJsDecl(
    val scriptIdx: Int,
    val keywordStart: Int,
    val keywordEnd: Int,
    val keyword: String,
    val identifier: String
)

internal fun sanitizeDuplicateJsDeclarations(html: String): String {
    if (!html.contains("<script", ignoreCase = true)) return html
    val scriptRegex = Regex("""(<script\b([^>]*)>)([\s\S]*?)(</script>)""", RegexOption.IGNORE_CASE)
    val matches = scriptRegex.findAll(html).toList()
    if (matches.isEmpty()) return html

    fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_' || c == '$'
    fun isIdentPart(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '$'

    val allDecls = mutableListOf<TopLevelJsDecl>()
    matches.forEachIndexed { scriptIdx, match ->
        val attrs = match.groupValues[2]
        if (attrs.contains("data-oxy-guard", ignoreCase = true) ||
            Regex("""\bsrc\s*=""", RegexOption.IGNORE_CASE).containsMatchIn(attrs)
        ) {
            return@forEachIndexed
        }
        val body = match.groupValues[3]
        var i = 0
        val n = body.length
        var braceDepth = 0
        var parenDepth = 0
        while (i < n) {
            val ch = body[i]
            // Skip line comments
            if (ch == '/' && i + 1 < n && body[i + 1] == '/') {
                i += 2
                while (i < n && body[i] != '\n') i++
                continue
            }
            // Skip block comments
            if (ch == '/' && i + 1 < n && body[i + 1] == '*') {
                i += 2
                while (i + 1 < n && !(body[i] == '*' && body[i + 1] == '/')) i++
                i = (i + 2).coerceAtMost(n)
                continue
            }
            // Skip single, double, and template string literals
            if (ch == '\'' || ch == '"' || ch == '`') {
                val quote = ch
                i++
                while (i < n) {
                    if (body[i] == '\\') {
                        i += 2
                    } else if (body[i] == quote) {
                        i++
                        break
                    } else {
                        i++
                    }
                }
                continue
            }
            when (ch) {
                '{' -> {
                    braceDepth++
                    i++
                    continue
                }
                '}' -> {
                    if (braceDepth > 0) braceDepth--
                    i++
                    continue
                }
                '(' -> {
                    parenDepth++
                    i++
                    continue
                }
                ')' -> {
                    if (parenDepth > 0) parenDepth--
                    i++
                    continue
                }
            }
            if (braceDepth == 0 && parenDepth == 0 && isIdentStart(ch)) {
                val prevChar = if (i > 0) body[i - 1] else ' '
                val wordStart = i
                while (i < n && isIdentPart(body[i])) i++
                val word = body.substring(wordStart, i)
                if (prevChar != '.' && !isIdentPart(prevChar) &&
                    word in setOf("let", "const", "var", "function", "class")
                ) {
                    var j = i
                    while (j < n && body[j].isWhitespace()) j++
                    if (word == "function" && j < n && body[j] == '*') {
                        j++
                        while (j < n && body[j].isWhitespace()) j++
                    }
                    if (j < n && isIdentStart(body[j])) {
                        val identStart = j
                        while (j < n && isIdentPart(body[j])) j++
                        val identName = body.substring(identStart, j)
                        allDecls.add(
                            TopLevelJsDecl(
                                scriptIdx = scriptIdx,
                                keywordStart = wordStart,
                                keywordEnd = wordStart + word.length,
                                keyword = word,
                                identifier = identName
                            )
                        )
                    }
                }
                continue
            }
            i++
        }
    }

    val duplicatedIdents = allDecls
        .groupingBy { it.identifier }
        .eachCount()
        .filterValues { it >= 2 }
        .keys
    if (duplicatedIdents.isEmpty()) return html

    val editsByScript = allDecls
        .filter { it.identifier in duplicatedIdents && (it.keyword == "let" || it.keyword == "const") }
        .groupBy { it.scriptIdx }
    if (editsByScript.isEmpty()) return html

    val out = StringBuilder(html.length)
    var lastEnd = 0
    matches.forEachIndexed { scriptIdx, match ->
        out.append(html, lastEnd, match.range.first)
        val edits = editsByScript[scriptIdx]
        if (edits.isNullOrEmpty()) {
            out.append(match.value)
        } else {
            val openTag = match.groupValues[1]
            val closeTag = match.groupValues[4]
            val bodySb = StringBuilder(match.groupValues[3])
            edits.sortedByDescending { it.keywordStart }.forEach { decl ->
                bodySb.replace(decl.keywordStart, decl.keywordEnd, "var")
            }
            out.append(openTag)
            out.append(bodySb)
            out.append(closeTag)
        }
        lastEnd = match.range.last + 1
    }
    out.append(html, lastEnd, html.length)
    return out.toString()
}

internal fun buildSafeHtmlPreviewDocument(rawHtml: String): String {
    val sanitized = rawHtml.replace("\u0000", "").take(512_000).trim()
    if (sanitized.isEmpty()) {
        return "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"></head><body style=\"margin:0;font-family:sans-serif;padding:16px;background:#090d16;color:#f8fafc;\"><p>Empty HTML snippet.</p></body></html>"
    }

    // First run structural repair (fixes unclosed <style> before <body>, unclosed CSS braces, broken external refs, duplicate JS decls)
    val structurallyRepaired = com.example.agent.OxyCodeStudioEngine.repairHtmlDocument(sanitized)
    val cleanedExternalRefs = sanitizeDuplicateJsDeclarations(
        structurallyRepaired
            .replace(Regex("""<link[^>]+rel=["']?stylesheet["']?[^>]*>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<script[^>]+src=["'][^"']+["'][^>]*>\s*</script>""", RegexOption.IGNORE_CASE), "")
    )

    val styleMatches = Regex("""<style\b[^>]*>([\s\S]*?)</style>""", RegexOption.IGNORE_CASE)
        .findAll(cleanedExternalRefs)
        .toList()
    val hasInlineStyle = styleMatches.isNotEmpty()
    val inlineStyleLength = styleMatches.sumOf { it.groupValues[1].trim().length }

    // Zero-specificity mobile-first Android WebView baseline:
    // - Enforces >= 48px touch targets, 16px input font floor (prevents auto-zoom), and zero tap delay
    // - Adds safe-area + dynamic virtual keyboard clearance (--oxy-kb-inset) and smooth native scrolling
    // - Keeps zero specificity (:where) so explicit author light/dark designs override cleanly
    val contrastSafetyCss = """
        <style data-oxy-contrast-base>
        :root { --oxy-kb-inset: 0px; --oxy-safe-bottom: env(safe-area-inset-bottom, 0px); }
        :where(*, *::before, *::after) { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
        :where(html) { -webkit-text-size-adjust: 100%; height: 100%; overscroll-behavior-y: contain; }
        :where(body) { margin: 0; padding: 16px 16px calc(32px + var(--oxy-safe-bottom) + var(--oxy-kb-inset)); min-height: 100dvh; background-color: #090d16; color: #f8fafc; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; line-height: 1.45; -webkit-font-smoothing: antialiased; overscroll-behavior-y: contain; touch-action: manipulation; }
        :where(h1, h2, h3, h4, p, span, div, label, li, td, th) { color: inherit; }
        :where(button, [role="button"], input[type="button"], input[type="submit"], a.btn) { min-height: 48px; min-width: 48px; padding: 12px 16px; color: #f8fafc; background: #1e293b; border: 1px solid #334155; border-radius: 12px; font-size: 1rem; touch-action: manipulation; user-select: none; transition: transform 0.12s ease, opacity 0.12s ease; }
        :where(button:active, [role="button"]:active) { transform: scale(0.97); opacity: 0.88; }
        :where(input, textarea, select) { min-height: 48px; font-size: 16px; padding: 12px 14px; color: #f8fafc; background: #1e293b; border: 1px solid #334155; border-radius: 12px; touch-action: manipulation; }
        :where(a) { color: #38bdf8; }
        :where(.chat-container, .chat-app, .chat-wrapper) { display: flex; flex-direction: column; min-height: 100dvh; width: 100%; }
        :where(.chat-messages, .messages, .chat-log, .chat-body, .message-list) { flex: 1 1 auto; overflow-y: auto; -webkit-overflow-scrolling: touch; overscroll-behavior-y: contain; scroll-behavior: smooth; padding-bottom: 16px; }
        :where(.chat-input, .chat-footer, .chat-composer, .composer, .input-bar) { position: sticky; bottom: 0; padding-bottom: calc(12px + var(--oxy-safe-bottom) + var(--oxy-kb-inset)); gap: 10px; }
        </style>
    """.trimIndent()

    val fallbackCss = """
        <style data-oxy-fallback>
        :where(html, body) { display: flex; flex-direction: column; align-items: center; justify-content: center; }
        :where(.calculator, .container, .card, main) { width: 100%; max-width: 420px; background: #1e293b; border: 1px solid #334155; border-radius: 18px; padding: 16px; box-shadow: 0 14px 36px rgba(0,0,0,0.4); }
        :where(.calculator) { display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; }
        :where(.calculator input, #display) { grid-column: 1 / -1; width: 100%; min-height: 56px; padding: 14px 12px; font-size: 1.5rem; text-align: right; border-radius: 12px; border: 1px solid #475569; background: #0f172a; color: #f8fafc; margin-bottom: 6px; }
        :where(button) { min-height: 48px; min-width: 48px; padding: 14px 12px; font-size: 1rem; font-weight: 600; border-radius: 12px; border: 1px solid #334155; background: #334155; color: #f8fafc; cursor: pointer; touch-action: manipulation; }
        :where(button:active) { opacity: 0.84; transform: scale(0.97); }
        :where(input, textarea, select) { width: 100%; min-height: 48px; font-size: 16px; padding: 12px 14px; border-radius: 12px; border: 1px solid #475569; background: #0f172a; color: #f8fafc; }
        </style>
    """.trimIndent()

    val errorOverlayScript = """
        <script data-oxy-guard>
        (function(){
          function showErr(msg){
            var box=document.getElementById('oxy-js-err');
            if(!box){
              box=document.createElement('div');
              box.id='oxy-js-err';
              box.style.cssText='position:fixed;left:8px;right:8px;bottom:calc(8px + var(--oxy-kb-inset,0px));z-index:99999;background:#7f1d1d;color:#fecaca;font:12px/1.4 monospace;padding:8px 10px;border-radius:8px;box-shadow:0 4px 14px rgba(0,0,0,.4);word-break:break-word;';
              (document.body||document.documentElement).appendChild(box);
            }
            box.textContent='Error: '+msg;
          }
          function updateKbInset(){
            try{
              var vv=window.visualViewport;
              var inset=vv?Math.max(0,Math.round(window.innerHeight-vv.height-vv.offsetTop)):0;
              document.documentElement.style.setProperty('--oxy-kb-inset',inset+'px');
            }catch(_){}
          }
          if(window.visualViewport){
            window.visualViewport.addEventListener('resize',updateKbInset);
            window.visualViewport.addEventListener('scroll',updateKbInset);
          }
          window.addEventListener('focusin',function(e){
            var t=e&&e.target;
            if(t&&(t.tagName==='INPUT'||t.tagName==='TEXTAREA'||t.isContentEditable)){
              setTimeout(function(){
                updateKbInset();
                try{t.scrollIntoView({behavior:'smooth',block:'nearest'});}catch(_){}
              },180);
            }
          });
          window.addEventListener('focusout',function(){setTimeout(updateKbInset,120);});
          function parseRgbLum(c){
            var m=c&&c.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?/);
            if(!m)return null;
            if(m[4]!==undefined&&parseFloat(m[4])===0)return null;
            return 0.299*Number(m[1])+0.587*Number(m[2])+0.114*Number(m[3]);
          }
          window.addEventListener('error',function(e){if(e&&e.message)showErr(e.message);});
          window.addEventListener('unhandledrejection',function(e){if(e&&e.reason){var m=String(e.reason);showErr(m);console.error(m);}});
          function checkBlank(){
            updateKbInset();
            var b=document.body;
            if(!b){console.error('HTML document is missing a <body> section.');return;}
            var cs=window.getComputedStyle(b);
            var bgLum=parseRgbLum(cs.backgroundColor);
            var fgLum=parseRgbLum(cs.color);
            if((bgLum===null||bgLum<45)&&(fgLum!==null&&fgLum<55)){
              b.style.color='#f8fafc';
            }
            if(bgLum===null||bgLum<45){
              var nodes=b.querySelectorAll('div,span,p,h1,h2,h3,h4,label,li,td,th,button,input,textarea,select');
              for(var k=0;k<nodes.length&&k<80;k++){
                var ncs=window.getComputedStyle(nodes[k]);
                var nbg=parseRgbLum(ncs.backgroundColor);
                var nfg=parseRgbLum(ncs.color);
                if((nbg===null||nbg<45)&&(nfg!==null&&nfg<55)){
                  nodes[k].style.color='#f8fafc';
                }
              }
            }
            var text=(b.innerText||'').trim();
            var media=b.querySelectorAll('button,input,textarea,select,canvas,svg,img,table,form');
            var hasVisibleMedia=false;
            for(var i=0;i<media.length;i++){
              var r=media[i].getBoundingClientRect();
              if(r.width>2&&r.height>2){hasVisibleMedia=true;break;}
            }
            if((!text||text.length<=4)&&!hasVisibleMedia){
              var msg=!text
                ?'Preview rendered blank — HTML body is empty or truncated.'
                :'Preview looks incomplete (only "'+text+'" rendered with no interactive UI).';
              showErr(msg);
              console.error(msg);
            }
          }
          if(document.readyState==='loading'){document.addEventListener('DOMContentLoaded',function(){setTimeout(checkBlank,350);});}
          else{setTimeout(checkBlank,350);}
        })();
        </script>
    """.trimIndent()

    val lower = cleanedExternalRefs.lowercase(Locale.US)
    val isFullDoc = lower.startsWith("<!doctype") || lower.startsWith("<html") ||
        (lower.contains("<html") && lower.contains("<body"))
    if (isFullDoc) {
        val headStartInjections = buildString {
            if (!lower.contains("name=\"viewport\"") && !lower.contains("name='viewport'")) {
                appendLine("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, viewport-fit=cover, interactive-widget=resizes-content\">")
            }
            append(contrastSafetyCss)
        }.trim()
        val headEndInjections = buildString {
            if (!hasInlineStyle || inlineStyleLength < 80) {
                appendLine(fallbackCss)
            }
            append(errorOverlayScript)
        }.trim()

        var doc = cleanedExternalRefs
        val headOpenMatch = Regex("<head\\b[^>]*>", RegexOption.IGNORE_CASE).find(doc)
        if (headOpenMatch != null) {
            val insertPos = headOpenMatch.range.last + 1
            doc = doc.substring(0, insertPos) + "\n$headStartInjections\n" + doc.substring(insertPos)
            return when {
                doc.contains("</head>", ignoreCase = true) ->
                    com.example.agent.OxyCodeStudioEngine.insertBeforeFirstTag(
                        doc,
                        Regex("</head>", RegexOption.IGNORE_CASE),
                        "$headEndInjections\n"
                    )
                doc.contains("<body", ignoreCase = true) ->
                    com.example.agent.OxyCodeStudioEngine.insertBeforeFirstTag(
                        doc,
                        Regex("<body", RegexOption.IGNORE_CASE),
                        "$headEndInjections\n"
                    )
                else -> "$doc\n$headEndInjections"
            }
        }
        val combinedInjections = "$headStartInjections\n$headEndInjections"
        return when {
            doc.contains("<body", ignoreCase = true) ->
                com.example.agent.OxyCodeStudioEngine.insertBeforeFirstTag(
                    doc,
                    Regex("<body", RegexOption.IGNORE_CASE),
                    "<head>\n$combinedInjections\n</head>\n"
                )
            else -> "$combinedInjections\n$doc"
        }
    }
    return """
        <!doctype html>
        <html>
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover, interactive-widget=resizes-content">
        $contrastSafetyCss
        $fallbackCss
        <style>
        svg { max-width: 100%; height: auto; display: block; }
        </style>
        $errorOverlayScript
        </head>
        <body>
        $cleanedExternalRefs
        </body>
        </html>
    """.trimIndent().trim()
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveHtmlPreviewSheet(
    htmlContent: String,
    onDismiss: () -> Unit,
    onCopiedHtml: () -> Unit,
    onAutoFixError: ((String) -> Unit)? = null
) {
    val palette = OxyTheme.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    val safeHtml = remember(htmlContent) { buildSafeHtmlPreviewDocument(htmlContent) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var renderCrashed by remember { mutableStateOf(false) }
    var useSoftwareLayer by remember { mutableStateOf(OxyWebViewRuntime.preferSoftwareLayer) }
    var showSourceFallback by remember { mutableStateOf(false) }
    var capturedJsError by remember(reloadKey, safeHtml) { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.sidebarBg,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.sidebarBg)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Live HTML Preview",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { showSourceFallback = !showSourceFallback }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = if (showSourceFallback) "Show live preview" else "View HTML source",
                            tint = if (showSourceFallback) palette.accentCta else palette.textSecondary
                        )
                    }
                    IconButton(
                        onClick = {
                            showSourceFallback = false
                            renderCrashed = false
                            reloadKey++
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reload preview",
                            tint = palette.textPrimary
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
                            tint = palette.textSecondary
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_html_preview")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close preview",
                            tint = palette.textPrimary
                        )
                    }
                }
            }

            HorizontalDivider(color = palette.borderSubtle)

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(if (renderCrashed || showSourceFallback) palette.bg else Color(0xFF090D16))
            ) {
                when {
                    showSourceFallback -> {
                        val hScroll = rememberScrollState()
                        val vScroll = rememberScrollState()
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(vScroll)
                                .padding(16.dp)
                                .horizontalScroll(hScroll)
                        ) {
                            Text(
                                text = "HTML Source View",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                            SelectionContainer {
                                Text(
                                    text = htmlContent,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        lineHeight = 19.sp
                                    ),
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }

                    renderCrashed -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = palette.amber,
                                modifier = Modifier.size(40.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Preview renderer restarted safely",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Compatibility software rendering protects against WebView renderer crashes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        OxyWebViewRuntime.preferSoftwareLayer = true
                                        useSoftwareLayer = true
                                        renderCrashed = false
                                        reloadKey++
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.accentCta,
                                        contentColor = palette.onAccentCta
                                    )
                                ) {
                                    Text("Restart Preview")
                                }
                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = palette.surface,
                                    border = BorderStroke(1.dp, palette.border),
                                    modifier = Modifier.clickable { showSourceFallback = true }
                                ) {
                                    Text(
                                        text = "View Source",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.textPrimary,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        key(reloadKey, useSoftwareLayer, safeHtml) {
                            AndroidView(
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        setLayerType(
                                            if (useSoftwareLayer) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_HARDWARE,
                                            null
                                        )
                                        setBackgroundColor(android.graphics.Color.parseColor("#090D16"))
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                                            settings.safeBrowsingEnabled = false
                                        }
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        settings.allowFileAccess = false
                                        settings.allowContentAccess = false
                                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                        settings.setSupportMultipleWindows(false)
                                        settings.javaScriptCanOpenWindowsAutomatically = false
                                        settings.mediaPlaybackRequiresUserGesture = true
                                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                        overScrollMode = View.OVER_SCROLL_NEVER
                                        isVerticalScrollBarEnabled = false
                                        isHorizontalScrollBarEnabled = false
                                        settings.useWideViewPort = true
                                        settings.loadWithOverviewMode = false
                                        settings.builtInZoomControls = false
                                        settings.displayZoomControls = false

                                        webChromeClient = object : WebChromeClient() {
                                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                                if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                                    val rawMsg = consoleMessage.message()?.trim().orEmpty()
                                                    if (rawMsg.isNotBlank() && capturedJsError == null) {
                                                        val lineNo = consoleMessage.lineNumber()
                                                        val formatted = if (lineNo > 0) "$rawMsg (line $lineNo)" else rawMsg
                                                        post { capturedJsError = formatted.take(220) }
                                                    }
                                                }
                                                return super.onConsoleMessage(consoleMessage)
                                            }
                                        }
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): Boolean {
                                                val url = request?.url?.toString().orEmpty()
                                                return !isAllowedHtmlPreviewUrl(url)
                                            }

                                            override fun shouldInterceptRequest(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): WebResourceResponse? {
                                                val url = request?.url?.toString().orEmpty()
                                                return if (isAllowedHtmlPreviewUrl(url)) {
                                                    null
                                                } else {
                                                    WebResourceResponse(
                                                        "text/plain",
                                                        "UTF-8",
                                                        ByteArrayInputStream(ByteArray(0))
                                                    )
                                                }
                                            }

                                            override fun onRenderProcessGone(
                                                view: WebView?,
                                                detail: RenderProcessGoneDetail?
                                            ): Boolean {
                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                                    OxyWebViewRuntime.safeDestroyWebView(view)
                                                    OxyWebViewRuntime.preferSoftwareLayer = true
                                                    OxyWebViewRuntime.rendererCrashCount += 1
                                                    useSoftwareLayer = true
                                                    renderCrashed = true
                                                    return true
                                                }
                                                return super.onRenderProcessGone(view, detail)
                                            }
                                        }
                                        loadDataWithBaseURL(
                                            "https://oxy.local/",
                                            safeHtml,
                                            "text/html",
                                            "UTF-8",
                                            null
                                        )
                                    }
                                },
                                update = { webView ->
                                    val expectedLayer =
                                        if (useSoftwareLayer) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_HARDWARE
                                    if (webView.layerType != expectedLayer) {
                                        webView.setLayerType(expectedLayer, null)
                                    }
                                },
                                onRelease = { webView ->
                                    OxyWebViewRuntime.safeDestroyWebView(webView)
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = capturedJsError != null && onAutoFixError != null) {
                val errText = capturedJsError.orEmpty()
                Surface(
                    color = palette.red.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, palette.red.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "JavaScript error",
                            tint = palette.red,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = errText,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onAutoFixError?.invoke(errText) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentCta,
                                contentColor = palette.onAccentCta
                            ),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.testTag("preview_autofix_js_error_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Fix with OXY", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}
