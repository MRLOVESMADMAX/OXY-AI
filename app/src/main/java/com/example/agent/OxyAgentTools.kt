package com.example.agent

import android.graphics.Bitmap
import com.example.core.UserLocationFix
import com.example.data.model.AgentTraceStep
import com.example.data.model.AttachedDocument
import com.example.data.model.ChatMessage
import com.example.data.model.CitedSource
import com.example.data.model.OxyToolMode
import com.example.data.model.TraceStepStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class ToolExecutionResult(
    val toolContext: String,
    val sources: List<CitedSource>,
    val effectiveMode: OxyToolMode,
    val directVerifiedReply: String? = null,
    val directVerifiedLabel: String? = null
)

class OxyAgentTools(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    private val urlRegex = Regex("""https?://[^\s<>()"\]]+""", RegexOption.IGNORE_CASE)
    private val githubRegex = Regex("""github\.com/([A-Za-z0-9_.\-]+)/([A-Za-z0-9_.\-]+)""", RegexOption.IGNORE_CASE)
    // High-precision live web triggers only — avoids hijacking simple coding/math/QA prompts
    // like "binary search in python", "update this function", or "what is electric current".
    private val liveWebSearchPhrases = listOf(
        "latest news", "news today", "breaking news", "today's news", "todays news",
        "latest ai", "latest update", "latest release", "latest version",
        "weather in", "weather near", "weather today", "forecast",
        "live score", "match score", "cricket score", "football score",
        "price of", "stock price", "share price", "gold price", "bitcoin price", "current price",
        "trending", "who won", "what happened", "search the web", "search online", "google ",
        "look up", "changelog", "2025", "2026"
    )

    private val deepResearchPhrases = listOf(
        "deep research", "deep dive", "research", "research about", "research on", "investigate",
        "browse and find", "browse the web", "open browser", "use browser", "find sources on"
    )

    fun resolveEffectiveMode(
        prompt: String,
        requestedMode: OxyToolMode,
        hasImage: Boolean,
        attachedDocument: AttachedDocument?,
        recentHistory: List<ChatMessage> = emptyList()
    ): OxyToolMode {
        val isBrowserAction = OxyPromptUnderstanding.isBrowserActionPrompt(prompt)
        val effectivePrompt = OxyPromptUnderstanding.resolveEffectiveSearchQuery(prompt, recentHistory)
        val detectedUrl = urlRegex.find(prompt)?.value?.trimEnd('.', ',', ')', ';')
        val isGitHubUrl = detectedUrl != null && githubRegex.containsMatchIn(detectedUrl)
        val lower = effectivePrompt.lowercase(Locale.ROOT)
        val wantsDeepResearch = requestedMode == OxyToolMode.DEEP_RESEARCH ||
            (requestedMode == OxyToolMode.AUTO && detectedUrl == null && !hasImage && attachedDocument == null &&
                (isBrowserAction ||
                    (OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, deepResearchPhrases) &&
                        !isLocalPoiQuery(effectivePrompt))))
        val isPureCodingWithoutWebCues = OxyPromptUnderstanding.isCodingPrompt(lower) &&
            !OxyPromptUnderstanding.containsAnyWordOrPhrase(
                lower,
                listOf("latest news", "news today", "weather", "forecast", "price", "search the web", "search online", "google ", "look up", "changelog", "release", "latest version")
            )
        val hasLiveSearchIntent = (!isPureCodingWithoutWebCues && OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, liveWebSearchPhrases)) ||
            (OxyPromptUnderstanding.containsWord(lower, "latest") && OxyPromptUnderstanding.containsWord(lower, "news")) ||
            OxyPromptUnderstanding.isWeatherQuery(effectivePrompt) ||
            OxyPromptUnderstanding.extractCurrencyConversion(effectivePrompt) != null ||
            isLocalPoiQuery(effectivePrompt)
        val wantsSearch = requestedMode == OxyToolMode.SEARCH ||
            (requestedMode == OxyToolMode.AUTO && detectedUrl == null && !hasImage && attachedDocument == null &&
                hasLiveSearchIntent)

        return when {
            wantsDeepResearch -> OxyToolMode.DEEP_RESEARCH
            requestedMode == OxyToolMode.GITHUB || (requestedMode == OxyToolMode.AUTO && isGitHubUrl) -> OxyToolMode.GITHUB
            requestedMode == OxyToolMode.LINK || (requestedMode == OxyToolMode.AUTO && detectedUrl != null && !isGitHubUrl) -> OxyToolMode.LINK
            wantsSearch -> OxyToolMode.SEARCH
            requestedMode == OxyToolMode.IMAGE || hasImage -> OxyToolMode.IMAGE
            else -> OxyToolMode.AUTO
        }
    }

    suspend fun fetchReadableWebPageForBrowser(url: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        if (!OxyBrowserUrlSanitizer.isSafeHttpUrl(url)) return@withContext null
        val out = fetchWebPage(url)
        if (out.error != null || out.summary.isBlank()) {
            null
        } else {
            val title = out.sources.firstOrNull()?.title?.ifBlank { OxyBrowserUrlSanitizer.extractDisplayDomain(url) }
                ?: OxyBrowserUrlSanitizer.extractDisplayDomain(url)
            title to out.summary
        }
    }

    fun needsUserLocationForPrompt(
        prompt: String,
        recentHistory: List<ChatMessage> = emptyList()
    ): Boolean {
        if (OxyPromptUnderstanding.isDirectCurrentLocationQuestion(prompt)) return true
        if (OxyPromptUnderstanding.isLocationCorrectionFollowUp(prompt)) return true
        val effectivePrompt = OxyPromptUnderstanding.resolveEffectiveSearchQuery(prompt, recentHistory)
        if (OxyPromptUnderstanding.isWeatherQuery(effectivePrompt)) {
            return OxyPromptUnderstanding.extractWeatherLocation(effectivePrompt).isBlank()
        }
        if (!isLocalPoiQuery(effectivePrompt)) return false
        val lower = effectivePrompt.lowercase(Locale.ROOT)
        val explicitSelfLocation = Regex(
            """\b(near\s+me|around\s+me|close\s+to\s+me|closest\s+to\s+me|nearest\s+to\s+me|to\s+me|by\s+me|from\s+me|near\s+here|around\s+here|from\s+here|right\s+here|my\s+location|my\s+current\s+location|current\s+location|in\s+my\s+area|my\s+area|this\s+area|my\s+city)\b"""
        ).containsMatchIn(lower)
        if (explicitSelfLocation) return true
        val targets = extractNearTargets(effectivePrompt)
        return targets.any { it.locality.isBlank() }
    }

    /**
     * Fast zero-key HTTPS approximate IP geolocation fallback used ONLY when live device GPS
     * is unavailable or permission hasn't been granted yet, so OXY always knows the user's real city/region.
     */
    suspend fun lookupApproxLocationByIp(): UserLocationFix? = withContext(Dispatchers.IO) {
        lookupApproxLocationByIpBlocking()
    }

    private fun lookupApproxLocationByIpBlocking(): UserLocationFix? {
        // Primary: geojs.io (fast, no API key, HTTPS)
        runCatching {
            val req = Request.Builder()
                .url("https://get.geojs.io/v1/ip/geo.json")
                .header("User-Agent", "OXY-4.1-Android-Agent")
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
            if (body.isNotBlank()) {
                val root = JSONObject(body)
                val lat = root.optString("latitude", "").toDoubleOrNull()
                val lon = root.optString("longitude", "").toDoubleOrNull()
                if (lat != null && lon != null && lat.isFinite() && lon.isFinite() && !(lat == 0.0 && lon == 0.0)) {
                    val city = root.optString("city", "").trim()
                    val region = root.optString("region", "").trim()
                    val country = root.optString("country", "").trim()
                    val label = listOf(city, region, country)
                        .filter { it.isNotBlank() }
                        .distinct()
                        .take(2)
                        .joinToString(", ")
                    return UserLocationFix(
                        latitude = lat,
                        longitude = lon,
                        label = label,
                        isApproximate = true
                    )
                }
            }
        }
        // Fallback: ipwho.is (HTTPS, no API key)
        return runCatching {
            val req = Request.Builder()
                .url("https://ipwho.is/")
                .header("User-Agent", "OXY-4.1-Android-Agent")
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
            if (body.isBlank()) return@runCatching null
            val root = JSONObject(body)
            if (!root.optBoolean("success", true)) return@runCatching null
            val lat = root.optDouble("latitude", Double.NaN)
            val lon = root.optDouble("longitude", Double.NaN)
            if (!lat.isFinite() || !lon.isFinite() || (lat == 0.0 && lon == 0.0)) return@runCatching null
            val city = root.optString("city", "").trim()
            val region = root.optString("region", "").trim()
            val country = root.optString("country", "").trim()
            val label = listOf(city, region, country)
                .filter { it.isNotBlank() }
                .distinct()
                .take(2)
                .joinToString(", ")
            UserLocationFix(
                latitude = lat,
                longitude = lon,
                label = label,
                isApproximate = true
            )
        }.getOrNull()
    }

    suspend fun reverseGeocodeArea(lat: Double, lon: Double): String = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://nominatim.openstreetmap.org/reverse?lat=$lat&lon=$lon&format=json&zoom=14&addressdetails=1")
                .header("User-Agent", "OXY-4.1-Android-Agent (OpenSource Android AI; mr_gaming1141@github.com)")
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
            if (body.isBlank()) return@runCatching ""
            val root = JSONObject(body)
            val addr = root.optJSONObject("address")
            val primary = addr?.optString("suburb", "")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("neighbourhood", "")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("quarter", "")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("town", "")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("village", "")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("city_district", "")?.takeIf { it.isNotBlank() }
                ?: ""
            val city = addr?.optString("city", "")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("state_district", "")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("state", "")?.takeIf { it.isNotBlank() }
                ?: ""
            listOf(primary, city)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")
                .ifBlank { root.optString("display_name", "").split(",").take(2).joinToString(",").trim() }
        }.getOrDefault("")
    }

    suspend fun executeTools(
        prompt: String,
        requestedMode: OxyToolMode,
        hasImage: Boolean,
        attachedDocument: AttachedDocument?,
        isOnline: Boolean = true,
        recentHistory: List<ChatMessage> = emptyList(),
        userLocation: UserLocationFix? = null,
        attachedImage: Bitmap? = null,
        onBrowserEvent: suspend (BrowserResearchEvent) -> Unit = {},
        onTraceUpdate: suspend (AgentTraceStep) -> Unit
    ): ToolExecutionResult = withContext(Dispatchers.IO) {
        val detectedUrl = urlRegex.find(prompt)?.value?.trimEnd('.', ',', ')', ';')
        val effectivePrompt = OxyPromptUnderstanding.resolveEffectiveSearchQuery(prompt, recentHistory)
        val effectiveMode = resolveEffectiveMode(prompt, requestedMode, hasImage, attachedDocument, recentHistory)

        val contextBuilder = StringBuilder()
        val sources = mutableListOf<CitedSource>()
        var directVerifiedReply: String? = null
        var directVerifiedLabel: String? = null

        if (attachedDocument != null) {
            val start = System.currentTimeMillis()
            onTraceUpdate(
                AgentTraceStep(
                    title = "Document Analyzer",
                    detail = "Inspecting ${attachedDocument.fileName} (${formatBytes(attachedDocument.sizeBytes)})",
                    status = TraceStepStatus.RUNNING
                )
            )
            contextBuilder.appendLine("ATTACHED FILE (${attachedDocument.fileName}, ${attachedDocument.mimeType}):")
            contextBuilder.appendLine(attachedDocument.extractedText.take(24_000))
            contextBuilder.appendLine()
            onTraceUpdate(
                AgentTraceStep(
                    title = "Document Analyzer",
                    detail = "Loaded ${attachedDocument.fileName} (${attachedDocument.extractedText.length} chars)",
                    status = TraceStepStatus.DONE,
                    durationMs = System.currentTimeMillis() - start
                )
            )
        }

        if (!isOnline && (effectiveMode == OxyToolMode.SEARCH ||
                effectiveMode == OxyToolMode.DEEP_RESEARCH ||
                effectiveMode == OxyToolMode.LINK ||
                effectiveMode == OxyToolMode.GITHUB)
        ) {
            onTraceUpdate(
                AgentTraceStep(
                    title = "Offline Execution",
                    detail = if (requestedMode == OxyToolMode.AUTO) {
                        "Device offline — answering directly with local .task model"
                    } else {
                        "Device offline — skipped ${effectiveMode.label}; answering locally"
                    },
                    status = TraceStepStatus.DONE,
                    durationMs = 2L
                )
            )
            return@withContext ToolExecutionResult(
                toolContext = contextBuilder.toString().trim(),
                sources = emptyList(),
                effectiveMode = OxyToolMode.AUTO
            )
        }

        when (effectiveMode) {
            OxyToolMode.DEEP_RESEARCH -> {
                val searchStart = System.currentTimeMillis()
                val searchUrl = OxyBrowserUrlSanitizer.buildSearchUrl(effectivePrompt)
                onBrowserEvent(BrowserResearchEvent.SearchStarted(effectivePrompt, searchUrl))
                onTraceUpdate(
                    AgentTraceStep(
                        title = "AI Research Browser",
                        detail = "Searching web for \"${effectivePrompt.take(65)}\"…",
                        status = TraceStepStatus.RUNNING
                    )
                )
                val searchResult = performWebSearch(effectivePrompt, userLocation)
                val searchElapsed = System.currentTimeMillis() - searchStart
                if (searchResult.error == null && searchResult.sources.isNotEmpty()) {
                    contextBuilder.appendLine("DEEP RESEARCH SEARCH SNIPPETS:")
                    contextBuilder.appendLine(searchResult.summary)
                    contextBuilder.appendLine()
                    sources.addAll(searchResult.sources)
                    val discoveredEntries = searchResult.sources.map { src ->
                        ResearchPageEntry(
                            url = src.url,
                            title = src.title.ifBlank { OxyBrowserUrlSanitizer.extractDisplayDomain(src.url) },
                            status = ResearchPageStatus.DISCOVERED
                        )
                    }
                    onBrowserEvent(BrowserResearchEvent.SourcesDiscovered(discoveredEntries))
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "AI Research Browser",
                            detail = searchResult.shortStatus,
                            status = TraceStepStatus.DONE,
                            durationMs = searchElapsed
                        )
                    )

                    val readStart = System.currentTimeMillis()
                    val topUrls = searchResult.sources
                        .distinctBy { runCatching { java.net.URI(it.url).host?.removePrefix("www.").orEmpty() }.getOrDefault(it.url) }
                        .take(4)
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Browsing Sources",
                            detail = "Opening & reading top ${topUrls.size} pages in parallel…",
                            status = TraceStepStatus.RUNNING
                        )
                    )

                    val fetchedPages = coroutineScope {
                        topUrls.map { src ->
                            async {
                                onBrowserEvent(BrowserResearchEvent.ReadingPage(src.url, src.title))
                                val pageOut = fetchWebPage(src.url)
                                if (pageOut.error == null && pageOut.summary.isNotBlank()) {
                                    onBrowserEvent(
                                        BrowserResearchEvent.PageExtracted(
                                            url = src.url,
                                            title = src.title,
                                            extractedText = pageOut.summary
                                        )
                                    )
                                } else {
                                    onBrowserEvent(
                                        BrowserResearchEvent.PageFailed(
                                            url = src.url,
                                            reason = pageOut.error ?: "Unreadable page"
                                        )
                                    )
                                }
                                src to pageOut
                            }
                        }.awaitAll()
                    }

                    var successCount = 0
                    fetchedPages.forEachIndexed { idx, (src, pageOut) ->
                        if (pageOut.error == null && pageOut.summary.isNotBlank()) {
                            successCount++
                            contextBuilder.appendLine("--- SOURCE ${idx + 1}: ${src.title} (${src.url}) ---")
                            contextBuilder.appendLine(pageOut.summary.take(4500))
                            contextBuilder.appendLine()
                        }
                    }

                    val readSummary = "Read $successCount of ${topUrls.size} web pages"
                    onBrowserEvent(BrowserResearchEvent.ResearchFinished(readSummary))
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Browsing Sources",
                            detail = readSummary,
                            status = if (successCount > 0) TraceStepStatus.DONE else TraceStepStatus.ERROR,
                            durationMs = System.currentTimeMillis() - readStart
                        )
                    )
                } else {
                    contextBuilder.appendLine("DEEP RESEARCH NOTE: ${searchResult.error ?: "No results found"}")
                    onBrowserEvent(BrowserResearchEvent.ResearchFinished("Search finished with limited snippets"))
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "AI Research Browser",
                            detail = searchResult.error ?: "No web sources reachable",
                            status = TraceStepStatus.ERROR,
                            durationMs = searchElapsed
                        )
                    )
                }
            }

            OxyToolMode.GITHUB -> {
                val targetUrl = detectedUrl
                if (targetUrl != null && githubRegex.containsMatchIn(targetUrl)) {
                    val start = System.currentTimeMillis()
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "GitHub Repo Explorer",
                            detail = "Querying repository metadata, file tree & README…",
                            status = TraceStepStatus.RUNNING
                        )
                    )
                    val ghResult = fetchGitHubRepo(targetUrl)
                    val elapsed = System.currentTimeMillis() - start
                    if (ghResult.error == null) {
                        contextBuilder.appendLine("GITHUB REPOSITORY DATA:")
                        contextBuilder.appendLine(ghResult.summary)
                        sources.addAll(ghResult.sources)
                        onTraceUpdate(
                            AgentTraceStep(
                                title = "GitHub Repo Explorer",
                                detail = ghResult.shortStatus,
                                status = TraceStepStatus.DONE,
                                durationMs = elapsed
                            )
                        )
                    } else {
                        contextBuilder.appendLine("GITHUB TOOL NOTE: ${ghResult.error}")
                        onTraceUpdate(
                            AgentTraceStep(
                                title = "GitHub Repo Explorer",
                                detail = ghResult.error,
                                status = TraceStepStatus.ERROR,
                                durationMs = elapsed
                            )
                        )
                    }
                } else {
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "GitHub Repo Explorer",
                            detail = "No GitHub URL found in prompt; answering directly",
                            status = TraceStepStatus.DONE,
                            durationMs = 5L
                        )
                    )
                }
            }

            OxyToolMode.LINK -> {
                val targetUrl = detectedUrl
                if (targetUrl != null) {
                    val start = System.currentTimeMillis()
                    onBrowserEvent(BrowserResearchEvent.ReadingPage(targetUrl, OxyBrowserUrlSanitizer.extractDisplayDomain(targetUrl)))
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Web Link Reader",
                            detail = "Fetching & extracting readable content from $targetUrl",
                            status = TraceStepStatus.RUNNING
                        )
                    )
                    val linkResult = fetchWebPage(targetUrl)
                    val elapsed = System.currentTimeMillis() - start
                    if (linkResult.error == null) {
                        contextBuilder.appendLine("WEBPAGE CONTENT ($targetUrl):")
                        contextBuilder.appendLine(linkResult.summary)
                        sources.addAll(linkResult.sources)
                        onBrowserEvent(
                            BrowserResearchEvent.PageExtracted(
                                url = targetUrl,
                                title = linkResult.sources.firstOrNull()?.title ?: targetUrl,
                                extractedText = linkResult.summary
                            )
                        )
                        onBrowserEvent(BrowserResearchEvent.ResearchFinished("Loaded webpage content"))
                        onTraceUpdate(
                            AgentTraceStep(
                                title = "Web Link Reader",
                                detail = linkResult.shortStatus,
                                status = TraceStepStatus.DONE,
                                durationMs = elapsed
                            )
                        )
                    } else {
                        contextBuilder.appendLine("LINK READER NOTE: ${linkResult.error}")
                        onBrowserEvent(BrowserResearchEvent.PageFailed(targetUrl, linkResult.error))
                        onTraceUpdate(
                            AgentTraceStep(
                                title = "Web Link Reader",
                                detail = linkResult.error,
                                status = TraceStepStatus.ERROR,
                                durationMs = elapsed
                            )
                        )
                    }
                } else {
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Web Link Reader",
                            detail = "No URL pasted; switching to direct reasoning",
                            status = TraceStepStatus.DONE,
                            durationMs = 5L
                        )
                    )
                }
            }

            OxyToolMode.SEARCH -> {
                val start = System.currentTimeMillis()
                onBrowserEvent(
                    BrowserResearchEvent.SearchStarted(
                        query = effectivePrompt,
                        searchUrl = OxyBrowserUrlSanitizer.buildSearchUrl(effectivePrompt)
                    )
                )
                onTraceUpdate(
                    AgentTraceStep(
                        title = "Live Web Search",
                        detail = "Searching web for \"${effectivePrompt.take(70)}\"…",
                        status = TraceStepStatus.RUNNING
                    )
                )
                val searchResult = performWebSearch(effectivePrompt, userLocation)
                val elapsed = System.currentTimeMillis() - start
                if (searchResult.error == null) {
                    contextBuilder.appendLine("LIVE WEB SEARCH RESULTS:")
                    contextBuilder.appendLine(searchResult.summary)
                    sources.addAll(searchResult.sources)
                    if (attachedDocument == null && !hasImage && !searchResult.directVerifiedReply.isNullOrBlank()) {
                        directVerifiedReply = searchResult.directVerifiedReply
                        directVerifiedLabel = searchResult.directVerifiedLabel
                    }
                    val discovered = searchResult.sources.map { src ->
                        ResearchPageEntry(
                            url = src.url,
                            title = src.title.ifBlank { OxyBrowserUrlSanitizer.extractDisplayDomain(src.url) },
                            status = ResearchPageStatus.READ
                        )
                    }
                    if (discovered.isNotEmpty()) {
                        onBrowserEvent(BrowserResearchEvent.SourcesDiscovered(discovered))
                    }
                    onBrowserEvent(BrowserResearchEvent.ResearchFinished(searchResult.shortStatus))
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Live Web Search",
                            detail = searchResult.shortStatus,
                            status = TraceStepStatus.DONE,
                            durationMs = elapsed
                        )
                    )
                } else {
                    contextBuilder.appendLine("WEB SEARCH NOTE: ${searchResult.error}")
                    onBrowserEvent(BrowserResearchEvent.ResearchFinished("Web search completed"))
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Live Web Search",
                            detail = searchResult.error,
                            status = TraceStepStatus.ERROR,
                            durationMs = elapsed
                        )
                    )
                }
            }

            OxyToolMode.IMAGE -> {
                val start = System.currentTimeMillis()
                if (attachedImage != null) {
                    val analysis = runCatching { OxyVisualAnalyzer.analyzeBitmap(attachedImage) }.getOrNull()
                    val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(2L)
                    if (analysis != null) {
                        contextBuilder.appendLine(analysis.promptContextBlock)
                        contextBuilder.appendLine()
                        onTraceUpdate(
                            AgentTraceStep(
                                title = "Vision Inspector",
                                detail = analysis.shortTraceDetail,
                                status = TraceStepStatus.DONE,
                                durationMs = elapsed
                            )
                        )
                    } else {
                        onTraceUpdate(
                            AgentTraceStep(
                                title = "Vision Inspector",
                                detail = "Image attached (${attachedImage.width}x${attachedImage.height} px)",
                                status = TraceStepStatus.DONE,
                                durationMs = elapsed
                            )
                        )
                    }
                } else {
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Vision Inspector",
                            detail = if (hasImage) "Image frame attached for visual reasoning" else "Vision mode active (no image attached)",
                            status = TraceStepStatus.DONE,
                            durationMs = 4L
                        )
                    )
                }
            }

            OxyToolMode.AUTO -> {
                val shouldGroundFacts = isOnline &&
                    attachedDocument == null &&
                    !hasImage &&
                    OxyPromptUnderstanding.isFactualKnowledgeQuery(effectivePrompt)
                if (shouldGroundFacts) {
                    val start = System.currentTimeMillis()
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Fact Grounding",
                            detail = "Checking verified live facts for \"${effectivePrompt.take(55)}\"…",
                            status = TraceStepStatus.RUNNING
                        )
                    )
                    val factOut = performSmartFactGrounding(effectivePrompt)
                    val elapsed = System.currentTimeMillis() - start
                    if (factOut.error == null && factOut.summary.isNotBlank()) {
                        contextBuilder.appendLine("VERIFIED LIVE KNOWLEDGE:")
                        contextBuilder.appendLine(factOut.summary)
                        sources.addAll(factOut.sources)
                        onTraceUpdate(
                            AgentTraceStep(
                                title = "Fact Grounding",
                                detail = factOut.shortStatus,
                                status = TraceStepStatus.DONE,
                                durationMs = elapsed
                            )
                        )
                    } else {
                        onTraceUpdate(
                            AgentTraceStep(
                                title = "Intent Router",
                                detail = "Direct reasoning selected",
                                status = TraceStepStatus.DONE,
                                durationMs = elapsed
                            )
                        )
                    }
                } else {
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Intent Router",
                            detail = "Direct reasoning & synthesis selected (no external fetch required)",
                            status = TraceStepStatus.DONE,
                            durationMs = 6L
                        )
                    )
                }
            }
        }

        ToolExecutionResult(
            toolContext = contextBuilder.toString().trim(),
            sources = sources.distinctBy { it.url }.take(10),
            effectiveMode = effectiveMode,
            directVerifiedReply = directVerifiedReply,
            directVerifiedLabel = directVerifiedLabel
        )
    }

    private data class SingleToolOutput(
        val summary: String = "",
        val shortStatus: String = "",
        val sources: List<CitedSource> = emptyList(),
        val error: String? = null,
        val directVerifiedReply: String? = null,
        val directVerifiedLabel: String? = null
    )

    private fun fetchGitHubRepo(url: String): SingleToolOutput {
        return try {
            val match = githubRegex.find(url)
                ?: return SingleToolOutput(error = "Could not parse owner/repo from URL.")
            val owner = match.groupValues[1]
            val repo = match.groupValues[2].removeSuffix(".git")
            val apiBase = "https://api.github.com/repos/$owner/$repo"

            val infoReq = Request.Builder()
                .url(apiBase)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "OXY-4.1-Android-Agent")
                .build()
            val infoBody = httpClient.newCall(infoReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return SingleToolOutput(error = "GitHub API returned HTTP ${resp.code} for $owner/$repo")
                }
                resp.body?.string().orEmpty()
            }
            val infoJson = JSONObject(infoBody)
            val fullName = infoJson.optString("full_name", "$owner/$repo")
            val description = infoJson.optString("description", "No description")
            val stars = infoJson.optInt("stargazers_count", 0)
            val forks = infoJson.optInt("forks_count", 0)
            val openIssues = infoJson.optInt("open_issues_count", 0)
            val language = infoJson.optString("language", "Unknown")
            val defaultBranch = infoJson.optString("default_branch", "main")
            val htmlUrl = infoJson.optString("html_url", "https://github.com/$owner/$repo")

            val filesList = mutableListOf<String>()
            runCatching {
                val filesReq = Request.Builder()
                    .url("$apiBase/contents/")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "OXY-4.1-Android-Agent")
                    .build()
                httpClient.newCall(filesReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string().orEmpty())
                        for (i in 0 until minOf(arr.length(), 40)) {
                            val obj = arr.getJSONObject(i)
                            filesList.add("${obj.optString("name")} (${obj.optString("type")})")
                        }
                    }
                }
            }

            val manifestCandidate = listOf(
                "package.json",
                "app/build.gradle.kts",
                "build.gradle.kts",
                "pyproject.toml",
                "Cargo.toml",
                "requirements.txt"
            ).firstOrNull { candidate ->
                filesList.any { entry -> entry.startsWith(candidate.substringBefore('/')) }
            }

            val manifestText = if (manifestCandidate != null) {
                runCatching {
                    val mReq = Request.Builder()
                        .url("https://raw.githubusercontent.com/$owner/$repo/$defaultBranch/$manifestCandidate")
                        .header("User-Agent", "OXY-4.1-Android-Agent")
                        .build()
                    httpClient.newCall(mReq).execute().use { resp ->
                        if (resp.isSuccessful) resp.body?.string().orEmpty().take(3500) else ""
                    }
                }.getOrDefault("")
            } else ""

            val readme = runCatching {
                val readmeReq = Request.Builder()
                    .url("https://raw.githubusercontent.com/$owner/$repo/$defaultBranch/README.md")
                    .header("User-Agent", "OXY-4.1-Android-Agent")
                    .build()
                httpClient.newCall(readmeReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty().take(7000) else ""
                }
            }.getOrDefault("")

            val text = buildString {
                appendLine("REPO: $fullName")
                appendLine("URL: $htmlUrl")
                appendLine("Stars: $stars | Forks: $forks | Open Issues: $openIssues | Language: $language | Branch: $defaultBranch")
                appendLine("Description: $description")
                appendLine("Root Files (${filesList.size}): ${filesList.joinToString(", ")}")
                if (manifestText.isNotBlank()) {
                    appendLine("\nMANIFEST ($manifestCandidate):\n$manifestText")
                }
                if (readme.isNotBlank()) {
                    appendLine("\nREADME.md:\n$readme")
                }
            }

            SingleToolOutput(
                summary = text,
                shortStatus = "Analyzed $fullName ($stars stars, ${filesList.size} root entries)",
                sources = listOf(CitedSource(title = "GitHub: $fullName", url = htmlUrl))
            )
        } catch (e: Exception) {
            SingleToolOutput(error = "GitHub fetch failed: ${e.localizedMessage ?: "Network error"}")
        }
    }

    private fun fetchWebPage(url: String): SingleToolOutput {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.8")
                .build()
            val html = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return SingleToolOutput(error = "Website returned HTTP ${resp.code}")
                }
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                val looksReadable = contentType.isBlank() ||
                    contentType.contains("text/") ||
                    contentType.contains("html") ||
                    contentType.contains("xml") ||
                    contentType.contains("json") ||
                    contentType.contains("javascript")
                if (!looksReadable) {
                    return SingleToolOutput(error = "Unsupported non-text content ($contentType)")
                }
                val body = resp.body ?: return@use ""
                val source = body.source()
                source.request(512L * 1024L)
                val available = source.buffer.size.coerceAtMost(512L * 1024L)
                source.buffer.clone().readString(available, java.nio.charset.StandardCharsets.UTF_8)
            }

            val titleMatch = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)?.let { decodeHtmlEntities(it).trim() }
                ?.takeIf { it.isNotBlank() } ?: url

            val cleanText = stripHtmlToReadableText(html).take(8500)
            if (cleanText.isBlank()) {
                return SingleToolOutput(error = "Page returned no extractable text content.")
            }

            SingleToolOutput(
                summary = "TITLE: $titleMatch\nURL: $url\n\nCONTENT:\n$cleanText",
                shortStatus = "Extracted ${cleanText.length} chars from ${titleMatch.take(45)}",
                sources = listOf(CitedSource(title = titleMatch, url = url))
            )
        } catch (e: Exception) {
            SingleToolOutput(error = "Link fetch failed: ${e.localizedMessage ?: "Network error"}")
        }
    }

    private fun performWebSearch(
        query: String,
        userLocation: UserLocationFix? = null
    ): SingleToolOutput {
        val rawTrimmed = query.trim()
        val cleanedQuery = rawTrimmed
            .replace(Regex("^(deep research|research|search|find|lookup|locate)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()
            .take(200)

        // 1. Guard against empty or punctuation-only queries like "find ?" or "?"
        val hasEnoughLetters = cleanedQuery.count { it.isLetterOrDigit() } >= 2 || rawTrimmed.count { it.isLetterOrDigit() } >= 2
        if (!hasEnoughLetters) {
            return SingleToolOutput(
                error = "Search query is too short or punctuation-only. Please provide a topic or place name to search."
            )
        }

        // 2a. Live Currency Exchange Lookup (zero-key open.er-api)
        val currencyReq = OxyPromptUnderstanding.extractCurrencyConversion(rawTrimmed)
            ?: OxyPromptUnderstanding.extractCurrencyConversion(cleanedQuery)
        if (currencyReq != null) {
            val fxOut = performCurrencyLookup(currencyReq.first, currencyReq.second, currencyReq.third)
            if (fxOut.error == null && !fxOut.directVerifiedReply.isNullOrBlank()) {
                return fxOut
            }
        }

        // 2b. Live Weather Lookup (zero-key Open-Meteo + GPS / city geocoding)
        if (OxyPromptUnderstanding.isWeatherQuery(rawTrimmed) || OxyPromptUnderstanding.isWeatherQuery(cleanedQuery)) {
            val city = OxyPromptUnderstanding.extractWeatherLocation(rawTrimmed)
                .ifBlank { OxyPromptUnderstanding.extractWeatherLocation(cleanedQuery) }
            val weatherOut = performWeatherLookup(city, userLocation)
            if (weatherOut.error == null && !weatherOut.directVerifiedReply.isNullOrBlank()) {
                return weatherOut
            }
        }

        // 2c. High-precision Local POI / Place Search (with distance in km & addresses)
        if (isLocalPoiQuery(rawTrimmed) || isLocalPoiQuery(cleanedQuery)) {
            val poiOutput = performLocalPoiSearch(
                query = if (cleanedQuery.length >= 3) cleanedQuery else rawTrimmed,
                userLocation = userLocation
            )
            if (poiOutput.error == null && poiOutput.sources.isNotEmpty()) {
                return poiOutput
            }
        }

        // 3. DuckDuckGo HTML -> Lite web search for general queries (anchor with userLocation area whenever relevant)
        val baseEffectiveQuery = if (cleanedQuery.count { it.isLetterOrDigit() } >= 2) cleanedQuery else rawTrimmed
        val locLabel = userLocation?.label.orEmpty().trim()
        val lowerBase = baseEffectiveQuery.lowercase(Locale.ROOT)
        val mentionsSelfLoc = Regex(
            """\b(near\s+me|around\s+me|here|right\s+here|my\s+location|my\s+city|my\s+area|current\s+location|nearby|local)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(lowerBase)
        val isLocationSensitiveWebQuery = isLocalPoiQuery(rawTrimmed) || mentionsSelfLoc ||
            OxyPromptUnderstanding.containsAnyWordOrPhrase(
                lowerBase,
                listOf(
                    "petrol price", "diesel price", "fuel price", "cng price", "gold price", "gold rate",
                    "silver price", "local news", "news today", "traffic", "aqi", "air quality",
                    "sunrise", "sunset", "showtimes", "movies playing", "things to do",
                    "best restaurants", "best cafes", "best places", "power cut", "emergency number"
                )
            )
        val effectiveQuery = if (isLocationSensitiveWebQuery && locLabel.isNotBlank() &&
            !baseEffectiveQuery.contains(locLabel, ignoreCase = true)
        ) {
            val cleanedOfSelfLoc = baseEffectiveQuery
                .replace(
                    Regex("""\b(near\s+me|around\s+me|right\s+here|at\s+my\s+location|in\s+my\s+location|my\s+location|in\s+my\s+area|my\s+area|my\s+city|here)\b""", RegexOption.IGNORE_CASE),
                    " "
                )
                .replace(Regex("""\s{2,}"""), " ")
                .trim()
                .ifBlank { baseEffectiveQuery }
            "$cleanedOfSelfLoc $locLabel".trim()
        } else {
            baseEffectiveQuery
        }
        val ddgResults = queryDuckDuckGoResilient(effectiveQuery)
        if (ddgResults.isNotEmpty()) {
            val formatted = ddgResults.mapIndexed { idx, item ->
                "${idx + 1}. ${item.title}\n   URL: ${item.url}\n   Snippet: ${item.snippet}"
            }.joinToString("\n\n")
            return SingleToolOutput(
                summary = formatted,
                shortStatus = "Found ${ddgResults.size} live web sources",
                sources = ddgResults.map { CitedSource(title = it.title, url = it.url) }
            )
        }

        // 4. Wikipedia search + REST Summary ONLY for general encyclopedic topics (never for POI/local/near queries)
        if (isEncyclopedicQuery(effectiveQuery)) {
            val cleanWikiQuery = OxyPromptUnderstanding.stripHinglishQuestionBoilerplate(effectiveQuery)
            val wikiResults = runCatching { queryWikipediaSearch(cleanWikiQuery) }.getOrDefault(emptyList())
            if (wikiResults.isNotEmpty()) {
                val topSummary = runCatching { queryWikipediaRestSummary(wikiResults.first().title) }.getOrNull()
                val formatted = buildString {
                    if (topSummary != null && topSummary.snippet.isNotBlank()) {
                        appendLine("SUMMARY (${topSummary.title}): ${topSummary.snippet}")
                        appendLine("URL: ${topSummary.url}")
                        appendLine()
                    }
                    wikiResults.forEachIndexed { idx, item ->
                        appendLine("${idx + 1}. ${item.title}")
                        appendLine("   URL: ${item.url}")
                        appendLine("   Snippet: ${item.snippet}")
                        appendLine()
                    }
                }.trim()
                return SingleToolOutput(
                    summary = formatted,
                    shortStatus = "Retrieved ${wikiResults.size} reference sources",
                    sources = wikiResults.map { CitedSource(title = it.title, url = it.url) }
                )
            }
        }

        return SingleToolOutput(
            error = "Live web search returned no snippets (network or rate-limit); synthesizing from model knowledge."
        )
    }

    fun isLocalPoiQuery(query: String): Boolean {
        return OxyPromptUnderstanding.isTrueLocalPlaceQuery(query)
    }

    fun isEncyclopedicQuery(query: String): Boolean {
        val lower = query.lowercase(Locale.ROOT)
        if (isLocalPoiQuery(query)) return false
        val nonWikiKeywords = listOf(
            "petrol", "pump", "cng", "diesel", "fuel", "gas station",
            "near", "nearby", "around", "closest", "nearest",
            "restaurant", "hotel", "cafe", "dhaba", "hospital", "clinic", "pharmacy",
            "atm", "bank", "shop", "store", "mall", "price", "rate", "today", "live"
        )
        return nonWikiKeywords.none { lower.contains(it) }
    }

    fun haversineDistanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadiusKm = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return earthRadiusKm * c
    }

    internal data class ParsedLocalPoi(
        val name: String,
        val address: String,
        val lat: Double,
        val lon: Double,
        val distanceKm: Double?,
        val amenities: String,
        val mapUrl: String
    )

    internal data class ParsedNearTarget(
        val poiTerm: String,
        val locality: String,
        val osmOverpassFilter: String?,
        val searchRadiusMeters: Int = 5000,
        val brandFilter: String? = null
    )

    internal fun normalizeLocalPlaceTypos(raw: String): String {
        return raw
            .replace(Regex("""\bho\s+(petrol|pump|fuel|gas|diesel|cng)\b""", RegexOption.IGNORE_CASE), "hp $1")
            .replace(Regex("""\b(airpot|ariport|airpott|airprt)\b""", RegexOption.IGNORE_CASE), "airport")
            .replace(Regex("""\b(hospitel|hosptial|hopital|hospitl)\b""", RegexOption.IGNORE_CASE), "hospital")
            .replace(Regex("""\b(petol|petrrol|pertol|petorl)\b""", RegexOption.IGNORE_CASE), "petrol")
            .replace(Regex("""\b(pharmcy|framacy|farmacy)\b""", RegexOption.IGNORE_CASE), "pharmacy")
            .replace(Regex("""\b(resturant|restrant|restorant)\b""", RegexOption.IGNORE_CASE), "restaurant")
            .replace(Regex("""\bbpc\b""", RegexOption.IGNORE_CASE), "bpcl")
            .replace(Regex("""\bioc\b""", RegexOption.IGNORE_CASE), "indian oil")
    }

    internal fun extractNearTargets(query: String): List<ParsedNearTarget> {
        val normalized = normalizeLocalPlaceTypos(query.trim())
        val rawClauses = normalized
            .split(
                Regex(
                    """\s+(?:and|&|\+|also|plus)\s+|,\s*(?=(?:nearest|closest|nearby|find|a|an|the|hp|bpcl|indian|petrol|fuel|hospital|airport|bank|atm|pharmacy|clinic|restaurant|hotel|railway|metro|police))""",
                    RegexOption.IGNORE_CASE
                )
            )
            .map { it.trim() }
            .filter { it.length >= 3 }
            .take(3)

        if (rawClauses.size <= 1) {
            return listOf(extractNearTarget(normalized))
        }

        val parsedRaw = rawClauses.map { extractNearTarget(it) }
        val sharedLocality = parsedRaw.firstOrNull { it.locality.isNotBlank() }?.locality.orEmpty()
        val resolved = parsedRaw.map { target ->
            if (target.locality.isBlank() && sharedLocality.isNotBlank()) {
                target.copy(locality = sharedLocality)
            } else {
                target
            }
        }.filter { it.poiTerm.isNotBlank() && it.poiTerm != "place" }
            .distinctBy { "${it.poiTerm}|${it.brandFilter.orEmpty()}|${it.locality.lowercase(Locale.ROOT)}" }

        return resolved.ifEmpty { listOf(extractNearTarget(normalized)) }
    }

    internal fun extractNearTarget(query: String): ParsedNearTarget {
        val rawLower = normalizeLocalPlaceTypos(query).trim().lowercase(Locale.ROOT)
        val cleanLower = rawLower
            .replace(
                Regex(
                    """^(?:please\s+)?(?:can you\s+)?(?:i\s+want\s+to\s+go\s+to|take\s+me\s+to|navigate\s+to|directions\s+to|route\s+to|find\s+me|find|locate|search\s+for|search|lookup|show\s+me|show|give\s+me|list|tell\s+me|where\s+is|where\s+are)\s+""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(
                Regex(
                    """\b(closest\s+to\s+me|nearest\s+to\s+me|close\s+to\s+me|near\s+to\s+me|near\s+my\s+current\s+location|around\s+my\s+current\s+location|at\s+my\s+current\s+location|near\s+my\s+location|around\s+my\s+location|at\s+my\s+location|to\s+my\s+location|near\s+current\s+location|my\s+current\s+location|current\s+location|my\s+location|in\s+my\s+area|near\s+my\s+area|my\s+area|this\s+area|near\s+me|around\s+me|to\s+me|by\s+me|from\s+me|near\s+here|around\s+here|from\s+here|right\s+here|within\s+\d+\s*(?:km|m|miles?)|in\s+\d+\s*(?:km|m|miles?))\b""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("""\b(please|pls|right\s+now|now)\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s{2,}"""), " ")
            .replace(Regex("""[?!.,]+$"""), "")
            .trim()

        // Match natural location prepositions ("nearest hospital to isanpur chokdi",
        // "hospital near isanpur", "bank in maninagar", "atm at narol") while rejecting
        // verb targets via isInvalidLocality.
        val nearPattern = Regex(
            """\b(?:closest\s+to|nearest\s+to|next\s+to|near\s+to|near|nearby|around|in|at|to)\s+([a-zA-Z0-9\s,\-]+)$""",
            RegexOption.IGNORE_CASE
        )
        val match = nearPattern.find(cleanLower)
        val candidateLocality = match?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val isInvalidLocality = candidateLocality.isBlank() ||
            candidateLocality.lowercase() in setOf(
                "me", "here", "there", "my", "home", "location", "area", "place",
                "night", "tonight", "today", "tomorrow", "morning", "afternoon", "evening",
                "midnight", "noon", "dawn", "dusk", "weekend", "open", "closed", "emergency"
            ) ||
            Regex("""^(?:a|an|the|nearest|closest|nearby|any|some|\d+\s*(?:hours?|hrs?|am|pm)|24\s*(?:x\s*7|hours?|hrs?))\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(candidateLocality)
        val rawLocality = if (isInvalidLocality) "" else candidateLocality
        val rawPoi = if (match != null && !isInvalidLocality) {
            cleanLower.substring(0, match.range.first).trim()
        } else {
            cleanLower
        }

        val cleanedPoi = rawPoi
            .replace(
                Regex("""^(?:a|an|the|any|some|best|top|good|nearest|closest|nearby)\s+""", RegexOption.IGNORE_CASE),
                ""
            )
            .replace(
                Regex("""^(?:a|an|the|nearest|closest|nearby)\s+""", RegexOption.IGNORE_CASE),
                ""
            )
            .replace(
                Regex("""\s+(?:open\s+(?:at\s+)?(?:night|tonight|now|today|24\s*hours?)|open\s+now|24\s*hours?|at\s+(?:night|tonight))$""", RegexOption.IGNORE_CASE),
                ""
            )
            .trim()

        val brandFilter = when {
            OxyPromptUnderstanding.containsWord(cleanedPoi, "hp") || cleanedPoi.contains("hindustan petroleum") -> "HP"
            cleanedPoi.contains("bpcl") || cleanedPoi.contains("bharat petroleum") -> "Bharat Petroleum"
            cleanedPoi.contains("indian oil") || cleanedPoi.contains("indianoil") || cleanedPoi.contains("iocl") -> "IndianOil"
            cleanedPoi.contains("jio-bp") || cleanedPoi.contains("reliance") -> "Jio-bp"
            else -> null
        }

        data class PoiSpec(val label: String, val filter: String?, val radius: Int)

        val spec = when {
            cleanedPoi.contains("airport") || cleanedPoi.contains("aerodrome") ->
                PoiSpec("airport", """["aeroway"="aerodrome"]""", 35_000)
            cleanedPoi.contains("hospital") || cleanedPoi.contains("trauma") || cleanedPoi.contains("nursing home") || cleanedPoi.contains("emergency") ->
                PoiSpec("hospital", """["amenity"~"^(hospital|clinic)$"]""", 5_000)
            cleanedPoi.contains("clinic") || cleanedPoi.contains("doctor") || cleanedPoi.contains("dispensary") ->
                PoiSpec("clinic", """["amenity"~"^(clinic|doctors|hospital)$"]""", 5_000)
            cleanedPoi.contains("pharmacy") || cleanedPoi.contains("medical") || cleanedPoi.contains("chemist") || cleanedPoi.contains("medicine") ->
                PoiSpec("pharmacy", """["amenity"="pharmacy"]""", 5_000)
            cleanedPoi.contains("petrol") || cleanedPoi.contains("fuel") || cleanedPoi.contains("gas station") || cleanedPoi.contains("cng") || cleanedPoi.contains("diesel") || cleanedPoi.contains("pump") ->
                PoiSpec("petrol pump", """["amenity"="fuel"]""", 5_000)
            cleanedPoi.contains("atm") ->
                PoiSpec("atm", """["amenity"~"^(atm|bank)$"]""", 5_000)
            cleanedPoi.contains("bank") ->
                PoiSpec("bank", """["amenity"="bank"]""", 5_000)
            cleanedPoi.contains("restaurant") || cleanedPoi.contains("dhaba") || cleanedPoi.contains("food") || cleanedPoi.contains("eatery") ->
                PoiSpec("restaurant", """["amenity"~"^(restaurant|fast_food|cafe)$"]""", 5_000)
            cleanedPoi.contains("cafe") || cleanedPoi.contains("coffee") ->
                PoiSpec("cafe", """["amenity"="cafe"]""", 5_000)
            cleanedPoi.contains("hotel") || cleanedPoi.contains("lodge") ->
                PoiSpec("hotel", """["tourism"~"^(hotel|guest_house|motel)$"]""", 8_000)
            cleanedPoi.contains("police") ->
                PoiSpec("police station", """["amenity"="police"]""", 6_000)
            cleanedPoi.contains("school") ->
                PoiSpec("school", """["amenity"="school"]""", 5_000)
            cleanedPoi.contains("college") || cleanedPoi.contains("university") ->
                PoiSpec("college", """["amenity"~"^(college|university)$"]""", 10_000)
            cleanedPoi.contains("mall") || cleanedPoi.contains("shopping") ->
                PoiSpec("shopping mall", """["shop"="mall"]""", 12_000)
            cleanedPoi.contains("supermarket") || cleanedPoi.contains("grocery") ->
                PoiSpec("supermarket", """["shop"~"^(supermarket|convenience|greengrocer)$"]""", 5_000)
            cleanedPoi.contains("bakery") ->
                PoiSpec("bakery", """["shop"="bakery"]""", 5_000)
            cleanedPoi.contains("gym") || cleanedPoi.contains("fitness") ->
                PoiSpec("gym", """["leisure"~"^(fitness_centre|sports_centre)$"]""", 6_000)
            cleanedPoi.contains("cinema") || cleanedPoi.contains("movie") || cleanedPoi.contains("theater") || cleanedPoi.contains("theatre") ->
                PoiSpec("cinema", """["amenity"="cinema"]""", 10_000)
            cleanedPoi.contains("salon") || cleanedPoi.contains("barber") || cleanedPoi.contains("haircut") ->
                PoiSpec("salon", """["shop"~"^(hairdresser|beauty)$"]""", 5_000)
            cleanedPoi.contains("dentist") || cleanedPoi.contains("dental") ->
                PoiSpec("dentist", """["amenity"="dentist"]""", 6_000)
            cleanedPoi.contains("library") ->
                PoiSpec("library", """["amenity"="library"]""", 8_000)
            cleanedPoi.contains("park") || cleanedPoi.contains("garden") ->
                PoiSpec("park", """["leisure"="park"]""", 6_000)
            cleanedPoi.contains("temple") || cleanedPoi.contains("mosque") || cleanedPoi.contains("church") || cleanedPoi.contains("gurudwara") ->
                PoiSpec(cleanedPoi, """["amenity"="place_of_worship"]""", 6_000)
            cleanedPoi.contains("ev charger") || cleanedPoi.contains("charging station") || cleanedPoi.contains("ev station") ->
                PoiSpec("EV charging station", """["amenity"="charging_station"]""", 10_000)
            cleanedPoi.contains("mechanic") || cleanedPoi.contains("garage") || cleanedPoi.contains("car wash") || cleanedPoi.contains("service center") ->
                PoiSpec(cleanedPoi, """["shop"~"^(car_repair|motorcycle_repair)$"]""", 6_000)
            cleanedPoi.contains("post office") ->
                PoiSpec("post office", """["amenity"="post_office"]""", 8_000)
            cleanedPoi.contains("metro") ->
                PoiSpec("metro station", """["station"="subway"]""", 12_000)
            cleanedPoi.contains("railway") || cleanedPoi.contains("train station") ->
                PoiSpec("railway station", """["railway"="station"]""", 15_000)
            cleanedPoi.contains("bus stop") || cleanedPoi.contains("bus station") || cleanedPoi.contains("bus stand") ->
                PoiSpec("bus station", """["amenity"="bus_station"]""", 8_000)
            else -> PoiSpec(cleanedPoi.ifBlank { "place" }, null, 6_000)
        }

        return ParsedNearTarget(
            poiTerm = spec.label,
            locality = rawLocality,
            osmOverpassFilter = spec.filter,
            searchRadiusMeters = spec.radius,
            brandFilter = if (spec.label == "petrol pump") brandFilter else null
        )
    }

    internal fun normalizeLocalityForGeocoding(locality: String): String {
        return locality
            .trim()
            .replace(
                Regex("""\b(chokdi|chowkdi|chaukdi|char\s+rasta|cross\s*roads?|circle|chowk|chauk|naka)\b""", RegexOption.IGNORE_CASE),
                ""
            )
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    private fun geocodeLocality(locality: String): Pair<Double, Double>? {
        val rawClean = locality.trim().lowercase(Locale.ROOT)
        if (rawClean.isBlank()) return null

        // Known Ahmedabad localities for instant zero-latency reference coordinates
        if (rawClean.contains("isanpur")) return Pair(22.9825, 72.5936)
        if (rawClean.contains("narol")) return Pair(22.9712, 72.5855)
        if (rawClean.contains("vatva")) return Pair(22.9648, 72.6189)
        if (rawClean.contains("maninagar")) return Pair(22.9982, 72.6033)
        if (rawClean.contains("ghodasar")) return Pair(22.9854, 72.6122)
        if (rawClean.contains("ahmedabad")) return Pair(23.0225, 72.5714)

        val candidates = listOf(rawClean, normalizeLocalityForGeocoding(rawClean))
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()

        for (candidate in candidates) {
            val coords = runCatching {
                val encoded = URLEncoder.encode(candidate, "UTF-8")
                val req = Request.Builder()
                    .url("https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=1")
                    .header("User-Agent", "OXY-4.1-Android-Agent (OpenSource Android AI; mr_gaming1141@github.com)")
                    .build()
                val respStr = httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
                if (respStr.isNotBlank()) {
                    val arr = JSONArray(respStr)
                    if (arr.length() > 0) {
                        val obj = arr.getJSONObject(0)
                        val lat = obj.optDouble("lat", Double.NaN)
                        val lon = obj.optDouble("lon", Double.NaN)
                        if (!lat.isNaN() && !lon.isNaN()) Pair(lat, lon) else null
                    } else null
                } else null
            }.getOrNull()
            if (coords != null) return coords
        }
        return null
    }

    private fun queryOverpassNearbyPois(
        refCoords: Pair<Double, Double>,
        osmFilter: String,
        poiLabel: String,
        radiusMeters: Int = 5000
    ): List<ParsedLocalPoi> {
        val lat = refCoords.first
        val lon = refCoords.second
        val overpassQl = """
            [out:json][timeout:10];
            (
              node$osmFilter(around:$radiusMeters,$lat,$lon);
              way$osmFilter(around:$radiusMeters,$lat,$lon);
              relation$osmFilter(around:$radiusMeters,$lat,$lon);
            );
            out center tags 25;
        """.trimIndent()

        val encoded = URLEncoder.encode(overpassQl, "UTF-8")
        val mirrors = listOf(
            "https://overpass-api.de/api/interpreter?data=$encoded",
            "https://overpass.kumi.systems/api/interpreter?data=$encoded"
        )
        var body = ""
        for (mirrorUrl in mirrors) {
            val fetched = runCatching {
                val req = Request.Builder()
                    .url(mirrorUrl)
                    .header("User-Agent", "OXY-4.1-Android-Agent (OpenSource Android AI; mr_gaming1141@github.com)")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")
            if (fetched.isNotBlank() && fetched.trimStart().startsWith("{")) {
                body = fetched
                break
            }
        }
        if (body.isBlank()) return emptyList()

        val root = JSONObject(body)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val results = mutableListOf<ParsedLocalPoi>()
        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val tags = el.optJSONObject("tags") ?: continue
            val iata = tags.optString("iata", "").trim()
            val rawName = tags.optString("name", "").trim()
                .ifBlank { tags.optString("brand", "").trim() }
                .ifBlank { tags.optString("operator", "").trim() }
            if (rawName.isBlank()) continue
            val name = if (iata.isNotBlank() && !rawName.contains(iata, ignoreCase = true)) {
                "$rawName ($iata)"
            } else {
                rawName
            }

            val center = el.optJSONObject("center")
            val elLat = if (el.has("lat")) el.optDouble("lat", Double.NaN) else center?.optDouble("lat", Double.NaN) ?: Double.NaN
            val elLon = if (el.has("lon")) el.optDouble("lon", Double.NaN) else center?.optDouble("lon", Double.NaN) ?: Double.NaN
            if (elLat.isNaN() || elLon.isNaN()) continue

            val addrParts = listOf(
                tags.optString("addr:full", "").trim(),
                tags.optString("addr:housenumber", "").trim(),
                tags.optString("addr:street", "").trim(),
                tags.optString("addr:suburb", "").trim(),
                tags.optString("addr:city", "").trim(),
                tags.optString("addr:postcode", "").trim()
            ).filter { it.isNotBlank() }

            val address = if (addrParts.isNotEmpty()) {
                addrParts.joinToString(", ")
            } else {
                String.format(Locale.US, "Coordinates %.4f, %.4f", elLat, elLon)
            }

            val extraInfo = listOfNotNull(
                iata.takeIf { it.isNotBlank() }?.let { "IATA: $it" },
                tags.optString("brand", "").trim().takeIf { it.isNotBlank() && !rawName.contains(it, ignoreCase = true) },
                tags.optString("healthcare:speciality", "").trim().takeIf { it.isNotBlank() },
                tags.optString("emergency", "").trim().takeIf { it.equals("yes", ignoreCase = true) }?.let { "Emergency 24/7" },
                tags.optString("opening_hours", "").trim().takeIf { it.isNotBlank() }?.let { "Hours: $it" },
                tags.optString("phone", "").trim().takeIf { it.isNotBlank() }?.let { "Phone: $it" }
            ).joinToString(" • ").ifBlank { poiLabel.replaceFirstChar { it.uppercaseChar() } }

            val distKm = haversineDistanceKm(lat, lon, elLat, elLon)
            results.add(
                ParsedLocalPoi(
                    name = name,
                    address = address,
                    lat = elLat,
                    lon = elLon,
                    distanceKm = distKm,
                    amenities = extraInfo,
                    mapUrl = "https://www.openstreetmap.org/?mlat=$elLat&mlon=$elLon#map=15/$elLat/$elLon"
                )
            )
        }
        return results
    }

    internal fun buildGoogleMapsDirectionsUrl(
        destLat: Double,
        destLon: Double,
        userLocation: UserLocationFix? = null
    ): String {
        val dest = String.format(Locale.US, "%.6f,%.6f", destLat, destLon)
        val originParam = if (userLocation != null &&
            userLocation.latitude.isFinite() &&
            userLocation.longitude.isFinite()
        ) {
            val orig = String.format(Locale.US, "%.6f,%.6f", userLocation.latitude, userLocation.longitude)
            "&origin=$orig"
        } else {
            ""
        }
        return "https://www.google.com/maps/dir/?api=1$originParam&destination=$dest&travelmode=driving"
    }

    internal fun buildGoogleMapsDirectionsUrlForQuery(
        placeQuery: String,
        userLocation: UserLocationFix? = null
    ): String {
        val encodedDest = URLEncoder.encode(placeQuery.trim().ifBlank { "nearby" }, "UTF-8")
        val originParam = if (userLocation != null &&
            userLocation.latitude.isFinite() &&
            userLocation.longitude.isFinite()
        ) {
            val orig = String.format(Locale.US, "%.6f,%.6f", userLocation.latitude, userLocation.longitude)
            "&origin=$orig"
        } else {
            ""
        }
        return "https://www.google.com/maps/dir/?api=1$originParam&destination=$encodedDest&travelmode=driving"
    }

    internal fun rankAndPadLocalPois(
        rawPois: List<ParsedLocalPoi>,
        brandFilter: String?,
        maxItems: Int
    ): List<ParsedLocalPoi> {
        val deduped = rawPois
            .sortedBy { it.distanceKm ?: 999.0 }
            .distinctBy { poi ->
                val cleanName = poi.name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "")
                val latBucket = (poi.lat * 500.0).toInt()
                val lonBucket = (poi.lon * 500.0).toInt()
                "$cleanName@$latBucket,$lonBucket"
            }

        if (brandFilter.isNullOrBlank()) {
            return deduped.take(maxItems)
        }

        val isBrandMatch: (ParsedLocalPoi) -> Boolean = when (brandFilter) {
            "HP" -> { poi ->
                poi.name.contains("hp", ignoreCase = true) ||
                    poi.name.contains("hindustan", ignoreCase = true) ||
                    poi.amenities.contains("hp", ignoreCase = true)
            }
            "Bharat Petroleum" -> { poi ->
                poi.name.contains("bharat", ignoreCase = true) ||
                    poi.name.contains("bpcl", ignoreCase = true) ||
                    poi.amenities.contains("bharat", ignoreCase = true)
            }
            "IndianOil" -> { poi ->
                poi.name.contains("indian", ignoreCase = true) ||
                    poi.name.contains("iocl", ignoreCase = true) ||
                    poi.amenities.contains("indian", ignoreCase = true)
            }
            "Jio-bp" -> { poi ->
                poi.name.contains("jio", ignoreCase = true) ||
                    poi.name.contains("reliance", ignoreCase = true) ||
                    poi.amenities.contains("jio", ignoreCase = true)
            }
            else -> { poi ->
                poi.name.contains(brandFilter, ignoreCase = true) ||
                    poi.amenities.contains(brandFilter, ignoreCase = true)
            }
        }

        val matched = deduped.filter(isBrandMatch)
        val others = deduped.filterNot(isBrandMatch)
        val minDesired = minOf(3, maxItems)
        // Always put exact brand matches first, then pad up to 3 nearby alternatives so the user
        // gets 2-3 real places instead of just 1 lonely result.
        return if (matched.size >= minDesired) {
            matched.take(maxItems)
        } else {
            (matched + others).take(maxItems)
        }
    }

    private fun lookupSingleTargetPois(
        target: ParsedNearTarget,
        maxItems: Int,
        userLocation: UserLocationFix? = null
    ): List<ParsedLocalPoi> {
        val poiTerm = target.poiTerm
        val locality = target.locality
        val cleanLocality = normalizeLocalityForGeocoding(locality)
        val refCoords = if (locality.isBlank() && userLocation != null) {
            Pair(userLocation.latitude, userLocation.longitude)
        } else {
            geocodeLocality(locality.ifBlank { cleanLocality })
                ?: userLocation?.let { Pair(it.latitude, it.longitude) }
        }
        val poiList = mutableListOf<ParsedLocalPoi>()
        val minDesiredResults = minOf(3, maxItems)

        fun distinctCount(): Int = poiList.distinctBy { it.name.lowercase(Locale.ROOT) }.size

        // 1. Live OpenStreetMap Overpass API search with progressive radius expansion until >= 3 places found
        val effectiveOverpassFilter = target.osmOverpassFilter ?: run {
            val safeTerm = poiTerm.replace(Regex("""[^a-zA-Z0-9\s\-]"""), "").trim()
            if (safeTerm.length >= 3) """["name"~"$safeTerm",i]""" else null
        }
        if (refCoords != null && effectiveOverpassFilter != null) {
            val radii = listOf(
                target.searchRadiusMeters,
                maxOf(12_000, target.searchRadiusMeters * 2),
                25_000
            ).distinct().filter { it <= 35_000 }
            for (radius in radii) {
                if (distinctCount() >= minDesiredResults) break
                runCatching {
                    poiList.addAll(
                        queryOverpassNearbyPois(
                            refCoords = refCoords,
                            osmFilter = effectiveOverpassFilter,
                            poiLabel = poiTerm,
                            radiusMeters = radius
                        )
                    )
                }
            }
        }

        // 2. Live OpenStreetMap Nominatim search (bounded + wider viewbox + unbounded fallback for >= 3 places)
        if (distinctCount() < minDesiredResults) {
            val brandedPoiQuery = buildString {
                if (!target.brandFilter.isNullOrBlank()) {
                    append(target.brandFilter).append(" ")
                }
                append(poiTerm)
            }.trim()
            val targetLoc = cleanLocality.ifBlank { locality }.ifBlank { userLocation?.label.orEmpty() }
            val nominatimQueries = buildList {
                if (refCoords != null) add(brandedPoiQuery)
                if (targetLoc.isNotBlank()) add("$brandedPoiQuery $targetLoc".trim())
                if (!target.brandFilter.isNullOrBlank()) {
                    if (refCoords != null) add(poiTerm)
                    if (targetLoc.isNotBlank()) add("$poiTerm $targetLoc".trim())
                }
                if (isEmpty()) add(brandedPoiQuery)
            }.distinct()

            // Try bounded nearby first, then wider bounded, then unbounded with locality so we get 2-3 places
            val searchPasses: List<Double?> = if (target.searchRadiusMeters >= 20_000) {
                listOf(0.45, null)
            } else {
                listOf(0.09, 0.28, null)
            }
            outer@ for (nominatimQuery in nominatimQueries) {
                for (deltaDeg in searchPasses) {
                    if (distinctCount() >= maxItems) break@outer
                    if (deltaDeg == null && targetLoc.isBlank() && !nominatimQuery.contains(" ")) continue
                    runCatching {
                        val encoded = URLEncoder.encode(nominatimQuery, "UTF-8")
                        val viewboxParam = if (refCoords != null && deltaDeg != null) {
                            "&viewbox=${refCoords.second - deltaDeg},${refCoords.first + deltaDeg},${refCoords.second + deltaDeg},${refCoords.first - deltaDeg}&bounded=1"
                        } else {
                            ""
                        }
                        val req = Request.Builder()
                            .url("https://nominatim.openstreetmap.org/search?q=$encoded&format=json&addressdetails=1&extratags=1&limit=10$viewboxParam")
                            .header("User-Agent", "OXY-4.1-Android-Agent (OpenSource Android AI; mr_gaming1141@github.com)")
                            .build()
                        val respStr = httpClient.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                        }
                        if (respStr.isNotBlank()) {
                            val arr = JSONArray(respStr)
                            for (i in 0 until arr.length()) {
                                val obj = arr.getJSONObject(i)
                                val lat = obj.optDouble("lat", Double.NaN)
                                val lon = obj.optDouble("lon", Double.NaN)
                                val dispName = obj.optString("display_name", "")
                                val named = obj.optString("name", "").ifBlank {
                                    dispName.substringBefore(',')
                                }.trim()
                                if (named.isBlank() || lat.isNaN() || lon.isNaN()) continue

                                val dist = if (refCoords != null) {
                                    haversineDistanceKm(refCoords.first, refCoords.second, lat, lon)
                                } else null
                                // Skip wildly distant unbounded noise (> 120 km away when we have reference coords)
                                if (dist != null && dist > 120.0) continue

                                poiList.add(
                                    ParsedLocalPoi(
                                        name = named,
                                        address = dispName,
                                        lat = lat,
                                        lon = lon,
                                        distanceKm = dist,
                                        amenities = obj.optString("type", poiTerm).replace('_', ' '),
                                        mapUrl = "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=15/$lat/$lon"
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        return rankAndPadLocalPois(
            rawPois = poiList,
            brandFilter = target.brandFilter,
            maxItems = maxItems
        )
    }

    private fun performLocalPoiSearch(
        query: String,
        userLocation: UserLocationFix? = null
    ): SingleToolOutput {
        val targets = extractNearTargets(query)
        val perTargetMax = if (targets.size > 1) 3 else 5

        val resolvedSections = mutableListOf<Triple<ParsedNearTarget, List<ParsedLocalPoi>, List<SearchHit>>>()
        var totalOsmPlaces = 0

        for (target in targets) {
            val osmPois = lookupSingleTargetPois(target, perTargetMax, userLocation)
            totalOsmPlaces += osmPois.size
            // If OSM returned fewer than 2 results, also fetch DuckDuckGo web places as companion suggestions
            val webFallback = if (osmPois.size < 2) {
                val fallbackQuery = buildString {
                    if (!target.brandFilter.isNullOrBlank()) append(target.brandFilter).append(" ")
                    append(target.poiTerm)
                    val area = target.locality.ifBlank { userLocation?.label.orEmpty() }
                    if (area.isNotBlank()) append(" near ").append(area)
                }
                runCatching { queryDuckDuckGoHtml(fallbackQuery).take(3) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            resolvedSections.add(Triple(target, osmPois, webFallback))
        }

        val hasAnyResults = resolvedSections.any { it.second.isNotEmpty() || it.third.isNotEmpty() }
        if (!hasAnyResults) {
            return SingleToolOutput(error = "No mapped places found for \"$query\"; falling back to live web search.")
        }

        val allSources = mutableListOf<CitedSource>()
        val locationBanner = if (userLocation != null && targets.any { it.locality.isBlank() }) {
            val areaText = userLocation.label.ifBlank {
                String.format(Locale.US, "%.4f, %.4f", userLocation.latitude, userLocation.longitude)
            }
            "_Using your location: **$areaText**_"
        } else {
            null
        }

        val markdownReply = buildString {
            if (locationBanner != null) {
                appendLine(locationBanner)
                appendLine()
            }
            resolvedSections.forEachIndexed { sectionIdx, (target, pois, webItems) ->
                val headingName = buildString {
                    if (!target.brandFilter.isNullOrBlank()) append(target.brandFilter).append(" ")
                    append(target.poiTerm.replaceFirstChar { it.uppercaseChar() })
                }
                val userLocLabel = userLocation?.label.orEmpty()
                val areaLabel = when {
                    target.locality.isNotBlank() -> " near ${target.locality.replaceFirstChar { c -> c.uppercaseChar() }}"
                    userLocLabel.isNotBlank() -> " near $userLocLabel"
                    userLocation != null -> " near your location"
                    else -> ""
                }
                if (resolvedSections.size > 1) {
                    appendLine("### ${sectionIdx + 1}. Nearest $headingName$areaLabel")
                } else {
                    appendLine("### Nearest $headingName$areaLabel")
                }
                appendLine()

                if (pois.isNotEmpty()) {
                    val hasBrandNote = !target.brandFilter.isNullOrBlank() && pois.none {
                        it.name.contains(target.brandFilter, ignoreCase = true) ||
                            it.amenities.contains(target.brandFilter, ignoreCase = true)
                    }
                    if (hasBrandNote) {
                        appendLine("_Exact ${target.brandFilter} branding wasn't tagged on OpenStreetMap nearby — showing closest mapped ${target.poiTerm} stations:_")
                        appendLine()
                    }
                    pois.forEachIndexed { idx, poi ->
                        val distStr = poi.distanceKm?.let { String.format(Locale.US, "%.1f km away", it) } ?: "Nearby"
                        val directionsUrl = buildGoogleMapsDirectionsUrl(poi.lat, poi.lon, userLocation)
                        appendLine("${idx + 1}. **${poi.name}** — **~$distStr**")
                        appendLine("   - Address: ${poi.address}")
                        if (poi.amenities.isNotBlank()) {
                            appendLine("   - Details: ${poi.amenities}")
                        }
                        appendLine("   - Directions: [Get Directions on Google Maps]($directionsUrl) • [View Pin](${poi.mapUrl})")
                        val distTag = poi.distanceKm?.let { String.format(Locale.US, " (~%.1f km)", it) }.orEmpty()
                        allSources.add(CitedSource(title = "Directions: ${poi.name}$distTag", url = directionsUrl))
                    }
                }
                if (webItems.isNotEmpty()) {
                    val startNum = pois.size + 1
                    if (pois.isNotEmpty()) {
                        appendLine()
                        appendLine("#### More Nearby Matches")
                    }
                    webItems.take(maxOf(1, 3 - pois.size)).forEachIndexed { idx, item ->
                        val dirQuery = "${item.title} ${target.locality.ifBlank { userLocLabel }}".trim()
                        val dirUrl = buildGoogleMapsDirectionsUrlForQuery(dirQuery, userLocation)
                        appendLine("${startNum + idx}. **${item.title}**")
                        if (item.snippet.isNotBlank()) {
                            appendLine("   - ${item.snippet}")
                        }
                        appendLine("   - Directions: [Get Directions on Google Maps]($dirUrl) • [Source](${item.url})")
                        allSources.add(CitedSource(title = "Directions: ${item.title}", url = dirUrl))
                    }
                }
                if (pois.isEmpty() && webItems.isEmpty()) {
                    appendLine("- No live map or web matches found for $headingName$areaLabel right now.")
                }
                appendLine()
            }
        }.trim()

        val statusSummary = if (targets.size > 1) {
            val labels = targets.joinToString(" + ") { t ->
                if (!t.brandFilter.isNullOrBlank()) "${t.brandFilter} ${t.poiTerm}" else t.poiTerm
            }
            "Found verified results for $labels (${allSources.size} directions links)"
        } else {
            val first = targets.first()
            "Found ${allSources.size} nearby ${first.poiTerm} places with Google Maps directions"
        }

        return SingleToolOutput(
            summary = markdownReply,
            shortStatus = statusSummary,
            sources = allSources.distinctBy { it.url }.take(10),
            directVerifiedReply = if (totalOsmPlaces > 0 || targets.size > 1) markdownReply else null,
            directVerifiedLabel = "Live Maps"
        )
    }

    /**
     * Live Weather Lookup via zero-key Open-Meteo Forecast + Geocoding API.
     */
    private fun performWeatherLookup(
        cityQuery: String,
        userLocation: UserLocationFix?
    ): SingleToolOutput {
        return try {
            var lat: Double? = null
            var lon: Double? = null
            var placeLabel = ""
            var usedUserLocation = false
            var usedApproxNetwork = false

            // Defensive scrub so filler words like "live" or "check live" can NEVER geocode to Liverpool
            val sanitizedCity = if (cityQuery.isNotBlank()) {
                OxyPromptUnderstanding.extractWeatherLocation("weather in $cityQuery")
            } else {
                ""
            }

            if (sanitizedCity.isNotBlank()) {
                val encoded = URLEncoder.encode(sanitizedCity, "UTF-8")
                val geoReq = Request.Builder()
                    .url("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json")
                    .header("User-Agent", "OXY-4.1-Android-Agent")
                    .build()
                val geoBody = httpClient.newCall(geoReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
                if (geoBody.isNotBlank()) {
                    val first = JSONObject(geoBody).optJSONArray("results")?.optJSONObject(0)
                    if (first != null) {
                        lat = first.optDouble("latitude")
                        lon = first.optDouble("longitude")
                        val name = first.optString("name", sanitizedCity)
                        val admin = first.optString("admin1", "")
                        val country = first.optString("country", "")
                        placeLabel = listOf(name, admin, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
                    }
                }
            }

            if (lat == null || lon == null) {
                val effectiveLoc = userLocation ?: lookupApproxLocationByIpBlocking()
                if (effectiveLoc != null) {
                    lat = effectiveLoc.latitude
                    lon = effectiveLoc.longitude
                    placeLabel = effectiveLoc.label.ifBlank { "Your Location" }
                    usedUserLocation = true
                    usedApproxNetwork = effectiveLoc.isApproximate
                }
            }

            if (lat == null || lon == null || !lat.isFinite() || !lon.isFinite()) {
                return SingleToolOutput(error = "Could not determine your location for weather. Turn on Location/GPS or include a city name.")
            }

            val forecastUrl = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=3"
            val req = Request.Builder()
                .url(forecastUrl)
                .header("User-Agent", "OXY-4.1-Android-Agent")
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return SingleToolOutput(error = "Weather API returned HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
            val root = JSONObject(body)
            val current = root.optJSONObject("current") ?: return SingleToolOutput(error = "Weather data unavailable")
            val tempC = current.optDouble("temperature_2m", Double.NaN)
            val feelsC = current.optDouble("apparent_temperature", Double.NaN)
            val humidity = current.optInt("relative_humidity_2m", -1)
            val windKph = current.optDouble("wind_speed_10m", Double.NaN)
            val wmoCode = current.optInt("weather_code", -1)
            val condition = describeWmoWeatherCode(wmoCode)

            val daily = root.optJSONObject("daily")
            val dates = daily?.optJSONArray("time")
            val maxArr = daily?.optJSONArray("temperature_2m_max")
            val minArr = daily?.optJSONArray("temperature_2m_min")
            val rainArr = daily?.optJSONArray("precipitation_probability_max")
            val codeArr = daily?.optJSONArray("weather_code")

            val reply = buildString {
                appendLine("### Weather in $placeLabel")
                appendLine()
                if (tempC.isFinite()) {
                    val tempF = (tempC * 9.0 / 5.0) + 32.0
                    appendLine("- **Now:** ${String.format(Locale.US, "%.1f°C", tempC)} (${String.format(Locale.US, "%.0f°F", tempF)}) — **$condition**")
                }
                if (feelsC.isFinite()) {
                    appendLine("- **Feels like:** ${String.format(Locale.US, "%.1f°C", feelsC)}")
                }
                if (humidity >= 0) {
                    appendLine("- **Humidity:** $humidity%")
                }
                if (windKph.isFinite()) {
                    appendLine("- **Wind:** ${String.format(Locale.US, "%.1f km/h", windKph)}")
                }
                if (dates != null && maxArr != null && minArr != null && dates.length() > 0) {
                    appendLine()
                    appendLine("**3-Day Forecast**")
                    for (i in 0 until minOf(dates.length(), 3)) {
                        val dayLabel = when (i) {
                            0 -> "Today"
                            1 -> "Tomorrow"
                            else -> dates.optString(i)
                        }
                        val hi = maxArr.optDouble(i, Double.NaN)
                        val lo = minArr.optDouble(i, Double.NaN)
                        val rain = rainArr?.optInt(i, -1) ?: -1
                        val dayCond = describeWmoWeatherCode(codeArr?.optInt(i, -1) ?: -1)
                        val rainSuffix = if (rain >= 0) " • Rain: $rain%" else ""
                        if (hi.isFinite() && lo.isFinite()) {
                            appendLine("- **$dayLabel:** ${String.format(Locale.US, "%.0f°C / %.0f°C", hi, lo)} ($dayCond$rainSuffix)")
                        }
                    }
                }
            }.trim()

            SingleToolOutput(
                summary = reply,
                shortStatus = "Live weather for $placeLabel",
                sources = listOf(CitedSource(title = "Open-Meteo Live Weather ($placeLabel)", url = "https://open-meteo.com/")),
                directVerifiedReply = reply,
                directVerifiedLabel = "Live Weather"
            )
        } catch (e: Exception) {
            SingleToolOutput(error = "Weather lookup failed: ${e.localizedMessage ?: "Network error"}")
        }
    }

    internal fun describeWmoWeatherCode(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Foggy"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61, 63, 65 -> "Rain"
        66, 67 -> "Freezing rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "Variable conditions"
    }

    /**
     * Live Currency Conversion via zero-key open.er-api.com.
     */
    private fun performCurrencyLookup(amount: Double, fromCode: String, toCode: String): SingleToolOutput {
        return try {
            val req = Request.Builder()
                .url("https://open.er-api.com/v6/latest/${URLEncoder.encode(fromCode, "UTF-8")}")
                .header("User-Agent", "OXY-4.1-Android-Agent")
                .build()
            val body = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return SingleToolOutput(error = "Exchange rate API returned HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
            val root = JSONObject(body)
            val rates = root.optJSONObject("rates") ?: return SingleToolOutput(error = "Exchange rates missing")
            if (!rates.has(toCode)) return SingleToolOutput(error = "Unsupported currency $toCode")
            val unitRate = rates.optDouble(toCode, Double.NaN)
            if (!unitRate.isFinite() || unitRate <= 0.0) return SingleToolOutput(error = "Invalid exchange rate")
            val converted = amount * unitRate
            val updatedAt = root.optString("time_last_update_utc", "").take(25)

            val amountFmt = if (amount % 1.0 == 0.0) String.format(Locale.US, "%,.0f", amount) else String.format(Locale.US, "%,.2f", amount)
            val convFmt = String.format(Locale.US, "%,.2f", converted)
            val rateFmt = String.format(Locale.US, "%.4f", unitRate).trimEnd('0').trimEnd('.')

            val reply = buildString {
                appendLine("**$amountFmt $fromCode = $convFmt $toCode**")
                appendLine()
                appendLine("- Live exchange rate: `1 $fromCode = $rateFmt $toCode`")
                if (updatedAt.isNotBlank()) {
                    appendLine("- Updated: $updatedAt")
                }
            }.trim()

            SingleToolOutput(
                summary = reply,
                shortStatus = "Live FX rate ($fromCode → $toCode)",
                sources = listOf(CitedSource(title = "ExchangeRate-API ($fromCode/$toCode)", url = "https://www.exchangerate-api.com/")),
                directVerifiedReply = reply,
                directVerifiedLabel = "Live FX"
            )
        } catch (e: Exception) {
            SingleToolOutput(error = "Currency lookup failed: ${e.localizedMessage ?: "Network error"}")
        }
    }

    /**
     * Fast live factual grounding combining DuckDuckGo Instant Answer API, Wikipedia REST Summary,
     * and DuckDuckGo HTML/Lite web snippets so small on-device models answer knowledge queries accurately.
     */
    private suspend fun performSmartFactGrounding(query: String): SingleToolOutput = coroutineScope {
        val clean = query.trim().take(180)
        val entityQuery = OxyPromptUnderstanding.stripHinglishQuestionBoilerplate(clean)

        val ddgInstantDeferred = async(Dispatchers.IO) {
            runCatching { queryDuckDuckGoInstantAnswer(entityQuery) }.getOrNull()
                ?: if (entityQuery != clean) runCatching { queryDuckDuckGoInstantAnswer(clean) }.getOrNull() else null
        }
        val wikiDeferred = async(Dispatchers.IO) {
            if (isEncyclopedicQuery(entityQuery)) {
                val hits = runCatching { queryWikipediaSearch(entityQuery).take(2) }.getOrDefault(emptyList())
                val enrichedSummary = hits.firstOrNull()?.let { first ->
                    runCatching { queryWikipediaRestSummary(first.title) }.getOrNull()
                }
                enrichedSummary to hits
            } else {
                null to emptyList()
            }
        }
        val webDeferred = async(Dispatchers.IO) {
            runCatching { queryDuckDuckGoResilient(entityQuery).take(3) }.getOrDefault(emptyList())
        }

        val instant = ddgInstantDeferred.await()
        val (wikiSummary, wikiHits) = wikiDeferred.await()
        val webHits = webDeferred.await()

        val factLines = StringBuilder()
        val cited = mutableListOf<CitedSource>()

        if (wikiSummary != null && wikiSummary.snippet.isNotBlank()) {
            factLines.appendLine("PRIMARY ENCYCLOPEDIA SUMMARY (${wikiSummary.title}): ${wikiSummary.snippet}")
            if (wikiSummary.url.startsWith("http")) {
                cited.add(CitedSource(title = "Wikipedia: ${wikiSummary.title}", url = wikiSummary.url))
            }
        }
        if (instant != null && instant.snippet.isNotBlank()) {
            factLines.appendLine("INSTANT FACT (${instant.title}): ${instant.snippet}")
            if (instant.url.startsWith("http")) {
                cited.add(CitedSource(title = instant.title, url = instant.url))
            }
        }
        wikiHits.drop(if (wikiSummary != null) 1 else 0).forEach { hit ->
            if (hit.snippet.isNotBlank()) {
                factLines.appendLine("- Wikipedia (${hit.title}): ${hit.snippet}")
                cited.add(CitedSource(title = "Wikipedia: ${hit.title}", url = hit.url))
            }
        }
        webHits.forEach { hit ->
            if (hit.snippet.isNotBlank()) {
                factLines.appendLine("- ${hit.title}: ${hit.snippet}")
                cited.add(CitedSource(title = hit.title, url = hit.url))
            }
        }

        val finalFacts = factLines.toString().trim()
        val uniqueSources = cited.distinctBy { it.url }.take(5)
        if (finalFacts.isBlank()) {
            SingleToolOutput(error = "No live fact summary found")
        } else {
            SingleToolOutput(
                summary = finalFacts.take(2600),
                shortStatus = "Verified from ${uniqueSources.size.coerceAtLeast(1)} live knowledge sources",
                sources = uniqueSources
            )
        }
    }

    private fun queryDuckDuckGoInstantAnswer(query: String): SearchHit? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
            .header("User-Agent", "OXY-4.1-Android-Agent")
            .build()
        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        if (body.isBlank()) return null
        val root = JSONObject(body)
        val abstractText = root.optString("AbstractText", "").trim()
        val answer = root.optString("Answer", "").trim()
        val heading = root.optString("Heading", "").trim().ifBlank { "Instant Fact" }
        val url = root.optString("AbstractURL", "").trim()
        val combined = listOf(answer, abstractText).filter { it.isNotBlank() }.joinToString(" — ")
        if (combined.isBlank()) return null
        return SearchHit(title = heading, url = url, snippet = combined.take(900))
    }

    internal data class SearchHit(val title: String, val url: String, val snippet: String)

    private fun queryDuckDuckGoResilient(query: String): List<SearchHit> {
        val primary = runCatching { queryDuckDuckGoHtml(query) }.getOrDefault(emptyList())
        if (primary.isNotEmpty()) return primary
        return runCatching { queryDuckDuckGoLite(query) }.getOrDefault(emptyList())
    }

    private fun queryDuckDuckGoHtml(query: String): List<SearchHit> {
        val body = FormBody.Builder()
            .add("q", query)
            .add("kl", "in-en")
            .build()
        val req = Request.Builder()
            .url("https://html.duckduckgo.com/html/")
            .post(body)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .build()

        val postHtml = runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
            }
        }.getOrDefault("")
        val parsedPost = parseDuckDuckGoHtml(postHtml)
        if (parsedPost.isNotEmpty()) return parsedPost

        val encoded = URLEncoder.encode(query, "UTF-8")
        val getReq = Request.Builder()
            .url("https://html.duckduckgo.com/html/?q=$encoded&kl=in-en")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .build()
        val getHtml = httpClient.newCall(getReq).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        return parseDuckDuckGoHtml(getHtml)
    }

    internal fun parseDuckDuckGoHtml(html: String): List<SearchHit> {
        if (html.isBlank()) return emptyList()
        val linkRegex = Regex(
            """<a[^>]*class=['"][^'"]*\bresult__a\b[^'"]*['"][^>]*href=['"]([^'"]+)['"][^>]*>(.*?)</a>|<a[^>]*href=['"]([^'"]+)['"][^>]*class=['"][^'"]*\bresult__a\b[^'"]*['"][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val snippetRegex = Regex(
            """<(?:a|div|span)[^>]*class=['"][^'"]*\bresult__snippet\b[^'"]*['"][^>]*>(.*?)</(?:a|div|span)>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        val links = linkRegex.findAll(html).toList()
        val snippets = snippetRegex.findAll(html).toList()
        val hits = mutableListOf<SearchHit>()

        for (i in links.indices) {
            if (hits.size >= 6) break
            val m = links[i]
            val rawHref = decodeHtmlEntities(m.groupValues[1].ifBlank { m.groupValues[3] }).trim()
            val rawTitle = m.groupValues[2].ifBlank { m.groupValues[4] }
            val resolvedUrl = resolveDdgRedirect(rawHref)
            if (resolvedUrl.contains("duckduckgo.com/y.js", ignoreCase = true) ||
                resolvedUrl.contains("ad_domain=", ignoreCase = true)
            ) {
                continue
            }
            val title = decodeHtmlEntities(rawTitle.replace(Regex("<[^>]+>"), "")).trim()
            val nextStart = links.getOrNull(i + 1)?.range?.first ?: html.length
            val alignedSnippetMatch = snippets.firstOrNull { sm ->
                sm.range.first > m.range.last && sm.range.first < nextStart
            }
            val snippetRaw = alignedSnippetMatch?.groupValues?.getOrNull(1).orEmpty()
            val snippet = decodeHtmlEntities(snippetRaw.replace(Regex("<[^>]+>"), "")).trim()

            if (title.isNotBlank() && resolvedUrl.startsWith("http")) {
                hits.add(SearchHit(title = title, url = resolvedUrl, snippet = snippet))
            }
        }
        return hits
    }

    private fun queryDuckDuckGoLite(query: String): List<SearchHit> {
        val body = FormBody.Builder()
            .add("q", query)
            .add("kl", "in-en")
            .build()
        val req = Request.Builder()
            .url("https://lite.duckduckgo.com/lite/")
            .post(body)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .build()

        val html = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        return parseDuckDuckGoLiteHtml(html)
    }

    internal fun parseDuckDuckGoLiteHtml(html: String): List<SearchHit> {
        if (html.isBlank()) return emptyList()
        val linkRegex = Regex(
            """<a[^>]*class=['"]result-link['"][^>]*href=['"]([^'"]+)['"][^>]*>(.*?)</a>|<a[^>]*href=['"]([^'"]+)['"][^>]*class=['"]result-link['"][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val snippetRegex = Regex(
            """<td[^>]*class=['"]result-snippet['"][^>]*>(.*?)</td>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val links = linkRegex.findAll(html).toList()
        val snippets = snippetRegex.findAll(html).toList()
        val hits = mutableListOf<SearchHit>()
        for (i in links.indices) {
            if (hits.size >= 6) break
            val m = links[i]
            val rawHref = decodeHtmlEntities(m.groupValues[1].ifBlank { m.groupValues[3] }).trim()
            val rawTitle = m.groupValues[2].ifBlank { m.groupValues[4] }
            val resolvedUrl = resolveDdgRedirect(rawHref)
            if (resolvedUrl.contains("duckduckgo.com/y.js", ignoreCase = true) ||
                resolvedUrl.contains("ad_domain=", ignoreCase = true)
            ) {
                continue
            }
            val title = decodeHtmlEntities(rawTitle.replace(Regex("<[^>]+>"), "")).trim()
            val nextStart = links.getOrNull(i + 1)?.range?.first ?: html.length
            val alignedSnippet = snippets.firstOrNull { sm ->
                sm.range.first > m.range.last && sm.range.first < nextStart
            } ?: snippets.getOrNull(i)
            val snippet = alignedSnippet?.groupValues?.getOrNull(1)
                ?.let { decodeHtmlEntities(it.replace(Regex("<[^>]+>"), "")).trim() }
                .orEmpty()
            if (title.isNotBlank() && resolvedUrl.startsWith("http")) {
                hits.add(SearchHit(title = title, url = resolvedUrl, snippet = snippet))
            }
        }
        return hits
    }

    private fun queryWikipediaRestSummary(pageTitle: String): SearchHit? {
        if (pageTitle.isBlank()) return null
        val slug = URLEncoder.encode(pageTitle.trim().replace(" ", "_"), "UTF-8").replace("+", "%20")
        val req = Request.Builder()
            .url("https://en.wikipedia.org/api/rest_v1/page/summary/$slug")
            .header("User-Agent", "OXY-4.1-Android-Agent")
            .header("Accept", "application/json")
            .build()
        val jsonStr = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        if (jsonStr.isBlank()) return null
        val root = JSONObject(jsonStr)
        val type = root.optString("type", "")
        if (type.equals("disambiguation", ignoreCase = true)) return null
        val extract = root.optString("extract", "").trim()
        if (extract.length < 30) return null
        val title = root.optString("title", pageTitle).trim()
        val canonicalUrl = root.optJSONObject("content_urls")
            ?.optJSONObject("desktop")
            ?.optString("page", "")
            ?.takeIf { it.startsWith("http") }
            ?: "https://en.wikipedia.org/wiki/$slug"
        return SearchHit(title = title, url = canonicalUrl, snippet = extract.take(900))
    }

    private fun queryWikipediaSearch(query: String): List<SearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&utf8=&format=json&srlimit=5")
            .header("User-Agent", "OXY-4.1-Android-Agent")
            .build()
        val jsonStr = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }
        val root = JSONObject(jsonStr)
        val items = root.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        val hits = mutableListOf<SearchHit>()
        for (i in 0 until items.length()) {
            val obj = items.getJSONObject(i)
            val title = obj.optString("title")
            val snippet = decodeHtmlEntities(obj.optString("snippet").replace(Regex("<[^>]+>"), ""))
            val url = "https://en.wikipedia.org/wiki/${URLEncoder.encode(title.replace(" ", "_"), "UTF-8")}"
            if (title.isNotBlank()) {
                hits.add(SearchHit(title = title, url = url, snippet = snippet))
            }
        }
        return hits
    }

    private fun resolveDdgRedirect(href: String): String {
        val uddgMatch = Regex("[?&]uddg=([^&]+)").find(href)
        if (uddgMatch != null) {
            return runCatching { URLDecoder.decode(uddgMatch.groupValues[1], "UTF-8") }.getOrDefault(href)
        }
        return if (href.startsWith("//")) "https:$href" else href
    }

    private fun stripHtmlToReadableText(html: String): String {
        var text = html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<noscript[^>]*>.*?</noscript>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<(nav|header|footer|aside|svg)[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<(p|div|br|li|h[1-6]|tr)[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), " ")
        text = decodeHtmlEntities(text)
        return text
            .lines()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length >= 3 }
            .joinToString("\n")
    }

    internal fun decodeHtmlEntities(input: String): String {
        val named = input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&rsquo;", "\u2019")
            .replace("&lsquo;", "\u2018")
            .replace("&rdquo;", "\u201D")
            .replace("&ldquo;", "\u201C")
            .replace("&ndash;", "\u2013")
            .replace("&mdash;", "\u2014")
            .replace("&hellip;", "...")
        val decReplaced = Regex("&#(\\d+);").replace(named) { m ->
            m.groupValues[1].toIntOrNull()?.takeIf { it in 9..0x10FFFF }?.let { code ->
                runCatching { String(Character.toChars(code)) }.getOrNull()
            } ?: m.value
        }
        return Regex("&#x([0-9a-fA-F]+);").replace(decReplaced) { m ->
            m.groupValues[1].toIntOrNull(16)?.takeIf { it in 9..0x10FFFF }?.let { code ->
                runCatching { String(Character.toChars(code)) }.getOrNull()
            } ?: m.value
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
