package com.example.agent

import java.util.Locale
import kotlin.math.ln

/**
 * Pure-Kotlin On-Device BM25 / Semantic Chunk Retriever designed for small-context (2K–4K KV)
 * mobile LLMs. Instead of blindly slicing large attached documents, GitHub READMEs, or multi-page
 * Deep Research outputs from byte 0, this retriever splits text into structured overlapping chunks,
 * scores each chunk against the user's query (BM25 + exact-phrase + heading boost + code-symbol
 * camelCase/snake_case splitting), and packs the highest-signal excerpts in reading order.
 */
object OxyLocalRagRetriever {

    private val STOP_WORDS = setOf(
        "a", "an", "the", "is", "are", "was", "were", "be", "been", "being",
        "in", "on", "at", "to", "for", "of", "with", "by", "from", "as", "into",
        "about", "like", "through", "after", "over", "between", "out", "against",
        "and", "or", "but", "if", "then", "else", "when", "where", "why", "how",
        "what", "which", "who", "whom", "this", "that", "these", "those", "it",
        "its", "they", "them", "their", "we", "our", "you", "your", "i", "me", "my",
        "do", "does", "did", "can", "could", "should", "would", "will", "just",
        "please", "tell", "give", "show", "explain", "find", "get", "make", "using",
        "hai", "hain", "ka", "ki", "ke", "ko", "se", "me", "mein", "aur", "ya", "kya", "batao"
    )

    data class TextChunk(
        val index: Int,
        val header: String,
        val text: String,
        val tokens: List<String>
    )

    /**
     * Selects the highest-relevance passages from [toolContext] to fit cleanly within [maxChars].
     * Always preserves short metadata/directive prefixes (like Verified calculation / Date / Patch context)
     * and applies BM25 retrieval when the payload exceeds [maxChars].
     */
    fun selectRelevantContext(
        query: String,
        toolContext: String,
        maxChars: Int,
        contextWindowLabel: String = "offline"
    ): String {
        val clean = toolContext.trim()
        if (clean.isEmpty() || clean.length <= maxChars) return clean

        // Never scramble surgical diff-patch target code (line numbers & full code matter sequentially)
        if (clean.contains("TARGET CODE (") && clean.contains("PATCHING RULE:")) {
            return clean.take(maxChars)
        }

        val queryTokens = tokenize(query).filter { it !in STOP_WORDS && it.length >= 2 }
        if (queryTokens.isEmpty()) {
            return clean.take(maxChars) + "\n…[context trimmed to fit $contextWindowLabel window]"
        }

        val chunks = splitIntoStructuredChunks(clean, targetChunkChars = 420)
        if (chunks.size <= 2) {
            return clean.take(maxChars) + "\n…[context trimmed to fit $contextWindowLabel window]"
        }

        val scored = scoreChunksBm25(
            chunks = chunks,
            queryTokens = queryTokens,
            rawQueryLower = query.lowercase(Locale.ROOT)
        )

        // Always keep chunk 0 if it's a compact header/metadata block (e.g. REPO / DOCUMENT name / date)
        val selectedIndices = linkedSetOf<Int>()
        var usedChars = 0
        val budget = (maxChars - 64).coerceAtLeast(240)

        val firstChunk = chunks.first()
        val firstLooksLikeHeader = firstChunk.text.startsWith("ATTACHED DOCUMENT", ignoreCase = true) ||
            firstChunk.text.startsWith("REPO:", ignoreCase = true) ||
            firstChunk.text.startsWith("TITLE:", ignoreCase = true) ||
            firstChunk.text.startsWith("Current device date", ignoreCase = true) ||
            firstChunk.text.startsWith("Verified ", ignoreCase = true) ||
            firstChunk.text.startsWith("[PROJECT_WORKSPACE", ignoreCase = true)
        if (firstLooksLikeHeader && firstChunk.text.length <= (budget * 0.45f).toInt()) {
            selectedIndices.add(0)
            usedChars += firstChunk.text.length + 6
        }

        for ((chunk, _) in scored) {
            if (chunk.index in selectedIndices) continue
            val chunkLen = chunk.text.length + 6
            if (usedChars + chunkLen <= budget) {
                selectedIndices.add(chunk.index)
                usedChars += chunkLen
            } else if (selectedIndices.isEmpty()) {
                selectedIndices.add(chunk.index)
                break
            }
        }

        if (selectedIndices.isEmpty()) {
            return clean.take(maxChars)
        }

        val ordered = selectedIndices.sorted().map { chunks[it] }
        val assembled = buildString {
            ordered.forEachIndexed { i, chunk ->
                if (i > 0) append("\n\n")
                append(chunk.text)
            }
            if (ordered.size < chunks.size) {
                append("\n…[selected ${ordered.size}/${chunks.size} highest-relevance passages for $contextWindowLabel window]")
            }
        }
        return if (assembled.length <= maxChars + 80) assembled else assembled.take(maxChars)
    }

    internal fun splitIntoStructuredChunks(text: String, targetChunkChars: Int = 420): List<TextChunk> {
        val normalized = text.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return emptyList()

        // First split along major structural boundaries (blank lines, source dividers, headings)
        val rawBlocks = normalized
            .split(Regex("""\n{2,}|(?=\n(?:---|===|#{1,3}\s|SOURCE\s*#?\d+|FILE:|REPO:|TITLE:|PRIMARY ENCYCLOPEDIA))"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val chunks = mutableListOf<TextChunk>()
        val buffer = StringBuilder()
        var currentHeader = ""

        fun flushBuffer() {
            val content = buffer.toString().trim()
            if (content.isNotEmpty()) {
                chunks.add(
                    TextChunk(
                        index = chunks.size,
                        header = currentHeader,
                        text = content,
                        tokens = tokenize(content)
                    )
                )
            }
            buffer.setLength(0)
        }

        for (block in rawBlocks) {
            val firstLine = block.lineSequence().firstOrNull()?.trim().orEmpty()
            val isHeadingBlock = firstLine.startsWith("#") ||
                firstLine.startsWith("SOURCE", ignoreCase = true) ||
                firstLine.startsWith("FILE:", ignoreCase = true) ||
                firstLine.startsWith("TITLE:", ignoreCase = true) ||
                firstLine.startsWith("REPO:", ignoreCase = true) ||
                (firstLine.length in 3..70 && firstLine.endsWith(":"))
            if (isHeadingBlock) {
                if (buffer.length >= targetChunkChars / 2) flushBuffer()
                currentHeader = firstLine.take(80)
            }

            if (block.length > targetChunkChars * 1.6f) {
                flushBuffer()
                // Split oversized single paragraph / code block along line boundaries with small overlap
                val lines = block.lines()
                val sub = StringBuilder()
                for (line in lines) {
                    if (sub.isNotEmpty() && sub.length + line.length + 1 > targetChunkChars) {
                        val content = sub.toString().trim()
                        if (content.isNotEmpty()) {
                            chunks.add(
                                TextChunk(
                                    index = chunks.size,
                                    header = currentHeader,
                                    text = content,
                                    tokens = tokenize(content)
                                )
                            )
                        }
                        sub.setLength(0)
                    }
                    if (line.length > targetChunkChars) {
                        var start = 0
                        while (start < line.length) {
                            val end = (start + targetChunkChars).coerceAtMost(line.length)
                            val slice = line.substring(start, end).trim()
                            if (slice.isNotEmpty()) {
                                chunks.add(
                                    TextChunk(
                                        index = chunks.size,
                                        header = currentHeader,
                                        text = slice,
                                        tokens = tokenize(slice)
                                    )
                                )
                            }
                            start = end
                        }
                    } else {
                        if (sub.isNotEmpty()) sub.append('\n')
                        sub.append(line)
                    }
                }
                if (sub.isNotEmpty()) {
                    chunks.add(
                        TextChunk(
                            index = chunks.size,
                            header = currentHeader,
                            text = sub.toString().trim(),
                            tokens = tokenize(sub.toString())
                        )
                    )
                }
            } else {
                if (buffer.isNotEmpty() && buffer.length + block.length + 2 > targetChunkChars) {
                    flushBuffer()
                }
                if (buffer.isNotEmpty()) buffer.append("\n\n")
                buffer.append(block)
            }
        }
        flushBuffer()
        return chunks
    }

    private fun scoreChunksBm25(
        chunks: List<TextChunk>,
        queryTokens: List<String>,
        rawQueryLower: String
    ): List<Pair<TextChunk, Double>> {
        val totalDocs = chunks.size.toDouble().coerceAtLeast(1.0)
        val avgLen = chunks.map { it.tokens.size }.average().coerceAtLeast(1.0)
        val uniqueQueryTerms = queryTokens.distinct()

        // Document frequency per query term
        val docFreq = HashMap<String, Int>(uniqueQueryTerms.size)
        for (term in uniqueQueryTerms) {
            var count = 0
            for (c in chunks) {
                if (c.tokens.any { it == term || (term.length >= 4 && it.startsWith(term)) }) {
                    count++
                }
            }
            docFreq[term] = count
        }

        val k1 = 1.5
        val b = 0.75
        // Extract meaningful 2-word phrases from the query for exact-phrase bonus
        val queryPhrases = uniqueQueryTerms.zipWithNext { a, bTerm -> "$a $bTerm" }.take(6)

        return chunks.map { chunk ->
            val docLen = chunk.tokens.size.toDouble().coerceAtLeast(1.0)
            val termCounts = HashMap<String, Int>()
            for (tok in chunk.tokens) {
                termCounts[tok] = (termCounts[tok] ?: 0) + 1
            }

            var score = 0.0
            var matchedTerms = 0
            for (term in uniqueQueryTerms) {
                val exactTf = termCounts[term] ?: 0
                val prefixTf = if (exactTf == 0 && term.length >= 4) {
                    chunk.tokens.count { it.startsWith(term) }
                } else 0
                val tf = exactTf + (prefixTf * 0.65)
                if (tf > 0.0) {
                    matchedTerms++
                    val df = docFreq[term] ?: 0
                    val idf = ln(((totalDocs - df + 0.5) / (df + 0.5)) + 1.0)
                    val denom = tf + k1 * (1.0 - b + b * (docLen / avgLen))
                    score += idf * ((tf * (k1 + 1.0)) / denom)
                }
            }

            // Coverage bonus when a chunk matches multiple distinct query terms
            if (uniqueQueryTerms.size >= 2 && matchedTerms >= 2) {
                score *= 1.0 + (0.18 * matchedTerms / uniqueQueryTerms.size)
            }

            // Exact phrase / heading match bonus
            val lowerChunk = chunk.text.lowercase(Locale.ROOT)
            val lowerHeader = chunk.header.lowercase(Locale.ROOT)
            if (rawQueryLower.length in 4..48 && lowerChunk.contains(rawQueryLower)) {
                score += 2.5
            }
            for (phrase in queryPhrases) {
                if (lowerChunk.contains(phrase)) score += 1.1
            }
            for (term in uniqueQueryTerms) {
                if (lowerHeader.contains(term)) score += 0.65
            }

            // Tiny lead-position tie-breaker for equal zero-score chunks
            score += (1.0 / (chunk.index + 10.0)) * 0.05
            chunk to score
        }.sortedByDescending { it.second }
    }

    /**
     * Splits text into lowercase normalized tokens including camelCase and snake_case sub-tokens
     * so code queries ("auth middleware" vs `authMiddleware` / `auth_middleware`) match seamlessly.
     */
    internal fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val splitCamel = text
            .replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .replace('_', ' ')
            .lowercase(Locale.ROOT)
        return Regex("[a-z0-9]+")
            .findAll(splitCamel)
            .map { normalizeStem(it.value) }
            .filter { it.length >= 2 }
            .toList()
    }

    private fun normalizeStem(token: String): String {
        return when {
            token.length > 5 && token.endsWith("ies") -> token.dropLast(3) + "y"
            token.length > 5 && token.endsWith("ing") -> token.dropLast(3)
            token.length > 4 && token.endsWith("ed") -> token.dropLast(2)
            token.length > 4 && token.endsWith("es") -> token.dropLast(2)
            token.length > 4 && token.endsWith("s") && !token.endsWith("ss") -> token.dropLast(1)
            else -> token
        }
    }
}
