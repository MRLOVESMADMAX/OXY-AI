package com.example.agent

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.model.AgentPersona
import com.example.data.model.ChatMessage
import com.example.data.model.DiscoveredLocalServer
import com.example.data.model.LocalServerType
import com.example.data.model.MemoryFact
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxySettings
import com.example.data.model.OxyToolMode
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FinishReason
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.UnknownException
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val TAG = "OxyAiEngine"
private const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"
private const val PRIMARY_FIRST_TOKEN_TIMEOUT_MS = 28_000L
private const val FALLBACK_FIRST_TOKEN_TIMEOUT_MS = 35_000L
private const val STREAM_INACTIVITY_TIMEOUT_MS = 25_000L
private const val MAX_STREAM_TOTAL_MS = 120_000L
private const val MAX_AUTO_CONTINUATIONS = 2
private const val CONTINUATION_PROMPT =
    "Continue immediately from the exact character or line where your previous message stopped. Do NOT repeat any already written text or headings. Complete the response cleanly."

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|500|502|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
    "internal",
    "reset by peer",
    "unexpected",
)

data class GenerationOutcome(
    val fullText: String,
    val engineUsedLabel: String,
    val tokensPerSec: Float = 0f,
    val elapsedMs: Long = 0L,
    val wasTruncated: Boolean = false
)

private data class StreamPassResult(
    val text: String,
    val truncatedByLength: Boolean = false
)

private data class OpenAiSseDeltaChunk(
    val delta: String?,
    val finishReason: String?
)

data class FittedPromptContext(
    val toolContext: String,
    val history: List<ChatMessage>
)

private class StreamStallTimeoutException(message: String) : Exception(message)

data class ServerPingResult(
    val reachable: Boolean,
    val message: String,
    val latencyMs: Long,
    val discoveredModels: List<String> = emptyList()
)

data class NormalizedTurn(val role: String, val text: String)

class OxyAiEngine(
    private val localHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val onDeviceRunner: OxyOnDeviceRunner? = null
) {
    private val defaultPrimaryModel: GenerativeModel by lazy {
        createGeminiModel(
            modelName = PRIMARY_MODEL_NAME,
            level = ThinkingLevel.LOW,
            systemInstructionText = null
        )
    }

    private val defaultFallbackModel: GenerativeModel by lazy {
        createGeminiModel(
            modelName = FALLBACK_MODEL_NAME,
            level = ThinkingLevel.MINIMAL,
            systemInstructionText = null
        )
    }

    private fun createGeminiModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstructionText: String?,
        temperature: Float? = null,
        maxOutputTokens: Int? = null
    ): GenerativeModel {
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                if (temperature != null) {
                    this.temperature = temperature.coerceIn(0.0f, 1.5f)
                }
                if (maxOutputTokens != null) {
                    // ThinkingLevel.LOW shares maxOutputTokens with reasoning tokens, so keep at least 8192 headroom.
                    this.maxOutputTokens = maxOf(maxOutputTokens, 8192).coerceIn(256, 32768)
                }
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemInstructionText?.takeIf { it.isNotBlank() }?.let {
                content { text(it) }
            }
        )
    }

    private fun isNonTransientSecurityFailure(e: Throwable): Boolean {
        val combined = generateSequence(e) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" | ")
            .lowercase()
        return "app check" in combined ||
            "api key" in combined ||
            "permission denied" in combined ||
            NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(combined)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (isNonTransientSecurityFailure(e)) return false
        if (e is RequestTimeoutException || e is QuotaExceededException || e is UnknownException || e is StreamStallTimeoutException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    enum class PromptDiscipline {
        CODING,
        DEBUGGING,
        RESEARCH,
        STRATEGY_COMPARISON,
        CREATIVE,
        GENERAL
    }

    suspend fun generateReplyStream(
        userPrompt: String,
        toolMode: OxyToolMode,
        toolContext: String,
        persona: AgentPersona,
        activeMemories: List<MemoryFact>,
        recentHistory: List<ChatMessage>,
        attachedImage: Bitmap?,
        settings: OxySettings,
        onEngineNotice: (String) -> Unit = {},
        onStatsUpdate: suspend (tokensPerSec: Float, elapsedMs: Long) -> Unit = { _, _ -> },
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): GenerationOutcome {
        val discipline = detectPromptDiscipline(userPrompt, toolMode, attachedImage != null)
        val systemBlock = buildSystemInstruction(
            persona = persona,
            activeMemories = activeMemories,
            discipline = discipline,
            compactForSmallModel = settings.engineMode == OxyEngineMode.ON_DEVICE
        )
        val genStartMs = System.currentTimeMillis()

        suspend fun trackDelta(accumulated: String) {
            val elapsed = (System.currentTimeMillis() - genStartMs).coerceAtLeast(1L)
            val approxTokens = (accumulated.length / 4f).coerceAtLeast(if (accumulated.isNotEmpty()) 1f else 0f)
            val tps = (approxTokens / (elapsed / 1000f)).coerceIn(0f, 999f)
            onStatsUpdate(tps, elapsed)
            onTokenDelta(accumulated)
        }

        fun formatStatsSuffix(text: String): Triple<String, Float, Long> {
            val elapsed = (System.currentTimeMillis() - genStartMs).coerceAtLeast(1L)
            val approxTokens = (text.length / 4f).coerceAtLeast(if (text.isNotEmpty()) 1f else 0f)
            val tps = (approxTokens / (elapsed / 1000f)).coerceIn(0f, 999f)
            val secStr = String.format(Locale.US, "%.1fs", elapsed / 1000f)
            return Triple(" • ${tps.toInt().coerceAtLeast(1)} tok/s • $secStr", tps, elapsed)
        }

        suspend fun runWithAutoContinuation(
            initialRunner: suspend (
                turnPrompt: String,
                turnToolContext: String,
                turnHistory: List<ChatMessage>,
                onPassDelta: suspend (String) -> Unit
            ) -> StreamPassResult,
            initialEngineLabel: (StreamPassResult) -> String
        ): GenerationOutcome {
            var baseText = ""
            var lastPass = initialRunner(userPrompt, toolContext, recentHistory) { delta ->
                baseText = delta
                trackDelta(delta)
            }
            baseText = lastPass.text
            var truncated = lastPass.truncatedByLength
            var continuationsDone = 0

            while (truncated && baseText.isNotBlank() && continuationsDone < MAX_AUTO_CONTINUATIONS) {
                currentCoroutineContext().ensureActive()
                continuationsDone++
                onEngineNotice("Continuing long reply automatically ($continuationsDone/$MAX_AUTO_CONTINUATIONS)…")
                val anchorHistory = (recentHistory + listOf(
                    ChatMessage(role = "user", content = userPrompt),
                    ChatMessage(role = "assistant", content = baseText.takeLast(6000))
                ))
                val nextPass = runCatching {
                    initialRunner(CONTINUATION_PROMPT, "", anchorHistory) { passDelta ->
                        val stitched = mergeContinuationOverlap(baseText, passDelta)
                        trackDelta(stitched)
                    }
                }.getOrElse { err ->
                    if (err is CancellationException) throw err
                    Log.w(TAG, "Auto-continuation pass $continuationsDone stopped: ${err.message}")
                    break
                }
                val addition = nextPass.text
                if (addition.isBlank()) {
                    truncated = false
                    break
                }
                val merged = mergeContinuationOverlap(baseText, addition)
                if (merged.length <= baseText.length + 8) {
                    truncated = false
                    break
                }
                baseText = merged
                trackDelta(baseText)
                truncated = nextPass.truncatedByLength
            }

            val label = initialEngineLabel(lastPass)
            val (suffix, tps, elapsed) = formatStatsSuffix(baseText)
            return GenerationOutcome(
                fullText = baseText,
                engineUsedLabel = "$label$suffix",
                tokensPerSec = tps,
                elapsedMs = elapsed,
                wasTruncated = truncated
            )
        }

        return when (settings.engineMode) {
            OxyEngineMode.ON_DEVICE -> {
                val runner = onDeviceRunner
                val modelPath = settings.onDeviceModelPath.trim()
                if (runner == null || modelPath.isBlank()) {
                    if (settings.autoFallbackToCloud) {
                        onEngineNotice("No .task model selected — using zero-key OXY Cloud Backup")
                        var cloudLabel = "OXY Cloud Backup"
                        runWithAutoContinuation(
                            initialRunner = { p, tc, hist, onDelta ->
                                val res = generateWithCloudBackup(
                                    p, tc, systemBlock, hist, if (tc.isNotEmpty() || hist == recentHistory) attachedImage else null,
                                    fastOnly = false, discipline = discipline, settings = settings, onTokenDelta = onDelta
                                )
                                cloudLabel = "OXY Cloud Backup"
                                StreamPassResult(res.fullText, res.wasTruncated)
                            },
                            initialEngineLabel = { cloudLabel }
                        )
                    } else {
                        throw IllegalStateException(
                            "No on-device model downloaded/selected yet. Open Models & Settings to download a local .task model or enable Auto-Fallback."
                        )
                    }
                } else {
                    try {
                        val modelName = java.io.File(modelPath).name.substringBeforeLast(".")
                        runWithAutoContinuation(
                            initialRunner = { p, tc, hist, onDelta ->
                                val combinedPrompt = if (tc.isNotBlank()) {
                                    "LIVE TOOL CONTEXT:\n$tc\n\nUSER:\n$p"
                                } else {
                                    p
                                }
                                val res = runner.generateReplyStream(
                                    modelPath = modelPath,
                                    systemInstruction = systemBlock,
                                    recentHistory = hist,
                                    userPrompt = combinedPrompt,
                                    contextLength = settings.contextLength,
                                    temperature = settings.temperature,
                                    onTokenDelta = onDelta
                                )
                                StreamPassResult(res.text, res.truncatedLikely)
                            },
                            initialEngineLabel = { "On-Device • $modelName" }
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (settings.autoFallbackToCloud) {
                            Log.w(TAG, "On-device runner failed (${e.message}); falling back to zero-key cloud")
                            onEngineNotice("On-device fallback: ${e.localizedMessage ?: "runtime unavailable"}")
                            runWithAutoContinuation(
                                initialRunner = { p, tc, hist, onDelta ->
                                    val res = generateWithCloudBackup(
                                        p, tc, systemBlock, hist, if (hist == recentHistory) attachedImage else null,
                                        fastOnly = false, discipline = discipline, settings = settings, onTokenDelta = onDelta
                                    )
                                    StreamPassResult(res.fullText, res.wasTruncated)
                                },
                                initialEngineLabel = { "OXY Cloud Backup" }
                            )
                        } else {
                            throw e
                        }
                    }
                }
            }

            OxyEngineMode.LOCAL_SERVER -> {
                try {
                    val modelTag = settings.localModelName.ifBlank { "oxy-4.1" }
                    val ctxTag = "${settings.contextLength / 1024}K"
                    val serverTag = when (settings.localServerType) {
                        LocalServerType.OLLAMA -> "Ollama • $modelTag ($ctxTag)"
                        LocalServerType.OPENAI_COMPAT -> "Local GGUF • $modelTag ($ctxTag)"
                        LocalServerType.OXY_SERVER -> "OXY Local Server ($ctxTag)"
                    }
                    runWithAutoContinuation(
                        initialRunner = { p, tc, hist, onDelta ->
                            streamLocalServer(
                                prompt = p,
                                toolMode = toolMode,
                                toolContext = tc,
                                systemInstruction = systemBlock,
                                recentHistory = hist,
                                attachedImage = if (hist == recentHistory) attachedImage else null,
                                settings = settings,
                                onTokenDelta = onDelta
                            )
                        },
                        initialEngineLabel = { serverTag }
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (settings.autoFallbackToCloud) {
                        Log.w(TAG, "Local server unavailable (${e.message}); falling back to zero-key cloud backup")
                        onEngineNotice("Local server offline — using zero-key OXY Cloud Backup")
                        runWithAutoContinuation(
                            initialRunner = { p, tc, hist, onDelta ->
                                val res = generateWithCloudBackup(
                                    p, tc, systemBlock, hist, if (hist == recentHistory) attachedImage else null,
                                    fastOnly = false, discipline = discipline, settings = settings, onTokenDelta = onDelta
                                )
                                StreamPassResult(res.fullText, res.wasTruncated)
                            },
                            initialEngineLabel = { "OXY Cloud Backup" }
                        )
                    } else {
                        val hint = when (settings.localServerType) {
                            LocalServerType.OLLAMA ->
                                "Could not reach Ollama at ${settings.localServerUrl}. Start Ollama with `OLLAMA_HOST=0.0.0.0:11434 ollama serve`, tap Auto-Scan LAN, or enable On-Device Mode in Models & Settings."
                            LocalServerType.OPENAI_COMPAT ->
                                "Could not reach local llama-server at ${settings.localServerUrl}. Start Termux `llama-server --port 8080 --ctx-size ${settings.contextLength}` or download a .task model for On-Device Mode."
                            LocalServerType.OXY_SERVER ->
                                "Could not reach OXY Server at ${settings.localServerUrl}. Tap Auto-Scan LAN or enable Auto-Fallback."
                        }
                        throw IllegalStateException(hint, e)
                    }
                }
            }

            OxyEngineMode.CLOUD_FAST -> {
                var cloudLabel = "OXY 4.1 Mini"
                runWithAutoContinuation(
                    initialRunner = { p, tc, hist, onDelta ->
                        val res = generateWithCloudBackup(
                            p, tc, systemBlock, hist, if (hist == recentHistory) attachedImage else null,
                            fastOnly = true, discipline = discipline, settings = settings, onTokenDelta = onDelta
                        )
                        cloudLabel = res.engineUsedLabel
                        StreamPassResult(res.fullText, res.wasTruncated)
                    },
                    initialEngineLabel = { cloudLabel }
                )
            }

            OxyEngineMode.CLOUD_PRO -> {
                var cloudLabel = "OXY 4.1 Cloud"
                runWithAutoContinuation(
                    initialRunner = { p, tc, hist, onDelta ->
                        val res = generateWithCloudBackup(
                            p, tc, systemBlock, hist, if (hist == recentHistory) attachedImage else null,
                            fastOnly = false, discipline = discipline, settings = settings, onTokenDelta = onDelta
                        )
                        cloudLabel = res.engineUsedLabel
                        StreamPassResult(res.fullText, res.wasTruncated)
                    },
                    initialEngineLabel = { cloudLabel }
                )
            }
        }
    }

    private suspend fun generateWithCloudBackup(
        userPrompt: String,
        toolContext: String,
        systemBlock: String,
        recentHistory: List<ChatMessage>,
        attachedImage: Bitmap?,
        fastOnly: Boolean,
        discipline: PromptDiscipline,
        settings: OxySettings,
        onTokenDelta: suspend (String) -> Unit
    ): GenerationOutcome {
        val fallback = createGeminiModel(
            modelName = FALLBACK_MODEL_NAME,
            level = ThinkingLevel.MINIMAL,
            systemInstructionText = systemBlock,
            temperature = settings.temperature,
            maxOutputTokens = settings.maxTokens
        )
        if (fastOnly) {
            val res = streamWithGemini(
                model = fallback,
                userPrompt = userPrompt,
                toolContext = toolContext,
                recentHistory = recentHistory,
                attachedImage = attachedImage,
                settings = settings,
                firstTokenTimeoutMs = FALLBACK_FIRST_TOKEN_TIMEOUT_MS,
                onTokenDelta = onTokenDelta
            )
            return GenerationOutcome(
                fullText = res.text,
                engineUsedLabel = "OXY 4.1 Mini",
                wasTruncated = res.truncatedByLength
            )
        }

        val primaryThinking = when (discipline) {
            PromptDiscipline.CODING,
            PromptDiscipline.DEBUGGING,
            PromptDiscipline.RESEARCH -> ThinkingLevel.MEDIUM
            else -> ThinkingLevel.LOW
        }
        val primary = createGeminiModel(
            modelName = PRIMARY_MODEL_NAME,
            level = primaryThinking,
            systemInstructionText = systemBlock,
            temperature = settings.temperature,
            maxOutputTokens = settings.maxTokens
        )
        return try {
            val res = streamWithGemini(
                model = primary,
                userPrompt = userPrompt,
                toolContext = toolContext,
                recentHistory = recentHistory,
                attachedImage = attachedImage,
                settings = settings,
                firstTokenTimeoutMs = PRIMARY_FIRST_TOKEN_TIMEOUT_MS,
                onTokenDelta = onTokenDelta
            )
            GenerationOutcome(
                fullText = res.text,
                engineUsedLabel = "OXY 4.1 Cloud",
                wasTruncated = res.truncatedByLength
            )
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model stalled waiting for response; failing over to $FALLBACK_MODEL_NAME", e)
            val res = streamWithGemini(
                model = fallback,
                userPrompt = userPrompt,
                toolContext = toolContext,
                recentHistory = recentHistory,
                attachedImage = attachedImage,
                settings = settings,
                firstTokenTimeoutMs = FALLBACK_FIRST_TOKEN_TIMEOUT_MS,
                onTokenDelta = onTokenDelta
            )
            GenerationOutcome(
                fullText = res.text,
                engineUsedLabel = "OXY 4.1 Mini (failover)",
                wasTruncated = res.truncatedByLength
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw wrapReadableCloudError(e)
            }
            Log.w(TAG, "Primary model hit transient error (${e.javaClass.simpleName}: ${e.cause?.message ?: e.message}); failing over to $FALLBACK_MODEL_NAME")
            try {
                val res = streamWithGemini(
                    model = fallback,
                    userPrompt = userPrompt,
                    toolContext = toolContext,
                    recentHistory = recentHistory,
                    attachedImage = attachedImage,
                    settings = settings,
                    firstTokenTimeoutMs = FALLBACK_FIRST_TOKEN_TIMEOUT_MS,
                    onTokenDelta = onTokenDelta
                )
                GenerationOutcome(
                    fullText = res.text,
                    engineUsedLabel = "OXY 4.1 Mini (failover)",
                    wasTruncated = res.truncatedByLength
                )
            } catch (fallbackError: CancellationException) {
                throw fallbackError
            } catch (fallbackError: Exception) {
                throw wrapReadableCloudError(fallbackError)
            }
        }
    }

    private fun wrapReadableCloudError(e: Exception): Exception {
        val rootCause = generateSequence<Throwable>(e) { it.cause }.lastOrNull()
        val causeMsg = rootCause?.message?.takeIf { it.isNotBlank() } ?: e.message.orEmpty()
        val lower = causeMsg.lowercase()
        val friendly = when {
            "unknownhost" in lower || "connect" in lower || "network" in lower || "timeout" in lower ->
                "Cloud network unavailable. Switch to OXY On-Device (.task) or Localhost 127.0.0.1 in Models & Settings."
            "app check" in lower || "403" in lower ->
                "Firebase App Check verification rejected this build. Use OXY On-Device (.task) or Local Server mode, which require zero cloud verification."
            else ->
                "Cloud AI service temporarily interrupted ($causeMsg). Try again, or use OXY On-Device / Local Server for 100% offline unlimited replies."
        }
        return IllegalStateException(friendly, e)
    }

    private suspend fun streamWithGemini(
        model: GenerativeModel,
        userPrompt: String,
        toolContext: String,
        recentHistory: List<ChatMessage>,
        attachedImage: Bitmap?,
        settings: OxySettings,
        firstTokenTimeoutMs: Long,
        onTokenDelta: suspend (String) -> Unit
    ): StreamPassResult {
        val fitted = fitPromptAndHistory(
            systemInstruction = "",
            toolContext = toolContext,
            userPrompt = userPrompt,
            recentHistory = recentHistory,
            contextLength = maxOf(settings.contextLength, 16384),
            outputReserveTokens = maxOf(settings.maxTokens, 4096)
        )

        val promptPayload = buildString {
            if (fitted.toolContext.isNotBlank()) {
                appendLine("=== LIVE TOOL CONTEXT ===")
                appendLine(fitted.toolContext)
                appendLine("=== END TOOL CONTEXT ===")
                appendLine()
            }
            append(userPrompt)
        }

        val normalizedTurns = normalizeHistoryTurns(fitted.history, maxCharsPerMessage = 4500)
        val chatHistory: List<Content> = normalizedTurns.map { turn ->
            content(turn.role) { text(turn.text) }
        }

        val userTurnContent = content("user") {
            if (attachedImage != null) {
                image(attachedImage)
            }
            text(promptPayload)
        }

        val accumulated = StringBuilder()
        var hitMaxTokens = false
        var stalledReason: String? = null
        var midStreamError: Exception? = null
        val streamStartMs = System.currentTimeMillis()
        var lastActivityMs = streamStartMs
        var receivedAnyText = false

        coroutineScope {
            var streamJob: Job? = null
            val watchdog = launch {
                while (true) {
                    delay(400L)
                    val now = System.currentTimeMillis()
                    val stallBudget = if (receivedAnyText) STREAM_INACTIVITY_TIMEOUT_MS else firstTokenTimeoutMs
                    if (now - lastActivityMs > stallBudget) {
                        stalledReason = if (receivedAnyText) "inactivity" else "first_token"
                        streamJob?.cancel(CancellationException("Stream stalled ($stalledReason)"))
                        break
                    }
                    if (now - streamStartMs > MAX_STREAM_TOTAL_MS) {
                        stalledReason = "max_duration"
                        streamJob?.cancel(CancellationException("Stream duration cap reached"))
                        break
                    }
                }
            }

            streamJob = launch {
                suspend fun consumeChunk(chunk: com.google.firebase.ai.type.GenerateContentResponse) {
                    lastActivityMs = System.currentTimeMillis()
                    val finish = chunk.candidates.firstOrNull()?.finishReason
                    if (finish == FinishReason.MAX_TOKENS) {
                        hitMaxTokens = true
                    }
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        receivedAnyText = true
                        accumulated.append(delta)
                        onTokenDelta(accumulated.toString())
                    }
                }

                try {
                    if (chatHistory.isEmpty()) {
                        model.generateContentStream(userTurnContent).collect { consumeChunk(it) }
                    } else {
                        val chat = model.startChat(history = chatHistory)
                        chat.sendMessageStream(userTurnContent).collect { consumeChunk(it) }
                    }
                } catch (e: UnknownException) {
                    if (accumulated.isEmpty() && chatHistory.isNotEmpty() && !isNonTransientSecurityFailure(e)) {
                        Log.w(TAG, "startChat threw UnknownException (${e.cause?.message}); retrying as clean single-turn stream")
                        val condensedHistory = normalizedTurns.takeLast(6).joinToString("\n") {
                            val who = if (it.role == "model") "Assistant" else "User"
                            "$who: ${it.text.take(900)}"
                        }
                        val singleTurnText = if (condensedHistory.isNotBlank()) {
                            "Recent context:\n$condensedHistory\n\nCurrent request:\n$promptPayload"
                        } else {
                            promptPayload
                        }
                        val fallbackContent = content("user") {
                            if (attachedImage != null) image(attachedImage)
                            text(singleTurnText)
                        }
                        model.generateContentStream(fallbackContent).collect { consumeChunk(it) }
                    } else {
                        midStreamError = e
                    }
                } catch (e: CancellationException) {
                    if (stalledReason == null) throw e
                } catch (e: Exception) {
                    midStreamError = e
                }
            }

            streamJob.join()
            watchdog.cancel()
        }

        currentCoroutineContext().ensureActive()

        val err = midStreamError
        if (err != null) {
            if (accumulated.isNotBlank() && !isNonTransientSecurityFailure(err)) {
                Log.w(TAG, "Mid-stream interruption after ${accumulated.length} chars; preserving partial reply for continuation", err)
                return StreamPassResult(text = accumulated.toString(), truncatedByLength = true)
            }
            throw err
        }

        if (stalledReason == "first_token" && accumulated.isEmpty()) {
            throw StreamStallTimeoutException("Model did not respond within ${firstTokenTimeoutMs}ms")
        }

        val partialTruncated = hitMaxTokens || stalledReason != null
        return StreamPassResult(
            text = accumulated.toString(),
            truncatedByLength = partialTruncated
        )
    }

    internal fun detectPromptDiscipline(
        prompt: String,
        toolMode: OxyToolMode,
        hasImage: Boolean
    ): PromptDiscipline {
        val lower = prompt.lowercase(Locale.US)
        return when {
            toolMode == OxyToolMode.DEEP_RESEARCH || toolMode == OxyToolMode.SEARCH || toolMode == OxyToolMode.GITHUB ->
                PromptDiscipline.RESEARCH
            lower.contains("error") || lower.contains("exception") || lower.contains("crash") ||
                lower.contains("bug") || lower.contains("fix") || lower.contains("stacktrace") ->
                PromptDiscipline.DEBUGGING
            lower.contains("code") || lower.contains("kotlin") || lower.contains("python") ||
                lower.contains("html") || lower.contains("javascript") || lower.contains("compose") ||
                lower.contains("build a") || lower.contains("create an app") || lower.contains("refactor") ||
                lower.contains("algorithm") || lower.contains("sql") ->
                PromptDiscipline.CODING
            lower.contains("compare") || lower.contains("vs") || lower.contains("architecture") ||
                lower.contains("strategy") || lower.contains("startup") || lower.contains("plan") ||
                lower.contains("roadmap") ->
                PromptDiscipline.STRATEGY_COMPARISON
            lower.contains("caption") || lower.contains("hook") || lower.contains("script") ||
                lower.contains("story") || lower.contains("post") || lower.contains("hinglish") ->
                PromptDiscipline.CREATIVE
            hasImage -> PromptDiscipline.CODING
            else -> PromptDiscipline.GENERAL
        }
    }

    internal fun buildSystemInstruction(
        persona: AgentPersona,
        activeMemories: List<MemoryFact>,
        discipline: PromptDiscipline = PromptDiscipline.GENERAL,
        compactForSmallModel: Boolean = false
    ): String = buildString {
        appendLine(persona.systemPrompt.trim())
        appendLine()
        if (compactForSmallModel) {
            appendLine("RULES: Be direct, accurate, and concise. Use ```language fenced blocks for code. Never invent URLs or APIs.")
        } else {
            appendLine("OXY 4.1 SKILL.MD FRONTIER DIRECTIVES:")
            appendLine("- First-Principles Rigor: Decompose the request, check assumptions & edge cases, and never fabricate APIs, versions, stats, or URLs.")
            appendLine("- Adaptive Depth: Be crisp (2-6 sentences) for simple factual prompts; give comprehensive, cleanly structured breakdowns for complex tasks. Skip generic pleasantries.")
            appendLine("- Formatting: Use clear Markdown headings, comparison tables when weighing options, and ```language fenced code blocks.")
            appendLine("- Live HTML Artifacts: When building web UIs, calculators, or interactive demos, output ONE self-contained ```html block with embedded CSS & JS and no external CDN dependencies.")
            appendLine("- Tool Grounding: When live tool context (Search, Deep Research, Link, GitHub, Document) is provided, treat it as primary truth and cite URLs inline.")
            when (discipline) {
                PromptDiscipline.CODING ->
                    appendLine("- Engineering Mode: Emit complete, runnable code with imports, error handling, and zero TODO/placeholder stubs.")
                PromptDiscipline.DEBUGGING ->
                    appendLine("- Debugging Mode: State the exact root cause first, explain why it occurs, then provide the minimal verified fix and regression check.")
                PromptDiscipline.RESEARCH ->
                    appendLine("- Research Mode: Lead with an executive takeaway, cross-check sources, include a Markdown comparison table, and cite URLs.")
                PromptDiscipline.STRATEGY_COMPARISON ->
                    appendLine("- Strategy Mode: Compare options with concrete trade-offs in a Markdown table and end with a decisive recommendation.")
                PromptDiscipline.CREATIVE ->
                    appendLine("- Creator Mode: Write sharp, original, non-cliche copy tailored to the user's English or Hinglish tone.")
                PromptDiscipline.GENERAL -> Unit
            }
        }
        if (activeMemories.isNotEmpty()) {
            appendLine()
            appendLine("PERSISTENT USER MEMORY BANK (apply naturally when relevant):")
            val cap = if (compactForSmallModel) 6 else 15
            activeMemories.take(cap).forEach { mem ->
                appendLine("- [${mem.category}] ${mem.fact}")
            }
        }
    }

    private suspend fun streamLocalServer(
        prompt: String,
        toolMode: OxyToolMode,
        toolContext: String,
        systemInstruction: String,
        recentHistory: List<ChatMessage>,
        attachedImage: Bitmap?,
        settings: OxySettings,
        onTokenDelta: suspend (String) -> Unit
    ): StreamPassResult = withContext(Dispatchers.IO) {
        val url = settings.localServerUrl.trim()
        require(url.startsWith("http://") || url.startsWith("https://")) {
            "Invalid local server URL. Enter a full http:// or https:// address in Models & Settings."
        }

        val encodedImageBase64 = attachedImage?.let { bmp ->
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        }

        val safeOutputPredict = settings.maxTokens.coerceIn(
            256,
            (settings.contextLength * 0.75f).toInt().coerceAtLeast(512)
        )
        val fitted = fitPromptAndHistory(
            systemInstruction = systemInstruction,
            toolContext = toolContext,
            userPrompt = prompt,
            recentHistory = recentHistory,
            contextLength = settings.contextLength,
            outputReserveTokens = safeOutputPredict
        )

        val combinedPrompt = if (fitted.toolContext.isNotBlank()) {
            "CONTEXT:\n${fitted.toolContext}\n\nUSER:\n$prompt"
        } else {
            prompt
        }

        val modelName = settings.localModelName.ifBlank { "oxy-4.1" }

        val jsonPayload = when (settings.localServerType) {
            LocalServerType.OXY_SERVER -> {
                val historyArr = JSONArray()
                val paired = fitted.history
                var i = 0
                while (i < paired.size) {
                    val userMsg = paired[i]
                    val nextMsg = paired.getOrNull(i + 1)
                    if (userMsg.role == "user" && nextMsg?.role == "assistant") {
                        historyArr.put(JSONObject().apply {
                            put("q", userMsg.content)
                            put("a", nextMsg.content)
                        })
                        i += 2
                    } else {
                        i++
                    }
                }
                JSONObject().apply {
                    put("prompt", combinedPrompt)
                    put("mode", toolMode.name.lowercase())
                    put("model", if (encodedImageBase64 != null) "vision" else modelName)
                    put("num_ctx", settings.contextLength)
                    put("temperature", settings.temperature.toDouble())
                    if (encodedImageBase64 != null) {
                        put("image", "data:image/jpeg;base64,$encodedImageBase64")
                    }
                    put("history", historyArr)
                }
            }

            LocalServerType.OLLAMA -> {
                val messagesArr = JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemInstruction)
                    })
                    fitted.history.forEach { msg ->
                        if (msg.content.isNotBlank()) {
                            put(JSONObject().apply {
                                put("role", if (msg.role == "assistant") "assistant" else "user")
                                put("content", msg.content)
                            })
                        }
                    }
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", combinedPrompt)
                        if (encodedImageBase64 != null) {
                            put("images", JSONArray().put(encodedImageBase64))
                        }
                    })
                }
                JSONObject().apply {
                    put("model", modelName)
                    put("stream", true)
                    put("messages", messagesArr)
                    put("options", JSONObject().apply {
                        put("num_ctx", settings.contextLength)
                        put("temperature", settings.temperature.toDouble())
                        put("num_predict", safeOutputPredict)
                    })
                }
            }

            LocalServerType.OPENAI_COMPAT -> {
                val messagesArr = JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemInstruction)
                    })
                    fitted.history.forEach { msg ->
                        if (msg.content.isNotBlank()) {
                            put(JSONObject().apply {
                                put("role", if (msg.role == "assistant") "assistant" else "user")
                                put("content", msg.content)
                            })
                        }
                    }
                    if (encodedImageBase64 != null) {
                        val contentParts = JSONArray().apply {
                            put(JSONObject().apply {
                                put("type", "text")
                                put("text", combinedPrompt)
                            })
                            put(JSONObject().apply {
                                put("type", "image_url")
                                put("image_url", JSONObject().apply {
                                    put("url", "data:image/jpeg;base64,$encodedImageBase64")
                                })
                            })
                        }
                        put(JSONObject().apply {
                            put("role", "user")
                            put("content", contentParts)
                        })
                    } else {
                        put(JSONObject().apply {
                            put("role", "user")
                            put("content", combinedPrompt)
                        })
                    }
                }
                JSONObject().apply {
                    put("model", modelName)
                    put("stream", true)
                    put("temperature", settings.temperature.toDouble())
                    put("max_tokens", safeOutputPredict)
                    put("n_ctx", settings.contextLength)
                    put("messages", messagesArr)
                }
            }
        }

        val requestBody = jsonPayload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/event-stream, application/x-ndjson, application/json")
            .post(requestBody)
            .build()

        localHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val errBody = response.body?.string().orEmpty().take(240)
                throw IOException("Local server error (HTTP ${response.code}): $errBody")
            }

            val body = response.body ?: throw IOException("Empty response body from local server")

            when (settings.localServerType) {
                LocalServerType.OXY_SERVER -> {
                    val raw = body.string()
                    val answer = runCatching {
                        JSONObject(raw).optString("answer").ifBlank { raw }
                    }.getOrDefault(raw)
                    onTokenDelta(answer)
                    StreamPassResult(answer, truncatedByLength = false)
                }

                LocalServerType.OLLAMA -> {
                    val accumulated = StringBuilder()
                    var truncated = false
                    var sawDone = false
                    val source = body.source()
                    while (!source.exhausted()) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isEmpty()) continue
                        runCatching {
                            val obj = JSONObject(trimmed)
                            val delta = obj.optJSONObject("message")?.optString("content").orEmpty()
                                .ifEmpty { obj.optString("response") }
                            if (delta.isNotEmpty()) {
                                accumulated.append(delta)
                                onTokenDelta(accumulated.toString())
                            }
                            if (obj.optBoolean("done", false)) {
                                sawDone = true
                                val reason = obj.optString("done_reason").lowercase()
                                if (reason == "length") {
                                    truncated = true
                                }
                            }
                        }
                    }
                    if (!sawDone && accumulated.isNotBlank()) {
                        truncated = true
                    }
                    StreamPassResult(accumulated.toString(), truncatedByLength = truncated)
                }

                LocalServerType.OPENAI_COMPAT -> {
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    if (!contentType.contains("event-stream")) {
                        val raw = body.string().trim()
                        if (raw.startsWith("{")) {
                            val parsed = JSONObject(raw)
                            val choice0 = parsed.optJSONArray("choices")?.optJSONObject(0)
                            val text = choice0?.optJSONObject("message")?.optString("content").orEmpty()
                            val finish = choice0?.optString("finish_reason").orEmpty().lowercase()
                            if (text.isNotBlank()) {
                                onTokenDelta(text)
                                return@withContext StreamPassResult(text, truncatedByLength = finish == "length")
                            }
                        }
                        val fallbackAcc = StringBuilder()
                        var finishReason: String? = null
                        raw.lines().forEach { ln ->
                            extractOpenAiSseDelta(ln)?.let { chunk ->
                                if (!chunk.delta.isNullOrEmpty()) {
                                    fallbackAcc.append(chunk.delta)
                                    onTokenDelta(fallbackAcc.toString())
                                }
                                if (!chunk.finishReason.isNullOrBlank()) {
                                    finishReason = chunk.finishReason
                                }
                            }
                        }
                        return@withContext StreamPassResult(
                            fallbackAcc.toString(),
                            truncatedByLength = finishReason.equals("length", ignoreCase = true)
                        )
                    }

                    val accumulated = StringBuilder()
                    var truncated = false
                    var sawDoneMarker = false
                    val source = body.source()
                    while (!source.exhausted()) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        val trimmed = line.trim()
                        if (trimmed == "data: [DONE]") {
                            sawDoneMarker = true
                            break
                        }
                        val chunk = extractOpenAiSseDelta(trimmed)
                        if (chunk != null) {
                            if (!chunk.delta.isNullOrEmpty()) {
                                accumulated.append(chunk.delta)
                                onTokenDelta(accumulated.toString())
                            }
                            if (chunk.finishReason.equals("length", ignoreCase = true)) {
                                truncated = true
                            }
                        }
                    }
                    if (!sawDoneMarker && !truncated && accumulated.isNotBlank()) {
                        // Stream dropped before [DONE]; allow auto-continuation if incomplete
                        val endsCleanly = accumulated.trimEnd().lastOrNull()?.let {
                            it == '.' || it == '!' || it == '?' || it == '`'
                        } ?: true
                        if (!endsCleanly) truncated = true
                    }
                    StreamPassResult(accumulated.toString(), truncatedByLength = truncated)
                }
            }
        }
    }

    private fun extractOpenAiSseDelta(line: String): OpenAiSseDeltaChunk? {
        if (!line.startsWith("data:")) return null
        val jsonStr = line.removePrefix("data:").trim()
        if (jsonStr.isEmpty() || jsonStr == "[DONE]") return null
        return runCatching {
            val obj = JSONObject(jsonStr)
            val choice = obj.optJSONArray("choices")?.optJSONObject(0) ?: return@runCatching null
            val delta = choice.optJSONObject("delta")?.optString("content")?.takeIf { it.isNotEmpty() }
                ?: choice.optJSONObject("message")?.optString("content")?.takeIf { it.isNotEmpty() }
            val finish = choice.optString("finish_reason").takeIf { it.isNotBlank() && it != "null" }
            if (delta == null && finish == null) null else OpenAiSseDeltaChunk(delta, finish)
        }.getOrNull()
    }

    suspend fun testLocalServerConnection(
        rawUrl: String,
        serverType: LocalServerType
    ): ServerPingResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            val trimmed = rawUrl.trim()
            if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
                return@withContext ServerPingResult(false, "URL must start with http:// or https://", 0L)
            }
            val pingUrl = when (serverType) {
                LocalServerType.OXY_SERVER -> trimmed.replace(Regex("/chat/?$"), "/")
                LocalServerType.OLLAMA -> trimmed.replace(Regex("/api/(?:chat|generate)/?$"), "/api/tags")
                LocalServerType.OPENAI_COMPAT -> trimmed.replace(Regex("/v1/chat/completions/?$"), "/v1/models")
            }

            val req = Request.Builder().url(pingUrl).get().build()
            localHttpClient.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - start
                val bodyStr = resp.body?.string().orEmpty()

                if (resp.isSuccessful) {
                    val models = parseDiscoveredModels(serverType, bodyStr)
                    val summary = if (models.isNotEmpty()) {
                        "Connected (${elapsed}ms) • ${models.size} model(s) ready"
                    } else {
                        "Connected (${resp.code}) in ${elapsed}ms"
                    }
                    ServerPingResult(
                        reachable = true,
                        message = summary,
                        latencyMs = elapsed,
                        discoveredModels = models
                    )
                } else if (serverType == LocalServerType.OPENAI_COMPAT && resp.code == 404) {
                    val healthUrl = trimmed.replace(Regex("/v1/chat/completions/?$"), "/health")
                    val healthReq = Request.Builder().url(healthUrl).get().build()
                    localHttpClient.newCall(healthReq).execute().use { healthResp ->
                        val totalElapsed = System.currentTimeMillis() - start
                        if (healthResp.isSuccessful) {
                            ServerPingResult(true, "llama-server healthy in ${totalElapsed}ms", totalElapsed)
                        } else {
                            ServerPingResult(false, "Server responded HTTP ${resp.code}", totalElapsed)
                        }
                    }
                } else {
                    ServerPingResult(false, "Server responded HTTP ${resp.code}", elapsed)
                }
            }
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - start
            ServerPingResult(
                reachable = false,
                message = "Offline: ${e.localizedMessage ?: "Could not reach server"}",
                latencyMs = elapsed
            )
        }
    }

    /**
     * Parallel localhost + LAN subnet probe for Ollama (11434), llama.cpp (8080), LM Studio (1234), and oxy_server.py (8000).
     * Requires zero Location or Wi-Fi permissions — uses only standard IPv4 socket probing over INTERNET.
     */
    suspend fun scanLocalAiServers(): List<DiscoveredLocalServer> = withContext(Dispatchers.IO) {
        val candidateIps = LinkedHashSet<String>().apply {
            add("127.0.0.1")
            add("10.0.2.2") // Android emulator host loopback
            detectDeviceLanPrefixes().forEach { prefix ->
                // Check common router/desktop/laptop DHCP leases + full /24 scan
                listOf(1, 2, 3, 4, 5, 10, 20, 50, 100, 101, 102, 103, 150, 200).forEach { last ->
                    add("$prefix.$last")
                }
                for (host in 1..254) {
                    add("$prefix.$host")
                }
            }
        }.toList()

        val targets = listOf(
            11434 to LocalServerType.OLLAMA,
            8080 to LocalServerType.OPENAI_COMPAT,
            1234 to LocalServerType.OPENAI_COMPAT,
            8000 to LocalServerType.OXY_SERVER
        )

        val semaphore = Semaphore(28)
        val found = coroutineScope {
            candidateIps.flatMap { ip ->
                targets.map { (port, serverType) ->
                    async {
                        semaphore.withPermit {
                            if (!isTcpPortOpen(ip, port, timeoutMs = 260)) return@withPermit null
                            val endpoint = when (serverType) {
                                LocalServerType.OLLAMA -> "http://$ip:$port/api/chat"
                                LocalServerType.OPENAI_COMPAT -> "http://$ip:$port/v1/chat/completions"
                                LocalServerType.OXY_SERVER -> "http://$ip:$port/chat"
                            }
                            val ping = testLocalServerConnection(endpoint, serverType)
                            if (ping.reachable) {
                                val label = when {
                                    serverType == LocalServerType.OLLAMA -> "Ollama @ $ip:$port"
                                    port == 1234 -> "LM Studio @ $ip:$port"
                                    serverType == LocalServerType.OPENAI_COMPAT -> "llama.cpp @ $ip:$port"
                                    else -> "OXY Server @ $ip:$port"
                                }
                                DiscoveredLocalServer(
                                    url = endpoint,
                                    serverType = serverType,
                                    label = label,
                                    latencyMs = ping.latencyMs,
                                    models = ping.discoveredModels
                                )
                            } else {
                                null
                            }
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }

        found.distinctBy { it.url }.sortedBy { it.latencyMs }
    }

    private fun isTcpPortOpen(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun detectDeviceLanPrefixes(): List<String> {
        val prefixes = mutableListOf<String>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress.orEmpty()
                        val parts = ip.split(".")
                        if (parts.size == 4 && (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172."))) {
                            prefixes.add("${parts[0]}.${parts[1]}.${parts[2]}")
                        }
                    }
                }
            }
        }
        return prefixes.distinct().take(2)
    }

    private fun parseDiscoveredModels(serverType: LocalServerType, body: String): List<String> {
        if (body.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(body)
            val result = mutableListOf<String>()
            when (serverType) {
                LocalServerType.OLLAMA -> {
                    val arr = root.optJSONArray("models") ?: return emptyList()
                    for (i in 0 until arr.length()) {
                        val name = arr.optJSONObject(i)?.optString("name").orEmpty().trim()
                        if (name.isNotBlank()) result.add(name)
                    }
                }
                LocalServerType.OPENAI_COMPAT -> {
                    val arr = root.optJSONArray("data") ?: return emptyList()
                    for (i in 0 until arr.length()) {
                        val id = arr.optJSONObject(i)?.optString("id").orEmpty().trim()
                        if (id.isNotBlank()) result.add(id)
                    }
                }
                LocalServerType.OXY_SERVER -> Unit
            }
            result.distinct()
        }.getOrDefault(emptyList())
    }

    fun isCloudConfigured(): Boolean = runCatching { defaultPrimaryModel != null && defaultFallbackModel != null }.getOrDefault(false)

    companion object {
        /**
         * Fits tool context + recent conversation turns within `(contextLength - outputReserveTokens)`
         * so large attachments or long chats never overflow local or cloud context windows and starve replies.
         */
        fun fitPromptAndHistory(
            systemInstruction: String,
            toolContext: String,
            userPrompt: String,
            recentHistory: List<ChatMessage>,
            contextLength: Int,
            outputReserveTokens: Int
        ): FittedPromptContext {
            val safeReserve = outputReserveTokens.coerceIn(512, (contextLength * 0.65f).toInt().coerceAtLeast(512))
            val inputTokensBudget = (contextLength - safeReserve).coerceAtLeast(512)
            val totalInputCharsBudget = (inputTokensBudget * 3.2f).toInt()
            val fixedCost = systemInstruction.length + userPrompt.length + 200
            val availableChars = (totalInputCharsBudget - fixedCost).coerceAtLeast(600)

            val maxToolChars = (availableChars * 0.55f).toInt().coerceAtLeast(400)
            val fittedToolContext = if (toolContext.length > maxToolChars) {
                toolContext.take(maxToolChars) + "\n…[context trimmed to fit ${contextLength / 1024}K window]"
            } else {
                toolContext
            }

            val historyCharBudget = (availableChars - fittedToolContext.length).coerceAtLeast(0)
            val perTurnCap = (historyCharBudget / 2).coerceIn(400, 5000)
            val packed = mutableListOf<ChatMessage>()
            var usedChars = 0

            for (msg in recentHistory.asReversed()) {
                if (msg.content.isBlank()) continue
                val clipped = msg.content.trim().take(perTurnCap)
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

        /**
         * Deduplicates overlapping suffix/prefix seams when stitching auto-continuation passes.
         */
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

        /**
         * Normalizes prior conversation turns into strict alternating `"user"` -> `"model"` turns
         * starting with `"user"` and ending with `"model"` so Firebase AI `startChat` never rejects
         * consecutive user turns or leading model turns.
         */
        fun normalizeHistoryTurns(
            recentHistory: List<ChatMessage>,
            maxCharsPerMessage: Int = 3500
        ): List<NormalizedTurn> {
            val collapsed = mutableListOf<NormalizedTurn>()
            recentHistory
                .takeLast(20)
                .filter { it.content.isNotBlank() }
                .forEach { msg ->
                    val role = if (msg.role == "assistant") "model" else "user"
                    val trimmed = msg.content.trim().take(maxCharsPerMessage)
                    if (collapsed.isNotEmpty() && collapsed.last().role == role) {
                        val prev = collapsed.removeAt(collapsed.lastIndex)
                        collapsed.add(NormalizedTurn(role, "${prev.text}\n\n$trimmed".take(maxCharsPerMessage)))
                    } else {
                        collapsed.add(NormalizedTurn(role, trimmed))
                    }
                }
            while (collapsed.isNotEmpty() && collapsed.first().role != "user") {
                collapsed.removeAt(0)
            }
            while (collapsed.isNotEmpty() && collapsed.last().role != "model") {
                collapsed.removeAt(collapsed.lastIndex)
            }
            return collapsed
        }
    }
}
