package com.example.agent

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
    val directVerifiedReply: String? = null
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
        val effectivePrompt = OxyPromptUnderstanding.resolveEffectiveSearchQuery(prompt, recentHistory)
        val detectedUrl = urlRegex.find(prompt)?.value?.trimEnd('.', ',', ')', ';')
        val isGitHubUrl = detectedUrl != null && githubRegex.containsMatchIn(detectedUrl)
        val lower = effectivePrompt.lowercase(Locale.ROOT)
        val wantsDeepResearch = requestedMode == OxyToolMode.DEEP_RESEARCH ||
            (requestedMode == OxyToolMode.AUTO && detectedUrl == null && !hasImage && attachedDocument == null &&
                OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, deepResearchPhrases) &&
                !isLocalPoiQuery(effectivePrompt))
        val hasLiveSearchIntent = OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, liveWebSearchPhrases) ||
            (OxyPromptUnderstanding.containsWord(lower, "latest") && OxyPromptUnderstanding.containsWord(lower, "news")) ||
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
        val effectivePrompt = OxyPromptUnderstanding.resolveEffectiveSearchQuery(prompt, recentHistory)
        if (!isLocalPoiQuery(effectivePrompt)) return false
        val lower = effectivePrompt.lowercase(Locale.ROOT)
        val explicitSelfLocation = Regex(
            """\b(near\s+me|around\s+me|to\s+me|by\s+me|near\s+here|around\s+here|from\s+here|my\s+location|current\s+location)\b"""
        ).containsMatchIn(lower)
        if (explicitSelfLocation) return true
        val targets = extractNearTargets(effectivePrompt)
        return targets.any { it.locality.isBlank() }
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
        onBrowserEvent: suspend (BrowserResearchEvent) -> Unit = {},
        onTraceUpdate: suspend (AgentTraceStep) -> Unit
    ): ToolExecutionResult = withContext(Dispatchers.IO) {
        val detectedUrl = urlRegex.find(prompt)?.value?.trimEnd('.', ',', ')', ';')
        val effectivePrompt = OxyPromptUnderstanding.resolveEffectiveSearchQuery(prompt, recentHistory)
        val effectiveMode = resolveEffectiveMode(prompt, requestedMode, hasImage, attachedDocument, recentHistory)

        val contextBuilder = StringBuilder()
        val sources = mutableListOf<CitedSource>()
        var directVerifiedReply: String? = null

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
                val searchResult = performWebSearch(effectivePrompt)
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
                onTraceUpdate(
                    AgentTraceStep(
                        title = "Vision Encoder",
                        detail = if (hasImage) "Prepared multimodal image frame for visual reasoning" else "Vision mode active (no image attached)",
                        status = TraceStepStatus.DONE,
                        durationMs = 12L
                    )
                )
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
                                detail = "Direct on-device reasoning selected",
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
            directVerifiedReply = directVerifiedReply
        )
    }

    private data class SingleToolOutput(
        val summary: String = "",
        val shortStatus: String = "",
        val sources: List<CitedSource> = emptyList(),
        val error: String? = null,
        val directVerifiedReply: String? = null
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
                resp.body?.string().orEmpty()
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

        // 2. High-precision Local POI / Place Search (with distance in km & addresses)
        if (isLocalPoiQuery(rawTrimmed) || isLocalPoiQuery(cleanedQuery)) {
            val poiOutput = performLocalPoiSearch(
                query = if (cleanedQuery.length >= 3) cleanedQuery else rawTrimmed,
                userLocation = userLocation
            )
            if (poiOutput.error == null && poiOutput.sources.isNotEmpty()) {
                return poiOutput
            }
        }

        // 3. DuckDuckGo HTML / Lite web search for general queries
        val effectiveQuery = if (cleanedQuery.count { it.isLetterOrDigit() } >= 2) cleanedQuery else rawTrimmed
        val ddgResults = runCatching { queryDuckDuckGoHtml(effectiveQuery) }.getOrDefault(emptyList())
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

        // 4. Wikipedia search ONLY for general encyclopedic topics (never for POI/local/near queries)
        if (isEncyclopedicQuery(effectiveQuery)) {
            val wikiResults = runCatching { queryWikipediaSearch(effectiveQuery) }.getOrDefault(emptyList())
            if (wikiResults.isNotEmpty()) {
                val formatted = wikiResults.mapIndexed { idx, item ->
                    "${idx + 1}. ${item.title}\n   URL: ${item.url}\n   Snippet: ${item.snippet}"
                }.joinToString("\n\n")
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

    private data class ParsedLocalPoi(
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
            .replace(Regex("""\b(to me|around me|near me|near here|closest to me|nearest to me|by me)\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[?!.,]+$"""), "")
            .trim()

        // Match natural location prepositions including "nearest hospital to isanpur chokdi",
        // "nearest airport to isanpur", "hospital near isanpur", "bank in maninagar", "atm at narol".
        val nearPattern = Regex(
            """\b(?:closest\s+to|nearest\s+to|next\s+to|near\s+to|near|nearby|around|in|at|to)\s+([a-zA-Z0-9\s,\-]+)$""",
            RegexOption.IGNORE_CASE
        )
        val match = nearPattern.find(cleanLower)
        val rawLocality = match?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val rawPoi = if (match != null) {
            cleanLower.substring(0, match.range.first).trim()
        } else {
            cleanLower
        }

        val cleanedPoi = rawPoi
            .replace(
                Regex(
                    """^(?:please\s+)?(?:can you\s+)?(?:find me|find|locate|search|lookup|show me|show|give me|list|tell me|where is|where are)\s+""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(
                Regex("""^(?:a|an|the|any|some|best|top|good|nearest|closest|nearby)\s+""", RegexOption.IGNORE_CASE),
                ""
            )
            .replace(
                Regex("""^(?:a|an|the|nearest|closest|nearby)\s+""", RegexOption.IGNORE_CASE),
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
        val req = Request.Builder()
            .url("https://overpass-api.de/api/interpreter?data=$encoded")
            .header("User-Agent", "OXY-4.1-Android-Agent (OpenSource Android AI; mr_gaming1141@github.com)")
            .build()

        val body = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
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

        // 1. Live OpenStreetMap Overpass API search with adaptive radius (supports both categorized and custom POIs)
        val effectiveOverpassFilter = target.osmOverpassFilter ?: run {
            val safeTerm = poiTerm.replace(Regex("""[^a-zA-Z0-9\s\-]"""), "").trim()
            if (safeTerm.length >= 3) """["name"~"$safeTerm",i]""" else null
        }
        if (refCoords != null && effectiveOverpassFilter != null) {
            runCatching {
                poiList.addAll(
                    queryOverpassNearbyPois(
                        refCoords = refCoords,
                        osmFilter = effectiveOverpassFilter,
                        poiLabel = poiTerm,
                        radiusMeters = target.searchRadiusMeters
                    )
                )
            }
            if (poiList.size < 2 && target.searchRadiusMeters < 20_000) {
                runCatching {
                    poiList.addAll(
                        queryOverpassNearbyPois(
                            refCoords = refCoords,
                            osmFilter = effectiveOverpassFilter,
                            poiLabel = poiTerm,
                            radiusMeters = target.searchRadiusMeters * 2
                        )
                    )
                }
            }
        }

        // 2. Live OpenStreetMap Nominatim bounded search (companion/fallback for arbitrary POIs)
        if (poiList.size < maxItems) {
            val nominatimQuery = buildString {
                if (!target.brandFilter.isNullOrBlank()) {
                    append(target.brandFilter).append(" ")
                }
                append(poiTerm)
                val targetLoc = cleanLocality.ifBlank { locality }.ifBlank { userLocation?.label.orEmpty() }
                if (targetLoc.isNotBlank()) {
                    append(" ").append(targetLoc)
                }
            }
            val searchDeltas = if (target.searchRadiusMeters >= 20_000) listOf(0.40) else listOf(0.08, 0.25)
            for (deltaDeg in searchDeltas) {
                if (poiList.size >= maxItems) break
                runCatching {
                    val encoded = URLEncoder.encode(nominatimQuery, "UTF-8")
                    val viewboxParam = if (refCoords != null) {
                        "&viewbox=${refCoords.second - deltaDeg},${refCoords.first + deltaDeg},${refCoords.second + deltaDeg},${refCoords.first - deltaDeg}&bounded=1"
                    } else {
                        ""
                    }
                    val req = Request.Builder()
                        .url("https://nominatim.openstreetmap.org/search?q=$encoded&format=json&addressdetails=1&extratags=1&limit=8$viewboxParam")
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

        // Prioritize requested brand matches (e.g. HP / IndianOil / BPCL) when asked
        val filtered = when (target.brandFilter) {
            "HP" -> {
                val matched = poiList.filter {
                    it.name.contains("hp", ignoreCase = true) ||
                        it.name.contains("hindustan", ignoreCase = true) ||
                        it.amenities.contains("hp", ignoreCase = true)
                }
                if (matched.isNotEmpty()) matched else poiList
            }
            "Bharat Petroleum" -> {
                val matched = poiList.filter {
                    it.name.contains("bharat", ignoreCase = true) ||
                        it.name.contains("bpcl", ignoreCase = true)
                }
                if (matched.isNotEmpty()) matched else poiList
            }
            "IndianOil" -> {
                val matched = poiList.filter {
                    it.name.contains("indian", ignoreCase = true) ||
                        it.name.contains("iocl", ignoreCase = true)
                }
                if (matched.isNotEmpty()) matched else poiList
            }
            "Jio-bp" -> {
                val matched = poiList.filter {
                    it.name.contains("jio", ignoreCase = true) ||
                        it.name.contains("reliance", ignoreCase = true)
                }
                if (matched.isNotEmpty()) matched else poiList
            }
            else -> poiList
        }

        return filtered
            .distinctBy { it.name.lowercase(Locale.ROOT) }
            .sortedBy { it.distanceKm ?: 999.0 }
            .take(maxItems)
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
            val webFallback = if (osmPois.isEmpty()) {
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
                val areaLabel = when {
                    target.locality.isNotBlank() -> " near ${target.locality.replaceFirstChar { c -> c.uppercaseChar() }}"
                    !userLocation?.label.isNullOrBlank() -> " near ${userLocation!!.label}"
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
                        appendLine("${idx + 1}. **${poi.name}** — **~$distStr**")
                        appendLine("   - Address: ${poi.address}")
                        if (poi.amenities.isNotBlank()) {
                            appendLine("   - Details: ${poi.amenities}")
                        }
                        appendLine("   - Map: ${poi.mapUrl}")
                        val distTag = poi.distanceKm?.let { String.format(Locale.US, " (~%.1f km)", it) }.orEmpty()
                        allSources.add(CitedSource(title = "${poi.name}$distTag", url = poi.mapUrl))
                    }
                } else if (webItems.isNotEmpty()) {
                    webItems.forEachIndexed { idx, item ->
                        appendLine("${idx + 1}. **${item.title}**")
                        if (item.snippet.isNotBlank()) {
                            appendLine("   - ${item.snippet}")
                        }
                        appendLine("   - Source: ${item.url}")
                        allSources.add(CitedSource(title = item.title, url = item.url))
                    }
                } else {
                    appendLine("- No live map or web matches found for $headingName$areaLabel right now.")
                }
                appendLine()
            }
        }.trim()

        val statusSummary = if (targets.size > 1) {
            val labels = targets.joinToString(" + ") { t ->
                if (!t.brandFilter.isNullOrBlank()) "${t.brandFilter} ${t.poiTerm}" else t.poiTerm
            }
            "Found verified results for $labels (${allSources.size} sources)"
        } else {
            val first = targets.first()
            "Found ${allSources.size} nearby ${first.poiTerm} places with km distances"
        }

        return SingleToolOutput(
            summary = markdownReply,
            shortStatus = statusSummary,
            sources = allSources.distinctBy { it.url }.take(10),
            directVerifiedReply = if (totalOsmPlaces > 0 || targets.size > 1) markdownReply else null
        )
    }

    /**
     * Fast live factual grounding combining DuckDuckGo Instant Answer API, Wikipedia Summary,
     * and DuckDuckGo web snippets so small on-device models answer knowledge queries accurately.
     */
    private suspend fun performSmartFactGrounding(query: String): SingleToolOutput = coroutineScope {
        val clean = query.trim().take(180)
        val ddgInstantDeferred = async(Dispatchers.IO) {
            runCatching { queryDuckDuckGoInstantAnswer(clean) }.getOrNull()
        }
        val wikiDeferred = async(Dispatchers.IO) {
            if (isEncyclopedicQuery(clean)) {
                runCatching { queryWikipediaSearch(clean).take(2) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
        }
        val webDeferred = async(Dispatchers.IO) {
            runCatching { queryDuckDuckGoHtml(clean).take(3) }.getOrDefault(emptyList())
        }

        val instant = ddgInstantDeferred.await()
        val wikiHits = wikiDeferred.await()
        val webHits = webDeferred.await()

        val factLines = StringBuilder()
        val cited = mutableListOf<CitedSource>()

        if (instant != null && instant.snippet.isNotBlank()) {
            factLines.appendLine("PRIMARY SUMMARY (${instant.title}): ${instant.snippet}")
            if (instant.url.startsWith("http")) {
                cited.add(CitedSource(title = instant.title, url = instant.url))
            }
        }
        wikiHits.forEach { hit ->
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

    private data class SearchHit(val title: String, val url: String, val snippet: String)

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

        val html = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            resp.body?.string().orEmpty()
        }

        val linkRegex = Regex(
            """<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val snippetRegex = Regex(
            """<a[^>]*class="result__snippet"[^>]*>(.*?)</a>|<div[^>]*class="result__snippet"[^>]*>(.*?)</div>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        val links = linkRegex.findAll(html).toList()
        val snippets = snippetRegex.findAll(html).toList()
        val hits = mutableListOf<SearchHit>()

        for (i in 0 until minOf(links.size, 6)) {
            val rawHref = links[i].groupValues[1]
            val resolvedUrl = resolveDdgRedirect(rawHref)
            val title = decodeHtmlEntities(links[i].groupValues[2].replace(Regex("<[^>]+>"), "")).trim()
            val snippetRaw = snippets.getOrNull(i)?.let { m ->
                m.groupValues[1].ifBlank { m.groupValues[2] }
            }.orEmpty()
            val snippet = decodeHtmlEntities(snippetRaw.replace(Regex("<[^>]+>"), "")).trim()

            if (title.isNotBlank() && resolvedUrl.startsWith("http")) {
                hits.add(SearchHit(title = title, url = resolvedUrl, snippet = snippet))
            }
        }
        return hits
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

    private fun decodeHtmlEntities(input: String): String = input
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
