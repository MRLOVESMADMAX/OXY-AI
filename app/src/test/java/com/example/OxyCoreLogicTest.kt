package com.example

import com.example.agent.OxyAgentTools
import com.example.agent.OxyAiEngine
import com.example.agent.OxyOnDeviceRunner
import com.example.data.model.ChatMessage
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
    fun defaultContextIs16KAndModelfileReflectsOwnerAndEditableContext() {
        assertEquals(16384, OxySettings.DEFAULT_CONTEXT_LENGTH)
        assertEquals(4096, OxySettings.DEFAULT_MAX_OUTPUT_TOKENS)
        val modelfile16k = OxyOpenSourceModelSpec.buildModelfile(16384, 0.7f)
        assertTrue(modelfile16k.contains("PARAMETER num_ctx 16384"))
        assertTrue(modelfile16k.contains("MR_GAMING1141"))

        val modelfile8k = OxyOpenSourceModelSpec.buildModelfile(8192, 0.5f)
        assertTrue(modelfile8k.contains("PARAMETER num_ctx 8192"))
        assertTrue(modelfile8k.contains("PARAMETER temperature 0.50"))

        val termuxScript = OxyOpenSourceModelSpec.buildTermuxScript(16384, "/data/user/0/app/files/oxy_models/qwen.gguf")
        assertTrue(termuxScript.contains("--ctx-size 16384"))
        assertTrue(termuxScript.contains("MODEL_PATH=\"/data/user/0/app/files/oxy_models/qwen.gguf\""))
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
            contextLength = 4096,
            outputReserveTokens = 2048
        )
        assertTrue(fittedSmall.toolContext.length < 6000)
        assertTrue(fittedSmall.history.size < hugeHistory.size)
        assertEquals("m20", fittedSmall.history.lastOrNull()?.id)

        val fitted16k = OxyAiEngine.fitPromptAndHistory(
            systemInstruction = "System",
            toolContext = "B".repeat(5000),
            userPrompt = "Explain",
            recentHistory = hugeHistory,
            contextLength = 16384,
            outputReserveTokens = 4096
        )
        assertTrue(fitted16k.history.size > fittedSmall.history.size)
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
    fun onDeviceBudgetingReservesOutputHeadroomAndDetectsUnclosedFences() {
        val longHistory = (1..8).map {
            ChatMessage(id = "h$it", role = if (it % 2 == 1) "user" else "assistant", content = "Z".repeat(800))
        }
        val prompt = OxyOnDeviceRunner.buildBudgetedChatTemplatePrompt(
            systemInstruction = "You are OXY 4.1",
            recentHistory = longHistory,
            userPrompt = "Write Kotlin code",
            totalKvBudgetTokens = 1280
        )
        // With 1280 KV cache and 45% output reserve (~576 tokens), input prompt stays under ~2300 chars
        assertTrue("Expected compact prompt <= 2500 chars, got ${prompt.length}", prompt.length <= 2500)
        assertTrue(OxyOnDeviceRunner.looksTruncatedMidReply("```kotlin\nval x = 1"))
        assertFalse(OxyOnDeviceRunner.looksTruncatedMidReply("```kotlin\nval x = 1\n```\nDone."))
    }

    @Test
    fun normalizeHistoryTurnsEnforcesStrictUserModelAlternation() {
        val raw = listOf(
            ChatMessage(id = "0", role = "assistant", content = "Leading orphan"),
            ChatMessage(id = "1", role = "user", content = "First user"),
            ChatMessage(id = "2", role = "user", content = "Second consecutive user"),
            ChatMessage(id = "3", role = "assistant", content = "Model reply"),
            ChatMessage(id = "4", role = "user", content = "Trailing user without reply")
        )

        val normalized = OxyAiEngine.normalizeHistoryTurns(raw)
        assertEquals(2, normalized.size)
        assertEquals("user", normalized[0].role)
        assertTrue(normalized[0].text.contains("First user"))
        assertTrue(normalized[0].text.contains("Second consecutive user"))
        assertEquals("model", normalized[1].role)
        assertEquals("Model reply", normalized[1].text)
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
            | OXY 4.1 | 16K |
            | Qwen 2.5 | 32K |
            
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

        val fullDoc = "<!DOCTYPE html><html><body><h1>Hi</h1></body></html>"
        assertEquals(fullDoc, buildSafeHtmlPreviewDocument(fullDoc))
    }

    @Test
    fun skillMdAndCuratedOfflineCatalogExposeFlagshipOxySpecs() {
        val flagship = OxyOpenSourceModelSpec.curatedDownloadableModels.first()
        assertEquals("qwen25_1_5b_task", flagship.id)
        assertEquals("OXY 4.1 Local Flagship (1.5B Int8)", flagship.title)

        val skillMd = OxyOpenSourceModelSpec.buildSkillMd(16384)
        assertTrue(skillMd.contains("MR_GAMING1141"))
        assertTrue(skillMd.contains("16384"))
        assertTrue(skillMd.contains("First-Principles"))
    }

    @Test
    fun promptDisciplineAndSystemDirectivesAdaptToTaskType() {
        val engine = OxyAiEngine()
        assertEquals(
            OxyAiEngine.PromptDiscipline.DEBUGGING,
            engine.detectPromptDiscipline("Fix this chromium renderer crash stacktrace", OxyToolMode.AUTO, false)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.CODING,
            engine.detectPromptDiscipline("Build a responsive HTML calculator", OxyToolMode.AUTO, false)
        )
        assertEquals(
            OxyAiEngine.PromptDiscipline.RESEARCH,
            engine.detectPromptDiscipline("Compare Android phones", OxyToolMode.DEEP_RESEARCH, false)
        )

        val persona = com.example.data.model.OxyBuiltInDefaults.builtInPersonas.first()
        val debugDirective = engine.buildSystemInstruction(
            persona = persona,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.DEBUGGING,
            compactForSmallModel = false
        )
        assertTrue(debugDirective.contains("OXY 4.1 SKILL.MD FRONTIER DIRECTIVES"))
        assertTrue(debugDirective.contains("Debugging Mode"))

        val compactDirective = engine.buildSystemInstruction(
            persona = persona,
            activeMemories = emptyList(),
            discipline = OxyAiEngine.PromptDiscipline.CODING,
            compactForSmallModel = true
        )
        assertTrue(compactDirective.contains("RULES:"))
        assertFalse(compactDirective.contains("OXY 4.1 SKILL.MD FRONTIER DIRECTIVES"))
    }
}
