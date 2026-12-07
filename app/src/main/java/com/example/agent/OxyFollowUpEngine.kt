package com.example.agent

import com.example.data.model.OxyToolMode
import java.util.Locale

/**
 * Context-aware follow-up suggestion engine that reads the actual prompt, generated answer,
 * active Master Prompt modules, and code features already implemented — so suggestion chips
 * are always fresh, actionable, and never suggest features that already exist in the answer.
 */
object OxyFollowUpEngine {

    fun buildSuggestions(
        prompt: String,
        answer: String,
        toolMode: OxyToolMode,
        hasActiveProject: Boolean = false
    ): List<String> {
        if (OxyDiffPatchEngine.isSimpleGreetingOrAck(prompt) ||
            OxyGeminiSideBrain.isIdentityQuestion(prompt)
        ) {
            return emptyList()
        }

        val lowerAnswer = answer.lowercase(Locale.ROOT)
        val lowerPrompt = prompt.lowercase(Locale.ROOT)
        val codeLang = Regex("```([a-zA-Z0-9_+#.-]+)").find(lowerAnswer)?.groupValues?.getOrNull(1).orEmpty()

        // 1. Master Prompt multi-phase continuation chips
        val masterSpec = OxyMasterPromptArchitect.distillMasterSpec(prompt)
        if (masterSpec != null) {
            return buildMasterPromptNextPhases(masterSpec)
        }

        // 2. HTML / Live Preview Web App intelligent feature suggestions (skip already-built features!)
        if (codeLang == "html" || codeLang == "htm" || lowerAnswer.contains("<!doctype html")) {
            return buildHtmlFollowUps(lowerPrompt, lowerAnswer, hasActiveProject)
        }

        // 3. Other programming languages
        if (codeLang.isNotBlank()) {
            return buildGeneralCodeFollowUps(codeLang, lowerPrompt, lowerAnswer)
        }

        // 4. Local Place / Directions results
        if (toolMode == OxyToolMode.SEARCH && (
                lowerAnswer.contains("google.com/maps") ||
                    lowerAnswer.contains("km away") ||
                    OxyPromptUnderstanding.isTrueLocalPlaceQuery(prompt)
                )
        ) {
            return listOf(
                "Find nearest open pharmacy too",
                "Check live weather here",
                "Compare the top 3 options"
            )
        }

        // 5. Live Weather or FX / Math solver replies
        if (lowerAnswer.contains("3-day forecast") || lowerAnswer.contains("°c")) {
            return listOf(
                "What should I wear today?",
                "Check weather in another city",
                "Plan indoor vs outdoor activities"
            )
        }
        if (lowerAnswer.contains("live exchange rate") || lowerAnswer.contains("calculation:")) {
            return listOf(
                "Explain the formula step by step",
                "Calculate another scenario",
                "Show a quick comparison table"
            )
        }

        // 6. Deep Research / Web Search synthesis
        if (toolMode == OxyToolMode.DEEP_RESEARCH || toolMode == OxyToolMode.SEARCH || toolMode == OxyToolMode.LINK) {
            val isHinglish = looksHinglish(lowerPrompt) || looksHinglish(lowerAnswer)
            return listOf(
                "Compare key options in a table",
                "List top 5 action takeaways",
                if (isHinglish) "Explain in crisp English" else "Explain in simple Hinglish"
            )
        }

        // 7. General Q&A / Learning / Writing
        val isHinglish = looksHinglish(lowerPrompt) || looksHinglish(lowerAnswer)
        return if (lowerPrompt.length < 48) {
            listOf(
                "Give real-world examples",
                "Quiz me with 3 quick questions",
                if (isHinglish) "Summarize in 3 English bullets" else "Explain simply in Hinglish"
            )
        } else {
            listOf(
                "Turn into an action checklist",
                "Highlight edge cases & risks",
                "Condense into 3 key bullets"
            )
        }
    }

    private fun buildMasterPromptNextPhases(spec: DistilledMasterSpec): List<String> {
        val brand = spec.brandOrTitle.take(22)
        val chips = mutableListOf<String>()
        when (spec.domainType) {
            MasterDomainType.ECOMMERCE -> {
                chips.add("Build Phase 2: Product details & checkout for $brand")
                chips.add("Build Phase 3: Secure Admin Dashboard & analytics")
                chips.add("Generate backend API routes & auth middleware")
            }
            MasterDomainType.SAAS_DASHBOARD -> {
                chips.add("Add interactive charts & CSV export to $brand")
                chips.add("Build user roles, settings & auth screens")
                chips.add("Generate REST API + SQL schema for $brand")
            }
            MasterDomainType.API_BACKEND -> {
                chips.add("Add JWT authentication & rate limiting")
                chips.add("Write automated integration tests")
                chips.add("Add Docker & deployment configuration")
            }
            else -> {
                chips.add("Build Phase 2 core workflows for $brand")
                chips.add("Add backend API & database schema")
                chips.add("Add animations, empty states & validation")
            }
        }
        return chips.take(3)
    }

    private fun buildHtmlFollowUps(
        lowerPrompt: String,
        lowerAnswer: String,
        hasActiveProject: Boolean
    ): List<String> {
        val hasDarkLightToggle = lowerAnswer.contains("toggletheme") ||
            lowerAnswer.contains("data-theme") ||
            lowerAnswer.contains("light-mode")
        val hasLocalStorage = lowerAnswer.contains("localstorage")
        val hasKeyboard = lowerAnswer.contains("keydown") || lowerAnswer.contains("keypress")

        val chips = mutableListOf<String>()
        when {
            lowerPrompt.contains("calculator") || lowerAnswer.contains("scientific calculator") -> {
                if (!lowerAnswer.contains("history")) chips.add("Add calculation history tape")
                if (!hasKeyboard) chips.add("Add keyboard shortcuts & DEG/RAD")
                if (!hasDarkLightToggle) chips.add("Add dark/light theme switcher")
                chips.add("Add unit & currency converter tab")
            }
            lowerPrompt.contains("game") || lowerAnswer.contains("<canvas") -> {
                if (!hasLocalStorage) chips.add("Save high scores in localStorage")
                chips.add("Add difficulty levels & pause menu")
                chips.add("Add touch controls & sound FX")
            }
            lowerPrompt.contains("todo") || lowerPrompt.contains("task") || lowerPrompt.contains("expense") -> {
                if (!hasLocalStorage) chips.add("Persist items in localStorage")
                chips.add("Add search, filter & export CSV")
                if (!hasDarkLightToggle) chips.add("Add dark/light theme toggle")
            }
            else -> {
                if (!hasDarkLightToggle) chips.add("Add dark/light theme toggle")
                if (!hasLocalStorage) chips.add("Add localStorage state saving")
                if (hasActiveProject) chips.add("Split CSS & JS into project files")
                chips.add("Upgrade animations & micro-interactions")
                chips.add("Make layout mobile-first responsive")
            }
        }
        return chips.distinct().take(3)
    }

    private fun buildGeneralCodeFollowUps(
        codeLang: String,
        lowerPrompt: String,
        lowerAnswer: String
    ): List<String> {
        val langLabel = codeLang.replaceFirstChar { it.uppercase(Locale.ROOT) }
        val hasTests = lowerAnswer.contains("@test") || lowerAnswer.contains("pytest") || lowerAnswer.contains("unittest")
        val chips = mutableListOf<String>()
        if (!hasTests) chips.add("Write $langLabel unit tests & edge cases")
        if (!lowerPrompt.contains("optimize")) chips.add("Optimize performance & memory")
        chips.add("Explain line by line with example")
        chips.add("Add error handling & input validation")
        return chips.distinct().take(3)
    }

    private fun looksHinglish(lower: String): Boolean {
        return OxyPromptUnderstanding.containsAnyWordOrPhrase(
            lower,
            listOf("hai", "hain", "kya", "batao", "samjhao", "kaise", "kyunki", "mein", "aur", "thik")
        )
    }
}
