package com.example.agent

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.model.AgentPersona
import com.example.data.model.ChatMessage
import com.example.data.model.LocalServerType
import com.example.data.model.MemoryFact
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxySettings
import com.example.data.model.OxyToolMode
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val TAG = "OxyAiEngine"
private const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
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
)

data class GenerationOutcome(
    val fullText: String,
    val engineUsedLabel: String
)

data class ServerPingResult(
    val reachable: Boolean,
    val message: String,
    val latencyMs: Long,
    val discoveredModels: List<String> = emptyList()
)

class OxyAiEngine(
    private val localHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    // Lazy base models initialized only upon first inference (never eagerly at startup)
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
        systemInstructionText: String?
    ): GenerativeModel {
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemInstructionText?.takeIf { it.isNotBlank() }?.let {
                content { text(it) }
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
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
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): GenerationOutcome {
        val systemBlock = buildSystemInstruction(persona, activeMemories)

        return when (settings.engineMode) {
            OxyEngineMode.LOCAL_SERVER -> {
                try {
                    val answer = streamLocalServer(
                        prompt = userPrompt,
                        toolMode = toolMode,
                        toolContext = toolContext,
                        systemInstruction = systemBlock,
                        recentHistory = recentHistory,
                        attachedImage = attachedImage,
                        settings = settings,
                        onTokenDelta = onTokenDelta
                    )
                    val modelTag = settings.localModelName.ifBlank { "oxy-4.1" }
                    val serverTag = when (settings.localServerType) {
                        LocalServerType.OLLAMA -> "Ollama • $modelTag"
                        LocalServerType.OPENAI_COMPAT -> "Local GGUF • $modelTag"
                        LocalServerType.OXY_SERVER -> "OXY Local Server"
                    }
                    GenerationOutcome(fullText = answer, engineUsedLabel = serverTag)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (settings.autoFallbackToCloud) {
                        Log.w(TAG, "Local server unavailable (${e.message}); falling back to zero-key cloud backup")
                        onEngineNotice("Local server offline — using zero-key OXY Cloud Backup")
                        val cloudOutcome = generateWithCloudBackup(
                            userPrompt = userPrompt,
                            toolContext = toolContext,
                            systemBlock = systemBlock,
                            recentHistory = recentHistory,
                            attachedImage = attachedImage,
                            fastOnly = false,
                            onTokenDelta = onTokenDelta
                        )
                        cloudOutcome.copy(engineUsedLabel = "OXY Cloud Backup (Local offline)")
                    } else {
                        val hint = when (settings.localServerType) {
                            LocalServerType.OLLAMA ->
                                "Could not reach Ollama at ${settings.localServerUrl}. Start Ollama with `OLLAMA_HOST=0.0.0.0:11434 ollama serve` or enable Auto-Fallback in Models & Settings."
                            LocalServerType.OPENAI_COMPAT ->
                                "Could not reach local llama-server at ${settings.localServerUrl}. Start Termux `llama-server --port 8080` or enable Auto-Fallback in Models & Settings."
                            LocalServerType.OXY_SERVER ->
                                "Could not reach OXY Server at ${settings.localServerUrl}. Check your LAN IP or enable Auto-Fallback in Models & Settings."
                        }
                        throw IllegalStateException(hint, e)
                    }
                }
            }

            OxyEngineMode.CLOUD_FAST -> {
                generateWithCloudBackup(
                    userPrompt = userPrompt,
                    toolContext = toolContext,
                    systemBlock = systemBlock,
                    recentHistory = recentHistory,
                    attachedImage = attachedImage,
                    fastOnly = true,
                    onTokenDelta = onTokenDelta
                )
            }

            OxyEngineMode.CLOUD_PRO -> {
                generateWithCloudBackup(
                    userPrompt = userPrompt,
                    toolContext = toolContext,
                    systemBlock = systemBlock,
                    recentHistory = recentHistory,
                    attachedImage = attachedImage,
                    fastOnly = false,
                    onTokenDelta = onTokenDelta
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
        onTokenDelta: suspend (String) -> Unit
    ): GenerationOutcome {
        val fallback = createGeminiModel(
            modelName = FALLBACK_MODEL_NAME,
            level = ThinkingLevel.MINIMAL,
            systemInstructionText = systemBlock
        )
        if (fastOnly) {
            val text = streamWithGemini(
                model = fallback,
                userPrompt = userPrompt,
                toolContext = toolContext,
                recentHistory = recentHistory,
                attachedImage = attachedImage,
                timeoutMs = FALLBACK_TIMEOUT_MS,
                onTokenDelta = onTokenDelta
            )
            return GenerationOutcome(fullText = text, engineUsedLabel = "OXY 4.1 Mini")
        }

        val primary = createGeminiModel(
            modelName = PRIMARY_MODEL_NAME,
            level = ThinkingLevel.LOW,
            systemInstructionText = systemBlock
        )
        return try {
            val text = streamWithGemini(
                model = primary,
                userPrompt = userPrompt,
                toolContext = toolContext,
                recentHistory = recentHistory,
                attachedImage = attachedImage,
                timeoutMs = PRIMARY_TIMEOUT_MS,
                onTokenDelta = onTokenDelta
            )
            GenerationOutcome(fullText = text, engineUsedLabel = "OXY 4.1 Cloud")
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over to $FALLBACK_MODEL_NAME", e)
            val fallbackText = streamWithGemini(
                model = fallback,
                userPrompt = userPrompt,
                toolContext = toolContext,
                recentHistory = recentHistory,
                attachedImage = attachedImage,
                timeoutMs = FALLBACK_TIMEOUT_MS,
                onTokenDelta = onTokenDelta
            )
            GenerationOutcome(fullText = fallbackText, engineUsedLabel = "OXY 4.1 Mini (failover)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; failing over to $FALLBACK_MODEL_NAME", e)
            val fallbackText = streamWithGemini(
                model = fallback,
                userPrompt = userPrompt,
                toolContext = toolContext,
                recentHistory = recentHistory,
                attachedImage = attachedImage,
                timeoutMs = FALLBACK_TIMEOUT_MS,
                onTokenDelta = onTokenDelta
            )
            GenerationOutcome(fullText = fallbackText, engineUsedLabel = "OXY 4.1 Mini (failover)")
        }
    }

    private suspend fun streamWithGemini(
        model: GenerativeModel,
        userPrompt: String,
        toolContext: String,
        recentHistory: List<ChatMessage>,
        attachedImage: Bitmap?,
        timeoutMs: Long,
        onTokenDelta: suspend (String) -> Unit
    ): String {
        val promptPayload = buildString {
            if (toolContext.isNotBlank()) {
                appendLine("=== LIVE TOOL CONTEXT ===")
                appendLine(toolContext)
                appendLine("=== END TOOL CONTEXT ===")
                appendLine()
            }
            append(userPrompt)
        }

        val chatHistory: List<Content> = recentHistory
            .takeLast(10)
            .filter { it.content.isNotBlank() }
            .map { msg ->
                val role = if (msg.role == "assistant") "model" else "user"
                content(role) { text(msg.content.take(3000)) }
            }

        val userTurnContent = content("user") {
            if (attachedImage != null) {
                image(attachedImage)
            }
            text(promptPayload)
        }

        return withTimeout(timeoutMs) {
            val accumulated = StringBuilder()
            val chat = model.startChat(history = chatHistory)
            chat.sendMessageStream(userTurnContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onTokenDelta(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    private fun buildSystemInstruction(
        persona: AgentPersona,
        activeMemories: List<MemoryFact>
    ): String = buildString {
        appendLine(persona.systemPrompt.trim())
        appendLine()
        appendLine("AGENT FORMATTING RULES:")
        appendLine("- Use clean Markdown headings, bullet lists, and bold highlights where helpful.")
        appendLine("- Put all source code inside fenced Markdown blocks with language tags (e.g., ```kotlin, ```python, ```html).")
        appendLine("- When building interactive web UIs, calculators, or mini-apps, provide a single self-contained ```html file with embedded CSS and JS so OXY 4.1's Live Preview renders it immediately.")
        appendLine("- When live tool context (web search, webpage text, GitHub repo, or attached document) is provided, ground your answer in it accurately and cite URLs.")
        if (activeMemories.isNotEmpty()) {
            appendLine()
            appendLine("PERSISTENT USER MEMORY BANK (apply naturally when relevant):")
            activeMemories.take(15).forEach { mem ->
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
    ): String = withContext(Dispatchers.IO) {
        val url = settings.localServerUrl.trim()
        require(url.startsWith("http://") || url.startsWith("https://")) {
            "Invalid local server URL. Enter a full http:// or https:// address in Models & Settings."
        }

        val encodedImageBase64 = attachedImage?.let { bmp ->
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        }

        val combinedPrompt = if (toolContext.isNotBlank()) {
            "CONTEXT:\n$toolContext\n\nUSER:\n$prompt"
        } else {
            prompt
        }

        val modelName = settings.localModelName.ifBlank { "oxy-4.1" }

        val jsonPayload = when (settings.localServerType) {
            LocalServerType.OXY_SERVER -> {
                val historyArr = JSONArray()
                val paired = recentHistory.takeLast(10)
                var i = 0
                while (i < paired.size) {
                    val userMsg = paired[i]
                    val nextMsg = paired.getOrNull(i + 1)
                    if (userMsg.role == "user" && nextMsg?.role == "assistant") {
                        historyArr.put(JSONObject().apply {
                            put("q", userMsg.content.take(500))
                            put("a", nextMsg.content.take(500))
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
                    recentHistory.takeLast(8).forEach { msg ->
                        put(JSONObject().apply {
                            put("role", if (msg.role == "assistant") "assistant" else "user")
                            put("content", msg.content.take(2000))
                        })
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
                }
            }

            LocalServerType.OPENAI_COMPAT -> {
                val messagesArr = JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemInstruction)
                    })
                    recentHistory.takeLast(8).forEach { msg ->
                        put(JSONObject().apply {
                            put("role", if (msg.role == "assistant") "assistant" else "user")
                            put("content", msg.content.take(2000))
                        })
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
                    put("temperature", 0.7)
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
                    answer
                }

                LocalServerType.OLLAMA -> {
                    val accumulated = StringBuilder()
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
                        }
                    }
                    accumulated.toString()
                }

                LocalServerType.OPENAI_COMPAT -> {
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    if (!contentType.contains("event-stream")) {
                        // Some local servers reply with plain JSON even when stream=true
                        val raw = body.string().trim()
                        if (raw.startsWith("{")) {
                            val parsed = JSONObject(raw)
                            val text = parsed.optJSONArray("choices")
                                ?.optJSONObject(0)
                                ?.optJSONObject("message")
                                ?.optString("content")
                                .orEmpty()
                            if (text.isNotBlank()) {
                                onTokenDelta(text)
                                return@withContext text
                            }
                        }
                        // Otherwise parse as SSE lines
                        val fallbackAcc = StringBuilder()
                        raw.lines().forEach { ln ->
                            extractOpenAiSseDelta(ln)?.let {
                                fallbackAcc.append(it)
                                onTokenDelta(fallbackAcc.toString())
                            }
                        }
                        return@withContext fallbackAcc.toString()
                    }

                    val accumulated = StringBuilder()
                    val source = body.source()
                    while (!source.exhausted()) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        val trimmed = line.trim()
                        if (trimmed == "data: [DONE]") break
                        val delta = extractOpenAiSseDelta(trimmed)
                        if (!delta.isNullOrEmpty()) {
                            accumulated.append(delta)
                            onTokenDelta(accumulated.toString())
                        }
                    }
                    accumulated.toString()
                }
            }
        }
    }

    private fun extractOpenAiSseDelta(line: String): String? {
        if (!line.startsWith("data:")) return null
        val jsonStr = line.removePrefix("data:").trim()
        if (jsonStr.isEmpty() || jsonStr == "[DONE]") return null
        return runCatching {
            val obj = JSONObject(jsonStr)
            val choice = obj.optJSONArray("choices")?.optJSONObject(0) ?: return@runCatching null
            choice.optJSONObject("delta")?.optString("content")?.takeIf { it.isNotEmpty() }
                ?: choice.optJSONObject("message")?.optString("content")?.takeIf { it.isNotEmpty() }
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
                    // Fallback to llama.cpp /health endpoint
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
}
