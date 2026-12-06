package com.example

import com.example.agent.CodePatchBlock
import com.example.agent.OxyAgentTools
import com.example.agent.OxyAiEngine
import com.example.agent.OxyCodeStudioEngine
import com.example.agent.OxyDiffPatchEngine
import com.example.agent.OxyFollowUpEngine
import com.example.agent.OxyGeminiSideBrain
import com.example.agent.OxyLocalRagRetriever
import com.example.agent.OxyOnDeviceRunner
import com.example.agent.OxyPromptUnderstanding
import com.example.agent.OxySmartMemoryEngine
import com.example.agent.OxyVisualAnalyzer
import com.example.core.UserLocationFix
import com.example.data.model.AgentPersona
import com.example.data.model.ChatMessage
import com.example.data.model.MemoryFact
import com.example.data.model.MessageBranch
import com.example.data.model.OxyToolMode
import com.example.ui.components.buildSafeHtmlPreviewDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OxyIntelligenceUpgradeTest {

    @Test
    fun localRagRetrieverFindsDeepBuriedAnswerInLargeDocument() {
        val doc = buildString {
            appendLine("ATTACHED DOCUMENT: company_handbook.txt")
            appendLine()
            for (i in 1..8) {
                appendLine("## Section $i: General Office Operations")
                appendLine("Standard office hours are 9 AM to 6 PM Monday through Friday. Employees submit weekly status reports every Friday afternoon before leaving the floor. Cafeteria lunch service runs from 12 PM to 2 PM.")
                appendLine()
            }
            appendLine("## Section 9: Refund & Warranty Policy")
            appendLine("Customers are eligible for a 45-day no-questions-asked refund on all solid oak furniture orders. Warranty claims require the invoice ID and are processed within 72 hours by the Ahmedabad fulfillment hub.")
            appendLine()
            appendLine("## Section 10: Parking Guidelines")
            appendLine("Basement level B2 is reserved for electric scooters and bicycles with free charging bays.")
        }

        val retrieved = OxyLocalRagRetriever.selectRelevantContext(
            query = "What is the refund and warranty policy for solid oak furniture?",
            toolContext = doc,
            maxChars = 950,
            contextWindowLabel = "2K offline"
        )

        assertTrue("Header should be preserved", retrieved.contains("ATTACHED DOCUMENT"))
        assertTrue("Deep buried refund passage must be retrieved", retrieved.contains("45-day no-questions-asked refund"))
        assertTrue("Ahmedabad fulfillment hub detail must be included", retrieved.contains("72 hours"))
        assertTrue("Output must stay bounded for small KV cache", retrieved.length <= 1050)
    }

    @Test
    fun localRagRetrieverSplitsCamelCaseAndSnakeCaseCodeSymbols() {
        val codeDoc = buildString {
            appendLine("FILE: routes.ts")
            appendLine("export function renderHomeBanner() { return 'Welcome'; }\n".repeat(12))
            appendLine()
            appendLine("FILE: security.ts")
            appendLine("export function verifyJwtAuthMiddleware(req, res, next) { const token = req.headers.authorization; return check_rate_limit(req.ip); }")
            appendLine()
            appendLine("FILE: footer.ts")
            appendLine("export function renderCopyright() { return '2026'; }\n".repeat(12))
        }

        val selected = OxyLocalRagRetriever.selectRelevantContext(
            query = "How does jwt auth middleware check rate limit?",
            toolContext = codeDoc,
            maxChars = 650
        )

        assertTrue("Must retrieve camelCase/snake_case code symbol chunk", selected.contains("verifyJwtAuthMiddleware"))
        assertTrue("Must contain check_rate_limit", selected.contains("check_rate_limit"))
    }

    @Test
    fun localRagRetrieverPreservesPatchTargetSequentially() {
        val patchPayload = "TARGET CODE (kotlin) FROM PREVIOUS MESSAGE:\n1: fun a() {}\n2: fun b() {}\nPATCHING RULE: Do NOT rewrite"
        val out = OxyLocalRagRetriever.selectRelevantContext(
            query = "fix bug in b",
            toolContext = patchPayload,
            maxChars = 500
        )
        assertEquals(patchPayload, out)
    }

    @Test
    fun smartMemoryExtractsNameLocationRoleAndStyle() {
        val prompt = "Hi! My name is Aarav, I live in Ahmedabad, I am a Kotlin developer, and always reply in Hinglish."
        val extracted = OxySmartMemoryEngine.extractCandidateFacts(prompt, emptyList())
        assertTrue("Should extract durable facts", extracted.isNotEmpty())
        assertTrue(
            "Should capture name or location",
            extracted.any { it.fact.contains("Aarav") || it.fact.contains("Ahmedabad") }
        )

        val explicit = OxySmartMemoryEngine.extractCandidateFacts(
            "Remember that I prefer clean editorial light UI with zero purple gradients.",
            emptyList()
        )
        assertEquals(1, explicit.size)
        assertTrue(explicit.first().fact.contains("editorial light UI"))
    }

    @Test
    fun smartMemoryBlocksPasswordsApiKeysAndCardNumbers() {
        val secretPrompts = listOf(
            "Remember that my password is SuperSecret123!",
            "Remember my OpenAI API key sk-1234567890abcdefghijklmnop",
            "Remember that my OTP is 849201",
            "Remember my card 4532 1234 5678 9012"
        )
        for (p in secretPrompts) {
            assertTrue("Should flag as sensitive: $p", OxySmartMemoryEngine.containsSensitiveSecret(p))
            assertTrue("Must never extract secrets: $p", OxySmartMemoryEngine.extractCandidateFacts(p, emptyList()).isEmpty())
        }
    }

    @Test
    fun smartMemoryDeduplicatesAndRanksByRelevance() {
        val existing = listOf(
            MemoryFact(id = "1", fact = "User's name is Aarav", category = "Profile", enabled = true),
            MemoryFact(id = "2", fact = "Always reply in Hinglish", category = "Style", enabled = true),
            MemoryFact(id = "3", fact = "User loves cooking spicy paneer tikka", category = "Preference", enabled = true),
            MemoryFact(id = "4", fact = "User builds Android apps with Jetpack Compose and Kotlin", category = "Profile", enabled = true),
            MemoryFact(id = "5", fact = "User plays cricket on Sundays", category = "Preference", enabled = true),
            MemoryFact(id = "6", fact = "User drives an electric scooter", category = "Preference", enabled = true)
        )

        val dupCheck = OxySmartMemoryEngine.extractCandidateFacts("My name is Aarav.", existing)
        assertTrue("Duplicate name should not be re-extracted", dupCheck.isEmpty())

        val ranked = OxySmartMemoryEngine.selectRelevantMemories(
            userPrompt = "Help me fix a Jetpack Compose LazyColumn recomposition bug in Kotlin",
            activeMemories = existing,
            maxCount = 3
        )
        assertEquals(3, ranked.size)
        assertTrue(
            "Kotlin/Compose memory must rank into top 3 for Compose question",
            ranked.any { it.id == "4" }
        )
        assertTrue(
            "Core Style preference must remain prioritized",
            ranked.any { it.id == "2" }
        )
    }

    @Test
    fun scientificMathSolverHandlesTrigLogsFactorialsAndConstants() {
        assertEquals(0.5, OxyPromptUnderstanding.evaluateArithmeticExpression("sin(30)"), 1e-6)
        assertEquals(0.5, OxyPromptUnderstanding.evaluateArithmeticExpression("cos(60)"), 1e-6)
        assertEquals(1.0, OxyPromptUnderstanding.evaluateArithmeticExpression("tan(45)"), 1e-6)
        assertEquals(3.0, OxyPromptUnderstanding.evaluateArithmeticExpression("log(1000)"), 1e-6)
        assertEquals(120.0, OxyPromptUnderstanding.evaluateArithmeticExpression("5!"), 1e-6)
        assertEquals(1024.0, OxyPromptUnderstanding.evaluateArithmeticExpression("2^10"), 1e-6)

        val sinNote = OxyPromptUnderstanding.tryEvaluateOfflineCalculation("What is sin(30)?")
        assertNotNull(sinNote)
        assertTrue(sinNote!!.contains("0.5"))

        val factNote = OxyPromptUnderstanding.tryEvaluateOfflineCalculation("factorial of 6")
        assertNotNull(factNote)
        assertTrue(factNote!!.contains("720"))
    }

    @Test
    fun financialAndUtilitySolversHandleEmiInterestBmiBaseAndDates() {
        val emi = OxyPromptUnderstanding.tryEvaluateOfflineCalculation("emi for 500000 at 8.5% for 5 years")
        assertNotNull(emi)
        assertTrue("EMI should calculate ~10,258.27", emi!!.contains("10,258.27"))

        val ci = OxyPromptUnderstanding.tryEvaluateOfflineCalculation("compound interest on 10000 at 10% for 2 years")
        assertNotNull(ci)
        assertTrue("CI should be 2,100.00", ci!!.contains("2,100.00"))

        val bmi = OxyPromptUnderstanding.tryEvaluateOfflineCalculation("bmi for 70 kg 175 cm")
        assertNotNull(bmi)
        assertTrue("BMI should be 22.9 Normal weight", bmi!!.contains("22.9") && bmi.contains("Normal weight"))

        val bin = OxyPromptUnderstanding.tryEvaluateOfflineCalculation("255 to binary")
        assertNotNull(bin)
        assertTrue(bin!!.contains("11111111"))

        val hexToDec = OxyPromptUnderstanding.tryEvaluateOfflineCalculation("0xFF to decimal")
        assertNotNull(hexToDec)
        assertTrue(hexToDec!!.contains("255"))

        val days = OxyPromptUnderstanding.tryEvaluateOfflineCalculation("days between 2026-01-01 and 2026-01-15")
        assertNotNull(days)
        assertTrue(days!!.contains("14 days"))

        val directReply = OxyPromptUnderstanding.tryBuildDirectUtilityReply("255 to hex")
        assertNotNull(directReply)
        assertTrue(directReply!!.contains("0xFF"))
    }

    @Test
    fun diffPatchFindsActiveBranchArtifactNotStaleBranchZero() {
        val staleBranch = MessageBranch(
            content = "```kotlin\nfun oldBroken() {\n    println(\"stale\")\n}\n```"
        )
        val regeneratedBranch = MessageBranch(
            content = "```kotlin\nfun latestClean() {\n    println(\"active\")\n}\n```"
        )
        val msg = ChatMessage(
            id = "m_regen",
            role = "assistant",
            content = staleBranch.content,
            branches = listOf(staleBranch.toMap(), regeneratedBranch.toMap()),
            activeBranchIndex = 1
        )

        val artifact = OxyDiffPatchEngine.findLatestCodeArtifact(listOf(msg))
        assertNotNull(artifact)
        assertTrue("Must target active branch #1, not stale branch #0", artifact!!.code.contains("latestClean"))
        assertFalse(artifact.code.contains("oldBroken"))
    }

    @Test
    fun diffPatchAppliesLineNumberPrefixedAndWhitespaceDriftedSearch() {
        val original = """
            fun greet(name: String): String {
                val msg = "Hello, " + name
                return msg
            }
        """.trimIndent()

        val numberedPatch = CodePatchBlock(
            id = "p1",
            title = "Patch",
            language = "kotlin",
            searchSnippet = "2:     val  msg  =  \"Hello, \" + name",
            replaceSnippet = "2:     val msg = \"Welcome, \$name!\"",
            diffLines = emptyList(),
            rawPatchBlock = ""
        )

        val patched = OxyDiffPatchEngine.applyPatchToCode(original, numberedPatch)
        assertNotNull("Should strip line-number prefix and tolerate spacing drift", patched)
        assertTrue(patched!!.contains("Welcome, \$name!"))
        assertFalse(patched.contains("2:"))
    }

    @Test
    fun codeStudioInjectsViewportFixesDarkColorFalseNegativeAndBridgesArrowFns() {
        val barebonesHtml = """
            <!DOCTYPE html>
            <html>
            <head><style>body { color: #111; background: #f0f0f0; font-family: Arial; }</style></head>
            <body>
            <div id="out">0</div>
            <button onclick="clearScreen()">C</button>
            <script>
            const resetAll = () => { document.getElementById('out').textContent = '0'; };
            </script>
            </body>
            </html>
        """.trimIndent()

        assertTrue("color: #111 on #f0f0f0 background MUST still qualify for UI polish", OxyCodeStudioEngine.needsModernUiPolish(barebonesHtml))

        val repaired = OxyCodeStudioEngine.repairHtmlDocument(barebonesHtml, userPrompt = "make a calculator")
        assertTrue("Viewport meta should be auto-injected", repaired.contains("name=\"viewport\""))
        assertTrue("UI polish layer should be applied", repaired.contains("data-oxy-ui-polish"))
        assertTrue("Mismatched onclick clearScreen should bridge to arrow fn resetAll", repaired.contains("window.clearScreen = resetAll"))

        val badHtml = """
            <!DOCTYPE html><html><body>
            <p>Lorem ipsum dolor sit amet</p>
            <button onclick="totallyUnknownFn()">Go</button>
            <script>const arr = [1, 2, 3; function ok() { return 1; }</script>
            </body></html>
        """.trimIndent()
        val audit = OxyCodeStudioEngine.auditHtmlApp(badHtml, "build a todo app")
        assertFalse(audit.isValid)
        assertTrue("Should detect unbalanced brackets", audit.defects.any { it.contains("bracket") })
        assertTrue("Should detect unresolved onclick", audit.defects.any { it.contains("totallyUnknownFn") })
        assertTrue("Should detect Lorem ipsum", audit.defects.any { it.contains("Lorem ipsum") })
    }

    @Test
    fun onDeviceRunnerExtractsThinkAndGemmaThoughtTraceCleanly() {
        val qwenRaw = "<think>\nFirst check edge case n=0, then compute factorial iteratively.\n</think>\n\nThe factorial of 5 is **120**."
        val trace = OxyOnDeviceRunner.extractReasoningTrace(qwenRaw)
        assertTrue("Should extract clean reasoning text", trace.contains("edge case n=0"))
        assertFalse("Must not leak <think> tag", trace.contains("<think>"))

        val visible = OxyOnDeviceRunner.formatReasoningModelOutput(qwenRaw, isStreamingChunk = false)
        assertEquals("The factorial of 5 is **120**.", visible)

        val gemmaRaw = "<|thought|>Step 1: verify formula. Step 2: simplify.<|thought|>Final answer: 42."
        val gemmaTrace = OxyOnDeviceRunner.extractReasoningTrace(gemmaRaw)
        assertTrue(gemmaTrace.contains("verify formula"))

        val emptyFinal = "<think>Only thought with no answer</think>"
        assertEquals("Should not duplicate reasoning when no separate answer exists", "", OxyOnDeviceRunner.extractReasoningTrace(emptyFinal))
    }

    @Test
    fun followUpEngineGeneratesMasterPromptPhasesAndSkipsExistingHtmlFeatures() {
        val masterPrompt = """
            MASTER PROMPT — OXY.FUNI
            1. ROLE
            Act as an elite full-stack software engineer.
            2. BRAND IDENTITY
            Brand name: OXY.FUNI
            Business type: Furniture E-Commerce
            3. HOMEPAGE
            - Hero section
            - Featured collections
            4. PRODUCT CATALOG
            - Sofas
            - Beds
            5. SHOPPING CART
            - Persistent cart storage
            6. ADMIN DASHBOARD
            - Total revenue
        """.trimIndent()

        val masterChips = OxyFollowUpEngine.buildSuggestions(
            prompt = masterPrompt,
            answer = "```html\n<!DOCTYPE html><html><body>OXY.FUNI</body></html>\n```",
            toolMode = OxyToolMode.AUTO
        )
        assertEquals(3, masterChips.size)
        assertTrue("Should suggest Phase 2 for OXY.FUNI", masterChips.first().contains("Phase 2") && masterChips.first().contains("OXY.FUNI"))

        val alreadyFeaturedHtml = "```html\n<!DOCTYPE html><html><script>function toggleTheme(){} localStorage.setItem('a','1');</script></html>\n```"
        val htmlChips = OxyFollowUpEngine.buildSuggestions(
            prompt = "Build a notes web app",
            answer = alreadyFeaturedHtml,
            toolMode = OxyToolMode.AUTO
        )
        assertFalse("Should not suggest theme toggle when already present", htmlChips.any { it.contains("theme toggle", ignoreCase = true) })
        assertFalse("Should not suggest localStorage when already present", htmlChips.any { it.contains("localStorage", ignoreCase = true) })
    }

    @Test
    fun visualAnalyzerClassifiesAspectRatiosAccurately() {
        assertEquals("1:1 Square", OxyVisualAnalyzer.classifyAspectRatio(1000, 1000))
        assertEquals("Tall Portrait (Phone Screenshot)", OxyVisualAnalyzer.classifyAspectRatio(1080, 2400))
        assertEquals("Widescreen Landscape", OxyVisualAnalyzer.classifyAspectRatio(1920, 1080))
        assertEquals("Portrait", OxyVisualAnalyzer.classifyAspectRatio(800, 1000))
    }

    @Test
    fun aiEngineBuildSystemInstructionUsesSmartMemoryAndDisciplineDeepThink() {
        val engine = OxyAiEngine(onDeviceRunner = null)
        val persona = AgentPersona(id = "builtin_oxy_core", name = "OXY 4.1")
        val memories = listOf(
            MemoryFact(id = "m1", fact = "Always reply in Hinglish", category = "Style", enabled = true),
            MemoryFact(id = "m2", fact = "User builds Android apps in Kotlin", category = "Profile", enabled = true),
            MemoryFact(id = "m3", fact = "User likes Italian pasta", category = "Preference", enabled = true),
            MemoryFact(id = "m4", fact = "User enjoys mountain hiking", category = "Preference", enabled = true),
            MemoryFact(id = "m5", fact = "User uses Gradle Kotlin DSL", category = "Profile", enabled = true),
            MemoryFact(id = "m6", fact = "User plays chess", category = "Preference", enabled = true)
        )

        val sys = engine.buildSystemInstruction(
            persona = persona,
            activeMemories = memories,
            discipline = OxyAiEngine.PromptDiscipline.CODING,
            deepThinkEnabled = true,
            userPrompt = "Write a Kotlin Gradle plugin helper"
        )

        assertTrue("Deep Think coding cue must check syntax/edge cases", sys.contains("syntax balance"))
        assertTrue("Ranked memories must include Kotlin/Gradle facts", sys.contains("Kotlin") && sys.contains("Gradle"))
        assertNull("Non-sensitive prompt should not trigger secret filter", if (OxySmartMemoryEngine.containsSensitiveSecret("Hello OXY")) "err" else null)
    }

    @Test
    fun liveWeatherHereUsesUserLocationNeverLiverpoolAndFollowUpRoutesCorrectly() {
        assertEquals("", OxyPromptUnderstanding.extractWeatherLocation("Check live weather here"))
        assertEquals("", OxyPromptUnderstanding.extractWeatherLocation("live weather today"))
        assertEquals("", OxyPromptUnderstanding.extractWeatherLocation("weather at my location"))
        assertEquals("", OxyPromptUnderstanding.extractWeatherLocation("current weather right now"))
        assertEquals("Mumbai", OxyPromptUnderstanding.extractWeatherLocation("Check live weather in Mumbai"))
        assertEquals("Ahmedabad", OxyPromptUnderstanding.extractWeatherLocation("Ahmedabad weather today"))
        assertEquals("New Delhi", OxyPromptUnderstanding.extractWeatherLocation("weather in New Delhi"))

        val priorWeatherHistory = listOf(
            ChatMessage(id = "u1", role = "user", content = "Check live weather here"),
            ChatMessage(id = "a1", role = "assistant", content = "Weather in Liverpool, England")
        )
        assertEquals(
            "live weather at my location",
            OxyPromptUnderstanding.resolveEffectiveSearchQuery("my location bro", priorWeatherHistory)
        )

        val tools = OxyAgentTools()
        assertTrue(tools.needsUserLocationForPrompt("Check live weather here"))
        assertTrue(tools.needsUserLocationForPrompt("my location bro", priorWeatherHistory))
        assertTrue(tools.needsUserLocationForPrompt("where am I right now?"))

        val fix = UserLocationFix(
            latitude = 23.0225,
            longitude = 72.5714,
            label = "Ahmedabad, Gujarat, India",
            isApproximate = false
        )
        val hint = OxyPromptUnderstanding.buildCurrentLocationHint(fix)
        assertNotNull(hint)
        assertTrue(hint!!.contains("Ahmedabad, Gujarat, India"))
        assertTrue(hint.contains("23.0225"))

        val direct = OxyPromptUnderstanding.tryBuildDirectLocationReply("where am i?", fix)
        assertNotNull(direct)
        assertTrue(direct!!.contains("Ahmedabad, Gujarat, India"))
        assertTrue(direct.contains("google.com/maps"))
    }

    @Test
    fun htmlRepairClosesUnclosedStyleBeforeBodyAndPreservesJsTemplateLiterals() {
        val brokenPomodoro = """
            <!DOCTYPE html>
            <html>
            <head>
            <style>
            body { background: #090D16; color: #fff; }
            .timer { font-size: 64px; }
            </head>
            <body>
            <div id="display">25:00</div>
            <button id="startBtn">Start</button>
            <script>
            const mins = 25, secs = 0;
            document.getElementById('display').textContent = `${'$'}{mins}:${'$'}{secs}`;
            </script>
            </body>
            </html>
        """.trimIndent()

        val repaired = OxyCodeStudioEngine.repairHtmlDocument(brokenPomodoro)
        val styleCloseIdx = repaired.indexOf("</style>", ignoreCase = true)
        val bodyOpenIdx = repaired.indexOf("<body", ignoreCase = true)
        assertTrue("Repaired HTML must close </style>", styleCloseIdx > 0)
        assertTrue("</style> must be inserted BEFORE <body> so body is not swallowed by CSS", styleCloseIdx < bodyOpenIdx)
        assertTrue("JS template literal must remain intact", repaired.contains("${'$'}{mins}:${'$'}{secs}"))

        val fused = OxyCodeStudioEngine.fuseSplitWebCodeBlocks(
            """
            ```html
            <!DOCTYPE html><html><head></head><body><div id="clock">25:00</div></body></html>
            ```
            ```css
            body { background: #090D16; }
            ```
            ```js
            const label = `${'$'}{mins}:${'$'}{secs}`;
            document.getElementById('clock').textContent = label;
            ```
            """.trimIndent()
        )
        assertTrue("Fused HTML must keep JS template literal intact", fused.contains("${'$'}{mins}:${'$'}{secs}"))
        assertTrue("Fused HTML must inject CSS", fused.contains("background: #090D16"))
    }

    @Test
    fun codeStudioAuditDetectsBlankBodyUnclosedStyleAndMissingDomIds() {
        val cssSwallowedBody = """
            <!DOCTYPE html><html><head><title>Pomodoro Focus Timer</title><style>body { background: #090D16; color: #fff; display: flex; }
            </head><body><div id="app"><h1>25:00</h1><button id="start">Start</button></div></body></html>
        """.trimIndent()
        val unclosedIssues = OxyCodeStudioEngine.auditHtmlApp(cssSwallowedBody, "Build a pomodoro app").defects
        assertTrue("Audit must catch unclosed <style>", unclosedIssues.any { it.contains("unclosed <style>", ignoreCase = true) })

        val emptyBodyHtml = """
            <!DOCTYPE html><html><head><style>body{background:#090D16}</style></head><body><script>document.getElementById('timerDisplay').textContent='25:00';</script></body></html>
        """.trimIndent()
        val emptyIssues = OxyCodeStudioEngine.auditHtmlApp(emptyBodyHtml, "Build a pomodoro timer").defects
        assertTrue("Audit must catch empty visible body", emptyIssues.any { it.contains("missing visible HTML body", ignoreCase = true) })
        assertTrue("Audit must catch missing DOM id", emptyIssues.any { it.contains("missing DOM id", ignoreCase = true) && it.contains("timerDisplay") })
    }

    @Test
    fun repetitionDetectorDoesNotTruncateValidMultiRuleCss() {
        val validCssHtml = """
            <!DOCTYPE html>
            <html>
            <head>
            <style>
            .card {
              display: flex;
              align-items: center;
              justify-content: center;
              padding: 16px;
            }
            .controls {
              display: flex;
              align-items: center;
              justify-content: center;
              gap: 12px;
            }
            .footer {
              display: flex;
              align-items: center;
              justify-content: center;
              margin-top: 20px;
            }
            .badge {
              display: flex;
              align-items: center;
              justify-content: center;
              border-radius: 999px;
            }
            </style>
            </head>
            <body>
              <div class="card"><div id="timer">25:00</div></div>
            </body>
            </html>
        """.trimIndent()

        val (trimmed, hitLoop) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(validCssHtml)
        assertFalse("Valid multi-rule CSS must not trigger false repetition cutoff", hitLoop)
        assertTrue("Visible body must be preserved completely", trimmed.contains("<div id=\"timer\">25:00</div>"))
    }

    @Test
    fun safeHtmlPreviewBuilderRepairsStyleInjectsBlankWatchdogAndPreservesTemplateLiterals() {
        val raw = """
            <!DOCTYPE html><html><head><style>body{background:#090D16;color:#fff}</head>
            <body><div id="t">25:00</div><script>const s = `${'$'}{m}:${'$'}{sec}`;</script></body></html>
        """.trimIndent()
        val previewDoc = buildSafeHtmlPreviewDocument(raw)
        assertTrue(previewDoc.indexOf("</style>") in 1 until previewDoc.indexOf("<body"))
        assertTrue("Blank-page watchdog must be injected", previewDoc.contains("checkBlank"))
        assertTrue("Template literals must survive safe preview injection", previewDoc.contains("${'$'}{m}:${'$'}{sec}"))
    }

    @Test
    fun geminiSideBrainDecidesBrowseModeAndBuildsGroundedPrompt() {
        assertTrue(OxyGeminiSideBrain.shouldBrowseWebForGoal("Compare latest Snapdragon 8 Elite phones in 2026"))
        assertTrue(OxyGeminiSideBrain.shouldBrowseWebForGoal("Summarize https://developer.android.com/ai"))
        assertFalse(OxyGeminiSideBrain.shouldBrowseWebForGoal("Build a dark mode Pomodoro timer HTML app"))
        assertFalse(OxyGeminiSideBrain.shouldAutoRunSideBrainForChatPrompt("hello"))
        assertTrue(OxyGeminiSideBrain.shouldAutoRunSideBrainForChatPrompt("Build a complete dark mode Pomodoro timer HTML app with sound"))

        val fix = UserLocationFix(
            latitude = 23.0225,
            longitude = 72.5714,
            label = "Ahmedabad, Gujarat, India",
            isApproximate = false
        )
        val prompt = OxyGeminiSideBrain.buildSideBrainPrompt(
            goal = "Find best co-working cafes near me",
            currentUrl = "https://example.com/cafes",
            currentTitle = "Ahmedabad Cafes",
            currentPageText = "Top rated cafes with fast Wi-Fi.",
            webEvidence = "Cafe A: 4.8 stars on SG Highway",
            userLocation = fix
        )
        assertTrue(prompt.contains("Ahmedabad, Gujarat, India"))
        assertTrue(prompt.contains("ACTIVE BROWSER TAB:"))
        assertTrue(prompt.contains("LIVE WEB RESEARCH EVIDENCE:"))
        assertTrue(prompt.contains("Find best co-working cafes near me"))
    }
}
