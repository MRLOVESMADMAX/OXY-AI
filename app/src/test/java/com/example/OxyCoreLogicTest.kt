package com.example

import com.example.agent.OxyAgentTools
import com.example.agent.OxyAiEngine
import com.example.agent.OxyDiffPatchEngine
import com.example.agent.OxyOnDeviceRunner
import com.example.data.model.ChatMessage
import com.example.data.model.LocalModelFormat
import com.example.data.model.OxyBuiltInDefaults
import com.example.data.model.OxyOpenSourceModelSpec
import com.example.data.model.OxySettings
import com.example.data.model.OxyToolMode
import com.example.ui.components.MarkdownBlock
import com.example.ui.components.OxyWebViewRuntime
import com.example.ui.components.buildSafeHtmlPreviewDocument
import com.example.ui.components.highlightSyntax
import com.example.ui.components.isAllowedHtmlPreviewUrl
import com.example.ui.components.parseMarkdownBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OxyCoreLogicTest {

    @Test
    fun defaultOfflineSettingsUse4kKvAndEditable1kTo8kPresets() {
        assertEquals(4096, OxySettings.DEFAULT_CONTEXT_LENGTH)
        assertEquals(4096, OxySettings.DEFAULT_MAX_OUTPUT_TOKENS)
        assertEquals(listOf(1024, 2048, 4096, 8192, 12288, 16384), OxySettings.CONTEXT_PRESETS)
        assertEquals(16384, OxySettings.MAX_CONTEXT_LENGTH)
        assertEquals(16384, OxySettings.MAX_OUTPUT_TOKENS)

        val defaultSettings = OxySettings()
        assertEquals("Select Offline Model", defaultSettings.activeModelDisplayName)
        assertFalse(defaultSettings.hasCompletedInitialModelPicker)

        val flagshipSettings = OxySettings(
            onDeviceModelPath = "/data/user/0/app/files/oxy_models/Qwen2.5-1.5B-Instruct_q8_ekv1280.task"
        )
        assertEquals("OXY 4.1 Flagship", flagshipSettings.activeModelDisplayName)
    }

    @Test
    fun fitPromptAndHistoryTrimsOversizedToolContextAndOldTurnsWithinBudget() {
        val hugeHistory = (1..20).map { i ->
            ChatMessage(
                id = "m$i",
                role = if (i % 2 == 1) "user" else "assistant",
                content = "Turn $i " + "x".repeat(900)
            )
        }
        val hugeToolContext = "A".repeat(25_000)
        val fittedSmall = OxyAiEngine.fitPromptAndHistory(
            systemInstruction = "System",
            toolContext = hugeToolContext,
            userPrompt = "Explain the issue",
            recentHistory = hugeHistory,
            contextLength = 1024,
            outputReserveTokens = 512
        )
        assertTrue(fittedSmall.toolContext.length < 2000)
        assertTrue(fittedSmall.history.size < hugeHistory.size)
        assertEquals("m20", fittedSmall.history.lastOrNull()?.id)

        val fitted8k = OxyAiEngine.fitPromptAndHistory(
            systemInstruction = "System",
            toolContext = "B".repeat(2000),
            userPrompt = "Explain",
            recentHistory = hugeHistory,
            contextLength = 8192,
            outputReserveTokens = 2048
        )
        assertTrue(fitted8k.history.size > fittedSmall.history.size)
    }

    @Test
    fun mergeContinuationOverlapStitchesWithoutDuplicateOverlap() {
        val firstPart = "Here is the function:\n```kotlin\nfun calculateTotal(items: List<Int>): Int {"
        val secondPart = "calculateTotal(items: List<Int>): Int {\n    return items.sum()\n}\n```"
        val merged = OxyAiEngine.mergeContinuationOverlap(firstPart, secondPart)
        assertEquals(
            "Here is the function:\n```kotlin\nfun calculateTotal(items: List<Int>): Int {\n    return items.sum()\n}\n```",
            merged
        )
    }

    @Test
    fun onDeviceBudgetingAndTruncationAvoidFalsePositivesOnDashOrColon() {
        val longHistory = (1..8).map {
            ChatMessage(id = "h$it", role = if (it % 2 == 1) "user" else "assistant", content = "Z".repeat(800))
        }
        val prompt = OxyOnDeviceRunner.buildBudgetedChatTemplatePrompt(
            systemInstruction = "You are OXY 4.1",
            recentHistory = longHistory,
            userPrompt = "Write Kotlin code",
            totalKvBudgetTokens = 1280
        )
        assertTrue("Expected compact prompt <= 2500 chars, got ${prompt.length}", prompt.length <= 2500)
        assertFalse(prompt.contains("<|im_start|>"))
        assertFalse(prompt.contains("<|im_end|>"))
        assertFalse(prompt.contains("[System]"))

        val simpleGreetingPrompt = OxyOnDeviceRunner.buildBudgetedChatTemplatePrompt(
            systemInstruction = "",
            recentHistory = emptyList(),
            userPrompt = "hi",
            totalKvBudgetTokens = 4096
        )
        assertEquals("hi", simpleGreetingPrompt)

        val leakedChatMl = "Hello! How can I help you today? <|im_end|>\n<|im_start|>user\nI"
        val scanChatMl = OxyOnDeviceRunner.extractCleanPrefixBeforeStop(leakedChatMl, isStreamingChunk = false)
        assertTrue(scanChatMl.hitStopMarker)
        assertEquals("Hello! How can I help you today?", scanChatMl.cleanText)

        val leakedProseTurn = "Sure, here is the answer.\nUser: Thanks, now tell me another"
        val scanProse = OxyOnDeviceRunner.extractCleanPrefixBeforeStop(leakedProseTurn, isStreamingChunk = false)
        assertTrue(scanProse.hitStopMarker)
        assertEquals("Sure, here is the answer.", scanProse.cleanText)

        val partialStreamTag = OxyOnDeviceRunner.extractCleanPrefixBeforeStop("Hello there! <|", isStreamingChunk = true)
        assertFalse(partialStreamTag.hitStopMarker)
        assertEquals("Hello there! ", partialStreamTag.cleanText)

        val codeBlockWithUserLabel = "```txt\nUser: example\n```\nAll set."
        val scanCodeBlock = OxyOnDeviceRunner.extractCleanPrefixBeforeStop(codeBlockWithUserLabel, isStreamingChunk = false)
        assertFalse(scanCodeBlock.hitStopMarker)
        assertEquals(codeBlockWithUserLabel, scanCodeBlock.cleanText)

        assertTrue(OxyOnDeviceRunner.looksTruncatedMidReply("```kotlin\nval x = 1"))
        assertTrue(OxyOnDeviceRunner.looksTruncatedMidReply("First step,"))
        assertFalse(OxyOnDeviceRunner.looksTruncatedMidReply("```kotlin\nval x = 1\n```\nDone."))
        assertFalse(OxyOnDeviceRunner.looksTruncatedMidReply("Summary:"))
        assertFalse(OxyOnDeviceRunner.looksTruncatedMidReply("End of item -"))
    }

    @Test
    fun resolveEffectiveModeRoutesToolsProperly() {
        val tools = OxyAgentTools()

        assertEquals(
            OxyToolMode.DEEP_RESEARCH,
            tools.resolveEffectiveMode("Compare GPUs", OxyToolMode.DEEP_RESEARCH, false, null)
        )
        assertEquals(
            OxyToolMode.GITHUB,
            tools.resolveEffectiveMode("Check https://github.com/google/guava", OxyToolMode.AUTO, false, null)
        )
        assertEquals(
            OxyToolMode.LINK,
            tools.resolveEffectiveMode("Summarize https://kotlinlang.org", OxyToolMode.AUTO, false, null)
        )
        assertEquals(
            OxyToolMode.SEARCH,
            tools.resolveEffectiveMode("Latest AI news today", OxyToolMode.AUTO, false, null)
        )
        assertEquals(
            OxyToolMode.IMAGE,
            tools.resolveEffectiveMode("Describe this", OxyToolMode.AUTO, true, null)
        )
    }

    @Test
    fun markdownParserSplitsProseTablesAndCodeWithSyntaxHighlighting() {
        val sample = """
            Intro paragraph
            
            | Model | Context |
            | --- | --- |
            | OXY 4.1 | 4K |
            | Qwen 2.5 | 8K |
            
            ```kotlin
            fun greet() = println("Hello OXY 4.1")
            ```
        """.trimIndent()

        val blocks = parseMarkdownBlocks(sample)
        assertTrue(blocks.any { it is MarkdownBlock.TextBlock && it.text.contains("Intro paragraph") })
        val table = blocks.filterIsInstance<MarkdownBlock.TableBlock>().single()
        assertEquals(listOf("Model", "Context"), table.headers)
        assertEquals(2, table.rows.size)
        val code = blocks.filterIsInstance<MarkdownBlock.CodeBlock>().single()
        assertEquals("kotlin", code.language)

        val highlighted = highlightSyntax("kotlin", code.code)
        assertEquals(code.code, highlighted.text)
        assertTrue(highlighted.spanStyles.isNotEmpty())
    }

    @Test
    fun htmlPreviewSandboxBlocksExternalUrlsAndWrapsFragmentsSafely() {
        assertTrue(OxyWebViewRuntime.preferSoftwareLayer)
        assertTrue(isAllowedHtmlPreviewUrl("https://oxy.local/"))
        assertTrue(isAllowedHtmlPreviewUrl("about:blank"))
        assertTrue(isAllowedHtmlPreviewUrl("data:image/png;base64,abc"))
        assertFalse(isAllowedHtmlPreviewUrl("https://evil.example.com/script.js"))
        assertFalse(isAllowedHtmlPreviewUrl("file:///etc/passwd"))

        val wrappedSvg = buildSafeHtmlPreviewDocument("<svg viewBox='0 0 10 10'></svg>")
        assertTrue(wrappedSvg.startsWith("<!doctype html>"))
        assertTrue(wrappedSvg.contains("<meta name=\"viewport\""))
        assertTrue(wrappedSvg.contains("<svg viewBox='0 0 10 10'></svg>"))

        val fullDoc = "<!DOCTYPE html><html><head><style>body{color:#fff;}</style></head><body><h1>Hi</h1></body></html>"
        assertEquals(fullDoc, buildSafeHtmlPreviewDocument(fullDoc))
    }

    @Test
    fun offlineCatalogExposesGemma3FastAndQwenFlagshipTaskModelsWithout135m() {
        val models = OxyOpenSourceModelSpec.curatedDownloadableModels
        assertEquals(3, models.size)
        assertTrue(models.any { it.id == "gemma3_1b_int4_task" && it.format == LocalModelFormat.MEDIAPIPE_TASK })
        assertTrue(models.any { it.id == "qwen25_1_5b_task" && it.format == LocalModelFormat.MEDIAPIPE_TASK })
        assertTrue(models.any { it.id == "qwen25_3b_litertlm" && it.format == LocalModelFormat.LITERT_LM })

        val gemma3 = models.first { it.id == "gemma3_1b_int4_task" }
        assertEquals("OXY 4.1 Gemma 3 Fast (1B Int4)", gemma3.title)
        assertTrue(gemma3.fallbackUrls.isNotEmpty())

        val flagship = models.first { it.id == "qwen25_1_5b_task" }
        assertEquals("OXY 4.1 Local Flagship (1.5B Int8)", flagship.title)

        val qwen3b = models.first { it.id == "qwen25_3b_litertlm" }
        assertEquals("Qwen 2.5 3B Instruct (8GB Pro)", qwen3b.title)
        assertEquals(8, qwen3b.recommendedRamGb)

        assertTrue(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName("SmolLM-135M-Instruct_q8_ekv1280.task"))
        assertFalse(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(gemma3.fileName))
        assertFalse(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(flagship.fileName))
        assertFalse(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(qwen3b.fileName))

        val skillMd = OxyOpenSourceModelSpec.buildSkillMd(16384)
        assertTrue(skillMd.contains("MR_GAMING1141"))
        assertTrue(skillMd.contains("16384"))
        assertTrue(skillMd.contains("First-Principles"))
    }

    @Test
    fun promptDisciplineAndSystemDirectivesAdaptToTaskType() {
        val engine = OxyAiEngine()
        assertEquals(
            OxyAiEngine.PromptDiscipline.LOCAL_SEARCH,
            engine.detectPromptDiscipline("find a hp petrol pump near isanpur", OxyToolMode.SEARCH)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.LOCAL_SEARCH,
            engine.detectPromptDiscipline("find nearest bank to me", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.LOCAL_SEARCH,
            engine.detectPromptDiscipline("find nearest bank to me", OxyToolMode.SEARCH)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.DEBUGGING,
            engine.detectPromptDiscipline("Fix this chromium renderer crash stacktrace", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.CODING,
            engine.detectPromptDiscipline("Build a responsive HTML calculator", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.RESEARCH,
            engine.detectPromptDiscipline("Compare Android phones", OxyToolMode.DEEP_RESEARCH)
        )

        val persona = OxyBuiltInDefaults.builtInPersonas.first()
        val defaultGeneralDirective = engine.buildSystemInstruction(
            persona = persona,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.GENERAL
        )
        assertTrue(defaultGeneralDirective.contains("You are OXY 4.1"))
        assertTrue(defaultGeneralDirective.contains("[VERIFIED FACTS]"))

        val localSearchDirective = engine.buildSystemInstruction(
            persona = persona,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.LOCAL_SEARCH
        )
        assertTrue(localSearchDirective.contains("distances in km"))

        val codeArchitectPersona = OxyBuiltInDefaults.builtInPersonas.first { it.name == "Code Architect" }
        val codeArchitectSearchDirective = engine.buildSystemInstruction(
            persona = codeArchitectPersona,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.LOCAL_SEARCH
        )
        assertTrue(codeArchitectSearchDirective.contains("Local Navigator mode"))
        assertTrue(codeArchitectSearchDirective.contains("distances in km"))
        assertFalse(codeArchitectSearchDirective.contains("Code Architect mode. Check edge cases"))
        assertFalse(codeArchitectSearchDirective.contains("emit one self-contained ```html"))

        val debugDirective = engine.buildSystemInstruction(
            persona = persona,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.DEBUGGING
        )
        assertTrue(debugDirective.contains("root cause"))
        assertFalse(debugDirective.contains("[System]"))
    }

    @Test
    fun localPoiSearchAndDistanceCalculations() {
        val tools = OxyAgentTools()
        assertTrue(tools.isLocalPoiQuery("find a hp petrol pump near isanpur"))
        assertTrue(tools.isLocalPoiQuery("find nearest bank to me"))
        assertTrue(tools.isLocalPoiQuery("atm near me"))
        assertTrue(tools.isLocalPoiQuery("gas station near ahmedabad"))
        assertFalse(tools.isLocalPoiQuery("Explain quantum computing"))

        // Haversine distance between Isanpur center (22.9825, 72.5936) and HP Auto Care (22.9814, 72.5928)
        val dist = tools.haversineDistanceKm(22.9825, 72.5936, 22.9814, 72.5928)
        assertTrue("Distance should be around 0.1-0.2 km, was $dist", dist in 0.05..0.5)

        // Haversine distance between Isanpur center (22.9825, 72.5936) and SBI Isanpur (22.9839, 72.5960)
        val distSbi = tools.haversineDistanceKm(22.9825, 72.5936, 22.9839, 72.5960)
        assertTrue("Distance to SBI should be around 0.2-0.4 km, was $distSbi", distSbi in 0.1..0.6)

        // Wikipedia query filtering: never query Wikipedia for petrol pump / local POI / bank
        assertFalse(tools.isEncyclopedicQuery("find a hp petrol pump near isanpur"))
        assertFalse(tools.isEncyclopedicQuery("find nearest bank to me"))
        assertTrue(tools.isEncyclopedicQuery("Albert Einstein biography"))
    }

    @Test
    fun diffPatchEngineParsesSearchReplaceAndAppliesSurgically() {
        val originalCode = """
            fun calculate(a: Int, b: Int): Int {
                return a - b
            }
        """.trimIndent()

        val patches = OxyDiffPatchEngine.parsePatchBlocks(
            """
                ```oxy-patch
                <<<<<<< SEARCH
                    return a - b
                =======
                    return a + b
                >>>>>>> REPLACE
                ```
            """.trimIndent()
        )
        assertFalse(patches.isEmpty())
        val patch = patches.first()
        val patched = OxyDiffPatchEngine.applyPatchToCode(originalCode, patch)
        org.junit.Assert.assertNotNull(patched)
        assertTrue(patched!!.contains("return a + b"))
        assertFalse(patched.contains("return a - b"))
    }

    @Test
    fun promptUnderstandingEliminatesWordBoundaryFalsePositivesAndClassifiesSimpleTasks() {
        val engine = OxyAiEngine()
        val tools = OxyAgentTools()

        // Word-boundary false positives that previously misrouted to LOCAL_SEARCH, STRATEGY, or DEBUGGING
        assertFalse(tools.isLocalPoiQuery("Explain linear regression to me"))
        assertFalse(tools.isLocalPoiQuery("What is a power bank?"))
        assertFalse(tools.isLocalPoiQuery("How do I create a git branch?"))
        assertFalse(tools.isLocalPoiQuery("Explain edit distance algorithm"))
        assertEquals(
            OxyAiEngine.PromptDiscipline.SIMPLE_QA,
            engine.detectPromptDiscipline("Explain linear regression to me", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.SIMPLE_QA,
            engine.detectPromptDiscipline("Tell me about planet Mars", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.SIMPLE_QA,
            engine.detectPromptDiscipline("What is a prefix?", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.SIMPLE_QA,
            engine.detectPromptDiscipline("What is a power bank?", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.CODING,
            engine.detectPromptDiscipline("How do I create a git branch?", OxyToolMode.AUTO)
        )

        // Everyday simple tasks: math, translation, summarization, grammar/writing, Hinglish QA
        assertEquals(
            OxyAiEngine.PromptDiscipline.MATH_LOGIC,
            engine.detectPromptDiscipline("What is 15% of 2400?", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.TRANSLATION,
            engine.detectPromptDiscipline("Translate good morning to Hindi", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.SUMMARIZATION,
            engine.detectPromptDiscipline("Summarize this article in 3 bullet points", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.CREATIVE,
            engine.detectPromptDiscipline("Fix my grammar: He go to school yesterday", OxyToolMode.AUTO)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.SIMPLE_QA,
            engine.detectPromptDiscipline("RAM kya hota hai samjhao", OxyToolMode.AUTO)
        )

        // Code Architect persona must NOT force HTML/code on math, translation, or everyday Q&A
        val codeArchitect = OxyBuiltInDefaults.builtInPersonas.first { it.name == "Code Architect" }
        val mathDirective = engine.buildSystemInstruction(
            persona = codeArchitect,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.MATH_LOGIC
        )
        assertFalse(mathDirective.contains("Code Architect"))
        assertTrue(mathDirective.contains("without code blocks"))

        val simpleQaDirective = engine.buildSystemInstruction(
            persona = codeArchitect,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.SIMPLE_QA
        )
        assertFalse(simpleQaDirective.contains("emit one self-contained ```html"))
        assertTrue(simpleQaDirective.contains("never output code unless asked"))
    }

    @Test
    fun offlineMathAndUnitPreSolverComputesExactResults() {
        val pct = com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("What is 15% of 2400?")
        assertEquals("Verified calculation: 15% of 2400 = 360", pct)

        val mul = com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("Calculate 347 * 28")
        assertEquals("Verified calculation: 347 * 28 = 9716", mul)

        val parens = com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("What is (120 + 45) / 3?")
        assertEquals("Verified calculation: (120 + 45) / 3 = 55", parens)

        val tempConv = com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("Convert 100 C to F")
        assertEquals("Verified conversion: 100 c = 212 f", tempConv)

        val kmConv = com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("Convert 5 km to miles")
        assertTrue(kmConv != null && kmConv.contains("3.1069 mi"))
    }

    @Test
    fun ellipticalFollowUpResolvesPriorTopicAndAvoidsBogusToolTriggers() {
        val tools = OxyAgentTools()
        val history = listOf(
            ChatMessage(id = "u1", role = "user", content = "find a hp petrol pump near isanpur"),
            ChatMessage(id = "a1", role = "assistant", content = "Here are the nearest HP pumps...")
        )

        val resolved = com.example.agent.OxyPromptUnderstanding.resolveEffectiveSearchQuery("find ?", history)
        assertEquals("find a hp petrol pump near isanpur", resolved)
        assertEquals(
            OxyToolMode.SEARCH,
            tools.resolveEffectiveMode("find ?", OxyToolMode.AUTO, false, null, history)
        )

        // Simple coding & QA prompts must NOT falsely trigger web search in AUTO mode
        assertEquals(
            OxyToolMode.AUTO,
            tools.resolveEffectiveMode("Write a binary search function in Python", OxyToolMode.AUTO, false, null)
        )
        assertEquals(
            OxyToolMode.AUTO,
            tools.resolveEffectiveMode("Update this function to return a list", OxyToolMode.AUTO, false, null)
        )
        assertEquals(
            OxyToolMode.AUTO,
            tools.resolveEffectiveMode("What is electric current?", OxyToolMode.AUTO, false, null)
        )

        // Diff-patch must NOT trigger on unrelated grammar, math, or translation follow-ups
        val codeHistory = listOf(
            ChatMessage(id = "a_code", role = "assistant", content = "```kotlin\nfun add(a: Int, b: Int) = a + b\nval x = add(1, 2)\n```")
        )
        val artifact = OxyDiffPatchEngine.findLatestCodeArtifact(codeHistory)
        assertFalse(OxyDiffPatchEngine.shouldUseDiffPatchPrompt("Fix my grammar: I goes home", artifact))
        assertFalse(OxyDiffPatchEngine.shouldUseDiffPatchPrompt("Solve 25 * 14", artifact))
        assertFalse(OxyDiffPatchEngine.shouldUseDiffPatchPrompt("Change this sentence to Hindi", artifact))
        assertTrue(OxyDiffPatchEngine.shouldUseDiffPatchPrompt("Fix the bug in add function", artifact))
    }

    @Test
    fun researchBrowserUrlSanitizerEnforcesSecurityAndResolvesOmnibox() {
        // Strict scheme security checks
        assertTrue(com.example.agent.OxyBrowserUrlSanitizer.isSafeHttpUrl("https://kotlinlang.org/docs/home.html"))
        assertTrue(com.example.agent.OxyBrowserUrlSanitizer.isSafeHttpUrl("http://example.com"))
        assertFalse(com.example.agent.OxyBrowserUrlSanitizer.isSafeHttpUrl("javascript:alert(1)"))
        assertFalse(com.example.agent.OxyBrowserUrlSanitizer.isSafeHttpUrl("file:///etc/passwd"))
        assertFalse(com.example.agent.OxyBrowserUrlSanitizer.isSafeHttpUrl("content://com.android.providers/data"))
        assertFalse(com.example.agent.OxyBrowserUrlSanitizer.isSafeHttpUrl("data:text/html,<script>alert(1)</script>"))
        assertFalse(com.example.agent.OxyBrowserUrlSanitizer.isSafeHttpUrl("intent://scan/#Intent;end"))
        assertFalse(com.example.agent.OxyBrowserUrlSanitizer.isSafeHttpUrl(""))

        // Omnibox resolution: direct URL, bare domain, search query, blocked scheme
        assertEquals(
            "https://kotlinlang.org",
            com.example.agent.OxyBrowserUrlSanitizer.resolveOmniboxInput("kotlinlang.org")
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/Kotlin",
            com.example.agent.OxyBrowserUrlSanitizer.resolveOmniboxInput("https://en.wikipedia.org/wiki/Kotlin")
        )
        val searchUrl = com.example.agent.OxyBrowserUrlSanitizer.resolveOmniboxInput("solid state batteries 2026")
        assertTrue(searchUrl != null && searchUrl.startsWith("https://duckduckgo.com/?q="))
        assertEquals(null, com.example.agent.OxyBrowserUrlSanitizer.resolveOmniboxInput("javascript:alert(1)"))
        assertEquals(null, com.example.agent.OxyBrowserUrlSanitizer.resolveOmniboxInput("file:///sdcard/secret.txt"))

        // Display domain & DOM text cleanup
        assertEquals("kotlinlang.org", com.example.agent.OxyBrowserUrlSanitizer.extractDisplayDomain("https://www.kotlinlang.org/docs"))
        assertEquals(
            "Line 1\nLine 2 \"quoted\"",
            com.example.agent.OxyBrowserUrlSanitizer.cleanExtractedDomText("\"Line 1\\nLine 2 \\\"quoted\\\"\"")
        )
        assertEquals("", com.example.agent.OxyBrowserUrlSanitizer.cleanExtractedDomText("null"))

        // Page merging preserves ordering and deduplicates by URL
        val p1 = com.example.agent.ResearchPageEntry(
            url = "https://kotlinlang.org",
            title = "Kotlin",
            status = com.example.agent.ResearchPageStatus.DISCOVERED
        )
        val p1Read = p1.copy(status = com.example.agent.ResearchPageStatus.READ, title = "Kotlin Docs")
        val merged = com.example.agent.OxyBrowserUrlSanitizer.mergeVisitedPage(listOf(p1), p1Read)
        assertEquals(1, merged.size)
        assertEquals(com.example.agent.ResearchPageStatus.READ, merged.first().status)
        assertEquals("Kotlin Docs", merged.first().title)
        assertEquals("kotlinlang.org", merged.first().domain)
    }

    @Test
    fun deepResearchPhrasesAutoRouteToResearchBrowserMode() {
        val tools = OxyAgentTools()
        assertEquals(
            OxyToolMode.DEEP_RESEARCH,
            tools.resolveEffectiveMode("Research the best solid-state batteries in 2026", OxyToolMode.AUTO, false, null)
        )
        assertEquals(
            OxyToolMode.DEEP_RESEARCH,
            tools.resolveEffectiveMode("Browse the web for Android 16 privacy features", OxyToolMode.AUTO, false, null)
        )
        assertEquals(
            OxyToolMode.DEEP_RESEARCH,
            tools.resolveEffectiveMode("Do a deep dive on WebAssembly vs Kotlin Multiplatform", OxyToolMode.AUTO, false, null)
        )
    }

    @Test
    fun localPoiTargetExtractionParsesHospitalsAndHinglishLocalitiesAccurately() {
        val tools = OxyAgentTools()

        val hospital = tools.extractNearTarget("find nearest hospital to isanpur chokdi")
        assertEquals("hospital", hospital.poiTerm)
        assertEquals("isanpur chokdi", hospital.locality)
        assertTrue(hospital.osmOverpassFilter?.contains("hospital") == true)
        assertFalse(hospital.osmOverpassFilter?.contains("fuel") == true)
        assertEquals("isanpur", tools.normalizeLocalityForGeocoding(hospital.locality))

        val petrol = tools.extractNearTarget("find a hp petrol pump near isanpur")
        assertEquals("petrol pump", petrol.poiTerm)
        assertEquals("isanpur", petrol.locality)
        assertTrue(petrol.osmOverpassFilter?.contains("fuel") == true)

        val pharmacy = tools.extractNearTarget("find nearest pharmacy in maninagar char rasta")
        assertEquals("pharmacy", pharmacy.poiTerm)
        assertEquals("maninagar char rasta", pharmacy.locality)
        assertEquals("maninagar", tools.normalizeLocalityForGeocoding(pharmacy.locality))

        val bank = tools.extractNearTarget("find nearest bank to me")
        assertEquals("bank", bank.poiTerm)
        assertTrue(bank.osmOverpassFilter?.contains("bank") == true)
    }

    @Test
    fun typoNormalizationAndCompoundMultiPlaceExtractionHandleAirportAndHoPetrolPump() {
        val tools = OxyAgentTools()

        val normalized = tools.normalizeLocalPlaceTypos("find me nearest airport to isanpur and nearest ho petrol pump")
        assertTrue("Expected 'ho petrol' -> 'hp petrol', got: $normalized", normalized.contains("hp petrol pump"))

        val typoAirpot = tools.normalizeLocalPlaceTypos("nearest airpot and hospitel near isanpur")
        assertTrue(typoAirpot.contains("airport"))
        assertTrue(typoAirpot.contains("hospital"))

        val targets = tools.extractNearTargets("find me nearest airport to isanpur and nearest ho petrol pump")
        assertEquals(2, targets.size)

        val airportTarget = targets[0]
        assertEquals("airport", airportTarget.poiTerm)
        assertEquals("isanpur", airportTarget.locality)
        assertTrue(airportTarget.searchRadiusMeters >= 30_000)
        assertTrue(airportTarget.osmOverpassFilter?.contains("aerodrome") == true)

        val hpPumpTarget = targets[1]
        assertEquals("petrol pump", hpPumpTarget.poiTerm)
        assertEquals("isanpur", hpPumpTarget.locality)
        assertEquals("HP", hpPumpTarget.brandFilter)
        assertTrue(hpPumpTarget.osmOverpassFilter?.contains("fuel") == true)
    }

    @Test
    fun repetitionLoopCircuitBreakerCatchesSmallModelLoopsWithoutFalsePositives() {
        // 1. Identical line spam like Gemma 3 1B "console;" loop
        val consoleLoop = """
            ```html
            <script>
            function calc() {
              console;
              console;
              console;
              console;
              console;
        """.trimIndent()
        val (trimmedConsole, hitConsole) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(consoleLoop)
        assertTrue("Should detect repeated console; lines", hitConsole)
        assertTrue(trimmedConsole.contains("function calc()"))
        assertTrue(trimmedConsole.lines().count { it.trim() == "console;" } <= 1)

        // 2. Alternating 2-line JS loop
        val alternatingLoop = """
            function calculate() {
              result = result + " " + input2;
              console;
              result = result + " " + input1;
              console;
              result = result + " " + input2;
              console;
              result = result + " " + input1;
              console;
        """.trimIndent()
        val (_, hitAlternating) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(alternatingLoop)
        assertTrue("Should detect alternating JS console loop", hitAlternating)

        // 3. Inline token spam like "ThisThisThisThis"
        val inlineSpam = "Here is the code.\nThisThisThisThisThis"
        val (trimmedInline, hitInline) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(inlineSpam)
        assertTrue("Should detect inline token spam", hitInline)
        assertFalse(trimmedInline.contains("ThisThisThis"))

        // 4. Empty code-fence spam
        val emptyFenceSpam = "Done\n```\n```\n```\n```"
        val (_, hitEmptyFence) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(emptyFenceSpam)
        assertTrue("Should detect empty code-fence spam", hitEmptyFence)

        // 5. Valid HTML calculator button grid MUST NOT false-trigger
        val validCalculator = """
            ```html
            <!DOCTYPE html>
            <html>
            <body>
            <div class="grid">
              <button onclick="add('7')">7</button>
              <button onclick="add('8')">8</button>
              <button onclick="add('9')">9</button>
              <button onclick="add('/')">/</button>
              <button onclick="add('4')">4</button>
              <button onclick="add('5')">5</button>
              <button onclick="add('6')">6</button>
              <button onclick="add('*')">*</button>
              <button onclick="add('1')">1</button>
              <button onclick="add('2')">2</button>
              <button onclick="add('3')">3</button>
              <button onclick="add('-')">-</button>
            </div>
            </body>
            </html>
            ```
        """.trimIndent()
        val (cleanCalc, hitValid) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(validCalculator)
        assertFalse("Valid HTML calculator must not false-trigger loop breaker", hitValid)
        assertEquals(validCalculator, cleanCalc)

        // 6. Markdown parser ignores empty code fences and final sanitizer strips them
        val withEmptyFences = "Intro\n```\n\n```\n```text\n   \n```\n```html\n<h1>OK</h1>\n```"
        val parsedBlocks = parseMarkdownBlocks(withEmptyFences)
        val codeBlocks = parsedBlocks.filterIsInstance<MarkdownBlock.CodeBlock>()
        assertEquals(1, codeBlocks.size)
        assertEquals("html", codeBlocks.first().language)

        val sanitized = OxyAiEngine.sanitizeFinalGeneratedOutput("```html\n<h1>Hi</h1>", closedAfterLoop = true)
        assertTrue(sanitized.endsWith("```"))
    }

    @Test
    fun nearestAnythingLocationPromptingAndFactualKnowledgeDetectionWorkAccurately() {
        val tools = OxyAgentTools()

        // Any physical "nearest <anything>" or "<anything> near me" without explicit locality requires location prompt
        assertTrue(tools.needsUserLocationForPrompt("find nearest hospital"))
        assertTrue(tools.needsUserLocationForPrompt("nearest bakery"))
        assertTrue(tools.needsUserLocationForPrompt("petrol pump near me"))
        assertTrue(tools.needsUserLocationForPrompt("closest gym"))
        assertTrue(tools.needsUserLocationForPrompt("find nearest salon around here"))

        // Explicit locality already provided -> does NOT need location prompt
        assertFalse(tools.needsUserLocationForPrompt("find me nearest airport to isanpur and nearest ho petrol pump"))
        assertFalse(tools.needsUserLocationForPrompt("find a hp petrol pump near isanpur"))
        assertFalse(tools.needsUserLocationForPrompt("nearest pharmacy in maninagar"))

        // Non-place math/astronomy/code prompts -> must NOT trigger location prompt
        assertFalse(tools.needsUserLocationForPrompt("Round 3.14159 to the nearest integer"))
        assertFalse(tools.needsUserLocationForPrompt("Explain k-nearest neighbors algorithm"))
        assertFalse(tools.needsUserLocationForPrompt("What is the nearest star to Earth?"))
        assertFalse(tools.needsUserLocationForPrompt("Build a restaurant website in HTML"))
        assertFalse(tools.needsUserLocationForPrompt("Who is the CEO of Google?"))

        // Factual knowledge grounding trigger
        assertTrue(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("Who is the CEO of Google?"))
        assertTrue(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("Explain quantum entanglement"))
        assertTrue(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("Compare Snapdragon 8 Elite vs Apple A18 Pro"))
        assertFalse(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("hi"))
        assertFalse(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("Write a Python function to sort a list"))
        assertFalse(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("Calculate 25 * 14"))
        assertFalse(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("find nearest hospital"))

        // Expanded offline deterministic math & unit solver
        assertEquals(
            "Verified calculation: sqrt(144) = 12",
            com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("What is sqrt(144)?")
        )
        assertEquals(
            "Verified calculation: sqrt(256) = 16",
            com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("square root of 256")
        )
        assertEquals(
            "Verified calculation: 20% off 1500 = 1200 (you save 300)",
            com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("What is 20% off 1500?")
        )
        val speedConv = com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("Convert 100 km/h to mph")
        assertTrue("Expected ~62.1371 mph, got $speedConv", speedConv != null && speedConv.contains("62.1371 mph"))
        assertEquals(
            "Verified conversion: 2 tb = 2048 gb",
            com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("2 tb to gb")
        )
        assertEquals(
            "Verified conversion: 5 l = 5000 ml",
            com.example.agent.OxyPromptUnderstanding.tryEvaluateOfflineCalculation("5 liters in ml")
        )
    }
}



