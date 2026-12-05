package com.example.agent

import android.util.Log
import com.example.data.model.AgentPersona
import com.example.data.model.ChatMessage
import com.example.data.model.MemoryFact
import com.example.data.model.OxySettings
import com.example.data.model.OxyToolMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.Locale
import java.util.UUID

private const val TAG = "OxyAiEngine"
private const val MAX_AUTO_CONTINUATIONS = 2
private const val CONTINUATION_PROMPT =
    "Continue immediately from the exact cutoff point below without repeating any lines or adding commentary."

data class GenerationOutcome(
    val fullText: String,
    val engineUsedLabel: String,
    val tokensPerSec: Float = 0f,
    val elapsedMs: Long = 0L,
    val wasTruncated: Boolean = false,
    val turnId: String = "",
    val completedSingleTurn: Boolean = true,
    val targetPatchMessageId: String? = null
)

data class FittedPromptContext(
    val toolContext: String,
    val history: List<ChatMessage>
)

class OxyAiEngine(
    private val onDeviceRunner: OxyOnDeviceRunner? = null
) {
    enum class PromptDiscipline {
        CODING,
        DEBUGGING,
        PATCH_FIX,
        LOCAL_SEARCH,
        MATH_LOGIC,
        TRANSLATION,
        SUMMARIZATION,
        SIMPLE_QA,
        RESEARCH,
        STRATEGY_COMPARISON,
        CREATIVE,
        GENERAL
    }

    fun releaseLoadedModelIfDifferent(newModelPath: String) {
        onDeviceRunner?.releaseForModelSwitch(newModelPath)
    }

    suspend fun generateReplyStream(
        userPrompt: String,
        toolMode: OxyToolMode,
        toolContext: String,
        persona: AgentPersona,
        activeMemories: List<MemoryFact>,
        recentHistory: List<ChatMessage>,
        settings: OxySettings,
        deepThinkEnabled: Boolean = settings.deepThinkEnabled,
        turnId: String = UUID.randomUUID().toString(),
        onEngineNotice: (String) -> Unit = {},
        onStatsUpdate: suspend (tokensPerSec: Float, elapsedMs: Long) -> Unit = { _, _ -> },
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): GenerationOutcome {
        val runner = onDeviceRunner
            ?: throw MissingOfflineModelException("Offline AI engine is not initialized.")
        val modelPath = settings.onDeviceModelPath.trim()
        if (!runner.isModelFileReady(modelPath)) {
            throw MissingOfflineModelException(
                "No downloaded offline model is active. Open Model Picker to download or select one."
            )
        }

        val turnGuard = SingleTurnResponseGuard(turnId)
        val isGreeting = OxyDiffPatchEngine.isSimpleGreetingOrAck(userPrompt)
        val latestArtifact = if (isGreeting) null else OxyDiffPatchEngine.findLatestCodeArtifact(recentHistory)
        val usePatchMode = OxyDiffPatchEngine.shouldUseDiffPatchPrompt(userPrompt, latestArtifact)

        val analysis = OxyPromptUnderstanding.analyzePrompt(
            userPrompt = userPrompt,
            toolMode = toolMode,
            recentHistory = recentHistory,
            usePatchMode = usePatchMode
        )
        val discipline = mapIntentToDiscipline(analysis.intent)

        val systemBlock = buildSystemInstruction(
            persona = persona,
            activeMemories = activeMemories,
            discipline = discipline,
            deepThinkEnabled = deepThinkEnabled && !isGreeting
        )

        val genStartMs = System.currentTimeMillis()
        val modelName = settings.activeModelDisplayName

        suspend fun trackDelta(accumulated: String) {
            if (turnGuard.isCompleted()) return
            val elapsed = (System.currentTimeMillis() - genStartMs).coerceAtLeast(1L)
            val approxTokens = (accumulated.length / 4f).coerceAtLeast(if (accumulated.isNotEmpty()) 1f else 0f)
            val tps = (approxTokens / (elapsed / 1000f)).coerceIn(0f, 999f)
            onStatsUpdate(tps, elapsed)
            onTokenDelta(accumulated)
        }

        val dateTimeHint = OxyPromptUnderstanding.buildCurrentDateTimeHintIfRelevant(userPrompt)
        val combinedToolContext = buildString {
            if (dateTimeHint != null) {
                append(dateTimeHint)
            }
            if (analysis.verifiedCalculationNote != null) {
                if (isNotEmpty()) append("\n")
                append(analysis.verifiedCalculationNote)
            }
            if (analysis.followUpContextHint != null) {
                if (isNotEmpty()) append("\n")
                append(analysis.followUpContextHint)
            }
            if (toolContext.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(toolContext.trim())
            }
            if (usePatchMode && latestArtifact != null) {
                if (isNotEmpty()) append("\n\n")
                append(OxyDiffPatchEngine.buildPatchPromptContext(latestArtifact))
            }
        }

        if (usePatchMode && latestArtifact != null) {
            onEngineNotice("Diff-Patch mode • targeting ${latestArtifact.language} snippet")
        } else if (analysis.verifiedCalculationNote != null) {
            onEngineNotice("Exact math pre-check • verified locally")
        }

        val effectivePromptText = analysis.normalizedPrompt
        val fittedInitial = fitPromptAndHistory(
            systemInstruction = systemBlock,
            toolContext = combinedToolContext,
            userPrompt = effectivePromptText,
            recentHistory = recentHistory,
            contextLength = settings.contextLength,
            outputReserveTokens = minOf(settings.maxTokens, (settings.contextLength * 0.72f).toInt().coerceAtLeast(512))
        )
        val initialPayload = if (fittedInitial.toolContext.isNotBlank()) {
            "[VERIFIED FACTS]\n${fittedInitial.toolContext}\n[END VERIFIED FACTS]\n\n" +
                "Answer the user accurately using the verified facts above (do not contradict or invent facts).\n" +
                "User request: $effectivePromptText"
        } else {
            effectivePromptText
        }

        val adaptiveTemp = minOf(
            settings.temperature,
            if (deepThinkEnabled) minOf(analysis.recommendedMaxTemperature, 0.50f) else analysis.recommendedMaxTemperature
        ).coerceAtLeast(0.35f)

        val firstPass = runner.generateReplyStream(
            modelPath = modelPath,
            systemInstruction = systemBlock,
            recentHistory = fittedInitial.history,
            userPrompt = initialPayload,
            contextLength = settings.contextLength,
            temperature = adaptiveTemp,
            turnId = turnId,
            onWarmupStatus = { status -> onEngineNotice(status) },
            onTokenDelta = { delta -> trackDelta(delta) }
        )

        var fullText = firstPass.text
        var truncated = firstPass.truncatedLikely
        var hitLoop = firstPass.hitRepetitionLoop

        // If the small model fell into a repetition loop (e.g. Gemma 3 1B "console;" spam),
        // retry ONCE cleanly with fresh history and slightly higher sampling diversity.
        if (hitLoop && !isGreeting) {
            currentCoroutineContext().ensureActive()
            onEngineNotice("Detected repetition loop — retrying cleanly…")
            val retryTemp = (adaptiveTemp + 0.22f).coerceIn(0.55f, 0.85f)
            val retrySystem = if (systemBlock.isBlank()) {
                "Give a concise, complete, bug-free answer. Never repeat lines or emit empty code fences."
            } else {
                "$systemBlock Keep the response concise and complete; never repeat lines or emit empty code fences."
            }
            val retryPass = runCatching {
                runner.generateReplyStream(
                    modelPath = modelPath,
                    systemInstruction = retrySystem,
                    recentHistory = emptyList(),
                    userPrompt = initialPayload,
                    contextLength = settings.contextLength,
                    temperature = retryTemp,
                    turnId = "${turnId}_clean_retry",
                    onTokenDelta = { delta -> trackDelta(delta) }
                )
            }.getOrNull()

            if (retryPass != null && retryPass.text.isNotBlank()) {
                val retryBetter = !retryPass.hitRepetitionLoop || retryPass.text.length >= fullText.length
                if (retryBetter) {
                    fullText = retryPass.text
                    truncated = retryPass.truncatedLikely && !retryPass.hitRepetitionLoop
                    hitLoop = retryPass.hitRepetitionLoop
                }
            }
        }

        var continuationsDone = 0

        // Single-turn guard: never auto-continue simple greetings or looped responses; gently resume genuine long outputs.
        while (!isGreeting && !hitLoop && truncated && fullText.isNotBlank() && continuationsDone < MAX_AUTO_CONTINUATIONS) {
            currentCoroutineContext().ensureActive()
            continuationsDone++

            val tailWindow = fullText.takeLast(900)
            val anchorHistory = recentHistory + listOf(
                ChatMessage(role = "user", content = effectivePromptText),
                ChatMessage(role = "assistant", content = fullText.takeLast(1600))
            )

            val nextPass = runCatching {
                runner.generateReplyStream(
                    modelPath = modelPath,
                    systemInstruction = systemBlock,
                    recentHistory = anchorHistory,
                    userPrompt = "$CONTINUATION_PROMPT\n\nCUTOFF TAIL:\n$tailWindow",
                    contextLength = settings.contextLength,
                    temperature = adaptiveTemp,
                    turnId = "${turnId}_cont_$continuationsDone",
                    onTokenDelta = { passDelta ->
                        trackDelta(mergeContinuationOverlap(fullText, passDelta))
                    }
                )
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                Log.w(TAG, "Auto-continuation stopped cleanly: ${err.message}")
                break
            }

            if (nextPass.hitRepetitionLoop || nextPass.text.isBlank()) {
                truncated = false
                break
            }
            val merged = mergeContinuationOverlap(fullText, nextPass.text)
            val (checkedMerged, mergedLooped) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(merged)
            if (mergedLooped || checkedMerged.length <= fullText.length + 4) {
                fullText = checkedMerged
                truncated = false
                break
            }
            fullText = checkedMerged
            trackDelta(fullText)
            truncated = nextPass.truncatedLikely
        }

        // Clean up any dangling empty code fences and ensure an unclosed fence after a loop break is closed cleanly
        fullText = sanitizeFinalGeneratedOutput(fullText, closedAfterLoop = hitLoop)
        if (hitLoop) {
            truncated = false
            trackDelta(fullText)
        }

        turnGuard.tryMarkCompleted()
        val elapsed = (System.currentTimeMillis() - genStartMs).coerceAtLeast(1L)
        val approxTokens = (fullText.length / 4f).coerceAtLeast(if (fullText.isNotEmpty()) 1f else 0f)
        val tps = (approxTokens / (elapsed / 1000f)).coerceIn(0f, 999f)
        val secStr = String.format(Locale.US, "%.1fs", elapsed / 1000f)

        return GenerationOutcome(
            fullText = fullText,
            engineUsedLabel = "$modelName • ${tps.toInt().coerceAtLeast(1)} tok/s • $secStr",
            tokensPerSec = tps,
            elapsedMs = elapsed,
            wasTruncated = truncated,
            turnId = turnId,
            completedSingleTurn = turnGuard.isCompleted(),
            targetPatchMessageId = if (usePatchMode) latestArtifact?.messageId else null
        )
    }

    internal fun mapIntentToDiscipline(intent: OxyTaskIntent): PromptDiscipline {
        return when (intent) {
            OxyTaskIntent.LOCAL_SEARCH -> PromptDiscipline.LOCAL_SEARCH
            OxyTaskIntent.PATCH_FIX -> PromptDiscipline.PATCH_FIX
            OxyTaskIntent.DEBUGGING -> PromptDiscipline.DEBUGGING
            OxyTaskIntent.CODING -> PromptDiscipline.CODING
            OxyTaskIntent.MATH_LOGIC -> PromptDiscipline.MATH_LOGIC
            OxyTaskIntent.TRANSLATION -> PromptDiscipline.TRANSLATION
            OxyTaskIntent.SUMMARIZATION -> PromptDiscipline.SUMMARIZATION
            OxyTaskIntent.WRITING_EDITING -> PromptDiscipline.CREATIVE
            OxyTaskIntent.RESEARCH -> PromptDiscipline.RESEARCH
            OxyTaskIntent.STRATEGY_COMPARISON -> PromptDiscipline.STRATEGY_COMPARISON
            OxyTaskIntent.SIMPLE_QA -> PromptDiscipline.SIMPLE_QA
            OxyTaskIntent.GREETING_OR_ACK,
            OxyTaskIntent.GENERAL -> PromptDiscipline.GENERAL
        }
    }

    internal fun detectPromptDiscipline(
        prompt: String,
        toolMode: OxyToolMode,
        recentHistory: List<ChatMessage> = emptyList()
    ): PromptDiscipline {
        val analysis = OxyPromptUnderstanding.analyzePrompt(
            userPrompt = prompt,
            toolMode = toolMode,
            recentHistory = recentHistory
        )
        return mapIntentToDiscipline(analysis.intent)
    }

    internal fun buildSystemInstruction(
        persona: AgentPersona,
        activeMemories: List<MemoryFact>,
        discipline: PromptDiscipline = PromptDiscipline.GENERAL,
        deepThinkEnabled: Boolean = false
    ): String {
        val isDefaultCore = persona.id == "builtin_oxy_core"
        val isCodingPersona = persona.id == "builtin_code_architect" ||
            persona.name.contains("Code", ignoreCase = true)
        val nonCodingTask = discipline in setOf(
            PromptDiscipline.LOCAL_SEARCH,
            PromptDiscipline.MATH_LOGIC,
            PromptDiscipline.TRANSLATION,
            PromptDiscipline.SUMMARIZATION,
            PromptDiscipline.SIMPLE_QA,
            PromptDiscipline.CREATIVE
        )

        return buildString {
            when (discipline) {
                PromptDiscipline.LOCAL_SEARCH -> {
                    append("You are OXY 4.1 in Local Navigator mode. List real places with bold distances in km (e.g. **~0.8 km away**), addresses, and key details strictly from [VERIFIED FACTS]. Never guess distances or output code blocks.")
                }
                PromptDiscipline.MATH_LOGIC -> {
                    append("You are OXY 4.1, a sharp analytical assistant. State the exact answer first. If [VERIFIED FACTS] includes a verified calculation or conversion, use that exact number as the final answer. Show brief, clear steps in plain text without code blocks.")
                }
                PromptDiscipline.TRANSLATION -> {
                    append("You are OXY 4.1. Provide the natural, accurate translation immediately first without filler or code blocks.")
                }
                PromptDiscipline.SUMMARIZATION -> {
                    append("You are OXY 4.1. Distill only the key facts into crisp, scannable bullet points matching the requested length. Do not invent facts or output code.")
                }
                PromptDiscipline.SIMPLE_QA -> {
                    append("You are OXY 4.1, an intelligent, concise assistant. Give the direct, accurate answer in the very first sentence, followed by 2-4 high-value bullet points if helpful. Rely strictly on [VERIFIED FACTS] when present, match the user's English or Hinglish tone, and never output code unless asked.")
                }
                else -> {
                    if (!isDefaultCore && !(isCodingPersona && nonCodingTask)) {
                        append(persona.systemPrompt.trim())
                    } else {
                        append("You are OXY 4.1, a sharp, accurate AI assistant. Lead with the direct answer, use clean formatting (bold key terms, short bullets, or tables when comparing), match the user's English or Hinglish tone, rely on [VERIFIED FACTS] when provided, never invent facts/URLs, and never repeat lines.")
                    }
                    when (discipline) {
                        PromptDiscipline.CODING ->
                            append(" Emit complete, concise, bug-free runnable code inside ONE ```language fenced block with real line breaks. For web apps/tools (calculators, games, dashboards), output ONE self-contained ```html file with clean modern <style> and <script> using real DOM buttons/inputs (never prompt() or console loops).")
                        PromptDiscipline.PATCH_FIX ->
                            append(" Surgical Diff-Patch mode: explain the bug root cause briefly, then emit ONLY targeted ```oxy-patch SEARCH/REPLACE blocks for the broken lines using real newlines. Do NOT rewrite untouched code.")
                        PromptDiscipline.DEBUGGING ->
                            append(" State the exact root cause in sentence 1, explain why it fails, and provide the minimal verified fix.")
                        PromptDiscipline.RESEARCH ->
                            append(" Synthesize strictly from [VERIFIED FACTS], lead with key takeaways, use clean Markdown tables for comparisons, and note any uncertainty clearly.")
                        PromptDiscipline.STRATEGY_COMPARISON ->
                            append(" Compare options clearly in a compact Markdown table or bullets with real trade-offs, and finish with one decisive recommendation.")
                        PromptDiscipline.CREATIVE ->
                            append(" Fulfill the exact writing, rewriting, or grammar-correction request cleanly in the user's English or Hinglish style with zero meta-fluff or code blocks.")
                        else -> Unit
                    }
                }
            }
            if (deepThinkEnabled) {
                append(" Deep Think mode: check logic, assumptions, and edge cases carefully, then present a clear, structured, decisive answer.")
            }
            if (activeMemories.isNotEmpty()) {
                append(" User preferences: ")
                append(activeMemories.take(4).joinToString("; ") { it.fact.trim() })
                append(".")
            }
        }.trim()
    }

    companion object {
        fun fitPromptAndHistory(
            systemInstruction: String,
            toolContext: String,
            userPrompt: String,
            recentHistory: List<ChatMessage>,
            contextLength: Int,
            outputReserveTokens: Int
        ): FittedPromptContext {
            val safeReserve = outputReserveTokens.coerceIn(256, (contextLength * 0.75f).toInt().coerceAtLeast(256))
            val inputTokensBudget = (contextLength - safeReserve).coerceAtLeast(384)
            val totalInputCharsBudget = (inputTokensBudget * 3.1f).toInt()
            val fixedCost = systemInstruction.length + userPrompt.length + 180
            val availableChars = (totalInputCharsBudget - fixedCost).coerceAtLeast(450)

            val maxToolChars = (availableChars * 0.55f).toInt().coerceAtLeast(320)
            val fittedToolContext = if (toolContext.length > maxToolChars) {
                toolContext.take(maxToolChars) + "\n…[context trimmed to fit ${contextLength / 1024}K offline window]"
            } else {
                toolContext
            }

            val historyCharBudget = (availableChars - fittedToolContext.length).coerceAtLeast(0)
            val perTurnCap = (historyCharBudget / 2).coerceIn(250, 2000)
            val packed = mutableListOf<ChatMessage>()
            var usedChars = 0

            for (msg in recentHistory.asReversed()) {
                val activeText = msg.activeBranch()?.content ?: msg.content
                if (activeText.isBlank()) continue
                val clipped = activeText.trim().take(perTurnCap)
                val cost = clipped.length + 28
                if (usedChars + cost > historyCharBudget) break
                packed.add(msg.copy(content = clipped))
                usedChars += cost
            }
            packed.reverse()

            return FittedPromptContext(
                toolContext = fittedToolContext,
                history = packed
            )
        }

        fun mergeContinuationOverlap(existing: String, continuation: String): String {
            val base = existing.trimEnd()
            val next = continuation.trimStart()
            if (base.isEmpty()) return next
            if (next.isEmpty()) return base

            val maxProbe = minOf(120, base.length, next.length)
            for (len in maxProbe downTo 12) {
                if (base.endsWith(next.substring(0, len))) {
                    return base + next.substring(len)
                }
            }
            val needsSpace = base.last().isLetterOrDigit() && next.first().isLetterOrDigit()
            return if (needsSpace) "$base $next" else base + next
        }

        internal fun sanitizeFinalGeneratedOutput(raw: String, closedAfterLoop: Boolean = false): String {
            // Strip empty triple-backtick blocks that produce blank code cards in Markdown
            var cleaned = raw.replace(Regex("""```[A-Za-z0-9_+-]*\s*```"""), "").trim()
            if (closedAfterLoop) {
                val fenceCount = Regex("```").findAll(cleaned).count()
                if (fenceCount % 2 == 1) {
                    cleaned = "$cleaned\n```"
                }
            }
            return cleaned
        }
    }
}
