package com.example.agent

import com.example.data.model.AgentTraceStep
import com.example.data.model.AttachedDocument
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
import java.util.concurrent.TimeUnit

data class ToolExecutionResult(
    val toolContext: String,
    val sources: List<CitedSource>,
    val effectiveMode: OxyToolMode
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
    private val searchKeywords = listOf(
        "search", "latest", "news", "today", "price", "update", "current",
        "weather", "score", "release", "trending", "who is", "what happened",
        "benchmark", "compare", "changelog", "version", "documentation", "docs", "2025", "2026"
    )

    fun resolveEffectiveMode(
        prompt: String,
        requestedMode: OxyToolMode,
        hasImage: Boolean,
        attachedDocument: AttachedDocument?
    ): OxyToolMode {
        val detectedUrl = urlRegex.find(prompt)?.value?.trimEnd('.', ',', ')', ';')
        val isGitHubUrl = detectedUrl != null && githubRegex.containsMatchIn(detectedUrl)
        val wantsSearch = requestedMode == OxyToolMode.SEARCH ||
            (requestedMode == OxyToolMode.AUTO && detectedUrl == null && !hasImage && attachedDocument == null &&
                searchKeywords.any { prompt.lowercase().contains(it) })

        return when {
            requestedMode == OxyToolMode.DEEP_RESEARCH -> OxyToolMode.DEEP_RESEARCH
            requestedMode == OxyToolMode.GITHUB || (requestedMode == OxyToolMode.AUTO && isGitHubUrl) -> OxyToolMode.GITHUB
            requestedMode == OxyToolMode.LINK || (requestedMode == OxyToolMode.AUTO && detectedUrl != null && !isGitHubUrl) -> OxyToolMode.LINK
            wantsSearch -> OxyToolMode.SEARCH
            requestedMode == OxyToolMode.IMAGE || hasImage -> OxyToolMode.IMAGE
            else -> OxyToolMode.AUTO
        }
    }

    suspend fun executeTools(
        prompt: String,
        requestedMode: OxyToolMode,
        hasImage: Boolean,
        attachedDocument: AttachedDocument?,
        onTraceUpdate: suspend (AgentTraceStep) -> Unit
    ): ToolExecutionResult = withContext(Dispatchers.IO) {
        val detectedUrl = urlRegex.find(prompt)?.value?.trimEnd('.', ',', ')', ';')
        val effectiveMode = resolveEffectiveMode(prompt, requestedMode, hasImage, attachedDocument)

        val contextBuilder = StringBuilder()
        val sources = mutableListOf<CitedSource>()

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

        when (effectiveMode) {
            OxyToolMode.DEEP_RESEARCH -> {
                val searchStart = System.currentTimeMillis()
                onTraceUpdate(
                    AgentTraceStep(
                        title = "Deep Research: Search",
                        detail = "Discovering top sources for \"${prompt.take(65)}\"…",
                        status = TraceStepStatus.RUNNING
                    )
                )
                val searchResult = performWebSearch(prompt)
                val searchElapsed = System.currentTimeMillis() - searchStart
                if (searchResult.error == null && searchResult.sources.isNotEmpty()) {
                    contextBuilder.appendLine("DEEP RESEARCH SEARCH SNIPPETS:")
                    contextBuilder.appendLine(searchResult.summary)
                    contextBuilder.appendLine()
                    sources.addAll(searchResult.sources)
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Deep Research: Search",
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
                            title = "Deep Research: Reading Pages",
                            detail = "Extracting full text from top ${topUrls.size} distinct domains in parallel…",
                            status = TraceStepStatus.RUNNING
                        )
                    )

                    val fetchedPages = coroutineScope {
                        topUrls.map { src ->
                            async { src to fetchWebPage(src.url) }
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

                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Deep Research: Reading Pages",
                            detail = "Read $successCount of ${topUrls.size} full articles",
                            status = if (successCount > 0) TraceStepStatus.DONE else TraceStepStatus.ERROR,
                            durationMs = System.currentTimeMillis() - readStart
                        )
                    )
                } else {
                    contextBuilder.appendLine("DEEP RESEARCH NOTE: ${searchResult.error ?: "No results found"}")
                    onTraceUpdate(
                        AgentTraceStep(
                            title = "Deep Research: Search",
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
                onTraceUpdate(
                    AgentTraceStep(
                        title = "Live Web Search",
                        detail = "Searching web for \"${prompt.take(70)}\"…",
                        status = TraceStepStatus.RUNNING
                    )
                )
                val searchResult = performWebSearch(prompt)
                val elapsed = System.currentTimeMillis() - start
                if (searchResult.error == null) {
                    contextBuilder.appendLine("LIVE WEB SEARCH RESULTS:")
                    contextBuilder.appendLine(searchResult.summary)
                    sources.addAll(searchResult.sources)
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

        ToolExecutionResult(
            toolContext = contextBuilder.toString().trim(),
            sources = sources.distinctBy { it.url }.take(10),
            effectiveMode = effectiveMode
        )
    }

    private data class SingleToolOutput(
        val summary: String = "",
        val shortStatus: String = "",
        val sources: List<CitedSource> = emptyList(),
        val error: String? = null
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

    private fun performWebSearch(query: String): SingleToolOutput {
        val cleanedQuery = query
            .replace(Regex("^(deep research|research|search|find|lookup)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()
            .take(200)

        val ddgResults = runCatching { queryDuckDuckGoHtml(cleanedQuery) }.getOrDefault(emptyList())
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

        val wikiResults = runCatching { queryWikipediaSearch(cleanedQuery) }.getOrDefault(emptyList())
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

        return SingleToolOutput(
            error = "Live web search returned no snippets (network or rate-limit); synthesizing from model knowledge."
        )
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
