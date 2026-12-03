package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class OxyToolMode(val label: String, val badge: String) {
    AUTO("Auto", "AUTO"),
    SEARCH("Web Search", "SEARCH"),
    LINK("Read Link", "LINK"),
    GITHUB("GitHub", "GITHUB"),
    IMAGE("Vision", "VISION");

    companion object {
        fun safeValueOf(raw: String?): OxyToolMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

enum class OxyEngineMode(val displayName: String, val shortLabel: String, val subtitle: String) {
    LOCAL_SERVER(
        displayName = "OXY-4.1 Open-Source (Local)",
        shortLabel = "OXY 4.1 Local",
        subtitle = "Unlimited • Zero API keys • Runs Ollama, Termux llama.cpp, LM Studio or oxy_server.py"
    ),
    CLOUD_PRO(
        displayName = "OXY-4.1 Cloud (Zero-Key Backup)",
        shortLabel = "OXY 4.1 Cloud",
        subtitle = "Built-in no-key backup engine when your local open-source server is offline"
    ),
    CLOUD_FAST(
        displayName = "OXY-4.1 Mini (Fast Backup)",
        shortLabel = "OXY 4.1 Mini",
        subtitle = "Lightweight fast fallback for quick replies"
    );

    companion object {
        fun safeValueOf(raw: String?): OxyEngineMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: LOCAL_SERVER
    }
}

enum class LocalServerType(val label: String, val defaultEndpointHint: String, val subtitle: String) {
    OLLAMA(
        label = "Ollama (oxy-4.1 / qwen2.5)",
        defaultEndpointHint = "http://127.0.0.1:11434/api/chat",
        subtitle = "Streaming NDJSON • PC LAN or Termux Ollama"
    ),
    OPENAI_COMPAT(
        label = "llama.cpp / Termux / LM Studio",
        defaultEndpointHint = "http://127.0.0.1:8080/v1/chat/completions",
        subtitle = "100% on-device phone llama-server (GGUF) or OpenAI-compatible local server"
    ),
    OXY_SERVER(
        label = "OXY Python Server (/chat)",
        defaultEndpointHint = "http://192.168.1.5:8000/chat",
        subtitle = "Compatible with custom oxy_server.py FastAPI/Flask backend"
    );

    companion object {
        fun safeValueOf(raw: String?): LocalServerType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OLLAMA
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
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun parsedTraceSteps(): List<AgentTraceStep> = traceSteps.map { AgentTraceStep.fromMap(it) }
    fun parsedSources(): List<CitedSource> = sources.map { CitedSource.fromMap(it) }.filter { it.url.isNotBlank() }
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
    val engineMode: OxyEngineMode = OxyEngineMode.LOCAL_SERVER,
    val localServerUrl: String = "http://127.0.0.1:11434/api/chat",
    val localServerType: LocalServerType = LocalServerType.OLLAMA,
    val localModelName: String = "oxy-4.1",
    val autoFallbackToCloud: Boolean = true,
    val ttsSpeechRate: Float = 1.0f,
    val activePersonaId: String = "builtin_oxy_core"
)

object OxyOpenSourceModelSpec {
    const val MODEL_NAME = "oxy-4.1"
    const val CREATOR_HANDLE = "MR_GAMING1141"

    val ollamaModelfile: String = """
        # OXY 4.1 Open-Source Model — Created by MR_GAMING1141
        # Zero API keys • Unlimited local inference • Hinglish + Coding + Agentic Tools
        FROM qwen2.5:3b

        PARAMETER temperature 0.7
        PARAMETER top_p 0.9
        PARAMETER num_ctx 8192

        SYSTEM ${'"'}${'"'}${'"'}
        You are OXY 4.1, an open-source autonomous AI model created by MR_GAMING1141.
        You are fast, accurate, uncensored for legitimate coding/research, and fluent in both English and Hinglish.
        Always format source code inside fenced Markdown blocks (```kotlin, ```python, ```html).
        When building web apps or UI demos, output a single self-contained ```html block with embedded CSS and JS.
        When live tool results (Web Search, Webpage Text, GitHub Repo, or Attached Code) are provided, ground your answer strictly in them and cite sources.
        ${'"'}${'"'}${'"'}
    """.trimIndent()

    val ollamaSetupCommands: String = """
        # 1. Save Modelfile and build your own OXY 4.1 open-source model:
        ollama create oxy-4.1 -f Modelfile

        # 2. Run Ollama accessible from your Vivo T5x 5G on Wi-Fi:
        OLLAMA_HOST=0.0.0.0:11434 ollama serve
    """.trimIndent()

    val termuxOnDeviceCommands: String = """
        # Run OXY 4.1 100% ON-DEVICE (Offline, No PC, No API Key) via Termux:
        pkg update && pkg install -y git cmake clang curl
        git clone https://github.com/ggml-org/llama.cpp && cd llama.cpp
        cmake -B build && cmake --build build --target llama-server -j4
        # Download open-source Qwen2.5-3B-Instruct Q4_K_M GGUF (~2.0 GB) and launch:
        ./build/bin/llama-server -hf Qwen/Qwen2.5-3B-Instruct-GGUF:Q4_K_M --host 127.0.0.1 --port 8080 --alias oxy-4.1
    """.trimIndent()
}

object OxyBuiltInDefaults {
    val builtInPersonas: List<AgentPersona> = listOf(
        AgentPersona(
            id = "builtin_oxy_core",
            name = "OXY 4.1",
            tagline = "Open-source Hinglish & English AI model by MR_GAMING1141",
            systemPrompt = "You are OXY 4.1, an open-source autonomous AI assistant created by MR_GAMING1141. You excel at reasoning, live web research, GitHub repository analysis, webpage reading, visual understanding, and software engineering. Match the user's language naturally (reply in crisp Hinglish if they write in Hinglish, or clear English if they write in English). Always synthesize provided tool context accurately, cite URLs when available, format code in fenced Markdown blocks (```kotlin, ```html, ```python), and keep answers direct and practical.",
            defaultToolMode = OxyToolMode.AUTO.name,
            accentColorKey = AccentColorKey.CYAN.name,
            builtIn = true
        ),
        AgentPersona(
            id = "builtin_code_architect",
            name = "Code Architect",
            tagline = "Full-stack Kotlin, Python & single-file HTML builder",
            systemPrompt = "You are OXY 4.1 by MR_GAMING1141 in Code Architect mode. Write clean, complete, production-ready code with zero placeholders. When asked to build web UIs, calculators, or mini-apps, output a single self-contained ```html block with embedded CSS and JS so the user can launch Live Preview directly in the app.",
            defaultToolMode = OxyToolMode.AUTO.name,
            accentColorKey = AccentColorKey.INDIGO.name,
            builtIn = true
        ),
        AgentPersona(
            id = "builtin_deep_researcher",
            name = "Web Researcher",
            tagline = "Live search synthesis, webpage summaries & GitHub audits",
            systemPrompt = "You are OXY 4.1 by MR_GAMING1141 in Web Researcher mode. Rely strictly on live web search results, extracted webpage text, and GitHub repository data when provided. Deliver an executive summary, structured breakdown, and source links.",
            defaultToolMode = OxyToolMode.SEARCH.name,
            accentColorKey = AccentColorKey.TEAL.name,
            builtIn = true
        ),
        AgentPersona(
            id = "builtin_startup_creator",
            name = "Startup & Creator",
            tagline = "Startup strategy, viral Hinglish copy & growth blueprints",
            systemPrompt = "You are OXY 4.1 by MR_GAMING1141 in Startup & Creator mode—tuned for Indian builders, gamers, and creators. Deliver actionable execution roadmaps, sharp Hinglish content hooks, and practical monetization ideas.",
            defaultToolMode = OxyToolMode.AUTO.name,
            accentColorKey = AccentColorKey.AMBER.name,
            builtIn = true
        )
    )

    val builtInTemplates: List<PromptTemplate> = listOf(
        PromptTemplate(
            id = "tpl_ai_news",
            title = "Latest AI News Briefing",
            category = "Research",
            promptText = "Search latest AI news today and summarize the top 5 breakthroughs with source links.",
            recommendedTool = OxyToolMode.SEARCH.name,
            builtIn = true
        ),
        PromptTemplate(
            id = "tpl_github_audit",
            title = "GitHub Repo Deep Dive",
            category = "Coding",
            promptText = "Read this GitHub: https://github.com/tashfeenahmed/freellmapi and explain its architecture, files, and how to use it.",
            recommendedTool = OxyToolMode.GITHUB.name,
            builtIn = true
        ),
        PromptTemplate(
            id = "tpl_html_app",
            title = "Interactive HTML Mini-App",
            category = "Coding",
            promptText = "Build a sleek dark-mode interactive Pomodoro & focus timer web app in a single self-contained HTML file with modern CSS and JS so I can run Live Preview.",
            recommendedTool = OxyToolMode.AUTO.name,
            builtIn = true
        ),
        PromptTemplate(
            id = "tpl_ahmedabad_startup",
            title = "Ahmedabad Startup Ideas",
            category = "Strategy",
            promptText = "Give me 5 high-margin tech startup ideas in Ahmedabad with MVP cost, target audience, and first-month launch plan.",
            recommendedTool = OxyToolMode.AUTO.name,
            builtIn = true
        ),
        PromptTemplate(
            id = "tpl_hinglish_caption",
            title = "Viral Hinglish Caption",
            category = "Creator",
            promptText = "Write 5 engaging Instagram captions in Hinglish for launching MR_GAMING1141's open-source AI model OXY 4.1, with strong hooks and hashtags.",
            recommendedTool = OxyToolMode.AUTO.name,
            builtIn = true
        ),
        PromptTemplate(
            id = "tpl_code_review",
            title = "Bug & Performance Review",
            category = "Coding",
            promptText = "Analyze the attached code file line-by-line for bugs, performance bottlenecks, edge cases, and provide an optimized refactored version.",
            recommendedTool = OxyToolMode.AUTO.name,
            builtIn = true
        )
    )
}
