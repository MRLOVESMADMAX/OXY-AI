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
        assertFalse(OxyWebViewRuntime.preferSoftwareLayer)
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
        val prepared = buildSafeHtmlPreviewDocument(fullDoc)
        assertTrue(prepared.contains("<h1>Hi</h1>"))
        assertTrue(prepared.contains("checkBlank"))
    }

    @Test
    fun offlineCatalogExposesGemma3FastAndQwenFlagshipTaskModelsWithout135m() {
        val models = OxyOpenSourceModelSpec.curatedDownloadableModels
        assertEquals(6, models.size)
        assertTrue(models.any { it.id == "qwen3_1_7b_int4_litertlm" && it.format == LocalModelFormat.LITERT_LM })
        assertFalse(models.any { it.id == "qwen3_0_6b_turbo_litertlm" })
        assertTrue(models.any { it.id == "qwen25_1_5b_task" && it.format == LocalModelFormat.LITERT_LM })
        assertTrue(models.any { it.id == "gemma3_1b_int4_task" && it.format == LocalModelFormat.MEDIAPIPE_TASK })
        assertTrue(models.any { it.id == "gemma4_e2b_litertlm" && it.format == LocalModelFormat.LITERT_LM })
        assertTrue(models.any { it.id == "deepseek_r1_1_5b_task" && it.format == LocalModelFormat.MEDIAPIPE_TASK })
        assertTrue(models.any { it.id == "qwen25_3b_litertlm" && it.format == LocalModelFormat.LITERT_LM })

        val qwen3Fast = models.first { it.id == "qwen3_1_7b_int4_litertlm" }
        assertEquals("Qwen3 1.7B", qwen3Fast.shortBadge)
        assertEquals("Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm", qwen3Fast.fileName)
        assertTrue(qwen3Fast.downloadUrl.startsWith("https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/"))

        val gemma3 = models.first { it.id == "gemma3_1b_int4_task" }
        assertTrue(gemma3.title.startsWith("OXY 4.1 Gemma 3 Fast"))
        assertTrue(gemma3.fallbackUrls.isNotEmpty())

        val flagship = models.first { it.id == "qwen25_1_5b_task" }
        assertEquals("OXY 4.1 Local Flagship (1.5B 4K GPU)", flagship.title)

        val gemma4 = models.first { it.id == "gemma4_e2b_litertlm" }
        assertEquals("Gemma 4 E2B", gemma4.shortBadge)
        assertTrue(gemma4.downloadUrl.startsWith("https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/"))
        assertTrue(gemma4.fileName.endsWith(".litertlm"))

        val deepseek = models.first { it.id == "deepseek_r1_1_5b_task" }
        assertEquals("DeepSeek R1 1.5B", deepseek.shortBadge)
        assertTrue(deepseek.downloadUrl.startsWith("https://huggingface.co/litert-community/DeepSeek-R1-Distill-Qwen-1.5B/resolve/main/"))
        assertTrue(deepseek.fileName.endsWith(".task"))

        val qwen3b = models.first { it.id == "qwen25_3b_litertlm" }
        assertEquals("Qwen 2.5 Coder 3B Instruct (8GB Pro)", qwen3b.title)
        assertEquals(8, qwen3b.recommendedRamGb)
        assertTrue(qwen3b.downloadUrl.contains("Qwen2.5-Coder-3B-Instruct"))

        assertTrue(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName("SmolLM-135M-Instruct_q8_ekv1280.task"))
        assertTrue(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName("Qwen3-0.6B.litertlm"))
        assertFalse(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(qwen3Fast.fileName))
        assertFalse(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(gemma3.fileName))
        assertFalse(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(flagship.fileName))
        assertFalse(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(gemma4.fileName))
        assertFalse(OxyOpenSourceModelSpec.isDeprecatedSmallModelFileName(deepseek.fileName))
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
        assertTrue(defaultGeneralDirective.contains("Understand the user's exact intent"))
        assertTrue(defaultGeneralDirective.length <= 160)
        OxyAiEngine.PromptDiscipline.entries.forEach { d ->
            val dir = engine.buildSystemInstruction(persona = persona, activeMemories = emptyList(), discipline = d)
            assertFalse("Directive for $d must not leak [VERIFIED FACTS] tags", dir.contains("[VERIFIED FACTS]"))
        }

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
        assertTrue(simpleQaDirective.contains("output code unless asked"))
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

        val sanitized = OxyAiEngine.sanitizeFinalGeneratedOutput("```html\n<h1>Hi</h1>", ensureClosedFence = true)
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

    @Test
    fun locationExtractionHandlesSelfLocationPhrasesAndCoordinateValidation() {
        val tools = OxyAgentTools()

        // Self-location phrases must yield blank locality so GPS coordinates anchor the search
        val nearMyLoc = tools.extractNearTarget("find nearest bank near my location")
        assertEquals("bank", nearMyLoc.poiTerm)
        assertEquals("", nearMyLoc.locality)
        assertTrue(tools.needsUserLocationForPrompt("find nearest bank near my location"))

        val inMyArea = tools.extractNearTarget("find atm in my area")
        assertEquals("atm", inMyArea.poiTerm)
        assertEquals("", inMyArea.locality)
        assertTrue(tools.needsUserLocationForPrompt("find atm in my area"))

        val goToBank = tools.extractNearTarget("i want to go to nearest bank")
        assertEquals("bank", goToBank.poiTerm)
        assertEquals("", goToBank.locality)
        assertTrue(tools.needsUserLocationForPrompt("i want to go to nearest bank"))

        val withinKm = tools.extractNearTarget("find nearest pharmacy within 5 km")
        assertEquals("pharmacy", withinKm.poiTerm)
        assertEquals("", withinKm.locality)

        val takeMeHospital = tools.extractNearTarget("take me to nearest hospital")
        assertEquals("hospital", takeMeHospital.poiTerm)
        assertEquals("", takeMeHospital.locality)

        // Coordinate sanity checks
        assertTrue(com.example.core.OxyLocationService.isValidLatLon(22.9825, 72.5936))
        assertFalse(com.example.core.OxyLocationService.isValidLatLon(0.0, 0.0))
        assertFalse(com.example.core.OxyLocationService.isValidLatLon(Double.NaN, 72.5))
        assertFalse(com.example.core.OxyLocationService.isValidLatLon(95.0, 72.5))
    }

    @Test
    fun codingParserSanitizerContinuationAndDiffPatchGuardsWorkCleanly() {
        // 1. Streaming repetition loop caught even when the final line is an incomplete partial token
        val streamingPartialLoop = "function calc() {\n  console;\n  console;\n  console;\n  con"
        val (trimmedStream, hitStreamLoop) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(streamingPartialLoop)
        assertTrue("Partial streaming tail must not mask console; loop", hitStreamLoop)
        assertFalse("Degenerate console; stub should be stripped", trimmedStream.contains("console;"))
        assertTrue(trimmedStream.contains("function calc()"))

        // 2. Valid multi-line code containing literal "\n\n" MUST NOT be corrupted by escape sanitizer
        val validJsWithEscapedNewline = """
            ```javascript
            function formatLines(items) {
              return items.join("\n\n");
            }
            ```
        """.trimIndent()
        val preserved = OxyOnDeviceRunner.sanitizeEscapedModelOutput(validJsWithEscapedNewline)
        assertEquals(validJsWithEscapedNewline, preserved)

        // Single-line JSON-escaped model output IS still repaired cleanly
        val brokenSingleLine = "```html\\n<h1>Hello</h1>\\n<p>World</p>\\n```"
        val repaired = OxyOnDeviceRunner.sanitizeEscapedModelOutput(brokenSingleLine)
        assertTrue(repaired.contains("```html\n<h1>Hello</h1>"))

        // 3. Markdown code fence parser handles trailing spaces, CRLF, and inline language+code
        val trailingSpaceFence = "Here is code:\r\n```kotlin   \r\nfun hi() = \"ok\"\r\n```"
        val blocksTrailing = parseMarkdownBlocks(trailingSpaceFence)
        val codeTrailing = blocksTrailing.filterIsInstance<MarkdownBlock.CodeBlock>()
        assertEquals(1, codeTrailing.size)
        assertEquals("kotlin", codeTrailing.first().language)
        assertEquals("fun hi() = \"ok\"", codeTrailing.first().code)

        val inlineHtmlFence = "```html <!DOCTYPE html><html><body><h1>Hi</h1></body></html>```"
        val blocksInline = parseMarkdownBlocks(inlineHtmlFence)
        val codeInline = blocksInline.filterIsInstance<MarkdownBlock.CodeBlock>()
        assertEquals(1, codeInline.size)
        assertEquals("html", codeInline.first().language)
        assertTrue(codeInline.first().code.contains("<h1>Hi</h1>"))

        // 4. Continuation merge preserves line breaks inside code fences (never glues code onto comment line)
        val partialCode = "```js\n// compute total\nconst a = 1;"
        val nextChunk = "const b = 2;\n```"
        val mergedCode = OxyAiEngine.mergeContinuationOverlap(partialCode, nextChunk)
        assertTrue("Expected newline between code statements, got:\n$mergedCode", mergedCode.contains("const a = 1;\nconst b = 2;"))

        // 5. Diff-Patch must NOT hijack a new coding request targeting a different language
        val htmlArtifact = com.example.agent.ExtractedCodeArtifact(
            messageId = "m1",
            language = "html",
            code = "<html>\n<body>\n<h1>Calc</h1>\n</body>\n</html>"
        )
        assertFalse(OxyDiffPatchEngine.shouldUseDiffPatchPrompt("write a python script to fix date formatting", htmlArtifact))
        assertTrue(OxyDiffPatchEngine.shouldUseDiffPatchPrompt("fix the button bug in the calculator", htmlArtifact))

        // 6. Diff-Patch & Canvas replacement work with CRLF / trailing spaces after fence language
        val crlfMsg = "Updated:\r\n```html  \r\n<h1>Old</h1>\r\n```"
        val replaced = OxyDiffPatchEngine.replaceCodeBlockInMessage(crlfMsg, "<h1>Old</h1>", "<h1>New</h1>")
        assertTrue(replaced.contains("<h1>New</h1>"))

        // 7. Safe HTML preview injects viewport & JS error guard overlay for scripted HTML apps
        val previewDoc = com.example.ui.components.buildSafeHtmlPreviewDocument("<!doctype html><html><head><title>App</title></head><body><button>Go</button><script>console.log(1);</script></body></html>")
        assertTrue(previewDoc.contains("name=\"viewport\""))
        assertTrue(previewDoc.contains("data-oxy-guard"))
    }

    @Test
    fun upgradedAiIntelligenceWeatherCurrencyUtilitySolverAndResilientSearchWork() {
        val tools = OxyAgentTools()

        // 1. Hinglish & concise factual knowledge triggers + query cleaning + standalone short questions
        assertTrue(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("Elon Musk kaun hai batao"))
        assertTrue(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("Quantum computing kya hota hai?"))
        assertTrue(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("India GDP 2026?"))
        assertFalse(com.example.agent.OxyPromptUnderstanding.isEllipticalFollowUp("Capital of France?"))
        assertTrue(com.example.agent.OxyPromptUnderstanding.isEllipticalFollowUp("why?"))
        assertEquals(
            "Elon Musk",
            com.example.agent.OxyPromptUnderstanding.stripHinglishQuestionBoilerplate("Elon Musk kaun hai batao")
        )

        // 2. Live Weather detection, city extraction, and automatic location prompting
        assertTrue(com.example.agent.OxyPromptUnderstanding.isWeatherQuery("What is the weather in Ahmedabad?"))
        assertEquals("Ahmedabad", com.example.agent.OxyPromptUnderstanding.extractWeatherLocation("What is the weather in Ahmedabad?"))
        assertFalse(tools.needsUserLocationForPrompt("What is the weather in Ahmedabad?"))
        assertTrue(tools.needsUserLocationForPrompt("What is the weather today?"))
        assertTrue(tools.needsUserLocationForPrompt("Will it rain near me?"))
        assertFalse(com.example.agent.OxyPromptUnderstanding.isWeatherQuery("Build a weather app in HTML"))
        assertEquals(OxyToolMode.SEARCH, tools.resolveEffectiveMode("weather in Mumbai", OxyToolMode.AUTO, false, null))
        assertEquals("Clear sky", tools.describeWmoWeatherCode(0))
        assertEquals("Thunderstorm", tools.describeWmoWeatherCode(95))

        // 3. Live Currency conversion parsing & routing
        assertEquals(
            Triple(100.0, "USD", "INR"),
            com.example.agent.OxyPromptUnderstanding.extractCurrencyConversion("Convert 100 usd to inr")
        )
        assertEquals(
            Triple(1.0, "USD", "INR"),
            com.example.agent.OxyPromptUnderstanding.extractCurrencyConversion("dollar rate today")
        )
        assertEquals(
            Triple(50.0, "EUR", "INR"),
            com.example.agent.OxyPromptUnderstanding.extractCurrencyConversion("50 euros in rupees")
        )
        assertEquals(OxyToolMode.SEARCH, tools.resolveEffectiveMode("100 usd to inr", OxyToolMode.AUTO, false, null))

        // 4. Deterministic direct utility solver (GST, units, exact math, device date/time)
        val gstReply = com.example.agent.OxyPromptUnderstanding.tryBuildDirectUtilityReply("18% gst on 1000")
        assertTrue("Expected 1180 in GST reply, got $gstReply", gstReply != null && gstReply.contains("1180"))
        val kelvinConv = com.example.agent.OxyPromptUnderstanding.tryBuildDirectUtilityReply("300 K to C")
        assertTrue("Expected 26.85 c, got $kelvinConv", kelvinConv != null && kelvinConv.contains("26.85 c"))
        val daysConv = com.example.agent.OxyPromptUnderstanding.tryBuildDirectUtilityReply("2 days to hours")
        assertTrue("Expected 48 hr, got $daysConv", daysConv != null && daysConv.contains("48 hr"))
        val dateReply = com.example.agent.OxyPromptUnderstanding.tryBuildDirectUtilityReply("What is today's date?")
        assertTrue("Expected verified date reply, got $dateReply", dateReply != null && dateReply.contains("Local device time"))
        assertEquals(null, com.example.agent.OxyPromptUnderstanding.tryBuildDirectUtilityReply("Write Python code to calculate 15% of 2400"))

        // 5. DuckDuckGo Lite HTML fallback parser
        val sampleLiteHtml = """
            <table>
              <tr><td><a class="result-link" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2F">Kotlin Language</a></td></tr>
              <tr><td class="result-snippet">Concise, multiplatform &amp; safe programming language.</td></tr>
            </table>
        """.trimIndent()
        val liteHits = tools.parseDuckDuckGoLiteHtml(sampleLiteHtml)
        assertEquals(1, liteHits.size)
        assertEquals("Kotlin Language", liteHits.first().title)
        assertEquals("https://kotlinlang.org/", liteHits.first().url)
        assertTrue(liteHits.first().snippet.contains("multiplatform & safe"))

        // 6. Model-family temperature floor & smart history filtering
        assertEquals(0.35f, OxyOnDeviceRunner.minSafeTemperatureForModel("gemma3-1b-it-int4.task"))
        assertEquals(0.18f, OxyOnDeviceRunner.minSafeTemperatureForModel("Qwen2.5-1.5B-Instruct_q8_ekv1280.task"))
        assertEquals(0.18f, OxyOnDeviceRunner.minSafeTemperatureForModel("Qwen2.5-3B-Instruct-8GB.litertlm"))
        assertEquals(0.45f, OxySettings().temperature)

        val priorMsgs = listOf(
            ChatMessage(id = "u1", role = "user", content = "Write a poem about rain"),
            ChatMessage(id = "a1", role = "assistant", content = "Drops fall softly..."),
            ChatMessage(id = "u2", role = "user", content = "Make a calculator in HTML"),
            ChatMessage(id = "a2", role = "assistant", content = "```html\n<h1>Calc</h1>\n```")
        )
        // Fresh factual query with live context drops unrelated old history
        assertTrue(
            OxyAiEngine.selectRelevantHistory("Who is the CEO of Apple?", false, false, true, priorMsgs).isEmpty()
        )
        // Follow-up referring to previous work preserves history
        assertEquals(
            4,
            OxyAiEngine.selectRelevantHistory("Fix the button bug in it", false, false, false, priorMsgs).size
        )

        // 7. Grounded live-fact fallback & ChatMessage branch source fallback
        val fallback = OxyAiEngine.buildFallbackFromLiveFacts(
            "VERIFIED LIVE KNOWLEDGE:\nPRIMARY ENCYCLOPEDIA SUMMARY (ISRO): The Indian Space Research Organisation is the national space agency of India."
        )
        assertTrue(fallback != null && fallback.contains("**ISRO:**"))

        val msgWithEmptyBranchSources = ChatMessage(
            id = "m_br",
            role = "assistant",
            content = "Answer",
            sources = listOf(mapOf("title" to "Wikipedia", "url" to "https://en.wikipedia.org/wiki/ISRO")),
            branches = listOf(mapOf("content" to "Answer", "engineUsed" to "OXY", "sources" to emptyList<Map<String, Any?>>()))
        )
        assertEquals(1, msgWithEmptyBranchSources.parsedSources().size)
    }

    @Test
    fun mediaPipeBusyErrorAndDuplicateJsPreviewSanitizerWork() {
        // 1. MediaPipe "Previous invocation still processing. Wait for done=true." error detection (direct & wrapped)
        assertTrue(
            OxyOnDeviceRunner.isPreviousInvocationBusyError(
                IllegalStateException("Previous invocation still processing. Wait for done=true.")
            )
        )
        assertTrue(
            OxyOnDeviceRunner.isPreviousInvocationBusyError(
                RuntimeException("wrapped", IllegalStateException("Wait for done=true."))
            )
        )
        assertFalse(
            OxyOnDeviceRunner.isPreviousInvocationBusyError(
                IllegalStateException("Out of memory loading model")
            )
        )
        assertFalse(OxyOnDeviceRunner.isPreviousInvocationBusyError(null))

        // 2. Duplicate top-level JS let/const declarations (e.g. `display` redeclared in calculator) are repaired safely
        val duplicateCalcHtml = """
            <!doctype html>
            <html><body>
            <input id="display">
            <script>
            const display = document.getElementById('display');
            let display = '';
            const count = 0;
            function helper() {
              const display = 'local';
              for (let i = 0; i < 3; i++) {}
            }
            </script>
            </body></html>
        """.trimIndent()
        val fixedCalc = com.example.ui.components.sanitizeDuplicateJsDeclarations(duplicateCalcHtml)
        assertTrue(fixedCalc.contains("var display = document.getElementById('display');"))
        assertTrue(fixedCalc.contains("var display = '';"))
        // Non-duplicated top-level const and scoped inner declarations remain untouched
        assertTrue(fixedCalc.contains("const count = 0;"))
        assertTrue(fixedCalc.contains("const display = 'local';"))
        assertTrue(fixedCalc.contains("for (let i = 0; i < 3; i++)"))

        // 3. Collision between top-level const and function name across scripts is also repaired
        val fnCollisionHtml = """
            <html><body>
            <script>const display = document.getElementById('display');</script>
            <script>function display(v) { return v; }</script>
            </body></html>
        """.trimIndent()
        val fixedFnCollision = buildSafeHtmlPreviewDocument(fnCollisionHtml)
        assertTrue(fixedFnCollision.contains("var display = document.getElementById('display');"))
        assertTrue(fixedFnCollision.contains("function display(v)"))

        // 4. Clean JS with no duplicates is untouched
        val cleanJsHtml = "<html><body><script>const displayEl = document.getElementById('display'); let current = '0';</script></body></html>"
        assertEquals(cleanJsHtml, com.example.ui.components.sanitizeDuplicateJsDeclarations(cleanJsHtml))
    }

    @Test
    fun browserActionRoutingAndContinuationRestartGuardWork() {
        val tools = OxyAgentTools()

        // 1. Browser delegation commands route to DEEP_RESEARCH and recover the real prior topic
        val pizzaHistory = listOf(
            ChatMessage(id = "u1", role = "user", content = "Italio's Pizza in Ahmedabad"),
            ChatMessage(id = "a1", role = "assistant", content = "Italio's Pizza is a popular restaurant in Ahmedabad."),
            ChatMessage(id = "u2", role = "user", content = "open google.com in ur browser and search it"),
            ChatMessage(id = "a2", role = "assistant", content = "To open Google.com...")
        )

        assertTrue(com.example.agent.OxyPromptUnderstanding.isBrowserActionPrompt("open google.com in ur browser and search it"))
        assertTrue(com.example.agent.OxyPromptUnderstanding.isExplicitBrowserOpenCommand("open google.com in ur browser and search it"))
        assertTrue(com.example.agent.OxyPromptUnderstanding.isBrowserActionPrompt("u do in your browser"))
        assertTrue(com.example.agent.OxyPromptUnderstanding.isExplicitBrowserOpenCommand("u do in your browser"))
        assertFalse(com.example.agent.OxyPromptUnderstanding.isBrowserActionPrompt("write Kotlin code to open a browser"))

        assertEquals(
            "Italio's Pizza in Ahmedabad",
            com.example.agent.OxyPromptUnderstanding.resolveEffectiveSearchQuery("open google.com in ur browser and search it", pizzaHistory.take(2))
        )
        assertEquals(
            "Italio's Pizza in Ahmedabad",
            com.example.agent.OxyPromptUnderstanding.resolveEffectiveSearchQuery("u do in your browser", pizzaHistory)
        )
        assertEquals(
            "Italio's Pizza Ahmedabad",
            com.example.agent.OxyPromptUnderstanding.resolveEffectiveSearchQuery(
                "open google.com in ur browser and search Italio's Pizza Ahmedabad",
                emptyList()
            )
        )
        assertEquals(
            OxyToolMode.DEEP_RESEARCH,
            tools.resolveEffectiveMode("open google.com in ur browser and search it", OxyToolMode.AUTO, false, null, pizzaHistory.take(2))
        )
        assertEquals(
            OxyToolMode.DEEP_RESEARCH,
            tools.resolveEffectiveMode("u do in your browser", OxyToolMode.AUTO, false, null, pizzaHistory)
        )

        // 2. Continuation pure restart from beginning is rejected (zero duplication!)
        val existingHtml = """
            ```html
            <!DOCTYPE html>
            <html>
            <head><title>Calculator</title></head>
            <body>
            <div class="calc">
              <input id="display" readonly>
              <button onclick="add('7')">7</button>
              <button onclick="add('8')">8</button>
        """.trimIndent()

        val pureRestart = """
            <!DOCTYPE html>
            <html>
            <head><title>Calculator</title></head>
            <body>
            <div class="calc">
              <input id="display" readonly>
        """.trimIndent()
        val restartRes = OxyAiEngine.smartMergeContinuation(existingHtml, pureRestart)
        assertTrue("Pure restart from beginning must be flagged", restartRes.restartedFromBeginning)
        assertEquals(0, restartRes.addedNewChars)
        assertEquals(existingHtml, restartRes.mergedText)

        // 3. Restart that passes through the cutoff anchor recovers ONLY the genuinely new suffix
        val restartWithNewTail = """
            ```html
            <!DOCTYPE html>
            <html>
            <head><title>Calculator</title></head>
            <body>
            <div class="calc">
              <input id="display" readonly>
              <button onclick="add('7')">7</button>
              <button onclick="add('8')">8</button>
              <button onclick="add('9')">9</button>
            </div>
            </body>
            </html>
            ```
        """.trimIndent()
        val recoveredRes = OxyAiEngine.smartMergeContinuation(existingHtml, restartWithNewTail)
        assertFalse("Recovered continuation past cutoff should succeed", recoveredRes.restartedFromBeginning)
        assertTrue(recoveredRes.addedNewChars > 10)
        assertTrue(recoveredRes.mergedText.contains("<button onclick=\"add('9')\">9</button>"))
        // Must contain <!DOCTYPE html> ONLY ONCE (no duplicate header!)
        assertEquals(1, Regex("<!DOCTYPE html>").findAll(recoveredRes.mergedText).count())

        // 4. Redundant opening ```html fence inside an already-open fence is stripped cleanly
        val redundantFenceCont = "```html\n  <button onclick=\"add('9')\">9</button>\n</div>\n```"
        val fenceCleanRes = OxyAiEngine.smartMergeContinuation(existingHtml, redundantFenceCont)
        assertFalse(fenceCleanRes.restartedFromBeginning)
        assertEquals(1, Regex("```html").findAll(fenceCleanRes.mergedText).count())
        assertTrue(fenceCleanRes.mergedText.endsWith("```"))

        // 5. Continuation system & user prompts include open-fence rule and strict cutoff markers
        val contSys = OxyAiEngine.buildContinuationSystemInstruction(existingHtml)
        assertTrue(contSys.contains("CONTINUATION MODE ONLY"))
        assertTrue(contSys.contains("ALREADY inside an open code block"))
        val contPrompt = OxyAiEngine.buildContinuationUserPrompt("Build calculator", existingHtml)
        assertTrue(contPrompt.contains("<<<CUTOFF>>>"))
        assertTrue(contPrompt.contains("<<<END_CUTOFF>>>"))
    }

    @Test
    fun endToEndAllAiFeaturesAndNewModelsSuite() {
        // 1. New models display badges & model-family temperature calibration
        val gemma4Settings = OxySettings(onDeviceModelPath = "/data/user/0/app/files/oxy_models/gemma-4-E2B-it.litertlm")
        assertEquals("Gemma 4 E2B", gemma4Settings.activeModelDisplayName)
        assertEquals(0.35f, OxyOnDeviceRunner.minSafeTemperatureForModel("gemma-4-E2B-it.litertlm"))

        val deepseekSettings = OxySettings(onDeviceModelPath = "/data/user/0/app/files/oxy_models/deepseek_q8_ekv1280.task")
        assertEquals("DeepSeek R1 1.5B", deepseekSettings.activeModelDisplayName)
        assertEquals(0.50f, OxyOnDeviceRunner.minSafeTemperatureForModel("deepseek_q8_ekv1280.task"))

        // 2. DeepSeek R1 <think> & Gemma 4 <|thought|> / <turn|> output cleanup
        val deepseekFull = "<think>First calculate 12 * 12 = 144.</think>\nThe answer is 144.<｜end▁of▁sentence｜>"
        val deepseekScan = OxyOnDeviceRunner.extractCleanPrefixBeforeStop(deepseekFull, isStreamingChunk = false)
        assertTrue(deepseekScan.hitStopMarker)
        assertEquals("The answer is 144.", deepseekScan.cleanText)

        val deepseekStreaming = OxyOnDeviceRunner.extractCleanPrefixBeforeStop("<think>Checking steps", isStreamingChunk = true)
        assertFalse(deepseekStreaming.hitStopMarker)
        assertTrue(deepseekStreaming.cleanText.startsWith("_Reasoning"))
        assertFalse(deepseekStreaming.cleanText.contains("<think>"))

        val gemma4Full = "<|thought|>Plan answer briefly.<|thought|>Namaste! How can I help?<turn|>"
        val gemma4Scan = OxyOnDeviceRunner.extractCleanPrefixBeforeStop(gemma4Full, isStreamingChunk = false)
        assertTrue(gemma4Scan.hitStopMarker)
        assertEquals("Namaste! How can I help?", gemma4Scan.cleanText)

        // 3. SingleTurnResponseGuard enforces exactly-once completion
        val guard = com.example.agent.SingleTurnResponseGuard("turn_test_1")
        assertFalse(guard.isCompleted())
        assertTrue(guard.tryMarkCompleted())
        assertTrue(guard.isCompleted())
        assertFalse(guard.tryMarkCompleted())

        // 4. Deep Think + User Memory Fact injection across all built-in personas
        val engine = OxyAiEngine()
        val memories = listOf(
            com.example.data.model.MemoryFact(id = "mem1", fact = "Prefer concise Hinglish replies", enabled = true),
            com.example.data.model.MemoryFact(id = "mem2", fact = "Uses Jetpack Compose", enabled = true)
        )
        val deepThinkDirective = engine.buildSystemInstruction(
            persona = OxyBuiltInDefaults.builtInPersonas.first(),
            activeMemories = memories,
            discipline = OxyAiEngine.PromptDiscipline.CODING,
            deepThinkEnabled = true,
            userPrompt = "Build an HTML calculator"
        )
        assertTrue(deepThinkDirective.contains("Think carefully through assumptions"))
        assertTrue(deepThinkDirective.contains("Prefer concise Hinglish replies"))
        assertTrue(deepThinkDirective.contains("never redeclare the same let/const"))

        // 5. All built-in personas and templates have valid non-blank metadata & tool modes
        assertTrue(OxyBuiltInDefaults.builtInPersonas.size >= 4)
        OxyBuiltInDefaults.builtInPersonas.forEach { p ->
            assertTrue(p.id.isNotBlank())
            assertTrue(p.name.isNotBlank())
            assertTrue(p.systemPrompt.isNotBlank())
        }
        assertTrue(OxyBuiltInDefaults.builtInTemplates.size >= 5)
        OxyBuiltInDefaults.builtInTemplates.forEach { t ->
            assertTrue(t.title.isNotBlank())
            assertTrue(t.promptText.isNotBlank())
            OxyToolMode.safeValueOf(t.recommendedTool)
        }

        // 6. ChatMessage multi-branch switching preserves active branch content & trace steps
        val branchedMsg = ChatMessage(
            id = "m_multi",
            role = "assistant",
            content = "First draft",
            activeBranchIndex = 1,
            branches = listOf(
                mapOf("content" to "First draft", "engineUsed" to "Gemma 3", "traceSteps" to emptyList<Map<String, Any?>>()),
                mapOf(
                    "content" to "Second smarter draft",
                    "engineUsed" to "Gemma 4 E2B",
                    "traceSteps" to listOf(mapOf("title" to "On-Device", "detail" to "Gemma 4", "status" to "DONE", "durationMs" to 120L))
                )
            )
        )
        assertEquals("Second smarter draft", branchedMsg.activeBranch()?.content)
        assertEquals("Gemma 4 E2B", branchedMsg.activeBranch()?.engineUsed)
        assertEquals(1, branchedMsg.parsedTraceSteps().size)

        // 7. History builder strips corrupted repetition-loop turns so follow-ups stay clean
        val poisonedHistory = listOf(
            ChatMessage(id = "u1", role = "user", content = "Write JS"),
            ChatMessage(id = "a1", role = "assistant", content = "function f() {\nconsole;\nconsole;\nconsole;\nconsole;\n}"),
            ChatMessage(id = "u2", role = "user", content = "Explain Compose"),
            ChatMessage(id = "a2", role = "assistant", content = "Jetpack Compose is Android's declarative UI toolkit.")
        )
        val builtPrompt = OxyOnDeviceRunner.buildBudgetedChatTemplatePrompt(
            systemInstruction = "Be concise.",
            recentHistory = poisonedHistory,
            userPrompt = "Give an example",
            totalKvBudgetTokens = 4096
        )
        assertFalse("Corrupted loop turn must be excluded from prompt history", builtPrompt.contains("console;\nconsole;"))
        assertTrue(builtPrompt.contains("Jetpack Compose is Android's declarative UI toolkit."))
    }

    @Test
    fun upgradedPromptUnderstandingHandlesHinglishQaStyleConstraintsShorthandAndPronounCoreference() {
        val engine = OxyAiEngine()

        // 1. "Explain X in Hinglish / Hindi" must classify as SIMPLE_QA with language directive, NOT CREATIVE/TRANSLATION
        val hinglishQa = com.example.agent.OxyPromptUnderstanding.analyzePrompt(
            userPrompt = "Explain black holes in Hinglish",
            toolMode = OxyToolMode.AUTO
        )
        assertEquals(com.example.agent.OxyTaskIntent.SIMPLE_QA, hinglishQa.intent)
        assertTrue(hinglishQa.styleAndLanguageDirective?.contains("Hinglish") == true)
        assertTrue(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("Explain black holes in Hinglish"))

        val hindiQa = com.example.agent.OxyPromptUnderstanding.analyzePrompt(
            userPrompt = "Explain gravity in Hindi",
            toolMode = OxyToolMode.AUTO
        )
        assertEquals(com.example.agent.OxyTaskIntent.SIMPLE_QA, hindiQa.intent)
        assertTrue(hindiQa.styleAndLanguageDirective?.contains("Hindi") == true)
        assertTrue(com.example.agent.OxyPromptUnderstanding.isFactualKnowledgeQuery("Explain gravity in Hindi"))

        // True translation requests still route to TRANSLATION
        val trueTranslation = com.example.agent.OxyPromptUnderstanding.analyzePrompt(
            userPrompt = "Translate good morning to Hindi",
            toolMode = OxyToolMode.AUTO
        )
        assertEquals(com.example.agent.OxyTaskIntent.TRANSLATION, trueTranslation.intent)
        val shortPhraseTranslation = com.example.agent.OxyPromptUnderstanding.analyzePrompt(
            userPrompt = "Good night in Hindi",
            toolMode = OxyToolMode.AUTO
        )
        assertEquals(com.example.agent.OxyTaskIntent.TRANSLATION, shortPhraseTranslation.intent)

        // 2. Style, length, and formatting constraint extraction
        val threeBullets = com.example.agent.OxyPromptUnderstanding.extractStyleAndLanguageConstraints("Explain Docker in 3 bullets")
        assertTrue("Expected exact bullet count directive, got: $threeBullets", threeBullets?.contains("exactly 3") == true)

        val tableFmt = com.example.agent.OxyPromptUnderstanding.extractStyleAndLanguageConstraints("Compare SSD vs HDD in a table")
        assertTrue(tableFmt?.contains("Markdown table") == true)

        val eli5 = com.example.agent.OxyPromptUnderstanding.extractStyleAndLanguageConstraints("Explain blockchain ELI5")
        assertTrue(eli5?.contains("beginner-friendly") == true)

        val oneLine = com.example.agent.OxyPromptUnderstanding.extractStyleAndLanguageConstraints("What is DNS in one line?")
        assertTrue(oneLine?.contains("1–2 crisp sentences") == true)

        // System instruction embeds style directive and provides default GENERAL clarity guidance
        val corePersona = OxyBuiltInDefaults.builtInPersonas.first { it.id == "builtin_oxy_core" }
        val builtSystem = engine.buildSystemInstruction(
            persona = corePersona,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.GENERAL,
            styleAndLanguageDirective = threeBullets
        )
        assertTrue(builtSystem.contains("Understand the user's exact intent"))
        assertTrue(builtSystem.contains("exactly 3"))

        // 3. Casual SMS shorthand & typo understanding
        val shorthandDiff = com.example.agent.OxyPromptUnderstanding.analyzePrompt(
            userPrompt = "plz expln diff btw tcp and udp",
            toolMode = OxyToolMode.AUTO
        )
        assertEquals(com.example.agent.OxyTaskIntent.STRATEGY_COMPARISON, shorthandDiff.intent)

        val shorthandQa = com.example.agent.OxyPromptUnderstanding.analyzePrompt(
            userPrompt = "wht is ram btado",
            toolMode = OxyToolMode.AUTO
        )
        assertEquals(com.example.agent.OxyTaskIntent.SIMPLE_QA, shorthandQa.intent)
        assertTrue(shorthandQa.styleAndLanguageDirective?.contains("Hinglish") == true)

        // 4. Multi-turn pronoun coreference anchor & search query fusion
        val history = listOf(
            ChatMessage(id = "u1", role = "user", content = "Who is Elon Musk?"),
            ChatMessage(id = "a1", role = "assistant", content = "Elon Musk is the CEO of Tesla and SpaceX.")
        )
        val followUpAnalysis = com.example.agent.OxyPromptUnderstanding.analyzePrompt(
            userPrompt = "When was he born and what is his net worth?",
            toolMode = OxyToolMode.AUTO,
            recentHistory = history
        )
        assertTrue(
            "Expected search query fused with prior subject Elon Musk, got: ${followUpAnalysis.effectiveSearchQuery}",
            followUpAnalysis.effectiveSearchQuery.contains("Elon Musk", ignoreCase = true)
        )
        assertTrue(
            "Expected follow-up coreference hint referencing Elon Musk, got: ${followUpAnalysis.followUpContextHint}",
            followUpAnalysis.followUpContextHint?.contains("Elon Musk", ignoreCase = true) == true
        )
    }

    @Test
    fun activeBackgroundTaskConflictDetectorWarnsOnNewChatAndOtherChatsOnly() {
        // Active task in chat_1 -> user taps New Chat (targetConversationId = null) -> MUST show popup
        assertTrue(
            com.example.viewmodel.OxyAgentViewModel.shouldWarnActiveBackgroundTask(
                isTaskActive = true,
                runningConversationId = "chat_1",
                targetConversationId = null
            )
        )
        // Active task in chat_1 -> user tries to send in chat_2 -> MUST show popup
        assertTrue(
            com.example.viewmodel.OxyAgentViewModel.shouldWarnActiveBackgroundTask(
                isTaskActive = true,
                runningConversationId = "chat_1",
                targetConversationId = "chat_2"
            )
        )
        // Active task in chat_1 -> user is still in chat_1 -> do NOT show cross-chat popup
        assertFalse(
            com.example.viewmodel.OxyAgentViewModel.shouldWarnActiveBackgroundTask(
                isTaskActive = true,
                runningConversationId = "chat_1",
                targetConversationId = "chat_1"
            )
        )
        // No active task -> user taps New Chat -> do NOT show popup
        assertFalse(
            com.example.viewmodel.OxyAgentViewModel.shouldWarnActiveBackgroundTask(
                isTaskActive = false,
                runningConversationId = "chat_1",
                targetConversationId = null
            )
        )
    }

    @Test
    fun codeStudioEngineFusesSplitWebBlocksRepairsJsBugsAuditsAppsAndIsolatesHistory() {
        // 1. Embedded KV cap parsing & O(1) hot-path hard-stop check
        assertEquals(1280, OxyOnDeviceRunner.parseEmbeddedKvCap("Qwen2.5-1.5B-Instruct_q8_ekv1280.task"))
        assertEquals(4096, OxyOnDeviceRunner.parseEmbeddedKvCap("Qwen2.5-1.5B-Instruct_q8_ekv4096.litertlm"))
        assertEquals(null, OxyOnDeviceRunner.parseEmbeddedKvCap("gemma-4-E2B-it.litertlm"))
        assertTrue(OxyOnDeviceRunner.hasHardStopInTail("Hello world!<|im_end|>"))
        assertFalse(OxyOnDeviceRunner.hasHardStopInTail("const result = 2 + 2;"))

        // 2. Coding sub-type routing
        assertEquals(
            com.example.agent.CodingSubType.WEB_APP_HTML,
            com.example.agent.OxyCodeStudioEngine.detectCodingSubType("Make a calculator")
        )
        assertEquals(
            com.example.agent.CodingSubType.GENERAL_CODE,
            com.example.agent.OxyCodeStudioEngine.detectCodingSubType("Write a calculator in Python")
        )
        val calcSystemPrompt = com.example.agent.OxyCodeStudioEngine.buildCodingSystemPrompt(
            com.example.agent.CodingSubType.WEB_APP_HTML,
            "Make a calculator"
        )
        assertTrue(calcSystemPrompt.contains("Calculator", ignoreCase = true))
        assertTrue(calcSystemPrompt.contains("<!DOCTYPE html>"))

        // 3. Multi-block HTML + CSS + JS fusion into one Live-Preview-ready ```html file
        val splitReply = """
            Here is your app:
            ```html
            <!DOCTYPE html>
            <html><head><link rel="stylesheet" href="style.css"></head>
            <body><input id="calcScreen"><button onclick="add('1')">1</button><script src="app.js"></script></body></html>
            ```
            ```css
            body { background: #111; color: #fff; }
            ```
            ```javascript
            function add(v) { document.getElementById('calcScreen').value += v; }
            ```
        """.trimIndent()
        val fused = com.example.agent.OxyCodeStudioEngine.fuseSplitWebCodeBlocks(splitReply)
        assertTrue(fused.contains("<style>"))
        assertTrue(fused.contains("background: #111"))
        assertTrue(fused.contains("<script>"))
        assertTrue(fused.contains("function add(v)"))
        assertFalse(fused.contains("href=\"style.css\""))
        assertFalse(fused.contains("src=\"app.js\""))

        // 4. HTML/JS auto-repair: unclosed script + unbalanced brace + duplicate let + onclick alias
        val brokenHtml = """
            <!DOCTYPE html>
            <html><body>
            <input id="out">
            <button onclick="appendToDisplay('7')">7</button>
            <script>
            let display = document.getElementById('out');
            let display = '';
            function append(v) {
              display.value += v;
        """.trimIndent()
        val repaired = com.example.agent.OxyCodeStudioEngine.repairHtmlDocument(brokenHtml)
        assertTrue("Expected closed </script>", repaired.contains("</script>"))
        assertTrue("Expected closed </html>", repaired.contains("</html>"))
        assertTrue("Expected duplicate let downgraded to var", repaired.contains("var display"))
        assertTrue("Expected onclick alias bridged to append", repaired.contains("window.appendToDisplay = append"))

        // 5. HTML App Auditor rejects stub/broken calculator and accepts complete interactive calculator
        val stubCalc = "<!DOCTYPE html><html><body><input id='d'><button>1</button><script>// TODO implement</script></body></html>"
        val badAudit = com.example.agent.OxyCodeStudioEngine.auditHtmlApp(stubCalc, "Make a calculator")
        assertFalse("Stub calculator must fail audit", badAudit.isValid)
        assertTrue(badAudit.defects.isNotEmpty())

        val workingCalc = """
            <!DOCTYPE html>
            <html><head><style>body{background:#0f172a;color:#fff;}</style></head>
            <body>
            <div id="calcScreen">0</div>
            <div class="grid">
              <button data-v="7">7</button><button data-v="8">8</button><button data-v="9">9</button><button data-v="/">/</button>
              <button data-v="4">4</button><button data-v="5">5</button><button data-v="6">6</button><button data-v="*">*</button>
              <button data-v="1">1</button><button data-v="2">2</button><button data-v="3">3</button><button data-v="-">-</button>
              <button data-v="0">0</button><button data-v=".">.</button><button data-v="C">C</button><button data-v="+">+</button>
              <button data-v="=">=</button>
            </div>
            <script>
            const screenEl = document.getElementById('calcScreen');
            let expr = '';
            document.querySelectorAll('button').forEach(btn => {
              btn.addEventListener('click', () => {
                const v = btn.dataset.v;
                if (v === 'C') { expr = ''; screenEl.textContent = '0'; return; }
                if (v === '=') {
                  try {
                    const safe = expr.replace(/[^0-9+\-*/.()]/g, '');
                    const res = Function('return (' + safe + ')')();
                    expr = Number.isFinite(res) ? String(res) : 'Error';
                  } catch { expr = 'Error'; }
                  screenEl.textContent = expr;
                  return;
                }
                expr += v;
                screenEl.textContent = expr;
              });
            });
            </script>
            </body></html>
        """.trimIndent()
        val goodAudit = com.example.agent.OxyCodeStudioEngine.auditHtmlApp(workingCalc, "Make a calculator")
        assertTrue("Complete working calculator must pass audit: ${goodAudit.defects}", goodAudit.isValid)

        // 6. Standalone coding prompts get zero unrelated chat history pollution; follow-ups retain history
        val chatHistory = listOf(
            ChatMessage(id = "u1", role = "user", content = "Who is the PM of India?"),
            ChatMessage(id = "a1", role = "assistant", content = "Narendra Modi is the Prime Minister of India.")
        )
        val standaloneCodingHistory = OxyAiEngine.selectRelevantHistory(
            userPrompt = "Make a calculator",
            isGreeting = false,
            usePatchMode = false,
            hasFreshToolContext = false,
            recentHistory = chatHistory,
            discipline = OxyAiEngine.PromptDiscipline.CODING
        )
        assertTrue("Standalone coding request must get 100% clean KV context", standaloneCodingHistory.isEmpty())

        val followUpCodingHistory = OxyAiEngine.selectRelevantHistory(
            userPrompt = "Add dark mode to it",
            isGreeting = false,
            usePatchMode = false,
            hasFreshToolContext = false,
            recentHistory = chatHistory,
            discipline = OxyAiEngine.PromptDiscipline.CODING
        )
        assertEquals(2, followUpCodingHistory.size)
    }

    @Test
    fun projectWorkspaceManagerParsesFilesBuildsCompactContextAndBundlesMultiFileHtml() {
        // 1. Strict path sanitizer prevents directory traversal and dot-files
        assertEquals("index.html", com.example.agent.OxyProjectWorkspaceManager.sanitizeRelativeFilePath("./index.html"))
        assertEquals("src/app.js", com.example.agent.OxyProjectWorkspaceManager.sanitizeRelativeFilePath("src\\app.js"))
        assertEquals(null, com.example.agent.OxyProjectWorkspaceManager.sanitizeRelativeFilePath("../secret.txt"))
        assertEquals(null, com.example.agent.OxyProjectWorkspaceManager.sanitizeRelativeFilePath("src/../../etc/passwd"))
        assertEquals(null, com.example.agent.OxyProjectWorkspaceManager.sanitizeRelativeFilePath(".env"))
        assertEquals(null, com.example.agent.OxyProjectWorkspaceManager.sanitizeRelativeFilePath("src/.hidden"))

        // 2. Auto-create project detection & folder naming
        val multiFileReply = """
            Here is your calculator project:
            ```html file="index.html"
            <!DOCTYPE html>
            <html>
            <head><link rel="stylesheet" href="styles.css"></head>
            <body>
            <div id="screen">0</div>
            <button id="btn">1</button>
            <script src="app.js"></script>
            </body>
            </html>
            ```
            ```css
            /* file: styles.css */
            body { background: #191F1F; color: #fff; }
            ```
            ```javascript
            // file: app.js
            document.getElementById('btn').onclick = () => {
              document.getElementById('screen').textContent = '1';
            };
            ```
        """.trimIndent()
        assertTrue(
            com.example.agent.OxyProjectWorkspaceManager.shouldAutoCreateProjectForPrompt(
                "Build a modern calculator web app",
                multiFileReply
            )
        )
        assertFalse(
            com.example.agent.OxyProjectWorkspaceManager.shouldAutoCreateProjectForPrompt(
                "Explain what a calculator is",
                multiFileReply
            )
        )
        val suggested = com.example.agent.OxyProjectWorkspaceManager.suggestProjectNameFromPrompt("Build a modern calculator web app")
        assertTrue("Expected concise title containing Calculator, got: $suggested", suggested.contains("Calculator"))

        // 3. Parse explicit file="..." headers, leading file comments, and oxy-patch blocks
        val parsed = com.example.agent.OxyProjectWorkspaceManager.parseProjectFileActions(
            markdown = multiFileReply,
            existingFiles = emptyList()
        )
        assertEquals(3, parsed.size)
        assertEquals("index.html", parsed[0].relativePath)
        assertEquals("styles.css", parsed[1].relativePath)
        assertFalse(parsed[1].content.contains("/* file:"))
        assertEquals("app.js", parsed[2].relativePath)
        assertFalse(parsed[2].content.contains("// file:"))

        val existingFiles = parsed.map {
            com.example.agent.OxyProjectFile(
                relativePath = it.relativePath,
                content = it.content,
                language = it.language,
                sizeBytes = it.content.length.toLong(),
                lineCount = it.content.lines().size,
                lastModifiedMs = 1000L
            )
        }
        val patchReply = """
            ```oxy-patch file="app.js"
            <<<<<<< SEARCH
            document.getElementById('screen').textContent = '1';
            =======
            document.getElementById('screen').textContent = '42';
            >>>>>>> REPLACE
            ```
        """.trimIndent()
        val parsedPatch = com.example.agent.OxyProjectWorkspaceManager.parseProjectFileActions(
            markdown = patchReply,
            existingFiles = existingFiles
        )
        assertEquals(1, parsedPatch.size)
        assertTrue(parsedPatch.first().isPatch)
        assertEquals("app.js", parsedPatch.first().relativePath)
        assertTrue(parsedPatch.first().patchBlock != null)

        // 4. Compact project context lists full folder tree and prioritizes focused/mentioned file within budget
        val project = com.example.agent.OxyProjectFolder(
            id = "calculator_ab12cd",
            name = "Calculator App",
            entryFile = "index.html",
            files = existingFiles
        )
        val context = com.example.agent.OxyProjectWorkspaceManager.buildCompactProjectContext(
            project = project,
            userPrompt = "Fix the button click in app.js",
            focusedFilePath = "app.js",
            maxChars = 1600
        )
        assertTrue(context.contains("ACTIVE PROJECT WORKSPACE: Calculator App"))
        assertTrue(context.contains("- index.html"))
        assertTrue(context.contains("- styles.css"))
        assertTrue(context.contains("- app.js"))
        assertTrue(context.contains("=== FILE: app.js ==="))
        assertTrue("Context should stay within compact KV budget, was ${context.length}", context.length <= 1650)

        // 5. Multi-file HTML preview bundler inlines styles.css and app.js cleanly
        val tempRoot = java.io.File(System.getProperty("java.io.tmpdir"), "oxy_test_ws_${System.nanoTime()}")
        try {
            val manager = com.example.agent.OxyProjectWorkspaceManager(tempRoot)
            val bundled = manager.buildBundledProjectHtml(project)
            assertTrue(bundled != null)
            assertTrue(bundled!!.contains("<style>"))
            assertTrue(bundled.contains("background: #191F1F"))
            assertTrue(bundled.contains("<script>"))
            assertTrue(bundled.contains("document.getElementById('btn').onclick"))
            assertFalse(bundled.contains("href=\"styles.css\""))
            assertFalse(bundled.contains("src=\"app.js\""))

            val exportBundle = manager.exportProjectAsBundleText(project)
            assertTrue(exportBundle.contains("# OXY Project: Calculator App"))
            assertTrue(exportBundle.contains("file=\"index.html\""))
            assertTrue(exportBundle.contains("file=\"styles.css\""))
            assertTrue(exportBundle.contains("file=\"app.js\""))
        } finally {
            tempRoot.deleteRecursively()
        }

        // 6. Active project mode keeps AI system directive project-aware and trims old chat history
        val engine = OxyAiEngine()
        val persona = OxyBuiltInDefaults.builtInPersonas.first()
        val projectDirective = engine.buildSystemInstruction(
            persona = persona,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.CODING,
            hasActiveProject = true
        )
        assertTrue(projectDirective.contains("Project Workspace active"))
        assertTrue(projectDirective.contains("file=\"filename.ext\""))
        assertTrue(projectDirective.contains("NEVER emit empty fences"))

        val longHistory = (1..6).map { i ->
            ChatMessage(id = "p$i", role = if (i % 2 == 1) "user" else "assistant", content = "Turn $i")
        }
        val activeProjHistory = OxyAiEngine.selectRelevantHistory(
            userPrompt = "Make the background darker",
            isGreeting = false,
            usePatchMode = false,
            hasFreshToolContext = false,
            recentHistory = longHistory,
            discipline = OxyAiEngine.PromptDiscipline.CODING,
            hasActiveProject = true
        )
        assertEquals(2, activeProjHistory.size)
    }

    @Test
    fun webDevKnowledgeBaseMasterSpecLocationDirectionsAndTokenUsageWorkEndToEnd() {
        // 1. Inbuilt Web Dev Knowledge Base: 5 themes + 6 starter recipes + barebones UI polish
        assertEquals(5, com.example.agent.OxyWebDevKnowledgeBase.builtInThemes.size)
        assertEquals(6, com.example.agent.OxyWebDevKnowledgeBase.builtInIdeas.size)
        val barebonesCalc = """
            <!DOCTYPE html>
            <html>
            <head><style>body { font-family: Arial, sans-serif; background-color: #f0f0f0; }</style></head>
            <body>
            <div class="calculator"><input type="text" id="display"><button>7</button><button>8</button><button>9</button></div>
            <script>let x = 0;</script>
            </body></html>
        """.trimIndent()
        assertTrue(com.example.agent.OxyCodeStudioEngine.needsModernUiPolish(barebonesCalc))
        val polished = com.example.agent.OxyCodeStudioEngine.repairHtmlDocument(
            barebonesCalc,
            uiThemeId = "obsidian_glass",
            userPrompt = "Make a scientific calculator"
        )
        assertTrue("Expected Oxy UI polish style tag injected", polished.contains("data-oxy-ui-polish"))
        assertTrue("Expected Obsidian Glass surface token", polished.contains("#090d16"))

        // Calculator auditor catches missing digits 1-6 and missing scientific functions
        val missingDigitsAudit = com.example.agent.OxyCodeStudioEngine.auditHtmlApp(
            barebonesCalc,
            "Build a scientific calculator"
        )
        assertFalse(missingDigitsAudit.isValid)
        assertTrue(missingDigitsAudit.defects.any { it.contains("missing digits", ignoreCase = true) })
        assertTrue(missingDigitsAudit.defects.any { it.contains("scientific keys/functions", ignoreCase = true) })

        // 2. Project Workspace rejects empty stub oxy-patch fences (fixes broken "Improve with OXY" output)
        val brokenStub = "```oxy-patch file=\"index.html\" SEARCH/REPLACE\n```"
        val stubActions = com.example.agent.OxyProjectWorkspaceManager.parseProjectFileActions(
            markdown = brokenStub,
            existingFiles = emptyList()
        )
        assertTrue("Malformed empty oxy-patch stub must be ignored", stubActions.isEmpty())

        // 3. Master Prompt Architect distills 6,000+ char multi-section PRDs like OXY.FUNI cleanly
        val oxyFuniMasterPrompt = """
            MASTER PROMPT — OXY.FUNI
            Premium Furniture E-Commerce Website | Full-Stack Development

            1. ROLE
            Act as an elite full-stack software engineer and senior UI/UX designer.
            Build a real working e-commerce platform with authentication, checkout, and admin dashboard.

            2. BRAND IDENTITY
            Brand name: OXY.FUNI
            Business type: Furniture Store / Furniture E-Commerce.
            Strict design rules:
            - NO purple gradients.
            - NO AI-generated generic dashboard aesthetics.
            - NO excessive glassmorphism.
            - NO unnecessary glowing effects.

            3. HOMEPAGE
            Hero section, featured collections, best-selling furniture, newsletter, footer.

            4. PRODUCT CATALOG
            Categories:
            - Sofas
            - Beds
            - Chairs
            - Tables
            - Wardrobes
            - Dining Furniture

            5. PRODUCT DETAILS PAGE
            Multiple product images, image zoom, variants, dimensions, materials, add to cart.

            6. SHOPPING CART
            Add products, change quantities, validated coupon codes, delivery charges.

            7. CHECKOUT AND PAYMENTS
            UPI, online payment gateway, cash on delivery, server-side price verification.

            8. USER AUTHENTICATION
            Sign up, login, logout, saved addresses, wishlist, order history.

            9. ADMIN DASHBOARD
            Total revenue, order management, product CRUD, coupon management.

            10. ADVANCED ANIMATION SYSTEM
            Use Framer Motion for page transitions and cart drawer slide.

            11. DATABASE SCHEMA
            PostgreSQL tables: users, products, orders, cart_items, coupons, reviews.
        """.trimIndent()
        assertTrue(com.example.agent.OxyMasterPromptArchitect.isMasterSpecPrompt(oxyFuniMasterPrompt))
        val spec = com.example.agent.OxyMasterPromptArchitect.distillMasterSpec(oxyFuniMasterPrompt)
        org.junit.Assert.assertNotNull(spec)
        assertEquals("OXY.FUNI", spec!!.brandOrTitle)
        assertEquals("editorial_light", spec.preferredThemeIdOverride)
        assertTrue(spec.strictDesignRules.any { it.contains("NO purple gradients", ignoreCase = true) })
        assertTrue(spec.requestedStack.any { it.equals("PostgreSQL", ignoreCase = true) })
        assertTrue(spec.databaseTables.any { it.equals("products", ignoreCase = true) })
        assertTrue(spec.modules.size >= 4)
        assertTrue("Distilled brief should stay compact for 4K KV (< 1800 chars), was ${spec.compactPromptBrief.length}", spec.compactPromptBrief.length < 1800)
        assertTrue(spec.compactPromptBrief.contains("OXY.FUNI"))
        assertTrue(spec.compactPromptBrief.contains("NO purple gradients"))

        // 4. Location Search: Google Maps Directions URLs + brand-first 2-3 POI padding
        val tools = OxyAgentTools()
        val userLoc = com.example.core.UserLocationFix(22.9825, 72.5936, "Isanpur")
        val dirUrl = tools.buildGoogleMapsDirectionsUrl(22.9900, 72.6000, userLoc)
        assertTrue(dirUrl.startsWith("https://www.google.com/maps/dir/?api=1"))
        assertTrue(dirUrl.contains("origin=22.982500,72.593600"))
        assertTrue(dirUrl.contains("destination=22.990000,72.600000"))
        assertTrue(dirUrl.contains("travelmode=driving"))

        val samplePois = listOf(
            OxyAgentTools.ParsedLocalPoi("IndianOil Pump", "Addr 1", 22.9830, 72.5940, 0.3, "fuel", "https://osm/1"),
            OxyAgentTools.ParsedLocalPoi("HP Auto Care", "Addr 2", 22.9860, 72.5960, 0.9, "HP", "https://osm/2"),
            OxyAgentTools.ParsedLocalPoi("Bharat Petroleum", "Addr 3", 22.9890, 72.5980, 1.4, "fuel", "https://osm/3"),
            OxyAgentTools.ParsedLocalPoi("Jio-bp Station", "Addr 4", 22.9950, 72.6020, 2.2, "fuel", "https://osm/4")
        )
        val ranked = tools.rankAndPadLocalPois(samplePois, brandFilter = "HP", maxItems = 3)
        assertEquals(3, ranked.size)
        assertEquals("HP Auto Care", ranked.first().name)
        assertEquals("IndianOil Pump", ranked[1].name)

        // 5. Claude-style Token Usage Counter (Today / Week / Month / Lifetime aggregation + 35-day pruning)
        val dailyMap = mapOf(
            "2026-12-06" to (400L to 600L),   // Today
            "2026-12-03" to (500L to 700L),   // 3 days ago (in Week + Month)
            "2026-11-20" to (1000L to 2000L), // 16 days ago (in Month only)
            "2026-10-01" to (5000L to 5000L)  // 66 days ago (older than Month & pruned on save)
        )
        val aggregated = com.example.data.OxySettingsRepository.aggregateTokenUsage(
            dailyMap = dailyMap,
            lifetimeInput = 9000L,
            lifetimeOutput = 11000L,
            lifetimeTurns = 24,
            todayDateStr = "2026-12-06"
        )
        assertEquals(1000L, aggregated.todayTotal)
        assertEquals(2200L, aggregated.weekTotal)
        assertEquals(5200L, aggregated.monthTotal)
        assertEquals(20000L, aggregated.lifetimeTotal)
        assertEquals(24L, aggregated.lifetimeTurns)

        val serialized = com.example.data.OxySettingsRepository.serializeDailyUsageMap(dailyMap, "2026-12-06")
        assertFalse("Entries > 35 days old must be pruned", serialized.contains("2026-10-01"))
        val roundTripped = com.example.data.OxySettingsRepository.parseDailyUsageString(serialized)
        assertEquals(3, roundTripped.size)
        assertEquals(400L to 600L, roundTripped["2026-12-06"])
    }

    @Test
    fun qwen3NoThinkGreetingFastStopRefusalFilterAndCleanHtmlAuditWork() {
        // 1. Qwen3 /no_think applied to both system and user prompts when Deep Think is OFF
        assertEquals(
            "hello /no_think",
            OxyOnDeviceRunner.applyModelPromptControls("hello", "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm", deepThinkEnabled = false)
        )
        assertEquals(
            "hello",
            OxyOnDeviceRunner.applyModelPromptControls("hello", "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm", deepThinkEnabled = true)
        )
        assertTrue(
            OxyOnDeviceRunner.applySystemPromptControls("Be concise.", "Qwen3-1.7B.litertlm", deepThinkEnabled = false)
                .endsWith("/no_think")
        )
        assertEquals(
            "Be concise.",
            OxyOnDeviceRunner.applySystemPromptControls("Be concise.", "Gemma3-1B-IT_multi-prefill-seq_q4_ekv2048.task", deepThinkEnabled = false)
        )

        // 2. Empty <think>\n\n</think> does not flicker Reasoning text
        assertEquals("", OxyOnDeviceRunner.formatReasoningModelOutput("<think>\n\n</think>", isStreamingChunk = true))
        assertEquals("Hey there!", OxyOnDeviceRunner.formatReasoningModelOutput("<think>\n\n</think>\nHey there!", isStreamingChunk = true))

        // 3. Short-turn early stop stops greetings cleanly and breaks runaway non-Deep-Think <think> loops
        assertTrue(
            OxyOnDeviceRunner.shouldStopStreamingEarly(
                rawAccumulated = "<think>" + "a".repeat(260),
                cleanText = "",
                isShortTurn = true,
                deepThinkEnabled = false,
                decodeElapsedMs = 3000L
            )
        )
        assertTrue(
            OxyOnDeviceRunner.shouldStopStreamingEarly(
                rawAccumulated = "I'm doing great, thanks for asking! How can I help you today with coding, writing, or anything else?",
                cleanText = "I'm doing great, thanks for asking! How can I help you today with coding, writing, or anything else?",
                isShortTurn = true,
                deepThinkEnabled = false,
                decodeElapsedMs = 1800L
            )
        )
        assertFalse(
            OxyOnDeviceRunner.shouldStopStreamingEarly(
                rawAccumulated = "Hi!",
                cleanText = "Hi!",
                isShortTurn = true,
                deepThinkEnabled = false,
                decodeElapsedMs = 500L
            )
        )

        // 4. Casual small-talk recognized as greeting and never triggers date/time hint or poisoned history loop
        assertTrue(OxyDiffPatchEngine.isSimpleGreetingOrAck("anyways how's going"))
        assertTrue(OxyDiffPatchEngine.isSimpleGreetingOrAck("how are you"))
        assertEquals(null, com.example.agent.OxyPromptUnderstanding.buildCurrentDateTimeHintIfRelevant("anyways how's going"))

        val poisonedHistory = listOf(
            ChatMessage(id = "u1", role = "user", content = "which model is this"),
            ChatMessage(
                id = "a1",
                role = "assistant",
                content = "The context provided does not include information about the device model or its current version."
            )
        )
        val filtered = OxyAiEngine.selectRelevantHistory(
            userPrompt = "Tell me a fun fact about space",
            isGreeting = false,
            usePatchMode = false,
            hasFreshToolContext = false,
            recentHistory = poisonedHistory,
            discipline = OxyAiEngine.PromptDiscipline.GENERAL
        )
        assertFalse(filtered.any { it.role == "assistant" && it.content.contains("context provided does not include") })

        // 5. General HTML website blueprint never leaks "Obsidian Glass" and static HTML passes audit without demanding JS
        val blueprint = com.example.agent.OxyWebDevKnowledgeBase.buildCompactWebDevBlueprint(
            userPrompt = "can u make html WEBSITE",
            themeId = "obsidian_glass"
        )
        assertFalse("Blueprint must not leak theme name into page title", blueprint.contains("Obsidian Glass", ignoreCase = true))

        val cleanStaticSite = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
            <meta charset="UTF-8">
            <meta name="viewport" content="width=device-width, initial-scale=1.0">
            <title>Studio Landing</title>
            <style>body{margin:0;background:#0f172a;color:#f8fafc;font-family:sans-serif;}</style>
            </head>
            <body>
            <header><h1>Welcome</h1></header>
            <main><p>A clean responsive landing page built for modern devices and fast loading.</p><a href="#work">Explore</a></main>
            </body>
            </html>
        """.trimIndent()
        val staticAudit = com.example.agent.OxyCodeStudioEngine.auditHtmlApp(cleanStaticSite, "can u make html WEBSITE")
        assertTrue("Static HTML website should pass audit without requiring JS; defects=${staticAudit.defects}", staticAudit.isValid)
    }

    @Test
    fun oxyApiServerSecurityAndSyncBundleValidation() {
        val key1 = com.example.core.OxyApiServerRuntime.generateSecureApiKey()
        val key2 = com.example.core.OxyApiServerRuntime.generateSecureApiKey()
        assertTrue("API key should start with oxy_", key1.startsWith("oxy_"))
        assertTrue("API key should have strong length", key1.length >= 44)
        assertFalse("Successive generated keys must be unique", key1 == key2)

        // Constant-time Bearer token check
        assertTrue(com.example.core.OxyApiServerRuntime.verifyBearerToken("Bearer $key1", key1))
        assertTrue(com.example.core.OxyApiServerRuntime.verifyBearerToken("bearer $key1", key1))
        assertFalse(com.example.core.OxyApiServerRuntime.verifyBearerToken("Bearer $key2", key1))
        assertFalse(com.example.core.OxyApiServerRuntime.verifyBearerToken(key1, key1))
        assertFalse(com.example.core.OxyApiServerRuntime.verifyBearerToken(null, key1))
        assertFalse(com.example.core.OxyApiServerRuntime.verifyBearerToken("Bearer $key1", ""))

        // Sync Code encode & parse round-trip
        val syncCode = com.example.core.OxyApiServerRuntime.encodeSyncBundle("http://192.168.1.42:8787/", key1)
        assertTrue(syncCode.startsWith("oxy-sync://http://192.168.1.42:8787|"))
        val parsed = com.example.core.OxyApiServerRuntime.parseSyncBundle(syncCode)
        assertEquals("http://192.168.1.42:8787", parsed?.first)
        assertEquals(key1, parsed?.second)
        assertEquals(null, com.example.core.OxyApiServerRuntime.parseSyncBundle("oxy-sync://file:///etc/passwd|short"))
        assertEquals(null, com.example.core.OxyApiServerRuntime.parseSyncBundle("random text"))

        // Server URL validation rejects dangerous or invalid schemes
        assertTrue(com.example.core.OxyApiServerRuntime.isValidServerUrl("http://192.168.0.15:8787"))
        assertTrue(com.example.core.OxyApiServerRuntime.isValidServerUrl("192.168.0.15:8787"))
        assertFalse(com.example.core.OxyApiServerRuntime.isValidServerUrl("file:///sdcard/model.task"))
        assertFalse(com.example.core.OxyApiServerRuntime.isValidServerUrl("javascript:alert(1)"))
        assertFalse(com.example.core.OxyApiServerRuntime.isValidServerUrl(""))

        // Remote mode display label overrides local model name cleanly
        val remoteCfg = OxySettings(
            remoteApiEnabled = true,
            remoteApiBaseUrl = "http://192.168.1.42:8787",
            remoteApiKey = key1,
            remoteServerName = "Pixel 6",
            remoteModelName = "Qwen2.5 1.5B"
        )
        assertTrue(remoteCfg.isRemoteServerConfigured)
        assertEquals("Remote • Qwen2.5 1.5B", remoteCfg.activeModelDisplayName)
    }

    @Test
    fun structuredMasterPromptParserAndInstructionAdherenceWorkAcrossDomains() {
        // 1. Structured section parsing + E-Commerce domain + hard negative constraints
        val ecommerceSpec = """
            MASTER PROMPT — OXY.FUNI
            Premium Furniture E-Commerce Website | Full-Stack Development

            1. ROLE
            Act as an elite full-stack software engineer and UI/UX designer.

            2. BRAND IDENTITY
            Brand name: OXY.FUNI
            Business type: Furniture Store / E-Commerce
            Visual style: Clean editorial layouts, warm neutral palette #FAF8F5 and #1C1917.
            - NO purple gradients.
            - NEVER use fake placeholder checkout success messages.
            - DO NOT add excessive shadows.

            3. PRODUCT CATALOG
            Categories: Sofas, Beds, Chairs, Tables, Wardrobes.

            4. CHECKOUT & DATABASE
            PostgreSQL tables: users, products, orders, cart_items.
        """.trimIndent()

        val sections = com.example.agent.OxyMasterPromptArchitect.parseStructuredSections(ecommerceSpec)
        assertTrue("Expected >= 4 parsed sections, got ${sections.size}", sections.size >= 4)
        val parsed = com.example.agent.OxyMasterPromptArchitect.distillMasterSpec(ecommerceSpec)
        org.junit.Assert.assertNotNull(parsed)
        assertEquals(com.example.agent.MasterDomainType.ECOMMERCE, parsed!!.domainType)
        assertEquals("OXY.FUNI", parsed.brandOrTitle)
        assertEquals("editorial_light", parsed.preferredThemeIdOverride)
        assertTrue(parsed.hardNegativeConstraints.any { it.contains("NO purple gradients", ignoreCase = true) })
        assertTrue(parsed.hardNegativeConstraints.any { it.contains("NEVER use fake", ignoreCase = true) })
        assertTrue(parsed.colorAndStyleHints.any { it.contains("#FAF8F5", ignoreCase = true) })
        assertTrue(parsed.architectSystemDirective.contains("[HARD_CONSTRAINTS]"))

        // 2. SaaS Dashboard Master Prompt detection & domain adaptation
        val saasSpec = """
            ## ROLE
            Senior SaaS Frontend Architect building PulseMetrics Analytics Dashboard.

            ## METRICS & KPI OVERVIEW
            - Real-time MRR, ARR, churn rate, and active cohort charts.
            - Role-based access control (RBAC) for workspaces and billing.

            ## VISUAL RULES
            - Never use neon glow effects.
            - Palette: #0F172A, #10B981.

            ## BACKEND STACK
            Next.js, TypeScript, Tailwind CSS, Prisma, PostgreSQL.
        """.trimIndent()
        assertTrue(com.example.agent.OxyMasterPromptArchitect.isMasterSpecPrompt(saasSpec))
        val parsedSaas = com.example.agent.OxyMasterPromptArchitect.distillMasterSpec(saasSpec)
        org.junit.Assert.assertNotNull(parsedSaas)
        assertEquals(com.example.agent.MasterDomainType.SAAS_DASHBOARD, parsedSaas!!.domainType)
        assertTrue(parsedSaas.hardNegativeConstraints.any { it.contains("Never use neon glow", ignoreCase = true) })

        // 3. Expanded instruction adherence constraint extractor
        val jsonConstraints = com.example.agent.OxyPromptUnderstanding.extractStyleAndLanguageConstraints(
            "Return valid JSON only with no emojis and under 80 words"
        )
        org.junit.Assert.assertNotNull(jsonConstraints)
        assertTrue(jsonConstraints!!.contains("JSON"))
        assertTrue(jsonConstraints.contains("NEVER use emojis", ignoreCase = true))
        assertTrue(jsonConstraints.contains("80 words"))

        val codeOnlyConstraints = com.example.agent.OxyPromptUnderstanding.extractStyleAndLanguageConstraints(
            "Give me code only, no explanation, formal tone"
        )
        org.junit.Assert.assertNotNull(codeOnlyConstraints)
        assertTrue(codeOnlyConstraints!!.contains("ONLY the code block", ignoreCase = true))
        assertTrue(codeOnlyConstraints.contains("formal", ignoreCase = true))

        // 4. Constraint-preserving system prompt trimming + 15 tok/s target constant
        assertEquals(15f, OxyOnDeviceRunner.DEFAULT_TARGET_TPS)
        val longSys = "[TASK] " + "A".repeat(400) + "\n[CONSTRAINTS] Return valid JSON only; Do not use emojis."
        val trimmed = OxyOnDeviceRunner.preserveConstraintsInSystemTrim(longSys, maxChars = 160)
        assertTrue("Trimmed system prompt must fit maxChars (was ${trimmed.length})", trimmed.length <= 160)
        assertTrue("Trimmed system prompt must keep [CONSTRAINTS]: $trimmed", trimmed.contains("[CONSTRAINTS]"))
        assertTrue("Trimmed system prompt must keep JSON rule: $trimmed", trimmed.contains("JSON"))
    }

    @Test
    fun oxyApiServerRateLimitingAndPairedDevicePersistenceRoundTrip() {
        // 1. Per-IP brute-force auth rate limiter trips at 10 failures within window
        com.example.core.OxyApiServerRuntime.clearRateLimitStateForTests()
        val testIp = "192.168.1.99"
        assertFalse(com.example.core.OxyApiServerRuntime.isIpRateLimited(testIp))
        repeat(9) {
            com.example.core.OxyApiServerRuntime.recordAuthFailure(testIp)
            assertFalse("Should not rate-limit before 10 failures (attempt ${it + 1})", com.example.core.OxyApiServerRuntime.isIpRateLimited(testIp))
        }
        com.example.core.OxyApiServerRuntime.recordAuthFailure(testIp)
        assertTrue("10th auth failure must trigger IP rate limit", com.example.core.OxyApiServerRuntime.isIpRateLimited(testIp))
        assertFalse("Other IPs must not be affected", com.example.core.OxyApiServerRuntime.isIpRateLimited("192.168.1.100"))
        com.example.core.OxyApiServerRuntime.clearRateLimitStateForTests()

        // 2. Paired device JSON serialization & deserialization round-trip
        val devices = listOf(
            com.example.core.OxyPairedDevice(
                deviceId = "dev-alpha-1",
                deviceName = "Pixel 9 Pro",
                ipAddress = "192.168.1.24",
                approvedAtMs = 1_700_000_000_000L,
                lastSeenMs = 1_700_000_050_000L,
                requestCount = 17
            ),
            com.example.core.OxyPairedDevice(
                deviceId = "dev-beta-2",
                deviceName = "MacBook CLI",
                ipAddress = "192.168.1.40",
                approvedAtMs = 1_700_000_100_000L,
                lastSeenMs = 1_700_000_150_000L,
                requestCount = 4
            )
        )
        val json = com.example.core.OxyApiServerRuntime.serializePairedDevices(devices)
        val restored = com.example.core.OxyApiServerRuntime.deserializePairedDevices(json)
        assertEquals(2, restored.size)
        assertEquals("dev-alpha-1", restored[0].deviceId)
        assertEquals("Pixel 9 Pro", restored[0].deviceName)
        assertEquals(17, restored[0].requestCount)
        assertEquals("dev-beta-2", restored[1].deviceId)
        assertEquals(4, restored[1].requestCount)

        // Malformed JSON safely yields empty list
        assertEquals(emptyList<com.example.core.OxyPairedDevice>(), com.example.core.OxyApiServerRuntime.deserializePairedDevices("{not-valid"))
    }
}




