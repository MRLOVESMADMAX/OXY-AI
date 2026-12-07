package com.example

import com.example.agent.CloudTurnIntent
import com.example.agent.OxyAgentTools
import com.example.agent.OxyAiEngine
import com.example.agent.OxyCodeStudioEngine
import com.example.agent.OxyDiffPatchEngine
import com.example.agent.OxyFollowUpEngine
import com.example.agent.OxyGeminiSideBrain
import com.example.agent.OxyLocalRagRetriever
import com.example.agent.OxyMasterPromptArchitect
import com.example.agent.OxyOnDeviceRunner
import com.example.agent.OxyProjectWorkspaceManager
import com.example.agent.OxyPromptUnderstanding
import com.example.agent.OxySmartMemoryEngine
import com.example.agent.OxyTaskIntent
import com.example.agent.PatchApplyResult
import com.example.core.UserLocationFix
import com.example.data.model.ChatMessage
import com.example.data.model.MemoryFact
import com.example.data.model.OxyBuiltInDefaults
import com.example.data.model.OxyToolMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive end-to-end stress test covering every AI subsystem in OXY 4.1:
 * cloud & local intent routing, prompt assembly, privacy isolation, on-device
 * Gemma/Qwen controls, stop-token & loop detection, Code Studio repair & fusion,
 * multi-file workspace preservation, diff-patch engine, Smart Memory security,
 * RAG retrieval, tool routing, Master Prompt Architect, follow-ups, and error sanitization.
 */
class OxyFullAiSuiteTest {

    private val corePersona = OxyBuiltInDefaults.builtInPersonas.first()
    private val sideBrain = OxyGeminiSideBrain()
    private val tools = OxyAgentTools()

    @Test
    fun cloudIntentRoutingHandlesConfirmationsQaBulletsMultimodalAndPostDeliveryAcks() {
        // 1. Plain conceptual Q&A with bullet list mentioning HTML/CSS must NOT fake a pending code offer
        val htmlQaHistory = listOf(
            ChatMessage(id = "u1", role = "user", content = "What is HTML?"),
            ChatMessage(
                id = "a1",
                role = "assistant",
                content = "HTML stands for HyperText Markup Language:\n- Structures web pages\n- Works alongside CSS and JavaScript"
            )
        )
        assertFalse(
            "Plain conceptual Q&A bullet list must not trigger pending code offer",
            OxyGeminiSideBrain.hasPendingCodeOfferInHistory(htmlQaHistory)
        )
        assertEquals(
            CloudTurnIntent.CASUAL_ACK_OR_GREETING,
            OxyGeminiSideBrain.classifyCloudTurnIntent("ok", recentHistory = htmlQaHistory)
        )
        assertEquals(
            CloudTurnIntent.CASUAL_ACK_OR_GREETING,
            OxyGeminiSideBrain.classifyCloudTurnIntent("got it", recentHistory = htmlQaHistory)
        )

        // 2. Real pending build proposal with question MUST trigger immediate execution on casual confirmations
        val calcProposalHistory = listOf(
            ChatMessage(id = "u1", role = "user", content = "make a scientific calculator"),
            ChatMessage(
                id = "a1",
                role = "assistant",
                content = "I can build that with sin/cos/tan, history log, keyboard shortcuts, and theme toggle. Ready for me to generate the complete HTML, CSS, and JavaScript code?"
            )
        )
        assertTrue(OxyGeminiSideBrain.hasPendingCodeOfferInHistory(calcProposalHistory))
        listOf(
            "yes", "ok", "all", "do it", "make it", "go ahead", "confirm", "build it",
            "no other preference just built it", "all confirm now do stop yap",
            "genrate from scratch", "normal features", "kar do", "bana do"
        ).forEach { reply ->
            assertEquals(
                "Confirmation '$reply' must immediately authorize CODE_OR_UI_REQUEST",
                CloudTurnIntent.CODE_OR_UI_REQUEST,
                OxyGeminiSideBrain.classifyCloudTurnIntent(reply, recentHistory = calcProposalHistory)
            )
        }

        // 3. Declining or thanking after a proposal still does NOT force code
        assertEquals(
            CloudTurnIntent.CASUAL_ACK_OR_GREETING,
            OxyGeminiSideBrain.classifyCloudTurnIntent("thanks", recentHistory = calcProposalHistory)
        )

        // 4. Multimodal image attachments must NEVER be downgraded to CASUAL_ACK_OR_GREETING
        assertEquals(
            CloudTurnIntent.QUESTION_OR_DISCUSSION,
            OxyGeminiSideBrain.classifyCloudTurnIntent("", hasAttachedImage = true)
        )
        assertEquals(
            CloudTurnIntent.QUESTION_OR_DISCUSSION,
            OxyGeminiSideBrain.classifyCloudTurnIntent("ok", hasAttachedImage = true)
        )
        assertEquals(
            CloudTurnIntent.CODE_OR_UI_REQUEST,
            OxyGeminiSideBrain.classifyCloudTurnIntent("recreate this UI in HTML", hasAttachedImage = true)
        )

        // 5. Identity questions vs normal questions
        assertEquals(CloudTurnIntent.IDENTITY_QUERY, OxyGeminiSideBrain.classifyCloudTurnIntent("who made you?"))
        assertEquals(CloudTurnIntent.IDENTITY_QUERY, OxyGeminiSideBrain.classifyCloudTurnIntent("tum kaun ho"))
        assertEquals(CloudTurnIntent.QUESTION_OR_DISCUSSION, OxyGeminiSideBrain.classifyCloudTurnIntent("Explain quantum entanglement"))
        assertEquals(CloudTurnIntent.QUESTION_OR_DISCUSSION, OxyGeminiSideBrain.classifyCloudTurnIntent("weather in Tokyo"))
    }

    @Test
    fun cloudPromptAssemblyIsolatesLocationMemoriesAndInjectsThemeOnConfirmedBuilds() {
        val sampleLocation = UserLocationFix(
            latitude = 23.0225,
            longitude = 72.5714,
            label = "Ahmedabad, Gujarat",
            isApproximate = false
        )
        val memories = listOf(
            MemoryFact(id = "m1", fact = "User lives in Ahmedabad, Gujarat", category = "Profile", enabled = true),
            MemoryFact(id = "m2", fact = "User prefers clean dark minimal UI", category = "Style", enabled = true)
        )
        val calcProposalHistory = listOf(
            ChatMessage(id = "u1", role = "user", content = "build a calculator app"),
            ChatMessage(id = "a1", role = "assistant", content = "Would you like me to generate the complete HTML calculator now?")
        )

        val confirmedCodePrompt = sideBrain.buildMainChatPrompt(
            userPrompt = "do it",
            toolMode = OxyToolMode.AUTO,
            toolContext = "",
            persona = corePersona,
            activeMemories = memories,
            recentHistory = calcProposalHistory,
            activeProjectContext = null,
            userLocation = sampleLocation,
            preferredWebUiThemeId = "obsidian_glass"
        )
        assertFalse("Coding prompt must NEVER leak GPS city", confirmedCodePrompt.contains("Ahmedabad"))
        assertTrue("Confirmed web build must include EXECUTION DIRECTIVE", confirmedCodePrompt.contains("EXECUTION DIRECTIVE"))
        assertTrue("Confirmed web build must preserve preferred Web UI theme", confirmedCodePrompt.contains("PREFERRED WEB UI VISUAL STYLE"))
        assertFalse("Must never force OXY identity greeting on coding turn", confirmedCodePrompt.contains("I am OXY 4.1"))

        val localQueryPrompt = sideBrain.buildMainChatPrompt(
            userPrompt = "best coffee shops near me",
            toolMode = OxyToolMode.SEARCH,
            toolContext = "",
            persona = corePersona,
            activeMemories = memories,
            recentHistory = emptyList(),
            activeProjectContext = null,
            userLocation = sampleLocation,
            preferredWebUiThemeId = "obsidian_glass"
        )
        assertTrue("Local 'near me' prompt MUST receive real location context", localQueryPrompt.contains("Ahmedabad"))
    }

    @Test
    fun onDeviceRunnerSpeedBudgetsStopMarkersReasoningTagsAndLoopDetectionWorkCleanly() {
        // 1. Big-core thread pinning & 4K KV >= 2048 output token reserve
        val threads = OxyOnDeviceRunner.computeOptimalBigCoreThreads()
        assertTrue("Big-core thread cap must be in 2..4 (was $threads)", threads in 2..4)
        assertTrue(
            "4K KV budget must reserve >= 2048 output tokens for single-file HTML apps",
            OxyOnDeviceRunner.computeOutputReserveTokens(4096) >= 2048
        )
        assertEquals(0.25f, OxyOnDeviceRunner.minSafeTemperatureForModel("gemma3-1b-it-int4.task", isCodingTask = true))
        assertEquals(0.35f, OxyOnDeviceRunner.minSafeTemperatureForModel("gemma3-1b-it-int4.task", isCodingTask = false))

        // 2. Qwen3 /no_think automatic control when Deep Think is OFF
        assertTrue(OxyOnDeviceRunner.applySystemPromptControls("Be concise.", "qwen3-1.7b.litertlm", false).contains("/no_think"))
        assertFalse(OxyOnDeviceRunner.applySystemPromptControls("Be concise.", "qwen3-1.7b.litertlm", true).contains("/no_think"))
        assertFalse(OxyOnDeviceRunner.applySystemPromptControls("Be concise.", "gemma3-1b-it-int4.task", false).contains("/no_think"))

        // 3. Hard stop markers (<end_of_turn>, <eos>, <|im_end|>) cut cleanly
        val gemmaStop = OxyOnDeviceRunner.extractCleanPrefixBeforeStop("Hello there!<end_of_turn>\n<start_of_turn>user\nFake next turn")
        assertTrue(gemmaStop.hitStopMarker)
        assertEquals("Hello there!", gemmaStop.cleanText)

        val eosStop = OxyOnDeviceRunner.extractCleanPrefixBeforeStop("Done.<eos>extra garbage")
        assertTrue(eosStop.hitStopMarker)
        assertEquals("Done.", eosStop.cleanText)

        // 4. Reasoning trace extraction for <think>...</think> and Gemma 4 <|thought|>...<|thought|>
        val qwenThoughtRaw = "<think>First compute 12 * 12 = 144, then verify.</think>\nThe answer is 144."
        val qwenCleaned = OxyOnDeviceRunner.extractCleanPrefixBeforeStop(qwenThoughtRaw)
        assertEquals("The answer is 144.", qwenCleaned.cleanText)
        assertTrue(OxyOnDeviceRunner.extractReasoningTrace(qwenThoughtRaw).contains("12 * 12"))

        val gemma4ThoughtRaw = "<|thought|>Plan layout with grid and touch buttons.<|thought|>Here is your UI."
        assertEquals("Here is your UI.", OxyOnDeviceRunner.extractCleanPrefixBeforeStop(gemma4ThoughtRaw).cleanText)
        assertTrue(OxyOnDeviceRunner.extractReasoningTrace(gemma4ThoughtRaw).contains("Plan layout"))

        // 5. Repetition loop detector catches degenerate loops but spares valid CSS/HTML closers
        val degenerate = "function init() {\n  console;\n  console;\n  console;\n  console;\n"
        val (trimmedLoop, hitLoop) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(degenerate)
        assertTrue("Must catch repeated console; loop", hitLoop)
        assertFalse(trimmedLoop.contains("console;"))

        val validCssAndHtml = """
            <style>
            .a { display: flex; align-items: center; }
            .b { display: flex; align-items: center; }
            </style>
            <div>
              <div>
                <div>
                  <button>1</button>
                </div>
              </div>
            </div>
        """.trimIndent()
        assertFalse("Must NOT falsely flag valid nested HTML/CSS", OxyOnDeviceRunner.detectAndTrimRepetitionLoop(validCssAndHtml).second)

        // 6. Escaped newline sanitizer fixes JSON-escaped output without corrupting normal code with "\n" literals
        val escapedCode = "```html\\n<!DOCTYPE html>\\n<html><body>Hi</body></html>\\n```"
        assertTrue(OxyOnDeviceRunner.sanitizeEscapedModelOutput(escapedCode).contains("\n<!DOCTYPE html>\n"))
        val normalCode = "fun main() {\n  println(\"a\\nb\")\n  println(\"c\\nd\")\n  println(\"e\")\n}"
        assertEquals(normalCode, OxyOnDeviceRunner.sanitizeEscapedModelOutput(normalCode))
    }

    @Test
    fun codeStudioFusesUnlabeledBlocksPreservesMultiFileWorkspaceAndRepairsBrokenHtml() {
        // 1. Unlabeled split html/css/js fuses into ONE Live-Preview-ready html block
        val unlabeledSplit = """
            Here is your app:
            ```html
            <!DOCTYPE html>
            <html><head><link rel="stylesheet" href="style.css"></head>
            <body><button id="go">Click</button><script src="app.js"></script></body></html>
            ```
            ```css
            body { background: #111; color: #fff; }
            ```
            ```js
            const label = `Hello ${'$'}{1 + 1}`;
            document.getElementById('go').onclick = () => console.log(label);
            ```
        """.trimIndent()
        val fused = OxyCodeStudioEngine.fuseSplitWebCodeBlocks(unlabeledSplit)
        assertTrue("Fused output must inline <style>", fused.contains("<style>"))
        assertTrue("Fused output must inline <script>", fused.contains("<script>"))
        assertTrue("Fused output must preserve JS template literals", fused.contains("\${1 + 1}"))
        assertFalse("Fused output must strip broken relative CSS link", fused.contains("href=\"style.css\""))

        // 2. Explicit multi-file workspace fences MUST NOT be fused together
        val multiFileWorkspaceReply = """
            Updated your project files:
            ```html index.html
            <!DOCTYPE html>
            <html><head><link rel="stylesheet" href="styles.css"></head><body><h1>Hi</h1><script src="app.js"></script></body></html>
            ```
            ```css styles.css
            body { margin: 0; background: #0f172a; }
            ```
            ```js app.js
            console.log('ready');
            ```
        """.trimIndent()
        val preserved = OxyCodeStudioEngine.fuseSplitWebCodeBlocks(multiFileWorkspaceReply)
        assertEquals("Multi-file project fences must remain separate", multiFileWorkspaceReply, preserved)
        val parsedActions = OxyProjectWorkspaceManager.parseProjectFileActions(preserved, existingFiles = emptyList())
        assertEquals(3, parsedActions.size)

        // 3. Broken HTML repair: unclosed <style>, unclosed <script> brace, missing </body></html>, duplicate let/const
        val brokenHtml = """
            <!DOCTYPE html>
            <html>
            <head><style>body { color: #fff; .card { padding: 12px; </head>
            <body>
              <div id="out">0</div>
              <script>
                const out = document.getElementById('out');
                let out = document.getElementById('out');
                function bump() {
                  out.textContent = '1';
        """.trimIndent()
        val repaired = OxyCodeStudioEngine.repairHtmlDocument(brokenHtml, userPrompt = "build a counter web app")
        assertTrue("Must close </style> before </head>", repaired.indexOf("</style>") < repaired.indexOf("</head>"))
        assertTrue("Must close </script>", repaired.contains("</script>"))
        assertTrue("Must close </body>", repaired.contains("</body>"))
        assertTrue("Must close </html>", repaired.contains("</html>"))
        assertTrue("Must inject responsive viewport meta", repaired.contains("name=\"viewport\""))

        // 4. Path traversal defense in workspace manager
        assertNull(OxyProjectWorkspaceManager.sanitizeRelativeFilePath("../../etc/passwd"))
        assertNull(OxyProjectWorkspaceManager.sanitizeRelativeFilePath(".env"))
        assertEquals("src/app.js", OxyProjectWorkspaceManager.sanitizeRelativeFilePath("./src/app.js"))
    }

    @Test
    fun diffPatchEngineParsesAppliesAndProtectsNonCodeTurns() {
        val originalMessage = """
            Here is your script:
            ```kotlin
            fun greet(name: String): String {
                val prefix = "Hi"
                return "${'$'}prefix, ${'$'}name"
            }
            ```
        """.trimIndent()

        val patchReply = """
            Fixed greeting prefix:
            ```oxy-patch
            LANGUAGE: kotlin
            <<<<<<< SEARCH
            2:     val prefix = "Hi"
            =======
            2:     val prefix = "Hello"
            >>>>>>> REPLACE
            ```
        """.trimIndent()

        val patches = OxyDiffPatchEngine.parsePatchBlocks(patchReply)
        assertEquals(1, patches.size)
        val applied = OxyDiffPatchEngine.applyPatchToMessage(originalMessage, patches.first())
        assertTrue("Line-numbered SEARCH/REPLACE patch must apply cleanly", applied is PatchApplyResult.Success)
        val updated = (applied as PatchApplyResult.Success).updatedCodeBlock
        assertTrue(updated.contains("val prefix = \"Hello\""))
        assertFalse(updated.contains("2: "))

        val artifact = OxyDiffPatchEngine.findLatestCodeArtifact(
            listOf(ChatMessage(id = "a1", role = "assistant", content = originalMessage))
        )
        assertNotNull(artifact)
        assertTrue(OxyDiffPatchEngine.shouldUseDiffPatchPrompt("fix the greeting bug", artifact))
        assertFalse(OxyDiffPatchEngine.shouldUseDiffPatchPrompt("build a new calculator from scratch", artifact))
        assertFalse(OxyDiffPatchEngine.shouldUseDiffPatchPrompt("fix my grammar in this email", artifact))
        assertFalse(OxyDiffPatchEngine.shouldUseDiffPatchPrompt("write a python sorting function", artifact))
    }

    @Test
    fun smartMemoryBlocksSecretsAndRagRanksRelevantContext() {
        // 1. Secret blocking
        assertTrue(OxySmartMemoryEngine.containsSensitiveSecret("My API key is sk-abcdef1234567890abcd"))
        assertTrue(OxySmartMemoryEngine.containsSensitiveSecret("Remember my password is hunter2"))
        assertTrue(OxySmartMemoryEngine.containsSensitiveSecret("My card is 4111 1111 1111 1111"))
        assertTrue(
            OxySmartMemoryEngine.extractCandidateFacts(
                "Remember that my api key is AIzaSyDummySecretKey1234567890",
                emptyList()
            ).isEmpty()
        )

        // 2. Clean extraction + deduplication
        val extracted = OxySmartMemoryEngine.extractCandidateFacts(
            "My name is Aarav and I always reply in Hinglish.",
            emptyList()
        )
        assertTrue(extracted.any { it.fact.contains("Aarav") })
        val dupAttempt = OxySmartMemoryEngine.extractCandidateFacts(
            "Call me Aarav please",
            listOf(MemoryFact(id = "1", fact = "User's name is Aarav", category = "Profile", enabled = true))
        )
        assertTrue("Duplicate memory must be filtered out", dupAttempt.isEmpty())

        // 3. Local RAG BM25 retrieval ranks matching chunks first when payload exceeds maxChars
        val doc = buildString {
            appendLine("## Chapter 1: Gardening Basics")
            appendLine("Water indoor and outdoor plants every morning with lukewarm water, check soil drainage, and provide indirect sunlight across seasonal temperature swings for healthy roots and stems. ".repeat(4))
            appendLine()
            appendLine("## Chapter 2: Kotlin Coroutines")
            appendLine("Use viewModelScope and Dispatchers.IO for non-blocking network calls, structured concurrency, and StateFlow for reactive Jetpack Compose UI updates without leaking jobs.")
            appendLine()
            appendLine("## Chapter 3: Cooking Pasta")
            appendLine("Boil generously salted water for 10 minutes before draining al dente pasta and tossing with olive oil, fresh basil, garlic, and roasted cherry tomatoes. ".repeat(4))
        }
        val retrieved = OxyLocalRagRetriever.selectRelevantContext(
            query = "How to use StateFlow and Dispatchers.IO in Kotlin Coroutines?",
            toolContext = doc,
            maxChars = 420
        )
        assertTrue("RAG must retrieve the Kotlin Coroutines passage", retrieved.contains("Dispatchers.IO"))
    }

    @Test
    fun toolsUtilitiesMasterPromptFollowUpsAndContinuationMergeWorkReliably() {
        // 1. Tool routing: pure coding prompt with "2026" must NOT trigger unnecessary web search
        assertEquals(
            OxyToolMode.AUTO,
            tools.resolveEffectiveMode("Build a 2026 calendar HTML web app", OxyToolMode.AUTO, false, null)
        )
        assertEquals(
            OxyToolMode.SEARCH,
            tools.resolveEffectiveMode("Best Android flagship phones 2026", OxyToolMode.AUTO, false, null)
        )
        assertEquals(
            OxyToolMode.GITHUB,
            tools.resolveEffectiveMode("Review https://github.com/JetBrains/kotlin", OxyToolMode.AUTO, false, null)
        )
        assertEquals(
            OxyToolMode.DEEP_RESEARCH,
            tools.resolveEffectiveMode("Deep research on LiteRT GPU delegates", OxyToolMode.AUTO, false, null)
        )

        // 2. Offline deterministic calculator / math solver
        val calc = OxyPromptUnderstanding.tryEvaluateOfflineCalculation("What is 25 * 16 + 40?")
        assertNotNull("Offline solver must compute 25*16+40", calc)
        assertTrue("Expected 440 in '$calc'", calc!!.contains("440"))

        // 3. Master Prompt distillation preserves negative guardrails and title
        val masterSpecPrompt = """
            MASTER PROMPT — NOVA COMMERCE
            1. ROLE
            Act as a Principal Full-Stack Engineer building an e-commerce platform.
            2. BRAND IDENTITY
            Brand name: NOVA Commerce
            Business type: Modern E-Commerce Storefront
            3. STRICT DESIGN RULES
            - NO purple gradients anywhere in the UI
            - NEVER trust client prices during checkout
            - Palette #0F172A and #F59E0B
            4. TECH STACK
            - Next.js, TypeScript, Tailwind CSS, PostgreSQL, Stripe
        """.trimIndent()
        val distilled = OxyMasterPromptArchitect.distillMasterSpec(masterSpecPrompt)
        assertNotNull("Must recognize structured Master Prompt", distilled)
        assertEquals("NOVA Commerce", distilled!!.brandOrTitle)
        assertTrue(distilled.hardNegativeConstraints.any { it.contains("NO purple gradients", ignoreCase = true) })
        assertTrue(distilled.requestedStack.contains("Next.js"))

        // 4. Context-aware follow-up chips suppress on casual acks/identity and skip already-built features
        assertTrue(OxyFollowUpEngine.buildSuggestions("ok", "Sure!", OxyToolMode.AUTO).isEmpty())
        assertTrue(OxyFollowUpEngine.buildSuggestions("who are you?", "I am OXY 4.1.", OxyToolMode.AUTO).isEmpty())
        val calcChips = OxyFollowUpEngine.buildSuggestions(
            prompt = "Build a scientific calculator",
            answer = "```html\n<!DOCTYPE html><html><body><script>function toggleTheme(){} window.addEventListener('keydown',()=>{});</script></body></html>\n```",
            toolMode = OxyToolMode.AUTO
        )
        assertTrue(calcChips.isNotEmpty())
        assertFalse("Must not suggest keyboard shortcuts when keydown already exists", calcChips.any { it.contains("keyboard", ignoreCase = true) })
        assertFalse("Must not suggest theme toggle when toggleTheme already exists", calcChips.any { it.contains("theme", ignoreCase = true) })

        // 5. Continuation overlap merge stitches cleanly without duplicating overlapping lines
        val existing = "```html\n<!DOCTYPE html>\n<html>\n<body>\n<button id=\"b1\">1</button>\n"
        val continuation = "<button id=\"b1\">1</button>\n<button id=\"b2\">2</button>\n</body>\n</html>\n```"
        val merged = OxyAiEngine.smartMergeContinuation(existing, continuation)
        assertFalse(merged.restartedFromBeginning)
        assertEquals(1, Regex("""id="b1"""").findAll(merged.mergedText).count())
        assertTrue(merged.mergedText.contains("""id="b2""""))
        assertFalse(OxyGeminiSideBrain.isLikelyTruncatedResponse(merged.mergedText))

        // 6. Terminal JSON extraction & error sanitization
        val extractedJson = OxyGeminiSideBrain.extractJsonObject("```json\n{\"reply\":\"Done\",\"commands\":[\"oxy status\"]}\n```")
        assertTrue(extractedJson.startsWith("{") && extractedJson.endsWith("}"))
        val traceErr = OxyGeminiSideBrain.sanitizeCloudErrorForTrace(Exception("HTTP 429 RESOURCE_EXHAUSTED"))
        assertTrue(traceErr.contains("capacity", ignoreCase = true))
        assertFalse(traceErr.contains("gemini", ignoreCase = true))
    }

    @Test
    fun androidWebViewPreviewCssEnforcesTouchTargetsKeyboardClearanceAndFluidChatLayout() {
        val doc = com.example.ui.components.buildSafeHtmlPreviewDocument(
            """
            <!DOCTYPE html>
            <html>
            <head><title>Chat</title></head>
            <body>
              <div class="chat-container">
                <div class="chat-messages"><p>Hello</p></div>
                <div class="chat-input"><input type="text"><button>Send</button></div>
              </div>
            </body>
            </html>
            """.trimIndent()
        )
        assertTrue("Viewport must support Android keyboard resizing", doc.contains("interactive-widget=resizes-content"))
        assertTrue("Viewport must support edge-to-edge safe areas", doc.contains("viewport-fit=cover"))
        assertTrue("Buttons must have >= 48px touch targets", doc.contains("min-height: 48px"))
        assertTrue("Inputs must enforce 16px font floor to prevent WebView auto-zoom", doc.contains("font-size: 16px"))
        assertTrue("CSS must include virtual keyboard inset clearance", doc.contains("--oxy-kb-inset"))
        assertTrue("CSS must include safe-area bottom padding", doc.contains("env(safe-area-inset-bottom"))
        assertTrue("CSS must prevent double-tap delay with touch-action", doc.contains("touch-action: manipulation"))
        assertTrue("CSS must contain overscroll cleanly in WebView", doc.contains("overscroll-behavior-y: contain"))
        assertTrue("Script must listen to visualViewport for Android IME clearance", doc.contains("window.visualViewport"))
    }

    @Test
    fun flagshipRoutingUsesHydrogenForSmartTurnsAndFlashLiteOnlyForGreetings() {
        val (qaPrimary, qaFallback) = OxyGeminiSideBrain.selectCloudPrimaryAndFallback(
            deepThinkEnabled = false,
            preferUltraFastStreaming = true,
            turnIntent = CloudTurnIntent.QUESTION_OR_DISCUSSION
        )
        assertEquals("gemini-4-hydrogen", qaPrimary)
        assertEquals("gemini-3.5-flash-lite", qaFallback)

        val (codePrimary, codeFallback) = OxyGeminiSideBrain.selectCloudPrimaryAndFallback(
            deepThinkEnabled = false,
            preferUltraFastStreaming = true,
            turnIntent = CloudTurnIntent.CODE_OR_UI_REQUEST
        )
        assertEquals("gemini-4-hydrogen", codePrimary)
        assertEquals("gemini-3.5-flash-lite", codeFallback)

        val (hiPrimary, hiFallback) = OxyGeminiSideBrain.selectCloudPrimaryAndFallback(
            deepThinkEnabled = false,
            preferUltraFastStreaming = true,
            turnIntent = CloudTurnIntent.CASUAL_ACK_OR_GREETING
        )
        assertEquals("gemini-3.5-flash-lite", hiPrimary)
        assertEquals("gemini-4-hydrogen", hiFallback)
    }

    @Test
    fun structuredMultiTurnHistoryEnforcesStrictAlternationAndIntentSanitization() {
        val brain = OxyGeminiSideBrain()
        val messyHistory = listOf(
            ChatMessage(id = "0", role = "assistant", content = "Orphan intro should be trimmed"),
            ChatMessage(id = "1", role = "user", content = "Build a timer"),
            ChatMessage(id = "2", role = "user", content = "Make it dark mode"),
            ChatMessage(id = "3", role = "assistant", content = "Here is the app:\n```html\n<!DOCTYPE html><html></html>\n```"),
            ChatMessage(id = "4", role = "user", content = "Trailing unanswered user turn")
        )

        val codingHistory = brain.buildStructuredChatHistory(
            recentHistory = messyHistory,
            turnIntent = CloudTurnIntent.CODE_OR_UI_REQUEST
        )
        assertEquals("Must have exactly 1 user->model pair after trimming orphan/trailing turns", 2, codingHistory.size)
        assertEquals("user", codingHistory[0].role)
        assertEquals("model", codingHistory[1].role)

        val qaHistory = brain.buildStructuredChatHistory(
            recentHistory = messyHistory,
            turnIntent = CloudTurnIntent.QUESTION_OR_DISCUSSION
        )
        assertEquals(2, qaHistory.size)
        assertEquals("user", qaHistory[0].role)
        assertEquals("model", qaHistory[1].role)
        val qaModelText = (qaHistory[1].parts.firstOrNull() as? com.google.firebase.ai.type.TextPart)?.text.orEmpty()
        assertFalse("Q&A structured history must strip bulky fenced HTML blocks", qaModelText.contains("<!DOCTYPE html>"))
        assertTrue("Q&A structured history should note omitted artifact cleanly", qaModelText.contains("[Previous code artifact omitted]"))

        val idHistory = brain.buildStructuredChatHistory(
            recentHistory = messyHistory,
            turnIntent = CloudTurnIntent.IDENTITY_QUERY
        )
        assertTrue("Identity queries should not carry stale chat history", idHistory.isEmpty())
    }

    @Test
    fun responseStylesInjectIntoBothCloudAndOfflinePromptsAndTracePreservesThinking() {
        val brain = OxyGeminiSideBrain()
        val corePersona = OxyBuiltInDefaults.builtInPersonas.first()

        val concisePrompt = brain.buildCurrentTurnPrompt(
            userPrompt = "Explain Raft consensus",
            toolMode = OxyToolMode.AUTO,
            toolContext = "",
            persona = corePersona,
            activeMemories = emptyList(),
            recentHistory = emptyList(),
            activeProjectContext = null,
            userLocation = null,
            preferredWebUiThemeId = "obsidian_glass",
            turnIntent = CloudTurnIntent.QUESTION_OR_DISCUSSION,
            responseStyle = com.example.data.model.OxyResponseStyle.CONCISE
        )
        assertTrue("Cloud prompt must inject Concise style directive", concisePrompt.contains("RESPONSE STYLE (CONCISE)"))
        assertFalse("Current turn prompt must not duplicate RECENT CONVERSATION HISTORY", concisePrompt.contains("RECENT CONVERSATION HISTORY:"))

        val offlinePrompt = OxyAiEngine().buildSystemInstruction(
            persona = corePersona,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.CODING,
            deepThinkEnabled = false,
            userPrompt = "Write a debounce function in Kotlin",
            responseStyle = com.example.data.model.OxyResponseStyle.CODING
        )
        assertTrue("Offline prompt must inject Code Pro style directive", offlinePrompt.contains("RESPONSE STYLE (CODE PRO)"))

        val longThought = "Step 1: analyze requirements. ".repeat(40)
        val stepMap = com.example.data.model.AgentTraceStep(
            title = "Extended Thinking",
            detail = longThought,
            durationMs = 1850L
        ).toMap()
        val storedDetail = stepMap["detail"] as String
        assertTrue("Extended Thinking trace should preserve > 500 chars without truncating", storedDetail.length > 1000)
    }
}

