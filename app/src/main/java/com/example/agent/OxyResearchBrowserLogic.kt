package com.example.agent

import java.net.URI
import java.net.URLEncoder
import java.util.Locale

enum class ResearchPageStatus {
    DISCOVERED,
    READING,
    READ,
    FAILED
}

data class ResearchPageEntry(
    val url: String,
    val title: String,
    val domain: String = OxyBrowserUrlSanitizer.extractDisplayDomain(url),
    val status: ResearchPageStatus = ResearchPageStatus.DISCOVERED
)

enum class ResearchBrowserPane {
    BROWSER,
    SIDE_BRAIN
}

data class GeminiSideBrainState(
    val isRunning: Boolean = false,
    val statusText: String = "Idle — ready to browse & think in background",
    val activeGoal: String = "",
    val modelUsed: String = "",
    val streamingOutput: String = "",
    val completedOutput: String = "",
    val sources: List<com.example.data.model.CitedSource> = emptyList(),
    val errorMessage: String? = null,
    val hasUnreadResult: Boolean = false,
    val lastUpdatedMs: Long = 0L
) {
    val displayOutput: String
        get() = if (isRunning && streamingOutput.isNotBlank()) streamingOutput else completedOutput
}

data class ResearchBrowserState(
    val isOpen: Boolean = false,
    val activePane: ResearchBrowserPane = ResearchBrowserPane.BROWSER,
    val watchLiveEnabled: Boolean = false,
    val currentUrl: String = DEFAULT_HOME_URL,
    val pageTitle: String = "OXY Research Browser",
    val isLoading: Boolean = false,
    val loadProgress: Int = 0,
    val isAiBrowsing: Boolean = false,
    val aiActivityBanner: String? = null,
    val visitedPages: List<ResearchPageEntry> = emptyList(),
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val errorMessage: String? = null,
    val extractedPageText: String = "",
    val navigationNonce: Long = 0L,
    val sideBrain: GeminiSideBrainState = GeminiSideBrainState()
) {
    companion object {
        const val DEFAULT_HOME_URL = "https://duckduckgo.com/"
    }
}

sealed interface BrowserResearchEvent {
    data class SearchStarted(val query: String, val searchUrl: String) : BrowserResearchEvent
    data class SourcesDiscovered(val pages: List<ResearchPageEntry>) : BrowserResearchEvent
    data class ReadingPage(val url: String, val title: String) : BrowserResearchEvent
    data class PageExtracted(val url: String, val title: String, val extractedText: String) : BrowserResearchEvent
    data class PageFailed(val url: String, val reason: String) : BrowserResearchEvent
    data class ResearchFinished(val summaryStatus: String) : BrowserResearchEvent
}

/**
 * Security-hardened URL sanitizer and text cleaner for the in-app OXY Research Browser.
 * Restricts navigation strictly to HTTP/HTTPS and converts search phrases to DuckDuckGo URLs.
 */
object OxyBrowserUrlSanitizer {

    private val BLOCKED_SCHEMES = listOf(
        "javascript:", "file:", "content:", "data:", "vbscript:", "intent:", "blob:", "about:"
    )

    private val DOMAIN_LIKE_REGEX = Regex(
        """^([a-zA-Z0-9-]+\.)+[a-zA-Z]{2,}(?::\d{1,5})?(/[^\s]*)?$"""
    )

    fun isSafeHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        if (BLOCKED_SCHEMES.any { lower.startsWith(it) }) return false
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val host = uri.host ?: return false
        return host.isNotBlank() && !host.contains(" ")
    }

    /**
     * Resolves omnibox input into a safe HTTPS/HTTP URL.
     * Returns null ONLY if the input explicitly attempts a blocked scheme (e.g., javascript:, file://).
     */
    fun resolveOmniboxInput(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ResearchBrowserState.DEFAULT_HOME_URL

        val lower = trimmed.lowercase(Locale.ROOT)
        if (BLOCKED_SCHEMES.any { lower.startsWith(it) }) {
            return null
        }

        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            return if (isSafeHttpUrl(trimmed)) trimmed else null
        }

        if (!trimmed.contains(" ") && DOMAIN_LIKE_REGEX.matches(trimmed)) {
            val upgraded = "https://$trimmed"
            return if (isSafeHttpUrl(upgraded)) upgraded else null
        }

        return buildSearchUrl(trimmed)
    }

    fun buildSearchUrl(query: String): String {
        val clean = query.trim().take(240)
        if (clean.isEmpty()) return ResearchBrowserState.DEFAULT_HOME_URL
        val encoded = URLEncoder.encode(clean, "UTF-8")
        return "https://duckduckgo.com/?q=$encoded"
    }

    fun extractDisplayDomain(url: String): String {
        val host = runCatching { URI(url.trim()).host }.getOrNull().orEmpty()
        return host.removePrefix("www.").ifBlank {
            url.removePrefix("https://").removePrefix("http://").substringBefore('/').take(28)
        }
    }

    fun cleanExtractedDomText(rawEvaluateJsResult: String?): String {
        if (rawEvaluateJsResult.isNullOrBlank() || rawEvaluateJsResult == "null") return ""
        val decoded = decodeJsStringLiteral(rawEvaluateJsResult)
        return decoded
            .replace("\r\n", "\n")
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
            .take(18_000)
    }

    private fun decodeJsStringLiteral(raw: String): String {
        val trimmed = raw.trim()
        val inner = if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
        val sb = StringBuilder(inner.length)
        var i = 0
        while (i < inner.length) {
            val ch = inner[i]
            if (ch == '\\' && i + 1 < inner.length) {
                when (val next = inner[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'u' -> {
                        if (i + 5 < inner.length) {
                            val hex = inner.substring(i + 2, i + 6)
                            val code = hex.toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                            } else {
                                sb.append(ch)
                                i += 1
                            }
                        } else {
                            sb.append(ch)
                            i += 1
                        }
                    }
                    else -> { sb.append(next); i += 2 }
                }
            } else {
                sb.append(ch)
                i += 1
            }
        }
        return sb.toString()
    }

    fun mergeVisitedPage(
        existing: List<ResearchPageEntry>,
        incoming: ResearchPageEntry,
        maxEntries: Int = 12
    ): List<ResearchPageEntry> {
        if (!isSafeHttpUrl(incoming.url)) return existing
        val idx = existing.indexOfFirst { it.url == incoming.url }
        return if (idx >= 0) {
            existing.toMutableList().apply {
                val prev = this[idx]
                this[idx] = prev.copy(
                    title = incoming.title.ifBlank { prev.title },
                    status = incoming.status
                )
            }
        } else {
            (existing + incoming).takeLast(maxEntries)
        }
    }
}
