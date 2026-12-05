package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class OxyThemeMode(val label: String, val subtitle: String, val isLight: Boolean) {
    DARK("Charcoal Dark", "Authentic matte #212121 canvas", false),
    OLED_BLACK("OLED Pitch-Black", "True #000000 battery saver", false),
    LIGHT("Crisp Light", "High-contrast daylight mode", true);

    companion object {
        fun safeValueOf(raw: String?): OxyThemeMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DARK
    }
}

enum class OxyToolMode(val label: String, val badge: String) {
    AUTO("Auto", "AUTO"),
    SEARCH("Web Search", "SEARCH"),
    DEEP_RESEARCH("Deep Research", "RESEARCH"),
    LINK("Read Link", "LINK"),
    GITHUB("GitHub", "GITHUB"),
    IMAGE("Vision", "VISION");

    companion object {
        fun safeValueOf(raw: String?): OxyToolMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

enum class AccentColorKey(val label: String) {
    CYAN("White"),
    TEAL("Emerald"),
    INDIGO("Blue"),
    AMBER("Amber");

    companion object {
        fun safeValueOf(raw: String?): AccentColorKey =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CYAN
    }
}

enum class TraceStepStatus {
    RUNNING, DONE, ERROR;

    companion object {
        fun safeValueOf(raw: String?): TraceStepStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DONE
    }
}

enum class LocalModelFormat(val label: String, val extension: String) {
    MEDIAPIPE_TASK("In-App Offline (.task)", "task"),
    LITERT_LM("LiteRT-LM (.litertlm)", "litertlm");

    companion object {
        fun fromExtension(ext: String): LocalModelFormat =
            if (ext.equals("litertlm", ignoreCase = true)) LITERT_LM else MEDIAPIPE_TASK
    }
}

data class DeviceRamInfo(
    val totalRamGb: Float = 0f,
    val availableRamGb: Float = 0f
) {
    val isEightGbTier: Boolean
        get() = totalRamGb >= 7.2f

    val summaryLabel: String
        get() = if (totalRamGb > 0f) {
            String.format(java.util.Locale.US, "%.1f GB RAM detected", totalRamGb)
        } else {
            "On-device RAM"
        }
}

enum class ModelDownloadPhase {
    IDLE,
    DOWNLOADING,
    COMPLETED,
    CANCELLED,
    ERROR
}

data class DownloadableModelSpec(
    val id: String,
    val title: String,
    val shortBadge: String,
    val subtitle: String,
    val fileName: String,
    val downloadUrl: String,
    val approxSizeLabel: String,
    val format: LocalModelFormat,
    val recommendedRamGb: Int,
    val supportsContextNote: String,
    val fallbackUrls: List<String> = emptyList()
)

data class InstalledLocalModel(
    val fileName: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val format: LocalModelFormat,
    val lastModifiedMs: Long
)

data class ModelDownloadProgress(
    val modelId: String,
    val fileName: String,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val isDownloading: Boolean,
    val phase: ModelDownloadPhase = if (isDownloading) ModelDownloadPhase.DOWNLOADING else ModelDownloadPhase.IDLE,
    val error: String? = null
)

data class LocalAccountProfile(
    val accountId: String = "",
    val displayName: String = "",
    val isSignedIn: Boolean = false
)

data class AgentTraceStep(
    val title: String = "",
    val detail: String = "",
    val status: TraceStepStatus = TraceStepStatus.DONE,
    val durationMs: Long = 0L
) {
    fun toMap(): Map<String, Any> = mapOf(
        "title" to title.take(120),
        "detail" to detail.take(500),
        "status" to status.name,
        "durationMs" to durationMs
    )

    companion object {
        fun fromMap(map: Map<String, Any?>): AgentTraceStep = AgentTraceStep(
            title = (map["title"] as? String).orEmpty(),
            detail = (map["detail"] as? String).orEmpty(),
            status = TraceStepStatus.safeValueOf(map["status"] as? String),
            durationMs = (map["durationMs"] as? Number)?.toLong() ?: 0L
        )
    }
}

data class CitedSource(
    val title: String = "",
    val url: String = ""
) {
    fun toMap(): Map<String, Any> = mapOf(
        "title" to title.take(160),
        "url" to url.take(500)
    )

    companion object {
        fun fromMap(map: Map<String, Any?>): CitedSource = CitedSource(
            title = (map["title"] as? String).orEmpty(),
            url = (map["url"] as? String).orEmpty()
        )
    }
}

data class MessageBranch(
    val content: String = "",
    val engineUsed: String = "",
    val traceSteps: List<Map<String, Any?>> = emptyList(),
    val sources: List<Map<String, Any?>> = emptyList(),
    val createdAtMs: Long = 0L
) {
    fun toMap(): Map<String, Any> = mapOf(
        "content" to content.take(50000),
        "engineUsed" to engineUsed.take(80),
        "traceSteps" to traceSteps.take(20),
        "sources" to sources.take(20),
        "createdAtMs" to createdAtMs
    )

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromMap(map: Map<String, Any?>): MessageBranch = MessageBranch(
            content = (map["content"] as? String).orEmpty(),
            engineUsed = (map["engineUsed"] as? String).orEmpty(),
            traceSteps = (map["traceSteps"] as? List<Map<String, Any?>>).orEmpty(),
            sources = (map["sources"] as? List<Map<String, Any?>>).orEmpty(),
            createdAtMs = (map["createdAtMs"] as? Number)?.toLong() ?: 0L
        )
    }
}

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "New Chat",
    val personaId: String = "builtin_oxy_core",
    val pinned: Boolean = false,
    val lastMessagePreview: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = "user",
    val content: String = "",
    val toolMode: String = OxyToolMode.AUTO.name,
    val engineUsed: String = "",
    val attachmentSummary: String? = null,
    val traceSteps: List<Map<String, Any?>> = emptyList(),
    val sources: List<Map<String, Any?>> = emptyList(),
    val branches: List<Map<String, Any?>> = emptyList(),
    val activeBranchIndex: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun parsedBranches(): List<MessageBranch> {
        if (branches.isEmpty()) {
            return if (content.isNotBlank()) {
                listOf(
                    MessageBranch(
                        content = content,
                        engineUsed = engineUsed,
                        traceSteps = traceSteps,
                        sources = sources,
                        createdAtMs = (createdAt?.seconds ?: 0L) * 1000L
                    )
                )
            } else {
                emptyList()
            }
        }
        return branches.map { MessageBranch.fromMap(it) }
    }

    fun activeBranch(): MessageBranch? {
        val list = parsedBranches()
        if (list.isEmpty()) return null
        val safeIdx = activeBranchIndex.coerceIn(0, list.lastIndex)
        return list[safeIdx]
    }

    fun parsedTraceSteps(): List<AgentTraceStep> {
        val raw = activeBranch()?.traceSteps ?: traceSteps
        return raw.map { AgentTraceStep.fromMap(it) }
    }

    fun parsedSources(): List<CitedSource> {
        val raw = activeBranch()?.sources ?: sources
        return raw.map { CitedSource.fromMap(it) }.filter { it.url.isNotBlank() }
    }
}

@Keep
@IgnoreExtraProperties
data class AgentPersona(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val tagline: String = "",
    val systemPrompt: String = "",
    val defaultToolMode: String = OxyToolMode.AUTO.name,
    val accentColorKey: String = AccentColorKey.CYAN.name,
    val builtIn: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PromptTemplate(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val category: String = "General",
    val promptText: String = "",
    val recommendedTool: String = OxyToolMode.AUTO.name,
    val builtIn: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class MemoryFact(
    @DocumentId val id: String = "",
    val userId: String = "",
    val fact: String = "",
    val category: String = "Preference",
    val enabled: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null
)

data class AttachedDocument(
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val extractedText: String
)

data class OxySettings(
    val onDeviceModelPath: String = "",
    val ttsSpeechRate: Float = 1.0f,
    val autoReadAloudVoiceMode: Boolean = true,
    val activePersonaId: String = "builtin_oxy_core",
    val themeMode: OxyThemeMode = OxyThemeMode.DARK,
    val contextLength: Int = DEFAULT_CONTEXT_LENGTH,
    val temperature: Float = 0.7f,
    val maxTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS,
    val deepThinkEnabled: Boolean = false,
    val hasCompletedInitialModelPicker: Boolean = false
) {
    val activeModelDisplayName: String
        get() {
            val fileName = onDeviceModelPath.substringAfterLast('/').trim()
            if (fileName.isBlank()) return "Select Offline Model"
            return OxyOpenSourceModelSpec.curatedDownloadableModels
                .firstOrNull { it.fileName.equals(fileName, ignoreCase = true) }
                ?.shortBadge
                ?: fileName.substringBeforeLast('.').take(26)
        }

    companion object {
        const val MIN_CONTEXT_LENGTH = 1024
        const val DEFAULT_CONTEXT_LENGTH = 4096
        const val MAX_CONTEXT_LENGTH = 16384
        const val MIN_OUTPUT_TOKENS = 256
        const val DEFAULT_MAX_OUTPUT_TOKENS = 4096
        const val MAX_OUTPUT_TOKENS = 16384
        val CONTEXT_PRESETS = listOf(1024, 2048, 4096, 8192, 12288, 16384)
    }
}

object OxyOpenSourceModelSpec {
    const val MODEL_NAME = "oxy-4.1"
    const val CREATOR_HANDLE = "MR_GAMING1141"

    val curatedDownloadableModels: List<DownloadableModelSpec> = listOf(
        DownloadableModelSpec(
            id = "gemma3_1b_int4_task",
            title = "OXY 4.1 Gemma 3 Fast (1B Int4)",
            shortBadge = "OXY 4.1 Gemma 3",
            subtitle = "Fast ~555 MB Gemma 3 1B model — snappy token output, smart daily chat, and smooth performance on 4GB+ RAM phones.",
            fileName = "gemma3-1b-it-int4.task",
            downloadUrl = "https://huggingface.co/naughtyeth/gemma3-1b-it-int4/resolve/main/gemma3-1b-it-int4.task",
            approxSizeLabel = "~555 MB",
            format = LocalModelFormat.MEDIAPIPE_TASK,
            recommendedRamGb = 4,
            supportsContextNote = "In-app .task • Fast Gemma 3",
            fallbackUrls = listOf(
                "https://huggingface.co/AfiOne/gemma3-1b-it-int4.task/resolve/main/gemma3-1b-it-int4.task",
                "https://huggingface.co/Productproduct/Instamath-works/resolve/main/gemma3-1B-it-int4.task"
            )
        ),
        DownloadableModelSpec(
            id = "qwen25_1_5b_task",
            title = "OXY 4.1 Local Flagship (1.5B Int8)",
            shortBadge = "OXY 4.1 Flagship",
            subtitle = "Balanced flagship offline model — smart daily chat, coding, Hinglish, and clean structured answers right on your phone.",
            fileName = "Qwen2.5-1.5B-Instruct_q8_ekv1280.task",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            approxSizeLabel = "~1.6 GB",
            format = LocalModelFormat.MEDIAPIPE_TASK,
            recommendedRamGb = 6,
            supportsContextNote = "In-app .task • Balanced Flagship"
        ),
        DownloadableModelSpec(
            id = "qwen25_3b_litertlm",
            title = "Qwen 2.5 3B Instruct (8GB Pro)",
            shortBadge = "Qwen 2.5 3B (8GB)",
            subtitle = "High-intelligence 3B Instruct coding & reasoning model optimized for 8GB+ RAM Android devices with surgical Diff-Patch edits.",
            fileName = "Qwen2.5-3B-Instruct-8GB.litertlm",
            downloadUrl = "https://huggingface.co/mlboydaisuke/Qwen2.5-3B-Instruct-LiteRT/resolve/main/model.litertlm",
            approxSizeLabel = "~1.75 GB",
            format = LocalModelFormat.LITERT_LM,
            recommendedRamGb = 8,
            supportsContextNote = "LiteRT-LM .litertlm • 8GB+ RAM Coding Pro",
            fallbackUrls = listOf(
                "https://huggingface.co/litert-community/Qwen2.5-Coder-3B-Instruct/resolve/main/Qwen2.5_Coder_3B_It.litertlm"
            )
        )
    )

    fun isDeprecatedSmallModelFileName(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return lower.contains("smollm") && lower.contains("135m")
    }

    fun buildSkillMd(
        contextLength: Int = OxySettings.DEFAULT_CONTEXT_LENGTH
    ): String = """
        ---
        name: oxy-4-1-offline-agent
        version: 4.1.0
        creator: $CREATOR_HANDLE
        model_id: $MODEL_NAME
        runtime: in-app-litert-task
        default_context_tokens: $contextLength
        ---

        # OXY 4.1 — Offline Frontier Agent Skill (`SKILL.md`)

        **OXY 4.1** is a 100% offline open-source Android AI workspace created by **$CREATOR_HANDLE**. Every model runs locally inside the app from downloaded `.task` / `.litertlm` weights with zero cloud verification and zero API keys.

        ## 1. Cognitive & Reasoning Protocol
        - **First-Principles Clarity**: Identify the user's real objective and edge cases before responding.
        - **Adaptive Depth**: Keep simple answers direct; provide structured Markdown headings, tables, and fenced code blocks for technical prompts.
        - **Zero Fabrication**: Never invent APIs, file paths, or URLs.

        ## 2. Engineering & Live HTML Standards
        - Emit runnable code inside ```language fenced blocks with zero placeholder stubs.
        - For interactive web UIs or mini-apps, output one self-contained ```html block with embedded `<style>` & `<script>` (never external `href`/`src` files) for OXY 4.1 Live Preview.

        ## 3. On-Device KV Cache & Execution
        - Configured on-device KV budget: **$contextLength tokens** (editable from 1K to 16K).
        - Runs exclusively via downloadable `.task` / `.litertlm` / `.bin` weights stored privately on-device.
    """.trimIndent()
}

object OxyBuiltInDefaults {
    val builtInPersonas: List<AgentPersona> = listOf(
        AgentPersona(
            id = "builtin_oxy_core",
            name = "OXY 4.1",
            tagline = "Offline reasoning, coding & Hinglish AI by MR_GAMING1141",
            systemPrompt = "You are OXY 4.1, an offline open-source AI assistant created by MR_GAMING1141. Reason clearly from first principles, never fabricate APIs or URLs, match the user's English or Hinglish tone naturally, and format code in ```language blocks.",
            defaultToolMode = OxyToolMode.AUTO.name,
            accentColorKey = AccentColorKey.CYAN.name,
            builtIn = true
        ),
        AgentPersona(
            id = "builtin_code_architect",
            name = "Code Architect",
            tagline = "Clean Kotlin, Python & single-file HTML builder",
            systemPrompt = "You are OXY 4.1 by MR_GAMING1141 in Code Architect mode. Check edge cases first, then output complete runnable code inside ```language blocks. For web apps, emit one self-contained ```html file with CSS and JS.",
            defaultToolMode = OxyToolMode.AUTO.name,
            accentColorKey = AccentColorKey.INDIGO.name,
            builtIn = true
        ),
        AgentPersona(
            id = "builtin_deep_researcher",
            name = "Research Analyst",
            tagline = "Structured comparisons, tables & source synthesis",
            systemPrompt = "You are OXY 4.1 by MR_GAMING1141 in Research Analyst mode. Summarize key takeaways first, compare options in Markdown tables, and rely strictly on provided documents or fetched context.",
            defaultToolMode = OxyToolMode.AUTO.name,
            accentColorKey = AccentColorKey.TEAL.name,
            builtIn = true
        ),
        AgentPersona(
            id = "builtin_startup_creator",
            name = "Startup & Creator",
            tagline = "Sharp strategy & viral Hinglish hooks",
            systemPrompt = "You are OXY 4.1 by MR_GAMING1141 in Startup & Creator mode. Give practical positioning, clear bullet points, and punchy Hinglish or English hooks without filler.",
            defaultToolMode = OxyToolMode.AUTO.name,
            accentColorKey = AccentColorKey.AMBER.name,
            builtIn = true
        )
    )

    val builtInTemplates: List<PromptTemplate> = listOf(
        PromptTemplate(
            id = "tpl_html_app",
            title = "Interactive HTML Mini-App",
            category = "Coding",
            promptText = "Build a sleek dark-mode interactive Pomodoro focus timer web app in one self-contained HTML file with CSS and JS so I can run Live Preview.",
            recommendedTool = OxyToolMode.AUTO.name,
            builtIn = true
        ),
        PromptTemplate(
            id = "tpl_code_review",
            title = "Bug & Performance Review",
            category = "Coding",
            promptText = "Analyze my attached code line-by-line for bugs, edge cases, and provide an optimized refactored version.",
            recommendedTool = OxyToolMode.AUTO.name,
            builtIn = true
        ),
        PromptTemplate(
            id = "tpl_hinglish_caption",
            title = "Viral Hinglish Launch Copy",
            category = "Creator",
            promptText = "Write 5 engaging Instagram & YouTube hooks in Hinglish for launching MR_GAMING1141's offline AI app OXY 4.1.",
            recommendedTool = OxyToolMode.AUTO.name,
            builtIn = true
        ),
        PromptTemplate(
            id = "tpl_startup_plan",
            title = "Tech Startup Blueprint",
            category = "Strategy",
            promptText = "Give me 5 practical tech startup ideas with MVP scope, audience, and a comparison Markdown table.",
            recommendedTool = OxyToolMode.AUTO.name,
            builtIn = true
        ),
        PromptTemplate(
            id = "tpl_ai_research",
            title = "Live Web Research Briefing",
            category = "Research",
            promptText = "Search and compare top open-source small language models for phones in a clean Markdown table.",
            recommendedTool = OxyToolMode.SEARCH.name,
            builtIn = true
        )
    )
}
