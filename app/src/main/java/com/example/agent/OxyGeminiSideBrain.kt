package com.example.agent

import android.util.Log
import com.example.core.UserLocationFix
import com.example.data.model.CitedSource
import com.example.data.model.OxyToolMode
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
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

private const val SIDE_BRAIN_TAG = "OxyGeminiSideBrain"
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

sealed interface SideBrainResult {
    data class Success(
        val text: String,
        val modelUsed: String,
        val sources: List<CitedSource>
    ) : SideBrainResult

    data class Error(
        val message: String,
        val sources: List<CitedSource> = emptyList()
    ) : SideBrainResult
}

/**
 * Gemini Side Brain powered by Firebase AI Logic (`Firebase.ai` + App Check).
 * Runs inside the background AI Research Browser pipeline alongside local on-device models:
 * - Primary model: `gemini-4-hydrogen` with `ThinkingLevel.LOW`
 * - Automatic transient failover: `gemini-3.5-flash-lite` with `ThinkingLevel.MINIMAL`
 * - Split timeout budget (25s primary -> 35s fallback)
 */
class OxyGeminiSideBrain {

    private val systemPromptContent by lazy {
        content {
            text(
                """
                You are OXY Gemini Side Brain, a high-precision background AI co-processor operating inside OXY's AI Research Browser.
                Rules:
                1. Be sharp, accurate, and directly useful. Never output filler, meta-chatter, or fabricated URLs.
                2. When LIVE BROWSER CONTEXT or WEB RESEARCH EVIDENCE is provided, ground factual claims directly in those sources and cite source titles naturally.
                3. When USER LIVE LOCATION is provided and the query is location-sensitive (weather, local prices, places, time, news), answer specifically for the user's real area.
                4. For interactive web apps / HTML UI requests, emit ONE complete, self-contained ```html fenced block with inline <style> and <script> (zero external CDN files, zero blank screens, every JS DOM ID present in HTML, responsive mobile layout).
                5. For complex Master Prompts or coding bugs, deliver clean production-grade code or a structured actionable blueprint immediately.
                """.trimIndent()
            )
        }
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.35f
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemPromptContent
        )

    private val primaryModel by lazy {
        // gemini-4-hydrogen defaults to HIGH thinking and rejects MINIMAL (HTTP 400); LOW minimizes latency safely.
        createModel(modelName = PRIMARY_MODEL_NAME, level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel(modelName = FALLBACK_MODEL_NAME, level = ThinkingLevel.MINIMAL)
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

    private suspend fun <T> runWithFallback(
        block: suspend (model: GenerativeModel, modelName: String) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel, PRIMARY_MODEL_NAME) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(SIDE_BRAIN_TAG, "Primary $PRIMARY_MODEL_NAME timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back to $FALLBACK_MODEL_NAME", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(SIDE_BRAIN_TAG, "Primary $PRIMARY_MODEL_NAME hit transient error; falling back to $FALLBACK_MODEL_NAME", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel, FALLBACK_MODEL_NAME) }
    }

    /**
     * Executes a full background Side Brain mission inside the AI Research Browser:
     * optionally crawls live web pages via [agentTools], emits live [BrowserResearchEvent]s,
     * and streams Gemini's synthesized answer or code output.
     */
    suspend fun runBackgroundMission(
        goal: String,
        agentTools: OxyAgentTools,
        currentBrowserUrl: String? = null,
        currentBrowserTitle: String? = null,
        currentBrowserText: String? = null,
        userLocation: UserLocationFix? = null,
        forceWebBrowse: Boolean = false,
        onStatus: (String) -> Unit = {},
        onBrowserEvent: (BrowserResearchEvent) -> Unit = {},
        onStreamText: (partialText: String, modelName: String) -> Unit = { _, _ -> }
    ): SideBrainResult {
        val cleanGoal = goal.trim()
        if (cleanGoal.isBlank()) {
            return SideBrainResult.Error("Enter a goal or URL for Gemini Side Brain.")
        }

        val collectedSources = mutableListOf<CitedSource>()
        var webEvidence = ""
        var pageExcerpt = currentBrowserText?.trim().orEmpty()

        val wantsBrowse = forceWebBrowse || shouldBrowseWebForGoal(cleanGoal)
        if (wantsBrowse) {
            onStatus("Gemini Side Brain browsing live web…")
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
                webEvidence = toolResult.toolContext.take(12_000)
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
                pageExcerpt = fetched.second.take(10_000)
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

        return streamGeminiText(
            prompt = assembledPrompt,
            sources = collectedSources.distinctBy { it.url }.take(8),
            onStatus = onStatus,
            onStreamText = onStreamText
        )
    }

    /**
     * Streams a direct Gemini Side Brain response (with split-timeout failover) for any prompt.
     */
    suspend fun streamGeminiText(
        prompt: String,
        sources: List<CitedSource> = emptyList(),
        onStatus: (String) -> Unit = {},
        onStreamText: (partialText: String, modelName: String) -> Unit = { _, _ -> }
    ): SideBrainResult {
        return try {
            val (finalText, usedModel) = runWithFallback { model, modelName ->
                onStatus("Gemini Side Brain ($modelName) synthesizing…")
                val accumulated = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        onStreamText(accumulated.toString(), modelName)
                    }
                }
                accumulated.toString() to modelName
            }
            val cleaned = finalText.trim()
            if (cleaned.isBlank()) {
                SideBrainResult.Error("Gemini Side Brain returned an empty response.", sources)
            } else {
                SideBrainResult.Success(
                    text = cleaned,
                    modelUsed = usedModel,
                    sources = sources
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(SIDE_BRAIN_TAG, "Gemini Side Brain timed out after fallback attempt", e)
            SideBrainResult.Error(
                "Gemini Side Brain timed out. Check your connection and try again.",
                sources
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(SIDE_BRAIN_TAG, "Gemini Side Brain request failed", e)
            SideBrainResult.Error(
                e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Gemini Side Brain request failed.",
                sources
            )
        }
    }

    companion object {
        private val BROWSE_TRIGGER_REGEX = Regex(
            """\b(search|browse|research|latest|news|today|current|live|price|weather|forecast|compare|top\s+\d+|best\s+\d+|docs|documentation|release|update|who\s+is|what\s+is|near\s+me|find\s+me|website|url|link|summarize\s+https?://)\b""",
            RegexOption.IGNORE_CASE
        )

        private val PURE_CODING_REGEX = Regex(
            """\b(html|css|javascript|kotlin|python|pomodoro|calculator|dashboard|game|master\s+prompt|refactor|debug|fix\s+bug|code|website\s+code)\b""",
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
            if (OxyPromptUnderstanding.isDirectCurrentLocationQuestion(trimmed)) return false
            return true
        }

        fun buildSideBrainPrompt(
            goal: String,
            currentUrl: String? = null,
            currentTitle: String? = null,
            currentPageText: String = "",
            webEvidence: String = "",
            userLocation: UserLocationFix? = null
        ): String = buildString {
            val locationHint = OxyPromptUnderstanding.buildCurrentLocationHint(userLocation)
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
                appendLine(currentPageText.take(6_500))
                appendLine()
            }
            if (webEvidence.isNotBlank()) {
                appendLine("LIVE WEB RESEARCH EVIDENCE:")
                appendLine(webEvidence.take(10_000))
                appendLine()
            }
            appendLine("USER MISSION:")
            append(goal.trim())
        }.trim()
    }
}
