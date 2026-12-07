package com.example.agent

import com.example.data.model.ChatMessage
import java.util.Locale

enum class DiffLineType {
    CONTEXT,
    ADD,
    DELETE
}

data class DiffLine(
    val type: DiffLineType,
    val oldLineNum: Int? = null,
    val newLineNum: Int? = null,
    val text: String
)

data class CodePatchBlock(
    val id: String,
    val title: String,
    val language: String,
    val searchSnippet: String,
    val replaceSnippet: String,
    val diffLines: List<DiffLine>,
    val rawPatchBlock: String
)

data class ExtractedCodeArtifact(
    val messageId: String,
    val language: String,
    val code: String
)

sealed interface PatchApplyResult {
    data class Success(
        val updatedMessageContent: String,
        val updatedCodeBlock: String,
        val previousMessageContent: String
    ) : PatchApplyResult

    data class NotMatched(val reason: String) : PatchApplyResult
}

object OxyDiffPatchEngine {

    private val PATCH_INTENT_KEYWORDS = listOf(
        "fix", "bug", "error", "crash", "patch", "issue", "broken", "doesn't work",
        "doesnt work", "not working", "update", "modify", "change", "replace",
        "tweak", "refactor", "debug", "wrong", "add to the code", "line "
    )

    private val NON_CODE_EXCLUSIONS = listOf(
        "fix grammar", "fix grammer", "fix my grammar", "fix spelling", "grammar",
        "proofread", "translate", "in hindi", "to hindi", "in english", "to english",
        "in gujarati", "summarize", "summary", "email", "letter", "essay", "story",
        "petrol", "bank", "atm", "hospital", "restaurant", "near me", "nearest"
    )

    private val SIMPLE_GREETINGS = setOf(
        "hi", "hii", "hiii", "hello", "hey", "heyy", "namaste", "yo",
        "sup", "wassup", "good morning", "good evening", "good afternoon", "good night",
        "ok", "okay", "okie", "oki", "k", "kk", "thanks", "thank you", "thank u", "thx", "ty", "tysm",
        "got it", "gotcha", "noted", "understood", "makes sense", "sounds good",
        "alright", "aight", "sure", "yup", "yep", "yeah", "yea", "np", "no problem",
        "bye", "hola", "haan", "han", "ji", "theek", "theek hai", "thik hai", "sahi",
        "accha", "achha", "acha", "shukriya", "dhanyavad",
        "nice", "cool", "awesome", "great", "fine", "good", "done", "perfect", "sweet", "all good"
    )

    private val MULTI_WORD_ACKS = setOf(
        "got it", "good morning", "good evening", "good afternoon", "good night",
        "thank you", "thank u", "makes sense", "sounds good", "no problem",
        "all good", "thik hai", "theek hai", "ok thanks", "okay thanks",
        "ok thank you", "okay thank you", "cool thanks", "great thanks",
        "ok got it", "okay got it", "got it thanks", "alright thanks", "ok cool",
        "okay cool", "ok nice", "yes thanks", "yeah thanks", "sure thanks",
        "oh ok", "oh okay", "ah ok", "ah okay", "k thanks"
    )

    private val NON_ACK_ACTION_TERMS = setOf(
        "code", "html", "css", "js", "javascript", "kotlin", "python", "java", "sql",
        "app", "website", "webpage", "ui", "component", "file", "script", "function",
        "build", "built", "create", "make", "write", "generate", "genrate", "edit",
        "fix", "debug", "patch", "repair", "update", "change", "continue", "resume",
        "confirm", "confirmed", "scratch", "proceed", "ahead", "start", "feature",
        "features", "banao", "karo", "explain", "what", "why", "who",
        "where", "when", "which", "search", "find", "calculate", "solve", "translate",
        "summarize", "compare", "list"
    )

    private val CASUAL_SMALL_TALK_PHRASES = listOf(
        "how s going", "hows going", "how is it going", "how s it going", "hows it going",
        "how are you", "how r u", "how are u", "how u doing", "how you doing",
        "what s up", "whats up", "what up", "wassup",
        "kaise ho", "kya haal", "kya hal", "kya chal raha", "sab badhiya", "aur batao"
    )

    fun isSimpleGreetingOrAck(prompt: String): Boolean {
        val cleaned = prompt.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isEmpty()) return false
        if (cleaned in SIMPLE_GREETINGS || cleaned in MULTI_WORD_ACKS) return true
        val words = cleaned.split(" ").filter { it.isNotBlank() }
        if (words.any { it in NON_ACK_ACTION_TERMS }) return false
        if (words.size <= 4 && words.all { it in SIMPLE_GREETINGS || it in setOf("bro", "dude", "yaar", "mate", "man", "boss", "oxy", "a", "lot", "very", "much", "so") }) {
            return true
        }
        if (words.size <= 7 && CASUAL_SMALL_TALK_PHRASES.any { cleaned.contains(it) }) return true
        return false
    }

    private val FLEXIBLE_FENCE_REGEX = Regex("```[ \\t]*([A-Za-z0-9_+\\-#.]*)([ \\t]+[^\\r\\n]*)?[ \\t]*\\r?\\n([\\s\\S]*?)```")

    fun findLatestCodeArtifact(history: List<ChatMessage>): ExtractedCodeArtifact? {
        // Only look at the most recent 2 assistant messages so stale code from much earlier
        // in the conversation doesn't hijack unrelated new tasks.
        val recentAssistantMessages = history.asReversed().filter { it.role == "assistant" }.take(2)
        for (msg in recentAssistantMessages) {
            val activeContent = msg.activeBranch()?.content ?: msg.content
            val matches = FLEXIBLE_FENCE_REGEX.findAll(activeContent).toList()
            for (match in matches.asReversed()) {
                val lang = match.groupValues[1].trim().ifBlank { "text" }.lowercase(Locale.US)
                val code = match.groupValues[3].trimEnd()
                if (lang in setOf("diff", "patch", "oxy-patch", "search-replace")) continue
                if (code.lines().size >= 3 || code.length >= 40) {
                    return ExtractedCodeArtifact(
                        messageId = msg.id,
                        language = lang,
                        code = code
                    )
                }
            }
        }
        return null
    }

    fun shouldUseDiffPatchPrompt(
        userPrompt: String,
        latestArtifact: ExtractedCodeArtifact?
    ): Boolean {
        if (latestArtifact == null) return false
        val lower = userPrompt.lowercase(Locale.US).trim()
        if (isSimpleGreetingOrAck(lower)) return false
        if (lower.contains("from scratch") || lower.contains("rewrite everything") || lower.contains("new app")) {
            return false
        }
        if (OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, NON_CODE_EXCLUSIONS)) {
            return false
        }
        if (OxyPromptUnderstanding.isTrueLocalPlaceQuery(lower)) {
            return false
        }
        if (OxyPromptUnderstanding.tryEvaluateOfflineCalculation(userPrompt) != null) {
            return false
        }
        // Do not hijack a fresh request targeting a different programming language than the last code artifact
        val artLang = latestArtifact.language.lowercase(Locale.US)
        val explicitNewLangs = listOf("python", "kotlin", "java", "c++", "rust", "golang", "swift", "sql", "bash")
        val asksDifferentLanguage = explicitNewLangs.any { lang ->
            OxyPromptUnderstanding.containsWord(lower, lang) && !artLang.contains(lang) &&
                OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, listOf("write", "create", "build", "make", "give me", "code"))
        }
        if (asksDifferentLanguage) return false
        return OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, PATCH_INTENT_KEYWORDS)
    }

    fun buildPatchPromptContext(artifact: ExtractedCodeArtifact): String {
        val numberedLines = artifact.code.lines()
            .take(180)
            .mapIndexed { idx, line -> "${idx + 1}: $line" }
            .joinToString("\n")
        return """
            TARGET CODE (${artifact.language}) FROM PREVIOUS MESSAGE:
            ```${artifact.language}
            $numberedLines
            ```
            PATCHING RULE: Do NOT rewrite the whole file. Reply with a brief explanation of the fix followed by one or more targeted patch blocks using EXACTLY this fenced format:
            ```oxy-patch
            LANGUAGE: ${artifact.language}
            <<<<<<< SEARCH
            <exact lines from target code above to replace>
            =======
            <new replacement lines>
            >>>>>>> REPLACE
            ```
        """.trimIndent()
    }

    fun parsePatchBlocks(markdown: String): List<CodePatchBlock> {
        val patches = mutableListOf<CodePatchBlock>()

        // 1. Parse ```oxy-patch or ```diff blocks containing <<<<<<< SEARCH ... ======= ... >>>>>>> REPLACE
        val searchReplaceRegex = Regex(
            "(?:LANGUAGE:\\s*([A-Za-z0-9_+\\-#.]*)\\s*\\n)?<{5,7}\\s*SEARCH\\s*\\n([\\s\\S]*?)\\n={5,7}\\s*\\n([\\s\\S]*?)\\n>{5,7}\\s*REPLACE",
            RegexOption.IGNORE_CASE
        )
        val fencedRegex = Regex("```[ \\t]*([A-Za-z0-9_+\\-#.]*)(?:[ \\t]+[^\\r\\n]*)?[ \\t]*\\r?\\n([\\s\\S]*?)(?:```|$)")
        var blockIndex = 0
        for (fence in fencedRegex.findAll(markdown)) {
            val lang = fence.groupValues[1].trim().lowercase(Locale.US)
            val body = fence.groupValues[2].trimEnd()
            val matches = searchReplaceRegex.findAll(body).toList()
            if (matches.isNotEmpty()) {
                for (m in matches) {
                    val patchLang = m.groupValues[1].trim().ifBlank {
                        if (lang in setOf("oxy-patch", "patch", "diff", "search-replace", "")) "code" else lang
                    }
                    val searchPart = m.groupValues[2].trimEnd('\r')
                    val replacePart = m.groupValues[3].trimEnd('\r')
                    patches.add(
                        CodePatchBlock(
                            id = "patch_${blockIndex++}",
                            title = "Surgical Patch • $patchLang",
                            language = patchLang,
                            searchSnippet = searchPart,
                            replaceSnippet = replacePart,
                            diffLines = computeUnifiedDiff(searchPart, replacePart),
                            rawPatchBlock = fence.value
                        )
                    )
                }
                continue
            }

            // 2. Fallback: support standard unified ```diff blocks with --- / +++ / - / + lines
            if (lang == "diff" || lang == "patch") {
                val parsed = parseUnifiedDiffHunk(body, blockIndex)
                if (parsed != null) {
                    blockIndex++
                    patches.add(parsed)
                }
            }
        }

        // 3. Also catch raw <<<<<<< SEARCH blocks emitted outside a code fence
        if (patches.isEmpty()) {
            for (m in searchReplaceRegex.findAll(markdown)) {
                val patchLang = m.groupValues[1].trim().ifBlank { "code" }
                val searchPart = m.groupValues[2].trimEnd('\r')
                val replacePart = m.groupValues[3].trimEnd('\r')
                patches.add(
                    CodePatchBlock(
                        id = "patch_${blockIndex++}",
                        title = "Surgical Patch • $patchLang",
                        language = patchLang,
                        searchSnippet = searchPart,
                        replaceSnippet = replacePart,
                        diffLines = computeUnifiedDiff(searchPart, replacePart),
                        rawPatchBlock = m.value
                    )
                )
            }
        }

        return patches
    }

    private fun parseUnifiedDiffHunk(body: String, idx: Int): CodePatchBlock? {
        val searchLines = mutableListOf<String>()
        val replaceLines = mutableListOf<String>()
        var hasDeletes = false
        var hasAdds = false

        for (line in body.lines()) {
            when {
                line.startsWith("---") || line.startsWith("+++") || line.startsWith("@@") -> Unit
                line.startsWith("-") -> {
                    hasDeletes = true
                    searchLines.add(line.drop(1))
                }
                line.startsWith("+") -> {
                    hasAdds = true
                    replaceLines.add(line.drop(1))
                }
                line.startsWith(" ") -> {
                    val ctx = line.drop(1)
                    searchLines.add(ctx)
                    replaceLines.add(ctx)
                }
            }
        }
        if (!hasDeletes && !hasAdds) return null
        val searchText = searchLines.joinToString("\n")
        val replaceText = replaceLines.joinToString("\n")
        if (searchText.isBlank()) return null

        return CodePatchBlock(
            id = "patch_$idx",
            title = "Unified Diff Patch",
            language = "diff",
            searchSnippet = searchText,
            replaceSnippet = replaceText,
            diffLines = computeUnifiedDiff(searchText, replaceText),
            rawPatchBlock = body
        )
    }

    fun computeUnifiedDiff(before: String, after: String): List<DiffLine> {
        val a = before.lines()
        val b = after.lines()
        val m = a.size
        val n = b.size
        val dp = Array(m + 1) { IntArray(n + 1) }

        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val out = mutableListOf<DiffLine>()
        var i = 0
        var j = 0
        var oldNum = 1
        var newNum = 1
        while (i < m && j < n) {
            when {
                a[i] == b[j] -> {
                    out.add(DiffLine(DiffLineType.CONTEXT, oldNum++, newNum++, a[i]))
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    out.add(DiffLine(DiffLineType.DELETE, oldNum++, null, a[i]))
                    i++
                }
                else -> {
                    out.add(DiffLine(DiffLineType.ADD, null, newNum++, b[j]))
                    j++
                }
            }
        }
        while (i < m) {
            out.add(DiffLine(DiffLineType.DELETE, oldNum++, null, a[i++]))
        }
        while (j < n) {
            out.add(DiffLine(DiffLineType.ADD, null, newNum++, b[j++]))
        }
        return out
    }

    fun applyPatchToCode(originalCode: String, patch: CodePatchBlock): String? {
        val rawSearch = patch.searchSnippet
        val rawReplace = patch.replaceSnippet
        if (rawSearch.isEmpty()) return null

        // Small models occasionally copy the "12: " line numbers from buildPatchPromptContext into SEARCH/REPLACE.
        val lineNumPrefixRegex = Regex("""^\s*\d{1,4}:\s?""")
        val origHasLineNums = originalCode.lines().take(5).all { it.isBlank() || lineNumPrefixRegex.containsMatchIn(it) }
        val search = if (!origHasLineNums && rawSearch.lines().filter { it.isNotBlank() }.all { lineNumPrefixRegex.containsMatchIn(it) }) {
            rawSearch.lines().joinToString("\n") { it.replaceFirst(lineNumPrefixRegex, "") }
        } else {
            rawSearch
        }
        val replace = if (!origHasLineNums && rawReplace.lines().filter { it.isNotBlank() }.let { it.isNotEmpty() && it.all { l -> lineNumPrefixRegex.containsMatchIn(l) } }) {
            rawReplace.lines().joinToString("\n") { it.replaceFirst(lineNumPrefixRegex, "") }
        } else {
            rawReplace
        }

        // 1. Exact substring match
        if (originalCode.contains(search)) {
            return originalCode.replaceFirst(search, replace)
        }

        // 2. Normalized line-ending match
        val normCode = originalCode.replace("\r\n", "\n")
        val normSearch = search.replace("\r\n", "\n").trim('\n')
        if (normSearch.isNotEmpty() && normCode.contains(normSearch)) {
            return normCode.replaceFirst(normSearch, replace.replace("\r\n", "\n"))
        }

        // 3. Whitespace-trimmed & collapsed-spacing line-sequence match (handles minor indentation/spacing drift)
        val codeLines = normCode.lines()
        val searchLines = normSearch.lines().map { it.trim() }.filterNot { it.isEmpty() }
        if (searchLines.isEmpty()) return null

        val nonBlankIndices = codeLines.mapIndexedNotNull { idx, line ->
            if (line.trim().isNotEmpty()) idx else null
        }

        fun normalizeForFuzzy(line: String): String = line.trim().replace(Regex("""\s+"""), " ")

        for (fuzzyPass in 0..1) {
            for (pos in 0..(nonBlankIndices.size - searchLines.size)) {
                var allMatch = true
                for (k in searchLines.indices) {
                    val lineIdx = nonBlankIndices[pos + k]
                    val matchesLine = if (fuzzyPass == 0) {
                        codeLines[lineIdx].trim() == searchLines[k]
                    } else {
                        normalizeForFuzzy(codeLines[lineIdx]) == normalizeForFuzzy(searchLines[k])
                    }
                    if (!matchesLine) {
                        allMatch = false
                        break
                    }
                }
                if (allMatch) {
                    val startLineIdx = nonBlankIndices[pos]
                    val endLineIdx = nonBlankIndices[pos + searchLines.size - 1]
                    val leadingIndent = codeLines[startLineIdx].takeWhile { it == ' ' || it == '\t' }
                    val replacementLines = replace.replace("\r\n", "\n").lines().mapIndexed { rIdx, line ->
                        if (rIdx == 0 && leadingIndent.isNotEmpty() && !line.startsWith(leadingIndent) && line.isNotBlank()) {
                            leadingIndent + line.trimStart()
                        } else {
                            line
                        }
                    }
                    val resultLines = buildList {
                        addAll(codeLines.subList(0, startLineIdx))
                        addAll(replacementLines)
                        if (endLineIdx + 1 < codeLines.size) {
                            addAll(codeLines.subList(endLineIdx + 1, codeLines.size))
                        }
                    }
                    return resultLines.joinToString("\n")
                }
            }
        }
        return null
    }

    fun applyPatchToMessage(
        targetMessageContent: String,
        patch: CodePatchBlock
    ): PatchApplyResult {
        val matches = FLEXIBLE_FENCE_REGEX.findAll(targetMessageContent).toList()

        // Prefer matching code fences whose language matches or last code fence in message
        val orderedMatches = matches.sortedByDescending { match ->
            val lang = match.groupValues[1].trim().lowercase(Locale.US)
            if (lang == patch.language.lowercase(Locale.US)) 1 else 0
        }

        for (match in orderedMatches) {
            val lang = match.groupValues[1].trim()
            val headerAttrs = match.groupValues[2]
            if (lang.lowercase(Locale.US) in setOf("diff", "patch", "oxy-patch")) continue
            val blockCode = match.groupValues[3].trimEnd()
            val patched = applyPatchToCode(blockCode, patch)
            if (patched != null) {
                val rebuiltFence = "```$lang$headerAttrs\n$patched\n```"
                val updatedContent = targetMessageContent.replaceRange(match.range, rebuiltFence)
                return PatchApplyResult.Success(
                    updatedMessageContent = updatedContent,
                    updatedCodeBlock = patched,
                    previousMessageContent = targetMessageContent
                )
            }
        }

        // Fallback if message was raw code without fences
        val direct = applyPatchToCode(targetMessageContent, patch)
        if (direct != null) {
            return PatchApplyResult.Success(
                updatedMessageContent = direct,
                updatedCodeBlock = direct,
                previousMessageContent = targetMessageContent
            )
        }

        return PatchApplyResult.NotMatched(
            "Target lines in the original code changed or didn't match this patch."
        )
    }

    fun replaceCodeBlockInMessage(
        messageContent: String,
        oldCode: String,
        newCode: String
    ): String {
        val cleanOld = oldCode.replace("\r\n", "\n").trimEnd()
        val cleanNew = newCode.replace("\r\n", "\n").trimEnd()
        for (match in FLEXIBLE_FENCE_REGEX.findAll(messageContent)) {
            val lang = match.groupValues[1].trim()
            val headerAttrs = match.groupValues[2]
            val body = match.groupValues[3].replace("\r\n", "\n").trimEnd()
            if (body == cleanOld) {
                return messageContent.replaceRange(match.range, "```$lang$headerAttrs\n$cleanNew\n```")
            }
        }
        return if (messageContent.contains(cleanOld)) {
            messageContent.replaceFirst(cleanOld, cleanNew)
        } else {
            messageContent
        }
    }
}
