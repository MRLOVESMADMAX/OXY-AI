package com.example.agent

import android.content.Context
import android.util.Log
import com.example.data.model.ChatMessage
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "OxyOnDeviceRunner"

data class OnDeviceGenerationResult(
    val text: String,
    val truncatedLikely: Boolean,
    val loadedBudgetTokens: Int
)

/**
 * 100% offline in-app LLM inference runner powered by MediaPipe Tasks GenAI (LiteRT).
 * Executes downloaded .task / .bin / .litertlm models directly on-device with zero cloud & zero API keys.
 */
class OxyOnDeviceRunner(context: Context) {
    private val appContext = context.applicationContext
    private val engineMutex = Mutex()

    private var loadedModelPath: String? = null
    private var loadedRequestedTokens: Int = -1
    private var loadedActualBudget: Int = 1280
    private var llmInference: LlmInference? = null

    suspend fun generateReplyStream(
        modelPath: String,
        systemInstruction: String,
        recentHistory: List<ChatMessage>,
        userPrompt: String,
        contextLength: Int,
        temperature: Float,
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): OnDeviceGenerationResult = withContext(Dispatchers.IO) {
        val modelFile = File(modelPath)
        require(modelFile.exists() && modelFile.length() > 0L) {
            "On-device model file not found. Download a .task model in Models & Settings first."
        }
        if (modelFile.extension.equals("gguf", ignoreCase = true)) {
            throw IllegalStateException(
                ".gguf weights run via Termux llama-server (16K ctx) or Ollama! Either switch to a downloaded .task model for direct in-app inference, or launch the generated Termux script in Models & Settings."
            )
        }

        engineMutex.withLock {
            val engine = getOrCreateEngine(
                modelFile = modelFile,
                requestedMaxTokens = contextLength.coerceIn(1024, 8192)
            )
            val actualBudget = loadedActualBudget.coerceAtLeast(1024)

            val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
                .setTemperature(temperature.coerceIn(0.0f, 1.5f))
                .setTopK(40)
                .setTopP(0.9f)
                .build()

            val formattedPrompt = buildBudgetedChatTemplatePrompt(
                systemInstruction = systemInstruction,
                recentHistory = recentHistory,
                userPrompt = userPrompt,
                totalKvBudgetTokens = actualBudget
            )

            LlmInferenceSession.createFromOptions(engine, sessionOptions).use { session ->
                val accumulated = StringBuilder()
                val job = currentCoroutineContext()[Job]
                session.addQueryChunk(formattedPrompt)

                val future = session.generateResponseAsync { partialResult, _ ->
                    if (!partialResult.isNullOrEmpty()) {
                        accumulated.append(partialResult)
                        val snapshot = accumulated.toString()
                        runBlocking {
                            onTokenDelta(snapshot)
                        }
                    }
                }

                val cancelHandle = job?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) {
                        runCatching { future.cancel(true) }
                    }
                }

                try {
                    val result = future.get()
                    val finalStr = result.takeIf { !it.isNullOrBlank() } ?: accumulated.toString()
                    if (finalStr.length > accumulated.length) {
                        onTokenDelta(finalStr)
                    }
                    val approxUsedTokens = ((formattedPrompt.length + finalStr.length) / 3.2f).toInt()
                    val truncated = approxUsedTokens >= (actualBudget * 0.88f).toInt() ||
                        looksTruncatedMidReply(finalStr)
                    OnDeviceGenerationResult(
                        text = finalStr,
                        truncatedLikely = truncated,
                        loadedBudgetTokens = actualBudget
                    )
                } finally {
                    cancelHandle?.dispose()
                }
            }
        }
    }

    private fun getOrCreateEngine(modelFile: File, requestedMaxTokens: Int): LlmInference {
        val existing = llmInference
        if (existing != null && loadedModelPath == modelFile.absolutePath && loadedRequestedTokens == requestedMaxTokens) {
            return existing
        }

        runCatching { llmInference?.close() }
        llmInference = null

        val candidateBudgets = listOf(requestedMaxTokens, 8192, 4096, 2048, 1280, 1024)
            .filter { it <= requestedMaxTokens || it <= 4096 }
            .distinct()
        var lastError: Throwable? = null

        for (budget in candidateBudgets) {
            try {
                val options = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(modelFile.absolutePath)
                    .setMaxTokens(budget)
                    .build()
                val created = LlmInference.createFromOptions(appContext, options)
                llmInference = created
                loadedModelPath = modelFile.absolutePath
                loadedRequestedTokens = requestedMaxTokens
                loadedActualBudget = budget
                Log.i(TAG, "Loaded on-device model ${modelFile.name} with maxTokens=$budget (requested=$requestedMaxTokens)")
                return created
            } catch (t: Throwable) {
                lastError = t
                Log.w(TAG, "LlmInference init attempt with maxTokens=$budget failed: ${t.message}")
            }
        }

        val detail = lastError?.localizedMessage ?: "Unsupported ABI or insufficient RAM"
        throw IllegalStateException(
            "Unable to start on-device engine for ${modelFile.name} ($detail). Try OXY Feather (SmolLM 135M .task) or Termux llama-server.",
            lastError
        )
    }

    fun shutdown() {
        runCatching { llmInference?.close() }
        llmInference = null
        loadedModelPath = null
        loadedRequestedTokens = -1
        loadedActualBudget = 1280
    }

    companion object {
        internal fun buildBudgetedChatTemplatePrompt(
            systemInstruction: String,
            recentHistory: List<ChatMessage>,
            userPrompt: String,
            totalKvBudgetTokens: Int
        ): String {
            // Reserve ~45% of KV-cache tokens for generated answer so output never starves mid-sentence.
            val reserveOutputTokens = (totalKvBudgetTokens * 0.45f).toInt().coerceAtLeast(384)
            val inputBudgetChars = ((totalKvBudgetTokens - reserveOutputTokens).coerceAtLeast(300) * 3.0f).toInt()

            val systemMax = (inputBudgetChars * 0.22f).toInt().coerceIn(220, 1600)
            val trimmedSystem = systemInstruction.trim().take(systemMax)

            val promptMax = (inputBudgetChars * 0.58f).toInt().coerceIn(400, 6000)
            val trimmedPrompt = userPrompt.trim().take(promptMax)

            val remainingForHistory = (inputBudgetChars - trimmedSystem.length - trimmedPrompt.length - 160)
                .coerceAtLeast(0)

            val fittedHistory = mutableListOf<ChatMessage>()
            var usedHistoryChars = 0
            val perTurnCap = (remainingForHistory / 2).coerceIn(220, 1200)

            for (msg in recentHistory.asReversed()) {
                if (msg.content.isBlank()) continue
                val clipped = msg.content.trim().take(perTurnCap)
                val cost = clipped.length + 32
                if (usedHistoryChars + cost > remainingForHistory) break
                fittedHistory.add(msg.copy(content = clipped))
                usedHistoryChars += cost
            }
            fittedHistory.reverse()

            return buildString {
                appendLine("<|im_start|>system")
                appendLine(trimmedSystem)
                appendLine("<|im_end|>")
                fittedHistory.forEach { msg ->
                    val role = if (msg.role == "assistant") "assistant" else "user"
                    appendLine("<|im_start|>$role")
                    appendLine(msg.content)
                    appendLine("<|im_end|>")
                }
                appendLine("<|im_start|>user")
                appendLine(trimmedPrompt)
                appendLine("<|im_end|>")
                appendLine("<|im_start|>assistant")
            }
        }

        internal fun looksTruncatedMidReply(text: String): Boolean {
            val trimmed = text.trimEnd()
            if (trimmed.isEmpty()) return false
            val fenceCount = Regex("```").findAll(trimmed).count()
            if (fenceCount % 2 == 1) return true
            val lastChar = trimmed.last()
            return lastChar == ',' || lastChar == ':' || lastChar == ';' || lastChar == '-' || lastChar == '('
        }
    }
}
