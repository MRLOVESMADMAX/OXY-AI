package com.example.agent

import java.util.Locale

enum class MasterDomainType {
    ECOMMERCE,
    SAAS_DASHBOARD,
    PORTFOLIO_EDITORIAL,
    API_BACKEND,
    MOBILE_APP,
    GENERIC_WEB_APP
}

data class ParsedMasterSection(
    val index: Int,
    val title: String,
    val keyBullets: List<String>,
    val summaryLine: String = ""
)

data class DistilledMasterSpec(
    val isMasterSpec: Boolean,
    val brandOrTitle: String,
    val businessDomain: String,
    val domainType: MasterDomainType = MasterDomainType.GENERIC_WEB_APP,
    val roleSummary: String = "",
    val strictDesignRules: List<String>,
    val hardNegativeConstraints: List<String> = emptyList(),
    val colorAndStyleHints: List<String> = emptyList(),
    val requestedStack: List<String>,
    val modules: List<String>,
    val databaseTables: List<String>,
    val sections: List<ParsedMasterSection> = emptyList(),
    val preferredThemeIdOverride: String?,
    val compactPromptBrief: String,
    val architectSystemDirective: String
)

/**
 * Structured Master Prompt Parser & Specification Distiller for 1B–3B on-device models.
 * Segments complex multi-section engineering prompts / PRDs (e.g. "MASTER PROMPT — OXY.FUNI",
 * full-stack SaaS specs, multi-module architecture briefs) into a lossless structured schema:
 * role, domain, parsed sections with bullet checklists, strict negative guardrails ("NO purple
 * gradients", "NEVER trust client prices"), stack, and database tables — compressed to ~350–450
 * tokens so mobile KV caches stay fast (15+ tok/s) with high instruction adherence.
 */
object OxyMasterPromptArchitect {

    private val SECTION_HEADING_REGEX = Regex(
        """(?m)^(?:#{1,3}\s+|\d{1,2}[.)]\s+)([A-Z][A-Za-z0-9 &/\-:]{2,56})\s*$"""
    )

    private val ALL_CAPS_HEADING_REGEX = Regex(
        """(?m)^([A-Z][A-Z0-9 &/\-]{3,42})\s*$"""
    )

    private val STACK_KEYWORDS = listOf(
        "Next.js", "React", "TypeScript", "Tailwind CSS", "Framer Motion", "Supabase",
        "PostgreSQL", "Node.js", "Express", "Prisma", "MongoDB", "Firebase", "Python",
        "Django", "FastAPI", "Flask", "Kotlin", "Jetpack Compose", "Flutter", "Vue",
        "Angular", "Svelte", "Playwright", "Stripe", "Razorpay", "UPI", "GraphQL",
        "Redis", "Docker", "SQLite"
    )

    private val HEX_COLOR_REGEX = Regex("""#[0-9A-Fa-f]{6}\b|#[0-9A-Fa-f]{3}\b""")

    fun isMasterSpecPrompt(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.length < 180) return false
        val numberedOrMdHeadings = SECTION_HEADING_REGEX.findAll(trimmed).count()
        val allCapsHeadings = ALL_CAPS_HEADING_REGEX.findAll(trimmed).count { m ->
            val v = m.groupValues[1].trim()
            v.length >= 4 && !v.startsWith("NO ") && !v.startsWith("DO NOT")
        }
        val headingCount = numberedOrMdHeadings + allCapsHeadings
        val hasMasterSignals = trimmed.contains("MASTER PROMPT", ignoreCase = true) ||
            trimmed.contains("BRAND IDENTITY", ignoreCase = true) ||
            trimmed.contains("ADMIN DASHBOARD", ignoreCase = true) ||
            trimmed.contains("PRODUCT SPECIFICATION", ignoreCase = true) ||
            trimmed.contains("SYSTEM ARCHITECTURE", ignoreCase = true) ||
            trimmed.contains("FINAL DELIVERY REQUIREMENTS", ignoreCase = true) ||
            trimmed.contains("DEVELOPMENT WORKFLOW", ignoreCase = true) ||
            trimmed.contains("STRICT DESIGN RULES", ignoreCase = true)
        return (headingCount >= 4) ||
            (headingCount >= 3 && (trimmed.length >= 320 || hasMasterSignals)) ||
            (trimmed.length >= 900 && (headingCount >= 2 || hasMasterSignals))
    }

    /**
     * Parses a multi-section prompt into ordered [ParsedMasterSection] objects with extracted
     * bullet checklists and lead summaries.
     */
    fun parseStructuredSections(rawPrompt: String): List<ParsedMasterSection> {
        val rawLines = rawPrompt.lines()
        val sections = mutableListOf<ParsedMasterSection>()
        var currentTitle: String? = null
        val currentBullets = mutableListOf<String>()
        var currentSummary = ""

        fun flushSection() {
            val title = currentTitle?.trim()?.trimEnd(':') ?: return
            if (title.isBlank()) return
            sections.add(
                ParsedMasterSection(
                    index = sections.size + 1,
                    title = title,
                    keyBullets = currentBullets.distinct().take(12),
                    summaryLine = currentSummary.take(160)
                )
            )
            currentBullets.clear()
            currentSummary = ""
        }

        for (rawLine in rawLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed == "---" || trimmed == "***") continue

            val mdOrNumMatch = SECTION_HEADING_REGEX.matchEntire(trimmed)
            val capsMatch = if (mdOrNumMatch == null && !trimmed.startsWith("-") && !trimmed.startsWith("*")) {
                ALL_CAPS_HEADING_REGEX.matchEntire(trimmed)?.takeIf { m ->
                    val candidate = m.groupValues[1].trim()
                    candidate.length in 4..42 &&
                        !candidate.startsWith("NO ") &&
                        !candidate.startsWith("DO NOT") &&
                        !candidate.startsWith("NEVER ")
                }
            } else null

            val matchedTitle = mdOrNumMatch?.groupValues?.get(1)?.trim()
                ?: capsMatch?.groupValues?.get(1)?.trim()

            if (matchedTitle != null) {
                flushSection()
                currentTitle = matchedTitle
                continue
            }

            if (currentTitle != null) {
                val isBullet = trimmed.startsWith("-") || trimmed.startsWith("*") || trimmed.startsWith("•") ||
                    Regex("""^\d{1,2}\.\s+""").containsMatchIn(trimmed)
                if (isBullet) {
                    val cleanBullet = trimmed
                        .replaceFirst(Regex("""^(?:[-*•]|\d{1,2}\.)\s*"""), "")
                        .trim()
                        .removeSuffix(".")
                    if (cleanBullet.length in 2..110) {
                        currentBullets.add(cleanBullet)
                    }
                } else if (currentSummary.isBlank() && trimmed.length >= 12) {
                    currentSummary = trimmed
                }
            }
        }
        flushSection()
        return sections.take(18)
    }

    fun distillMasterSpec(rawPrompt: String): DistilledMasterSpec? {
        if (!isMasterSpecPrompt(rawPrompt)) return null

        val lines = rawPrompt.lines().map { it.trim() }
        val parsedSections = parseStructuredSections(rawPrompt)
        val lowerAll = rawPrompt.lowercase(Locale.ROOT)

        // 1. Extract Role summary
        val roleSection = parsedSections.firstOrNull { it.title.equals("ROLE", ignoreCase = true) }
        val roleLine = lines.firstOrNull {
            it.startsWith("Act as ", ignoreCase = true) ||
                it.startsWith("You are ", ignoreCase = true)
        }
        val roleSummary = (roleSection?.summaryLine?.ifBlank { null } ?: roleLine.orEmpty())
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(150)

        // 2. Extract Brand / Project Name
        val brandLine = lines.firstOrNull {
            it.startsWith("Brand name:", ignoreCase = true) ||
                it.startsWith("Project name:", ignoreCase = true) ||
                it.startsWith("App name:", ignoreCase = true) ||
                it.startsWith("Product name:", ignoreCase = true)
        }?.substringAfter(':')?.trim()?.take(42)

        val titleFromHeader = lines.firstOrNull {
            (it.contains("MASTER PROMPT", ignoreCase = true) || it.contains("SPECIFICATION", ignoreCase = true)) &&
                (it.contains("—") || it.contains("–") || it.contains(":") || it.contains(" - "))
        }?.let { line ->
            when {
                line.contains("—") -> line.substringAfterLast("—")
                line.contains("–") -> line.substringAfterLast("–")
                line.contains(":") -> line.substringAfterLast(":")
                else -> line.substringAfterLast(" - ")
            }.trim().take(42)
        }

        val brandOrTitle = brandLine?.ifBlank { null }
            ?: titleFromHeader?.ifBlank { null }
            ?: OxyProjectWorkspaceManager.suggestProjectNameFromPrompt(rawPrompt.take(260))

        // 3. Extract Business Domain & Domain Type
        val domainLine = lines.firstOrNull {
            it.startsWith("Business type:", ignoreCase = true) ||
                it.startsWith("Domain:", ignoreCase = true) ||
                it.startsWith("Category:", ignoreCase = true)
        }?.substringAfter(':')?.trim()?.take(80)
            ?: lines.firstOrNull {
                it.contains("E-Commerce", ignoreCase = true) ||
                    it.contains("SaaS", ignoreCase = true) ||
                    it.contains("Marketplace", ignoreCase = true) ||
                    it.contains("Dashboard", ignoreCase = true) ||
                    it.contains("Portfolio", ignoreCase = true)
            }?.substringAfter(':')?.trim()?.take(80)
            ?: lines.drop(1).firstOrNull { it.length in 10..90 && !it.startsWith("-") }?.take(80)
            ?: "Full-Stack Web Application"

        val domainType = detectMasterDomainType(lowerAll, parsedSections)

        // 4. Extract Hard Negative Constraints (NO ..., NEVER ..., DO NOT ..., MUST NOT ..., AVOID ...)
        val negativeRegex = Regex(
            """^(?:NO\s+|Never\s+|Do\s+not\s+|Don't\s+|Must\s+not\s+|Avoid\s+|Zero\s+)""",
            RegexOption.IGNORE_CASE
        )
        val hardNegativeConstraints = lines
            .map { it.removePrefix("-").removePrefix("*").removePrefix("•").trim().removeSuffix(".") }
            .filter { clean ->
                clean.length in 5..110 && (
                    negativeRegex.containsMatchIn(clean) ||
                        clean.contains("no purple", ignoreCase = true) ||
                        clean.contains("no fake", ignoreCase = true) ||
                        clean.contains("no placeholder", ignoreCase = true)
                    )
            }
            .distinct()
            .take(12)

        // 5. Extract Visual / Palette / Typography Rules
        val explicitHexColors = HEX_COLOR_REGEX.findAll(rawPrompt).map { it.value.uppercase(Locale.ROOT) }.distinct().take(6).toList()
        val colorAndStyleHints = buildList {
            if (explicitHexColors.isNotEmpty()) {
                add("Palette hex colors: ${explicitHexColors.joinToString(", ")}")
            }
            lines.forEach { line ->
                val clean = line.removePrefix("-").removePrefix("*").removePrefix("•").trim().removeSuffix(".")
                val low = clean.lowercase(Locale.ROOT)
                if (clean.length in 6..96 && (
                        low.contains("consistent design system") ||
                            low.contains("primary color") ||
                            low.contains("accent color") ||
                            low.contains("typography") ||
                            low.contains("editorial") ||
                            low.contains("minimal") ||
                            low.contains("mobile-first") ||
                            low.contains("dark mode") ||
                            low.contains("light mode")
                        ) && !negativeRegex.containsMatchIn(clean)
                ) {
                    add(clean)
                }
            }
        }.distinct().take(8)

        val strictDesignRules = (hardNegativeConstraints + colorAndStyleHints).distinct().take(12)

        // 6. Extract Requested Stack
        val requestedStack = STACK_KEYWORDS.filter { kw ->
            rawPrompt.contains(kw, ignoreCase = true)
        }.distinct().take(12)

        // 7. Extract Functional Modules
        val ignoredMetaHeadings = setOf(
            "role", "final instruction", "final delivery requirements",
            "development workflow", "strict design rules", "rules", "constraints"
        )
        val modules = parsedSections
            .map { it.title }
            .filter { it.lowercase(Locale.ROOT) !in ignoredMetaHeadings }
            .distinct()
            .take(14)

        // 8. Extract Database Tables & Catalog Categories
        val bulletTables = extractBulletListAfterCue(lines, "database tables", maxItems = 18)
        val inlineTables = lines.firstOrNull { line ->
            val low = line.lowercase(Locale.ROOT)
            low.contains("tables:") && line.contains(",")
        }?.substringAfter(":")?.split(',')?.map { it.trim().removeSuffix(".") }
            ?.filter { it.isNotBlank() && it.length <= 32 }.orEmpty()
        val dbTables = (bulletTables + inlineTables).distinct().take(18)
        val categories = extractBulletListAfterCue(lines, "categories:", maxItems = 12)

        // 9. Select matching built-in theme (strictly respecting negative design rules!)
        val forbidsPurple = lowerAll.contains("no purple") || lowerAll.contains("avoid purple")
        val prefersEditorialLight = lowerAll.contains("editorial") ||
            forbidsPurple ||
            lowerAll.contains("no excessive glassmorphism") ||
            (lowerAll.contains("minimal") && (lowerAll.contains("furniture") || lowerAll.contains("interior") || lowerAll.contains("luxury")))
        val themeOverride = when {
            prefersEditorialLight -> "editorial_light"
            lowerAll.contains("dashboard") || lowerAll.contains("bento") || lowerAll.contains("analytics") -> "bento_pro"
            lowerAll.contains("neon") || lowerAll.contains("arcade") || lowerAll.contains("gaming") -> "cyber_neon"
            else -> null
        }

        // 10. Build compact per-section requirement highlights (keeps critical functional details intact!)
        val compactSectionHighlights = parsedSections
            .filter { it.title.lowercase(Locale.ROOT) !in ignoredMetaHeadings && it.keyBullets.isNotEmpty() }
            .take(8)
            .map { sec ->
                val topBullets = sec.keyBullets.take(5).joinToString(", ")
                "- ${sec.title}: $topBullets"
            }

        val phase1Deliverable = buildPhase1DeliverableInstruction(domainType, brandOrTitle)

        val compactBrief = buildString {
            appendLine("[MASTER_SPEC]")
            appendLine("Brand/Title: $brandOrTitle")
            appendLine("Domain: $domainLine (${domainType.name})")
            if (requestedStack.isNotEmpty()) {
                appendLine("Stack: ${requestedStack.joinToString(", ")}")
            }
            if (modules.isNotEmpty()) {
                appendLine("Modules (${modules.size}): ${modules.joinToString(", ")}")
            }
            if (categories.isNotEmpty()) {
                appendLine("Categories: ${categories.joinToString(", ")}")
            }
            if (dbTables.isNotEmpty()) {
                appendLine("Database Tables: ${dbTables.joinToString(", ")}")
            }
            if (compactSectionHighlights.isNotEmpty()) {
                appendLine()
                appendLine("[KEY_REQUIREMENTS]")
                compactSectionHighlights.forEach { appendLine(it) }
            }
            if (hardNegativeConstraints.isNotEmpty()) {
                appendLine()
                appendLine("[FORBIDDEN_RULES — MUST OBEY 100%]")
                hardNegativeConstraints.take(8).forEach { appendLine("- $it") }
            }
            if (colorAndStyleHints.isNotEmpty()) {
                appendLine()
                appendLine("[VISUAL_SYSTEM]")
                colorAndStyleHints.take(5).forEach { appendLine("- $it") }
            }
            appendLine()
            appendLine("[DELIVERY_ORDER]")
            appendLine("1. Brief Architecture Plan (5–8 lines: folder structure + module map for $brandOrTitle).")
            appendLine("2. $phase1Deliverable")
            if (dbTables.isNotEmpty()) {
                appendLine("3. Core database schema in ```sql file=\"schema.sql\" covering the listed tables and constraints.")
            }
            appendLine("${if (dbTables.isNotEmpty()) "4" else "3"}. End with 3 crisp next-phase build steps the user can ask for next.")
        }.trim()

        val systemDirective = buildString {
            append("[ROLE] Principal Full-Stack Architect & UI Engineer for '$brandOrTitle' ($domainLine).")
            if (roleSummary.isNotBlank()) {
                append(" Context: $roleSummary")
            }
            append("\n[OBJECTIVE] Execute the distilled Master Specification below with zero filler, zero placeholders, and complete runnable code.")
            append("\n[HARD_CONSTRAINTS]")
            if (hardNegativeConstraints.isNotEmpty()) {
                append(" Strictly obey EVERY forbidden rule: ")
                append(hardNegativeConstraints.take(6).joinToString("; "))
                append(".")
            }
            append(" Never echo the specification back. Never emit empty code fences or stub functions.")
            append("\n[OUTPUT] Output complete runnable files using ```html file=\"index.html\"")
            if (dbTables.isNotEmpty()) {
                append(" and ```sql file=\"schema.sql\"")
            }
            append(" so they save directly into the Project Workspace.")
        }

        return DistilledMasterSpec(
            isMasterSpec = true,
            brandOrTitle = brandOrTitle,
            businessDomain = domainLine,
            domainType = domainType,
            roleSummary = roleSummary,
            strictDesignRules = strictDesignRules,
            hardNegativeConstraints = hardNegativeConstraints,
            colorAndStyleHints = colorAndStyleHints,
            requestedStack = requestedStack,
            modules = modules,
            databaseTables = dbTables,
            sections = parsedSections,
            preferredThemeIdOverride = themeOverride,
            compactPromptBrief = compactBrief,
            architectSystemDirective = systemDirective
        )
    }

    private fun detectMasterDomainType(
        lowerAll: String,
        sections: List<ParsedMasterSection>
    ): MasterDomainType {
        val sectionTitlesLower = sections.joinToString(" ") { it.title.lowercase(Locale.ROOT) }
        return when {
            lowerAll.contains("e-commerce") || lowerAll.contains("ecommerce") ||
                lowerAll.contains("shopping cart") || lowerAll.contains("checkout") ||
                sectionTitlesLower.contains("catalog") -> MasterDomainType.ECOMMERCE
            lowerAll.contains("admin dashboard") && !lowerAll.contains("shopping cart") ||
                lowerAll.contains("saas") || lowerAll.contains("analytics dashboard") ||
                lowerAll.contains("crm") -> MasterDomainType.SAAS_DASHBOARD
            lowerAll.contains("portfolio") || lowerAll.contains("agency website") ||
                lowerAll.contains("editorial magazine") -> MasterDomainType.PORTFOLIO_EDITORIAL
            lowerAll.contains("rest api") || lowerAll.contains("graphql api") ||
                lowerAll.contains("microservice") -> MasterDomainType.API_BACKEND
            lowerAll.contains("jetpack compose") || lowerAll.contains("flutter") ||
                lowerAll.contains("android app") || lowerAll.contains("ios app") -> MasterDomainType.MOBILE_APP
            else -> MasterDomainType.GENERIC_WEB_APP
        }
    }

    private fun buildPhase1DeliverableInstruction(
        domainType: MasterDomainType,
        brandOrTitle: String
    ): String = when (domainType) {
        MasterDomainType.ECOMMERCE ->
            "Immediately deliver Phase 1 as a REAL, interactive storefront inside ```html file=\"index.html\" for $brandOrTitle with working search, category/price filters, sort controls, product detail modal with variant selection, wishlist, persistent localStorage shopping cart & checkout validation, and clean inline SVG/CSS visuals (zero broken external images)."
        MasterDomainType.SAAS_DASHBOARD ->
            "Immediately deliver Phase 1 as a REAL, interactive dashboard web app inside ```html file=\"index.html\" for $brandOrTitle with working sidebar navigation, live KPI cards, filterable data table, create/edit item modal, localStorage state persistence, and responsive layout."
        MasterDomainType.PORTFOLIO_EDITORIAL ->
            "Immediately deliver Phase 1 as a REAL, refined editorial website inside ```html file=\"index.html\" for $brandOrTitle with responsive navigation, hero showcase, filterable work/case-study gallery with detail modal, and validated contact form."
        MasterDomainType.API_BACKEND ->
            "Immediately deliver Phase 1 with the core backend service files (validated routes, auth middleware, error handling) plus an interactive API tester UI inside ```html file=\"index.html\" so endpoints can be inspected and tested immediately."
        MasterDomainType.MOBILE_APP ->
            "Immediately deliver Phase 1 with clean core app code plus an interactive mobile-viewport prototype inside ```html file=\"index.html\" for $brandOrTitle so the full flow works in Live Preview."
        MasterDomainType.GENERIC_WEB_APP ->
            "Immediately deliver Phase 1 as a REAL, complete interactive web application inside ```html file=\"index.html\" for $brandOrTitle implementing the core user flows, working controls, validation, and localStorage state persistence."
    }

    private fun extractBulletListAfterCue(
        lines: List<String>,
        cue: String,
        maxItems: Int
    ): List<String> {
        val startIdx = lines.indexOfFirst { it.lowercase(Locale.ROOT).contains(cue) }
        if (startIdx < 0) return emptyList()
        val items = mutableListOf<String>()
        for (i in (startIdx + 1) until minOf(lines.size, startIdx + maxItems + 8)) {
            val line = lines[i]
            if (line.isBlank()) {
                if (items.isNotEmpty()) break
                continue
            }
            if (line.startsWith("-") || line.startsWith("*") || line.startsWith("•")) {
                val cleaned = line.removePrefix("-").removePrefix("*").removePrefix("•").trim().removeSuffix(".")
                if (cleaned.isNotBlank() && cleaned.length <= 44) {
                    items.add(cleaned)
                }
                if (items.size >= maxItems) break
            } else if (items.isNotEmpty()) {
                break
            }
        }
        return items
    }
}
