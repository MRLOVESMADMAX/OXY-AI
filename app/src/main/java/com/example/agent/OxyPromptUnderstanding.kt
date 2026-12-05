package com.example.agent

import com.example.data.model.ChatMessage
import com.example.data.model.OxyToolMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

enum class OxyTaskIntent {
    GREETING_OR_ACK,
    LOCAL_SEARCH,
    MATH_LOGIC,
    TRANSLATION,
    SUMMARIZATION,
    WRITING_EDITING,
    PATCH_FIX,
    DEBUGGING,
    CODING,
    RESEARCH,
    STRATEGY_COMPARISON,
    SIMPLE_QA,
    GENERAL
}

data class PromptAnalysis(
    val intent: OxyTaskIntent,
    val normalizedPrompt: String,
    val effectiveSearchQuery: String,
    val verifiedCalculationNote: String? = null,
    val followUpContextHint: String? = null,
    val suppressesCodePersona: Boolean = false,
    val recommendedMaxTemperature: Float = 0.7f
)

/**
 * High-precision prompt understanding layer optimized for small 1B–3B offline models.
 * Handles word-boundary intent classification, Hinglish/typo tolerance, multi-turn follow-up
 * resolution, non-code persona protection, and exact offline math/unit pre-solving.
 */
object OxyPromptUnderstanding {

    private val NON_PLACE_COMPOUNDS = listOf(
        "power bank", "question bank", "memory bank", "blood bank", "data bank",
        "word bank", "test bank", "bank account", "banking app", "bank code",
        "git branch", "branching", "if branch", "code branch", "main branch", "master branch",
        "edit distance", "euclidean distance", "manhattan distance", "hamming distance",
        "cosine distance", "focal distance", "distance formula", "social distance",
        "linear regression", "linear algebra", "linear search", "linear equation",
        "nearest integer", "nearest hundred", "nearest thousand", "nearest ten", "nearest whole",
        "nearest decimal", "nearest tenth", "nearest hundredth", "nearest neighbor", "nearest neighbour",
        "k-nearest", "knn", "closest pair", "closest number", "closest match", "closest value",
        "closest color", "closest colour", "closest word", "closest point in array"
    )

    private val PLACE_NOUNS = listOf(
        "bank", "atm", "cdm", "petrol", "petrol pump", "fuel", "fuel pump", "gas station",
        "cng", "cng pump", "diesel", "hp pump", "hp petrol", "indian oil", "bharat petroleum",
        "bpcl", "ioc", "ev charger", "ev station", "charging station",
        "restaurant", "hotel", "cafe", "coffee shop", "dhaba", "bakery", "pizza", "burger",
        "sweet shop", "ice cream", "mcdonalds", "kfc", "dominos", "starbucks", "subway",
        "hospital", "clinic", "dentist", "pharmacy", "medical store", "chemist", "vet",
        "supermarket", "grocery", "mall", "gym", "salon", "barber", "laundry",
        "railway station", "bus stop", "bus stand", "metro", "metro station", "airport",
        "mechanic", "garage", "car wash", "service center", "police station", "post office",
        "temple", "mosque", "church", "gurudwara", "park", "cinema", "theater", "theatre",
        "library", "bookstore", "book store", "stadium", "museum", "zoo"
    )

    private val PLACE_PROXIMITY_CUES = listOf(
        "near", "nearby", "around", "closest", "nearest", "km away", "distance to",
        "directions to", "route to", "where is", "locate", "find a", "find the",
        "near me", "around me", "closest to me", "nearest to me", "near here", "around here",
        "isanpur", "ahmedabad", "vatva", "narol", "maninagar"
    )

    private val ELLIPTICAL_FOLLOWUP_PATTERNS = listOf(
        "find ?", "find?", "?", "why?", "why", "how?", "how", "more", "more details",
        "explain more", "tell me more", "go on", "elaborate", "expand", "shorter",
        "make it shorter", "summarize it", "simplify", "simplify it", "in simple words",
        "in hindi", "in english", "in hinglish", "in gujarati", "translate it",
        "give example", "give an example", "example", "examples", "another one",
        "try again", "better", "fix it", "do it", "which one", "closest one", "nearest one"
    )

    private val CODE_TARGET_WORDS = listOf(
        "code", "kotlin", "python", "java", "javascript", "typescript", "html", "css",
        "sql", "c++", "rustlang", "rust code", "golang", "swiftui", "swift code",
        "dart code", "flutter", "jetpack compose", "android app", "android studio",
        "reactjs", "react.js", "react component", "react hook", "node.js", "nodejs",
        "api", "json", "xml", "regex", "python script", "bash script", "shell script",
        "function", "data class", "kotlin class", "python class", "java class",
        "for loop", "while loop", "array", "algorithm", "compile", "compiler", "git",
        "website", "webpage", "web app", "calculator app", "todo app"
    )

    private val NON_CODE_WORDS = listOf(
        "barcode", "zip code", "postal code", "pin code", "area code", "cheat code",
        "dress code", "morse code", "qr code", "promo code", "coupon code"
    )

    fun containsWord(text: String, word: String): Boolean {
        if (text.isBlank() || word.isBlank()) return false
        val pattern = Regex("(?i)(?:^|[^a-z0-9_])${Regex.escape(word)}(?:$|[^a-z0-9_])")
        return pattern.containsMatchIn(text)
    }

    fun containsAnyWordOrPhrase(text: String, terms: List<String>): Boolean {
        return terms.any { containsWord(text, it) }
    }

    fun isTrueLocalPlaceQuery(prompt: String): Boolean {
        val lower = prompt.lowercase(Locale.ROOT).trim()
        if (lower.isBlank()) return false

        // Strip known non-place compound phrases before testing place nouns / proximity
        var scrubbed = lower
        for (compound in NON_PLACE_COMPOUNDS) {
            if (scrubbed.contains(compound)) {
                scrubbed = scrubbed.replace(compound, " ")
            }
        }

        // Guard against coding/app-building/math requests mentioning places or "nearest"
        val asksToBuildSoftware = containsAnyWordOrPhrase(
            scrubbed,
            listOf("build a", "create a", "make a", "write a", "develop a", "code a", "html", "website", "app for", "ui for")
        ) && containsAnyWordOrPhrase(scrubbed, listOf("website", "app", "html", "page", "ui", "code", "system", "clone", "dashboard"))
        if (asksToBuildSoftware) return false

        val isMathRounding = Regex("""\b(round|rounding)\b.*\b(nearest|closest)\b""").containsMatchIn(lower)
        if (isMathRounding) return false

        val hasPlaceNoun = containsAnyWordOrPhrase(scrubbed, PLACE_NOUNS)
        val hasProximityCue = containsAnyWordOrPhrase(scrubbed, PLACE_PROXIMITY_CUES) ||
            Regex("""\b(nearest|closest)\s+[a-z]+\s+to\s+me\b""").containsMatchIn(scrubbed)

        if (hasPlaceNoun && hasProximityCue) return true
        if (containsAnyWordOrPhrase(scrubbed, listOf("petrol pump", "gas station", "fuel pump", "cng pump", "nearest bank", "bank near", "atm near"))) {
            return true
        }
        val startsWithFind = Regex("""^(find|locate|search|where is|show me|any)\b""").containsMatchIn(scrubbed)
        if (hasPlaceNoun && startsWithFind) return true

        // General "nearest ANYTHING" / "closest ANYTHING" / "<anything> near me" detector
        val asksNearestAnything = Regex(
            """\b(?:nearest|closest|nearby)\s+[a-z0-9][a-z0-9\s'\-]{1,36}"""
        ).containsMatchIn(scrubbed) &&
            !containsAnyWordOrPhrase(scrubbed, CODE_TARGET_WORDS) &&
            !Regex("""\b(star|planet|galaxy|moon|sun|black hole|number|integer|digit|value|element|node|color|word)\b""").containsMatchIn(scrubbed)
        if (asksNearestAnything) return true

        val asksNearMeAnything = Regex(
            """\b[a-z][a-z0-9\s'\-]{1,32}\s+(?:near me|around me|close to me|closest to me|nearest to me|near here|around here)\b"""
        ).containsMatchIn(scrubbed)
        return asksNearMeAnything
    }

    /**
     * Detects general-knowledge, factual, product, entity, comparison, or real-world questions
     * that benefit enormously from fast live fact grounding before small-model synthesis.
     */
    fun isFactualKnowledgeQuery(prompt: String): Boolean {
        val lower = prompt.lowercase(Locale.ROOT).trim()
        if (lower.length < 6) return false
        if (OxyDiffPatchEngine.isSimpleGreetingOrAck(lower)) return false
        if (isTrueLocalPlaceQuery(lower)) return false
        if (tryEvaluateOfflineCalculation(prompt) != null) return false
        if (isTranslationPrompt(lower) || isSummarizationPrompt(lower) || isWritingOrGrammarPrompt(lower)) return false
        if (isDebuggingPrompt(lower) || isCodingPrompt(lower)) return false
        if (isMathOrLogicPrompt(lower)) return false

        // Skip personal / conversational prompts about the assistant itself
        val isSelfOrMeta = containsAnyWordOrPhrase(
            lower,
            listOf("who are you", "your name", "what can you do", "tell me a joke", "how are you", "thank you", "thanks")
        )
        if (isSelfOrMeta) return false

        return containsAnyWordOrPhrase(
            lower,
            listOf(
                "who is", "who was", "who invented", "who founded", "who discovered", "who won",
                "what is", "what are", "what was", "what does", "when did", "when was",
                "where is", "capital of", "population of", "ceo of", "founder of", "president of",
                "prime minister of", "history of", "explain", "difference between", "compare",
                " vs ", "versus", "best ", "top ", "review of", "specs of", "specifications of",
                "how does", "why does", "why is", "facts about", "tell me about", "meaning of",
                "full form of", "cure for", "symptoms of", "benefits of", "pros and cons"
            )
        )
    }

    fun buildCurrentDateTimeHintIfRelevant(prompt: String): String? {
        val lower = prompt.lowercase(Locale.ROOT)
        val asksTimeOrDate = containsAnyWordOrPhrase(
            lower,
            listOf(
                "today", "todays date", "today's date", "what date", "what day", "current date",
                "current time", "what time", "this year", "what year", "this month", "which month",
                "tomorrow", "yesterday", "latest", "recent", "now", "currently"
            )
        )
        if (!asksTimeOrDate) return null
        val cal = java.util.Calendar.getInstance()
        val fmt = java.text.SimpleDateFormat("EEEE, MMMM d, yyyy 'at' h:mm a z", Locale.US)
        return "Current device date & time: ${fmt.format(cal.time)}"
    }

    fun isEllipticalFollowUp(prompt: String): Boolean {
        val cleaned = prompt.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return false
        if (cleaned in ELLIPTICAL_FOLLOWUP_PATTERNS) return true
        val words = cleaned.replace(Regex("[^a-z0-9\\s?]"), " ").trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return true
        if (words.size <= 3 && (cleaned.endsWith("?") || words.first() in setOf("find", "why", "how", "more", "shorter", "simpler", "translate", "explain", "another"))) {
            return true
        }
        return false
    }

    fun resolveEffectiveSearchQuery(prompt: String, recentHistory: List<ChatMessage>): String {
        val raw = prompt.trim()
        val letterCount = raw.count { it.isLetterOrDigit() }
        val stripped = raw
            .replace(Regex("^(deep research|research|search|find|lookup|locate|tell me|show me)\\s*", RegexOption.IGNORE_CASE), "")
            .trim()
        val strippedLetters = stripped.count { it.isLetterOrDigit() }

        if (letterCount >= 2 && strippedLetters >= 2 && !isEllipticalFollowUp(raw)) {
            return raw
        }

        // Recover topic from the most recent meaningful user turn
        val lastUserTopic = recentHistory.asReversed()
            .firstOrNull { it.role == "user" && it.content.trim().count { c -> c.isLetterOrDigit() } >= 4 }
            ?.content
            ?.trim()
            .orEmpty()

        if (lastUserTopic.isBlank()) return raw

        return if (strippedLetters < 2) {
            lastUserTopic
        } else {
            "$lastUserTopic ($raw)"
        }
    }

    fun analyzePrompt(
        userPrompt: String,
        toolMode: OxyToolMode,
        recentHistory: List<ChatMessage> = emptyList(),
        usePatchMode: Boolean = false
    ): PromptAnalysis {
        val normalized = normalizeUserPrompt(userPrompt)
        val lower = normalized.lowercase(Locale.ROOT)
        val effectiveSearch = resolveEffectiveSearchQuery(normalized, recentHistory)

        if (OxyDiffPatchEngine.isSimpleGreetingOrAck(lower)) {
            return PromptAnalysis(
                intent = OxyTaskIntent.GREETING_OR_ACK,
                normalizedPrompt = normalized,
                effectiveSearchQuery = effectiveSearch,
                suppressesCodePersona = true,
                recommendedMaxTemperature = 0.55f
            )
        }

        val verifiedCalc = tryEvaluateOfflineCalculation(normalized)
        val followUpHint = buildFollowUpHintIfNeeded(normalized, recentHistory)

        // Check if elliptical follow-up inherits local search from previous user turn
        val isLocal = isTrueLocalPlaceQuery(normalized) ||
            (isEllipticalFollowUp(normalized) && effectiveSearch != normalized && isTrueLocalPlaceQuery(effectiveSearch))

        val scrubbedForCode = NON_CODE_WORDS.fold(lower) { acc, term -> acc.replace(term, " ") }

        val intent = when {
            usePatchMode -> OxyTaskIntent.PATCH_FIX
            isLocal -> OxyTaskIntent.LOCAL_SEARCH
            isTranslationPrompt(lower) -> OxyTaskIntent.TRANSLATION
            verifiedCalc != null || isMathOrLogicPrompt(lower) -> OxyTaskIntent.MATH_LOGIC
            isSummarizationPrompt(lower) -> OxyTaskIntent.SUMMARIZATION
            isWritingOrGrammarPrompt(lower) -> OxyTaskIntent.WRITING_EDITING
            isDebuggingPrompt(lower) -> OxyTaskIntent.DEBUGGING
            isCodingPrompt(scrubbedForCode) -> OxyTaskIntent.CODING
            toolMode == OxyToolMode.DEEP_RESEARCH || toolMode == OxyToolMode.SEARCH ||
                toolMode == OxyToolMode.GITHUB || toolMode == OxyToolMode.LINK -> OxyTaskIntent.RESEARCH
            isComparisonOrStrategyPrompt(lower) -> OxyTaskIntent.STRATEGY_COMPARISON
            isSimpleQaPrompt(lower) -> OxyTaskIntent.SIMPLE_QA
            else -> OxyTaskIntent.GENERAL
        }

        val suppressesCodePersona = intent in setOf(
            OxyTaskIntent.GREETING_OR_ACK,
            OxyTaskIntent.LOCAL_SEARCH,
            OxyTaskIntent.MATH_LOGIC,
            OxyTaskIntent.TRANSLATION,
            OxyTaskIntent.SUMMARIZATION,
            OxyTaskIntent.WRITING_EDITING,
            OxyTaskIntent.SIMPLE_QA
        )

        val recommendedMaxTemp = when (intent) {
            OxyTaskIntent.MATH_LOGIC,
            OxyTaskIntent.LOCAL_SEARCH,
            OxyTaskIntent.PATCH_FIX -> 0.25f
            OxyTaskIntent.DEBUGGING,
            OxyTaskIntent.TRANSLATION,
            OxyTaskIntent.SUMMARIZATION -> 0.35f
            OxyTaskIntent.CODING,
            OxyTaskIntent.RESEARCH,
            OxyTaskIntent.SIMPLE_QA,
            OxyTaskIntent.STRATEGY_COMPARISON -> 0.45f
            OxyTaskIntent.GREETING_OR_ACK -> 0.55f
            OxyTaskIntent.WRITING_EDITING,
            OxyTaskIntent.GENERAL -> 0.70f
        }

        return PromptAnalysis(
            intent = intent,
            normalizedPrompt = normalized,
            effectiveSearchQuery = effectiveSearch,
            verifiedCalculationNote = verifiedCalc,
            followUpContextHint = followUpHint,
            suppressesCodePersona = suppressesCodePersona,
            recommendedMaxTemperature = recommendedMaxTemp
        )
    }

    fun normalizeUserPrompt(raw: String): String {
        return raw.trim().replace(Regex("[ \\t]+"), " ")
    }

    private fun buildFollowUpHintIfNeeded(prompt: String, recentHistory: List<ChatMessage>): String? {
        if (!isEllipticalFollowUp(prompt) || recentHistory.isEmpty()) return null
        val lastUser = recentHistory.asReversed().firstOrNull { it.role == "user" }?.content?.trim().orEmpty()
        if (lastUser.isBlank()) return null
        return "Follow-up to user's previous request: \"${lastUser.take(180)}\""
    }

    private fun isTranslationPrompt(lower: String): Boolean {
        return containsAnyWordOrPhrase(
            lower,
            listOf(
                "translate", "translation", "anuvad", "in hindi", "to hindi", "into hindi",
                "in english", "to english", "into english", "in gujarati", "to gujarati",
                "in spanish", "to spanish", "in french", "to french", "in hinglish",
                "hindi mein", "english mein", "meaning in hindi", "meaning in english"
            )
        )
    }

    private fun isMathOrLogicPrompt(lower: String): Boolean {
        if (containsAnyWordOrPhrase(
                lower,
                listOf(
                    "calculate", "compute", "solve", "evaluate", "simplify", "percentage", "percent",
                    "multiply", "divide", "subtract", "square root", "factorial", "convert",
                    "kitna hoga", "kitne honge", "how many", "how much is", "what is the sum",
                    "average of", "ratio of", "equation"
                )
            )
        ) {
            // Avoid classifying coding algorithm requests like "solve two sum in python" as pure math
            val asksCode = containsAnyWordOrPhrase(lower, CODE_TARGET_WORDS)
            if (!asksCode) return true
        }
        // Pure arithmetic expression like "25 * 14" or "120 + 45 / 3"
        return Regex("""\d+(?:\.\d+)?\s*([+\-*/×÷^%]|percent of)\s*\d+""").containsMatchIn(lower)
    }

    private fun isSummarizationPrompt(lower: String): Boolean {
        return containsAnyWordOrPhrase(
            lower,
            listOf(
                "summarize", "summarise", "sumarize", "summary", "tldr", "tl;dr",
                "key points", "main points", "bullet points", "make it shorter", "shorten",
                "condense", "short mein", "in short", "briefly", "brief summary", "recap"
            )
        )
    }

    private fun isWritingOrGrammarPrompt(lower: String): Boolean {
        return containsAnyWordOrPhrase(
            lower,
            listOf(
                "fix grammar", "fix grammer", "fix my grammar", "check grammar", "grammar check",
                "proofread", "correct this sentence", "correct my english", "rewrite", "rephrase",
                "paraphrase", "write an email", "write email", "write a letter", "leave application",
                "write a message", "reply to", "caption", "instagram caption", "bio for",
                "essay", "paragraph on", "speech on", "story about", "poem about", "script for",
                "hook for", "mail likh", "letter likh", "message likh", "hinglish"
            )
        )
    }

    private fun isDebuggingPrompt(lower: String): Boolean {
        if (containsAnyWordOrPhrase(lower, listOf("fix grammar", "fix grammer", "fix my grammar", "fix spelling"))) {
            return false
        }
        return containsAnyWordOrPhrase(
            lower,
            listOf(
                "stacktrace", "stack trace", "exception", "nullpointerexception", "crash",
                "crashing", "debug", "bug", "compile error", "syntax error", "runtime error",
                "gradle error", "build failed", "error in", "not compiling", "segfault",
                "anr", "fix this code", "fix the error", "fix this bug"
            )
        ) || (containsWord(lower, "error") && containsAnyWordOrPhrase(lower, CODE_TARGET_WORDS + listOf("app", "build", "line", "log")))
    }

    private fun isCodingPrompt(scrubbedLower: String): Boolean {
        if (containsAnyWordOrPhrase(scrubbedLower, CODE_TARGET_WORDS)) return true
        return containsAnyWordOrPhrase(
            scrubbedLower,
            listOf(
                "build a", "create an app", "create a website", "make a website", "make an app",
                "refactor", "unit test", "write a program", "write code", "coding"
            )
        )
    }

    private fun isComparisonOrStrategyPrompt(lower: String): Boolean {
        return containsAnyWordOrPhrase(
            lower,
            listOf(
                "compare", "vs", "versus", "difference between", "pros and cons",
                "which is better", "architecture", "strategy", "roadmap", "business plan",
                "study plan", "workout plan", "diet plan", "trade-offs", "tradeoffs"
            )
        )
    }

    private fun isSimpleQaPrompt(lower: String): Boolean {
        return containsAnyWordOrPhrase(
            lower,
            listOf(
                "what is", "what are", "who is", "who was", "when did", "when was",
                "why is", "why does", "why do", "how does", "how do", "how to",
                "explain", "expln", "define", "meaning of", "full form of", "give me",
                "list", "tips for", "steps to", "kya hai", "kya hota hai", "kaise",
                "batao", "bata", "samjha", "samjhao", "tell me about", "capital of"
            )
        )
    }

    // --- DETERMINISTIC OFFLINE MATH & UNIT PRE-SOLVER ---

    fun tryEvaluateOfflineCalculation(prompt: String): String? {
        val trimmed = prompt.trim()
        if (trimmed.length > 180) return null

        // 1. Unit conversions (e.g. "convert 5 km to miles", "37 C to F", "70 kg in lbs")
        evaluateUnitConversion(trimmed)?.let { return it }

        // 1b. Square root queries (e.g. "sqrt(144)", "square root of 256")
        val sqrtRegex = Regex("""(?:sqrt\s*\(?\s*|square\s+root\s+of\s+)(-?\d+(?:\.\d+)?)\)?""", RegexOption.IGNORE_CASE)
        sqrtRegex.find(trimmed)?.let { m ->
            val num = m.groupValues[1].toDoubleOrNull()
            if (num != null && num >= 0.0) {
                val res = kotlin.math.sqrt(num)
                return "Verified calculation: sqrt(${formatNumber(num)}) = ${formatNumber(res)}"
            }
        }

        // 1c. Discount queries (e.g. "20% off 1500", "15 percent discount on 2000")
        val discountRegex = Regex(
            """(\d+(?:\.\d+)?)\s*(?:%|percent)\s+(?:off|discount(?:\s+on)?)\s+(\d+(?:\.\d+)?)""",
            RegexOption.IGNORE_CASE
        )
        discountRegex.find(trimmed)?.let { m ->
            val pct = m.groupValues[1].toDoubleOrNull()
            val price = m.groupValues[2].toDoubleOrNull()
            if (pct != null && price != null) {
                val saved = (pct / 100.0) * price
                val finalPrice = price - saved
                return "Verified calculation: ${formatNumber(pct)}% off ${formatNumber(price)} = ${formatNumber(finalPrice)} (you save ${formatNumber(saved)})"
            }
        }

        // 2. Percentage queries (e.g. "what is 15% of 2400", "20 percent of 500")
        val pctRegex = Regex(
            """(-?\d+(?:\.\d+)?)\s*(?:%|percent)\s+of\s+(-?\d+(?:\.\d+)?)""",
            RegexOption.IGNORE_CASE
        )
        pctRegex.find(trimmed)?.let { m ->
            val pct = m.groupValues[1].toDoubleOrNull()
            val base = m.groupValues[2].toDoubleOrNull()
            if (pct != null && base != null) {
                val res = (pct / 100.0) * base
                return "Verified calculation: ${formatNumber(pct)}% of ${formatNumber(base)} = ${formatNumber(res)}"
            }
        }

        // 3. Direct arithmetic expressions (e.g. "25 * 14", "what is (120 + 45) / 3?")
        val exprRegex = Regex("""(?:^|[^a-zA-Z0-9_])([(\s]*-?\d+(?:\.\d+)?(?:\s*[+\-*/×÷^]\s*[(\s]*-?\d+(?:\.\d+)?[\s)]*)+)""")
        val exprMatch = exprRegex.find(trimmed)
        if (exprMatch != null) {
            val rawExpr = exprMatch.groupValues[1].trim()
            val normalizedExpr = rawExpr
                .replace('×', '*')
                .replace('÷', '/')
            // Ignore date-like strings like 2026-12-04 or phone-like numbers
            if (Regex("""^\d{4}-\d{1,2}-\d{1,2}$""").matches(normalizedExpr)) return null
            val evaluated = runCatching { evaluateArithmeticExpression(normalizedExpr) }.getOrNull()
            if (evaluated != null && evaluated.isFinite()) {
                return "Verified calculation: $rawExpr = ${formatNumber(evaluated)}"
            }
        }

        return null
    }

    private fun evaluateUnitConversion(prompt: String): String? {
        val convRegex = Regex(
            """(-?\d+(?:\.\d+)?)\s*(km/h|kph|kmph|mph|km|kilometers?|kilometres?|miles?|mi|m|meters?|metres?|ft|feet|cm|inches?|in|kg|kilograms?|lbs?|pounds?|g|grams?|oz|ounces?|liters?|litres?|l|ml|gallons?|gal|c|celsius|°c|f|fahrenheit|°f|tb|gb|mb|kb|hours?|hrs?|minutes?|mins?)\s+(?:to|in|into|=)\s+(km/h|kph|kmph|mph|km|kilometers?|kilometres?|miles?|mi|m|meters?|metres?|ft|feet|cm|inches?|in|kg|kilograms?|lbs?|pounds?|g|grams?|oz|ounces?|liters?|litres?|l|ml|gallons?|gal|c|celsius|°c|f|fahrenheit|°f|tb|gb|mb|kb|hours?|hrs?|minutes?|mins?)\b""",
            RegexOption.IGNORE_CASE
        )
        val m = convRegex.find(prompt) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        val from = canonicalUnit(m.groupValues[2])
        val to = canonicalUnit(m.groupValues[3])
        if (from == to) return null

        val converted: Double? = when (from to to) {
            "km" to "mi" -> value * 0.621371
            "mi" to "km" -> value * 1.609344
            "km/h" to "mph" -> value * 0.621371
            "mph" to "km/h" -> value * 1.609344
            "km" to "m" -> value * 1000.0
            "m" to "km" -> value / 1000.0
            "m" to "ft" -> value * 3.28084
            "ft" to "m" -> value * 0.3048
            "cm" to "in" -> value / 2.54
            "in" to "cm" -> value * 2.54
            "kg" to "lb" -> value * 2.20462262
            "lb" to "kg" -> value * 0.45359237
            "kg" to "g" -> value * 1000.0
            "g" to "kg" -> value / 1000.0
            "g" to "oz" -> value / 28.3495231
            "oz" to "g" -> value * 28.3495231
            "l" to "ml" -> value * 1000.0
            "ml" to "l" -> value / 1000.0
            "gal" to "l" -> value * 3.78541178
            "l" to "gal" -> value / 3.78541178
            "c" to "f" -> (value * 9.0 / 5.0) + 32.0
            "f" to "c" -> (value - 32.0) * 5.0 / 9.0
            "tb" to "gb" -> value * 1024.0
            "gb" to "tb" -> value / 1024.0
            "gb" to "mb" -> value * 1024.0
            "mb" to "gb" -> value / 1024.0
            "mb" to "kb" -> value * 1024.0
            "kb" to "mb" -> value / 1024.0
            "hr" to "min" -> value * 60.0
            "min" to "hr" -> value / 60.0
            else -> null
        }

        return converted?.let {
            "Verified conversion: ${formatNumber(value)} $from = ${formatNumber(it)} $to"
        }
    }

    private fun canonicalUnit(raw: String): String {
        return when (raw.lowercase(Locale.ROOT).removePrefix("°")) {
            "km/h", "kph", "kmph" -> "km/h"
            "mph" -> "mph"
            "km", "kilometer", "kilometers", "kilometre", "kilometres" -> "km"
            "mi", "mile", "miles" -> "mi"
            "m", "meter", "meters", "metre", "metres" -> "m"
            "ft", "feet" -> "ft"
            "cm" -> "cm"
            "in", "inch", "inches" -> "in"
            "kg", "kilogram", "kilograms" -> "kg"
            "lb", "lbs", "pound", "pounds" -> "lb"
            "g", "gram", "grams" -> "g"
            "oz", "ounce", "ounces" -> "oz"
            "l", "liter", "liters", "litre", "litres" -> "l"
            "ml" -> "ml"
            "gal", "gallon", "gallons" -> "gal"
            "c", "celsius" -> "c"
            "f", "fahrenheit" -> "f"
            "tb" -> "tb"
            "gb" -> "gb"
            "mb" -> "mb"
            "kb" -> "kb"
            "hour", "hours", "hr", "hrs" -> "hr"
            "minute", "minutes", "min", "mins" -> "min"
            else -> raw.lowercase(Locale.ROOT)
        }
    }

    private fun formatNumber(value: Double): String {
        val rounded = value.roundToLong()
        return if (abs(value - rounded.toDouble()) < 1e-6) {
            rounded.toString()
        } else {
            String.format(Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
        }
    }

    /**
     * Recursive-descent arithmetic parser supporting +, -, *, /, ^, unary +/-, and parentheses.
     */
    internal fun evaluateArithmeticExpression(expr: String): Double {
        return ArithmeticParser(expr.replace(" ", "")).parse()
    }

    private class ArithmeticParser(private val s: String) {
        private var pos = 0

        fun parse(): Double {
            val result = parseExpression()
            if (pos != s.length) throw IllegalArgumentException("Unexpected token at $pos")
            return result
        }

        private fun peek(): Char = if (pos < s.length) s[pos] else '\u0000'

        private fun parseExpression(): Double {
            var left = parseTerm()
            while (true) {
                when (peek()) {
                    '+' -> { pos++; left += parseTerm() }
                    '-' -> { pos++; left -= parseTerm() }
                    else -> return left
                }
            }
        }

        private fun parseTerm(): Double {
            var left = parsePower()
            while (true) {
                when (peek()) {
                    '*' -> { pos++; left *= parsePower() }
                    '/' -> {
                        pos++
                        val divisor = parsePower()
                        if (divisor == 0.0) throw ArithmeticException("Division by zero")
                        left /= divisor
                    }
                    else -> return left
                }
            }
        }

        private fun parsePower(): Double {
            val base = parseFactor()
            return if (peek() == '^') {
                pos++
                base.pow(parsePower())
            } else {
                base
            }
        }

        private fun parseFactor(): Double {
            return when (peek()) {
                '+' -> { pos++; parseFactor() }
                '-' -> { pos++; -parseFactor() }
                '(' -> {
                    pos++
                    val value = parseExpression()
                    if (peek() != ')') throw IllegalArgumentException("Unclosed parenthesis")
                    pos++
                    value
                }
                else -> {
                    val start = pos
                    while (peek().isDigit() || peek() == '.') pos++
                    if (start == pos) throw IllegalArgumentException("Expected number at $pos")
                    s.substring(start, pos).toDouble()
                }
            }
        }
    }
}
