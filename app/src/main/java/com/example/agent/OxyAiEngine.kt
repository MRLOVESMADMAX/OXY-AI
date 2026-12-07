package com.example.agent

import android.util.Log
import com.example.core.OxyApiServerRuntime
import com.example.core.OxyRemoteApiClient
import com.example.core.UserLocationFix
import com.example.data.model.AgentPersona
import com.example.data.model.ChatMessage
import com.example.data.model.MemoryFact
import com.example.data.model.OxyResponseStyle
import com.example.data.model.OxySettings
import com.example.data.model.OxyToolMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.Locale
import java.util.UUID

private const val TAG = "OxyAiEngine"
private const val MAX_AUTO_CONTINUATIONS = 3

data class GenerationOutcome(
    val fullText: String,
    val engineUsedLabel: String,
    val tokensPerSec: Float = 0f,
    val elapsedMs: Long = 0L,
    val wasTruncated: Boolean = false,
    val turnId: String = "",
    val completedSingleTurn: Boolean = true,
    val targetPatchMessageId: String? = null,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val reasoningTrace: String = "",
    val thinkingElapsedMs: Long = 0L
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

    suspend fun warmUpModel(
        modelPath: String,
        contextLength: Int,
        turboSpeedMode: Boolean
    ): Result<String> {
        val runner = onDeviceRunner
            ?: return Result.failure(IllegalStateException("Offline runner unavailable"))
        return runner.warmUpModel(modelPath, contextLength, turboSpeedMode)
    }

    fun shutdown() {
        onDeviceRunner?.shutdown()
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
        activeProjectContext: String? = null,
        userLocation: UserLocationFix? = null,
        onEngineNotice: (String) -> Unit = {},
        onStatsUpdate: suspend (tokensPerSec: Float, elapsedMs: Long) -> Unit = { _, _ -> },
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): GenerationOutcome {
        val pendingCodeOffer = OxyGeminiSideBrain.hasPendingCodeOfferInHistory(recentHistory)
        val isBuildAuth = OxyGeminiSideBrain.isBuildAuthorizationReply(userPrompt)
        val isGreeting = OxyDiffPatchEngine.isSimpleGreetingOrAck(userPrompt) && !pendingCodeOffer && !isBuildAuth
        val latestArtifact = if (isGreeting) null else OxyDiffPatchEngine.findLatestCodeArtifact(recentHistory)
        val usePatchMode = OxyDiffPatchEngine.shouldUseDiffPatchPrompt(userPrompt, latestArtifact)

        val analysis = OxyPromptUnderstanding.analyzePrompt(
            userPrompt = userPrompt,
            toolMode = toolMode,
            recentHistory = recentHistory,
            usePatchMode = usePatchMode
        )
        val discipline = mapIntentToDiscipline(analysis.intent)
        val hasActiveProject = !activeProjectContext.isNullOrBlank()
        val masterSpec = if (!isGreeting) OxyMasterPromptArchitect.distillMasterSpec(userPrompt) else null
        val isCodeTask = masterSpec != null || hasActiveProject || discipline in setOf(
            PromptDiscipline.CODING,
            PromptDiscipline.DEBUGGING,
            PromptDiscipline.PATCH_FIX
        )

        val locationHint = if (shouldIncludeLocationContext(userPrompt, discipline, toolMode, recentHistory)) {
            OxyPromptUnderstanding.buildCurrentLocationHint(userLocation)
        } else {
            null
        }

        if (settings.isRemoteServerConfigured) {
            val hostLabel = settings.remoteServerName.ifBlank { "OXY Server" }
            onEngineNotice("Streaming from $hostLabel over OXY API…")
            val remoteToolContext = buildString {
                if (!locationHint.isNullOrBlank()) {
                    append(locationHint)
                }
                if (toolContext.isNotBlank()) {
                    if (isNotEmpty()) append("\n\n")
                    append(toolContext.trim())
                }
            }
            return OxyRemoteApiClient.streamRemoteChat(
                baseUrl = settings.remoteApiBaseUrl,
                apiKey = settings.remoteApiKey,
                localDeviceId = settings.localDeviceId.ifBlank { "oxy_client" },
                localDeviceName = OxyApiServerRuntime.currentDeviceDisplayName(),
                userPrompt = userPrompt,
                recentHistory = recentHistory,
                toolMode = toolMode,
                toolContext = remoteToolContext,
                deepThinkEnabled = deepThinkEnabled,
                activeProjectContext = activeProjectContext,
                turnId = turnId,
                onStatsUpdate = onStatsUpdate,
                onTokenDelta = onTokenDelta
            )
        }

        val runner = onDeviceRunner
            ?: throw MissingOfflineModelException("Offline AI engine is not initialized.")
        val modelPath = settings.onDeviceModelPath.trim()
        if (!runner.isModelFileReady(modelPath)) {
            throw MissingOfflineModelException(
                "No downloaded offline model is active. Open Model Picker to download or select one."
            )
        }

        val turnGuard = SingleTurnResponseGuard(turnId)
        val effectiveUiThemeId = masterSpec?.preferredThemeIdOverride ?: settings.preferredWebUiThemeId

        val systemBlock = when {
            isGreeting -> "Reply naturally and briefly in 1-2 short conversational sentences matching the user's language. NEVER emit code blocks, HTML, files, or claim anything was repaired. Do NOT state your name or creator unless asked."
            OxyGeminiSideBrain.isIdentityQuestion(userPrompt) -> "If asked who you are or who made you, reply concisely in 1-2 sentences that you are OXY 4.1, created by MR_GAMING1141, with no code blocks."
            masterSpec != null -> masterSpec.architectSystemDirective
            else -> buildSystemInstruction(
                persona = persona,
                activeMemories = activeMemories,
                discipline = discipline,
                deepThinkEnabled = deepThinkEnabled,
                styleAndLanguageDirective = analysis.styleAndLanguageDirective,
                userPrompt = userPrompt,
                hasActiveProject = hasActiveProject,
                uiThemeId = effectiveUiThemeId,
                responseStyle = settings.responseStyle
            )
        }

        val genStartMs = System.currentTimeMillis()
        var firstTokenMs = 0L
        var lastUiTrackMs = 0L
        val modelName = settings.activeModelDisplayName

        suspend fun trackDelta(accumulated: String, forceEmit: Boolean = false) {
            if (turnGuard.isCompleted()) return
            val now = System.currentTimeMillis()
            val isFirstDelta = firstTokenMs == 0L && accumulated.isNotEmpty()
            if (isFirstDelta) {
                firstTokenMs = now
            }
            if (!forceEmit && !isFirstDelta && now - lastUiTrackMs < 55L) {
                return
            }
            lastUiTrackMs = now
            val totalElapsed = (now - genStartMs).coerceAtLeast(1L)
            val decodeElapsed = if (firstTokenMs > 0L) (now - firstTokenMs).coerceAtLeast(250L) else totalElapsed
            val approxTokens = (accumulated.length / 3.2f).coerceAtLeast(if (accumulated.isNotEmpty()) 1f else 0f)
            val tps = (approxTokens / (decodeElapsed / 1000f)).coerceIn(0f, 320f)
            onStatsUpdate(tps, totalElapsed)
            onTokenDelta(accumulated)
        }

        val dateTimeHint = if (!isCodeTask &&
            discipline != PromptDiscipline.MATH_LOGIC &&
            discipline != PromptDiscipline.TRANSLATION
        ) {
            OxyPromptUnderstanding.buildCurrentDateTimeHintIfRelevant(userPrompt)
        } else {
            null
        }
        val combinedToolContext = buildString {
            if (!activeProjectContext.isNullOrBlank()) {
                append(activeProjectContext.trim())
            }
            if (locationHint != null) {
                if (isNotEmpty()) append("\n\n")
                append(locationHint)
            }
            if (dateTimeHint != null) {
                if (isNotEmpty()) append("\n\n")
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
            if (!hasActiveProject && masterSpec == null && usePatchMode && latestArtifact != null) {
                if (isNotEmpty()) append("\n\n")
                append(OxyDiffPatchEngine.buildPatchPromptContext(latestArtifact))
            }
        }

        if (masterSpec != null) {
            onEngineNotice("Master Spec Architect • ${masterSpec.brandOrTitle} (${masterSpec.modules.size} modules)")
        } else if (hasActiveProject) {
            onEngineNotice("Project Workspace • reading saved folder files")
        } else if (usePatchMode && latestArtifact != null) {
            onEngineNotice("Diff-Patch mode • targeting ${latestArtifact.language} snippet")
        } else if (analysis.verifiedCalculationNote != null) {
            onEngineNotice("Exact math pre-check • verified locally")
        }

        val isBrowserDelegation = OxyPromptUnderstanding.isBrowserActionPrompt(analysis.normalizedPrompt) &&
            analysis.effectiveSearchQuery.isNotBlank() &&
            !analysis.effectiveSearchQuery.equals(analysis.normalizedPrompt, ignoreCase = true)
        val effectivePromptText = when {
            masterSpec != null -> masterSpec.compactPromptBrief
            isBrowserDelegation -> "Using the live web pages just fetched in the browser, give a clear, complete, factual answer about: ${analysis.effectiveSearchQuery}"
            else -> analysis.normalizedPrompt
        }
        val isCompactGemma = OxyOnDeviceRunner.isCompactFastGemmaModel(modelPath)
        val rawRelevantHistory = if (masterSpec != null) {
            emptyList()
        } else {
            selectRelevantHistory(
                userPrompt = effectivePromptText,
                isGreeting = isGreeting,
                usePatchMode = usePatchMode,
                hasFreshToolContext = combinedToolContext.isNotBlank(),
                recentHistory = recentHistory,
                discipline = discipline,
                hasActiveProject = hasActiveProject
            )
        }
        val relevantHistory = if (isCompactGemma && settings.turboSpeedMode && !usePatchMode) {
            rawRelevantHistory.takeLast(2)
        } else {
            rawRelevantHistory
        }
        val engineEffectiveBudget = minOf(
            settings.contextLength,
            runner.computeRamSafeBudgetCap(settings.contextLength, File(modelPath).name, settings.turboSpeedMode)
        ).coerceAtLeast(1024)
        val outputReserve = minOf(
            settings.maxTokens,
            OxyOnDeviceRunner.computeOutputReserveTokens(engineEffectiveBudget)
        )
        val fittedInitial = fitPromptAndHistory(
            systemInstruction = systemBlock,
            toolContext = combinedToolContext,
            userPrompt = effectivePromptText,
            recentHistory = relevantHistory,
            contextLength = engineEffectiveBudget,
            outputReserveTokens = outputReserve
        )
        val hasGroundedToolContext = toolContext.isNotBlank() ||
            analysis.verifiedCalculationNote != null ||
            usePatchMode
        val initialPayload = if (!isGreeting && fittedInitial.toolContext.isNotBlank()) {
            when {
                hasActiveProject -> "${fittedInitial.toolContext}\n\nUser request on this project:\n$effectivePromptText"
                hasGroundedToolContext -> "Reference info:\n${fittedInitial.toolContext}\n\nUser request:\n$effectivePromptText"
                else -> "${fittedInitial.toolContext}\n\n$effectivePromptText"
            }
        } else {
            effectivePromptText
        }

        val codingSubType = if (isCodeTask) {
            if (masterSpec != null) {
                when (masterSpec.domainType) {
                    MasterDomainType.API_BACKEND,
                    MasterDomainType.MOBILE_APP -> CodingSubType.GENERAL_CODE
                    else -> CodingSubType.WEB_APP_HTML
                }
            } else {
                OxyCodeStudioEngine.detectCodingSubType(
                    prompt = effectivePromptText,
                    isDebugging = discipline == PromptDiscipline.DEBUGGING
                )
            }
        } else {
            null
        }
        val sampling = computeSamplingPreset(
            isCodeTask = isCodeTask,
            modelPath = modelPath,
            settingsTemperature = settings.temperature,
            recommendedMaxTemperature = analysis.recommendedMaxTemperature,
            turboSpeedMode = settings.turboSpeedMode,
            deepThinkEnabled = deepThinkEnabled
        )
        val adaptiveTopK = sampling.topK
        val adaptiveTopP = sampling.topP
        val adaptiveTemp = sampling.temperature
        val adaptiveRepeatPenalty = sampling.repeatPenalty
        val minModelTemp = OxyOnDeviceRunner.minSafeTemperatureForModel(modelPath, isCodingTask = isCodeTask)

        val estimatedInputTokens = ((systemBlock.length + initialPayload.length + fittedInitial.history.sumOf { it.content.length }) / 3.4f)
            .toInt()
            .coerceAtLeast(1)

        val firstPass = runner.generateReplyStream(
            modelPath = modelPath,
            systemInstruction = systemBlock,
            recentHistory = fittedInitial.history,
            userPrompt = initialPayload,
            contextLength = settings.contextLength,
            temperature = adaptiveTemp,
            topK = adaptiveTopK,
            topP = adaptiveTopP,
            repeatPenalty = adaptiveRepeatPenalty,
            isCodingTask = isCodeTask,
            turboSpeedMode = settings.turboSpeedMode,
            deepThinkEnabled = deepThinkEnabled && !isGreeting,
            isShortConversationalTurn = isGreeting,
            turnId = turnId,
            onWarmupStatus = { status -> onEngineNotice(status) },
            onTokenDelta = { delta -> trackDelta(delta) }
        )

        var fullText = firstPass.text
        var truncated = firstPass.truncatedLikely
        var hitLoop = firstPass.hitRepetitionLoop
        var activeBackendLabel = firstPass.backendLabel
        var totalDecodedTokens = firstPass.decodedTokens
        var totalDecodeMs = firstPass.decodeElapsedMs

        // If a greeting was cut off inside an unwanted <think> block leaving blank text, retry ONCE directly.
        if (isGreeting && fullText.isBlank()) {
            currentCoroutineContext().ensureActive()
            val directGreetingRetry = runCatching {
                runner.generateReplyStream(
                    modelPath = modelPath,
                    systemInstruction = "Reply directly in one short, friendly sentence. Never output <think> tags.",
                    recentHistory = emptyList(),
                    userPrompt = effectivePromptText,
                    contextLength = settings.contextLength,
                    temperature = adaptiveTemp,
                    topK = adaptiveTopK,
                    topP = adaptiveTopP,
                    turboSpeedMode = settings.turboSpeedMode,
                    deepThinkEnabled = false,
                    isShortConversationalTurn = true,
                    turnId = "${turnId}_greeting_retry",
                    onTokenDelta = { delta -> trackDelta(delta) }
                )
            }.getOrNull()
            if (directGreetingRetry != null && directGreetingRetry.text.isNotBlank()) {
                totalDecodedTokens += directGreetingRetry.decodedTokens
                totalDecodeMs += directGreetingRetry.decodeElapsedMs
                fullText = directGreetingRetry.text
                activeBackendLabel = directGreetingRetry.backendLabel
                truncated = false
                hitLoop = false
            }
        }

        // If the small model fell into a repetition loop (e.g. Gemma 3 1B "console;" spam):
        // - If substantial code/text (>=160 chars) was already produced, NEVER restart from zero —
        //   preserve the clean prefix and let the continuation loop finish forward cleanly!
        // - Only retry from scratch when it looped immediately at the start (<160 chars), and buffer
        //   the retry silently so the UI never flickers back to 0.
        if (hitLoop && !isGreeting) {
            val substantialValidPrefix = fullText.length >= 160 && (
                fullText.contains("```") ||
                    fullText.contains("<html", ignoreCase = true) ||
                    fullText.lines().count { it.trim().isNotEmpty() } >= 6
                )
            val stillUnfinished = OxyGeminiSideBrain.isLikelyTruncatedResponse(fullText) ||
                OxyOnDeviceRunner.looksTruncatedMidReply(fullText)

            if (substantialValidPrefix) {
                if (stillUnfinished) {
                    onEngineNotice("Loop trimmed cleanly — continuing forward without restarting…")
                    hitLoop = false
                    truncated = true
                }
            } else {
                currentCoroutineContext().ensureActive()
                onEngineNotice("Detected early repetition loop — retrying cleanly…")
                val retryTemp = (adaptiveTemp + 0.22f).coerceIn(0.50f, 0.80f)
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
                        topK = adaptiveTopK,
                        topP = adaptiveTopP,
                        repeatPenalty = adaptiveRepeatPenalty,
                        isCodingTask = isCodeTask,
                        turboSpeedMode = settings.turboSpeedMode,
                        turnId = "${turnId}_clean_retry",
                        onTokenDelta = {}
                    )
                }.getOrNull()

                if (retryPass != null && retryPass.text.isNotBlank()) {
                    totalDecodedTokens += retryPass.decodedTokens
                    totalDecodeMs += retryPass.decodeElapsedMs
                    val retryBetter = !retryPass.hitRepetitionLoop || retryPass.text.length >= fullText.length
                    if (retryBetter) {
                        fullText = retryPass.text
                        truncated = retryPass.truncatedLikely && !retryPass.hitRepetitionLoop
                        hitLoop = retryPass.hitRepetitionLoop
                        activeBackendLabel = retryPass.backendLabel
                        trackDelta(fullText)
                    }
                }
            }
        }

        val firstDecodeSec = firstPass.decodeElapsedMs.coerceAtLeast(300L) / 1000f
        val firstPassTps = if (firstPass.decodedTokens > 0) firstPass.decodedTokens / firstDecodeSec else 18f
        val isSlowCpuDecode = activeBackendLabel.equals("CPU", ignoreCase = true) && firstPassTps < 16f

        var continuationsDone = 0
        val maxContinuationPasses = if (isSlowCpuDecode || isCompactGemma) 1 else MAX_AUTO_CONTINUATIONS
        val maxContinuationWindowMs = when {
            isSlowCpuDecode -> 60_000L
            isCompactGemma -> 75_000L
            isCodeTask -> 115_000L
            else -> 60_000L
        }

        // Single-turn guard: never auto-continue simple greetings or looped responses.
        while (!isGreeting && !hitLoop && truncated && fullText.isNotBlank() &&
            continuationsDone < maxContinuationPasses &&
            (System.currentTimeMillis() - genStartMs) < maxContinuationWindowMs
        ) {
            currentCoroutineContext().ensureActive()
            continuationsDone++
            onEngineNotice("OXY Loop ($continuationsDone/$maxContinuationPasses) • continuing from cutoff…")

            val contSystem = buildContinuationSystemInstruction(fullText)
            val contUserPrompt = buildContinuationUserPrompt(
                originalGoal = effectivePromptText,
                existingText = fullText
            )

            val nextPass = runCatching {
                runner.generateReplyStream(
                    modelPath = modelPath,
                    systemInstruction = contSystem,
                    recentHistory = emptyList(),
                    userPrompt = contUserPrompt,
                    contextLength = settings.contextLength,
                    temperature = adaptiveTemp,
                    topK = adaptiveTopK,
                    topP = adaptiveTopP,
                    repeatPenalty = adaptiveRepeatPenalty,
                    isCodingTask = isCodeTask,
                    turboSpeedMode = settings.turboSpeedMode,
                    turnId = "${turnId}_cont_$continuationsDone",
                    onTokenDelta = { passDelta ->
                        val previewMerge = smartMergeContinuation(fullText, passDelta)
                        if (!previewMerge.restartedFromBeginning && previewMerge.addedNewChars > 0) {
                            trackDelta(previewMerge.mergedText)
                        }
                    }
                )
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                Log.w(TAG, "Auto-continuation stopped cleanly: ${err.message}")
                break
            }

            totalDecodedTokens += nextPass.decodedTokens
            totalDecodeMs += nextPass.decodeElapsedMs
            if (nextPass.hitRepetitionLoop || nextPass.text.isBlank()) {
                truncated = false
                break
            }
            val mergeOutcome = smartMergeContinuation(fullText, nextPass.text)
            if (mergeOutcome.restartedFromBeginning || mergeOutcome.addedNewChars <= 4) {
                Log.i(TAG, "Auto-continuation halted: model attempted restart or added no new suffix")
                truncated = false
                break
            }
            val (checkedMerged, mergedLooped) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(mergeOutcome.mergedText)
            if (mergedLooped || checkedMerged.length <= fullText.length + 4) {
                fullText = checkedMerged
                truncated = false
                break
            }
            fullText = checkedMerged
            activeBackendLabel = nextPass.backendLabel
            trackDelta(fullText)
            truncated = nextPass.truncatedLikely
        }

        // Clean up any dangling empty code fences and close unclosed fences when generation is finished
        fullText = sanitizeFinalGeneratedOutput(fullText, ensureClosedFence = hitLoop || !truncated)
        if (hitLoop) {
            truncated = false
        }

        // Project Workspace Guard: if a small model emitted an empty or broken ```oxy-patch stub
        // instead of real code, auto-retry ONCE demanding a complete ```html file="index.html" rewrite.
        val isBrokenProjectPatchStub = hasActiveProject && (
            (fullText.contains("oxy-patch", ignoreCase = true) && !fullText.contains("<<<<<<< SEARCH")) ||
                fullText.trim().length < 80
            )
        if (isBrokenProjectPatchStub && !hitLoop) {
            currentCoroutineContext().ensureActive()
            onEngineNotice("Project Workspace • rewriting full updated project file…")
            val rewriteSystem = OxyCodeStudioEngine.buildCodingSystemPrompt(
                CodingSubType.WEB_APP_HTML,
                effectivePromptText,
                uiThemeId = effectiveUiThemeId
            ) + " Output ONE complete, upgraded ```html file=\"index.html\" code block from <!DOCTYPE html> to </html>. NEVER output oxy-patch or SEARCH/REPLACE."
            val rewritePrompt = buildString {
                if (fittedInitial.toolContext.isNotBlank()) {
                    appendLine(fittedInitial.toolContext.take(2600))
                    appendLine()
                }
                appendLine("Rewrite and significantly upgrade the project file to fulfill: $effectivePromptText")
                appendLine("Output ONLY the complete upgraded ```html file=\"index.html\" code block with premium UI polish and all interactive features working.")
            }
            val rewritePass = runCatching {
                runner.generateReplyStream(
                    modelPath = modelPath,
                    systemInstruction = rewriteSystem,
                    recentHistory = emptyList(),
                    userPrompt = rewritePrompt,
                    contextLength = settings.contextLength,
                    temperature = minOf(adaptiveTemp, 0.25f).coerceAtLeast(minModelTemp),
                    topK = adaptiveTopK,
                    topP = adaptiveTopP,
                    repeatPenalty = adaptiveRepeatPenalty,
                    isCodingTask = true,
                    turboSpeedMode = settings.turboSpeedMode,
                    turnId = "${turnId}_project_rewrite",
                    onTokenDelta = {}
                )
            }.getOrNull()
            if (rewritePass != null && rewritePass.text.length > 100 && !rewritePass.hitRepetitionLoop) {
                totalDecodedTokens += rewritePass.decodedTokens
                totalDecodeMs += rewritePass.decodeElapsedMs
                fullText = sanitizeFinalGeneratedOutput(rewritePass.text, ensureClosedFence = true)
                activeBackendLabel = rewritePass.backendLabel
                truncated = rewritePass.truncatedLikely
                trackDelta(fullText)
            }
        }

        val hasExplicitProjectFiles = hasActiveProject &&
            Regex("""```[A-Za-z0-9_+\-#.]*\s+(?:file|path|filename)\s*=""", RegexOption.IGNORE_CASE)
                .containsMatchIn(fullText)

        // Code Studio post-processing: fuse split HTML+CSS+JS blocks (when NOT intentionally editing separate project files),
        // upgrade barebones Arial/#f0f0f0 layouts with the selected UI theme, and repair syntax/brace/onclick issues.
        if (isCodeTask && fullText.isNotBlank()) {
            if (!hasExplicitProjectFiles) {
                val repairedReply = OxyCodeStudioEngine.postProcessCodingReply(
                    userPrompt = effectivePromptText,
                    rawMarkdown = fullText,
                    uiThemeId = effectiveUiThemeId
                )
                if (repairedReply != fullText) {
                    fullText = repairedReply
                    trackDelta(fullText)
                }
            } else if (fullText.contains("<!DOCTYPE html", ignoreCase = true) || fullText.contains("<html", ignoreCase = true)) {
                // Still repair + apply UI polish inside file="index.html" blocks while preserving file="..." headers
                val fileHtmlRegex = Regex("""(```html[^\n]*\n)([\s\S]*?)(```)""", RegexOption.IGNORE_CASE)
                val updated = fileHtmlRegex.replace(fullText) { m ->
                    val repairedHtml = OxyCodeStudioEngine.repairHtmlDocument(
                        m.groupValues[2],
                        uiThemeId = effectiveUiThemeId,
                        userPrompt = effectivePromptText
                    )
                    "${m.groupValues[1]}$repairedHtml\n${m.groupValues[3]}"
                }
                if (updated != fullText) {
                    fullText = updated
                    trackDelta(fullText)
                }
            }
        }

        // Automated 1-pass HTML App Self-Audit & Repair for single-file interactive web apps
        if (!hasActiveProject && (discipline == PromptDiscipline.CODING || masterSpec != null) &&
            codingSubType == CodingSubType.WEB_APP_HTML && fullText.isNotBlank()
        ) {
            val extractedHtml = OxyCodeStudioEngine.extractFirstHtmlBlock(fullText)
            val audit = OxyCodeStudioEngine.auditHtmlApp(extractedHtml.orEmpty(), effectivePromptText)
            val elapsedBeforeAuditMs = System.currentTimeMillis() - genStartMs
            val repairWindowMs = if (isSlowCpuDecode || isCompactGemma) 40_000L else 100_000L
            val hasFatalBlankOrBrokenDefect = audit.defects.any { d ->
                d.contains("missing", ignoreCase = true) ||
                    d.contains("blank", ignoreCase = true) ||
                    d.contains("unclosed", ignoreCase = true) ||
                    d.contains("digit", ignoreCase = true) ||
                    d.contains("onclick", ignoreCase = true) ||
                    d.contains("brace", ignoreCase = true) ||
                    d.contains("script", ignoreCase = true) ||
                    d.contains("dom id", ignoreCase = true)
            }
            val shouldRunRepairPass = elapsedBeforeAuditMs < repairWindowMs &&
                !audit.isValid && audit.defects.isNotEmpty() && (
                !settings.turboSpeedMode || hasFatalBlankOrBrokenDefect
                )
            if (shouldRunRepairPass) {
                currentCoroutineContext().ensureActive()
                onEngineNotice("Code Studio Audit • auto-fixing ${audit.defects.first()}…")
                val defectList = audit.defects.joinToString("\n") { "- $it" }
                val brokenDraft = (extractedHtml ?: fullText).take(1800)
                val repairSystem = OxyCodeStudioEngine.buildCodingSystemPrompt(
                    CodingSubType.WEB_APP_HTML,
                    effectivePromptText,
                    uiThemeId = effectiveUiThemeId
                )
                val repairPrompt = buildString {
                    appendLine("Fix EVERY issue below and output ONLY ONE complete, working ```html file from <!DOCTYPE html> to </html>:")
                    appendLine("Task: $effectivePromptText")
                    appendLine("Defects detected:")
                    appendLine(defectList)
                    if (brokenDraft.isNotBlank()) {
                        appendLine()
                        appendLine("Broken draft to replace cleanly:")
                        appendLine(brokenDraft)
                    }
                }
                val repairPass = runCatching {
                    runner.generateReplyStream(
                        modelPath = modelPath,
                        systemInstruction = repairSystem,
                        recentHistory = emptyList(),
                        userPrompt = repairPrompt,
                        contextLength = settings.contextLength,
                        temperature = minOf(adaptiveTemp, 0.25f).coerceAtLeast(minModelTemp),
                        topK = adaptiveTopK,
                        topP = adaptiveTopP,
                        repeatPenalty = adaptiveRepeatPenalty,
                        isCodingTask = true,
                        turboSpeedMode = settings.turboSpeedMode,
                        turnId = "${turnId}_code_repair",
                        onTokenDelta = {}
                    )
                }.getOrNull()
                if (repairPass != null && repairPass.text.isNotBlank() && !repairPass.hitRepetitionLoop) {
                    totalDecodedTokens += repairPass.decodedTokens
                    totalDecodeMs += repairPass.decodeElapsedMs
                    val candidate = OxyCodeStudioEngine.postProcessCodingReply(
                        userPrompt = effectivePromptText,
                        rawMarkdown = sanitizeFinalGeneratedOutput(repairPass.text, ensureClosedFence = true),
                        uiThemeId = effectiveUiThemeId
                    )
                    val candHtml = OxyCodeStudioEngine.extractFirstHtmlBlock(candidate)
                    val candAudit = OxyCodeStudioEngine.auditHtmlApp(candHtml.orEmpty(), effectivePromptText)
                    if (candAudit.isValid || candAudit.defects.size < audit.defects.size) {
                        fullText = candidate
                        activeBackendLabel = repairPass.backendLabel
                        truncated = false
                        trackDelta(fullText)
                    }
                }
            }
        } else if (hitLoop) {
            trackDelta(fullText, forceEmit = true)
        } else if (fullText.isNotEmpty()) {
            trackDelta(fullText, forceEmit = true)
        }

        turnGuard.tryMarkCompleted()
        val nowMs = System.currentTimeMillis()
        val elapsed = (nowMs - genStartMs).coerceAtLeast(1L)
        val decodeElapsed = if (totalDecodeMs > 200L) {
            totalDecodeMs
        } else if (firstTokenMs > 0L) {
            (nowMs - firstTokenMs).coerceAtLeast(250L)
        } else {
            elapsed
        }
        val charBasedTokens = (fullText.length / 3.4f).toInt().coerceAtLeast(if (fullText.isNotEmpty()) 1 else 0)
        val finalOutputTokens = maxOf(totalDecodedTokens, charBasedTokens)
        val tps = (finalOutputTokens.toFloat() / (decodeElapsed / 1000f)).coerceIn(0f, 320f)
        val secStr = String.format(Locale.US, "%.1fs", elapsed / 1000f)

        return GenerationOutcome(
            fullText = fullText,
            engineUsedLabel = "$modelName • $activeBackendLabel • ${tps.toInt().coerceAtLeast(1)} tok/s • $secStr",
            tokensPerSec = tps,
            elapsedMs = elapsed,
            wasTruncated = truncated,
            turnId = turnId,
            completedSingleTurn = turnGuard.isCompleted(),
            targetPatchMessageId = if (usePatchMode) latestArtifact?.messageId else null,
            inputTokens = estimatedInputTokens,
            outputTokens = finalOutputTokens,
            reasoningTrace = firstPass.reasoningTrace
        )
    }

    /**
     * Dedicated continuation stream that resumes an unfinished reply strictly from its cutoff tail
     * without re-injecting the full-file system prompt or restarting from line 1.
     */
    suspend fun continueReplyStream(
        originalGoal: String,
        existingText: String,
        settings: OxySettings,
        turnId: String = UUID.randomUUID().toString(),
        onEngineNotice: (String) -> Unit = {},
        onStatsUpdate: suspend (tokensPerSec: Float, elapsedMs: Long) -> Unit = { _, _ -> },
        onMergedDelta: suspend (mergedText: String) -> Unit
    ): GenerationOutcome {
        if (settings.isRemoteServerConfigured) {
            val hostLabel = settings.remoteServerName.ifBlank { "OXY Server" }
            onEngineNotice("Continuing on $hostLabel over OXY API…")
            val base = existingText.trimEnd()
            val contPrompt = buildContinuationUserPrompt(originalGoal = originalGoal, existingText = base)
            val remoteOutcome = OxyRemoteApiClient.streamRemoteChat(
                baseUrl = settings.remoteApiBaseUrl,
                apiKey = settings.remoteApiKey,
                localDeviceId = settings.localDeviceId.ifBlank { "oxy_client" },
                localDeviceName = OxyApiServerRuntime.currentDeviceDisplayName(),
                userPrompt = contPrompt,
                recentHistory = emptyList(),
                toolMode = OxyToolMode.AUTO,
                toolContext = "",
                deepThinkEnabled = false,
                activeProjectContext = null,
                turnId = "${turnId}_remote_cont",
                onStatsUpdate = onStatsUpdate,
                onTokenDelta = { delta ->
                    val merged = smartMergeContinuation(base, delta)
                    if (!merged.restartedFromBeginning && merged.addedNewChars > 0) {
                        onMergedDelta(merged.mergedText)
                    }
                }
            )
            val mergedFinal = smartMergeContinuation(base, remoteOutcome.fullText).mergedText
            val sanitized = sanitizeFinalGeneratedOutput(mergedFinal, ensureClosedFence = !remoteOutcome.wasTruncated)
            onMergedDelta(sanitized)
            return remoteOutcome.copy(fullText = sanitized)
        }

        val runner = onDeviceRunner
            ?: throw MissingOfflineModelException("Offline AI engine is not initialized.")
        val modelPath = settings.onDeviceModelPath.trim()
        if (!runner.isModelFileReady(modelPath)) {
            throw MissingOfflineModelException(
                "No downloaded offline model is active. Open Model Picker to download or select one."
            )
        }

        val genStartMs = System.currentTimeMillis()
        var firstTokenMs = 0L
        val modelName = settings.activeModelDisplayName
        val base = existingText.trimEnd()
        val contIsCode = existingText.contains("```") || existingText.contains("<html", ignoreCase = true)
        val minModelTemp = OxyOnDeviceRunner.minSafeTemperatureForModel(modelPath, isCodingTask = contIsCode)
        val contTemp = minOf(settings.temperature, if (contIsCode) 0.25f else 0.35f).coerceAtLeast(minModelTemp)
        val contRepeatPenalty = if (contIsCode) 1.12f else 1.06f

        suspend fun emitMerged(candidateText: String) {
            val now = System.currentTimeMillis()
            val addedLen = (candidateText.length - base.length).coerceAtLeast(0)
            if (firstTokenMs == 0L && addedLen > 0) {
                firstTokenMs = now
            }
            val totalElapsed = (now - genStartMs).coerceAtLeast(1L)
            val decodeElapsed = if (firstTokenMs > 0L) (now - firstTokenMs).coerceAtLeast(250L) else totalElapsed
            val approxTokens = (addedLen / 4f).coerceAtLeast(1f)
            val tps = (approxTokens / (decodeElapsed / 1000f)).coerceIn(0f, 320f)
            onStatsUpdate(tps, totalElapsed)
            onMergedDelta(candidateText)
        }

        val contSystem = buildContinuationSystemInstruction(base)
        val contPrompt = buildContinuationUserPrompt(originalGoal = originalGoal, existingText = base)
        val contInputTokens = ((contSystem.length + contPrompt.length) / 3.4f).toInt().coerceAtLeast(1)

        val pass1 = runner.generateReplyStream(
            modelPath = modelPath,
            systemInstruction = contSystem,
            recentHistory = emptyList(),
            userPrompt = contPrompt,
            contextLength = settings.contextLength,
            temperature = contTemp,
            topK = 40,
            topP = 0.90f,
            repeatPenalty = contRepeatPenalty,
            isCodingTask = contIsCode,
            turboSpeedMode = settings.turboSpeedMode,
            turnId = "${turnId}_manual_cont_1",
            onWarmupStatus = { status -> onEngineNotice(status) },
            onTokenDelta = { delta ->
                val merged = smartMergeContinuation(base, delta)
                if (!merged.restartedFromBeginning && merged.addedNewChars > 0) {
                    emitMerged(merged.mergedText)
                }
            }
        )

        var mergeOutcome = smartMergeContinuation(base, pass1.text)
        var stillTruncated = pass1.truncatedLikely && !pass1.hitRepetitionLoop
        var activeBackendLabel = pass1.backendLabel
        var totalDecodedTokens = pass1.decodedTokens
        var totalDecodeMs = pass1.decodeElapsedMs

        // If a small model still restarted from the beginning, retry ONCE with a minimal tail-only prompt.
        if (mergeOutcome.restartedFromBeginning || mergeOutcome.addedNewChars <= 4) {
            currentCoroutineContext().ensureActive()
            onEngineNotice("Anchoring strictly to cutoff line…")
            val ultraTail = base.takeLast(240)
            val pass2 = runCatching {
                runner.generateReplyStream(
                    modelPath = modelPath,
                    systemInstruction = "Output ONLY the next characters/lines that directly follow the snippet below. Do NOT repeat any earlier text or restart from the beginning.",
                    recentHistory = emptyList(),
                    userPrompt = "Continue directly after the exact last character:\n$ultraTail",
                    contextLength = settings.contextLength,
                    temperature = (contTemp + 0.15f).coerceIn(minModelTemp, 0.70f),
                    topK = 40,
                    topP = 0.90f,
                    repeatPenalty = contRepeatPenalty,
                    isCodingTask = contIsCode,
                    turboSpeedMode = settings.turboSpeedMode,
                    turnId = "${turnId}_manual_cont_2",
                    onTokenDelta = { delta ->
                        val merged = smartMergeContinuation(base, delta)
                        if (!merged.restartedFromBeginning && merged.addedNewChars > 0) {
                            emitMerged(merged.mergedText)
                        }
                    }
                )
            }.getOrNull()

            if (pass2 != null && pass2.text.isNotBlank()) {
                totalDecodedTokens += pass2.decodedTokens
                totalDecodeMs += pass2.decodeElapsedMs
                val retryMerge = smartMergeContinuation(base, pass2.text)
                if (!retryMerge.restartedFromBeginning && retryMerge.addedNewChars > mergeOutcome.addedNewChars) {
                    mergeOutcome = retryMerge
                    stillTruncated = pass2.truncatedLikely && !pass2.hitRepetitionLoop
                    activeBackendLabel = pass2.backendLabel
                } else {
                    stillTruncated = false
                }
            } else {
                stillTruncated = false
            }
        }

        val (checkedMerged, hitLoop) = OxyOnDeviceRunner.detectAndTrimRepetitionLoop(mergeOutcome.mergedText)
        var finalMerged = sanitizeFinalGeneratedOutput(
            raw = checkedMerged,
            ensureClosedFence = hitLoop || !stillTruncated
        )
        if (finalMerged.contains("```html", ignoreCase = true) || finalMerged.contains("<!doctype html", ignoreCase = true)) {
            finalMerged = OxyCodeStudioEngine.postProcessCodingReply(
                userPrompt = originalGoal,
                rawMarkdown = finalMerged,
                uiThemeId = settings.preferredWebUiThemeId
            )
        }
        emitMerged(finalMerged)

        val nowMs = System.currentTimeMillis()
        val elapsed = (nowMs - genStartMs).coerceAtLeast(1L)
        val decodeElapsed = if (totalDecodeMs > 200L) {
            totalDecodeMs
        } else if (firstTokenMs > 0L) {
            (nowMs - firstTokenMs).coerceAtLeast(250L)
        } else {
            elapsed
        }
        val addedChars = (finalMerged.length - base.length).coerceAtLeast(0)
        val outputTokens = maxOf(totalDecodedTokens, (addedChars / 3.4f).toInt().coerceAtLeast(1))
        val tps = (outputTokens.toFloat() / (decodeElapsed / 1000f)).coerceIn(0f, 320f)
        val secStr = String.format(Locale.US, "%.1fs", elapsed / 1000f)

        return GenerationOutcome(
            fullText = finalMerged,
            engineUsedLabel = "$modelName • $activeBackendLabel • ${tps.toInt().coerceAtLeast(1)} tok/s • $secStr",
            tokensPerSec = tps,
            elapsedMs = elapsed,
            wasTruncated = stillTruncated && !hitLoop && addedChars > 8,
            turnId = turnId,
            completedSingleTurn = true,
            inputTokens = contInputTokens,
            outputTokens = outputTokens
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
        deepThinkEnabled: Boolean = false,
        styleAndLanguageDirective: String? = null,
        userPrompt: String = "",
        hasActiveProject: Boolean = false,
        uiThemeId: String = "obsidian_glass",
        responseStyle: OxyResponseStyle = OxyResponseStyle.NORMAL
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

        val taskDirective = buildString {
            when (discipline) {
                PromptDiscipline.LOCAL_SEARCH -> {
                    append("Local Navigator mode: list 2-3 real nearby places with bold distances in km (e.g. **~0.8 km away**), addresses, and clickable Google Maps direction links using only the provided results. Never guess distances or output code blocks.")
                }
                PromptDiscipline.MATH_LOGIC -> {
                    append("State the exact final answer first, using any provided verified calculation, then show brief clear steps in plain text without code blocks.")
                }
                PromptDiscipline.TRANSLATION -> {
                    append("Provide the natural, accurate translation directly without filler or code blocks.")
                }
                PromptDiscipline.SUMMARIZATION -> {
                    append("Summarize only the key points in crisp bullet points without inventing facts or outputting code.")
                }
                PromptDiscipline.SIMPLE_QA -> {
                    append("Give a direct, accurate answer in 2-5 concise sentences or crisp bullets matching the user's English or Hinglish language. If a fact cannot be verified or key details are missing, say so briefly instead of guessing. Do not output code unless asked.")
                }
                else -> {
                    if (!isDefaultCore && !(isCodingPersona && nonCodingTask) && discipline != PromptDiscipline.CODING) {
                        append(persona.systemPrompt.trim())
                    }
                    when (discipline) {
                        PromptDiscipline.CODING -> {
                            val subType = OxyCodeStudioEngine.detectCodingSubType(userPrompt)
                            append(OxyCodeStudioEngine.buildCodingSystemPrompt(subType, userPrompt, uiThemeId = uiThemeId))
                        }
                        PromptDiscipline.PATCH_FIX -> {
                            if (isNotEmpty()) append(" ")
                            append("Surgical Diff-Patch mode: explain the root cause briefly, then emit ONLY targeted ```oxy-patch SEARCH/REPLACE blocks for the broken lines using real newlines.")
                        }
                        PromptDiscipline.DEBUGGING -> {
                            if (isNotEmpty()) append(" ")
                            append(OxyCodeStudioEngine.buildCodingSystemPrompt(CodingSubType.CODE_DEBUG_FIX, userPrompt, uiThemeId = uiThemeId))
                        }
                        PromptDiscipline.RESEARCH -> {
                            if (isNotEmpty()) append(" ")
                            append("Synthesize accurate key takeaways directly from the provided live web results you just fetched in your built-in browser. Clearly note if sources are incomplete or conflicting, use clear headings or Markdown tables matching the user's language, and NEVER tell the user to open Google or their own web browser.")
                        }
                        PromptDiscipline.STRATEGY_COMPARISON -> {
                            if (isNotEmpty()) append(" ")
                            append("Compare options clearly with real trade-offs in a crisp table or bullets and finish with one concrete recommendation.")
                        }
                        PromptDiscipline.CREATIVE -> {
                            if (isNotEmpty()) append(" ")
                            append("Fulfill the writing, rewriting, or grammar request directly in the user's English or Hinglish style with no filler or code blocks.")
                        }
                        PromptDiscipline.GENERAL -> {
                            if (isEmpty()) {
                                append("Understand the user's exact intent, answer directly without self-intros or unrequested code, and note uncertainty if needed.")
                            }
                        }
                        PromptDiscipline.LOCAL_SEARCH,
                        PromptDiscipline.MATH_LOGIC,
                        PromptDiscipline.TRANSLATION,
                        PromptDiscipline.SUMMARIZATION,
                        PromptDiscipline.SIMPLE_QA -> Unit
                    }
                }
            }
        }.trim()

        return buildString {
            if (taskDirective.isNotEmpty()) {
                append("[TASK] ")
                append(taskDirective)
            }
            if (hasActiveProject) {
                if (isNotEmpty()) append("\n")
                append("[WORKSPACE] Project Workspace active. Use the saved folder files below as ground truth. Output ONLY complete updated/new file(s) using ```lang file=\"filename.ext\" with full runnable code. NEVER emit empty fences or SEARCH/REPLACE stubs.")
            }
            if (responseStyle.promptDirective.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append("[STYLE] ")
                append(responseStyle.promptDirective)
            }
            if (!styleAndLanguageDirective.isNullOrBlank()) {
                if (isNotEmpty()) append("\n")
                append("[CONSTRAINTS] Follow strictly: ")
                append(styleAndLanguageDirective.trim())
            }
            if (deepThinkEnabled) {
                if (isNotEmpty()) append("\n")
                val deepThinkCue = when (discipline) {
                    PromptDiscipline.CODING,
                    PromptDiscipline.DEBUGGING,
                    PromptDiscipline.PATCH_FIX ->
                        "Think carefully through assumptions and edge cases: plan the architecture, double-check variable/function names, and verify syntax balance before outputting clean runnable code."
                    PromptDiscipline.MATH_LOGIC ->
                        "Think carefully through assumptions and edge cases: break the problem into explicit steps and double-check every intermediate number."
                    PromptDiscipline.STRATEGY_COMPARISON,
                    PromptDiscipline.RESEARCH ->
                        "Think carefully through assumptions and edge cases: weigh key trade-offs, verify evidence from sources, and finish with a decisive recommendation."
                    else ->
                        "Think carefully through assumptions and edge cases before giving a decisive, well-structured final answer."
                }
                append("[REASONING] ")
                append(deepThinkCue)
            }
            if (activeMemories.isNotEmpty()) {
                val isCodingTurn = discipline in setOf(
                    PromptDiscipline.CODING,
                    PromptDiscipline.DEBUGGING,
                    PromptDiscipline.PATCH_FIX
                )
                val filteredMemories = if (isCodingTurn) {
                    activeMemories.filterNot { mem ->
                        mem.category.equals("location", ignoreCase = true) ||
                            LOCATION_MEMORY_REGEX.containsMatchIn(mem.fact)
                    }
                } else {
                    activeMemories
                }
                val rankedMemories = OxySmartMemoryEngine.selectRelevantMemories(
                    userPrompt = userPrompt,
                    activeMemories = filteredMemories,
                    maxCount = 5
                )
                if (rankedMemories.isNotEmpty()) {
                    if (isNotEmpty()) append("\n")
                    append("[USER_PREFS] ")
                    append(rankedMemories.joinToString("; ") { it.fact.trim() })
                    append(".")
                }
            }
        }.trim()
    }

    companion object {
        private val LOCATION_MEMORY_REGEX = Regex(
            """\b(live\s+in|lives\s+in|located\s+in|based\s+in|from\s+[A-Z]|city|state|country|address|gps|coordinates)\b""",
            RegexOption.IGNORE_CASE
        )

        internal data class SamplingPreset(
            val temperature: Float,
            val topK: Int,
            val topP: Float,
            val repeatPenalty: Float
        )

        internal fun shouldAttachProjectContext(
            userPrompt: String,
            discipline: PromptDiscipline,
            hasFocusedProjectFile: Boolean = false,
            recentHistory: List<ChatMessage> = emptyList()
        ): Boolean {
            val isPureGreeting = OxyDiffPatchEngine.isSimpleGreetingOrAck(userPrompt) &&
                !OxyGeminiSideBrain.hasPendingCodeOfferInHistory(recentHistory) &&
                !OxyGeminiSideBrain.isBuildAuthorizationReply(userPrompt)
            if (isPureGreeting) return false
            if (OxyGeminiSideBrain.isIdentityQuestion(userPrompt)) return false
            if (discipline in setOf(PromptDiscipline.CODING, PromptDiscipline.DEBUGGING, PromptDiscipline.PATCH_FIX)) {
                return true
            }
            if (discipline in setOf(
                    PromptDiscipline.LOCAL_SEARCH,
                    PromptDiscipline.MATH_LOGIC,
                    PromptDiscipline.TRANSLATION,
                    PromptDiscipline.SUMMARIZATION,
                    PromptDiscipline.SIMPLE_QA
                )
            ) {
                return false
            }
            val lower = userPrompt.lowercase(Locale.ROOT)
            val explicitProjectEditSignal = OxyPromptUnderstanding.containsAnyWordOrPhrase(
                lower,
                listOf(
                    "project", "file", "files", "folder", "workspace", "code", "html", "css",
                    "js", "javascript", "button", "ui", "layout", "theme", "color", "dark mode",
                    "light mode", "edit", "update", "change", "modify", "add", "remove", "fix",
                    "improve", "feature", "refactor", "preview", "index.html", "app.js", "styles.css"
                )
            )
            return hasFocusedProjectFile && explicitProjectEditSignal || explicitProjectEditSignal
        }

        internal fun shouldIncludeLocationContext(
            userPrompt: String,
            discipline: PromptDiscipline,
            toolMode: OxyToolMode,
            recentHistory: List<ChatMessage> = emptyList()
        ): Boolean {
            if (OxyDiffPatchEngine.isSimpleGreetingOrAck(userPrompt)) return false
            if (discipline in setOf(
                    PromptDiscipline.CODING,
                    PromptDiscipline.DEBUGGING,
                    PromptDiscipline.PATCH_FIX,
                    PromptDiscipline.MATH_LOGIC,
                    PromptDiscipline.TRANSLATION,
                    PromptDiscipline.SUMMARIZATION
                )
            ) {
                return false
            }
            if (discipline == PromptDiscipline.LOCAL_SEARCH) return true
            if (OxyPromptUnderstanding.isDirectCurrentLocationQuestion(userPrompt) ||
                OxyPromptUnderstanding.isLocationCorrectionFollowUp(userPrompt)
            ) {
                return true
            }
            if (OxyPromptUnderstanding.isWeatherQuery(userPrompt) &&
                OxyPromptUnderstanding.extractWeatherLocation(userPrompt).isNullOrBlank()
            ) {
                return true
            }
            if (toolMode == OxyToolMode.SEARCH || toolMode == OxyToolMode.DEEP_RESEARCH) {
                val lower = userPrompt.lowercase(Locale.ROOT)
                return Regex(
                    """\b(near|nearest|nearby|closest|local|weather|forecast|temperature|rain|time|news|price|cost|currency|delivery|store|shop|restaurant|hospital|bank|atm|petrol|airport|here|my\s+city|my\s+area|around\s+me)\b"""
                ).containsMatchIn(lower)
            }
            return OxyPromptUnderstanding.isLocationCorrectionFollowUp(
                recentHistory.lastOrNull { it.role == "user" }?.content.orEmpty()
            )
        }

        internal fun computeSamplingPreset(
            isCodeTask: Boolean,
            modelPath: String,
            settingsTemperature: Float,
            recommendedMaxTemperature: Float,
            turboSpeedMode: Boolean,
            deepThinkEnabled: Boolean
        ): SamplingPreset {
            val minModelTemp = OxyOnDeviceRunner.minSafeTemperatureForModel(modelPath, isCodingTask = isCodeTask)
            if (isCodeTask) {
                val codeTemp = minOf(settingsTemperature, minOf(recommendedMaxTemperature, 0.25f))
                    .coerceAtLeast(minModelTemp)
                return SamplingPreset(
                    temperature = codeTemp,
                    topK = 40,
                    topP = 0.90f,
                    repeatPenalty = 1.12f
                )
            }
            val isCompactGemma = OxyOnDeviceRunner.isCompactFastGemmaModel(modelPath)
            val taskMaxTemp = if (deepThinkEnabled) {
                minOf(recommendedMaxTemperature, 0.45f)
            } else {
                recommendedMaxTemperature
            }
            val temp = minOf(settingsTemperature, taskMaxTemp).coerceAtLeast(minModelTemp)
            return SamplingPreset(
                temperature = temp,
                topK = if (isCompactGemma && turboSpeedMode) 24 else 40,
                topP = if (turboSpeedMode) 0.90f else 0.92f,
                repeatPenalty = 1.06f
            )
        }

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

            val maxToolChars = (availableChars * 0.58f).toInt().coerceAtLeast(320)
            val fittedToolContext = if (toolContext.length > maxToolChars) {
                OxyLocalRagRetriever.selectRelevantContext(
                    query = userPrompt,
                    toolContext = toolContext,
                    maxChars = maxToolChars,
                    contextWindowLabel = "${(contextLength / 1024).coerceAtLeast(1)}K offline"
                )
            } else {
                toolContext
            }

            val historyCharBudget = (availableChars - fittedToolContext.length).coerceAtLeast(0)
            val maxPerTurnCap = if (contextLength > 4096) 8000 else 2000
            val perTurnCap = (historyCharBudget / 2).coerceIn(250, maxPerTurnCap)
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

        data class ContinuationMergeResult(
            val mergedText: String,
            val addedNewChars: Int,
            val restartedFromBeginning: Boolean
        )

        internal fun buildContinuationSystemInstruction(existingText: String): String {
            val insideOpenFence = Regex("```").findAll(existingText).count() % 2 == 1
            return buildString {
                append("CONTINUATION MODE ONLY. You are resuming an unfinished response mid-stream. ")
                append("Output ONLY the exact remaining text or code that comes AFTER the cutoff point. ")
                append("NEVER restart from the beginning, NEVER repeat earlier sections/headers/imports/<!DOCTYPE>, and NEVER repeat the cutoff lines.")
                if (insideOpenFence) {
                    append(" You are ALREADY inside an open code block — do NOT write an opening ``` fence; continue the code directly and close with ``` at the end.")
                }
            }
        }

        internal fun buildContinuationUserPrompt(originalGoal: String, existingText: String): String {
            val tailWindow = existingText.takeLast(520)
            val goalLine = originalGoal.trim().replace(Regex("\\s+"), " ").take(180)
            return buildString {
                if (goalLine.isNotBlank()) {
                    appendLine("Original goal (reference only — DO NOT restart from the beginning): $goalLine")
                    appendLine()
                }
                appendLine("Your previous output stopped right after these exact last lines:")
                appendLine("<<<CUTOFF>>>")
                appendLine(tailWindow)
                appendLine("<<<END_CUTOFF>>>")
                append("Continue IMMEDIATELY after the exact last character above without repeating anything before <<<END_CUTOFF>>>:")
            }
        }

        internal fun smartMergeContinuation(existing: String, continuation: String): ContinuationMergeResult {
            val baseEndsWithNewline = existing.endsWith("\n")
            val base = existing.trimEnd()
            if (base.isEmpty()) {
                val clean = continuation.trimStart()
                return ContinuationMergeResult(clean, clean.length, restartedFromBeginning = false)
            }
            if (continuation.isBlank()) {
                return ContinuationMergeResult(base, 0, restartedFromBeginning = false)
            }

            // 1. Strip continuation preamble filler or leaked cutoff markers
            var next = continuation
                .replace(Regex("""^\s*(?:<<<END_CUTOFF>>>|<<<CUTOFF>>>)\s*"""), "")
                .replace(
                    Regex(
                        """^\s*(?:Sure,?\s*)?(?:here(?:'s|\s+is)\s+the\s+(?:rest|continuation|remaining\s+(?:part|code))|continuing\s+from\s+(?:where|the\s+cutoff)[^\n]*):?\s*\n+""",
                        RegexOption.IGNORE_CASE
                    ),
                    ""
                )
                .trimStart('\r', '\n')

            val insideOpenCodeFence = Regex("```").findAll(base).count() % 2 == 1
            if (insideOpenCodeFence) {
                // Prevent a restarted opening ```html (or ```html file="...") fence from prematurely closing the open fence!
                next = next.replaceFirst(Regex("""^\s*```[A-Za-z0-9_+\-#.]*(?:[ \t]+[^\r\n]*)?\r?\n"""), "")
            }

            val trimmedNext = next.trimStart()
            if (trimmedNext.isEmpty()) {
                return ContinuationMergeResult(base, 0, restartedFromBeginning = false)
            }

            // 2. Exact suffix-prefix overlap check (down to 6 chars anywhere, or 4 chars on line boundaries)
            val maxProbe = minOf(160, base.length, trimmedNext.length)
            for (len in maxProbe downTo 4) {
                if (base.endsWith(trimmedNext.substring(0, len))) {
                    val boundarySafe = len >= 6 ||
                        base.length == len ||
                        base[base.length - len - 1] == '\n' ||
                        trimmedNext.getOrNull(len) == '\n'
                    if (boundarySafe) {
                        val added = trimmedNext.substring(len)
                        return ContinuationMergeResult(
                            mergedText = base + added,
                            addedNewChars = added.trim().length,
                            restartedFromBeginning = false
                        )
                    }
                }
            }

            // 3. Mid-continuation tail-anchor recovery:
            // If the model restarted earlier in `existing`, passed the exact cutoff point, and wrote
            // genuinely new content after it, slice right after the cutoff anchor!
            val tailLines = base.lines().map { it.trimEnd() }.filter { it.trim().isNotEmpty() }
            val candidateAnchors = buildList {
                if (base.length >= 64) add(base.takeLast(64).trim())
                if (base.length >= 36) add(base.takeLast(36).trim())
                if (tailLines.size >= 2) {
                    val lastTwo = "${tailLines[tailLines.lastIndex - 1]}\n${tailLines.last()}".trim()
                    if (lastTwo.length >= 20) add(lastTwo)
                }
                val lastLine = tailLines.lastOrNull()?.trim().orEmpty()
                if (lastLine.length >= 16) add(lastLine)
            }.distinct().filter { it.length >= 16 }

            for (anchor in candidateAnchors) {
                val foundIdx = trimmedNext.lastIndexOf(anchor)
                if (foundIdx >= 0) {
                    val afterAnchor = trimmedNext.substring(foundIdx + anchor.length)
                    if (afterAnchor.trim().isNotEmpty()) {
                        val joined = stitchSuffixPreservingCodeLine(base, baseEndsWithNewline, insideOpenCodeFence, afterAnchor)
                        return ContinuationMergeResult(
                            mergedText = joined,
                            addedNewChars = afterAnchor.trim().length,
                            restartedFromBeginning = false
                        )
                    } else {
                        // Model only repeated up to the cutoff and stopped without adding new text
                        return ContinuationMergeResult(base, 0, restartedFromBeginning = true)
                    }
                }
            }

            // 3b. Normalized-line anchor recovery (handles whitespace/indentation drift at cutoff lines)
            val recentTrimmedBaseLines = tailLines.map { it.trim() }.filter { it.length >= 12 }.takeLast(3).asReversed()
            if (recentTrimmedBaseLines.isNotEmpty()) {
                val nextLines = trimmedNext.lines()
                for (anchorLine in recentTrimmedBaseLines) {
                    val matchLineIdx = nextLines.indexOfLast { it.trim() == anchorLine }
                    if (matchLineIdx >= 0) {
                        val afterLines = nextLines.drop(matchLineIdx + 1).joinToString("\n")
                        if (afterLines.trim().isNotEmpty()) {
                            val joined = stitchSuffixPreservingCodeLine(base, baseEndsWithNewline, insideOpenCodeFence, afterLines)
                            return ContinuationMergeResult(
                                mergedText = joined,
                                addedNewChars = afterLines.trim().length,
                                restartedFromBeginning = false
                            )
                        }
                    }
                }
            }

            // 4. Detect pure restart-from-beginning duplicates (e.g. restarting `<!DOCTYPE html>` or opening lines)
            if (looksLikeRestartFromBeginning(base, trimmedNext)) {
                return ContinuationMergeResult(
                    mergedText = base,
                    addedNewChars = 0,
                    restartedFromBeginning = true
                )
            }

            val joined = stitchSuffixPreservingCodeLine(base, baseEndsWithNewline, insideOpenCodeFence, next)
            return ContinuationMergeResult(
                mergedText = joined,
                addedNewChars = trimmedNext.length,
                restartedFromBeginning = false
            )
        }

        private fun looksLikeRestartFromBeginning(existing: String, candidate: String): Boolean {
            if (existing.length < 40 || candidate.length < 16) return false
            val normExisting = existing
                .replaceFirst(Regex("""^\s*```[A-Za-z0-9_+\-#.]*(?:[ \t]+[^\r\n]*)?\s*"""), "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .lowercase(Locale.ROOT)
            val normCand = candidate
                .replaceFirst(Regex("""^\s*```[A-Za-z0-9_+\-#.]*(?:[ \t]+[^\r\n]*)?\s*"""), "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .lowercase(Locale.ROOT)

            // 4a. Identical opening prefix (even if candidate is still streaming its first 28+ chars!)
            val prefixProbe = minOf(32, normExisting.length, normCand.length)
            if (prefixProbe >= 20 && normExisting.substring(0, prefixProbe) == normCand.substring(0, prefixProbe)) {
                return true
            }

            // 4b. HTML/document restart when existing already has a substantial body
            if (existing.length >= 120) {
                val existingHasDocHead = normExisting.contains("<!doctype html") || normExisting.contains("<html")
                val candRestartsDocHead = normCand.startsWith("<!doctype html") || normCand.startsWith("<html")
                if (existingHasDocHead && candRestartsDocHead) return true
            }

            // 4c. 2+ non-trivial opening lines from the first 10 lines of `existing` repeated in the start of `candidate`
            val earlyExistingLines = existing.lines()
                .map { it.trim() }
                .filter { it.length >= 12 && !it.startsWith("```") }
                .take(10)
                .toSet()
            if (earlyExistingLines.isNotEmpty()) {
                val candOpeningLines = candidate.lines()
                    .map { it.trim() }
                    .filter { it.length >= 12 && !it.startsWith("```") }
                    .take(8)
                val matchCount = candOpeningLines.count { it in earlyExistingLines }
                if (matchCount >= 2) return true
            }

            return false
        }

        private fun stitchSuffixPreservingCodeLine(
            base: String,
            baseEndsWithNewline: Boolean,
            insideOpenCodeFence: Boolean,
            suffix: String
        ): String {
            val cleanSuffix = suffix.trimStart('\r', '\n')
            if (cleanSuffix.isEmpty()) return base
            val trimmedSuffix = cleanSuffix.trimStart()
            val lastChar = base.last()
            val looksLikeCompleteCodeLine = lastChar in setOf(';', '{', '}', '>', ':') ||
                base.substringAfterLast('\n').trimStart().startsWith("//") ||
                base.substringAfterLast('\n').trimStart().startsWith("#")
            if (baseEndsWithNewline || (insideOpenCodeFence && looksLikeCompleteCodeLine)) {
                return "$base\n$cleanSuffix"
            }
            val needsSpace = lastChar.isLetterOrDigit() && trimmedSuffix.firstOrNull()?.isLetterOrDigit() == true
            return if (needsSpace) "$base $trimmedSuffix" else base + trimmedSuffix
        }

        fun mergeContinuationOverlap(existing: String, continuation: String): String {
            return smartMergeContinuation(existing, continuation).mergedText
        }

        private val CONTINUATION_REQUEST_REGEX = Regex(
            """^(?:please\s+|plz\s+|pls\s+|bro\s+|oxy\s+)?(?:continue|resume|keep\s+going|go\s+on|carry\s+on|finish(?:\s+(?:it|this|the\s+(?:code|app|reply|response)))?|complete(?:\s+(?:it|this|the\s+(?:code|app|reply|response)))?|auto\s*loop|oxy\s*loop|run\s+loop|loop\s+continue|aage\s+batao|aage\s+likho|poora\s+karo|pura\s+karo)[.!?\s]*$""",
            RegexOption.IGNORE_CASE
        )

        fun isContinuationRequest(prompt: String): Boolean {
            val trimmed = prompt.trim()
            if (trimmed.isEmpty() || trimmed.length > 64) return false
            return CONTINUATION_REQUEST_REGEX.matches(trimmed)
        }

        internal fun selectRelevantHistory(
            userPrompt: String,
            isGreeting: Boolean,
            usePatchMode: Boolean,
            hasFreshToolContext: Boolean,
            recentHistory: List<ChatMessage>,
            discipline: PromptDiscipline = PromptDiscipline.GENERAL,
            hasActiveProject: Boolean = false
        ): List<ChatMessage> {
            if (isGreeting || recentHistory.isEmpty()) return emptyList()
            val cleanHistory = recentHistory.filterNot { msg ->
                msg.role == "assistant" && OxyOnDeviceRunner.isPoisonedRefusalAssistantTurn(msg.activeBranch()?.content ?: msg.content)
            }
            if (cleanHistory.isEmpty()) return emptyList()
            // Active Project Workspace: saved files on disk are the ground truth, so keep at most 1 short exchange
            if (hasActiveProject) return cleanHistory.takeLast(2)
            if (usePatchMode) return cleanHistory.takeLast(4)
            if (OxyPromptUnderstanding.isFollowUpDependentOnHistory(userPrompt)) {
                return cleanHistory.takeLast(6)
            }
            // Standalone coding build (e.g. "Make a calculator"): give 100% of KV window to clean code output,
            // EXCEPT when the user is confirming a pending proposal ("all", "do it", "yes") so the model sees what to build.
            if (discipline == PromptDiscipline.CODING) {
                return if (OxyGeminiSideBrain.hasPendingCodeOfferInHistory(cleanHistory) ||
                    OxyGeminiSideBrain.isBuildAuthorizationReply(userPrompt)
                ) {
                    cleanHistory.takeLast(4)
                } else {
                    emptyList()
                }
            }
            // Standalone fresh factual/web query: skip unrelated older turns so 1B–3B stays laser-focused
            if (hasFreshToolContext) return emptyList()
            // Standalone general question: keep at most 1 recent exchange for light continuity
            return cleanHistory.takeLast(2)
        }

        internal fun sanitizeFinalGeneratedOutput(raw: String, ensureClosedFence: Boolean = false): String {
            // Strip empty triple-backtick blocks that produce blank code cards in Markdown
            var cleaned = raw
                .replace(Regex("""```[A-Za-z0-9_+-]*(?:[ \t]+[^\r\n`]*)?\s*```"""), "")
                .replace(Regex("""(?m)^\s*\[VERIFIED FACT\]\s*"""), "")
                .replace(Regex("""(?m)^\s*Verified context:\s*$"""), "")
                .trim()
            if (ensureClosedFence) {
                val fenceCount = Regex("```").findAll(cleaned).count()
                if (fenceCount % 2 == 1) {
                    cleaned = "$cleaned\n```"
                }
            }
            return cleaned
        }

        internal fun buildFallbackFromLiveFacts(toolContext: String): String? {
            if (toolContext.isBlank()) return null
            val lines = toolContext.lines()
                .map { it.trim() }
                .filter { line ->
                    line.length >= 24 &&
                        !line.startsWith("VERIFIED LIVE KNOWLEDGE", ignoreCase = true) &&
                        !line.startsWith("LIVE WEB SEARCH RESULTS", ignoreCase = true) &&
                        !line.startsWith("URL:", ignoreCase = true) &&
                        !line.startsWith("--- SOURCE", ignoreCase = true)
                }
                .take(4)
            if (lines.isEmpty()) return null
            return buildString {
                lines.forEach { raw ->
                    val cleaned = raw
                        .replace(Regex("""^(PRIMARY ENCYCLOPEDIA SUMMARY|INSTANT FACT|PRIMARY SUMMARY|SUMMARY)\s*\(([^)]+)\):\s*"""), "**$2:** ")
                        .removePrefix("- ")
                    appendLine("- $cleaned")
                }
            }.trim()
        }
    }
}
