package com.example.agent

import com.example.core.UserLocationFix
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
    val styleAndLanguageDirective: String? = null,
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
     * (in English or Hinglish) that benefit enormously from fast live fact grounding before small-model synthesis.
     */
    fun isFactualKnowledgeQuery(prompt: String): Boolean {
        val lower = expandShorthandForUnderstanding(prompt.lowercase(Locale.ROOT).trim())
        if (lower.length < 5) return false
        if (OxyDiffPatchEngine.isSimpleGreetingOrAck(lower)) return false
        if (isTrueLocalPlaceQuery(lower)) return false
        if (isWeatherQuery(lower) || extractCurrencyConversion(lower) != null) return false
        if (tryEvaluateOfflineCalculation(prompt) != null) return false
        if (isTranslationPrompt(lower) || isSummarizationPrompt(lower) || isWritingOrGrammarPrompt(lower)) return false
        if (isDebuggingPrompt(lower) || isCodingPrompt(lower)) return false
        if (isMathOrLogicPrompt(lower)) return false

        // Skip personal / conversational prompts about the assistant itself
        val isSelfOrMeta = containsAnyWordOrPhrase(
            lower,
            listOf(
                "who are you", "your name", "tum kaun ho", "aap kaun ho", "what can you do",
                "tell me a joke", "joke sunao", "how are you", "how's going", "how is it going",
                "hows going", "what's up", "whats up", "kaise ho", "kya haal hai", "kya chal raha",
                "thank you", "thanks", "shukriya", "dhanyavad", "good morning", "good night",
                "who made you", "who created you"
            )
        )
        if (isSelfOrMeta) return false

        if (containsAnyWordOrPhrase(
                lower,
                listOf(
                    "who is", "who was", "who invented", "who founded", "who discovered", "who won",
                    "who owns", "who wrote", "who directed", "who plays", "who are the",
                    "what is", "what are", "what was", "what were", "what does", "what did", "what happened",
                    "when did", "when was", "when will", "when is",
                    "where is", "where are", "where was", "where does",
                    "which country", "which city", "which state", "which planet", "which language",
                    "capital of", "population of", "currency of", "gdp of", "area of", "height of",
                    "age of", "net worth", "distance between", "ceo of", "founder of", "president of",
                    "prime minister of", "chief minister of", "history of", "explain", "difference between",
                    "compare", " vs ", "versus", "best ", "top ", "review of", "specs of", "specifications of",
                    "features of", "price of", "how much is", "how old is", "how tall is", "how far is",
                    "how does", "how do", "why does", "why is", "why did", "facts about", "tell me about",
                    "details about", "details of", "info about", "meaning of", "full form of", "acronym",
                    "cure for", "symptoms of", "benefits of", "side effects of", "pros and cons",
                    "winner of", "score of", "released", "launch date", "release date",
                    // Hinglish / Hindi factual cues
                    "kaun hai", "kon hai", "kaun tha", "kaun the", "kya hai", "kya hota hai",
                    "kya hoti hai", "kab hua", "kab bana", "kab launch", "kaha hai", "kahan hai",
                    "kitna hai", "kitne hai", "ke bare me", "ke bare mein", "batao", "samjhao",
                    "kisne banaya", "kisne khoja", "rajdhani"
                )
            )
        ) {
            return true
        }

        // Catch concise direct topic questions ending with '?' (e.g. "India GDP?", "iPhone 16 Pro specs?")
        val words = lower.replace(Regex("[^a-z0-9\\s]"), " ").trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return lower.endsWith("?") && words.size in 2..14 && !isEllipticalFollowUp(lower)
    }

    /**
     * Detects live weather / temperature / rain forecast requests while excluding software-building prompts.
     */
    fun isWeatherQuery(prompt: String): Boolean {
        val lower = prompt.lowercase(Locale.ROOT).trim()
        if (lower.isBlank()) return false
        if (isCodingPrompt(lower) || isDebuggingPrompt(lower)) return false
        return containsAnyWordOrPhrase(
            lower,
            listOf(
                "weather", "temperature", "forecast", "mausam", "barish", "baarish",
                "will it rain", "is it raining", "rain today", "rain tomorrow",
                "how hot is it", "how cold is it", "humidity today", "climate today", "aqi in", "temp in"
            )
        )
    }

    private val WEATHER_SELF_LOCATION_REGEX = Regex(
        """\b(near\s+me|around\s+me|close\s+to\s+me|here|right\s+here|my\s+location|my\s+current\s+location|current\s+location|my\s+city|my\s+area|my\s+place|this\s+area|this\s+city|local\s+area|mere\s+paas|yahan|yaha|meri\s+location)\b""",
        RegexOption.IGNORE_CASE
    )

    private val WEATHER_LEADING_MODIFIER_REGEX = Regex(
        """^(?:please\s+|pls\s+|plz\s+|can\s+you\s+|could\s+you\s+|what(?:'s|\s+is)?\s+|whats\s+|how(?:'s|\s+is)?\s+|hows\s+|tell\s+me\s+|show\s+me\s+|show\s+|check\s+|get\s+me\s+|get\s+|give\s+me\s+|find\s+|fetch\s+|see\s+|view\s+|the\s+|a\s+|an\s+|today(?:'s)?\s+|todays\s+|tomorrow(?:'s)?\s+|tomorrows\s+|tonight(?:'s)?\s+|current\s+|live\s+|local\s+|real[\-\s]?time\s+|latest\s+|now\s+|right\s+now\s+|aaj\s+ka\s+|aaj\s+ki\s+|kal\s+ka\s+|kal\s+ki\s+|abhi\s+ka\s+|abhi\s+ki\s+|my\s+|our\s+|this\s+|here\s+)""",
        RegexOption.IGNORE_CASE
    )

    private val WEATHER_NON_CITY_STOPWORDS = setOf(
        "me", "here", "right here", "my", "my location", "my current location", "current location",
        "my area", "my city", "my place", "this area", "this city", "the", "a", "an",
        "what", "whats", "what's", "how", "hows", "how's", "is", "it", "this", "that",
        "today", "todays", "today's", "tomorrow", "tonight", "now", "right now", "currently",
        "live", "local", "current", "latest", "real time", "realtime", "check", "check live",
        "get", "show", "find", "tell", "tell me", "weather", "temp", "temperature", "forecast",
        "rain", "mausam", "aaj", "kaisa", "kya", "bro", "dude", "yaar", "please", "pls", "plz"
    )

    /**
     * Extracts the requested city/locality from a weather query, or returns "" if the user
     * asked about their current location ("Check live weather here", "weather today", "weather near me", "mausam kaisa hai").
     */
    fun extractWeatherLocation(prompt: String): String {
        val trimmed = prompt.trim()
        if (trimmed.isBlank()) return ""

        // 1. Explicit "weather in/at/for/of/near <city>"
        val explicitPrep = Regex(
            """(?:weather|temperature|temp|forecast|mausam|barish|baarish|rain|climate)\s+(?:in|at|for|of|near)\s+([a-z][a-z\s'\-,]{1,42})""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)?.groupValues?.getOrNull(1)?.trim()

        if (explicitPrep != null) {
            val cleanedExplicit = cleanWeatherCityCandidate(explicitPrep)
            if (cleanedExplicit.isBlank() || WEATHER_SELF_LOCATION_REGEX.containsMatchIn(explicitPrep)) {
                return ""
            }
            return cleanedExplicit
        }

        // 2. If no explicit "<preposition> <city>" was given and the prompt asks about "here" / "my location" / "near me",
        // ALWAYS return "" so we use the user's real device location (never geocode words like "live" -> Liverpool!).
        if (WEATHER_SELF_LOCATION_REGEX.containsMatchIn(trimmed)) {
            return ""
        }

        // 3. Prefix form like "Mumbai weather today", "New Delhi live forecast", "Ahmedabad mausam"
        val prefixMatch = Regex(
            """^([a-z][a-z\s'\-]{1,38})\s+(?:(?:live|local|current|today(?:'s)?|tomorrow(?:'s)?)\s+)*(?:weather|temperature|temp|forecast|mausam)\b""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)?.groupValues?.getOrNull(1)?.trim().orEmpty()

        return cleanWeatherCityCandidate(prefixMatch)
    }

    private fun cleanWeatherCityCandidate(raw: String): String {
        var working = raw.trim()
            .replace(Regex("""[?.!,]+$"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()

        // Strip stacked leading filler/action words ("Check live ...", "What is the current local ...")
        var guard = 0
        while (working.isNotBlank() && guard < 8) {
            val stripped = working.replace(WEATHER_LEADING_MODIFIER_REGEX, "").trim()
            if (stripped == working) break
            working = stripped
            guard++
        }

        val cleaned = working
            .replace(
                Regex(
                    """\b(today|todays|today's|tomorrow|tonight|now|currently|right\s+now|here|live|local|current|latest|forecast|report|update|please|pls|plz|bro|dude|yaar|kaisa\s+hai|kya\s+hai|batao)\b""",
                    RegexOption.IGNORE_CASE
                ),
                " "
            )
            .replace(Regex("""[?.!,]+$"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()

        if (cleaned.length < 2) return ""
        val cleanLower = cleaned.lowercase(Locale.ROOT)
        if (cleanLower in WEATHER_NON_CITY_STOPWORDS) return ""
        if (WEATHER_SELF_LOCATION_REGEX.matches(cleanLower)) return ""
        val tokens = cleanLower.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty() || tokens.all { it in WEATHER_NON_CITY_STOPWORDS }) return ""
        return cleaned
    }

    private val CURRENCY_ALIASES = mapOf(
        "usd" to "USD", "dollar" to "USD", "dollars" to "USD", "us dollar" to "USD", "us dollars" to "USD", "$" to "USD",
        "inr" to "INR", "rupee" to "INR", "rupees" to "INR", "rs" to "INR", "₹" to "INR",
        "eur" to "EUR", "euro" to "EUR", "euros" to "EUR", "€" to "EUR",
        "gbp" to "GBP", "pound" to "GBP", "pounds" to "GBP", "£" to "GBP",
        "aed" to "AED", "dirham" to "AED", "dirhams" to "AED",
        "jpy" to "JPY", "yen" to "JPY", "¥" to "JPY",
        "cad" to "CAD", "aud" to "AUD", "sgd" to "SGD", "sar" to "SAR", "qar" to "QAR",
        "cny" to "CNY", "yuan" to "CNY", "chf" to "CHF", "nzd" to "NZD", "pkr" to "PKR", "bdt" to "BDT"
    )

    /**
     * Parses live currency conversion queries such as "100 usd to inr", "dollar rate in rupees",
     * "convert 50 eur to usd", or "usd to inr". Returns Triple(amount, fromIso, toIso).
     */
    fun extractCurrencyConversion(prompt: String): Triple<Double, String, String>? {
        val trimmed = prompt.trim()
        if (trimmed.length > 120) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        if (isCodingPrompt(lower) || isDebuggingPrompt(lower)) return null

        val currPattern = """(?:us\s+dollars?|dollars?|rupees?|euros?|pounds?|dirhams?|usd|inr|eur|gbp|aed|jpy|yen|cad|aud|sgd|sar|qar|cny|yuan|chf|nzd|pkr|bdt|rs)"""
        val withAmount = Regex(
            """(\d+(?:,\d{3})*(?:\.\d+)?)\s*($currPattern)\s+(?:to|in|into|=)\s+($currPattern)\b""",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (withAmount != null) {
            val amount = withAmount.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
            val from = CURRENCY_ALIASES[withAmount.groupValues[2].trim()] ?: return null
            val to = CURRENCY_ALIASES[withAmount.groupValues[3].trim()] ?: return null
            if (from != to && amount > 0.0) return Triple(amount, from, to)
        }

        val unitRate = Regex(
            """\b($currPattern)\s+(?:to|in|into|rate\s+in|price\s+in|exchange\s+rate\s+to)\s+($currPattern)\b""",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (unitRate != null) {
            val from = CURRENCY_ALIASES[unitRate.groupValues[1].trim()] ?: return null
            val to = CURRENCY_ALIASES[unitRate.groupValues[2].trim()] ?: return null
            if (from != to) return Triple(1.0, from, to)
        }

        if (containsAnyWordOrPhrase(lower, listOf("dollar rate", "usd rate", "dollar price today", "1 dollar"))) {
            return Triple(1.0, "USD", "INR")
        }
        return null
    }

    /**
     * Cleans Hinglish/Hindi question tails so Wikipedia & DuckDuckGo return crisp entity results.
     * Example: "elon musk kaun hai batao" -> "elon musk"
     */
    fun stripHinglishQuestionBoilerplate(query: String): String {
        val cleaned = query.trim()
            .replace(Regex("""\b(kaun\s+hai|kon\s+hai|kaun\s+tha|kaun\s+the|kya\s+hai|kya\s+hota\s+hai|kya\s+hoti\s+hai|ke\s+bare\s+mein|ke\s+bare\s+me|batao|bata\s+do|samjhao|samjha\s+do|hindi\s+mein|hinglish\s+mein|please|pls)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""^(?:who\s+is|who\s+was|what\s+is|what\s+are|tell\s+me\s+about|explain)\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[?.!]+$"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        return if (cleaned.length >= 2) cleaned else query.trim()
    }

    private val PRONOUN_REFERENCE_TERMS = listOf(
        "it", "its", "this", "that", "these", "those", "them", "they", "their",
        "he", "him", "his", "she", "her", "hers",
        "above", "previous", "earlier", "same", "isko", "usko", "iska", "uska",
        "isme", "usme", "unki", "unke", "woh", "yeh"
    )

    fun hasUnresolvedReferencePronoun(prompt: String): Boolean {
        val lower = prompt.lowercase(Locale.ROOT).trim()
        if (lower.length < 3 || lower.length > 180) return false
        if (OxyDiffPatchEngine.isSimpleGreetingOrAck(lower)) return false
        // Avoid triggering on weather/time idioms like "is it raining", "what time is it"
        if (Regex("""\b(?:is it raining|will it rain|what time is it|how hot is it|how cold is it|is it hot|is it cold)\b""").containsMatchIn(lower)) {
            return false
        }
        return containsAnyWordOrPhrase(lower, PRONOUN_REFERENCE_TERMS)
    }

    fun isFollowUpDependentOnHistory(prompt: String): Boolean {
        val lower = expandShorthandForUnderstanding(prompt.lowercase(Locale.ROOT).trim())
        if (lower.isBlank()) return false
        if (isEllipticalFollowUp(lower)) return true
        if (hasUnresolvedReferencePronoun(lower)) return true
        return containsAnyWordOrPhrase(
            lower,
            listOf(
                "again", "more", "also", "instead", "change", "update", "modify",
                "add ", "remove", "fix", "improve", "refactor", "continue", "next", "second",
                "first one", "last one", "expand", "shorter", "simpler", "translate",
                "explain that", "why did", "what about",
                "aur batao", "phir se", "dobara", "theek karo"
            )
        )
    }

    /**
     * Expands common mobile SMS shorthand, typos, and Hinglish abbreviations for intent classification
     * and query understanding without mutating user-visible messages.
     */
    fun expandShorthandForUnderstanding(rawLower: String): String {
        if (rawLower.isBlank()) return rawLower
        return rawLower
            .replace(Regex("""\bdiff\s+btw\b"""), "difference between")
            .replace(Regex("""\bdifference\s+btw\b"""), "difference between")
            .replace(Regex("""\bbtw\b"""), "by the way")
            .replace(Regex("""\bwht\b|\bwat\b"""), "what")
            .replace(Regex("""\bhw\b"""), "how")
            .replace(Regex("""\bplz\b|\bpls\b"""), "please")
            .replace(Regex("""\bexpln\b|\bexpain\b|\bexplane\b"""), "explain")
            .replace(Regex("""\bcalc\b|\bcalulate\b"""), "calculate")
            .replace(Regex("""\bshrt\b"""), "short")
            .replace(Regex("""\bbcz\b|\bcoz\b|\bcuz\b"""), "because")
            .replace(Regex("""\bkya\s+h\b"""), "kya hai")
            .replace(Regex("""\bkon\s+h\b|\bkaun\s+h\b"""), "kaun hai")
            .replace(Regex("""\bbtado\b|\bbta\s+do\b|\bbta\b"""), "batao")
            .replace(Regex("""\bsmjhao\b|\bsmjha\s+do\b|\bsmjha\b"""), "samjhao")
            .replace(Regex("""\bgrammer\b"""), "grammar")
            .replace(Regex("""\bsumarize\b|\bsummarise\b"""), "summarize")
            .replace(Regex("""\bcompair\b"""), "compare")
            .replace(Regex("""\btranslte\b|\btranslat\b"""), "translate")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    /**
     * Produces a 100% deterministic, instant Markdown reply for pure arithmetic, percentages,
     * discounts, GST, unit conversions, and pure device date/time questions so small on-device
     * models can never hallucinate wrong math or outdated years.
     */
    fun tryBuildDirectUtilityReply(prompt: String): String? {
        val trimmed = prompt.trim()
        if (trimmed.isBlank() || trimmed.length > 130) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        if (isCodingPrompt(lower) || isDebuggingPrompt(lower) || isWritingOrGrammarPrompt(lower) || isTranslationPrompt(lower)) {
            return null
        }

        // 1. Pure current date / day / time / year questions
        val pureDateTime = Regex(
            """^(?:what(?:'s|\s+is)?\s+(?:the\s+)?(?:today(?:'s)?\s+)?(?:current\s+)?(?:date|day|time|year|month)(?:\s+today|\s+is\s+it|\s+now)?|today(?:'s)?\s+date|current\s+(?:date|time)|aaj\s+(?:ki\s+)?(?:tarikh|date|din|samay)\s*(?:kya\s+hai)?|abhi\s+(?:kya\s+)?(?:time|samay)\s*(?:hua\s+hai|hai)?)[?.!\s]*$""",
            RegexOption.IGNORE_CASE
        ).matches(trimmed)
        if (pureDateTime) {
            val cal = java.util.Calendar.getInstance()
            val dateFmt = java.text.SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US)
            val timeFmt = java.text.SimpleDateFormat("h:mm a z", Locale.US)
            return buildString {
                appendLine("**${dateFmt.format(cal.time)}**")
                appendLine()
                append("- Local device time: **${timeFmt.format(cal.time)}**")
            }
        }

        // 2. Pure exact math / unit conversion / discount / GST / sqrt
        val calcNote = tryEvaluateOfflineCalculation(trimmed) ?: return null
        val cleaned = calcNote
            .removePrefix("Verified calculation: ")
            .removePrefix("Verified conversion: ")
            .trim()
        val eqIdx = cleaned.indexOf('=')
        return if (eqIdx > 0 && eqIdx < cleaned.lastIndex) {
            val lhs = cleaned.substring(0, eqIdx).trim()
            val rhs = cleaned.substring(eqIdx + 1).trim()
            "**$rhs**\n\n- Calculation: `$lhs = $rhs`"
        } else {
            "**$cleaned**"
        }
    }

    fun buildCurrentDateTimeHintIfRelevant(prompt: String): String? {
        val lower = prompt.lowercase(Locale.ROOT)
        if (OxyDiffPatchEngine.isSimpleGreetingOrAck(lower)) return null
        val asksTimeOrDate = containsAnyWordOrPhrase(
            lower,
            listOf(
                "today", "todays date", "today's date", "what date", "what day", "current date",
                "current time", "what time", "this year", "what year", "this month", "which month",
                "tomorrow", "yesterday", "aaj", "right now", "latest news", "current president",
                "current prime minister", "current ceo"
            )
        )
        if (!asksTimeOrDate) return null
        val cal = java.util.Calendar.getInstance()
        val fmt = java.text.SimpleDateFormat("EEEE, MMMM d, yyyy 'at' h:mm a z", Locale.US)
        return "Current device date & time: ${fmt.format(cal.time)}"
    }

    /**
     * Detects short follow-ups where the user asks OXY to re-run the previous query using their own
     * live location (e.g. "my location bro", "use my location", "at my location", "here", "near me").
     */
    fun isLocationCorrectionFollowUp(prompt: String): Boolean {
        val cleaned = prompt.lowercase(Locale.ROOT)
            .replace(Regex("""[?!.,]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleaned.isBlank() || cleaned.length > 52) return false
        val stripped = cleaned
            .replace(Regex("""\b(bro|dude|yaar|bhai|man|mate|please|pls|plz|actually|no|nope|not\s+there|wrong|use|check|for|at|in|from|of|me|mine|only)\b"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val exactSelfLocations = setOf(
            "my location", "my current location", "current location", "live location",
            "gps location", "my gps", "my city", "my area", "my place", "here",
            "right here", "near me", "around me", "near here", "around here",
            "location", "meri location", "mere paas", "yahan", "yaha", "yahan ka", "yaha ka"
        )
        return cleaned in exactSelfLocations || stripped in exactSelfLocations
    }

    /**
     * Detects direct standalone questions asking where the user currently is.
     */
    fun isDirectCurrentLocationQuestion(prompt: String): Boolean {
        val cleaned = prompt.lowercase(Locale.ROOT).trim()
        if (cleaned.isBlank() || cleaned.length > 90) return false
        return Regex(
            """^(?:where\s+am\s+i(?:\s+right\s+now|\s+now)?|what(?:'s|\s+is)\s+my\s+(?:current\s+|live\s+)?(?:location|city|area|address|gps|place)|which\s+(?:city|area|state|country|place)\s+am\s+i\s+in|tell\s+me\s+my\s+(?:current\s+)?location|show\s+my\s+(?:current\s+)?location|meri\s+location\s+kya\s+hai|main\s+kaha(?:n)?\s+(?:hu|hoon)|mai\s+kaha(?:n)?\s+(?:hu|hoon))[?.!\s]*$""",
            RegexOption.IGNORE_CASE
        ).matches(cleaned)
    }

    /**
     * Formats the user's real live location as compact grounded context for every non-greeting prompt.
     */
    fun buildCurrentLocationHint(userLocation: UserLocationFix?): String? {
        if (userLocation == null) return null
        if (!userLocation.latitude.isFinite() || !userLocation.longitude.isFinite()) return null
        val coordText = String.format(Locale.US, "%.4f, %.4f", userLocation.latitude, userLocation.longitude)
        val areaText = userLocation.label.trim()
        val accuracyNote = if (userLocation.isApproximate) "approximate network location" else "live device GPS"
        val displayLoc = if (areaText.isNotBlank()) "$areaText ($coordText)" else coordText
        return "User's verified current location ($accuracyNote): $displayLoc. " +
            "Always use this location automatically for anything local (weather, nearby places, directions, local time, regional recommendations, currency, news, or phrases like 'here' / 'near me' / 'my location'), unless the user explicitly specifies a different city."
    }

    /**
     * Instant verified Markdown answer when the user directly asks "Where am I?" or "What is my location?".
     */
    fun tryBuildDirectLocationReply(prompt: String, userLocation: UserLocationFix?): String? {
        if (userLocation == null) return null
        if (!isDirectCurrentLocationQuestion(prompt)) return null
        if (!userLocation.latitude.isFinite() || !userLocation.longitude.isFinite()) return null
        val coordText = String.format(Locale.US, "%.5f, %.5f", userLocation.latitude, userLocation.longitude)
        val areaText = userLocation.label.trim().ifBlank { "Current Location" }
        val sourceNote = if (userLocation.isApproximate) "Approximate network location" else "Live device GPS"
        val mapsUrl = "https://www.google.com/maps/search/?api=1&query=${String.format(Locale.US, "%.6f,%.6f", userLocation.latitude, userLocation.longitude)}"
        return buildString {
            appendLine("### Your Current Location")
            appendLine()
            appendLine("- **Area:** $areaText")
            appendLine("- **Coordinates:** `$coordText` ($sourceNote)")
            append("- **Map:** [Open in Google Maps]($mapsUrl)")
        }
    }

    fun isEllipticalFollowUp(prompt: String): Boolean {
        val cleaned = prompt.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return false
        if (isLocationCorrectionFollowUp(cleaned)) return true
        if (cleaned in ELLIPTICAL_FOLLOWUP_PATTERNS) return true
        val words = cleaned.replace(Regex("[^a-z0-9\\s?]"), " ").trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return true
        val alphaWords = words.filter { it.any { ch -> ch.isLetterOrDigit() } }
        if (alphaWords.isEmpty()) return true
        if (alphaWords.size == 1 && cleaned.endsWith("?")) return true
        if (alphaWords.size <= 2 && alphaWords.first() in setOf("find", "why", "how", "more", "shorter", "simpler", "translate", "explain", "another")) {
            return true
        }
        return false
    }

    private val BROWSER_ACTION_PHRASES = listOf(
        "in your browser", "in ur browser", "in browser", "on your browser", "on ur browser",
        "your browser", "ur browser", "open browser", "use browser", "use your browser", "use ur browser",
        "do in browser", "do in your browser", "do in ur browser", "do it in browser",
        "do it in your browser", "do it in ur browser", "search in browser", "search in your browser",
        "search in ur browser", "browse it", "search it", "google it", "look it up",
        "check online", "search online", "search the web", "search on google", "search in google",
        "open google", "google.com"
    )

    private val BARE_DOMAIN_OPEN_REGEX = Regex(
        """\b(?:open|visit|go\s+to|browse|load)\s+(?:https?://)?([a-z0-9\-]+(?:\.[a-z0-9\-]+)+(?:/[^\s]*)?)\b""",
        RegexOption.IGNORE_CASE
    )

    fun isBrowserActionPrompt(prompt: String): Boolean {
        val lower = prompt.lowercase(Locale.ROOT).trim()
        if (lower.length < 4) return false
        val scrubbedForCode = NON_CODE_WORDS.fold(lower) { acc, term -> acc.replace(term, " ") }
        if (isCodingPrompt(scrubbedForCode) || isDebuggingPrompt(lower)) return false
        if (containsAnyWordOrPhrase(lower, BROWSER_ACTION_PHRASES)) return true
        return BARE_DOMAIN_OPEN_REGEX.containsMatchIn(lower)
    }

    fun isExplicitBrowserOpenCommand(prompt: String): Boolean {
        val lower = prompt.lowercase(Locale.ROOT).trim()
        if (!isBrowserActionPrompt(lower)) return false
        return lower.contains("browser") || BARE_DOMAIN_OPEN_REGEX.containsMatchIn(lower)
    }

    fun stripBrowserCommandBoilerplate(prompt: String): String {
        return prompt
            .replace(Regex("""\b(?:please|pls|plz|can\s+you|could\s+you|just|now)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:open|visit|go\s+to|load|use)\s+(?:https?://)?(?:www\.)?google\.[a-z.]+\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:open|use|do(?:\s+it)?|search(?:\s+it)?|check(?:\s+it)?|look(?:\s+it)?\s+up|find(?:\s+it)?|u\s+do|you\s+do)\s+(?:in|on|with|using)?\s*(?:your|ur|the|built-in|in-app)?\s*browser\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:in|on|with|using)\s+(?:your|ur|the|built-in|in-app)?\s*browser\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:your|ur)\s+browser\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:on|in)\s+google(?:\.com)?\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:and\s+)?(?:search|google|browse|look\s+up|find|check)\s+(?:for\s+)?(?:it|this|that|them|about\s+it)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:u|you)\s+do(?:\s+it)?\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:search|browse|google|open|find|check|for\s+me|online|the\s+web)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\b(?:and|it|this|that|me|for|about|in|on)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""[?.!,]+"""), " ")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    fun resolveEffectiveSearchQuery(prompt: String, recentHistory: List<ChatMessage>): String {
        val raw = prompt.trim()

        if (isBrowserActionPrompt(raw)) {
            val explicitSubject = stripBrowserCommandBoilerplate(raw)
            if (explicitSubject.count { it.isLetterOrDigit() } >= 3) {
                return explicitSubject
            }
            val priorTopic = recentHistory.asReversed()
                .firstOrNull { msg ->
                    msg.role == "user" &&
                        msg.content.trim().count { c -> c.isLetterOrDigit() } >= 4 &&
                        !isBrowserActionPrompt(msg.content) &&
                        !isEllipticalFollowUp(msg.content)
                }
                ?.content
                ?.trim()
                .orEmpty()
            if (priorTopic.isNotBlank()) return priorTopic

            // Fallback: extract a quoted entity (e.g. "Italio's Pizza") from the latest assistant turn
            val quotedFromAssistant = recentHistory.asReversed()
                .firstOrNull { it.role == "assistant" && it.content.isNotBlank() }
                ?.let { msg ->
                    val text = msg.activeBranch()?.content ?: msg.content
                    Regex("\"([^\"]{3,60})\"").findAll(text)
                        .map { it.groupValues[1].trim() }
                        .firstOrNull { cand ->
                            val low = cand.lowercase(Locale.ROOT)
                            !low.contains("google.com") && !low.startsWith("http")
                        }
                }
            if (!quotedFromAssistant.isNullOrBlank()) return quotedFromAssistant
            return raw
        }

        val letterCount = raw.count { it.isLetterOrDigit() }
        val stripped = raw
            .replace(Regex("^(deep research|research|search|find|lookup|locate|tell me|show me)\\s*", RegexOption.IGNORE_CASE), "")
            .trim()
        val strippedLetters = stripped.count { it.isLetterOrDigit() }

        // Recover concrete topic from the most recent meaningful user turn
        val lastUserTopic = findMostRecentConcreteUserTopic(recentHistory)

        // Location-correction follow-up (e.g. "my location bro", "at my location", "here", "near me")
        // Re-runs the previous weather or local place intent anchored to the user's real device location!
        if (isLocationCorrectionFollowUp(raw) && recentHistory.isNotEmpty()) {
            val lastAssistantText = recentHistory.asReversed()
                .firstOrNull { it.role == "assistant" }
                ?.let { it.activeBranch()?.content ?: it.content }
                ?.lowercase(Locale.ROOT)
                .orEmpty()
            val priorWasWeather = (lastUserTopic.isNotBlank() && isWeatherQuery(lastUserTopic)) ||
                lastAssistantText.contains("weather in ") ||
                lastAssistantText.contains("3-day forecast") ||
                lastAssistantText.contains("open-meteo live weather")
            if (priorWasWeather) {
                return "live weather at my location"
            }
            if (lastUserTopic.isNotBlank() && isTrueLocalPlaceQuery(lastUserTopic)) {
                val strippedOldCity = lastUserTopic
                    .replace(Regex("""\b(?:in|at|near|around|for)\s+[a-z][a-z\s'\-,]{1,36}$""", RegexOption.IGNORE_CASE), "")
                    .trim()
                    .ifBlank { lastUserTopic }
                return "$strippedOldCity near me".replace(Regex("""\s{2,}"""), " ").trim()
            }
            if (lastUserTopic.isNotBlank()) {
                return "$lastUserTopic at my location"
            }
        }

        // Fuse pronoun-based factual follow-ups (e.g. "when was he born?" after "Who is Elon Musk?")
        if (lastUserTopic.isNotBlank() &&
            !isEllipticalFollowUp(raw) &&
            hasUnresolvedReferencePronoun(raw) &&
            raw.length <= 120
        ) {
            val cleanTopic = extractCleanEntitySubject(lastUserTopic)
            if (cleanTopic.isNotBlank() && !raw.contains(cleanTopic, ignoreCase = true)) {
                return "$cleanTopic — $raw"
            }
        }

        if (letterCount >= 2 && strippedLetters >= 2 && !isEllipticalFollowUp(raw)) {
            return raw
        }

        if (lastUserTopic.isBlank()) return raw

        return if (strippedLetters < 2) {
            lastUserTopic
        } else {
            "$lastUserTopic ($raw)"
        }
    }

    private fun findMostRecentConcreteUserTopic(recentHistory: List<ChatMessage>): String {
        return recentHistory.asReversed()
            .firstOrNull { msg ->
                msg.role == "user" &&
                    msg.content.trim().count { c -> c.isLetterOrDigit() } >= 4 &&
                    !isBrowserActionPrompt(msg.content) &&
                    !isEllipticalFollowUp(msg.content) &&
                    !hasUnresolvedReferencePronoun(msg.content)
            }
            ?.content
            ?.trim()
            ?: recentHistory.asReversed()
                .firstOrNull { msg ->
                    msg.role == "user" &&
                        msg.content.trim().count { c -> c.isLetterOrDigit() } >= 4 &&
                        !isBrowserActionPrompt(msg.content) &&
                        !isEllipticalFollowUp(msg.content)
                }
                ?.content
                ?.trim()
                .orEmpty()
    }

    private fun extractCleanEntitySubject(topic: String): String {
        val cleaned = stripHinglishQuestionBoilerplate(topic)
            .replace(Regex("""^(?:tell\s+me\s+(?:about\s+)?|what\s+(?:is|are|was|were)\s+(?:a\s+|an\s+|the\s+)?|who\s+(?:is|was|are)\s+|where\s+(?:is|are)\s+|explain\s+(?:about\s+)?|give\s+me\s+(?:details|info|information)\s+(?:about|on)\s+)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[?.!]+$"""), "")
            .trim()
        return cleaned.take(64).ifBlank { topic.take(64) }
    }

    fun analyzePrompt(
        userPrompt: String,
        toolMode: OxyToolMode,
        recentHistory: List<ChatMessage> = emptyList(),
        usePatchMode: Boolean = false
    ): PromptAnalysis {
        val normalized = normalizeUserPrompt(userPrompt)
        val lower = expandShorthandForUnderstanding(normalized.lowercase(Locale.ROOT))
        val effectiveSearch = resolveEffectiveSearchQuery(normalized, recentHistory)

        val pendingCodeOffer = OxyGeminiSideBrain.hasPendingCodeOfferInHistory(recentHistory)
        val isBuildAuth = OxyGeminiSideBrain.isBuildAuthorizationReply(normalized)

        if (OxyDiffPatchEngine.isSimpleGreetingOrAck(lower) && !pendingCodeOffer && !isBuildAuth) {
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
        val styleDirective = extractStyleAndLanguageConstraints(normalized, lower)

        // Check if elliptical follow-up inherits local search from previous user turn
        val isLocal = isTrueLocalPlaceQuery(lower) ||
            (isEllipticalFollowUp(normalized) && effectiveSearch != normalized && isTrueLocalPlaceQuery(effectiveSearch))

        val scrubbedForCode = NON_CODE_WORDS.fold(lower) { acc, term -> acc.replace(term, " ") }
        val isDeclineOrThanks = Regex(
            """^(?:thanks|thank\s+you|thx|ty|bye|goodbye|no|nope|nah|no\s+thanks|cancel|stop|never\s*mind|nvm)[!.\s]*$""",
            RegexOption.IGNORE_CASE
        ).matches(normalized)

        val intent = when {
            usePatchMode -> OxyTaskIntent.PATCH_FIX
            isLocal -> OxyTaskIntent.LOCAL_SEARCH
            isTranslationPrompt(lower) -> OxyTaskIntent.TRANSLATION
            verifiedCalc != null || isMathOrLogicPrompt(lower) -> OxyTaskIntent.MATH_LOGIC
            isSummarizationPrompt(lower) -> OxyTaskIntent.SUMMARIZATION
            isWritingOrGrammarPrompt(lower) -> OxyTaskIntent.WRITING_EDITING
            isDebuggingPrompt(lower) -> OxyTaskIntent.DEBUGGING
            isCodingPrompt(scrubbedForCode) || isBuildAuth ||
                (pendingCodeOffer && !isDeclineOrThanks && !OxyGeminiSideBrain.isIdentityQuestion(normalized)) -> OxyTaskIntent.CODING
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
            styleAndLanguageDirective = styleDirective,
            suppressesCodePersona = suppressesCodePersona,
            recommendedMaxTemperature = recommendedMaxTemp
        )
    }

    fun normalizeUserPrompt(raw: String): String {
        return raw.trim().replace(Regex("[ \\t]+"), " ")
    }

    /**
     * Extracts explicit user formatting, length, difficulty, and output-language instructions
     * so small 1B–3B offline models reliably obey constraints like "in 3 bullets", "in a table",
     * "ELI5", "step by step", "in Hindi", or "in Hinglish".
     */
    fun extractStyleAndLanguageConstraints(rawPrompt: String, expandedLower: String = expandShorthandForUnderstanding(rawPrompt.lowercase(Locale.ROOT))): String? {
        val directives = mutableListOf<String>()

        // 1. Output language constraints
        val asksHinglish = containsAnyWordOrPhrase(
            expandedLower,
            listOf("in hinglish", "hinglish me", "hinglish mein", "hinglish mai", "use hinglish", "reply in hinglish")
        )
        val asksHindi = !asksHinglish && containsAnyWordOrPhrase(
            expandedLower,
            listOf("in hindi", "hindi me", "hindi mein", "hindi mai", "reply in hindi", "answer in hindi")
        )
        val asksGujarati = containsAnyWordOrPhrase(
            expandedLower,
            listOf("in gujarati", "gujarati me", "gujarati mein", "reply in gujarati")
        )
        val asksEnglish = containsAnyWordOrPhrase(
            expandedLower,
            listOf("in english", "english me", "english mein", "reply in english", "answer in english")
        )
        val naturalHinglishInput = !asksEnglish && !asksHindi && !asksGujarati && containsAnyWordOrPhrase(
            expandedLower,
            listOf("kya hai", "kya hota hai", "kya hoti hai", "batao", "samjhao", "kaise kare", "kaise hota", "kaun hai", "kyu", "kyunki", "kitna hai")
        )

        when {
            asksHinglish -> directives.add("Reply in natural Hinglish (Hindi written in English/Latin letters).")
            asksHindi -> directives.add("Reply clearly in Hindi.")
            asksGujarati -> directives.add("Reply clearly in Gujarati.")
            asksEnglish -> directives.add("Reply clearly in English.")
            naturalHinglishInput -> directives.add("Reply in clear, natural Hinglish matching the user's language.")
        }

        // 2. Explicit count / bullet / table / structured format constraints
        val bulletCountMatch = Regex("""\b(?:in\s+)?(\d{1,2})\s+(?:short\s+|key\s+|main\s+|quick\s+)?(?:bullet\s*points?|bullets?|points?|tips?|reasons?|steps?|examples?|ideas?)\b""")
            .find(expandedLower)
        if (bulletCountMatch != null) {
            val count = bulletCountMatch.groupValues[1].toIntOrNull()?.coerceIn(1, 15)
            if (count != null) {
                directives.add("Output exactly $count clear, concise points.")
            }
        } else if (containsAnyWordOrPhrase(expandedLower, listOf("json only", "only json", "valid json", "in json", "as json", "json format"))) {
            directives.add("Output ONLY valid JSON with no surrounding prose.")
        } else if (containsAnyWordOrPhrase(expandedLower, listOf("in csv", "csv format", "as csv"))) {
            directives.add("Output valid CSV format cleanly.")
        } else if (containsAnyWordOrPhrase(expandedLower, listOf("in yaml", "yaml format", "as yaml"))) {
            directives.add("Output valid YAML format cleanly.")
        } else if (containsAnyWordOrPhrase(expandedLower, listOf("pros and cons", "advantages and disadvantages"))) {
            directives.add("Structure clearly into Pros and Cons sections.")
        } else if (containsAnyWordOrPhrase(expandedLower, listOf("in a table", "table format", "tabular", "markdown table", "comparison table"))) {
            directives.add("Present the information in a clean Markdown table.")
        } else if (containsAnyWordOrPhrase(expandedLower, listOf("step by step", "step-by-step", "steps to", "numbered steps"))) {
            directives.add("Format the answer as clear numbered steps.")
        }

        // 3. Length, word-budget & simplicity constraints
        val maxWordsMatch = Regex("""\b(?:under|max|maximum|within|less\s+than|in)\s+(\d{2,3})\s+words\b""")
            .find(expandedLower)
        val exactSentencesMatch = Regex("""\b(?:in\s+)?(\d)\s+(?:short\s+)?sentences?\b""")
            .find(expandedLower)
        if (containsAnyWordOrPhrase(expandedLower, listOf("one line", "1 line", "one sentence", "1 sentence", "single sentence", "very short", "short answer", "short me", "short mein"))) {
            directives.add("Keep the entire response ultra-short (1–2 crisp sentences max).")
        } else if (exactSentencesMatch != null) {
            val count = exactSentencesMatch.groupValues[1].toIntOrNull()?.coerceIn(1, 8)
            if (count != null) directives.add("Write strictly in $count clear sentence(s).")
        } else if (maxWordsMatch != null) {
            val words = maxWordsMatch.groupValues[1].toIntOrNull()?.coerceIn(15, 500)
            if (words != null) directives.add("Keep the entire response strictly under $words words.")
        } else if (containsAnyWordOrPhrase(expandedLower, listOf("eli5", "like i'm 5", "like im 5", "like a 5 year old", "simple words", "easy words", "for beginners", "beginner friendly", "as if i am a beginner"))) {
            directives.add("Explain in very simple, beginner-friendly words using a relatable everyday analogy.")
        }

        // 4. Hard negative & output-purity constraints
        if (containsAnyWordOrPhrase(expandedLower, listOf("no emojis", "without emojis", "don't use emojis", "dont use emojis", "no emoji"))) {
            directives.add("NEVER use emojis.")
        }
        if (containsAnyWordOrPhrase(expandedLower, listOf("code only", "only code", "no explanation", "without explanation", "just the code", "only the code"))) {
            directives.add("Output ONLY the code block with zero surrounding explanation.")
        } else if (containsAnyWordOrPhrase(expandedLower, listOf("just the answer", "direct answer only", "answer only", "no fluff", "no filler"))) {
            directives.add("Give ONLY the direct answer with zero preamble or filler.")
        }
        if (containsAnyWordOrPhrase(expandedLower, listOf("no markdown", "plain text only", "without markdown"))) {
            directives.add("Use plain text only with no Markdown formatting.")
        }
        if (containsAnyWordOrPhrase(expandedLower, listOf("formal tone", "professional tone", "keep it formal"))) {
            directives.add("Use a crisp, formal professional tone.")
        } else if (containsAnyWordOrPhrase(expandedLower, listOf("casual tone", "friendly tone", "keep it casual"))) {
            directives.add("Use a warm, casual conversational tone.")
        }

        // 5. Multi-part question reminder
        val questionMarkCount = rawPrompt.count { it == '?' }
        val hasNumberedParts = Regex("""(?:^|\s)1[.)]\s+.+\s2[.)]\s+""").containsMatchIn(rawPrompt)
        if (questionMarkCount >= 2 || hasNumberedParts) {
            directives.add("Answer every part of the user's question clearly in order.")
        }

        return directives.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    private fun buildFollowUpHintIfNeeded(prompt: String, recentHistory: List<ChatMessage>): String? {
        if (recentHistory.isEmpty()) return null
        val isElliptical = isEllipticalFollowUp(prompt)
        val hasPronoun = hasUnresolvedReferencePronoun(prompt)
        if (!isElliptical && !hasPronoun) return null

        val lastConcreteUser = findMostRecentConcreteUserTopic(recentHistory)
        if (lastConcreteUser.isBlank()) return null

        return if (isElliptical) {
            "Follow-up to user's previous request: \"${lastConcreteUser.take(180)}\""
        } else {
            val subject = extractCleanEntitySubject(lastConcreteUser)
            "Active conversation topic from earlier turn: \"${lastConcreteUser.take(160)}\" (subject: $subject). Resolve pronouns like it/this/that/he/she/them to this topic."
        }
    }

    private fun isTranslationPrompt(lower: String): Boolean {
        // Explicit translation keywords always indicate translation
        if (containsAnyWordOrPhrase(
                lower,
                listOf(
                    "translate", "translation", "anuvad", "meaning in hindi", "meaning in english",
                    "meaning in gujarati", "hindi meaning", "english meaning", "how do you say",
                    "how to say", "convert to hindi", "convert into hindi", "convert to english",
                    "convert into english", "convert to gujarati", "convert to spanish", "convert to french"
                )
            )
        ) {
            return true
        }

        // Phrases like "in hindi" / "in hinglish" are ONLY translation when the user is NOT asking
        // to explain, answer, summarize, write, compare, or code in that language.
        val hasTargetLanguagePhrase = containsAnyWordOrPhrase(
            lower,
            listOf(
                "to hindi", "into hindi", "in hindi", "to english", "into english", "in english",
                "to gujarati", "into gujarati", "in gujarati", "to spanish", "into spanish", "in spanish",
                "to french", "into french", "in french", "hindi mein", "english mein"
            )
        )
        if (!hasTargetLanguagePhrase) return false

        val isContentGenerationOrQa = containsAnyWordOrPhrase(
            lower,
            listOf(
                "explain", "what is", "what are", "who is", "who was", "why is", "why does", "why do",
                "how does", "how do", "how to", "tell me", "batao", "samjhao", "summarize", "summary",
                "write", "essay", "story", "poem", "email", "letter", "caption", "ideas", "compare",
                "difference between", "pros and cons", "list", "tips", "steps", "history of",
                "kya hai", "kya hota hai", "kaun hai", "answer", "reply", "code", "program"
            )
        )
        if (isContentGenerationOrQa) return false

        // Short standalone conversion like "good morning in hindi" or "namaste to english"
        val wordCount = lower.split(Regex("\\s+")).count { it.isNotBlank() }
        return wordCount <= 8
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
                "hook for", "mail likh", "letter likh", "message likh"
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

    internal fun isCodingPrompt(scrubbedLower: String): Boolean {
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

    // --- DETERMINISTIC OFFLINE SCIENTIFIC, FINANCIAL, BASE, DATE & UNIT PRE-SOLVER ---

    fun tryEvaluateOfflineCalculation(prompt: String): String? {
        val trimmed = prompt.trim()
        if (trimmed.length > 200) return null

        // 0a. Loan / EMI Calculator (e.g. "emi for 500000 at 8.5% for 5 years", "loan 100000 10% 24 months")
        evaluateLoanEmi(trimmed)?.let { return it }

        // 0b. Compound / Simple Interest (e.g. "compound interest on 10000 at 8% for 5 years")
        evaluateInterestQuery(trimmed)?.let { return it }

        // 0c. BMI Calculator (e.g. "bmi for 70 kg 175 cm", "bmi 68kg 1.72m")
        evaluateBmiQuery(trimmed)?.let { return it }

        // 0d. Number Base Conversions (binary / hex / octal / decimal)
        evaluateBaseConversion(trimmed)?.let { return it }

        // 0e. Date difference (e.g. "days between 2026-01-01 and 2026-12-31")
        evaluateDateDifference(trimmed)?.let { return it }

        // 1. Unit conversions (e.g. "convert 5 km to miles", "37 C to F", "70 kg in lbs")
        evaluateUnitConversion(trimmed)?.let { return it }

        // 1b. Square root / Cube root queries (e.g. "sqrt(144)", "square root of 256", "cube root of 27")
        val sqrtRegex = Regex("""(?:sqrt\s*\(?\s*|square\s+root\s+of\s+)(-?\d+(?:\.\d+)?)\)?""", RegexOption.IGNORE_CASE)
        sqrtRegex.find(trimmed)?.let { m ->
            val num = m.groupValues[1].toDoubleOrNull()
            if (num != null && num >= 0.0) {
                val res = kotlin.math.sqrt(num)
                return "Verified calculation: sqrt(${formatNumber(num)}) = ${formatNumber(res)}"
            }
        }
        val cbrtRegex = Regex("""(?:cbrt\s*\(?\s*|cube\s+root\s+of\s+)(-?\d+(?:\.\d+)?)\)?""", RegexOption.IGNORE_CASE)
        cbrtRegex.find(trimmed)?.let { m ->
            val num = m.groupValues[1].toDoubleOrNull()
            if (num != null) {
                val res = Math.cbrt(num)
                return "Verified calculation: cbrt(${formatNumber(num)}) = ${formatNumber(res)}"
            }
        }

        // 1c. Factorial queries (e.g. "factorial of 6", "7!")
        val factRegex = Regex("""(?:factorial\s+of\s+(\d{1,2})\b|\b(\d{1,2})!(?!\s*=))""", RegexOption.IGNORE_CASE)
        factRegex.find(trimmed)?.let { m ->
            val n = (m.groupValues[1].ifBlank { m.groupValues[2] }).toIntOrNull()
            if (n != null && n in 0..20) {
                val res = computeFactorial(n)
                return "Verified calculation: ${n}! = $res"
            }
        }

        // 1d. Discount queries (e.g. "20% off 1500", "15 percent discount on 2000")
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

        // 1e. GST / Tax / Tip additions (e.g. "18% gst on 1000", "10% tip on 850")
        val taxRegex = Regex(
            """(\d+(?:\.\d+)?)\s*(?:%|percent)\s+(gst|tax|vat|tip)\s+(?:on|of|for)\s+(\d+(?:\.\d+)?)""",
            RegexOption.IGNORE_CASE
        )
        taxRegex.find(trimmed)?.let { m ->
            val pct = m.groupValues[1].toDoubleOrNull()
            val label = m.groupValues[2].uppercase(Locale.ROOT)
            val base = m.groupValues[3].toDoubleOrNull()
            if (pct != null && base != null) {
                val added = (pct / 100.0) * base
                val total = base + added
                return "Verified calculation: ${formatNumber(base)} + ${formatNumber(pct)}% $label (${formatNumber(added)}) = ${formatNumber(total)}"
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

        // 2b. Scientific function expressions (e.g. "sin(30)", "log(1000) + cos(60)", "2 * pi * 7")
        val sciCandidate = trimmed
            .replace(Regex("""^(?:what(?:'s|\s+is)?\s+|calculate\s+|compute\s+|evaluate\s+|solve\s+)""", RegexOption.IGNORE_CASE), "")
            .trimEnd('?', '.', '!', ' ')
            .trim()
        if (Regex("""(?i)\b(?:sin|cos|tan|sqrt|cbrt|log|ln|abs|pi)\b""").containsMatchIn(sciCandidate) &&
            Regex("""^[0-9a-zA-Z\s+\-*/×÷^().π!]+$""").matches(sciCandidate)
        ) {
            val normalizedSci = sciCandidate.replace('×', '*').replace('÷', '/').replace("π", "pi")
            val evaluated = runCatching { evaluateArithmeticExpression(normalizedSci) }.getOrNull()
            if (evaluated != null && evaluated.isFinite()) {
                return "Verified calculation: $sciCandidate = ${formatNumber(evaluated)}"
            }
        }

        // 3. Direct arithmetic expressions (e.g. "25 * 14", "what is (120 + 45) / 3?", "2^10")
        val exprRegex = Regex("""(?:^|[^a-zA-Z0-9_])([(\s]*-?\d+(?:\.\d+)?(?:\s*[+\-*/×÷^%]\s*[(\s]*-?\d+(?:\.\d+)?[\s)]*)+)""")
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

    private fun computeFactorial(n: Int): Long {
        var acc = 1L
        for (i in 2..n) acc *= i.toLong()
        return acc
    }

    private fun evaluateLoanEmi(prompt: String): String? {
        val lower = prompt.lowercase(Locale.ROOT)
        if (!containsAnyWordOrPhrase(lower, listOf("emi", "loan emi", "monthly emi", "home loan", "car loan"))) {
            return null
        }
        val regex = Regex(
            """(\d+(?:,\d{3})*(?:\.\d+)?)\s*(?:rs|inr|₹|\$|usd)?\s*(?:at|@|for|interest)?\s*(\d+(?:\.\d+)?)\s*%\s*(?:for|in|over)?\s*(\d+(?:\.\d+)?)\s*(years?|yrs?|months?|mos?)\b""",
            RegexOption.IGNORE_CASE
        )
        val m = regex.find(prompt) ?: return null
        val principal = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val annualRate = m.groupValues[2].toDoubleOrNull() ?: return null
        val tenureVal = m.groupValues[3].toDoubleOrNull() ?: return null
        val unit = m.groupValues[4].lowercase(Locale.ROOT)
        val months = if (unit.startsWith("y")) (tenureVal * 12.0).roundToLong().toInt() else tenureVal.roundToLong().toInt()
        if (principal <= 0.0 || annualRate < 0.0 || months <= 0 || months > 600) return null

        val monthlyRate = annualRate / 12.0 / 100.0
        val emi = if (monthlyRate == 0.0) {
            principal / months
        } else {
            val factor = (1.0 + monthlyRate).pow(months.toDouble())
            principal * monthlyRate * factor / (factor - 1.0)
        }
        val totalPayable = emi * months
        val totalInterest = totalPayable - principal
        return "Verified calculation: Monthly EMI for ${formatNumber(principal)} at ${formatNumber(annualRate)}% ($months mo) = ${String.format(Locale.US, "%,.2f", emi)}/month (Total interest: ${String.format(Locale.US, "%,.2f", totalInterest)}, Total payable: ${String.format(Locale.US, "%,.2f", totalPayable)})"
    }

    private fun evaluateInterestQuery(prompt: String): String? {
        val lower = prompt.lowercase(Locale.ROOT)
        val isCompound = lower.contains("compound interest")
        val isSimple = lower.contains("simple interest")
        if (!isCompound && !isSimple) return null

        val regex = Regex(
            """(\d+(?:,\d{3})*(?:\.\d+)?)\s*(?:rs|inr|₹|\$|usd)?\s*(?:at|@)\s*(\d+(?:\.\d+)?)\s*%\s*(?:for|over)\s*(\d+(?:\.\d+)?)\s*(years?|yrs?)\b""",
            RegexOption.IGNORE_CASE
        )
        val m = regex.find(prompt) ?: return null
        val principal = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val rate = m.groupValues[2].toDoubleOrNull() ?: return null
        val years = m.groupValues[3].toDoubleOrNull() ?: return null
        if (principal <= 0.0 || rate < 0.0 || years <= 0.0 || years > 100.0) return null

        return if (isCompound) {
            val amount = principal * (1.0 + rate / 100.0).pow(years)
            val interest = amount - principal
            "Verified calculation: Compound interest on ${formatNumber(principal)} at ${formatNumber(rate)}% for ${formatNumber(years)} yr = ${String.format(Locale.US, "%,.2f", interest)} (Final amount: ${String.format(Locale.US, "%,.2f", amount)})"
        } else {
            val interest = (principal * rate * years) / 100.0
            val amount = principal + interest
            "Verified calculation: Simple interest on ${formatNumber(principal)} at ${formatNumber(rate)}% for ${formatNumber(years)} yr = ${String.format(Locale.US, "%,.2f", interest)} (Final amount: ${String.format(Locale.US, "%,.2f", amount)})"
        }
    }

    private fun evaluateBmiQuery(prompt: String): String? {
        if (!containsWord(prompt.lowercase(Locale.ROOT), "bmi")) return null
        val weightMatch = Regex("""(\d+(?:\.\d+)?)\s*(kg|kilograms?|lbs?|pounds?)\b""", RegexOption.IGNORE_CASE).find(prompt)
            ?: return null
        val heightMatch = Regex("""(\d+(?:\.\d+)?)\s*(cm|centimeters?|m|meters?|metres?)\b""", RegexOption.IGNORE_CASE).find(prompt)
            ?: return null
        val rawW = weightMatch.groupValues[1].toDoubleOrNull() ?: return null
        val rawH = heightMatch.groupValues[1].toDoubleOrNull() ?: return null
        val weightKg = if (weightMatch.groupValues[2].lowercase(Locale.ROOT).startsWith("l") || weightMatch.groupValues[2].lowercase(Locale.ROOT).startsWith("p")) {
            rawW * 0.45359237
        } else rawW
        val heightM = if (heightMatch.groupValues[2].lowercase(Locale.ROOT).startsWith("c")) rawH / 100.0 else rawH
        if (weightKg <= 10.0 || heightM <= 0.5 || heightM > 2.6) return null

        val bmi = weightKg / (heightM * heightM)
        val category = when {
            bmi < 18.5 -> "Underweight"
            bmi < 25.0 -> "Normal weight"
            bmi < 30.0 -> "Overweight"
            else -> "Obese"
        }
        return "Verified calculation: BMI (${formatNumber(weightKg)} kg, ${formatNumber(heightM)} m) = ${String.format(Locale.US, "%.1f", bmi)} ($category)"
    }

    private fun evaluateBaseConversion(prompt: String): String? {
        val lower = prompt.lowercase(Locale.ROOT).trim()
        // Decimal to binary / hex / octal: "255 to binary", "convert 42 in hex", "binary of 42"
        val decToTarget = Regex("""(?:convert\s+)?(\d{1,12})\s+(?:to|in|into)\s+(binary|hex|hexadecimal|octal)\b""", RegexOption.IGNORE_CASE).find(lower)
            ?: Regex("""\b(binary|hex|hexadecimal|octal)\s+(?:of|for)\s+(\d{1,12})\b""", RegexOption.IGNORE_CASE).find(lower)
        if (decToTarget != null) {
            val isPrefixForm = decToTarget.groupValues[1].first().isLetter()
            val numStr = if (isPrefixForm) decToTarget.groupValues[2] else decToTarget.groupValues[1]
            val target = (if (isPrefixForm) decToTarget.groupValues[1] else decToTarget.groupValues[2]).lowercase(Locale.ROOT)
            val value = numStr.toLongOrNull() ?: return null
            return when {
                target.startsWith("bin") -> "Verified conversion: $value (decimal) = ${value.toString(2)} (binary)"
                target.startsWith("hex") -> "Verified conversion: $value (decimal) = 0x${value.toString(16).uppercase(Locale.ROOT)} (hex)"
                target.startsWith("oct") -> "Verified conversion: $value (decimal) = ${value.toString(8)} (octal)"
                else -> null
            }
        }

        // Binary to decimal: "101010 binary to decimal" or "binary 101010 to decimal"
        val binToDec = Regex("""(?:binary\s+([01]{2,32})|([01]{2,32})\s+binary)\s+(?:to|in|into)\s+decimal\b""", RegexOption.IGNORE_CASE).find(lower)
        if (binToDec != null) {
            val bits = binToDec.groupValues[1].ifBlank { binToDec.groupValues[2] }
            val value = bits.toLongOrNull(2) ?: return null
            return "Verified conversion: $bits (binary) = $value (decimal)"
        }

        // Hex to decimal: "0xFF to decimal" or "hex FF to decimal"
        val hexToDec = Regex("""(?:0x([0-9a-f]{1,12})|hex\s+([0-9a-f]{1,12}))\s+(?:to|in|into)\s+decimal\b""", RegexOption.IGNORE_CASE).find(lower)
        if (hexToDec != null) {
            val hex = hexToDec.groupValues[1].ifBlank { hexToDec.groupValues[2] }
            val value = hex.toLongOrNull(16) ?: return null
            return "Verified conversion: 0x${hex.uppercase(Locale.ROOT)} (hex) = $value (decimal)"
        }
        return null
    }

    private fun evaluateDateDifference(prompt: String): String? {
        val m = Regex(
            """days\s+between\s+(\d{4}-\d{2}-\d{2})\s+and\s+(\d{4}-\d{2}-\d{2})""",
            RegexOption.IGNORE_CASE
        ).find(prompt) ?: return null
        return runCatching {
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
            val d1 = sdf.parse(m.groupValues[1]) ?: return null
            val d2 = sdf.parse(m.groupValues[2]) ?: return null
            val diffDays = abs((d2.time - d1.time) / (1000L * 60L * 60L * 24L))
            val weeks = diffDays / 7L
            val remDays = diffDays % 7L
            "Verified calculation: Days between ${m.groupValues[1]} and ${m.groupValues[2]} = $diffDays days ($weeks weeks, $remDays days)"
        }.getOrNull()
    }

    private fun evaluateUnitConversion(prompt: String): String? {
        val convRegex = Regex(
            """(-?\d+(?:\.\d+)?)\s*(km/h|kph|kmph|mph|knots?|km|kilometers?|kilometres?|miles?|mi|yards?|yd|mm|millimeters?|millimetres?|m|meters?|metres?|ft|feet|cm|inches?|in|kg|kilograms?|lbs?|pounds?|g|grams?|oz|ounces?|liters?|litres?|l|ml|gallons?|gal|c|celsius|°c|f|fahrenheit|°f|kelvin|k|tb|gb|mb|kb|bytes?|b|days?|weeks?|hours?|hrs?|minutes?|mins?|seconds?|secs?|s|acres?|sqft|sqm|psi|bar)\s+(?:to|in|into|=)\s+(km/h|kph|kmph|mph|knots?|km|kilometers?|kilometres?|miles?|mi|yards?|yd|mm|millimeters?|millimetres?|m|meters?|metres?|ft|feet|cm|inches?|in|kg|kilograms?|lbs?|pounds?|g|grams?|oz|ounces?|liters?|litres?|l|ml|gallons?|gal|c|celsius|°c|f|fahrenheit|°f|kelvin|k|tb|gb|mb|kb|bytes?|b|days?|weeks?|hours?|hrs?|minutes?|mins?|seconds?|secs?|s|acres?|sqft|sqm|psi|bar)\b""",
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
            "knot" to "km/h" -> value * 1.852
            "km/h" to "knot" -> value / 1.852
            "km" to "m" -> value * 1000.0
            "m" to "km" -> value / 1000.0
            "m" to "cm" -> value * 100.0
            "cm" to "m" -> value / 100.0
            "cm" to "mm" -> value * 10.0
            "mm" to "cm" -> value / 10.0
            "m" to "ft" -> value * 3.28084
            "ft" to "m" -> value * 0.3048
            "yd" to "m" -> value * 0.9144
            "m" to "yd" -> value / 0.9144
            "cm" to "in" -> value / 2.54
            "in" to "cm" -> value * 2.54
            "ft" to "in" -> value * 12.0
            "in" to "ft" -> value / 12.0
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
            "c" to "k" -> value + 273.15
            "k" to "c" -> value - 273.15
            "f" to "k" -> ((value - 32.0) * 5.0 / 9.0) + 273.15
            "k" to "f" -> ((value - 273.15) * 9.0 / 5.0) + 32.0
            "tb" to "gb" -> value * 1024.0
            "gb" to "tb" -> value / 1024.0
            "gb" to "mb" -> value * 1024.0
            "mb" to "gb" -> value / 1024.0
            "mb" to "kb" -> value * 1024.0
            "kb" to "mb" -> value / 1024.0
            "kb" to "byte" -> value * 1024.0
            "byte" to "kb" -> value / 1024.0
            "week" to "day" -> value * 7.0
            "day" to "week" -> value / 7.0
            "day" to "hr" -> value * 24.0
            "hr" to "day" -> value / 24.0
            "hr" to "min" -> value * 60.0
            "min" to "hr" -> value / 60.0
            "min" to "sec" -> value * 60.0
            "sec" to "min" -> value / 60.0
            "hr" to "sec" -> value * 3600.0
            "sec" to "hr" -> value / 3600.0
            "acre" to "sqft" -> value * 43560.0
            "sqft" to "acre" -> value / 43560.0
            "sqm" to "sqft" -> value * 10.7639104
            "sqft" to "sqm" -> value / 10.7639104
            "psi" to "bar" -> value * 0.0689476
            "bar" to "psi" -> value / 0.0689476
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
            "knot", "knots" -> "knot"
            "km", "kilometer", "kilometers", "kilometre", "kilometres" -> "km"
            "mi", "mile", "miles" -> "mi"
            "yd", "yard", "yards" -> "yd"
            "mm", "millimeter", "millimeters", "millimetre", "millimetres" -> "mm"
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
            "k", "kelvin" -> "k"
            "tb" -> "tb"
            "gb" -> "gb"
            "mb" -> "mb"
            "kb" -> "kb"
            "b", "byte", "bytes" -> "byte"
            "week", "weeks" -> "week"
            "day", "days" -> "day"
            "hour", "hours", "hr", "hrs" -> "hr"
            "minute", "minutes", "min", "mins" -> "min"
            "second", "seconds", "sec", "secs", "s" -> "sec"
            "acre", "acres" -> "acre"
            "sqft" -> "sqft"
            "sqm" -> "sqm"
            "psi" -> "psi"
            "bar" -> "bar"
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
     * Recursive-descent scientific arithmetic parser supporting +, -, *, /, %, ^, factorial (!),
     * unary +/-, parentheses, constants (pi, e), and functions (sin/cos/tan in degrees, sqrt, cbrt, log, ln, abs).
     */
    internal fun evaluateArithmeticExpression(expr: String): Double {
        return ArithmeticParser(expr.replace(" ", "").lowercase(Locale.ROOT)).parse()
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
                    '%' -> {
                        pos++
                        val divisor = parsePower()
                        if (divisor == 0.0) throw ArithmeticException("Modulo by zero")
                        left %= divisor
                    }
                    else -> return left
                }
            }
        }

        private fun parsePower(): Double {
            val base = parsePostfix()
            return if (peek() == '^') {
                pos++
                base.pow(parsePower())
            } else {
                base
            }
        }

        private fun parsePostfix(): Double {
            var value = parseFactor()
            while (peek() == '!') {
                pos++
                val n = value.roundToLong().toInt()
                if (value < 0 || abs(value - n.toDouble()) > 1e-6 || n > 20) {
                    throw IllegalArgumentException("Invalid factorial operand")
                }
                var acc = 1.0
                for (i in 2..n) acc *= i.toDouble()
                value = acc
            }
            return value
        }

        private fun parseFactor(): Double {
            return when {
                peek() == '+' -> { pos++; parseFactor() }
                peek() == '-' -> { pos++; -parseFactor() }
                peek() == '(' -> {
                    pos++
                    val value = parseExpression()
                    if (peek() != ')') throw IllegalArgumentException("Unclosed parenthesis")
                    pos++
                    value
                }
                peek().isLetter() -> {
                    val start = pos
                    while (peek().isLetter()) pos++
                    val ident = s.substring(start, pos)
                    when (ident) {
                        "pi" -> Math.PI
                        "e" -> Math.E
                        else -> {
                            val arg = if (peek() == '(') {
                                pos++
                                val inner = parseExpression()
                                if (peek() != ')') throw IllegalArgumentException("Unclosed function parenthesis")
                                pos++
                                inner
                            } else {
                                parseFactor()
                            }
                            when (ident) {
                                "sin" -> kotlin.math.sin(Math.toRadians(arg))
                                "cos" -> kotlin.math.cos(Math.toRadians(arg))
                                "tan" -> kotlin.math.tan(Math.toRadians(arg))
                                "sqrt" -> {
                                    if (arg < 0) throw IllegalArgumentException("Negative sqrt")
                                    kotlin.math.sqrt(arg)
                                }
                                "cbrt" -> Math.cbrt(arg)
                                "abs" -> abs(arg)
                                "log" -> {
                                    if (arg <= 0) throw IllegalArgumentException("Non-positive log")
                                    kotlin.math.log10(arg)
                                }
                                "ln" -> {
                                    if (arg <= 0) throw IllegalArgumentException("Non-positive ln")
                                    kotlin.math.ln(arg)
                                }
                                else -> throw IllegalArgumentException("Unknown function: $ident")
                            }
                        }
                    }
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
