package com.example.agent

import java.util.Locale

enum class CodingSubType {
    WEB_APP_HTML,
    CODE_DEBUG_FIX,
    GENERAL_CODE
}

data class HtmlAuditReport(
    val isValid: Boolean,
    val defects: List<String> = emptyList()
)

/**
 * High-precision coding intelligence, multi-block HTML/CSS/JS fusion, syntax auto-repair,
 * and self-verification engine engineered specifically for on-device 1B–3B offline LLMs.
 */
object OxyCodeStudioEngine {

    private val NON_WEB_LANGUAGE_EXPLICIT = listOf(
        "python", "kotlin", "java", "c++", "cpp", "c#", "csharp", "rust", "golang", "go lang",
        "swift", "dart", "flutter", "jetpack compose", "android studio", "sql", "bash", "shell script",
        "cli", "terminal", "console app", "node.js", "express", "django", "flask", "spring boot"
    )

    private val WEB_APP_SIGNALS = listOf(
        "html", "webpage", "web page", "website", "web app", "webapp", "live preview", "css",
        "calculator", "scientific calculator", "todo", "to-do", "timer", "pomodoro", "stopwatch",
        "clock", "game", "snake", "tic tac toe", "tic-tac-toe", "pong", "flappy", "tetris",
        "memory game", "quiz app", "converter", "unit converter", "notes app", "calendar",
        "dashboard", "landing page", "portfolio", "login page", "signup page", "form ui",
        "drawing app", "paint app", "whiteboard", "music player", "weather ui", "chat ui",
        "counter app", "bmi calculator", "emi calculator", "age calculator", "expense tracker"
    )

    fun detectCodingSubType(prompt: String, isDebugging: Boolean = false): CodingSubType {
        if (isDebugging) return CodingSubType.CODE_DEBUG_FIX
        val lower = prompt.lowercase(Locale.ROOT).trim()
        val explicitlyNonWeb = OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, NON_WEB_LANGUAGE_EXPLICIT) &&
            !OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, listOf("html", "webpage", "website", "live preview", "web app"))
        if (explicitlyNonWeb) return CodingSubType.GENERAL_CODE
        if (OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, WEB_APP_SIGNALS)) {
            return CodingSubType.WEB_APP_HTML
        }
        return CodingSubType.GENERAL_CODE
    }

    /**
     * Compact, crystal-clear coding system instruction powered by OxyWebDevKnowledgeBase so
     * even 0.6B–1.7B offline models generate sleek, modern, bug-free apps on the first try.
     */
    fun buildCodingSystemPrompt(
        subType: CodingSubType,
        userPrompt: String,
        uiThemeId: String = "obsidian_glass"
    ): String {
        return when (subType) {
            CodingSubType.WEB_APP_HTML -> buildString {
                append("Output ONE self-contained ```html file (<!DOCTYPE html> to </html>) with embedded <style> and <script>. ")
                if (userPrompt.contains("calc", ignoreCase = true)) {
                    append("Calculator: include full digits 0-9, operators, clear, backspace, equals, and safe JS evaluation. ")
                }
                append(OxyWebDevKnowledgeBase.buildCompactWebDevBlueprint(userPrompt, uiThemeId))
                append(" Clean JS: never redeclare the same let/const names, never use prompt()/alert(), and zero TODO placeholders.")
            }
            CodingSubType.CODE_DEBUG_FIX -> {
                "State the exact root cause in 1-2 lines, then output the complete fixed runnable code inside ONE ```language block with real newlines and zero syntax errors or placeholders."
            }
            CodingSubType.GENERAL_CODE -> {
                "Write clean, complete, bug-free runnable code inside ONE ```language block with real newlines. ${OxyWebDevKnowledgeBase.buildCompactGeneralCodeKnowledge(userPrompt)}"
            }
        }
    }

    /**
     * Post-processes any coding reply:
     * 1. Fuses split ```html + ```css + ```js blocks into a single Live-Preview-ready ```html file.
     * 2. Repairs common small-LLM HTML/CSS/JS mistakes and upgrades barebones Arial/#f0f0f0 pages
     *    using the selected OxyWebDevKnowledgeBase UI design theme.
     * 3. Ensures all fenced code blocks are cleanly closed.
     */
    fun postProcessCodingReply(
        userPrompt: String,
        rawMarkdown: String,
        uiThemeId: String = "obsidian_glass"
    ): String {
        val trimmed = rawMarkdown.trim()
        if (trimmed.isEmpty()) return trimmed

        val fused = fuseSplitWebCodeBlocks(trimmed)
        val blockRegex = Regex("""```([A-Za-z0-9_+\-#.]*)([ \t]+[^\r\n]*)?\r?\n([\s\S]*?)(?:```|$)""")
        var modified = false
        val rebuilt = StringBuilder(fused.length + 128)
        var cursor = 0

        for (match in blockRegex.findAll(fused)) {
            rebuilt.append(fused, cursor, match.range.first)
            val lang = match.groupValues[1].trim()
            val headerAttrs = match.groupValues[2]
            val body = match.groupValues[3].trimEnd()
            val lowerLang = lang.lowercase(Locale.ROOT)
            val isHtmlBlock = lowerLang in setOf("html", "htm") ||
                body.trimStart().startsWith("<!doctype html", ignoreCase = true) ||
                body.trimStart().startsWith("<html", ignoreCase = true)

            if (isHtmlBlock && body.isNotBlank()) {
                val repaired = repairHtmlDocument(body, userPrompt = userPrompt, uiThemeId = uiThemeId)
                if (repaired != body) modified = true
                val outLang = if (lang.isBlank()) "html" else lang
                rebuilt.append("```").append(outLang).append(headerAttrs).append("\n")
                rebuilt.append(repaired)
                rebuilt.append("\n```")
            } else {
                rebuilt.append(match.value)
                if (!match.value.trimEnd().endsWith("```")) {
                    rebuilt.append("\n```")
                    modified = true
                }
            }
            cursor = match.range.last + 1
        }

        if (cursor == 0) {
            // Model output raw HTML without markdown fences for a web app request
            val subType = detectCodingSubType(userPrompt)
            val looksRawHtml = trimmed.contains("<!doctype html", ignoreCase = true) ||
                (trimmed.contains("<html", ignoreCase = true) && trimmed.contains("<body", ignoreCase = true))
            if (subType == CodingSubType.WEB_APP_HTML && looksRawHtml) {
                val startIdx = trimmed.indexOf('<').coerceAtLeast(0)
                val prefix = trimmed.substring(0, startIdx).trim()
                val repaired = repairHtmlDocument(
                    trimmed.substring(startIdx),
                    userPrompt = userPrompt,
                    uiThemeId = uiThemeId
                )
                return buildString {
                    if (prefix.isNotBlank()) {
                        appendLine(prefix)
                        appendLine()
                    }
                    appendLine("```html")
                    appendLine(repaired)
                    append("```")
                }
            }
            return trimmed
        }

        if (cursor < fused.length) {
            rebuilt.append(fused, cursor, fused.length)
        }
        return if (modified || fused != trimmed) rebuilt.toString().trim() else trimmed
    }

    /**
     * When a small model outputs separate ```html, ```css, and/or ```js blocks instead of one
     * self-contained file, merges CSS into <style> and JS into <script> inside ONE ```html block.
     */
    fun fuseSplitWebCodeBlocks(markdown: String): String {
        val blockRegex = Regex("""```([A-Za-z0-9_+\-#.]*)([ \t]+[^\r\n]*)?\r?\n([\s\S]*?)```""")
        val matches = blockRegex.findAll(markdown).toList()
        if (matches.size < 2) return markdown

        val explicitFilePathRegex = Regex("""^[A-Za-z0-9._/\-]+\.(?:html?|css|m?js|jsx|ts|tsx)$""", RegexOption.IGNORE_CASE)
        val labeledFileCount = matches.count { m ->
            val header = m.groupValues[2].trim()
            header.isNotEmpty() && explicitFilePathRegex.matches(header)
        }
        // Preserve multi-file project workspace replies (e.g. ```html index.html + ```css styles.css + ```js app.js)
        if (labeledFileCount >= 2) return markdown

        var htmlMatch: MatchResult? = null
        val cssParts = mutableListOf<String>()
        val jsParts = mutableListOf<String>()
        val consumedRanges = mutableListOf<IntRange>()

        for (m in matches) {
            val lang = m.groupValues[1].trim().lowercase(Locale.ROOT)
            val body = m.groupValues[3].trim()
            if (body.isEmpty()) continue
            when {
                lang in setOf("html", "htm") ||
                    body.startsWith("<!doctype html", ignoreCase = true) ||
                    body.startsWith("<html", ignoreCase = true) -> {
                    if (htmlMatch == null) {
                        htmlMatch = m
                        consumedRanges.add(m.range)
                    }
                }
                lang == "css" -> {
                    cssParts.add(body)
                    consumedRanges.add(m.range)
                }
                lang in setOf("js", "javascript") -> {
                    jsParts.add(body)
                    consumedRanges.add(m.range)
                }
            }
        }

        val targetHtml = htmlMatch ?: return markdown
        if (cssParts.isEmpty() && jsParts.isEmpty()) return markdown

        val htmlHeaderAttrs = targetHtml.groupValues[2]
        var mergedHtml = targetHtml.groupValues[3].trim()
            .replace(Regex("""<link[^>]+rel=["']?stylesheet["']?[^>]*>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<script[^>]+src=["'][^"']+["'][^>]*>\s*</script>""", RegexOption.IGNORE_CASE), "")

        if (cssParts.isNotEmpty()) {
            val styleTag = "<style>\n${cssParts.joinToString("\n\n")}\n</style>"
            mergedHtml = when {
                mergedHtml.contains("</head>", ignoreCase = true) ->
                    insertBeforeFirstTag(mergedHtml, Regex("</head>", RegexOption.IGNORE_CASE), "$styleTag\n")
                mergedHtml.contains("<body", ignoreCase = true) ->
                    insertBeforeFirstTag(mergedHtml, Regex("<body", RegexOption.IGNORE_CASE), "<head>\n$styleTag\n</head>\n")
                else -> "$styleTag\n$mergedHtml"
            }
        }

        if (jsParts.isNotEmpty()) {
            val scriptTag = "<script>\n${jsParts.joinToString("\n\n")}\n</script>"
            mergedHtml = when {
                mergedHtml.contains("</body>", ignoreCase = true) ->
                    insertBeforeFirstTag(mergedHtml, Regex("</body>", RegexOption.IGNORE_CASE), "$scriptTag\n")
                mergedHtml.contains("</html>", ignoreCase = true) ->
                    insertBeforeFirstTag(mergedHtml, Regex("</html>", RegexOption.IGNORE_CASE), "$scriptTag\n")
                else -> "$mergedHtml\n$scriptTag"
            }
        }

        val firstBlockStart = consumedRanges.minOf { it.first }
        val lastBlockEnd = consumedRanges.maxOf { it.last } + 1
        val intro = markdown.substring(0, firstBlockStart)
            .replace(Regex("""(?im)^\s*(?:#+\s*)?(?:html|index\.html|1\.\s*html)\s*:?\s*$"""), "")
            .trim()
        val outro = if (lastBlockEnd < markdown.length) {
            markdown.substring(lastBlockEnd).trim()
        } else ""

        return buildString {
            if (intro.isNotBlank()) {
                appendLine(intro)
                appendLine()
            }
            appendLine("```html$htmlHeaderAttrs")
            appendLine(mergedHtml.trim())
            append("```")
            if (outro.isNotBlank()) {
                appendLine()
                appendLine()
                append(outro)
            }
        }
    }

    /**
     * Repairs common structural & JavaScript defects in small-model HTML single-file apps:
     * - Strips broken relative <link href="style.css"> / <script src="app.js">
     * - Auto-closes missing </style>, </script>, </body>, </html>
     * - Balances truncated JS braces/parens at EOF
     * - Rewrites colliding duplicate top-level let/const declarations to var
     * - Bridges mismatched inline onclick="fnName()" handlers when a single matching function exists
     */
    fun repairHtmlDocument(
        rawHtml: String,
        userPrompt: String = "",
        uiThemeId: String = "obsidian_glass"
    ): String {
        var html = rawHtml
            .replace("\u0000", "")
            .replace(Regex("""<link[^>]+rel=["']?stylesheet["']?[^>]*>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<script[^>]+src=["'][^"']+["'][^>]*>\s*</script>""", RegexOption.IGNORE_CASE), "")
            .trim()

        if (html.isEmpty()) return html

        // Inject mobile viewport meta if <head> exists without viewport so Live Preview always scales crisply
        if (html.contains("<head", ignoreCase = true) && !html.contains("name=\"viewport\"", ignoreCase = true) &&
            !html.contains("name='viewport'", ignoreCase = true)
        ) {
            html = html.replaceFirst(
                Regex("<head([^>]*)>", RegexOption.IGNORE_CASE),
                "<head$1>\n<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, viewport-fit=cover, interactive-widget=resizes-content\">"
            )
        }

        // Ensure proper closing </style> BEFORE </head> or <body> (never at EOF swallowing <body>!)
        val openStyleMatches = Regex("""<style\b[^>]*>""", RegexOption.IGNORE_CASE).findAll(html).toList()
        val closeStyleCount = Regex("""</style>""", RegexOption.IGNORE_CASE).findAll(html).count()
        if (openStyleMatches.size > closeStyleCount) {
            val lastStyleEnd = openStyleMatches.last().range.last + 1
            val afterStyle = html.substring(lastStyleEnd)
            val headCloseInAfter = Regex("""</head>""", RegexOption.IGNORE_CASE).find(afterStyle)
            val bodyOpenInAfter = Regex("""<body\b""", RegexOption.IGNORE_CASE).find(afterStyle)
            val insertOffset = headCloseInAfter?.range?.first ?: bodyOpenInAfter?.range?.first
            html = if (insertOffset != null) {
                val cutPos = lastStyleEnd + insertOffset
                html.substring(0, cutPos).trimEnd() + "\n</style>\n" + html.substring(cutPos)
            } else {
                "$html\n</style>"
            }
        }

        // Balance any truncated CSS comments or unclosed `{` blocks inside <style>...</style>
        val styleBlockRegex = Regex("""(<style\b[^>]*>)([\s\S]*?)(</style>)""", RegexOption.IGNORE_CASE)
        html = styleBlockRegex.replace(html) { m ->
            val fixedCss = closeUnclosedCssBraces(m.groupValues[2])
            "${m.groupValues[1]}\n$fixedCss\n${m.groupValues[3]}"
        }

        val openScriptCount = Regex("""<script\b""", RegexOption.IGNORE_CASE).findAll(html).count()
        val closeScriptCount = Regex("""</script>""", RegexOption.IGNORE_CASE).findAll(html).count()
        if (openScriptCount > closeScriptCount) {
            // Balance trailing unclosed JS brackets/parens/braces before closing </script>
            val lastScriptIdx = html.lastIndexOf("<script", ignoreCase = true)
            val bodyStart = html.indexOf('>', lastScriptIdx)
            if (bodyStart > 0 && bodyStart + 1 < html.length) {
                val jsBody = html.substring(bodyStart + 1)
                val balance = analyzeJsDelimiters(jsBody)
                val patchTail = buildString {
                    if (balance.brackets in 1..4) repeat(balance.brackets) { append(']') }
                    if (balance.parens in 1..4) repeat(balance.parens) { append(')') }
                    if (balance.braces in 1..4) {
                        append('\n')
                        repeat(balance.braces) { append("}\n") }
                    }
                }
                html = "$html$patchTail\n</script>"
            } else {
                html = "$html\n</script>"
            }
        } else {
            // Even when </script> is closed, balance positive trailing unclosed delimiters in inline <script>
            val closedScriptRegex = Regex("""(<script\b([^>]*)>)([\s\S]*?)(</script>)""", RegexOption.IGNORE_CASE)
            val lastInlineScript = closedScriptRegex.findAll(html)
                .lastOrNull { !Regex("""\bsrc\s*=""", RegexOption.IGNORE_CASE).containsMatchIn(it.groupValues[2]) }
            if (lastInlineScript != null) {
                val jsBody = lastInlineScript.groupValues[3]
                val balance = analyzeJsDelimiters(jsBody)
                if (balance.brackets in 0..4 && balance.parens in 0..4 && balance.braces in 0..4 &&
                    (balance.brackets > 0 || balance.parens > 0 || balance.braces > 0)
                ) {
                    val patchTail = buildString {
                        if (balance.brackets > 0) repeat(balance.brackets) { append(']') }
                        if (balance.parens > 0) repeat(balance.parens) { append(')') }
                        if (balance.braces > 0) {
                            append('\n')
                            repeat(balance.braces) { append("}\n") }
                        }
                    }
                    val updatedScript = "${lastInlineScript.groupValues[1]}$jsBody$patchTail${lastInlineScript.groupValues[4]}"
                    html = html.replaceRange(lastInlineScript.range, updatedScript)
                }
            }
        }

        if (html.contains("<body", ignoreCase = true) && !html.contains("</body>", ignoreCase = true)) {
            html = "$html\n</body>"
        }
        if (html.contains("<html", ignoreCase = true) && !html.contains("</html>", ignoreCase = true)) {
            html = "$html\n</html>"
        }

        // Deduplicate colliding top-level let/const declarations (e.g. `const display` + `let display`)
        html = repairDuplicateTopLevelJsDecls(html)

        // Bridge mismatched inline onclick="foo(...)" handlers if the JS defined an obvious alias
        html = repairMismatchedOnClickHandlers(html)

        // Upgrade barebones textbook HTML (plain Arial / #f0f0f0 / unstyled layout) with the selected UI theme
        if (needsModernUiPolish(html)) {
            val isCalc = userPrompt.contains("calculator", ignoreCase = true) ||
                html.contains("calculator", ignoreCase = true)
            val polishLayer = OxyWebDevKnowledgeBase.buildThemePolishCssLayer(uiThemeId, isCalculator = isCalc)
            html = when {
                html.contains("</head>", ignoreCase = true) ->
                    insertBeforeFirstTag(html, Regex("</head>", RegexOption.IGNORE_CASE), "$polishLayer\n")
                html.contains("<body", ignoreCase = true) ->
                    insertBeforeFirstTag(html, Regex("<body", RegexOption.IGNORE_CASE), "$polishLayer\n")
                else -> "$polishLayer\n$html"
            }
        }

        return html.trim()
    }

    /**
     * Literally inserts [insertion] right before the first match of [tagRegex] without interpreting
     * `$` or `\` in [insertion] as regex replacement backreferences (fixes JS template literal `${...}` corruption!).
     */
    internal fun insertBeforeFirstTag(source: String, tagRegex: Regex, insertion: String): String {
        val match = tagRegex.find(source) ?: return source
        return source.substring(0, match.range.first) + insertion + source.substring(match.range.first)
    }

    /**
     * Detects outdated/barebones small-LLM HTML styling (e.g. plain `font-family: Arial`,
     * `#f0f0f0`/`#fff` gray textbook background, or missing `<style>`) without touching
     * intentionally crafted modern dark/custom designs.
     */
    internal fun closeUnclosedCssBraces(rawCss: String): String {
        val trimmed = rawCss.trim()
        if (trimmed.isEmpty()) return trimmed
        var depth = 0
        var inBlockComment = false
        var quote: Char? = null
        var i = 0
        val n = trimmed.length
        while (i < n) {
            val c = trimmed[i]
            if (inBlockComment) {
                if (c == '*' && i + 1 < n && trimmed[i + 1] == '/') {
                    inBlockComment = false
                    i += 2
                    continue
                }
                i++
                continue
            }
            if (quote != null) {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == quote) {
                    quote = null
                }
                i++
                continue
            }
            if (c == '/' && i + 1 < n && trimmed[i + 1] == '*') {
                inBlockComment = true
                i += 2
                continue
            }
            if (c == '\'' || c == '"') {
                quote = c
                i++
                continue
            }
            if (c == '{') {
                depth++
            } else if (c == '}' && depth > 0) {
                depth--
            }
            i++
        }
        return buildString {
            append(trimmed)
            if (quote != null) append(quote)
            if (inBlockComment) append(" */")
            if (depth > 0) {
                val lastSig = trimmed.trimEnd().lastOrNull()
                if (lastSig != null && lastSig != ';' && lastSig != '{' && lastSig != '}') {
                    append(';')
                }
                repeat(depth) { append("\n}") }
            }
        }
    }

    internal fun needsModernUiPolish(html: String): Boolean {
        if (html.contains("data-oxy-ui-polish", ignoreCase = true)) return false
        if (!html.contains("<body", ignoreCase = true) && !html.contains("<button", ignoreCase = true)) return false
        val styleMatches = Regex("""<style\b[^>]*>([\s\S]*?)</style>""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .map { it.groupValues[1] }
            .joinToString("\n")
        if (styleMatches.isBlank()) return true
        val lowerCss = styleMatches.lowercase(Locale.ROOT)
        val hasDarkBgToken = Regex("""background(?:-color)?\s*:[^;{}]*(?:#0f172a|#090d16|#0b1120|#111827|#121212|#111\b|#000\b)""")
            .containsMatchIn(lowerCss)
        val hasModernDesignTokens = lowerCss.contains("linear-gradient") ||
            lowerCss.contains("radial-gradient") ||
            lowerCss.contains("backdrop-filter") ||
            lowerCss.contains(":root") ||
            hasDarkBgToken
        val hasForegroundTextColor = Regex("""(?:^|[;{\s])color\s*:""").containsMatchIn(lowerCss)
        val hasStyledInteractiveControls = !html.contains("<button", ignoreCase = true) || lowerCss.contains("button")
        val isSubstantialStyledCss = styleMatches.length >= 220 && hasForegroundTextColor && hasStyledInteractiveControls
        if (hasModernDesignTokens && isSubstantialStyledCss) return false
        val looksTextbookLegacy = lowerCss.contains("arial") ||
            lowerCss.contains("#f0f0f0") ||
            lowerCss.contains("#f4f4f4") ||
            lowerCss.contains("#eeeeee") ||
            !hasForegroundTextColor ||
            !hasStyledInteractiveControls ||
            styleMatches.length < 360
        return looksTextbookLegacy
    }

    private val INTERACTIVE_APP_SIGNALS = listOf(
        "calculator", "scientific calculator", "todo", "to-do", "timer", "pomodoro", "stopwatch",
        "clock", "game", "snake", "tic tac toe", "tic-tac-toe", "pong", "flappy", "tetris",
        "memory game", "quiz", "converter", "notes app", "counter", "expense", "budget",
        "tracker", "drawing", "paint", "whiteboard", "music player", "dashboard", "calendar", "2048"
    )

    internal fun requiresInteractiveJavascript(userPrompt: String): Boolean {
        val lower = userPrompt.lowercase(Locale.ROOT)
        return OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, INTERACTIVE_APP_SIGNALS)
    }

    /**
     * Audits an HTML app for structural & functional completeness so OxyAiEngine can trigger
     * a fast automatic self-repair pass if a small model produced broken or incomplete code.
     */
    fun auditHtmlApp(rawHtml: String, userPrompt: String): HtmlAuditReport {
        val defects = mutableListOf<String>()
        val html = rawHtml.trim()
        if (html.length < 120) {
            return HtmlAuditReport(false, listOf("HTML output is too short or incomplete"))
        }

        // Verify <style> is properly closed BEFORE <body> so CSS never swallows the visible page
        val firstStyleIdx = html.indexOf("<style", ignoreCase = true)
        val firstBodyIdx = html.indexOf("<body", ignoreCase = true)
        if (firstStyleIdx >= 0) {
            val closeStyleAfter = html.indexOf("</style>", startIndex = firstStyleIdx, ignoreCase = true)
            if (closeStyleAfter < 0 || (firstBodyIdx in 0 until closeStyleAfter)) {
                defects.add("unclosed <style> tag hides visible HTML body")
            }
        }

        // Extract visible DOM markup outside <head>/<style>/<script> to catch blank/CSS-only pages
        val visibleMarkup = extractVisibleBodyMarkup(html)
        val hasVisibleDomElements = Regex(
            """<(?:div|main|section|header|article|form|button|input|canvas|svg|h1|h2|h3|p|table|ul|ol|span)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(visibleMarkup)
        if (visibleMarkup.length < 24 || !hasVisibleDomElements) {
            defects.add("missing visible HTML body content (renders blank screen)")
        }

        val needsJs = requiresInteractiveJavascript(userPrompt)
        val scriptRegex = Regex("""<script\b[^>]*>([\s\S]*?)</script>""", RegexOption.IGNORE_CASE)
        val scripts = scriptRegex.findAll(html).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
        val combinedJs = scripts.joinToString("\n")

        if (needsJs && combinedJs.length < 45) {
            defects.add("missing working JavaScript inside <script>...</script>")
        } else if (combinedJs.isNotEmpty()) {
            val balance = analyzeJsDelimiters(combinedJs)
            if (balance.braces != 0) {
                defects.add("unbalanced curly braces in JavaScript (delta=${balance.braces})")
            }
            if (balance.parens != 0) {
                defects.add("unbalanced parentheses in JavaScript (delta=${balance.parens})")
            }
            if (balance.brackets != 0) {
                defects.add("unbalanced square brackets in JavaScript (delta=${balance.brackets})")
            }
            if (Regex("""\bprompt\s*\(""").containsMatchIn(combinedJs)) {
                defects.add("uses blocking prompt() instead of DOM inputs/buttons")
            }
            if (Regex("""//\s*(?:todo|add\s+logic|implement\s+here)|\.\.\.\s*(?:rest|more)\s+of\s+code""", RegexOption.IGNORE_CASE).containsMatchIn(combinedJs)) {
                defects.add("contains unfinished TODO or placeholder comments")
            }
            val undefinedHandlers = findUnresolvedOnClickHandlers(html, combinedJs)
            if (undefinedHandlers.isNotEmpty()) {
                defects.add("undefined onclick handler(s): ${undefinedHandlers.take(3).joinToString(", ")}")
            }
            val missingDomIds = findMissingReferencedDomIds(visibleMarkup, combinedJs)
            if (missingDomIds.isNotEmpty()) {
                defects.add("JS references missing DOM id(s): ${missingDomIds.take(3).joinToString(", ")}")
            }
        }

        if (html.contains("lorem ipsum", ignoreCase = true)) {
            defects.add("contains placeholder 'Lorem ipsum' text instead of real content")
        }

        val hasInteractiveControls = visibleMarkup.contains("<button", ignoreCase = true) ||
            visibleMarkup.contains("<input", ignoreCase = true) ||
            visibleMarkup.contains("<canvas", ignoreCase = true) ||
            combinedJs.contains("createElement", ignoreCase = true) ||
            combinedJs.contains(".innerHTML", ignoreCase = true)
        if (needsJs && !hasInteractiveControls) {
            defects.add("missing interactive UI controls (<button>, <input>, or <canvas>)")
        }

        // Specific verification for calculators (ensures ALL 0-9 digits + scientific ops if requested!)
        if (userPrompt.contains("calculator", ignoreCase = true)) {
            val buildsKeypadDynamically = Regex(
                """(?:createElement\s*\(\s*["']button["']|\.map\s*\(|innerHTML\s*\+?=)""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(combinedJs)
            val buttonCount = Regex("""<button\b""", RegexOption.IGNORE_CASE).findAll(html).count() +
                Regex("""<input[^>]+type=["']button["']""", RegexOption.IGNORE_CASE).findAll(html).count()
            if (!buildsKeypadDynamically && buttonCount < 14) {
                defects.add("calculator is missing required digit/operator buttons (found only $buttonCount)")
            }
            val missingDigits = if (buildsKeypadDynamically) {
                emptyList()
            } else {
                ('0'..'9').filter { d ->
                    !Regex(""">$d<|value=["']$d["']|data-v=["']$d["']|['"]$d['"]""", RegexOption.IGNORE_CASE)
                        .containsMatchIn(html)
                }
            }
            if (missingDigits.isNotEmpty()) {
                defects.add("calculator keypad is missing digits: ${missingDigits.joinToString(", ")}")
            }
            if (!buildsKeypadDynamically) {
                val duplicateDigits = ('0'..'9').filter { d ->
                    Regex("""<button\b[^>]*>\s*$d\s*</button>""", RegexOption.IGNORE_CASE)
                        .findAll(html)
                        .count() > 1
                }
                if (duplicateDigits.size >= 3) {
                    defects.add("calculator repeats duplicate digit buttons (${duplicateDigits.joinToString(", ")})")
                }
            }
            if (userPrompt.contains("scientific", ignoreCase = true)) {
                val hasSciOps = Regex("""\b(?:sin|cos|tan|sqrt|log)\b""", RegexOption.IGNORE_CASE)
                    .findAll(html)
                    .map { it.value.lowercase(Locale.ROOT) }
                    .distinct()
                    .count() >= 3
                if (!hasSciOps) {
                    defects.add("scientific calculator is missing scientific keys/functions (sin, cos, tan, sqrt, log)")
                }
            }
            val hasEvalOrMath = Regex("""\b(?:Function|eval|calculate|compute|switch)\b|[+\-*/]\s*=""")
                .containsMatchIn(combinedJs)
            if (!hasEvalOrMath) {
                defects.add("calculator JavaScript is missing arithmetic evaluation logic")
            }
        }

        return HtmlAuditReport(
            isValid = defects.isEmpty(),
            defects = defects
        )
    }

    internal fun extractVisibleBodyMarkup(html: String): String {
        val bodyMatch = Regex("""<body\b[^>]*>([\s\S]*?)(?:</body>|$)""", RegexOption.IGNORE_CASE).find(html)
        val rawRegion = if (bodyMatch != null) {
            bodyMatch.groupValues[1]
        } else {
            html.replace(Regex("""<head\b[^>]*>[\s\S]*?(?:</head>|$)""", RegexOption.IGNORE_CASE), "")
        }
        return rawRegion
            .replace(Regex("""<style\b[^>]*>[\s\S]*?(?:</style>|$)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<script\b[^>]*>[\s\S]*?(?:</script>|$)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<!--[\s\S]*?-->"""), "")
            .trim()
    }

    internal fun findMissingReferencedDomIds(visibleMarkup: String, combinedJs: String): List<String> {
        if (combinedJs.isBlank()) return emptyList()
        val definedIds = Regex("""\bid\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .findAll(visibleMarkup)
            .map { it.groupValues[1].trim() }
            .toSet()
        // Skip check if JS dynamically creates elements with IDs (`innerHTML` / `createElement` / `.id =`)
        val createsDynamicIds = combinedJs.contains(".id =", ignoreCase = true) ||
            combinedJs.contains(".id=", ignoreCase = true) ||
            Regex("""id\s*=\s*["'`]""").containsMatchIn(combinedJs)
        if (createsDynamicIds) return emptyList()

        val referenced = Regex("""getElementById\s*\(\s*["']([A-Za-z0-9_\-]+)["']\s*\)""")
            .findAll(combinedJs)
            .map { it.groupValues[1].trim() }
            .distinct()
            .toList()
        return referenced.filter { it !in definedIds }
    }

    fun extractFirstHtmlBlock(markdown: String): String? {
        val regex = Regex("""```(?:html|htm)?(?:[ \t]+[^\r\n]*)?\r?\n([\s\S]*?)(?:```|$)""", RegexOption.IGNORE_CASE)
        for (m in regex.findAll(markdown)) {
            val code = m.groupValues[1].trim()
            if (code.contains("<html", ignoreCase = true) ||
                code.contains("<!doctype", ignoreCase = true) ||
                (code.contains("<style", ignoreCase = true) && code.contains("<script", ignoreCase = true)) ||
                (code.contains("<button", ignoreCase = true) && code.contains("<script", ignoreCase = true))
            ) {
                return code
            }
        }
        return null
    }

    internal data class JsDelimiterBalance(
        val braces: Int,
        val parens: Int,
        val brackets: Int
    )

    internal fun countUnclosedJsDelimiters(js: String): Pair<Int, Int> {
        val b = analyzeJsDelimiters(js)
        return b.braces to b.parens
    }

    internal fun analyzeJsDelimiters(js: String): JsDelimiterBalance {
        var braceDepth = 0
        var parenDepth = 0
        var bracketDepth = 0
        var i = 0
        val n = js.length
        while (i < n) {
            val ch = js[i]
            if (ch == '/' && i + 1 < n && js[i + 1] == '/') {
                i += 2
                while (i < n && js[i] != '\n') i++
                continue
            }
            if (ch == '/' && i + 1 < n && js[i + 1] == '*') {
                i += 2
                while (i + 1 < n && !(js[i] == '*' && js[i + 1] == '/')) i++
                i = (i + 2).coerceAtMost(n)
                continue
            }
            if (ch == '\'' || ch == '"' || ch == '`') {
                val q = ch
                i++
                while (i < n) {
                    if (js[i] == '\\') i += 2
                    else if (js[i] == q) {
                        i++
                        break
                    } else i++
                }
                continue
            }
            when (ch) {
                '{' -> braceDepth++
                '}' -> braceDepth--
                '(' -> parenDepth++
                ')' -> parenDepth--
                '[' -> bracketDepth++
                ']' -> bracketDepth--
            }
            i++
        }
        return JsDelimiterBalance(braceDepth, parenDepth, bracketDepth)
    }

    private fun repairDuplicateTopLevelJsDecls(html: String): String {
        val scriptRegex = Regex("""(<script\b([^>]*)>)([\s\S]*?)(</script>)""", RegexOption.IGNORE_CASE)
        val matches = scriptRegex.findAll(html).toList()
        if (matches.isEmpty()) return html

        data class Decl(val scriptIdx: Int, val kwStart: Int, val kwEnd: Int, val kw: String, val name: String)
        val decls = mutableListOf<Decl>()
        fun isIdentStart(c: Char) = c == '_' || c == '$' || c.isLetter()
        fun isIdentPart(c: Char) = c == '_' || c == '$' || c.isLetterOrDigit()

        matches.forEachIndexed { scriptIdx, match ->
            if (Regex("""\bsrc\s*=""", RegexOption.IGNORE_CASE).containsMatchIn(match.groupValues[2])) return@forEachIndexed
            val body = match.groupValues[3]
            var brace = 0
            var paren = 0
            var i = 0
            val n = body.length
            while (i < n) {
                val ch = body[i]
                if (ch == '/' && i + 1 < n && body[i + 1] == '/') {
                    i += 2
                    while (i < n && body[i] != '\n') i++
                    continue
                }
                if (ch == '/' && i + 1 < n && body[i + 1] == '*') {
                    i += 2
                    while (i + 1 < n && !(body[i] == '*' && body[i + 1] == '/')) i++
                    i = (i + 2).coerceAtMost(n)
                    continue
                }
                if (ch == '\'' || ch == '"' || ch == '`') {
                    val q = ch
                    i++
                    while (i < n) {
                        if (body[i] == '\\') i += 2
                        else if (body[i] == q) {
                            i++
                            break
                        } else i++
                    }
                    continue
                }
                when (ch) {
                    '{' -> { brace++; i++; continue }
                    '}' -> { if (brace > 0) brace--; i++; continue }
                    '(' -> { paren++; i++; continue }
                    ')' -> { if (paren > 0) paren--; i++; continue }
                }
                if (brace == 0 && paren == 0 && isIdentStart(ch)) {
                    val prev = if (i > 0) body[i - 1] else ' '
                    val start = i
                    while (i < n && isIdentPart(body[i])) i++
                    val word = body.substring(start, i)
                    if (prev != '.' && !isIdentPart(prev) && word in setOf("let", "const", "var", "function", "class")) {
                        var j = i
                        while (j < n && body[j].isWhitespace()) j++
                        if (j < n && isIdentStart(body[j])) {
                            val nameStart = j
                            while (j < n && isIdentPart(body[j])) j++
                            decls.add(Decl(scriptIdx, start, start + word.length, word, body.substring(nameStart, j)))
                        }
                    }
                    continue
                }
                i++
            }
        }

        val dupNames = decls.groupingBy { it.name }.eachCount().filterValues { it >= 2 }.keys
        if (dupNames.isEmpty()) return html

        val editsByScript = decls
            .filter { it.name in dupNames && (it.kw == "let" || it.kw == "const") }
            .groupBy { it.scriptIdx }
        if (editsByScript.isEmpty()) return html

        val out = StringBuilder(html.length)
        var lastEnd = 0
        matches.forEachIndexed { idx, m ->
            out.append(html, lastEnd, m.range.first)
            val edits = editsByScript[idx]
            if (edits.isNullOrEmpty()) {
                out.append(m.value)
            } else {
                val sb = StringBuilder(m.groupValues[3])
                edits.sortedByDescending { it.kwStart }.forEach { d ->
                    sb.replace(d.kwStart, d.kwEnd, "var")
                }
                out.append(m.groupValues[1]).append(sb).append(m.groupValues[4])
            }
            lastEnd = m.range.last + 1
        }
        out.append(html, lastEnd, html.length)
        return out.toString()
    }

    private val BROWSER_BUILTIN_CALLS = setOf(
        "alert", "confirm", "prompt", "print", "close", "open", "focus", "blur",
        "eval", "parseInt", "parseFloat", "Number", "String", "Boolean", "setTimeout",
        "setInterval", "clearTimeout", "clearInterval", "scrollTo", "history", "location"
    )

    private fun extractDefinedJsFunctions(jsSource: String): Set<String> {
        val defined = linkedSetOf<String>()
        Regex("""\b(?:async\s+)?function\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*\(""").findAll(jsSource)
            .forEach { defined.add(it.groupValues[1]) }
        Regex("""\b(?:const|let|var)\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*=\s*(?:async\s*)?(?:\([^)]*\)|[A-Za-z_$][A-Za-z0-9_$]*)\s*=>""").findAll(jsSource)
            .forEach { defined.add(it.groupValues[1]) }
        Regex("""\b(?:const|let|var)\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*=\s*(?:async\s*)?function\b""").findAll(jsSource)
            .forEach { defined.add(it.groupValues[1]) }
        Regex("""\bwindow\.([A-Za-z_$][A-Za-z0-9_$]*)\s*=""").findAll(jsSource)
            .forEach { defined.add(it.groupValues[1]) }
        return defined
    }

    private fun findUnresolvedOnClickHandlers(html: String, combinedJs: String): List<String> {
        val calledFns = Regex("""onclick=["']\s*([A-Za-z_$][A-Za-z0-9_$]*)\s*\(""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .map { it.groupValues[1] }
            .filter { it !in BROWSER_BUILTIN_CALLS }
            .distinct()
            .toList()
        if (calledFns.isEmpty()) return emptyList()
        val defined = extractDefinedJsFunctions(combinedJs)
        return calledFns.filter { it !in defined }
    }

    /**
     * Bridges small-model mismatches like `onclick="appendToDisplay('7')"` when `<script>`
     * defined `function appendValue(v)` or `const clearScreen = () => ...` using both semantic
     * verb synonyms and general token-overlap / fuzzy similarity matching.
     */
    private fun repairMismatchedOnClickHandlers(html: String): String {
        val calledFns = Regex("""onclick=["']\s*([A-Za-z_$][A-Za-z0-9_$]*)\s*\(""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .map { it.groupValues[1] }
            .filter { it !in BROWSER_BUILTIN_CALLS }
            .toSet()
        if (calledFns.isEmpty()) return html

        val scriptCloseIdx = html.lastIndexOf("</script>", ignoreCase = true)
        if (scriptCloseIdx < 0) return html

        val definedFns = extractDefinedJsFunctions(html)
        val missingFns = calledFns.filter { it !in definedFns }
        if (missingFns.isEmpty() || definedFns.isEmpty()) return html

        val semanticGroups = listOf(
            listOf("append", "insert", "input", "press", "push"),
            listOf("clear", "reset", "clean"),
            listOf("calc", "compute", "evaluate", "solve", "equal"),
            listOf("del", "back", "erase", "remove"),
            listOf("toggle", "switch", "flip"),
            listOf("add", "create", "save", "submit"),
            listOf("filter", "search", "find")
        )

        val bridges = mutableListOf<String>()
        for (missing in missingFns) {
            val lowMissing = missing.lowercase(Locale.ROOT)
            val missingTokens = OxyLocalRagRetriever.tokenize(missing).toSet()

            // 1. Exact case-insensitive match (e.g. onclick="ClearAll()" vs function clearAll())
            val exactCaseMatch = definedFns.firstOrNull { it.equals(missing, ignoreCase = true) }

            // 2. Semantic verb group match or high token-overlap / prefix match
            val bestCandidate = exactCaseMatch ?: definedFns.maxByOrNull { def ->
                val lowDef = def.lowercase(Locale.ROOT)
                var score = 0
                if (semanticGroups.any { grp -> grp.any { lowMissing.contains(it) } && grp.any { lowDef.contains(it) } }) {
                    score += 40
                }
                val defTokens = OxyLocalRagRetriever.tokenize(def).toSet()
                score += missingTokens.intersect(defTokens).size * 25
                if (lowDef.startsWith(lowMissing.take(4)) || lowMissing.startsWith(lowDef.take(4))) {
                    score += 15
                }
                score
            }?.takeIf { candidate ->
                val lowDef = candidate.lowercase(Locale.ROOT)
                val defTokens = OxyLocalRagRetriever.tokenize(candidate).toSet()
                semanticGroups.any { grp -> grp.any { lowMissing.contains(it) } && grp.any { lowDef.contains(it) } } ||
                    missingTokens.intersect(defTokens).isNotEmpty() ||
                    (lowMissing.length >= 4 && lowDef.length >= 4 && (lowDef.startsWith(lowMissing.take(4)) || lowMissing.startsWith(lowDef.take(4))))
            }

            if (bestCandidate != null) {
                bridges.add("if (typeof window.$missing !== 'function' && typeof $bestCandidate === 'function') window.$missing = $bestCandidate;")
            }
        }
        if (bridges.isEmpty()) return html

        val injection = "\n${bridges.joinToString("\n")}\n"
        return html.substring(0, scriptCloseIdx) + injection + html.substring(scriptCloseIdx)
    }
}
