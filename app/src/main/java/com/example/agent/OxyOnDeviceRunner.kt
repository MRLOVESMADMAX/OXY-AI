package com.example.agent

import android.app.ActivityManager
import android.content.Context
import android.os.Build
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "OxyOnDeviceRunner"
private const val GPU_GUARD_PREFS = "oxy_gpu_accel_guard"

data class OnDeviceGenerationResult(
    val text: String,
    val truncatedLikely: Boolean,
    val loadedBudgetTokens: Int,
    val turnId: String = "",
    val completedSingleTurn: Boolean = true,
    val hitRepetitionLoop: Boolean = false,
    val backendLabel: String = "CPU",
    val decodedTokens: Int = 0,
    val decodeElapsedMs: Long = 0L,
    val reasoningTrace: String = ""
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
    private val isGenerationRunning = AtomicBoolean(false)

    @Volatile
    private var pendingShutdownAfterGeneration = false

    @Volatile
    private var pendingSwitchModelPath: String? = null

    private var loadedModelPath: String? = null
    private var loadedRequestedTokens: Int = -1
    private var loadedActualBudget: Int = 1280
    private var loadedBackendLabel: String = "CPU"

    private var llmInference: LlmInference? = null
    private var liteRtEngine: LiteRtEngine? = null

    @Volatile
    private var pendingMediaPipeDoneLatch: CountDownLatch? = null

    @Volatile
    private var mediaPipeEngineWedged: Boolean = false

    val currentBackendLabel: String
        get() = loadedBackendLabel

    val isEngineWarm: Boolean
        get() = llmInference != null || liteRtEngine != null

    fun isModelFileReady(modelPath: String): Boolean {
        if (modelPath.isBlank()) return false
        val file = File(modelPath)
        return file.exists() && file.isFile && file.length() > 64L * 1024L &&
            file.extension.lowercase() in SUPPORTED_EXTENSIONS
    }

    /**
     * Pre-warms the native LiteRT-LM or MediaPipe GPU/CPU engine in the background so the first
     * chat prompt or remote OXY API request streams immediately at 15+ tok/s with zero cold-load stall.
     */
    suspend fun warmUpModel(
        modelPath: String,
        contextLength: Int,
        turboSpeedMode: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanPath = modelPath.trim()
        val file = File(cleanPath)
        if (!isModelFileReady(cleanPath)) {
            return@withContext Result.failure(MissingOfflineModelException("Offline model file is not ready."))
        }
        engineMutex.withLock {
            runCatching {
                val targetBudget = computeRamSafeBudgetCap(contextLength, file.name, turboSpeedMode)
                if (file.extension.equals("litertlm", ignoreCase = true)) {
                    getOrCreateLiteRtEngine(modelFile = file, requestedMaxTokens = targetBudget)
                } else {
                    getOrCreateMediaPipeEngine(modelFile = file, requestedMaxTokens = targetBudget)
                }
                "$loadedBackendLabel • $loadedActualBudget KV"
            }
        }
    }

    suspend fun generateReplyStream(
        modelPath: String,
        systemInstruction: String,
        recentHistory: List<ChatMessage>,
        userPrompt: String,
        contextLength: Int,
        temperature: Float,
        topK: Int = 40,
        topP: Float = 0.90f,
        turboSpeedMode: Boolean = true,
        deepThinkEnabled: Boolean = false,
        isShortConversationalTurn: Boolean = false,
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

        val effectiveSystemInstruction = applySystemPromptControls(
            systemInstruction = systemInstruction,
            modelFileName = modelFile.name,
            deepThinkEnabled = deepThinkEnabled
        )
        val effectiveUserPrompt = applyModelPromptControls(
            userPrompt = userPrompt,
            modelFileName = modelFile.name,
            deepThinkEnabled = deepThinkEnabled
        )
        val turnGuard = SingleTurnResponseGuard(turnId)

        engineMutex.withLock {
            pendingShutdownAfterGeneration = false
            pendingSwitchModelPath = null
            isGenerationRunning.set(true)
            try {
                if (ext == "litertlm") {
                    runLiteRtLmGenerationLocked(
                        modelFile = modelFile,
                        systemInstruction = effectiveSystemInstruction,
                        recentHistory = recentHistory,
                        userPrompt = effectiveUserPrompt,
                        contextLength = contextLength,
                        temperature = temperature,
                        topK = topK,
                        topP = topP,
                        turboSpeedMode = turboSpeedMode,
                        deepThinkEnabled = deepThinkEnabled,
                        isShortConversationalTurn = isShortConversationalTurn,
                        turnGuard = turnGuard,
                        onWarmupStatus = onWarmupStatus,
                        onTokenDelta = onTokenDelta
                    )
                } else {
                    runMediaPipeTaskGenerationLocked(
                        modelFile = modelFile,
                        systemInstruction = effectiveSystemInstruction,
                        recentHistory = recentHistory,
                        userPrompt = effectiveUserPrompt,
                        contextLength = contextLength,
                        temperature = temperature,
                        topK = topK,
                        topP = topP,
                        turboSpeedMode = turboSpeedMode,
                        deepThinkEnabled = deepThinkEnabled,
                        isShortConversationalTurn = isShortConversationalTurn,
                        turnGuard = turnGuard,
                        onWarmupStatus = onWarmupStatus,
                        onTokenDelta = onTokenDelta
                    )
                }
            } finally {
                isGenerationRunning.set(false)
                val deferredSwitch = pendingSwitchModelPath
                if (pendingShutdownAfterGeneration ||
                    (deferredSwitch != null && loadedModelPath != null && loadedModelPath != deferredSwitch)
                ) {
                    pendingShutdownAfterGeneration = false
                    pendingSwitchModelPath = null
                    closeAllLoadedEnginesLocked()
                    loadedModelPath = null
                    loadedRequestedTokens = -1
                    loadedActualBudget = 1280
                }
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
        topK: Int,
        topP: Float,
        turboSpeedMode: Boolean,
        deepThinkEnabled: Boolean,
        isShortConversationalTurn: Boolean,
        turnGuard: SingleTurnResponseGuard,
        onWarmupStatus: suspend (String) -> Unit,
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): OnDeviceGenerationResult {
        val targetBudget = computeRamSafeBudgetCap(contextLength, modelFile.name, turboSpeedMode)
        val needsColdLoad = liteRtEngine == null ||
            loadedModelPath != modelFile.absolutePath ||
            loadedRequestedTokens != targetBudget

        if (needsColdLoad) {
            onWarmupStatus("Loading ${modelFile.name} (LiteRT-LM GPU/CPU)…")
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

        val minTemp = minSafeTemperatureForModel(modelFile.name)
        val samplerConfig = SamplerConfig(
            topK = topK.coerceIn(8, 64),
            topP = topP.coerceIn(0.60f, 0.98f).toDouble(),
            temperature = temperature.coerceIn(minTemp, 1.4f).toDouble()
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
        var firstDecodeMs = 0L
        var lastDecodeMs = 0L
        var decodedChunkCount = 0

        try {
            try {
                conversation.sendMessageAsync(userPrompt.trim()).collect { chunk ->
                    if (!callerContext.isActive || turnGuard.isCompleted() || stoppedAtTurnBoundary.get()) {
                        return@collect
                    }
                    val piece = chunk.toString()
                    val now = System.currentTimeMillis()
                    if (piece.isNotEmpty()) {
                        if (firstDecodeMs == 0L) firstDecodeMs = now
                        lastDecodeMs = now
                        decodedChunkCount++
                        accumulated.append(piece)
                    }
                    // Fast O(1) tail stop-marker check on every token; full regex/loop scan + Compose push
                    // throttled to 150ms in Turbo mode so UI recomposition never competes with GPU/CPU decode.
                    val pushIntervalMs = if (turboSpeedMode) 150L else 120L
                    val hitTailStop = hasHardStopInTail(accumulated)
                    if (hitTailStop || now - lastPushMs >= pushIntervalMs) {
                        val rawSnapshot = accumulated.toString()
                        val scanned = extractCleanPrefixBeforeStop(
                            rawText = rawSnapshot,
                            isStreamingChunk = !hitTailStop
                        )
                        val decodeElapsedSoFar = if (firstDecodeMs > 0L) (now - firstDecodeMs).coerceAtLeast(0L) else 0L
                        val hitEarlyGuard = shouldStopStreamingEarly(
                            rawAccumulated = rawSnapshot,
                            cleanText = scanned.cleanText,
                            isShortTurn = isShortConversationalTurn,
                            deepThinkEnabled = deepThinkEnabled,
                            decodeElapsedMs = decodeElapsedSoFar
                        )
                        if (scanned.hitStopMarker || scanned.hitRepetitionLoop || hitEarlyGuard) {
                            if (scanned.hitRepetitionLoop) {
                                stoppedAtRepetitionLoop.set(true)
                            }
                            stoppedAtTurnBoundary.set(true)
                            turnGuard.tryMarkCompleted()
                            runCatching { conversation.cancelProcess() }
                            return@collect
                        }
                        if (!turnGuard.isCompleted()) {
                            onTokenDelta(scanned.cleanText)
                            lastPushMs = now
                        }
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

            val decodeMs = if (firstDecodeMs > 0L) (lastDecodeMs - firstDecodeMs).coerceAtLeast(150L) else 0L
            val realTokens = maxOf(decodedChunkCount, (finalStr.length / 3.2f).toInt().coerceAtLeast(if (finalStr.isNotEmpty()) 1 else 0))
            val extractedThought = if (deepThinkEnabled) extractReasoningTrace(accumulated.toString()) else ""

            return OnDeviceGenerationResult(
                text = finalStr,
                truncatedLikely = truncated,
                loadedBudgetTokens = actualBudget,
                turnId = turnGuard.turnId,
                completedSingleTurn = true,
                hitRepetitionLoop = hitLoop,
                backendLabel = loadedBackendLabel,
                decodedTokens = realTokens,
                decodeElapsedMs = decodeMs,
                reasoningTrace = extractedThought
            )
        } finally {
            runCatching { conversation.close() }
        }
    }

    private suspend fun awaitPendingMediaPipeDoneLocked(
        maxWaitMs: Long,
        onWarmupStatus: suspend (String) -> Unit
    ): Boolean {
        val latch = pendingMediaPipeDoneLatch ?: return true
        if (latch.count == 0L) {
            pendingMediaPipeDoneLatch = null
            mediaPipeEngineWedged = false
            return true
        }
        onWarmupStatus("Finishing previous turn…")
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (latch.count > 0L && System.currentTimeMillis() < deadline) {
            currentCoroutineContext().ensureActive()
            val remaining = (deadline - System.currentTimeMillis()).coerceIn(1L, 150L)
            latch.await(remaining, TimeUnit.MILLISECONDS)
        }
        return if (latch.count == 0L) {
            if (pendingMediaPipeDoneLatch === latch) {
                pendingMediaPipeDoneLatch = null
            }
            mediaPipeEngineWedged = false
            true
        } else {
            mediaPipeEngineWedged = true
            false
        }
    }

    private suspend fun runMediaPipeTaskGenerationLocked(
        modelFile: File,
        systemInstruction: String,
        recentHistory: List<ChatMessage>,
        userPrompt: String,
        contextLength: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        turboSpeedMode: Boolean,
        deepThinkEnabled: Boolean,
        isShortConversationalTurn: Boolean,
        turnGuard: SingleTurnResponseGuard,
        onWarmupStatus: suspend (String) -> Unit,
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): OnDeviceGenerationResult {
        val settled = awaitPendingMediaPipeDoneLocked(maxWaitMs = 10_000L, onWarmupStatus = onWarmupStatus)
        if (!settled || mediaPipeEngineWedged) {
            Log.w(TAG, "Previous MediaPipe turn did not emit done=true in time; resetting engine cleanly")
            onWarmupStatus("Refreshing local engine…")
            detachAndResetMediaPipeEngineLocked()
        }

        return try {
            executeMediaPipeSingleAttemptLocked(
                modelFile = modelFile,
                systemInstruction = systemInstruction,
                recentHistory = recentHistory,
                userPrompt = userPrompt,
                contextLength = contextLength,
                temperature = temperature,
                topK = topK,
                topP = topP,
                turboSpeedMode = turboSpeedMode,
                deepThinkEnabled = deepThinkEnabled,
                isShortConversationalTurn = isShortConversationalTurn,
                turnGuard = turnGuard,
                onWarmupStatus = onWarmupStatus,
                onTokenDelta = onTokenDelta
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            if (!isPreviousInvocationBusyError(e)) throw e
            // MediaPipe native LlmInference can stay wedged in is_processing_=true after an early cancel.
            // Safely detach the wedged engine, recreate a fresh instance, and retry ONCE seamlessly.
            Log.w(TAG, "MediaPipe reported busy previous invocation (${e.message}); refreshing engine and retrying once")
            awaitPendingMediaPipeDoneLocked(maxWaitMs = 3_000L, onWarmupStatus = onWarmupStatus)
            onWarmupStatus("Refreshing local engine…")
            detachAndResetMediaPipeEngineLocked()
            val retryGuard = SingleTurnResponseGuard("${turnGuard.turnId}_mp_recover")
            executeMediaPipeSingleAttemptLocked(
                modelFile = modelFile,
                systemInstruction = systemInstruction,
                recentHistory = recentHistory,
                userPrompt = userPrompt,
                contextLength = contextLength,
                temperature = temperature,
                topK = topK,
                topP = topP,
                turboSpeedMode = turboSpeedMode,
                deepThinkEnabled = deepThinkEnabled,
                isShortConversationalTurn = isShortConversationalTurn,
                turnGuard = retryGuard,
                onWarmupStatus = onWarmupStatus,
                onTokenDelta = onTokenDelta
            )
        }
    }

    private suspend fun executeMediaPipeSingleAttemptLocked(
        modelFile: File,
        systemInstruction: String,
        recentHistory: List<ChatMessage>,
        userPrompt: String,
        contextLength: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        turboSpeedMode: Boolean,
        deepThinkEnabled: Boolean,
        isShortConversationalTurn: Boolean,
        turnGuard: SingleTurnResponseGuard,
        onWarmupStatus: suspend (String) -> Unit,
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): OnDeviceGenerationResult {
        val targetBudget = computeRamSafeBudgetCap(contextLength, modelFile.name, turboSpeedMode)
        val needsColdLoad = llmInference == null ||
            loadedModelPath != modelFile.absolutePath ||
            loadedRequestedTokens != targetBudget

        if (needsColdLoad) {
            onWarmupStatus("Loading ${modelFile.name} (GPU/CPU)…")
        }

        val engine = getOrCreateMediaPipeEngine(
            modelFile = modelFile,
            requestedMaxTokens = targetBudget
        )
        val actualBudget = loadedActualBudget.coerceAtLeast(1024)
        if (needsColdLoad) {
            onWarmupStatus("Model active ($actualBudget KV • $loadedBackendLabel)")
        }

        val minTemp = minSafeTemperatureForModel(modelFile.name)
        val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTemperature(temperature.coerceIn(minTemp, 1.4f))
            .setTopK(topK.coerceIn(8, 64))
            .setTopP(topP.coerceIn(0.60f, 0.98f))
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
        val doneLatch = CountDownLatch(1)
        val job = currentCoroutineContext()[Job]
        val callerContext = currentCoroutineContext()
        val lastNativePushMs = AtomicLong(0L)
        val firstDecodeMs = AtomicLong(0L)
        val lastDecodeMs = AtomicLong(0L)
        val decodedChunkCount = AtomicInteger(0)
        val lastEmittedLength = AtomicInteger(-1)
        val deltaChannel = Channel<String>(Channel.CONFLATED)
        val boundaryCancelSignal = Channel<Unit>(Channel.CONFLATED)

        val future = try {
            session.addQueryChunk(formattedPrompt)
            pendingMediaPipeDoneLatch = doneLatch
            session.generateResponseAsync { partialResult, done ->
                // CRITICAL: Always count down doneLatch BEFORE any early return so the next turn
                // knows MediaPipe's native is_processing_ flag has been released.
                if (done) {
                    doneLatch.countDown()
                }
                if (!callerContext.isActive || turnGuard.isCompleted()) return@generateResponseAsync
                val now = System.currentTimeMillis()
                if (!partialResult.isNullOrEmpty()) {
                    firstDecodeMs.compareAndSet(0L, now)
                    lastDecodeMs.set(now)
                    decodedChunkCount.incrementAndGet()
                    accumulated.append(partialResult)
                }

                // FAST PATH on MediaPipe native C++ worker thread:
                // Never run regexes or O(N^2) loop scanners on every token here!
                // Only O(1) tail hard-stop check + throttled raw snapshot handoff to collector coroutine.
                val hitHardTailStop = hasHardStopInTail(accumulated)
                if (hitHardTailStop && stoppedAtTurnBoundary.compareAndSet(false, true)) {
                    turnGuard.tryMarkCompleted()
                    boundaryCancelSignal.trySend(Unit)
                }

                val nativePushMs = if (turboSpeedMode) 145L else 120L
                val prevPush = lastNativePushMs.get()
                if (done || hitHardTailStop || now - prevPush >= nativePushMs) {
                    lastNativePushMs.set(now)
                    deltaChannel.trySend(accumulated.toString())
                }
                if (done) {
                    turnGuard.tryMarkCompleted()
                }
            }
        } catch (t: Throwable) {
            if (pendingMediaPipeDoneLatch === doneLatch) {
                pendingMediaPipeDoneLatch = null
            }
            doneLatch.countDown()
            deltaChannel.close()
            boundaryCancelSignal.close()
            runCatching { session.close() }
            throw t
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
                    for (rawSnapshot in deltaChannel) {
                        val waitMs = 130L - (System.currentTimeMillis() - lastPushMs)
                        if (waitMs > 0L) {
                            delay(waitMs)
                        }
                        var latestRaw = rawSnapshot
                        while (true) {
                            latestRaw = deltaChannel.tryReceive().getOrNull() ?: break
                        }
                        // Run regex stop-marker & repetition-loop checks off the native decode thread
                        val scanned = extractCleanPrefixBeforeStop(
                            rawText = latestRaw,
                            isStreamingChunk = true
                        )
                        val decodeStart = firstDecodeMs.get()
                        val decodeElapsedSoFar = if (decodeStart > 0L) (System.currentTimeMillis() - decodeStart).coerceAtLeast(0L) else 0L
                        val hitEarlyGuard = shouldStopStreamingEarly(
                            rawAccumulated = latestRaw,
                            cleanText = scanned.cleanText,
                            isShortTurn = isShortConversationalTurn,
                            deepThinkEnabled = deepThinkEnabled,
                            decodeElapsedMs = decodeElapsedSoFar
                        )
                        if (scanned.hitStopMarker || scanned.hitRepetitionLoop || hitEarlyGuard) {
                            if (scanned.hitRepetitionLoop) {
                                stoppedAtRepetitionLoop.set(true)
                            }
                            if (stoppedAtTurnBoundary.compareAndSet(false, true)) {
                                turnGuard.tryMarkCompleted()
                                boundaryCancelSignal.trySend(Unit)
                            }
                        }
                        val cleanSnapshot = scanned.cleanText
                        if (callerContext.isActive && cleanSnapshot.length != lastEmittedLength.get()) {
                            lastEmittedLength.set(cleanSnapshot.length)
                            onTokenDelta(cleanSnapshot)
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

            val decodeStart = firstDecodeMs.get()
            val decodeMs = if (decodeStart > 0L) (lastDecodeMs.get() - decodeStart).coerceAtLeast(150L) else 0L
            val realTokens = maxOf(decodedChunkCount.get(), (finalStr.length / 3.2f).toInt().coerceAtLeast(if (finalStr.isNotEmpty()) 1 else 0))
            val extractedThought = if (deepThinkEnabled) extractReasoningTrace(bestRaw) else ""

            return OnDeviceGenerationResult(
                text = finalStr,
                truncatedLikely = truncated,
                loadedBudgetTokens = actualBudget,
                turnId = turnGuard.turnId,
                completedSingleTurn = true,
                hitRepetitionLoop = hitLoop,
                backendLabel = loadedBackendLabel,
                decodedTokens = realTokens,
                decodeElapsedMs = decodeMs,
                reasoningTrace = extractedThought
            )
        } finally {
            cancelHandle?.dispose()
            deltaChannel.close()
            boundaryCancelSignal.close()
            if (cancelledExternally.get() || stoppedAtTurnBoundary.get()) {
                runCatching { session.cancelGenerateResponseAsync() }
            }
            // Wait for MediaPipe's native progress callback to emit done=true so the engine's
            // internal is_processing_ flag resets BEFORE the next turn can start.
            runCatching { doneLatch.await(8, TimeUnit.SECONDS) }
            if (!future.isDone) {
                runCatching { future.get(2_000, TimeUnit.MILLISECONDS) }
            }
            if (doneLatch.count == 0L && future.isDone) {
                if (pendingMediaPipeDoneLatch === doneLatch) {
                    pendingMediaPipeDoneLatch = null
                }
                mediaPipeEngineWedged = false
                runCatching { session.close() }
            } else {
                // CRITICAL: Never close a MediaPipe C++ session while its native worker thread
                // is still decoding — mark engine wedged so the next turn refreshes cleanly,
                // and let a daemon thread close the dangling session once done=true arrives.
                mediaPipeEngineWedged = true
                val danglingSession = session
                val danglingFuture = future
                val danglingLatch = doneLatch
                Thread({
                    runCatching { danglingLatch.await(30, TimeUnit.SECONDS) }
                    runCatching { danglingFuture.get(10, TimeUnit.SECONDS) }
                    if (danglingLatch.count == 0L && danglingFuture.isDone) {
                        if (pendingMediaPipeDoneLatch === danglingLatch) {
                            pendingMediaPipeDoneLatch = null
                            mediaPipeEngineWedged = false
                        }
                        runCatching { danglingSession.close() }
                    }
                }, "oxy-mp-session-cleanup").apply {
                    isDaemon = true
                    start()
                }
            }
        }
    }

    private fun computeRamSafeBudgetCap(
        requestedContextLength: Int,
        modelFileName: String = "",
        turboSpeedMode: Boolean = true
    ): Int {
        val clamped = requestedContextLength.coerceIn(1024, 16384)
        val embeddedKvCap = parseEmbeddedKvCap(modelFileName)
        val ramCap = runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val info = ActivityManager.MemoryInfo()
                am.getMemoryInfo(info)
                val totalGb = info.totalMem / (1024.0 * 1024.0 * 1024.0)
                val availGb = info.availMem / (1024.0 * 1024.0 * 1024.0)
                when {
                    info.lowMemory || availGb < 1.1 || totalGb < 5.5 -> 2048
                    availGb < 1.8 || totalGb < 7.5 -> 4096
                    else -> 8192
                }
            } else {
                4096
            }
        }.getOrDefault(4096)
        // In Turbo Speed Mode, keep 3072 KV tokens on >=6GB phones (2048 on <=5.5GB) so full
        // single-file HTML/CSS/JS apps finish cleanly in one pass without truncating mid-style or mid-script.
        val turboCap = when {
            !turboSpeedMode -> clamped
            clamped <= 4096 && ramCap <= 2048 -> 2048
            clamped <= 4096 -> 3072
            else -> clamped
        }
        val baseCap = minOf(clamped, ramCap, turboCap)
        return if (embeddedKvCap != null) minOf(baseCap, embeddedKvCap) else baseCap
    }

    private fun shouldAttemptGpuBackend(engineKey: String): Boolean {
        if (isLikelyEmulator()) return false
        val hasGl31 = runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            (am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0) >= 0x30001
        }.getOrDefault(false)
        if (!hasGl31) return false

        val prefs = runCatching {
            appContext.getSharedPreferences(GPU_GUARD_PREFS, Context.MODE_PRIVATE)
        }.getOrNull() ?: return false

        val blacklistKey = "gpu_blacklisted_$engineKey"
        val inProgressKey = "gpu_in_progress_$engineKey"
        if (prefs.getBoolean(blacklistKey, false)) return false
        // If a previous GPU init triggered a native SIGABRT crash, auto-blacklist GPU on this device!
        if (prefs.getBoolean(inProgressKey, false)) {
            Log.w(TAG, "Previous GPU init crashed natively for $engineKey — switching permanently to safe CPU")
            prefs.edit()
                .putBoolean(inProgressKey, false)
                .putBoolean(blacklistKey, true)
                .commit()
            return false
        }
        return true
    }

    private fun markGpuProbeStart(engineKey: String) {
        runCatching {
            appContext.getSharedPreferences(GPU_GUARD_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean("gpu_in_progress_$engineKey", true)
                .commit()
        }
    }

    private fun markGpuProbeFinished(engineKey: String, succeeded: Boolean) {
        runCatching {
            appContext.getSharedPreferences(GPU_GUARD_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean("gpu_in_progress_$engineKey", false)
                .putBoolean("gpu_verified_$engineKey", succeeded)
                .commit()
        }
    }

    private fun isLikelyEmulator(): Boolean {
        val fp = Build.FINGERPRINT.orEmpty().lowercase()
        val model = Build.MODEL.orEmpty().lowercase()
        val hw = Build.HARDWARE.orEmpty().lowercase()
        val product = Build.PRODUCT.orEmpty().lowercase()
        return fp.startsWith("generic") || fp.contains("emulator") ||
            model.contains("emulator") || model.contains("android sdk built for") ||
            hw.contains("goldfish") || hw.contains("ranchu") ||
            product.contains("sdk_gphone") || product.contains("emulator")
    }

    private fun detachAndResetMediaPipeEngineLocked() {
        val staleEngine = llmInference
        val staleLatch = pendingMediaPipeDoneLatch
        llmInference = null
        pendingMediaPipeDoneLatch = null
        mediaPipeEngineWedged = false
        if (loadedModelPath != null && liteRtEngine == null) {
            loadedModelPath = null
            loadedRequestedTokens = -1
        }
        if (staleEngine != null) {
            if (staleLatch == null || staleLatch.count == 0L) {
                runCatching { staleEngine.close() }
            } else {
                // Never close native MediaPipe engine while an active C++ invocation is still running.
                Thread({
                    runCatching { staleLatch.await(30, TimeUnit.SECONDS) }
                    if (staleLatch.count == 0L) {
                        runCatching { staleEngine.close() }
                    }
                }, "oxy-mp-engine-cleanup").apply {
                    isDaemon = true
                    start()
                }
            }
        }
    }

    private fun closeAllLoadedEnginesLocked() {
        detachAndResetMediaPipeEngineLocked()
        runCatching { liteRtEngine?.close() }
        liteRtEngine = null
    }

    private fun getOrCreateLiteRtEngine(modelFile: File, requestedMaxTokens: Int): LiteRtEngine {
        val existing = liteRtEngine
        if (existing != null && loadedModelPath == modelFile.absolutePath && loadedRequestedTokens == requestedMaxTokens) {
            return existing
        }

        closeAllLoadedEnginesLocked()

        val candidateBudgets = listOf(requestedMaxTokens, 4096, 2048, 1280, 1024)
            .filter { it <= requestedMaxTokens }
            .distinct()
        val gpuCacheDir = runCatching {
            File(appContext.cacheDir, "litert_gpu_cache").apply { mkdirs() }.absolutePath
        }.getOrNull()

        val tryGpu = shouldAttemptGpuBackend("litert")
        val backendOrder = buildList {
            if (tryGpu) add(LiteRtBackend.GPU() to "GPU")
            add(LiteRtBackend.CPU() to "CPU")
        }
        var lastError: Throwable? = null

        for (budget in candidateBudgets) {
            for ((backend, label) in backendOrder) {
                val isGpu = label == "GPU"
                if (isGpu) markGpuProbeStart("litert")
                try {
                    val config = LiteRtEngineConfig(
                        modelPath = modelFile.absolutePath,
                        backend = backend,
                        maxNumTokens = budget,
                        cacheDir = gpuCacheDir
                    )
                    val created = LiteRtEngine(config)
                    created.initialize()
                    if (isGpu) markGpuProbeFinished("litert", succeeded = true)
                    liteRtEngine = created
                    loadedModelPath = modelFile.absolutePath
                    loadedRequestedTokens = requestedMaxTokens
                    loadedActualBudget = budget
                    loadedBackendLabel = label
                    Log.i(TAG, "Loaded LiteRT-LM ${modelFile.name} with maxTokens=$budget backend=$label")
                    return created
                } catch (t: Throwable) {
                    if (isGpu) markGpuProbeFinished("litert", succeeded = false)
                    lastError = t
                    Log.w(TAG, "LiteRT-LM init (maxTokens=$budget, backend=$label) failed: ${t.message}")
                }
            }
        }

        val detail = lastError?.localizedMessage ?: "Insufficient RAM or unsupported ABI"
        throw IllegalStateException(
            "Unable to load ${modelFile.name} ($detail). Close background apps or switch to a smaller Int4 model in Model Picker.",
            lastError
        )
    }

    private fun getOrCreateMediaPipeEngine(modelFile: File, requestedMaxTokens: Int): LlmInference {
        val existing = llmInference
        if (existing != null && loadedModelPath == modelFile.absolutePath && loadedRequestedTokens == requestedMaxTokens) {
            return existing
        }

        closeAllLoadedEnginesLocked()

        val candidateBudgets = listOf(requestedMaxTokens, 4096, 2048, 1280, 1024)
            .filter { it <= requestedMaxTokens }
            .distinct()
        val tryGpu = shouldAttemptGpuBackend("mediapipe")
        val backendOrder = buildList {
            if (tryGpu) add(LlmInference.Backend.GPU to "GPU")
            add(LlmInference.Backend.CPU to "CPU")
            add(LlmInference.Backend.DEFAULT to "Auto")
        }
        var lastError: Throwable? = null

        for (budget in candidateBudgets) {
            for ((backend, label) in backendOrder) {
                val isGpu = label == "GPU"
                if (isGpu) markGpuProbeStart("mediapipe")
                try {
                    val options = LlmInference.LlmInferenceOptions.builder()
                        .setModelPath(modelFile.absolutePath)
                        .setMaxTokens(budget)
                        .setPreferredBackend(backend)
                        .build()
                    val created = LlmInference.createFromOptions(appContext, options)
                    if (isGpu) markGpuProbeFinished("mediapipe", succeeded = true)
                    llmInference = created
                    loadedModelPath = modelFile.absolutePath
                    loadedRequestedTokens = requestedMaxTokens
                    loadedActualBudget = budget
                    loadedBackendLabel = label
                    Log.i(TAG, "Loaded ${modelFile.name} with maxTokens=$budget backend=$label")
                    return created
                } catch (t: Throwable) {
                    if (isGpu) markGpuProbeFinished("mediapipe", succeeded = false)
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
        val trimmed = newModelPath.trim()
        if (loadedModelPath == null || loadedModelPath == trimmed) return
        if (isGenerationRunning.get()) {
            // Defer native close until active generation exits engineMutex
            pendingSwitchModelPath = trimmed
            return
        }
        if (engineMutex.tryLock()) {
            try {
                if (loadedModelPath != null && loadedModelPath != trimmed) {
                    closeAllLoadedEnginesLocked()
                    loadedModelPath = null
                    loadedRequestedTokens = -1
                    loadedActualBudget = 1280
                }
            } finally {
                engineMutex.unlock()
            }
        } else {
            pendingSwitchModelPath = trimmed
        }
    }

    fun shutdown() {
        if (isGenerationRunning.get()) {
            // Never close native C++ engine concurrently with an active decode thread!
            pendingShutdownAfterGeneration = true
            return
        }
        if (engineMutex.tryLock()) {
            try {
                closeAllLoadedEnginesLocked()
                loadedModelPath = null
                loadedRequestedTokens = -1
                loadedActualBudget = 1280
            } finally {
                engineMutex.unlock()
            }
        } else {
            pendingShutdownAfterGeneration = true
        }
    }

    companion object {
        const val DEFAULT_TARGET_TPS = 15f
        private val SUPPORTED_EXTENSIONS = setOf("task", "litertlm", "bin")

        internal fun parseEmbeddedKvCap(modelFileName: String): Int? {
            if (modelFileName.isBlank()) return null
            val match = Regex("""ekv(\d{3,5})""", RegexOption.IGNORE_CASE).find(modelFileName) ?: return null
            return match.groupValues[1].toIntOrNull()?.coerceIn(1024, 16384)
        }

        internal fun hasHardStopInTail(text: CharSequence): Boolean {
            val len = text.length
            if (len < 6) return false
            val start = (len - 48).coerceAtLeast(0)
            val tail = text.subSequence(start, len).toString()
            for (marker in HARD_STOP_MARKERS) {
                if (tail.contains(marker, ignoreCase = true)) return true
            }
            return false
        }

        /**
         * Qwen3 models default to slow Thinking Mode (<think>...</think>), burning 100–300 seconds
         * of hidden reasoning tokens on simple prompts unless `/no_think` is appended.
         * Append `/no_think` automatically when Deep Think is OFF so Qwen3 1.7B streams immediately at 15+ tok/s.
         */
        internal fun applySystemPromptControls(
            systemInstruction: String,
            modelFileName: String,
            deepThinkEnabled: Boolean
        ): String {
            val trimmed = systemInstruction.trim()
            val isQwen3 = modelFileName.contains("qwen3", ignoreCase = true)
            if (isQwen3 && !deepThinkEnabled &&
                !trimmed.contains("/no_think", ignoreCase = true) &&
                !trimmed.contains("/think", ignoreCase = true)
            ) {
                return if (trimmed.isEmpty()) "/no_think" else "$trimmed\n/no_think"
            }
            return trimmed
        }

        internal fun applyModelPromptControls(
            userPrompt: String,
            modelFileName: String,
            deepThinkEnabled: Boolean
        ): String {
            val trimmed = userPrompt.trim()
            if (trimmed.isEmpty()) return trimmed
            val isQwen3 = modelFileName.contains("qwen3", ignoreCase = true)
            if (isQwen3 && !deepThinkEnabled &&
                !trimmed.contains("/no_think", ignoreCase = true) &&
                !trimmed.contains("/think", ignoreCase = true)
            ) {
                return "$trimmed /no_think"
            }
            return trimmed
        }

        /**
         * Prevents 1B–2B models from spending 1–2 minutes on simple greetings ("hello", "how are you")
         * or burning hidden `<think>` tokens when Deep Think is OFF.
         */
        internal fun shouldStopStreamingEarly(
            rawAccumulated: String,
            cleanText: String,
            isShortTurn: Boolean,
            deepThinkEnabled: Boolean,
            decodeElapsedMs: Long
        ): Boolean {
            val hasOpenThink = rawAccumulated.contains("<think>", ignoreCase = true) &&
                !rawAccumulated.contains("</think>", ignoreCase = true)
            if (hasOpenThink && !deepThinkEnabled) {
                if (isShortTurn && (rawAccumulated.length >= 240 || decodeElapsedMs >= 7_000L)) return true
                if (!isShortTurn && (rawAccumulated.length >= 900 || decodeElapsedMs >= 16_000L)) return true
                return false
            }
            if (!isShortTurn) return false
            val trimmed = cleanText.trim()
            if (trimmed.length < 18) return false
            val endsCleanSentence = trimmed.endsWith(".") || trimmed.endsWith("!") || trimmed.endsWith("?")
            if (trimmed.length >= 240) return true
            if (endsCleanSentence && trimmed.length >= 85) return true
            if (endsCleanSentence && decodeElapsedMs >= 6_500L) return true
            return false
        }

        internal fun isPoisonedRefusalAssistantTurn(text: String): Boolean {
            val lower = text.trim().lowercase()
            if (lower.isEmpty()) return false
            return lower == "okay. let's begin!" ||
                lower.contains("[verified fact]") ||
                lower.contains("the context provided does not include") ||
                lower.contains("provided context does not include") ||
                lower.contains("context provided does not contain")
        }

        /**
         * Model-family temperature floor:
         * - DeepSeek R1 Distill recommends >= 0.50f to avoid repetitive <think> loops.
         * - Gemma 3 / Gemma 4 benefit from >= 0.35f to avoid greedy loops.
         * - Qwen 2.5 / Qwen3 deliver sharpest coding & factual precision at 0.18f+.
         */
        internal fun minSafeTemperatureForModel(modelPathOrName: String): Float {
            return when {
                modelPathOrName.contains("deepseek", ignoreCase = true) -> 0.50f
                modelPathOrName.contains("gemma", ignoreCase = true) -> 0.35f
                else -> 0.18f
            }
        }

        internal fun isPreviousInvocationBusyError(throwable: Throwable?): Boolean {
            var cur = throwable
            while (cur != null) {
                val msg = cur.message.orEmpty()
                if (msg.contains("Previous invocation still processing", ignoreCase = true) ||
                    msg.contains("Wait for done=true", ignoreCase = true) ||
                    msg.contains("already processing", ignoreCase = true)
                ) {
                    return true
                }
                cur = cur.cause
            }
            return false
        }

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
            "<turn|>",
            "<|turn>user",
            "<|turn>system",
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
            "<turn|",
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
                // Skip corrupted/looped or poisoned-refusal assistant history so retries never inherit degenerate tokens
                if (msg.role == "assistant" && (detectAndTrimRepetitionLoop(clean).second || isPoisonedRefusalAssistantTurn(clean))) continue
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

            val systemMax = (inputBudgetChars * 0.28f).toInt().coerceIn(180, 1450)
            val trimmedSystem = preserveConstraintsInSystemTrim(systemInstruction.trim(), systemMax)

            val promptMax = (inputBudgetChars * 0.58f).toInt().coerceIn(360, 6000)
            val trimmedPrompt = userPrompt.trim().take(promptMax)

            val remainingForHistory = (inputBudgetChars - trimmedSystem.length - trimmedPrompt.length - 100)
                .coerceAtLeast(0)

            val fittedHistory = mutableListOf<ChatMessage>()
            var usedHistoryChars = 0
            val perTurnCap = (remainingForHistory / 2).coerceIn(200, 1000)

            for (msg in recentHistory.asReversed()) {
                val activeText = msg.activeBranch()?.content ?: msg.content
                if (activeText.isBlank()) continue
                // Skip corrupted/looped or poisoned-refusal assistant turns so a bad output never poisons the next turn
                if (msg.role == "assistant") {
                    if (detectAndTrimRepetitionLoop(activeText).second || isPoisonedRefusalAssistantTurn(activeText)) {
                        continue
                    }
                }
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
                    appendLine(trimmedSystem)
                    appendLine()
                }
                if (fittedHistory.isNotEmpty()) {
                    appendLine("Prior context:")
                    fittedHistory.forEach { msg ->
                        val roleLabel = if (msg.role == "assistant") "Earlier reply" else "Earlier question"
                        appendLine("- $roleLabel: ${msg.content}")
                    }
                    appendLine()
                    appendLine("Now answer the user's latest message:")
                }
                append(trimmedPrompt)
            }
        }

        internal fun preserveConstraintsInSystemTrim(system: String, maxChars: Int): String {
            if (system.length <= maxChars) return system
            val constraintTagIdx = system.indexOf("[CONSTRAINTS]")
            val hardConstraintIdx = system.indexOf("[HARD_CONSTRAINTS]")
            val anchorIdx = when {
                constraintTagIdx >= 0 -> constraintTagIdx
                hardConstraintIdx >= 0 -> hardConstraintIdx
                else -> -1
            }
            if (anchorIdx <= 0) return system.take(maxChars)
            val tailSection = system.substring(anchorIdx).take((maxChars * 0.45f).toInt().coerceAtLeast(120))
            val headBudget = (maxChars - tailSection.length - 1).coerceAtLeast(60)
            return system.take(headBudget).trimEnd() + "\n" + tailSection
        }

        internal fun sanitizeEscapedModelOutput(raw: String): String {
            if (!raw.contains("\\n")) return raw
            val realNewlineCount = raw.count { it == '\n' }
            val escapedNewlineCount = Regex("""\\n""").findAll(raw).count()
            // Only unescape when the output genuinely emitted JSON-escaped newlines instead of real
            // line breaks — never corrupt normal multi-line code that contains "\n" string literals!
            val hasFenceEscapeWithoutRealLines = realNewlineCount <= 2 &&
                (raw.contains("\\n```") || raw.contains("```\\n") || raw.contains(">\\n<"))
            val isWholeOutputEscaped = realNewlineCount <= 2 && escapedNewlineCount >= 3
            if (!hasFenceEscapeWithoutRealLines && !isWholeOutputEscaped) return raw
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
                val cleaned = formatReasoningModelOutput(
                    text = stripLeadingAssistantEcho(normalizedText.substring(0, cutIdx).trimEnd()),
                    isStreamingChunk = false
                )
                val (deduped, hitLoop) = detectAndTrimRepetitionLoop(cleaned)
                return StopMarkerScanResult(
                    cleanText = deduped,
                    hitStopMarker = true,
                    hitRepetitionLoop = hitLoop
                )
            }

            var displayText = formatReasoningModelOutput(
                text = stripLeadingAssistantEcho(normalizedText),
                isStreamingChunk = isStreamingChunk
            )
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
         * Cleans reasoning-model tags (`<think>...</think>` from DeepSeek R1 / Qwen3, or
         * `<|thought|>...<|thought|>` from Gemma 4) so users see crisp answers rather than raw XML tags.
         */
        internal fun formatReasoningModelOutput(text: String, isStreamingChunk: Boolean): String {
            if (!text.contains("<think>", ignoreCase = true) &&
                !text.contains("</think>", ignoreCase = true) &&
                !text.contains("<|thought|>", ignoreCase = true)
            ) {
                return text
            }
            // Strip Gemma 4 <|thought|>...<|thought|> blocks if a final answer follows
            var working = text
            val gemmaThoughtRegex = Regex("""<\|thought\|>[\s\S]*?<\|thought\|>\s*""", RegexOption.IGNORE_CASE)
            if (gemmaThoughtRegex.containsMatchIn(working)) {
                val after = working.replace(gemmaThoughtRegex, "").trim()
                if (after.isNotEmpty()) working = after
            }

            val closeIdx = working.indexOf("</think>", ignoreCase = true)
            if (closeIdx >= 0) {
                val afterThink = working.substring(closeIdx + "</think>".length).trimStart()
                if (afterThink.isNotEmpty()) {
                    return afterThink
                }
                // Empty <think>\n\n</think> prefix from Qwen3 /no_think while real answer hasn't arrived yet
                val inside = working.substring(0, closeIdx)
                    .replace(Regex("""<think>""", RegexOption.IGNORE_CASE), "")
                    .trim()
                return if (inside.isEmpty()) "" else inside
            }

            // Still inside <think> before </think> arrives (suppress empty <think>\n while Qwen3 /no_think finishes closing tag)
            val cleanedThought = working.replace(Regex("""<think>""", RegexOption.IGNORE_CASE), "").trimStart()
            if (cleanedThought.isBlank()) return ""
            return if (isStreamingChunk) {
                "_Reasoning…_\n\n$cleanedThought"
            } else {
                cleanedThought
            }
        }

        /**
         * Extracts clean inner reasoning text from `<think>...</think>` or `<|thought|>...<|thought|>`
         * ONLY when a real final answer follows, so Deep Think mode can display a collapsible
         * Reasoning Chain inside the Agent Trace without cluttering the final reply.
         */
        internal fun extractReasoningTrace(rawText: String): String {
            if (rawText.isBlank()) return ""
            val gemmaMatch = Regex("""<\|thought\|>([\s\S]*?)<\|thought\|>""", RegexOption.IGNORE_CASE).find(rawText)
            if (gemmaMatch != null) {
                val thought = gemmaMatch.groupValues[1].trim()
                val after = rawText.substring(gemmaMatch.range.last + 1).trim()
                if (thought.length >= 12 && after.isNotEmpty()) {
                    return thought.replace(Regex("\\n{3,}"), "\n\n").take(900)
                }
            }
            val closeIdx = rawText.indexOf("</think>", ignoreCase = true)
            if (closeIdx > 0) {
                val after = rawText.substring(closeIdx + "</think>".length).trim()
                if (after.isNotEmpty()) {
                    val thought = rawText.substring(0, closeIdx)
                        .replace(Regex("""<think>""", RegexOption.IGNORE_CASE), "")
                        .trim()
                    if (thought.length >= 12) {
                        return thought.replace(Regex("\\n{3,}"), "\n\n").take(900)
                    }
                }
            }
            return ""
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
                // Ignore harmless horizontal dividers, indentation, hex/numeric padding, or valid repeated HTML/CSS tokens
                val isHarmlessDivider = trimmedUnit.length < 2 ||
                    unit.all { it == ' ' || it == '\t' || it == '\n' || it == '\r' || it == '-' || it == '=' || it == '_' || it == '*' || it == '#' || it == '.' || it == '0' } ||
                    trimmedUnit in setOf("<td></td>", "<th></th>", "<br>", "<br/>", "<br />", "<div></div>", "</div>", "</li>", "</td>", "</tr>", "0, ", "0px ")
                if (!isHarmlessDivider) {
                    val absoluteStart = (text.length - tailWindow.length) + inlineRepeatMatch.range.first
                    return text.substring(0, absoluteStart + unit.length).trimEnd() to true
                }
            }

            // 3. Repeated identical lines or alternating 2-line / 3-line / 4-line cycles (e.g. Gemma 3 1B "console;" loops)
            val lines = text.lines()
            val nonBlankIndices = lines.indices.filter { lines[it].trim().isNotEmpty() }
            if (nonBlankIndices.size >= 4) {
                val normLines = nonBlankIndices.map { lines[it].trim().replace(Regex("\\s+"), " ") }
                val structuralClosers = setOf(
                    "}", "};", "]", "],", ")", ");", "</div>", "</tr>", "</td>", "</li>", "</section>", "</ul>",
                    "display: flex;", "align-items: center;", "justify-content: center;", "margin: 0;", "padding: 0;",
                    "border: none;", "cursor: pointer;", "box-sizing: border-box;"
                )

                // 3a. 3+ consecutive identical non-trivial lines (check both the last line and the
                // second-to-last line so an in-progress partial streaming token never hides a loop!)
                val checkPositions = buildList {
                    add(normLines.lastIndex)
                    if (normLines.size >= 4) add(normLines.lastIndex - 1)
                }
                for (anchorPos in checkPositions) {
                    val anchorNorm = normLines[anchorPos]
                    val isStructuralCloser = anchorNorm.lowercase() in structuralClosers
                    if (!isStructuralCloser && anchorNorm.length >= 2) {
                        var sameCount = 1
                        var k = anchorPos - 1
                        while (k >= 0 && normLines[k] == anchorNorm) {
                            sameCount++
                            k--
                        }
                        if (sameCount >= 3) {
                            val firstRepeatLineIdx = nonBlankIndices[k + 1]
                            val isDegenerateStub = anchorNorm.lowercase() in setOf(
                                "console;", "console,", "console.", "return;", "break;", "continue;", "pass", "null;", "undefined;"
                            )
                            val keepLines = if (isDegenerateStub) firstRepeatLineIdx else firstRepeatLineIdx + 1
                            return lines.take(keepLines).joinToString("\n").trimEnd() to true
                        }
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
                        val allStructural = block0.all { it.lowercase() in structuralClosers }
                        if (!allStructural && block0 == block1 && block1 == block2) {
                            val cutAtNonBlankPos = normLines.size - (period * 2)
                            val cutLineIdx = nonBlankIndices[cutAtNonBlankPos]
                            return lines.take(cutLineIdx).joinToString("\n").trimEnd() to true
                        }
                    }
                }

                // 3c. Alternating near-duplicate cycle (e.g. input1/console;/input2/console;/input1/console;)
                // Exclude valid CSS/HTML structural closers so normal stylesheet blocks never get falsely cut!
                if (normLines.size >= 8) {
                    val recent = normLines.takeLast(8)
                    val nonStructuralRecent = recent.filterNot { it.lowercase() in structuralClosers }
                    if (nonStructuralRecent.size >= 6) {
                        val uniqueCount = nonStructuralRecent.toSet().size
                        if (uniqueCount <= 3) {
                            val mostCommonCount = nonStructuralRecent.groupingBy { it }.eachCount().values.maxOrNull() ?: 0
                            if (mostCommonCount >= 4) {
                                val cutLineIdx = nonBlankIndices[(normLines.size - 6).coerceAtLeast(0)]
                                return lines.take(cutLineIdx).joinToString("\n").trimEnd() to true
                            }
                        }
                    }
                }
            }

            return text to false
        }

        private fun stripLeadingAssistantEcho(text: String): String {
            return text
                .replaceFirst(Regex("^\\s*(Assistant|Model|Earlier reply|Reply|Answer):\\s+", RegexOption.IGNORE_CASE), "")
                .replaceFirst(Regex("^\\s*\\[VERIFIED FACT\\]\\s*", RegexOption.IGNORE_CASE), "")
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
