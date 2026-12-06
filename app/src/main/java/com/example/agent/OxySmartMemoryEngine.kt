package com.example.agent

import com.example.data.model.MemoryFact
import java.util.Locale

data class ExtractedMemoryCandidate(
    val fact: String,
    val category: String
)

/**
 * Privacy-first on-device Smart Memory Engine:
 * 1. Automatically extracts durable user preferences & profile facts from natural chat messages
 *    while strictly blocking secrets, passwords, API keys, OTPs, and sensitive credentials.
 * 2. Ranks enabled memories by relevance + identity/style priority for the current prompt so
 *    small offline KV caches always receive the exact facts that matter most.
 */
object OxySmartMemoryEngine {

    private val SENSITIVE_SECRET_PATTERNS = listOf(
        Regex("""\b(password|passcode|passwd|pin\s*code|atm\s*pin|cvv|otp|secret\s*key|api\s*key|access\s*token|private\s*key|seed\s*phrase|recovery\s*phrase|ssn|aadhaar|aadhar|pan\s*number|bank\s*account)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:sk-[a-zA-Z0-9]{16,}|AIza[0-9A-Za-z_\-]{20,}|ghp_[a-zA-Z0-9]{20,}|oxy_[a-fA-F0-9]{16,}|Bearer\s+[A-Za-z0-9._\-]{16,})\b"""),
        Regex("""\b(?:\d[ -]?){12,19}\b""") // Credit card / long account numbers
    )

    private val HIGH_PRIORITY_PREFIXES = listOf(
        "user's name is", "call user", "always reply", "prefers", "language:", "response style:"
    )

    /**
     * Checks whether text appears to contain sensitive credentials or financial IDs
     * that must NEVER be auto-stored in long-term memory.
     */
    fun containsSensitiveSecret(text: String): Boolean {
        return SENSITIVE_SECRET_PATTERNS.any { it.containsMatchIn(text) }
    }

    /**
     * Extracts zero or more clean, deduplicated user memory candidates from a single user message.
     * Deliberately conservative to avoid noisy or false-positive memories.
     */
    fun extractCandidateFacts(
        userPrompt: String,
        existingMemories: List<MemoryFact>
    ): List<ExtractedMemoryCandidate> {
        val trimmed = userPrompt.trim()
        if (trimmed.length < 8 || trimmed.length > 420) return emptyList()
        if (containsSensitiveSecret(trimmed)) return emptyList()
        // Skip code blocks or master prompts
        if (trimmed.contains("```") || OxyMasterPromptArchitect.isMasterSpecPrompt(trimmed)) return emptyList()

        val found = mutableListOf<ExtractedMemoryCandidate>()

        // 1. Explicit "remember that ..." / "don't forget that ..." / "save to memory: ..."
        val explicitRemember = Regex(
            """(?i)(?:^|[.!?]\s+)(?:please\s+)?(?:remember\s+that|remember:|don'?t\s+forget\s+that|save\s+(?:this\s+)?to\s+memory:?|note\s+that)\s+([^.!?\n]{5,140})"""
        ).find(trimmed)
        if (explicitRemember != null) {
            val rawFact = cleanExtractedClause(explicitRemember.groupValues[1])
            if (rawFact.length >= 5 && !isQuestionClause(rawFact)) {
                found.add(ExtractedMemoryCandidate(fact = rawFact, category = "Preference"))
            }
        }

        // 2. Name ("My name is Rohan", "Call me Alex")
        val nameMatch = Regex(
            """(?i)\b(?:my\s+name\s+is|call\s+me|you\s+can\s+call\s+me)\s+([A-Z]?[a-zA-Z]{2,24}(?:\s+[A-Z]?[a-zA-Z]{2,24})?)\b"""
        ).find(trimmed)
        if (nameMatch != null) {
            val name = nameMatch.groupValues[1].trim()
            val blockedNames = setOf("back", "later", "now", "when", "if", "here", "there", "stupid", "smart", "good", "bad", "sir", "bro")
            if (name.lowercase(Locale.ROOT) !in blockedNames) {
                found.add(ExtractedMemoryCandidate(fact = "User's name is $name", category = "Profile"))
            }
        }

        // 3. Location ("I live in Ahmedabad", "I'm from Mumbai", "I am based in Pune")
        val locationMatch = Regex(
            """(?i)\b(?:i\s+live\s+in|i'?m\s+from|i\s+am\s+from|i'?m\s+based\s+in|i\s+am\s+based\s+in)\s+([A-Za-z][A-Za-z\s,\-]{2,36})(?:[.!?\n]|$)"""
        ).find(trimmed)
        if (locationMatch != null) {
            val place = cleanExtractedClause(locationMatch.groupValues[1])
                .replace(Regex("""\b(?:right now|currently|today|and\b.*)$""", RegexOption.IGNORE_CASE), "")
                .trim()
            if (place.length in 2..36 && !isQuestionClause(place)) {
                found.add(ExtractedMemoryCandidate(fact = "User lives in $place", category = "Profile"))
            }
        }

        // 4. Role / Profession / Student ("I am a software engineer", "I work as a Kotlin developer")
        val roleMatch = Regex(
            """(?i)\b(?:i\s+work\s+as\s+(?:a|an)|i\s+am\s+(?:a|an)|i'?m\s+(?:a|an))\s+([A-Za-z][A-Za-z0-9\s/+\-]{3,42})(?:[.!?\n,]|$)"""
        ).find(trimmed)
        if (roleMatch != null) {
            val role = cleanExtractedClause(roleMatch.groupValues[1])
            val nonRoleStarts = listOf("bit ", "little ", "lot ", "fan of", "beginner", "new to", "looking ", "trying ", "having ", "getting ")
            val lowRole = role.lowercase(Locale.ROOT)
            val isRealRole = role.length in 4..44 &&
                nonRoleStarts.none { lowRole.startsWith(it) } &&
                !isQuestionClause(role) &&
                Regex("""\b(developer|engineer|student|designer|founder|teacher|doctor|lawyer|analyst|architect|freelancer|trader|creator|writer|manager|coder|programmer|photographer|marketer)\b""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(role)
            if (isRealRole) {
                found.add(ExtractedMemoryCandidate(fact = "User is a $role", category = "Profile"))
            }
        }

        // 5. Persistent language / output style preference ("Always reply in Hinglish", "I prefer concise answers")
        val styleMatch = Regex(
            """(?i)\b(?:always\s+(?:reply|respond|answer|talk|speak|explain)\s+(?:to\s+me\s+)?in|from\s+now\s+on\s+(?:reply|respond|use)|i\s+prefer)\s+([^.!?\n]{4,72})"""
        ).find(trimmed)
        if (styleMatch != null) {
            val pref = cleanExtractedClause(styleMatch.groupValues[1])
            if (pref.length in 4..75 && !isQuestionClause(pref)) {
                val formatted = if (styleMatch.value.lowercase(Locale.ROOT).contains("prefer")) {
                    "User prefers $pref"
                } else {
                    "Always reply in $pref"
                }
                found.add(ExtractedMemoryCandidate(fact = formatted, category = "Style"))
            }
        }

        // Deduplicate against both current batch and existing stored memories
        val existingNorm = existingMemories.map { it.fact.trim().lowercase(Locale.ROOT) }
        val existingTokenSets = existingMemories.map { OxyLocalRagRetriever.tokenize(it.fact).toSet() }
        val unique = mutableListOf<ExtractedMemoryCandidate>()

        for (cand in found) {
            val norm = cand.fact.trim().lowercase(Locale.ROOT)
            if (norm.length < 6) continue
            if (existingNorm.any { it == norm || it.contains(norm) || norm.contains(it) }) continue
            val candTokens = OxyLocalRagRetriever.tokenize(cand.fact).toSet()
            val nearDup = candTokens.isNotEmpty() && existingTokenSets.any { existingSet ->
                val intersection = candTokens.intersect(existingSet).size
                val union = candTokens.union(existingSet).size.coerceAtLeast(1)
                (intersection.toDouble() / union.toDouble()) >= 0.72
            }
            if (nearDup) continue
            val batchDup = unique.any { u ->
                val uNorm = u.fact.trim().lowercase(Locale.ROOT)
                val uTokens = OxyLocalRagRetriever.tokenize(u.fact).toSet()
                val inter = candTokens.intersect(uTokens).size
                val uni = candTokens.union(uTokens).size.coerceAtLeast(1)
                uNorm == norm || uNorm.contains(norm) || norm.contains(uNorm) ||
                    (candTokens.isNotEmpty() && (inter.toDouble() / uni.toDouble()) >= 0.65)
            }
            if (!batchDup) {
                unique.add(cand)
            }
        }

        return unique.take(2)
    }

    /**
     * Selects up to [maxCount] most relevant enabled memories for the current [userPrompt].
     * Always reserves space for durable identity/language/style rules (name, preferred language)
     * and ranks remaining memories by lexical & topical match against the current prompt.
     */
    fun selectRelevantMemories(
        userPrompt: String,
        activeMemories: List<MemoryFact>,
        maxCount: Int = 5
    ): List<MemoryFact> {
        val enabled = activeMemories.filter { it.enabled && it.fact.isNotBlank() }
        if (enabled.size <= maxCount) return enabled

        val queryTokens = OxyLocalRagRetriever.tokenize(userPrompt).toSet()
        val scored = enabled.map { mem ->
            val lowFact = mem.fact.lowercase(Locale.ROOT)
            val isCorePref = mem.category.equals("Style", ignoreCase = true) ||
                HIGH_PRIORITY_PREFIXES.any { lowFact.startsWith(it) || lowFact.contains(it) }
            val memTokens = OxyLocalRagRetriever.tokenize(mem.fact).toSet()
            val overlap = if (queryTokens.isNotEmpty() && memTokens.isNotEmpty()) {
                queryTokens.intersect(memTokens).size.toDouble() / memTokens.size.coerceAtLeast(1)
            } else {
                0.0
            }
            val exactWordHits = queryTokens.count { it.length >= 3 && lowFact.contains(it) }
            val priorityBonus = when {
                isCorePref -> 1.8
                mem.category.equals("Profile", ignoreCase = true) -> 0.55
                else -> 0.2
            }
            val totalScore = (overlap * 3.0) + (exactWordHits * 0.9) + priorityBonus
            mem to totalScore
        }

        return scored
            .sortedByDescending { it.second }
            .take(maxCount)
            .map { it.first }
    }

    private fun cleanExtractedClause(raw: String): String {
        return raw.trim()
            .replace(Regex("""\s{2,}"""), " ")
            .trimEnd('.', ',', ';', ':', '!', '?')
            .trim()
    }

    private fun isQuestionClause(clause: String): Boolean {
        val low = clause.lowercase(Locale.ROOT).trim()
        return low.endsWith("?") ||
            low.startsWith("what ") ||
            low.startsWith("why ") ||
            low.startsWith("how ") ||
            low.startsWith("can you ") ||
            low.startsWith("could you ")
    }
}
