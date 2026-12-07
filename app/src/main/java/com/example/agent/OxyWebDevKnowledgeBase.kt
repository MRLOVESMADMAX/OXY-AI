package com.example.agent

import java.util.Locale

data class OxyUiDesignTheme(
    val id: String,
    val name: String,
    val badge: String,
    val summary: String,
    val bgHex: String,
    val surfaceHex: String,
    val accentHex: String,
    val accentAltHex: String,
    val textHex: String,
    val cssVariablesSnippet: String,
    val promptGuidance: String
)

data class OxyWebDevIdeaRecipe(
    val id: String,
    val title: String,
    val category: String,
    val summary: String,
    val recommendedThemeId: String,
    val buildPrompt: String
)

/**
 * Curated offline Web Development Design System, UI Ideas Gallery, and Domain Architecture
 * Knowledge Base engineered specifically to elevate small 0.6B–3B on-device coding models from
 * plain textbook HTML to polished, interactive, mobile-first web applications.
 */
object OxyWebDevKnowledgeBase {

    val builtInThemes: List<OxyUiDesignTheme> = listOf(
        OxyUiDesignTheme(
            id = "obsidian_glass",
            name = "Obsidian Glass",
            badge = "Default Pro",
            summary = "Deep slate canvas, frosted glass cards, cyan-indigo glow accents, crisp hairline borders.",
            bgHex = "#090D16",
            surfaceHex = "#121927",
            accentHex = "#22D3EE",
            accentAltHex = "#6366F1",
            textHex = "#F8FAFC",
            cssVariablesSnippet = ":root{--bg:#090d16;--surface:rgba(20,27,45,.86);--surface-2:#1b2438;--border:rgba(255,255,255,.10);--text:#f8fafc;--muted:#94a3b8;--accent:#22d3ee;--accent-2:#6366f1;--radius:18px;}",
            promptGuidance = "Obsidian Glass dark theme: radial gradient #090d16 background, frosted glass card container (rgba(20,27,45,0.88), 1px solid rgba(255,255,255,0.12), border-radius 22px, box-shadow), cyan #22d3ee & indigo #6366f1 accents, smooth hover/active press scale(0.96), tabular-nums typography."
        ),
        OxyUiDesignTheme(
            id = "studio_dark",
            name = "iOS Studio Dark",
            badge = "Tactile",
            summary = "Carbon matte shell, soft squircle buttons, vivid amber operators & crisp contrast.",
            bgHex = "#0B0C10",
            surfaceHex = "#17181E",
            accentHex = "#FF9F0A",
            accentAltHex = "#30D158",
            textHex = "#FFFFFF",
            cssVariablesSnippet = ":root{--bg:#0b0c10;--surface:#17181e;--surface-2:#262830;--border:rgba(255,255,255,.09);--text:#ffffff;--muted:#9ca3af;--accent:#ff9f0a;--accent-2:#30d158;--radius:20px;}",
            promptGuidance = "iOS Studio Dark theme: matte carbon #0b0c10 backdrop, elevated #17181e shell, tactile squircle buttons (#262830 digits, #363945 functions, #ff9f0a operators/equals), crisp white typography, smooth 120ms active press feedback."
        ),
        OxyUiDesignTheme(
            id = "cyber_neon",
            name = "Cyber Neon",
            badge = "Arcade",
            summary = "Midnight grid background, glowing electric cyan & violet accents, HUD pill badges.",
            bgHex = "#050711",
            surfaceHex = "#0F1326",
            accentHex = "#00F0FF",
            accentAltHex = "#A855F7",
            textHex = "#ECFEFF",
            cssVariablesSnippet = ":root{--bg:#050711;--surface:#0f1326;--surface-2:#191f3a;--border:rgba(0,240,255,.22);--text:#ecfeff;--muted:#94a3b8;--accent:#00f0ff;--accent-2:#a855f7;--radius:16px;}",
            promptGuidance = "Cyber Neon theme: deep #050711 canvas, neon cyan #00f0ff and purple #a855f7 subtle glow borders, crisp monospace HUD badges, glowing active controls."
        ),
        OxyUiDesignTheme(
            id = "bento_pro",
            name = "Bento Pro",
            badge = "Dashboard",
            summary = "Asymmetric CSS Grid bento cards, clean metrics hierarchy, emerald & sky status pills.",
            bgHex = "#0D1117",
            surfaceHex = "#161B22",
            accentHex = "#38BDF8",
            accentAltHex = "#34D399",
            textHex = "#F0F6FC",
            cssVariablesSnippet = ":root{--bg:#0d1117;--surface:#161b22;--surface-2:#21262d;--border:#30363d;--text:#f0f6fc;--muted:#8b949e;--accent:#38bdf8;--accent-2:#34d399;--radius:16px;}",
            promptGuidance = "Bento Pro theme: GitHub-inspired #0d1117 background, structured #161b22 bento cards with #30363d borders, sky #38bdf8 and emerald #34d399 highlights, clean card spacing and inline SVG icons."
        ),
        OxyUiDesignTheme(
            id = "editorial_light",
            name = "Editorial Light",
            badge = "Clean Light",
            summary = "Warm alabaster paper canvas, crisp slate ink, cobalt primary buttons, soft shadows.",
            bgHex = "#F4F6FA",
            surfaceHex = "#FFFFFF",
            accentHex = "#2563EB",
            accentAltHex = "#0EA5E9",
            textHex = "#0F172A",
            cssVariablesSnippet = ":root{--bg:#f4f6fa;--surface:#ffffff;--surface-2:#eef2f7;--border:#e2e8f0;--text:#0f172a;--muted:#64748b;--accent:#2563eb;--accent-2:#0ea5e9;--radius:18px;}",
            promptGuidance = "Editorial Light theme: warm #f4f6fa backdrop, pure white #ffffff elevated cards with soft shadow and #e2e8f0 hairline borders, deep #0f172a ink, cobalt #2563eb primary actions."
        )
    )

    val builtInIdeas: List<OxyWebDevIdeaRecipe> = listOf(
        OxyWebDevIdeaRecipe(
            id = "sci_calc_pro",
            title = "Scientific Calculator Pro",
            category = "Utility",
            summary = "Glass dark shell, dual-line expression + result display, DEG/RAD toggle, sin/cos/tan/log/ln/√/π/x², history tape & keyboard support.",
            recommendedThemeId = "studio_dark",
            buildPrompt = "Build a sleek, modern Scientific Calculator web app with a dark glass shell, dual-line expression and large tabular-nums display, DEG/RAD mode toggle, full scientific keys (sin, cos, tan, log, ln, sqrt, x^2, ^, pi, parentheses), complete 0-9 keypad, AC, backspace, calculation history list, and keyboard support."
        ),
        OxyWebDevIdeaRecipe(
            id = "bento_finance",
            title = "Bento Expense Tracker",
            category = "Dashboard",
            summary = "Monthly balance hero card, inline SVG spending breakdown bar, category pills, quick add form & localStorage persistence.",
            recommendedThemeId = "bento_pro",
            buildPrompt = "Build a modern Bento Expense Tracker web app with total balance/income/expense summary cards, inline SVG category breakdown chart, quick-add transaction form with category selector, filter tabs, delete button, and localStorage persistence."
        ),
        OxyWebDevIdeaRecipe(
            id = "neon_snake",
            title = "Neon Snake Arcade",
            category = "Game",
            summary = "Responsive HTML5 Canvas grid, glowing neon food & trail, live Score + Best Score, speed selector & mobile D-pad controls.",
            recommendedThemeId = "cyber_neon",
            buildPrompt = "Build a polished Neon Snake Arcade game with responsive HTML5 Canvas, glowing cyan snake and magenta food, live score and localStorage high score, Pause/Restart HUD, keyboard arrows and large mobile on-screen D-pad controls."
        ),
        OxyWebDevIdeaRecipe(
            id = "focus_pomodoro",
            title = "Pomodoro Focus Studio",
            category = "Productivity",
            summary = "Animated SVG circular progress ring, Focus/Short/Long Break tabs, session streak counter & integrated quick task list.",
            recommendedThemeId = "obsidian_glass",
            buildPrompt = "Build a sleek Pomodoro Focus Studio web app with an animated SVG circular timer ring, Focus (25m) / Short Break (5m) / Long Break (15m) tabs, Start/Pause/Reset controls, session counter, and mini task checklist saved in localStorage."
        ),
        OxyWebDevIdeaRecipe(
            id = "smart_todo",
            title = "Glass Kanban & Todo",
            category = "Productivity",
            summary = "Priority tags, search & All/Active/Done filters, progress bar, inline completion animations & localStorage save.",
            recommendedThemeId = "obsidian_glass",
            buildPrompt = "Build a sleek Glass Todo & Task Manager web app with a completion progress bar, priority pills (High/Med/Low), search box, All/Active/Completed filters, smooth check-off and delete buttons, and localStorage persistence."
        ),
        OxyWebDevIdeaRecipe(
            id = "portfolio_landing",
            title = "Developer Portfolio Page",
            category = "Landing",
            summary = "Sticky glass navbar, gradient hero CTA, interactive project filter grid, skill badges & contact modal.",
            recommendedThemeId = "bento_pro",
            buildPrompt = "Build a modern responsive Developer Portfolio landing page with sticky frosted navbar, bold gradient hero section with CTA buttons, bento skills grid, filterable project showcase cards with inline SVG visuals, and interactive contact form modal."
        )
    )

    fun resolveTheme(themeId: String?): OxyUiDesignTheme {
        return builtInThemes.firstOrNull { it.id.equals(themeId, ignoreCase = true) }
            ?: builtInThemes.first()
    }

    /**
     * Ultra-lean (~80–130 token) architectural & visual blueprint tailored to the user's prompt.
     * Deliberately passes palette hex tokens WITHOUT naming the theme (so small models never
     * leak a theme title like "Obsidian Glass Website" into `<title>` or `<h1>`) and keeps CSS
     * compact so 1B–3B models finish complete `<body>` + `<script>` cleanly in one fast pass.
     */
    fun buildCompactWebDevBlueprint(userPrompt: String, themeId: String = "obsidian_glass"): String {
        val lower = userPrompt.lowercase(Locale.ROOT)
        val theme = resolveTheme(themeId)
        val isScientificCalc = lower.contains("scientific") && lower.contains("calculator")
        val isCalculator = lower.contains("calculator")

        return buildString {
            append("Palette: bg ${theme.bgHex}, card ${theme.surfaceHex}, accent ${theme.accentHex}, text ${theme.textHex}, system-ui font, rounded cards, 48px tap targets, zero external links. ")
            append("Keep CSS concise (<35 lines) so full HTML body & JS finish fast. Match <title> and copy strictly to the user's topic. ")
            when {
                isScientificCalc -> {
                    append(
                        "Build a compact centered card with ONLY (1) DEG/RAD toggle, (2) expression + big right-aligned result display='0', " +
                            "(3) 5-column keypad containing sin, cos, tan, log, ln, √, x², ^, (, ), π, AC, ⌫, ÷, ×, −, +, ., = and digits 0-9 ONCE each in clean rows. " +
                            "Output ONLY the calculator card and JS; render each digit button once with no repeated rows. JS: single click listener + safe try/catch evaluation."
                    )
                }
                isCalculator -> {
                    append(
                        "Build a compact centered card with ONLY (1) display='0' ABOVE keypad, " +
                            "(2) 4-column grid keypad with AC, ⌫, %, ÷, 7, 8, 9, ×, 4, 5, 6, −, 1, 2, 3, +, 0 (span 2), ., = (each digit 0-9 ONCE). " +
                            "Output ONLY the calculator card and JS; render each digit button once with no repeated rows. JS: single click delegation + try/catch + keyboard support."
                    )
                }
                lower.contains("timer") || lower.contains("pomodoro") || lower.contains("stopwatch") -> {
                    append("Build a centered card with big tabular-nums MM:SS display, SVG ring or progress bar, Start/Pause/Reset buttons, and safe clearInterval().")
                }
                lower.contains("todo") || lower.contains("to-do") || lower.contains("task") || lower.contains("notes") -> {
                    append("Build a centered card with add form, filter pills (All/Active/Done), check/delete buttons, and localStorage persistence.")
                }
                lower.contains("expense") || lower.contains("budget") || lower.contains("dashboard") || lower.contains("analytics") -> {
                    append("Build responsive CSS Grid KPI cards, clean SVG bar summary, quick-add form, list rows, and localStorage save.")
                }
                lower.contains("game") || lower.contains("snake") || lower.contains("tic") || lower.contains("pong") || lower.contains("2048") || lower.contains("tetris") -> {
                    append("Build a HUD bar (Score + Restart), centered responsive canvas/grid board, game-over banner, and keyboard + mobile tap controls.")
                }
                lower.contains("landing") || lower.contains("portfolio") || lower.contains("website") || lower.contains("webpage") -> {
                    append("If no specific brand is named, build a sleek modern Creative Tech Studio / Portfolio website with clean navbar, bold hero + CTA button, 3-card feature grid, interactive dark/light or tab toggle, and contact form with instant confirmation.")
                }
                else -> {
                    append("Build a centered responsive app card with clear header, working interactive inputs/buttons, and clean event-driven JavaScript.")
                }
            }
        }
    }

    /**
     * Compact coding best-practice knowledge injected for non-HTML languages (Kotlin, Python, JS/TS, SQL, C++).
     */
    fun buildCompactGeneralCodeKnowledge(userPrompt: String): String {
        val lower = userPrompt.lowercase(Locale.ROOT)
        return when {
            lower.contains("kotlin") || lower.contains("compose") || lower.contains("android") ->
                "Kotlin/Android standards: idiomatic null-safety, immutable data classes, sealed UI state, Coroutines/StateFlow, proper imports, zero deprecated APIs, complete runnable code."
            lower.contains("python") ->
                "Python 3 standards: clean type hints, docstrings, edge-case validation, standard-library first (no missing pip deps unless requested), clean `if __name__ == '__main__':` entry."
            lower.contains("javascript") || lower.contains("typescript") || lower.contains("react") || lower.contains("node") ->
                "Modern ES2023+/TS standards: const/let, pure helper functions, async/await with try/catch, proper input validation, zero undefined variables."
            lower.contains("sql") ->
                "SQL standards: explicit column lists, parameterized placeholders, proper indexes/foreign keys, clear JOIN aliases."
            else ->
                "Software engineering standards: clear modular functions, explicit edge-case handling, clean naming, zero TODO stubs or pseudo-code."
        }
    }

    /**
     * Generates a sleek, zero-dependency CSS polish layer that upgrades barebones/unstyled
     * textbook HTML (`font-family: Arial`, `background: #f0f0f0`, missing dark styling, or
     * broken `<input>` beside keypad grid) into a crisp modern mobile-first UI in <2ms!
     */
    fun buildThemePolishCssLayer(themeId: String, isCalculator: Boolean): String {
        val t = resolveTheme(themeId)
        val calcRules = if (isCalculator) {
            """
            input[type="text"], #display, #result, #screen, #calcScreen, .display {
              grid-column: 1 / -1 !important;
              width: 100% !important;
              min-height: 68px;
              padding: 14px 18px !important;
              margin-bottom: 12px !important;
              border-radius: 16px !important;
              border: 1px solid var(--border) !important;
              background: rgba(0, 0, 0, 0.34) !important;
              color: var(--text) !important;
              font-size: clamp(1.5rem, 6vw, 2.1rem) !important;
              font-weight: 600;
              text-align: right !important;
              font-variant-numeric: tabular-nums;
              outline: none;
            }
            .calculator, .calc, .calc-shell, .container, main, form {
              width: min(100%, 400px);
              margin: auto;
              padding: 18px;
              border-radius: 24px;
              background: var(--surface) !important;
              border: 1px solid var(--border) !important;
              box-shadow: 0 24px 60px rgba(0, 0, 0, 0.45);
              backdrop-filter: blur(18px);
            }
            .buttons, .keypad, .grid, .keys {
              display: grid !important;
              grid-template-columns: repeat(4, minmax(0, 1fr));
              gap: 10px !important;
              width: 100%;
            }
            """.trimIndent()
        } else {
            ""
        }

        return """
        <style data-oxy-ui-polish="1">
        ${t.cssVariablesSnippet}
        *, *::before, *::after { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
        html {
          height: 100%;
          -webkit-text-size-adjust: 100%;
          overscroll-behavior-y: contain;
        }
        body {
          margin: 0;
          padding: 16px 16px calc(32px + env(safe-area-inset-bottom, 0px) + var(--oxy-kb-inset, 0px));
          min-height: 100dvh;
          display: flex;
          flex-direction: column;
          align-items: center;
          justify-content: center;
          background: radial-gradient(circle at top, ${t.surfaceHex} 0%, ${t.bgHex} 72%) !important;
          color: var(--text) !important;
          font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Inter, sans-serif !important;
          line-height: 1.45;
          -webkit-font-smoothing: antialiased;
          overscroll-behavior-y: contain;
          touch-action: manipulation;
        }
        button, [role="button"], input[type="button"], input[type="submit"] {
          min-height: 50px;
          min-width: 48px;
          padding: 12px 16px;
          border-radius: 14px !important;
          border: 1px solid var(--border) !important;
          background: var(--surface-2) !important;
          color: var(--text) !important;
          font-size: 1.05rem;
          font-weight: 600;
          cursor: pointer;
          touch-action: manipulation;
          user-select: none;
          transition: transform 0.12s ease, background 0.15s ease, box-shadow 0.15s ease;
          -webkit-tap-highlight-color: transparent;
        }
        button:hover { filter: brightness(1.12); }
        button:active { transform: scale(0.96); }
        input:not([type="button"]):not([type="submit"]), textarea, select {
          min-height: 48px;
          font-size: 16px;
          padding: 12px 14px;
          border-radius: 14px;
          touch-action: manipulation;
        }
        :where(.chat-messages, .messages, .chat-log, .chat-body) {
          overflow-y: auto;
          -webkit-overflow-scrolling: touch;
          overscroll-behavior-y: contain;
          scroll-behavior: smooth;
          padding-bottom: 16px;
        }
        :where(.chat-input, .chat-footer, .chat-composer, .composer, .input-bar) {
          position: sticky;
          bottom: 0;
          padding-bottom: calc(12px + env(safe-area-inset-bottom, 0px) + var(--oxy-kb-inset, 0px));
          gap: 10px;
        }
        button[data-op], button.operator, button.equal, button.equals, button[value="="] {
          background: linear-gradient(135deg, var(--accent), var(--accent-2)) !important;
          color: #081018 !important;
          border-color: transparent !important;
        }
        $calcRules
        </style>
        """.trimIndent()
    }
}
