package com.example.agent

import android.content.Context
import android.util.Log
import com.example.data.model.ChatMessage
import com.google.ai.edge.litertlm.Backend as LiteRtBackend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine as LiteRtEngine
import com.google.ai.edge.litertlm.EngineConfig as LiteRtEngineConfig
import com.google.ai.edge.litertlm.Message as LiteRtMessage
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "OxyOnDeviceRunner"

data class OnDeviceGenerationResult(
    val text: String,
    val truncatedLikely: Boolean,
    val loadedBudgetTokens: Int,
    val turnId: String = "",
    val completedSingleTurn: Boolean = true,
    val hitRepetitionLoop: Boolean = false
)

internal data class StopMarkerScanResult(
    val cleanText: String,
    val hitStopMarker: Boolean,
    val hitRepetitionLoop: Boolean = false
)

/**
 * Explicit single-turn execution guard ensuring at most ONE model response is streamed
 * and finalized per user prompt, blocking duplicate completions or self-chatting loops.
 */
class SingleTurnResponseGuard(val turnId: String = UUID.randomUUID().toString()) {
    private val responseCompleted = AtomicBoolean(false)

    fun isCompleted(): Boolean = responseCompleted.get()

    fun tryMarkCompleted(): Boolean = responseCompleted.compareAndSet(false, true)
}

class MissingOfflineModelException(message: String) : IllegalStateException(message)

/**
 * 100% offline in-app LLM inference runner supporting both:
 * - MediaPipe Tasks GenAI (.task / .bin) for Gemma 3 1B and Qwen 2.5 1.5B
 * - Google AI Edge LiteRT-LM (.litertlm) for Qwen 2.5 3B Instruct (8GB RAM tier)
 * Automatically disposes previous engines on model swap to prevent RAM spikes.
 */
class OxyOnDeviceRunner(context: Context) {
    private val appContext = context.applicationContext
    private val engineMutex = Mutex()

    private var loadedModelPath: String? = null
    private var loadedRequestedTokens: Int = -1
    private var loadedActualBudget: Int = 1280
    private var loadedBackendLabel: String = "CPU"

    private var llmInference: LlmInference? = null
    private var liteRtEngine: LiteRtEngine? = null

    fun isModelFileReady(modelPath: String): Boolean {
        if (modelPath.isBlank()) return false
        val file = File(modelPath)
        return file.exists() && file.isFile && file.length() > 64L * 1024L &&
            file.extension.lowercase() in SUPPORTED_EXTENSIONS
    }

    suspend fun generateReplyStream(
        modelPath: String,
        systemInstruction: String,
        recentHistory: List<ChatMessage>,
        userPrompt: String,
        contextLength: Int,
        temperature: Float,
        turnId: String = UUID.randomUUID().toString(),
        onWarmupStatus: suspend (String) -> Unit = {},
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): OnDeviceGenerationResult = withContext(Dispatchers.IO) {
        val cleanPath = modelPath.trim()
        if (cleanPath.isBlank()) {
            throw MissingOfflineModelException(
                "No offline model selected yet. Pick or download a model to start chatting."
            )
        }
        val modelFile = File(cleanPath)
        if (!modelFile.exists() || modelFile.length() <= 0L) {
            throw MissingOfflineModelException(
                "Selected model file was removed or missing (${modelFile.name}). Open Model Picker to select or re-download."
            )
        }
        val ext = modelFile.extension.lowercase()
        if (ext !in SUPPORTED_EXTENSIONS) {
            throw MissingOfflineModelException(
                "Unsupported model format (.$ext). Only in-app .task, .litertlm, or .bin models are supported."
            )
        }

        val turnGuard = SingleTurnResponseGuard(turnId)

        engineMutex.withLock {
            if (ext == "litertlm") {
                runLiteRtLmGenerationLocked(
                    modelFile = modelFile,
                    systemInstruction = systemInstruction,
                    recentHistory = recentHistory,
                    userPrompt = userPrompt,
                    contextLength = contextLength,
                    temperature = temperature,
                    turnGuard = turnGuard,
                    onWarmupStatus = onWarmupStatus,
                    onTokenDelta = onTokenDelta
                )
            } else {
                runMediaPipeTaskGenerationLocked(
                    modelFile = modelFile,
                    systemInstruction = systemInstruction,
                    recentHistory = recentHistory,
                    userPrompt = userPrompt,
                    contextLength = contextLength,
                    temperature = temperature,
                    turnGuard = turnGuard,
                    onWarmupStatus = onWarmupStatus,
                    onTokenDelta = onTokenDelta
                )
            }
        }
    }

    private suspend fun runLiteRtLmGenerationLocked(
        modelFile: File,
        systemInstruction: String,
        recentHistory: List<ChatMessage>,
        userPrompt: String,
        contextLength: Int,
        temperature: Float,
        turnGuard: SingleTurnResponseGuard,
        onWarmupStatus: suspend (String) -> Unit,
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): OnDeviceGenerationResult {
        val targetBudget = contextLength.coerceIn(1024, 16384)
        val needsColdLoad = liteRtEngine == null ||
            loadedModelPath != modelFile.absolutePath ||
            loadedRequestedTokens != targetBudget

        if (needsColdLoad) {
            onWarmupStatus("Loading ${modelFile.name} (LiteRT-LM) into device RAM…")
        }

        val engine = getOrCreateLiteRtEngine(modelFile = modelFile, requestedMaxTokens = targetBudget)
        val actualBudget = loadedActualBudget.coerceAtLeast(1024)
        if (needsColdLoad) {
            onWarmupStatus("LiteRT-LM active ($actualBudget KV • $loadedBackendLabel)")
        }

        val fittedHistory = fitHistoryMessagesForLiteRt(
            recentHistory = recentHistory,
            systemInstruction = systemInstruction,
            userPrompt = userPrompt,
            totalKvBudgetTokens = actualBudget
        )

        val samplerConfig = SamplerConfig(
            topK = 40,
            topP = 0.92,
            temperature = temperature.coerceIn(0.35f, 1.4f).toDouble()
        )
        val initialMessages = fittedHistory.mapNotNull { msg ->
            val trimmed = msg.content.trim()
            if (trimmed.isEmpty()) null
            else if (msg.role == "assistant") LiteRtMessage.model(trimmed)
            else LiteRtMessage.user(trimmed)
        }
        val conversationConfig = ConversationConfig(
            systemInstruction = systemInstruction.trim().takeIf { it.isNotEmpty() }?.let { Contents.of(it) },
            initialMessages = initialMessages,
            samplerConfig = samplerConfig
        )

        val conversation = engine.createConversation(conversationConfig)
        val accumulated = StringBuilder()
        val stoppedAtTurnBoundary = AtomicBoolean(false)
        val stoppedAtRepetitionLoop = AtomicBoolean(false)
        val callerContext = currentCoroutineContext()
        var lastPushMs = 0L

        try {
            try {
                conversation.sendMessageAsync(userPrompt.trim()).collect { chunk ->
                    if (!callerContext.isActive || turnGuard.isCompleted() || stoppedAtTurnBoundary.get()) {
                        return@collect
                    }
                    val piece = chunk.toString()
                    if (piece.isNotEmpty()) {
                        accumulated.append(piece)
                    }
                    val scanned = extractCleanPrefixBeforeStop(
                        rawText = accumulated.toString(),
                        isStreamingChunk = true
                    )
                    if (scanned.hitStopMarker || scanned.hitRepetitionLoop) {
                        if (scanned.hitRepetitionLoop) {
                            stoppedAtRepetitionLoop.set(true)
                        }
                        stoppedAtTurnBoundary.set(true)
                        turnGuard.tryMarkCompleted()
                        runCatching { conversation.cancelProcess() }
                        return@collect
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastPushMs >= 45L && !turnGuard.isCompleted()) {
                        onTokenDelta(scanned.cleanText)
                        lastPushMs = now
                    }
                }
            } catch (e: CancellationException) {
                if (stoppedAtTurnBoundary.get()) {
                    // Expected clean boundary stop
                } else {
                    runCatching { conversation.cancelProcess() }
                    throw e
                }
            }

            turnGuard.tryMarkCompleted()
            val finalScan = extractCleanPrefixBeforeStop(accumulated.toString(), isStreamingChunk = false)
            val finalStr = finalScan.cleanText
            if (callerContext.isActive) {
                onTokenDelta(finalStr)
            }

            val hitLoop = stoppedAtRepetitionLoop.get() || finalScan.hitRepetitionLoop
            val hitBoundary = stoppedAtTurnBoundary.get() || finalScan.hitStopMarker
            val approxUsedTokens = ((systemInstruction.length + userPrompt.length + finalStr.length) / 3.2f).toInt()
            val truncated = !hitBoundary &&
                !hitLoop &&
                !OxyDiffPatchEngine.isSimpleGreetingOrAck(userPrompt) &&
                (approxUsedTokens >= (actualBudget * 0.90f).toInt() || looksTruncatedMidReply(finalStr))

            return OnDeviceGenerationResult(
                text = finalStr,
                truncatedLikely = truncated,
                loadedBudgetTokens = actualBudget,
                turnId = turnGuard.turnId,
                completedSingleTurn = true,
                hitRepetitionLoop = hitLoop
            )
        } finally {
            runCatching { conversation.close() }
        }
    }

    private suspend fun runMediaPipeTaskGenerationLocked(
        modelFile: File,
        systemInstruction: String,
        recentHistory: List<ChatMessage>,
        userPrompt: String,
        contextLength: Int,
        temperature: Float,
        turnGuard: SingleTurnResponseGuard,
        onWarmupStatus: suspend (String) -> Unit,
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): OnDeviceGenerationResult {
        val targetBudget = contextLength.coerceIn(1024, 16384)
        val needsColdLoad = llmInference == null ||
            loadedModelPath != modelFile.absolutePath ||
            loadedRequestedTokens != targetBudget

        if (needsColdLoad) {
            onWarmupStatus("Loading ${modelFile.name} into device RAM…")
        }

        val engine = getOrCreateMediaPipeEngine(
            modelFile = modelFile,
            requestedMaxTokens = targetBudget
        )
        val actualBudget = loadedActualBudget.coerceAtLeast(1024)
        if (needsColdLoad) {
            onWarmupStatus("Model active ($actualBudget KV • $loadedBackendLabel)")
        }

        val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTemperature(temperature.coerceIn(0.35f, 1.4f))
            .setTopK(40)
            .setTopP(0.92f)
            .build()

        val formattedPrompt = buildBudgetedChatTemplatePrompt(
            systemInstruction = systemInstruction,
            recentHistory = recentHistory,
            userPrompt = userPrompt,
            totalKvBudgetTokens = actualBudget
        )

        val session = LlmInferenceSession.createFromOptions(engine, sessionOptions)
        val accumulated = StringBuilder()
        val stoppedAtTurnBoundary = AtomicBoolean(false)
        val stoppedAtRepetitionLoop = AtomicBoolean(false)
        val cancelledExternally = AtomicBoolean(false)
        val job = currentCoroutineContext()[Job]
        val callerContext = currentCoroutineContext()
        val lastEmittedLength = AtomicInteger(-1)
        val deltaChannel = Channel<String>(Channel.CONFLATED)
        val boundaryCancelSignal = Channel<Unit>(Channel.CONFLATED)

        session.addQueryChunk(formattedPrompt)

        val future = session.generateResponseAsync { partialResult, done ->
            if (!callerContext.isActive || turnGuard.isCompleted()) return@generateResponseAsync
            if (!partialResult.isNullOrEmpty()) {
                accumulated.append(partialResult)
            }

            val scanned = extractCleanPrefixBeforeStop(
                rawText = accumulated.toString(),
                isStreamingChunk = !done
            )
            if (scanned.hitStopMarker || scanned.hitRepetitionLoop) {
                if (scanned.hitRepetitionLoop) {
                    stoppedAtRepetitionLoop.set(true)
                }
                if (stoppedAtTurnBoundary.compareAndSet(false, true)) {
                    turnGuard.tryMarkCompleted()
                    boundaryCancelSignal.trySend(Unit)
                }
            }

            val cleanSnapshot = scanned.cleanText
            val prevLen = lastEmittedLength.get()
            if (cleanSnapshot.length != prevLen || done) {
                lastEmittedLength.set(cleanSnapshot.length)
                deltaChannel.trySend(cleanSnapshot)
            }
            if (done) {
                turnGuard.tryMarkCompleted()
            }
        }

        val cancelHandle = job?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                cancelledExternally.set(true)
                deltaChannel.close()
                runCatching { session.cancelGenerateResponseAsync() }
            }
        }

        try {
            val rawResult = coroutineScope {
                val boundaryCancellerJob = launch {
                    for (unit in boundaryCancelSignal) {
                        runCatching { session.cancelGenerateResponseAsync() }
                    }
                }
                val collectorJob = launch {
                    var lastPushMs = 0L
                    for (snapshot in deltaChannel) {
                        val waitMs = 45L - (System.currentTimeMillis() - lastPushMs)
                        if (waitMs > 0L) {
                            delay(waitMs)
                        }
                        var latest = snapshot
                        while (true) {
                            latest = deltaChannel.tryReceive().getOrNull() ?: break
                        }
                        if (callerContext.isActive) {
                            onTokenDelta(latest)
                        }
                        lastPushMs = System.currentTimeMillis()
                    }
                }

                val responseText = try {
                    future.get(180, TimeUnit.SECONDS)
                } catch (e: CancellationException) {
                    if (stoppedAtTurnBoundary.get() && !cancelledExternally.get()) {
                        accumulated.toString()
                    } else {
                        throw e
                    }
                } catch (e: Exception) {
                    if (stoppedAtTurnBoundary.get() && !cancelledExternally.get()) {
                        accumulated.toString()
                    } else {
                        throw e
                    }
                } finally {
                    cancelHandle?.dispose()
                    deltaChannel.close()
                    boundaryCancelSignal.close()
                }
                collectorJob.join()
                boundaryCancellerJob.join()
                responseText
            }

            turnGuard.tryMarkCompleted()
            val bestRaw = if (!stoppedAtTurnBoundary.get() && !rawResult.isNullOrBlank()) {
                rawResult
            } else {
                accumulated.toString()
            }
            val finalScan = extractCleanPrefixBeforeStop(bestRaw, isStreamingChunk = false)
            val finalStr = finalScan.cleanText
            val hitLoop = stoppedAtRepetitionLoop.get() || finalScan.hitRepetitionLoop
            val hitBoundary = stoppedAtTurnBoundary.get() || finalScan.hitStopMarker

            if (callerContext.isActive) {
                onTokenDelta(finalStr)
            }

            val approxUsedTokens = ((formattedPrompt.length + finalStr.length) / 3.2f).toInt()
            val truncated = !hitBoundary &&
                !hitLoop &&
                !OxyDiffPatchEngine.isSimpleGreetingOrAck(userPrompt) &&
                (approxUsedTokens >= (actualBudget * 0.90f).toInt() || looksTruncatedMidReply(finalStr))

            return OnDeviceGenerationResult(
                text = finalStr,
                truncatedLikely = truncated,
                loadedBudgetTokens = actualBudget,
                turnId = turnGuard.turnId,
                completedSingleTurn = true,
                hitRepetitionLoop = hitLoop
            )
        } finally {
            deltaChannel.close()
            boundaryCancelSignal.close()
            if (cancelledExternally.get() || stoppedAtTurnBoundary.get()) {
                runCatching { future.get(1500, TimeUnit.MILLISECONDS) }
            }
            runCatching { session.close() }
        }
    }

    private fun closeAllLoadedEnginesLocked() {
        runCatching { llmInference?.close() }
        llmInference = null
        runCatching { liteRtEngine?.close() }
        liteRtEngine = null
    }

    private fun getOrCreateLiteRtEngine(modelFile: File, requestedMaxTokens: Int): LiteRtEngine {
        val existing = liteRtEngine
        if (existing != null && loadedModelPath == modelFile.absolutePath && loadedRequestedTokens == requestedMaxTokens) {
            return existing
        }

        closeAllLoadedEnginesLocked()

        val candidateBudgets = listOf(requestedMaxTokens, 12288, 8192, 4096, 2048, 1280)
            .filter { it <= requestedMaxTokens }
            .distinct()
        val backendOrder = listOf(
            LiteRtBackend.CPU() to "CPU",
            LiteRtBackend.GPU() to "GPU"
        )
        var lastError: Throwable? = null

        for (budget in candidateBudgets) {
            for ((backend, label) in backendOrder) {
                try {
                    val config = LiteRtEngineConfig(
                        modelPath = modelFile.absolutePath,
                        backend = backend,
                        maxNumTokens = budget
                    )
                    val created = LiteRtEngine(config)
                    created.initialize()
                    liteRtEngine = created
                    loadedModelPath = modelFile.absolutePath
                    loadedRequestedTokens = requestedMaxTokens
                    loadedActualBudget = budget
                    loadedBackendLabel = label
                    Log.i(TAG, "Loaded LiteRT-LM ${modelFile.name} with maxTokens=$budget backend=$label")
                    return created
                } catch (t: Throwable) {
                    lastError = t
                    Log.w(TAG, "LiteRT-LM init (maxTokens=$budget, backend=$label) failed: ${t.message}")
                }
            }
        }

        val detail = lastError?.localizedMessage ?: "Insufficient RAM or unsupported ABI"
        throw IllegalStateException(
            "Unable to load ${modelFile.name} ($detail). Qwen 2.5 3B works best on 8GB+ RAM devices — close background apps or switch to 1B/1.5B.",
            lastError
        )
    }

    private fun getOrCreateMediaPipeEngine(modelFile: File, requestedMaxTokens: Int): LlmInference {
        val existing = llmInference
        if (existing != null && loadedModelPath == modelFile.absolutePath && loadedRequestedTokens == requestedMaxTokens) {
            return existing
        }

        closeAllLoadedEnginesLocked()

        val candidateBudgets = listOf(requestedMaxTokens, 12288, 8192, 4096, 2048, 1280, 1024)
            .filter { it <= requestedMaxTokens }
            .distinct()
        // Prioritize CPU & Default first: Backend.GPU can natively SIGABRT on emulators/OpenCL-less drivers.
        val backendOrder = listOf(
            LlmInference.Backend.CPU to "CPU",
            LlmInference.Backend.DEFAULT to "Auto",
            LlmInference.Backend.GPU to "GPU"
        )
        var lastError: Throwable? = null

        for (budget in candidateBudgets) {
            for ((backend, label) in backendOrder) {
                try {
                    val options = LlmInference.LlmInferenceOptions.builder()
                        .setModelPath(modelFile.absolutePath)
                        .setMaxTokens(budget)
                        .setPreferredBackend(backend)
                        .build()
                    val created = LlmInference.createFromOptions(appContext, options)
                    llmInference = created
                    loadedModelPath = modelFile.absolutePath
                    loadedRequestedTokens = requestedMaxTokens
                    loadedActualBudget = budget
                    loadedBackendLabel = label
                    Log.i(TAG, "Loaded ${modelFile.name} with maxTokens=$budget backend=$label")
                    return created
                } catch (t: Throwable) {
                    lastError = t
                    Log.w(TAG, "LlmInference init attempt (maxTokens=$budget, backend=$label) failed: ${t.message}")
                }
            }
        }

        val detail = lastError?.localizedMessage ?: "Unsupported ABI or insufficient device RAM"
        throw IllegalStateException(
            "Unable to load ${modelFile.name} ($detail). Close background apps or lower KV Context (1K-2K) in Settings.",
            lastError
        )
    }

    fun releaseForModelSwitch(newModelPath: String) {
        if (loadedModelPath != null && loadedModelPath != newModelPath.trim()) {
            shutdown()
        }
    }

    fun shutdown() {
        closeAllLoadedEnginesLocked()
        loadedModelPath = null
        loadedRequestedTokens = -1
        loadedActualBudget = 1280
    }

    companion object {
        private val SUPPORTED_EXTENSIONS = setOf("task", "litertlm", "bin")

        private val HARD_STOP_MARKERS = listOf(
            "<|im_end|>",
            "<|im_start|>",
            "<|endoftext|>",
            "<|end|>",
            "<|eot_id|>",
            "<|start_header_id|>",
            "<|end_header_id|>",
            "<end_of_turn>",
            "<start_of_turn>",
            "<｜end▁of▁sentence｜>",
            "<｜User｜>",
            "<｜Assistant｜>"
        )

        private val PROSE_TURN_MARKERS = listOf(
            "\nUser:",
            "\nHuman:",
            "\n### User",
            "\n### Human",
            "\nAssistant:"
        )

        private val STREAM_PARTIAL_PREFIX_GUARDS = listOf(
            "<|",
            "<｜",
            "<end_",
            "<start_",
            "\nUser",
            "\nHuman",
            "\n### U",
            "\n### H",
            "\nAssis"
        )

        private fun fitHistoryMessagesForLiteRt(
            recentHistory: List<ChatMessage>,
            systemInstruction: String,
            userPrompt: String,
            totalKvBudgetTokens: Int
        ): List<ChatMessage> {
            val reserveOutputTokens = (totalKvBudgetTokens * 0.45f).toInt().coerceAtLeast(384)
            val inputBudgetChars = ((totalKvBudgetTokens - reserveOutputTokens).coerceAtLeast(300) * 3.0f).toInt()
            val remaining = (inputBudgetChars - systemInstruction.length - userPrompt.length - 120).coerceAtLeast(0)
            val perTurnCap = (remaining / 2).coerceIn(220, 1400)
            val packed = mutableListOf<ChatMessage>()
            var used = 0
            for (msg in recentHistory.asReversed()) {
                val clean = msg.activeBranch()?.content ?: msg.content
                if (clean.isBlank()) continue
                // Skip corrupted/looped assistant history so retries never inherit degenerate tokens
                if (msg.role == "assistant" && detectAndTrimRepetitionLoop(clean).second) continue
                val clipped = clean.trim().take(perTurnCap)
                val cost = clipped.length + 24
                if (used + cost > remaining) break
                packed.add(msg.copy(content = clipped))
                used += cost
            }
            packed.reverse()
            return packed
        }

        internal fun buildBudgetedChatTemplatePrompt(
            systemInstruction: String,
            recentHistory: List<ChatMessage>,
            userPrompt: String,
            totalKvBudgetTokens: Int
        ): String {
            val reserveOutputTokens = (totalKvBudgetTokens * 0.45f).toInt().coerceAtLeast(384)
            val inputBudgetChars = ((totalKvBudgetTokens - reserveOutputTokens).coerceAtLeast(300) * 3.0f).toInt()

            val systemMax = (inputBudgetChars * 0.22f).toInt().coerceIn(140, 1100)
            val trimmedSystem = systemInstruction.trim().take(systemMax)

            val promptMax = (inputBudgetChars * 0.62f).toInt().coerceIn(360, 6000)
            val trimmedPrompt = userPrompt.trim().take(promptMax)

            val remainingForHistory = (inputBudgetChars - trimmedSystem.length - trimmedPrompt.length - 100)
                .coerceAtLeast(0)

            val fittedHistory = mutableListOf<ChatMessage>()
            var usedHistoryChars = 0
            val perTurnCap = (remainingForHistory / 2).coerceIn(200, 1000)

            for (msg in recentHistory.asReversed()) {
                val activeText = msg.activeBranch()?.content ?: msg.content
                if (activeText.isBlank()) continue
                // Skip corrupted/looped assistant turns so a failed output never poisons the next turn
                if (msg.role == "assistant" && detectAndTrimRepetitionLoop(activeText).second) continue
                val clipped = activeText.trim().take(perTurnCap)
                val cost = clipped.length + 24
                if (usedHistoryChars + cost > remainingForHistory) break
                fittedHistory.add(msg.copy(content = clipped))
                usedHistoryChars += cost
            }
            fittedHistory.reverse()

            if (trimmedSystem.isBlank() && fittedHistory.isEmpty()) {
                return trimmedPrompt
            }

            return buildString {
                if (trimmedSystem.isNotBlank()) {
                    appendLine("Instruction: $trimmedSystem")
                    appendLine()
                }
                if (fittedHistory.isNotEmpty()) {
                    appendLine("Conversation so far:")
                    fittedHistory.forEach { msg ->
                        val roleLabel = if (msg.role == "assistant") "Assistant" else "User"
                        appendLine("$roleLabel: ${msg.content}")
                    }
                    appendLine()
                    append("User: ")
                }
                append(trimmedPrompt)
            }
        }

        internal fun sanitizeEscapedModelOutput(raw: String): String {
            if (!raw.contains("\\n")) return raw
            val hasEscapedStructure = raw.contains("\\n```") ||
                raw.contains("```\\n") ||
                raw.contains(">\\n<") ||
                raw.contains("\\n\\n") ||
                (raw.count { it == '\n' } <= 1 && Regex("\\\\n").findAll(raw).count() >= 3)
            if (!hasEscapedStructure) return raw
            return raw
                .replace("\\r\\n", "\n")
                .replace("\\n", "\n")
                .replace("\\t", "  ")
                .replace("\\\"", "\"")
        }

        internal fun extractCleanPrefixBeforeStop(
            rawText: String,
            isStreamingChunk: Boolean = false
        ): StopMarkerScanResult {
            if (rawText.isEmpty()) return StopMarkerScanResult("", hitStopMarker = false)
            val normalizedText = sanitizeEscapedModelOutput(rawText)

            var cutIdx = -1
            for (marker in HARD_STOP_MARKERS) {
                val idx = normalizedText.indexOf(marker, ignoreCase = true)
                if (idx >= 0 && (cutIdx == -1 || idx < cutIdx)) {
                    cutIdx = idx
                }
            }

            for (marker in PROSE_TURN_MARKERS) {
                var searchFrom = 0
                while (true) {
                    val idx = normalizedText.indexOf(marker, startIndex = searchFrom, ignoreCase = true)
                    if (idx < 0) break
                    val prefixBefore = normalizedText.substring(0, idx)
                    val insideCodeFence = Regex("```").findAll(prefixBefore).count() % 2 == 1
                    if (!insideCodeFence && (cutIdx == -1 || idx < cutIdx)) {
                        cutIdx = idx
                        break
                    }
                    searchFrom = idx + marker.length
                }
            }

            if (cutIdx >= 0) {
                val cleaned = stripLeadingAssistantEcho(normalizedText.substring(0, cutIdx).trimEnd())
                val (deduped, hitLoop) = detectAndTrimRepetitionLoop(cleaned)
                return StopMarkerScanResult(
                    cleanText = deduped,
                    hitStopMarker = true,
                    hitRepetitionLoop = hitLoop
                )
            }

            var displayText = stripLeadingAssistantEcho(normalizedText)
            val (loopTrimmed, hitLoop) = detectAndTrimRepetitionLoop(displayText)
            if (hitLoop) {
                return StopMarkerScanResult(
                    cleanText = if (isStreamingChunk) loopTrimmed else loopTrimmed.trim(),
                    hitStopMarker = false,
                    hitRepetitionLoop = true
                )
            }

            if (isStreamingChunk) {
                val tailWindowStart = (displayText.length - 22).coerceAtLeast(0)
                val tail = displayText.substring(tailWindowStart)
                for (guard in STREAM_PARTIAL_PREFIX_GUARDS) {
                    val lastPos = tail.lastIndexOf(guard, ignoreCase = true)
                    if (lastPos >= 0) {
                        val candidateEnd = tail.substring(lastPos)
                        if (candidateEnd.none { it == '>' || it == ':' }) {
                            displayText = displayText.substring(0, tailWindowStart + lastPos)
                            break
                        }
                    }
                }
            }

            return StopMarkerScanResult(
                cleanText = if (isStreamingChunk) displayText else displayText.trim(),
                hitStopMarker = false,
                hitRepetitionLoop = false
            )
        }

        /**
         * Detects small-model token/line repetition loops (e.g. `console;\nconsole;`, alternating
         * 2-line JS loops, `ThisThisThisThis`, or empty triple-backtick fence spam) and trims the
         * output cleanly right before the loop starts.
         */
        internal fun detectAndTrimRepetitionLoop(text: String): Pair<String, Boolean> {
            if (text.length < 12) return text to false

            // 1. Empty code-fence spam: 3+ backtick fence markers with nothing meaningful between them
            val emptyFenceSpam = Regex("""```[A-Za-z0-9_+-]*\s*```\s*```""").find(text)
            if (emptyFenceSpam != null) {
                return text.substring(0, emptyFenceSpam.range.first).trimEnd() to true
            }

            // 2. Repeated inline token/fragment spam at the tail (e.g. "ThisThisThisThis" or "console; console; console; console;")
            val tailWindow = text.takeLast(320)
            val inlineRepeatMatch = Regex("""(.{3,48}?)\1{3,}""").find(tailWindow)
            if (inlineRepeatMatch != null) {
                val unit = inlineRepeatMatch.groupValues[1]
                val trimmedUnit = unit.trim().lowercase()
                // Ignore harmless horizontal dividers, indentation, or valid repeated empty HTML cells
                val isHarmlessDivider = unit.all { it == ' ' || it == '\t' || it == '-' || it == '=' || it == '_' || it == '*' || it == '#' } ||
                    trimmedUnit in setOf("<td></td>", "<th></th>", "<br>", "<br/>", "<br />", "<div></div>")
                if (!isHarmlessDivider) {
                    val absoluteStart = (text.length - tailWindow.length) + inlineRepeatMatch.range.first
                    return text.substring(0, absoluteStart + unit.length).trimEnd() to true
                }
            }

            // 3. Repeated identical lines or alternating 2-line / 3-line / 4-line cycles (e.g. Gemma 3 1B "console;" loops)
            val lines = text.lines()
            val nonBlankIndices = lines.indices.filter { lines[it].trim().isNotEmpty() }
            if (nonBlankIndices.size >= 5) {
                val normLines = nonBlankIndices.map { lines[it].trim().replace(Regex("\\s+"), " ") }

                // 3a. 4+ consecutive identical non-trivial lines (ignoring single closing braces/brackets)
                val lastNorm = normLines.last()
                val isStructuralCloser = lastNorm in setOf("}", "};", "]", "],", ")", ");", "</div>", "</tr>", "</td>", "</li>")
                if (!isStructuralCloser && lastNorm.length >= 2) {
                    var sameCount = 1
                    var k = normLines.lastIndex - 1
                    while (k >= 0 && normLines[k] == lastNorm) {
                        sameCount++
                        k--
                    }
                    if (sameCount >= 4) {
                        val firstRepeatLineIdx = nonBlankIndices[k + 1]
                        return lines.take(firstRepeatLineIdx + 1).joinToString("\n").trimEnd() to true
                    }
                }

                // 3b. Period-2, period-3, or period-4 repeating line cycles (e.g. A, B, A, B, A, B)
                for (period in 2..4) {
                    val needed = period * 3
                    if (normLines.size >= needed) {
                        val tailSlice = normLines.takeLast(needed)
                        val block0 = tailSlice.subList(0, period)
                        val block1 = tailSlice.subList(period, period * 2)
                        val block2 = tailSlice.subList(period * 2, period * 3)
                        if (block0 == block1 && block1 == block2) {
                            val cutAtNonBlankPos = normLines.size - (period * 2)
                            val cutLineIdx = nonBlankIndices[cutAtNonBlankPos]
                            return lines.take(cutLineIdx).joinToString("\n").trimEnd() to true
                        }
                    }
                }

                // 3c. Alternating near-duplicate cycle (e.g. input1/console;/input2/console;/input1/console;)
                if (normLines.size >= 8) {
                    val recent8 = normLines.takeLast(8)
                    val uniqueCount = recent8.toSet().size
                    if (uniqueCount <= 3) {
                        val mostCommonCount = recent8.groupingBy { it }.eachCount().values.maxOrNull() ?: 0
                        if (mostCommonCount >= 4) {
                            val cutLineIdx = nonBlankIndices[normLines.size - 6]
                            return lines.take(cutLineIdx).joinToString("\n").trimEnd() to true
                        }
                    }
                }
            }

            return text to false
        }

        private fun stripLeadingAssistantEcho(text: String): String {
            return text.replaceFirst(Regex("^\\s*(Assistant|Model):\\s+", RegexOption.IGNORE_CASE), "")
        }

        internal fun looksTruncatedMidReply(text: String): Boolean {
            val trimmed = text.trimEnd()
            if (trimmed.isEmpty()) return false
            val fenceCount = Regex("```").findAll(trimmed).count()
            if (fenceCount % 2 == 1) return true
            val lower = trimmed.lowercase()
            if ((lower.contains("<html") && !lower.contains("</html>")) ||
                (lower.contains("<script") && !lower.contains("</script>")) ||
                (lower.contains("<style") && !lower.contains("</style>"))
            ) {
                return true
            }
            val lastChar = trimmed.last()
            return lastChar == ',' || lastChar == ';' || lastChar == '('
        }
    }
}
