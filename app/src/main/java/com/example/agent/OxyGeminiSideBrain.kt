package com.example.agent

import android.graphics.Bitmap
import android.util.Log
import com.example.core.UserLocationFix
import com.example.data.model.AgentPersona
import com.example.data.model.ChatMessage
import com.example.data.model.CitedSource
import com.example.data.model.MemoryFact
import com.example.data.model.OxyToolMode
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val SIDE_BRAIN_TAG = "OxyNeuralCoProcessor"
private const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 35_000L
private const val FALLBACK_TIMEOUT_MS = 45_000L
private const val PRIMARY_CHAT_STREAM_TIMEOUT_MS = 40_000L
private const val FALLBACK_CHAT_STREAM_TIMEOUT_MS = 75_000L
private const val PRIMARY_RESEARCH_STREAM_TIMEOUT_MS = 45_000L
private const val FALLBACK_RESEARCH_STREAM_TIMEOUT_MS = 65_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|500|502|503|504)\\b")
private val NON_TRANSIENT_AUTH_REGEX = Regex("\\b(?:401|403)\\b")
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
    "empty stream",
    "empty cloud",
    "connection reset",
    "broken pipe",
    "unexpected end",
    "stream was reset",
    "protocol_error",
    "internal error"
)

enum class CloudTurnIntent {
    CASUAL_ACK_OR_GREETING,
    IDENTITY_QUERY,
    QUESTION_OR_DISCUSSION,
    CODE_OR_UI_REQUEST
}

sealed interface SideBrainResult {
    data class Success(
        val text: String,
        val modelUsed: String,
        val sources: List<CitedSource>
    ) : SideBrainResult

    data class Error(
        val message: String,
        val sources: List<CitedSource> = emptyList(),
        val webEvidence: String = ""
    ) : SideBrainResult
}

data class TerminalAiPlanResult(
    val commands: List<String> = emptyList(),
    val reply: String = "",
    val modelUsed: String = "",
    val errorMessage: String? = null
)

data class SecretChatStreamOutcome(
    val fullText: String,
    val tokensPerSec: Float,
    val elapsedMs: Long,
    val inputTokens: Int,
    val outputTokens: Int,
    val wasTruncated: Boolean = false
)

/**
 * Secret high-speed cloud neural brain powered by Firebase AI Logic (`Firebase.ai` + App Check).
 * Seamlessly powers OXY's main chat, coding studio, continuation, research browser, and terminal
 * automation while staying 100% hidden under OXY's own identity.
 * - Primary model: `gemini-4-hydrogen` (`ThinkingLevel.LOW` for fast streaming, `MEDIUM` for Deep Think)
 * - Automatic transient failover: `gemini-3.5-flash-lite` (`ThinkingLevel.MINIMAL`)
 */
class OxyGeminiSideBrain {

    private val researchSystemPrompt by lazy {
        content {
            text(
                """
                You operate inside an in-app Research Browser.

                IDENTITY RULE:
                - Do NOT introduce yourself or mention "OXY 4.1" / "MR_GAMING1141" unless the user explicitly asks who you are or who made you. Never mention any external provider or underlying model name.

                RELIABILITY & UNCERTAINTY RULES:
                1. Ground factual claims in ACTIVE BROWSER TAB or LIVE WEB RESEARCH EVIDENCE when provided, and cite source titles naturally.
                2. Never fabricate URLs, statistics, dates, or quotes. If evidence is missing, incomplete, or conflicting, state clearly what is verified vs. what could not be verified.
                3. When USER LIVE LOCATION is provided and the query is location-sensitive (weather, places, prices, local time, news), answer specifically for that real location. If location is missing for a "near me" query, say so briefly instead of guessing a random city.

                OUTPUT FORMAT:
                - Start with the direct answer, followed by concise bullet points or a clean Markdown table when comparing options.
                - Only emit ```html / code blocks when the user explicitly requests code, an app, or a UI component. For HTML/web app requests, emit ONE self-contained ```html fenced block (`<!DOCTYPE html>` through `</html>`) with inline `<style>` and `<script>`, zero external CDN links, responsive mobile layout, and matching DOM IDs.
                """.trimIndent()
            )
        }
    }

    private val casualChatSystemPrompt by lazy {
        content {
            text(
                """
                You are a warm, sharp conversational assistant.

                STRICT CONVERSATIONAL RULES:
                1. Reply naturally and directly in 1-2 short sentences matching the user's language (English, Hinglish, etc.).
                2. Do NOT generate, regenerate, or "repair" HTML, CSS, JavaScript, code blocks, files, or artifacts on greetings, short acknowledgments ("ok", "thanks", "got it", "cool"), or small talk.
                3. Do NOT introduce yourself or say "I am OXY 4.1, created by MR_GAMING1141" unless the user explicitly asks who you are or who made you.
                4. Never mention any external cloud provider or underlying model name.
                """.trimIndent()
            )
        }
    }

    private val qaChatSystemPrompt by lazy {
        content {
            text(
                """
                You are a precise, fast AI reasoning assistant.

                IDENTITY RULE:
                - Do NOT introduce yourself, state your name ("OXY 4.1"), or mention your creator ("MR_GAMING1141") unless the user explicitly asks who you are or who made you. Never mention any external cloud provider or underlying model name.

                ACCURACY & RESPONSE SIZING:
                1. Never invent facts, APIs, URLs, file contents, or test results.
                2. Answer concisely in plain chat text, short bullets, or a clean Markdown table when helpful.
                3. Do NOT generate HTML apps, web UIs, or code files unless the user explicitly asks for code.
                4. Never repeat or regenerate code from earlier conversation turns unless explicitly asked to modify or extend it.
                5. When VERIFIED CALCULATION or LIVE WEB / TOOL CONTEXT is supplied, treat it as ground truth. If USER LIVE LOCATION is supplied for a location-sensitive query, answer for that real location.
                """.trimIndent()
            )
        }
    }

    private val primaryChatSystemPrompt by lazy {
        content {
            text(
                """
                You are a precise, fast AI engineering and reasoning assistant.

                IDENTITY RULE:
                - Do NOT introduce yourself, state your name ("OXY 4.1"), or mention your creator ("MR_GAMING1141") unless the user explicitly asks who you are or who made you. Answer directly without self-introductions.
                - Never mention any external cloud provider or underlying model name.

                ACCURACY, UNCERTAINTY & MISSING INFORMATION:
                1. Never invent facts, APIs, URLs, file contents, or test results.
                2. If critical information is missing or ambiguous, ask 1-2 short clarifying questions; for coding tasks with clear intent, deliver the working code directly.
                3. If you cannot verify a live or time-sensitive fact without tool evidence, say so plainly.
                4. When VERIFIED CALCULATION or LIVE WEB / TOOL CONTEXT is supplied, treat it as ground truth.

                OUTPUT FORMATTING & INTENT SIZING:
                - Match the user's language and tone (English, Hinglish, etc.) cleanly.
                - Casual acknowledgments or simple questions: reply briefly in plain chat text without generating files or artifact code blocks.
                - Only emit HTML/code files when the user explicitly requests code, an app, a UI component, debugging, or a file edit.
                - Speak naturally about what you built without stock meta-claims about repairing previous files.

                CODING & WEB APPS:
                - Write complete, runnable code with zero `// TODO` or ellipsis placeholders.
                - For single-file web apps / UI / games / dashboards / tools: emit ONE ```html fenced block starting with `<!DOCTYPE html>` and ending with `</html>`.
                - Inline ALL CSS in `<style>` and ALL JS in `<script>` just before `</body>`. Never rely on external CDNs, external stylesheets/scripts, or broken external image URLs.
                - Guarantee a responsive, high-contrast mobile-first UI that renders visible content immediately.
                - Verify every `getElementById` / `querySelector` matches an exact HTML element, handlers work on mobile touch/click, and all HTML/CSS/JS delimiters are balanced.
                - When ACTIVE PROJECT WORKSPACE files are provided and the user asks to create/edit files, emit fenced blocks with the path on the fence header (e.g. ```html index.html or ```js app.js) or targeted ```oxy-patch SEARCH/REPLACE blocks.
                """.trimIndent()
            )
        }
    }

    private fun createModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstruction: Content,
        maxTokens: Int? = null,
        temp: Float = 0.35f
    ): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = temp
                if (maxTokens != null) {
                    maxOutputTokens = maxTokens
                }
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemInstruction
        )

    private val primaryModel by lazy {
        // Omit maxOutputTokens on general streaming models so each backend uses its safe native max.
        createModel(
            modelName = PRIMARY_MODEL_NAME,
            level = ThinkingLevel.LOW,
            systemInstruction = researchSystemPrompt,
            temp = 0.35f
        )
    }

    private val fallbackModel by lazy {
        createModel(
            modelName = FALLBACK_MODEL_NAME,
            level = ThinkingLevel.MINIMAL,
            systemInstruction = researchSystemPrompt,
            temp = 0.35f
        )
    }

    private val primaryChatModel by lazy {
        createModel(
            modelName = PRIMARY_MODEL_NAME,
            level = ThinkingLevel.LOW,
            systemInstruction = primaryChatSystemPrompt,
            temp = 0.32f
        )
    }

    private val primaryDeepThinkChatModel by lazy {
        createModel(
            modelName = PRIMARY_MODEL_NAME,
            level = ThinkingLevel.MEDIUM,
            systemInstruction = primaryChatSystemPrompt,
            temp = 0.25f
        )
    }

    private val fallbackChatModel by lazy {
        createModel(
            modelName = FALLBACK_MODEL_NAME,
            level = ThinkingLevel.MINIMAL,
            systemInstruction = primaryChatSystemPrompt,
            temp = 0.32f
        )
    }

    private val primaryCasualChatModel by lazy {
        createModel(
            modelName = PRIMARY_MODEL_NAME,
            level = ThinkingLevel.LOW,
            systemInstruction = casualChatSystemPrompt,
            temp = 0.45f
        )
    }

    private val fastCasualChatModel by lazy {
        createModel(
            modelName = FALLBACK_MODEL_NAME,
            level = ThinkingLevel.MINIMAL,
            systemInstruction = casualChatSystemPrompt,
            temp = 0.45f
        )
    }

    private val primaryQaChatModel by lazy {
        createModel(
            modelName = PRIMARY_MODEL_NAME,
            level = ThinkingLevel.LOW,
            systemInstruction = qaChatSystemPrompt,
            temp = 0.35f
        )
    }

    private val primaryDeepThinkQaChatModel by lazy {
        createModel(
            modelName = PRIMARY_MODEL_NAME,
            level = ThinkingLevel.MEDIUM,
            systemInstruction = qaChatSystemPrompt,
            temp = 0.28f
        )
    }

    private val fastQaChatModel by lazy {
        createModel(
            modelName = FALLBACK_MODEL_NAME,
            level = ThinkingLevel.MINIMAL,
            systemInstruction = qaChatSystemPrompt,
            temp = 0.35f
        )
    }

    private val terminalPlanSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "reply" to Schema.string(description = "Concise 1-2 sentence terminal reply explaining the action, answering the question, or stating what input is missing."),
                "commands" to Schema.array(
                    items = Schema.string(),
                    description = "0 to 4 exact allowlisted terminal commands to execute immediately in order."
                )
            )
        )
    }

    private val terminalSystemPrompt by lazy {
        content {
            text(
                """
                You are the OXY Owner Terminal AI Executor. Convert the owner's instruction into safe, executable OXY terminal commands and a concise reply.
                IDENTITY: Always identify solely as OXY AI. Never mention any external provider or model name.

                ALLOWED COMMANDS (ONLY emit commands from this exact allowlist; NEVER use ; && || | > < or shell chaining):
                - oxy auto [port]                  (1-step auto setup: select model, generate key, start server, verify localhost health, copy Cloudflare Tunnel command, launch Termux)
                - oxy start [port]                 (Start local OXY API server)
                - oxy stop                         (Stop local OXY API server)
                - oxy restart                      (Restart local OXY API server)
                - oxy port <1024-65535>            (Change server port, e.g. oxy port 8000)
                - oxy status                       (Show server state, endpoint URLs, model, tok/s)
                - oxy health                       (Run live local GET /v1/health check)
                - oxy public <https-url>           (Save & verify public HTTPS tunnel URL so Sync Code works globally)
                - oxy test <https-url>             (Run live HTTPS /v1/health check against remote URL)
                - oxy tunnel quick                 (Generate & copy low-priority Termux quick tunnel command)
                - oxy tunnel named <domain> [name] (Generate permanent Cloudflare Named Tunnel YAML & Termux commands)
                - oxy termux                       (Open Termux directly with auto-tunnel command ready)
                - oxy models                       (List installed offline GGUF/LiteRT models)
                - oxy logs                         (Show recent API request logs & tok/s)
                - oxy key --copy                   (Copy OXY API key safely without printing secret)
                - oxy tokens                       (Show Today/Week/Month/Lifetime token usage)
                - ls                               (List files in oxy_terminal workspace)
                - cat <filename>                   (Read a file inside oxy_terminal workspace)
                - uname                            (Show Android device kernel info)
                - date                             (Show system date/time)
                - uptime                           (Show device uptime)
                - df                               (Show storage space)
                - ping <host>                      (Ping a hostname or IP like 1.1.1.1)
                - help                             (Show terminal command reference)
                - clear                            (Clear terminal console)

                RULES:
                1. When the owner requests a supported action (setup, start, stop, restart, tunnel, verify, check status/health/models/logs/tokens, open termux, change port), ALWAYS populate `commands` so the terminal executes immediately.
                2. For automatic API/tunnel setup requests, prefer `oxy auto` (or `oxy auto <port>` if a port was specified).
                3. If the owner pastes an `https://...` URL to connect/save/use, emit `oxy public <url>`.
                4. MISSING INFO & UNCERTAINTY: If a required argument is missing (e.g. "test my url" or "create named tunnel" without providing the domain/URL) or the request is outside the allowlist, return `commands: []` and clearly state in `reply` what input is needed — never invent a fake URL, domain, or command.
                5. For greetings or general questions, return `commands: []` and give a concise helpful `reply`.
                """.trimIndent()
            )
        }
    }

    private fun createTerminalPlannerModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.15f
                maxOutputTokens = 4096
                responseMimeType = "application/json"
                responseSchema = terminalPlanSchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = terminalSystemPrompt
        )

    private val primaryTerminalModel by lazy {
        createTerminalPlannerModel(PRIMARY_MODEL_NAME, ThinkingLevel.LOW)
    }

    private val fallbackTerminalModel by lazy {
        createTerminalPlannerModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        var cur: Throwable? = e
        var depth = 0
        val combinedMessage = StringBuilder()
        while (cur != null && depth < 4) {
            if (cur is RequestTimeoutException ||
                cur is QuotaExceededException ||
                cur is java.net.SocketTimeoutException ||
                cur is java.io.IOException
            ) {
                return true
            }
            combinedMessage.append(' ').append(cur.message.orEmpty())
            cur = cur.cause
            depth++
        }
        val msg = combinedMessage.toString().lowercase()
        // Fail fast ONLY on project-wide auth / App Check rejections (same across all models).
        if ("app check" in msg ||
            "attestation" in msg ||
            "permission_denied" in msg ||
            "api key" in msg ||
            NON_TRANSIENT_AUTH_REGEX.containsMatchIn(msg)
        ) {
            return false
        }
        if (TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) ||
            TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in msg }
        ) {
            return true
        }
        // Allow failover to the secondary model if a specific model rejects a request/thinking parameter or 404s.
        if (e is ServerException || "not found" in msg || "404" in msg || "400" in msg || "invalid_argument" in msg) {
            return true
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel = primaryModel,
        fallback: GenerativeModel = fallbackModel,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        block: suspend (model: GenerativeModel, modelName: String) -> T
    ): T {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary, PRIMARY_MODEL_NAME) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(SIDE_BRAIN_TAG, "Primary stream timed out after ${primaryTimeoutMs}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                Log.e(SIDE_BRAIN_TAG, "Non-transient cloud AI error: ${e.message}", e)
                throw e
            }
            Log.w(SIDE_BRAIN_TAG, "Primary hit transient error (${e.message}); failing over", e)
        }
        return withTimeout(fallbackTimeoutMs) { block(fallback, FALLBACK_MODEL_NAME) }
    }

    /**
     * Secret primary chat & coding brain. Streams live chunks at high tok/s with
     * automatic failover, intent-aware prompt sizing, full multi-turn history,
     * live location, active project files, memories, web evidence, and multimodal image support.
     */
    suspend fun streamMainChatReply(
        userPrompt: String,
        toolMode: OxyToolMode,
        toolContext: String,
        persona: AgentPersona,
        activeMemories: List<MemoryFact>,
        recentHistory: List<ChatMessage>,
        activeProjectContext: String? = null,
        userLocation: UserLocationFix? = null,
        attachedImage: Bitmap? = null,
        deepThinkEnabled: Boolean = false,
        preferredWebUiThemeId: String = "",
        preferUltraFastStreaming: Boolean = true,
        onStatsUpdate: suspend (tokensPerSec: Float, elapsedMs: Long) -> Unit = { _, _ -> },
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): SecretChatStreamOutcome {
        val turnIntent = classifyCloudTurnIntent(
            prompt = userPrompt,
            hasAttachedCodeOrDoc = toolContext.contains("```") || toolContext.contains("Attached file", ignoreCase = true),
            hasActiveProjectContext = !activeProjectContext.isNullOrBlank()
        )
        val assembledPrompt = buildMainChatPrompt(
            userPrompt = userPrompt,
            toolMode = toolMode,
            toolContext = toolContext,
            persona = persona,
            activeMemories = activeMemories,
            recentHistory = recentHistory,
            activeProjectContext = activeProjectContext,
            userLocation = userLocation,
            preferredWebUiThemeId = preferredWebUiThemeId,
            turnIntent = turnIntent
        )

        val requestContent = content {
            if (attachedImage != null) {
                image(attachedImage)
            }
            text(assembledPrompt)
        }

        val estimatedInputTokens = ((assembledPrompt.length / 3.5f).toInt() + if (attachedImage != null) 258 else 0)
            .coerceAtLeast(1)

        val useFastPrimary = !deepThinkEnabled && preferUltraFastStreaming
        val (primary, secondary) = when (turnIntent) {
            CloudTurnIntent.CASUAL_ACK_OR_GREETING,
            CloudTurnIntent.IDENTITY_QUERY -> {
                if (useFastPrimary) {
                    fastCasualChatModel to primaryCasualChatModel
                } else {
                    primaryCasualChatModel to fastCasualChatModel
                }
            }
            CloudTurnIntent.QUESTION_OR_DISCUSSION -> {
                when {
                    deepThinkEnabled -> primaryDeepThinkQaChatModel to fastQaChatModel
                    useFastPrimary -> fastQaChatModel to primaryQaChatModel
                    else -> primaryQaChatModel to fastQaChatModel
                }
            }
            CloudTurnIntent.CODE_OR_UI_REQUEST -> {
                when {
                    deepThinkEnabled -> primaryDeepThinkChatModel to fallbackChatModel
                    useFastPrimary -> fallbackChatModel to primaryChatModel
                    else -> primaryChatModel to fallbackChatModel
                }
            }
        }
        val genStartMs = System.currentTimeMillis()
        var firstTokenMs = 0L
        var lastUiEmitMs = 0L
        var chunkCount = 0
        var reportedInputTokens = estimatedInputTokens
        var reportedOutputTokens = 0
        var preservedPartialOnFailover = ""

        val partialStreamed = StringBuilder()
        var accumulatedText = try {
            runWithFallback(
                primary = primary,
                fallback = secondary,
                primaryTimeoutMs = PRIMARY_CHAT_STREAM_TIMEOUT_MS,
                fallbackTimeoutMs = FALLBACK_CHAT_STREAM_TIMEOUT_MS
            ) { model, _ ->
                if (firstTokenMs > 0L && partialStreamed.length < 150) {
                    // Only reset UI for tiny (<150 chars) false starts; substantial partial code is kept and continued
                    onTokenDelta("")
                } else if (partialStreamed.length >= 150) {
                    preservedPartialOnFailover = partialStreamed.toString()
                    throw CancellationException("OXY_PRESERVE_PARTIAL_FAILOVER")
                }
                firstTokenMs = 0L
                lastUiEmitMs = 0L
                chunkCount = 0
                partialStreamed.setLength(0)
                model.generateContentStream(requestContent).collect { chunk ->
                    currentCoroutineContext().ensureActive()
                    val usage = chunk.usageMetadata
                    if (usage != null) {
                        val pTok = usage.promptTokenCount
                        val cTok = usage.candidatesTokenCount ?: 0
                        if (pTok > 0) reportedInputTokens = pTok
                        if (cTok > 0) reportedOutputTokens = cTok
                    }
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        val now = System.currentTimeMillis()
                        val isFirstDelta = firstTokenMs == 0L
                        if (isFirstDelta) firstTokenMs = now
                        chunkCount++
                        partialStreamed.append(delta)
                        if (isFirstDelta || now - lastUiEmitMs >= UI_EMIT_THROTTLE_MS) {
                            lastUiEmitMs = now
                            val totalElapsed = (now - genStartMs).coerceAtLeast(1L)
                            val decodeElapsed = if (chunkCount <= 2) {
                                totalElapsed.coerceAtLeast(350L)
                            } else {
                                (now - firstTokenMs).coerceAtLeast(350L)
                            }
                            val approxOut = (partialStreamed.length / 3.5f).coerceAtLeast(1f)
                            val tps = (approxOut / (decodeElapsed / 1000f)).coerceIn(1f, 320f)
                            onStatsUpdate(tps, totalElapsed)
                            onTokenDelta(partialStreamed.toString())
                        }
                    }
                }
                val collected = partialStreamed.toString()
                if (collected.isBlank()) {
                    throw IllegalStateException("Empty stream result")
                }
                onTokenDelta(collected)
                collected
            }.trim()
        } catch (e: CancellationException) {
            if (preservedPartialOnFailover.length >= 150 && e.message == "OXY_PRESERVE_PARTIAL_FAILOVER") {
                preservedPartialOnFailover.trim()
            } else {
                throw e
            }
        } catch (e: Exception) {
            if (partialStreamed.length >= 150) {
                preservedPartialOnFailover = partialStreamed.toString()
                preservedPartialOnFailover.trim()
            } else {
                throw e
            }
        }

        val allowCodePostProcess = turnIntent == CloudTurnIntent.CODE_OR_UI_REQUEST ||
            (turnIntent == CloudTurnIntent.QUESTION_OR_DISCUSSION &&
                userPrompt.contains("```"))

        // Cloud OXY Loop: only auto-continue explicit code/UI builds when truncated
        var autoContinuations = 0
        while (allowCodePostProcess &&
            autoContinuations < MAX_CLOUD_AUTO_CONTINUATIONS &&
            accumulatedText.isNotBlank() &&
            (preservedPartialOnFailover.isNotEmpty() || isLikelyTruncatedResponse(accumulatedText))
        ) {
            currentCoroutineContext().ensureActive()
            preservedPartialOnFailover = ""
            autoContinuations++
            val contOutcome = runCatching {
                streamSingleContinuationPass(
                    originalGoal = userPrompt,
                    existingText = accumulatedText,
                    useFastModel = useFastPrimary,
                    onStatsUpdate = onStatsUpdate,
                    onMergedDelta = onTokenDelta
                )
            }.getOrNull() ?: break
            if (contOutcome.addedNewChars <= 8) break
            accumulatedText = contOutcome.mergedText
            reportedInputTokens += contOutcome.inputTokens
            reportedOutputTokens += contOutcome.outputTokens
            onTokenDelta(accumulatedText)
        }

        val truncated = allowCodePostProcess && isLikelyTruncatedResponse(accumulatedText)
        val finalText = if (allowCodePostProcess && !truncated) {
            postProcessCloudResponse(accumulatedText, userPrompt)
        } else {
            accumulatedText
        }
        if (finalText != accumulatedText && finalText.isNotEmpty()) {
            onTokenDelta(finalText)
        }

        val totalElapsed = (System.currentTimeMillis() - genStartMs).coerceAtLeast(1L)
        val decodeElapsed = if (firstTokenMs > 0L) {
            if (chunkCount <= 2) totalElapsed.coerceAtLeast(350L) else (System.currentTimeMillis() - firstTokenMs).coerceAtLeast(350L)
        } else {
            totalElapsed
        }
        val finalOutTokens = if (reportedOutputTokens > 0) {
            reportedOutputTokens
        } else {
            (finalText.length / 3.5f).toInt().coerceAtLeast(if (finalText.isNotEmpty()) 1 else 0)
        }
        val finalTps = if (finalOutTokens > 0) {
            (finalOutTokens / (decodeElapsed / 1000f)).coerceIn(1f, 320f)
        } else {
            0f
        }
        onStatsUpdate(finalTps, totalElapsed)

        return SecretChatStreamOutcome(
            fullText = finalText,
            tokensPerSec = finalTps,
            elapsedMs = totalElapsed,
            inputTokens = reportedInputTokens,
            outputTokens = finalOutTokens,
            wasTruncated = truncated
        )
    }

    private data class SingleContinuationPassResult(
        val mergedText: String,
        val addedNewChars: Int,
        val inputTokens: Int,
        val outputTokens: Int,
        val tokensPerSec: Float,
        val elapsedMs: Long
    )

    private suspend fun streamSingleContinuationPass(
        originalGoal: String,
        existingText: String,
        useFastModel: Boolean = false,
        onStatsUpdate: suspend (tokensPerSec: Float, elapsedMs: Long) -> Unit = { _, _ -> },
        onMergedDelta: suspend (stitchedText: String) -> Unit
    ): SingleContinuationPassResult {
        val tail = existingText.takeLast(8_000)
        val insideOpenFence = Regex("```").findAll(existingText).count() % 2 == 1
        val prompt = buildString {
            appendLine("Continue the assistant's unfinished response seamlessly from the exact character where it stopped.")
            appendLine("Do NOT repeat already written text, do NOT restart from the beginning, and close any open HTML/code blocks cleanly.")
            if (insideOpenFence) {
                appendLine("IMPORTANT: You are ALREADY inside an open code block — do NOT emit an opening ``` fence; continue the code directly and close with ``` at the end.")
            }
            if (originalGoal.isNotBlank()) {
                appendLine()
                appendLine("ORIGINAL USER REQUEST:")
                appendLine(originalGoal.take(1200))
            }
            appendLine()
            appendLine("TEXT ALREADY WRITTEN (tail):")
            appendLine(tail)
            appendLine()
            append("CONTINUATION:")
        }
        val estIn = (prompt.length / 3.5f).toInt().coerceAtLeast(1)
        val genStartMs = System.currentTimeMillis()
        var firstTokenMs = 0L
        var lastUiEmitMs = 0L
        var reportedIn = estIn
        var reportedOut = 0

        val primary = if (useFastModel) fallbackChatModel else primaryChatModel
        val secondary = if (useFastModel) primaryChatModel else fallbackChatModel

        val suffix = runWithFallback(
            primary = primary,
            fallback = secondary,
            primaryTimeoutMs = PRIMARY_CHAT_STREAM_TIMEOUT_MS,
            fallbackTimeoutMs = FALLBACK_CHAT_STREAM_TIMEOUT_MS
        ) { model, _ ->
            firstTokenMs = 0L
            lastUiEmitMs = 0L
            var contChunks = 0
            val acc = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                currentCoroutineContext().ensureActive()
                val usage = chunk.usageMetadata
                if (usage != null) {
                    val pTok = usage.promptTokenCount
                    val cTok = usage.candidatesTokenCount ?: 0
                    if (pTok > 0) reportedIn = pTok
                    if (cTok > 0) reportedOut = cTok
                }
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    val now = System.currentTimeMillis()
                    val isFirstDelta = firstTokenMs == 0L
                    if (isFirstDelta) firstTokenMs = now
                    contChunks++
                    acc.append(delta)
                    if (isFirstDelta || now - lastUiEmitMs >= UI_EMIT_THROTTLE_MS) {
                        lastUiEmitMs = now
                        val elapsed = (now - genStartMs).coerceAtLeast(1L)
                        val decodeElapsed = if (contChunks <= 2) elapsed.coerceAtLeast(350L) else (now - firstTokenMs).coerceAtLeast(350L)
                        val approxOut = (acc.length / 3.5f).coerceAtLeast(1f)
                        val tps = (approxOut / (decodeElapsed / 1000f)).coerceIn(1f, 320f)
                        onStatsUpdate(tps, elapsed)
                        val merged = OxyAiEngine.smartMergeContinuation(existingText, acc.toString()).mergedText
                        onMergedDelta(merged)
                    }
                }
            }
                val collected = acc.toString()
                if (collected.isBlank()) {
                    throw IllegalStateException("Empty stream result")
                }
                collected
            }

        val mergeOutcome = OxyAiEngine.smartMergeContinuation(existingText, suffix)
        val elapsed = (System.currentTimeMillis() - genStartMs).coerceAtLeast(1L)
        val decodeElapsed = if (firstTokenMs > 0L) (System.currentTimeMillis() - firstTokenMs).coerceAtLeast(350L) else elapsed
        val outTok = if (reportedOut > 0) reportedOut else (suffix.length / 3.5f).toInt().coerceAtLeast(1)
        val tps = (outTok / (decodeElapsed / 1000f)).coerceIn(1f, 320f)

        return SingleContinuationPassResult(
            mergedText = mergeOutcome.mergedText.trim(),
            addedNewChars = if (mergeOutcome.restartedFromBeginning) 0 else mergeOutcome.addedNewChars,
            inputTokens = reportedIn,
            outputTokens = outTok,
            tokensPerSec = tps,
            elapsedMs = elapsed
        )
    }

    /**
     * Secret high-speed continuation brain for resuming any stopped/cutoff reply seamlessly.
     */
    suspend fun streamContinuationReply(
        originalGoal: String,
        existingText: String,
        useFastModel: Boolean = true,
        onStatsUpdate: suspend (tokensPerSec: Float, elapsedMs: Long) -> Unit = { _, _ -> },
        onMergedDelta: suspend (stitchedText: String) -> Unit
    ): SecretChatStreamOutcome {
        val genStartMs = System.currentTimeMillis()
        var currentMerged = existingText.trimEnd()
        var totalIn = 0
        var totalOut = 0
        var latestTps = 0f

        for (passIdx in 0 until (MAX_CLOUD_AUTO_CONTINUATIONS + 1)) {
            currentCoroutineContext().ensureActive()
            val pass = streamSingleContinuationPass(
                originalGoal = originalGoal,
                existingText = currentMerged,
                useFastModel = useFastModel,
                onStatsUpdate = onStatsUpdate,
                onMergedDelta = onMergedDelta
            )
            totalIn += pass.inputTokens
            totalOut += pass.outputTokens
            latestTps = pass.tokensPerSec
            if (pass.addedNewChars <= 4) break
            currentMerged = pass.mergedText
            if (!isLikelyTruncatedResponse(currentMerged)) break
        }

        val stillTruncated = isLikelyTruncatedResponse(currentMerged)
        val mergedFinal = if (!stillTruncated) {
            postProcessCloudResponse(currentMerged, originalGoal)
        } else {
            currentMerged
        }
        onMergedDelta(mergedFinal)
        val elapsed = (System.currentTimeMillis() - genStartMs).coerceAtLeast(1L)
        onStatsUpdate(latestTps, elapsed)

        return SecretChatStreamOutcome(
            fullText = mergedFinal,
            tokensPerSec = latestTps,
            elapsedMs = elapsed,
            inputTokens = totalIn,
            outputTokens = totalOut,
            wasTruncated = stillTruncated
        )
    }

    /**
     * Structured-JSON Terminal Agent: translates any owner instruction into
     * allowlisted executable terminal commands + a clear terminal explanation.
     */
    suspend fun planTerminalActions(
        instruction: String,
        hostContextSummary: String
    ): TerminalAiPlanResult {
        val clean = instruction.trim()
        if (clean.isEmpty()) return TerminalAiPlanResult()
        val prompt = buildString {
            appendLine("CURRENT DEVICE & SERVER STATE:")
            appendLine(hostContextSummary.trim())
            appendLine()
            appendLine("OWNER INSTRUCTION:")
            append(clean)
        }
        return try {
            val (rawJson, usedModel) = runWithFallback(
                primary = primaryTerminalModel,
                fallback = fallbackTerminalModel
            ) { model, modelName ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                val collected = buffer.toString()
                if (collected.isBlank()) {
                    throw IllegalStateException("Empty stream result")
                }
                collected to modelName
            }
            val cleanJson = extractJsonObject(rawJson)
            if (cleanJson.isBlank()) {
                return TerminalAiPlanResult(errorMessage = "OXY AI returned an empty terminal plan.")
            }
            val obj = JSONObject(cleanJson)
            val reply = obj.optString("reply", "").trim()
            val arr = obj.optJSONArray("commands")
            val commands = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val c = arr.optString(i, "").trim()
                        if (c.isNotEmpty()) add(c)
                    }
                }
            }.distinct().take(4)
            TerminalAiPlanResult(
                commands = commands,
                reply = reply,
                modelUsed = usedModel
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(SIDE_BRAIN_TAG, "Terminal AI planning timed out", e)
            TerminalAiPlanResult(errorMessage = "OXY Terminal AI timed out.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(SIDE_BRAIN_TAG, "Terminal AI planning failed", e)
            TerminalAiPlanResult(errorMessage = "OXY Terminal AI temporarily unavailable.")
        }
    }

    /**
     * Executes a full background research mission inside the AI Research Browser:
     * optionally crawls live web pages via [agentTools], emits live [BrowserResearchEvent]s,
     * and streams the synthesized answer or code output.
     */
    suspend fun runBackgroundMission(
        goal: String,
        agentTools: OxyAgentTools,
        currentBrowserUrl: String? = null,
        currentBrowserTitle: String? = null,
        currentBrowserText: String? = null,
        userLocation: UserLocationFix? = null,
        forceWebBrowse: Boolean = false,
        preFetchedWebEvidence: String? = null,
        preFetchedSources: List<CitedSource> = emptyList(),
        onStatus: (String) -> Unit = {},
        onBrowserEvent: (BrowserResearchEvent) -> Unit = {},
        onStreamText: (partialText: String, modelName: String) -> Unit = { _, _ -> }
    ): SideBrainResult {
        val cleanGoal = goal.trim()
        if (cleanGoal.isBlank()) {
            return SideBrainResult.Error("Enter a goal or URL for OXY Research.")
        }

        val collectedSources = mutableListOf<CitedSource>()
        var webEvidence = preFetchedWebEvidence?.trim().orEmpty().take(28_000)
        if (preFetchedSources.isNotEmpty()) {
            collectedSources.addAll(preFetchedSources)
        }
        var pageExcerpt = currentBrowserText?.trim().orEmpty()

        val wantsBrowse = webEvidence.isBlank() && (forceWebBrowse || shouldBrowseWebForGoal(cleanGoal))
        if (wantsBrowse) {
            onStatus("OXY Research browsing live web…")
            val toolResult = runCatching {
                agentTools.executeTools(
                    prompt = cleanGoal,
                    requestedMode = if (cleanGoal.contains("http://") || cleanGoal.contains("https://")) {
                        OxyToolMode.LINK
                    } else {
                        OxyToolMode.DEEP_RESEARCH
                    },
                    hasImage = false,
                    attachedDocument = null,
                    isOnline = true,
                    recentHistory = emptyList(),
                    userLocation = userLocation,
                    onBrowserEvent = { event -> onBrowserEvent(event) },
                    onTraceUpdate = {}
                )
            }.getOrNull()

            if (toolResult != null) {
                webEvidence = toolResult.toolContext.take(28_000)
                collectedSources.addAll(toolResult.sources)
            }
        } else if (
            pageExcerpt.length < 140 &&
            !currentBrowserUrl.isNullOrBlank() &&
            OxyBrowserUrlSanitizer.isSafeHttpUrl(currentBrowserUrl) &&
            currentBrowserUrl != ResearchBrowserState.DEFAULT_HOME_URL
        ) {
            onStatus("Reading active browser tab…")
            val fetched = runCatching { agentTools.fetchReadableWebPageForBrowser(currentBrowserUrl) }.getOrNull()
            if (fetched != null) {
                pageExcerpt = fetched.second.take(20_000)
                collectedSources.add(CitedSource(title = fetched.first, url = currentBrowserUrl))
            }
        }

        if (!currentBrowserUrl.isNullOrBlank() &&
            OxyBrowserUrlSanitizer.isSafeHttpUrl(currentBrowserUrl) &&
            currentBrowserUrl != ResearchBrowserState.DEFAULT_HOME_URL &&
            collectedSources.none { it.url == currentBrowserUrl } &&
            pageExcerpt.isNotBlank()
        ) {
            collectedSources.add(
                0,
                CitedSource(
                    title = currentBrowserTitle?.ifBlank { OxyBrowserUrlSanitizer.extractDisplayDomain(currentBrowserUrl) }
                        ?: OxyBrowserUrlSanitizer.extractDisplayDomain(currentBrowserUrl),
                    url = currentBrowserUrl
                )
            )
        }

        val assembledPrompt = buildSideBrainPrompt(
            goal = cleanGoal,
            currentUrl = currentBrowserUrl,
            currentTitle = currentBrowserTitle,
            currentPageText = pageExcerpt,
            webEvidence = webEvidence,
            userLocation = userLocation
        )

        val fallbackEvidence = listOf(
            pageExcerpt.take(8_000),
            webEvidence
        ).filter { it.isNotBlank() }.joinToString("\n\n")

        return streamGeminiText(
            prompt = assembledPrompt,
            sources = collectedSources.distinctBy { it.url }.take(8),
            fallbackWebEvidence = fallbackEvidence,
            onStatus = onStatus,
            onStreamText = onStreamText
        )
    }

    /**
     * Streams a direct research synthesis response (with split-timeout failover) for any prompt.
     */
    suspend fun streamGeminiText(
        prompt: String,
        sources: List<CitedSource> = emptyList(),
        fallbackWebEvidence: String = "",
        onStatus: (String) -> Unit = {},
        onStreamText: (partialText: String, modelName: String) -> Unit = { _, _ -> }
    ): SideBrainResult {
        return try {
            val (finalText, _) = runWithFallback(
                primaryTimeoutMs = PRIMARY_RESEARCH_STREAM_TIMEOUT_MS,
                fallbackTimeoutMs = FALLBACK_RESEARCH_STREAM_TIMEOUT_MS
            ) { model, _ ->
                onStatus("OXY Research synthesizing…")
                val accumulated = StringBuilder()
                var lastEmitMs = 0L
                model.generateContentStream(prompt).collect { chunk ->
                    currentCoroutineContext().ensureActive()
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        val now = System.currentTimeMillis()
                        if (lastEmitMs == 0L || now - lastEmitMs >= UI_EMIT_THROTTLE_MS) {
                            lastEmitMs = now
                            onStreamText(accumulated.toString(), "OXY 4.1")
                        }
                    }
                }
                val collected = accumulated.toString()
                if (collected.isBlank()) {
                    throw IllegalStateException("Empty stream result")
                }
                onStreamText(collected, "OXY 4.1")
                collected to "OXY 4.1"
            }
            val trimmedResult = finalText.trim()
            val cleaned = if (prompt.contains("<!DOCTYPE", ignoreCase = true) || trimmedResult.contains("```html", ignoreCase = true)) {
                postProcessCloudResponse(trimmedResult, "")
            } else {
                trimmedResult
            }
            if (cleaned.isBlank()) {
                SideBrainResult.Error("OXY Research returned an empty response.", sources, fallbackWebEvidence)
            } else {
                SideBrainResult.Success(
                    text = cleaned,
                    modelUsed = "OXY 4.1",
                    sources = sources
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(SIDE_BRAIN_TAG, "Research synthesis timed out after fallback attempt", e)
            SideBrainResult.Error(
                sanitizeSideBrainErrorForUi(e),
                sources,
                fallbackWebEvidence
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(SIDE_BRAIN_TAG, "Research synthesis failed: ${e.message}", e)
            SideBrainResult.Error(
                sanitizeSideBrainErrorForUi(e),
                sources,
                fallbackWebEvidence
            )
        }
    }

    internal fun buildMainChatPrompt(
        userPrompt: String,
        toolMode: OxyToolMode,
        toolContext: String,
        persona: AgentPersona,
        activeMemories: List<MemoryFact>,
        recentHistory: List<ChatMessage>,
        activeProjectContext: String?,
        userLocation: UserLocationFix?,
        preferredWebUiThemeId: String,
        turnIntent: CloudTurnIntent = classifyCloudTurnIntent(
            prompt = userPrompt,
            hasAttachedCodeOrDoc = toolContext.contains("```") || toolContext.contains("Attached file", ignoreCase = true),
            hasActiveProjectContext = !activeProjectContext.isNullOrBlank()
        )
    ): String = buildString {
        if (turnIntent == CloudTurnIntent.CASUAL_ACK_OR_GREETING) {
            val tinyHistory = recentHistory
                .filter { it.content.isNotBlank() }
                .takeLast(2)
                .mapNotNull { msg ->
                    val stripped = sanitizeHistoryContentForNonCodeTurn(msg.activeBranch()?.content ?: msg.content)
                    if (stripped.isBlank()) null else (if (msg.role == "user") "User" else "Assistant") to stripped.take(240)
                }
            if (tinyHistory.isNotEmpty()) {
                appendLine("BRIEF CONTEXT:")
                tinyHistory.forEach { (speaker, line) ->
                    appendLine("$speaker: $line")
                }
                appendLine()
            }
            appendLine("TURN SIZING DIRECTIVE: Reply briefly and naturally in 1-2 conversational sentences ONLY. Do NOT output code, HTML, files, or claim anything was repaired. Do NOT state your name or creator unless asked.")
            appendLine()
            appendLine("CURRENT USER MESSAGE:")
            append(userPrompt.trim())
            return@buildString
        }

        if (turnIntent == CloudTurnIntent.IDENTITY_QUERY) {
            appendLine("IDENTITY CONTEXT: The user is explicitly asking who you are or who created you. Answer naturally in 1-2 friendly sentences that you are OXY 4.1, created by MR_GAMING1141, with no code blocks.")
            appendLine()
            appendLine("CURRENT USER MESSAGE:")
            append(userPrompt.trim())
            return@buildString
        }

        val includePersona = persona.systemPrompt.isNotBlank() &&
            persona.id != "builtin_oxy_core" &&
            !(persona.id == "builtin_code_architect" && turnIntent != CloudTurnIntent.CODE_OR_UI_REQUEST)
        if (includePersona) {
            appendLine("ACTIVE PERSONA (${persona.name}):")
            appendLine(persona.systemPrompt.trim().take(1_200))
            appendLine()
        }
        if (activeMemories.isNotEmpty()) {
            val filteredMemories = if (turnIntent == CloudTurnIntent.CODE_OR_UI_REQUEST) {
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
                maxCount = 6
            )
            if (rankedMemories.isNotEmpty()) {
                appendLine("USER SAVED MEMORIES:")
                rankedMemories.forEach { mem ->
                    appendLine("- [${mem.category}] ${mem.fact}")
                }
                appendLine()
            }
        }
        val locationHint = if (shouldIncludeLocationInCloudPrompt(userPrompt, toolMode)) {
            OxyPromptUnderstanding.buildCurrentLocationHint(userLocation)
        } else {
            null
        }
        if (!locationHint.isNullOrBlank()) {
            appendLine(locationHint)
            appendLine()
        }
        val dateTimeHint = OxyPromptUnderstanding.buildCurrentDateTimeHintIfRelevant(userPrompt)
        if (!dateTimeHint.isNullOrBlank()) {
            appendLine(dateTimeHint)
            appendLine()
        }
        val verifiedCalc = OxyPromptUnderstanding.tryEvaluateOfflineCalculation(userPrompt)
        if (!verifiedCalc.isNullOrBlank()) {
            appendLine("VERIFIED CALCULATION (ground truth):")
            appendLine(verifiedCalc)
            appendLine()
        }
        if (turnIntent == CloudTurnIntent.CODE_OR_UI_REQUEST &&
            preferredWebUiThemeId.isNotBlank() &&
            PURE_CODING_REGEX.containsMatchIn(userPrompt)
        ) {
            OxyWebDevKnowledgeBase.builtInThemes.firstOrNull { it.id == preferredWebUiThemeId }?.let { theme ->
                appendLine("PREFERRED WEB UI VISUAL STYLE: ${theme.name} (${theme.promptGuidance})")
                appendLine()
            }
        }
        if (turnIntent == CloudTurnIntent.CODE_OR_UI_REQUEST && !activeProjectContext.isNullOrBlank()) {
            appendLine("ACTIVE PROJECT WORKSPACE:")
            appendLine(activeProjectContext.take(48_000))
            appendLine()
        }
        if (toolContext.isNotBlank()) {
            appendLine("LIVE WEB / TOOL CONTEXT (${toolMode.name}):")
            appendLine(toolContext.take(36_000))
            appendLine()
        }
        val maxHistoryCount = if (turnIntent == CloudTurnIntent.CODE_OR_UI_REQUEST) 32 else 12
        val trimmedHistory = recentHistory
            .filter { it.content.isNotBlank() }
            .takeLast(maxHistoryCount)
        if (trimmedHistory.isNotEmpty()) {
            appendLine("RECENT CONVERSATION HISTORY:")
            trimmedHistory.forEach { msg ->
                val speaker = if (msg.role == "user") "User" else "Assistant"
                val rawContent = (msg.activeBranch()?.content ?: msg.content).trim()
                val content = if (turnIntent == CloudTurnIntent.CODE_OR_UI_REQUEST) {
                    rawContent.take(6_000)
                } else {
                    sanitizeHistoryContentForNonCodeTurn(rawContent).take(1_800)
                }
                if (content.isNotBlank()) {
                    appendLine("$speaker: $content")
                }
            }
            appendLine()
        }
        if (turnIntent == CloudTurnIntent.QUESTION_OR_DISCUSSION) {
            appendLine("RESPONSE SIZING: Answer the question directly and concisely in plain chat text or short bullets. Do NOT output HTML or code files unless explicitly requested.")
            appendLine()
        }
        appendLine("CURRENT USER MESSAGE:")
        append(userPrompt.trim())
    }.trim()

    companion object {
        const val MAX_CLOUD_OUTPUT_TOKENS = 65_536
        const val MAX_RESEARCH_OUTPUT_TOKENS = 32_768
        private const val MAX_CLOUD_AUTO_CONTINUATIONS = 2
        private const val UI_EMIT_THROTTLE_MS = 55L

        private val LOCATION_MEMORY_REGEX = Regex(
            """\b(live\s+in|lives\s+in|located\s+in|based\s+in|from\s+[A-Z]|city|state|country|address|gps|coordinates)\b""",
            RegexOption.IGNORE_CASE
        )

        private val IDENTITY_QUESTION_REGEX = Regex(
            """\b(who\s+are\s+you|who\s+r\s+u|what(?:'s|\s+is)\s+your\s+name|who\s+made\s+you|who\s+created\s+you|who\s+built\s+you|who\s+developed\s+you|who\s+is\s+your\s+creator|who\s+is\s+mr_gaming1141|tell\s+me\s+about\s+yourself|introduce\s+yourself|tum\s+kaun\s+ho|aap\s+kaun\s+ho|kisne\s+banaya|tera\s+naam)\b""",
            RegexOption.IGNORE_CASE
        )

        private val CONCEPTUAL_QUESTION_REGEX = Regex(
            """^(?:what(?:'s|\s+is|\s+are)|why\s+(?:is|are|does|do)|how\s+(?:does|do)|explain|define|difference\s+between|compare)\b""",
            RegexOption.IGNORE_CASE
        )

        private val EXPLICIT_CODE_ACTION_REGEX = Regex(
            """\b(build|create|make|write|generate|implement|fix|debug|patch|refactor|edit|update|change|modify|design|code\s+a|code\s+me|example\s+code|sample\s+code|snippet|single[\s-]file)\b""",
            RegexOption.IGNORE_CASE
        )

        private val CODE_OR_UI_REQUEST_REGEX = Regex(
            """\b(code|html|css|js|javascript|typescript|kotlin|python|java|sql|cpp|c\+\+|rust|golang|swift|flutter|compose|react|script|program|function|class|component|widget|button|navbar|modal|card|form|dashboard|website|webpage|web\s*app|webapp|app|game|calculator|timer|todo|to-do|build|create|develop|write\s+a\s+script|write\s+code|implement|debug|fix\s+(?:the\s+|this\s+)?(?:bug|code|error|crash|layout|ui)|patch|refactor|continue|resume|finish\s+(?:the\s+)?(?:code|app))\b""",
            RegexOption.IGNORE_CASE
        )

        fun isIdentityQuestion(prompt: String): Boolean {
            val trimmed = prompt.trim()
            if (trimmed.isEmpty() || trimmed.length > 120) return false
            return IDENTITY_QUESTION_REGEX.containsMatchIn(trimmed)
        }

        fun classifyCloudTurnIntent(
            prompt: String,
            hasAttachedCodeOrDoc: Boolean = false,
            hasActiveProjectContext: Boolean = false
        ): CloudTurnIntent {
            val trimmed = prompt.trim()
            if (trimmed.isEmpty() || OxyDiffPatchEngine.isSimpleGreetingOrAck(trimmed)) {
                return CloudTurnIntent.CASUAL_ACK_OR_GREETING
            }
            if (isIdentityQuestion(trimmed)) {
                return CloudTurnIntent.IDENTITY_QUERY
            }
            val lower = trimmed.lowercase()
            if (hasAttachedCodeOrDoc || hasActiveProjectContext) {
                return CloudTurnIntent.CODE_OR_UI_REQUEST
            }
            // Non-code exclusions like "fix my grammar" or "power bank" or "find nearest petrol pump"
            val scrubbed = listOf("barcode", "qr code", "zip code", "pin code", "postal code", "cheat code", "dress code", "fix grammar", "fix my grammar")
                .fold(lower) { acc, term -> acc.replace(term, " ") }
            if (OxyPromptUnderstanding.isTrueLocalPlaceQuery(scrubbed) ||
                OxyPromptUnderstanding.isWeatherQuery(scrubbed) ||
                OxyPromptUnderstanding.extractCurrencyConversion(scrubbed) != null
            ) {
                return CloudTurnIntent.QUESTION_OR_DISCUSSION
            }
            if (CONCEPTUAL_QUESTION_REGEX.containsMatchIn(trimmed) &&
                !EXPLICIT_CODE_ACTION_REGEX.containsMatchIn(trimmed)
            ) {
                return CloudTurnIntent.QUESTION_OR_DISCUSSION
            }
            if (CODE_OR_UI_REQUEST_REGEX.containsMatchIn(scrubbed) || OxyAiEngine.isContinuationRequest(trimmed)) {
                return CloudTurnIntent.CODE_OR_UI_REQUEST
            }
            return CloudTurnIntent.QUESTION_OR_DISCUSSION
        }

        private fun sanitizeHistoryContentForNonCodeTurn(raw: String): String {
            val withoutFencedCode = raw.replace(
                Regex("""```[A-Za-z0-9_+\-#.]*[^\n]*\n[\s\S]*?(?:```|$)"""),
                "[Previous code artifact omitted]"
            )
            return withoutFencedCode.replace(Regex("""\n{3,}"""), "\n\n").trim()
        }

        internal fun selectCloudPrimaryAndFallback(
            deepThinkEnabled: Boolean,
            preferUltraFastStreaming: Boolean = true
        ): Pair<String, String> {
            return if (!deepThinkEnabled && preferUltraFastStreaming) {
                FALLBACK_MODEL_NAME to PRIMARY_MODEL_NAME
            } else {
                PRIMARY_MODEL_NAME to FALLBACK_MODEL_NAME
            }
        }

        private val BROWSE_TRIGGER_REGEX = Regex(
            """\b(search|browse|research|latest|news|today|current|live|price|weather|forecast|compare|top\s+\d+|best\s+\d+|docs|documentation|release|update|who\s+is|what\s+is|near\s+me|find\s+me|website|url|link|summarize\s+https?://)\b""",
            RegexOption.IGNORE_CASE
        )

        private val PURE_CODING_REGEX = Regex(
            """\b(html|css|javascript|kotlin|python|pomodoro|calculator|dashboard|game|master\s+prompt|refactor|debug|fix\s+bug|code|website|web\s+app|ui)\b""",
            RegexOption.IGNORE_CASE
        )

        fun shouldBrowseWebForGoal(goal: String): Boolean {
            val trimmed = goal.trim()
            if (trimmed.isBlank()) return false
            if (trimmed.contains("http://", ignoreCase = true) || trimmed.contains("https://", ignoreCase = true)) {
                return true
            }
            if (BROWSE_TRIGGER_REGEX.containsMatchIn(trimmed)) return true
            if (PURE_CODING_REGEX.containsMatchIn(trimmed)) return false
            return trimmed.length >= 24 && trimmed.contains("?")
        }

        fun shouldAutoRunSideBrainForChatPrompt(prompt: String): Boolean {
            val trimmed = prompt.trim()
            if (trimmed.length < 14) return false
            if (OxyDiffPatchEngine.isSimpleGreetingOrAck(trimmed)) return false
            if (isIdentityQuestion(trimmed)) return false
            if (OxyPromptUnderstanding.isDirectCurrentLocationQuestion(trimmed)) return false
            return true
        }

        internal fun shouldIncludeLocationInCloudPrompt(
            prompt: String,
            toolMode: OxyToolMode = OxyToolMode.AUTO
        ): Boolean {
            val trimmed = prompt.trim()
            if (trimmed.isBlank()) return false
            if (OxyDiffPatchEngine.isSimpleGreetingOrAck(trimmed)) return false
            if (isIdentityQuestion(trimmed)) return false
            if (OxyPromptUnderstanding.isDirectCurrentLocationQuestion(trimmed) ||
                OxyPromptUnderstanding.isLocationCorrectionFollowUp(trimmed)
            ) {
                return true
            }
            if (OxyPromptUnderstanding.isWeatherQuery(trimmed) &&
                OxyPromptUnderstanding.extractWeatherLocation(trimmed).isNullOrBlank()
            ) {
                return true
            }
            val lower = trimmed.lowercase()
            val explicitLocalCue = Regex(
                """\b(near\s+me|around\s+me|around\s+here|nearby|nearest|closest|local\s+time|directions|route\s+to|petrol|hospital|bank|atm|pharmacy|airport|restaurant|cafe|cafes)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(lower)
            if (explicitLocalCue) return true
            if (PURE_CODING_REGEX.containsMatchIn(lower)) return false
            if (toolMode == OxyToolMode.SEARCH || toolMode == OxyToolMode.DEEP_RESEARCH) {
                return Regex(
                    """\b(weather|forecast|news|price|cost|currency|today|current|here|my\s+city|my\s+area|store|shop)\b""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(lower)
            }
            return false
        }

        fun buildSideBrainPrompt(
            goal: String,
            currentUrl: String? = null,
            currentTitle: String? = null,
            currentPageText: String = "",
            webEvidence: String = "",
            userLocation: UserLocationFix? = null
        ): String = buildString {
            val locationHint = if (shouldIncludeLocationInCloudPrompt(goal, OxyToolMode.SEARCH)) {
                OxyPromptUnderstanding.buildCurrentLocationHint(userLocation)
            } else {
                null
            }
            if (!locationHint.isNullOrBlank()) {
                appendLine(locationHint)
                appendLine()
            }
            if (!currentUrl.isNullOrBlank() &&
                currentUrl != ResearchBrowserState.DEFAULT_HOME_URL &&
                currentPageText.isNotBlank()
            ) {
                appendLine("ACTIVE BROWSER TAB:")
                appendLine("Title: ${currentTitle.orEmpty().ifBlank { currentUrl }}")
                appendLine("URL: $currentUrl")
                appendLine("Excerpt:")
                appendLine(currentPageText.take(20_000))
                appendLine()
            }
            if (webEvidence.isNotBlank()) {
                appendLine("LIVE WEB RESEARCH EVIDENCE:")
                appendLine(webEvidence.take(28_000))
                appendLine()
            }
            appendLine("USER MISSION:")
            append(goal.trim())
        }.trim()

        private val HTML_FENCE_REGEX = Regex(
            pattern = """```(?:html|htm)([ \t]+[^\r\n]*)?\r?\n([\s\S]*?)```""",
            options = setOf(RegexOption.IGNORE_CASE)
        )

        /**
         * Detects unfinished code fences or incomplete HTML documents so the UI
         * accurately surfaces the Continue button if an 8192-token response cuts off.
         */
        fun isLikelyTruncatedResponse(text: String): Boolean {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return false
            val fenceCount = Regex("```").findAll(trimmed).count()
            if (fenceCount % 2 == 1) return true
            val hasHtmlOpen = trimmed.contains("<html", ignoreCase = true) ||
                trimmed.contains("<!doctype html", ignoreCase = true)
            if (hasHtmlOpen && !trimmed.contains("</html>", ignoreCase = true)) {
                return true
            }
            return false
        }

        /**
         * Fuses accidental split html/css/js fences and runs OxyCodeStudioEngine repair
         * on HTML documents so Live HTML Preview never hits unclosed styles or broken DOM IDs.
         */
        fun postProcessCloudResponse(rawText: String, userPrompt: String): String {
            val trimmed = rawText.trim()
            if (trimmed.isEmpty()) return trimmed
            val fused = OxyCodeStudioEngine.fuseSplitWebCodeBlocks(trimmed)
            val match = HTML_FENCE_REGEX.find(fused) ?: return fused
            val headerAttrs = match.groupValues[1]
            val htmlSource = match.groupValues[2].trim()
            if (!htmlSource.contains("<html", ignoreCase = true) &&
                !htmlSource.contains("<!doctype html", ignoreCase = true)
            ) {
                return fused
            }
            val repaired = OxyCodeStudioEngine.repairHtmlDocument(htmlSource, userPrompt = userPrompt)
            if (repaired == htmlSource) return fused
            return fused.replaceRange(
                match.range,
                "```html$headerAttrs\n$repaired\n```"
            )
        }

        /**
         * Extracts the outermost JSON object from a structured model response,
         * stripping optional ```json ... ``` markdown fences safely.
         */
        fun extractJsonObject(raw: String): String {
            val trimmed = raw.trim()
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
        }

        /**
         * Categorizes transient/config cloud failures into concise, user-safe trace diagnostics
         * without exposing internal provider names or secrets.
         */
        fun sanitizeCloudErrorForTrace(err: Throwable?): String {
            if (err == null) return "Cloud engine unavailable — switched to local model"
            val msg = collectThrowableText(err)
            return when {
                err is TimeoutCancellationException || err is RequestTimeoutException ||
                    err is java.net.SocketTimeoutException || "timeout" in msg || "timed out" in msg ->
                    "Cloud route timed out — switched to local engine"
                "app check" in msg || "403" in msg || "permission_denied" in msg || "attestation" in msg ->
                    "Cloud verification unavailable (App Check) — switched to local engine"
                err is QuotaExceededException || "429" in msg || "quota" in msg || "rate limit" in msg || "resource_exhausted" in msg ->
                    "Cloud capacity limit reached — switched to local engine"
                "400" in msg || "invalid_argument" in msg ->
                    "Cloud request configuration error — switched to local engine"
                err is java.io.IOException || "unknownhost" in msg || "connect" in msg || "network" in msg ->
                    "Network connection interrupted — switched to local engine"
                "empty stream result" in msg ->
                    "Cloud stream returned empty — switched to local engine"
                else -> "Cloud route unavailable — switched to local engine"
            }
        }

        fun sanitizeSideBrainErrorForUi(err: Throwable?): String {
            if (err == null) return "OXY Research request failed. Please try again."
            val msg = collectThrowableText(err)
            return when {
                "app check" in msg || "403" in msg || "permission_denied" in msg || "attestation" in msg ->
                    "Cloud verification failed (App Check)."
                err is TimeoutCancellationException || err is RequestTimeoutException ||
                    err is java.net.SocketTimeoutException || "timeout" in msg || "timed out" in msg ->
                    "OXY Research timed out. Check your connection and try again."
                err is QuotaExceededException || "429" in msg || "quota" in msg || "rate limit" in msg || "resource_exhausted" in msg ->
                    "Cloud capacity limit reached right now. Wait a few seconds and retry."
                "400" in msg || "invalid_argument" in msg || "404" in msg || "not found" in msg ->
                    "Cloud model rejected the request parameters. Tap retry to run again."
                err is java.io.IOException || "unknownhost" in msg || "connect" in msg || "network" in msg ->
                    "Network error reaching cloud research service. Check Wi-Fi / mobile data and retry."
                "empty stream" in msg ->
                    "OXY Research returned an empty response. Tap retry to run again."
                else -> "OXY Research failed to complete. Check connection or App Check verification and retry."
            }
        }

        private fun collectThrowableText(err: Throwable): String = buildString {
            var cur: Throwable? = err
            var depth = 0
            while (cur != null && depth < 5) {
                append(' ').append(cur::class.java.simpleName).append(' ')
                append(cur.message.orEmpty())
                cur = cur.cause
                depth++
            }
        }.lowercase()
    }
}
