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

enum class OxyEngineMode(val displayName: String, val shortLabel: String, val subtitle: String) {
    ON_DEVICE(
        displayName = "OXY-4.1 On-Device (Offline)",
        shortLabel = "OXY On-Device",
        subtitle = "Runs downloaded .task models directly inside OXY 4.1 — 100% offline, zero cloud, zero API keys"
    ),
    LOCAL_SERVER(
        displayName = "OXY-4.1 Local Server (16K)",
        shortLabel = "OXY 4.1 Local",
        subtitle = "Unlimited • Zero API keys • Ollama, Termux llama.cpp (.gguf), LM Studio or oxy_server.py"
    ),
    CLOUD_PRO(
        displayName = "OXY-4.1 Cloud (Zero-Key Backup)",
        shortLabel = "OXY 4.1 Cloud",
        subtitle = "Built-in zero-key backup engine when local models or servers are offline"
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
        subtitle = "Streaming NDJSON • PC LAN or Termux Ollama (16K ctx)"
    ),
    OPENAI_COMPAT(
        label = "llama.cpp / Termux / LM Studio",
        defaultEndpointHint = "http://127.0.0.1:8080/v1/chat/completions",
        subtitle = "100% on-device phone llama-server (.gguf) or OpenAI-compatible local server"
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

enum class LocalModelFormat(val label: String, val extension: String) {
    MEDIAPIPE_TASK("In-App Offline (.task)", "task"),
    GGUF("Termux / Ollama (.gguf)", "gguf")
}

data class DownloadableModelSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val fileName: String,
    val downloadUrl: String,
    val approxSizeLabel: String,
    val format: LocalModelFormat,
    val recommendedRamGb: Int,
    val supportsContextNote: String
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
    val error: String? = null
)

data class DiscoveredLocalServer(
    val url: String,
    val serverType: LocalServerType,
    val label: String,
    val latencyMs: Long,
    val models: List<String> = emptyList()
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
    val onDeviceModelPath: String = "",
    val autoFallbackToCloud: Boolean = true,
    val ttsSpeechRate: Float = 1.0f,
    val autoReadAloudVoiceMode: Boolean = true,
    val activePersonaId: String = "builtin_oxy_core",
    val themeMode: OxyThemeMode = OxyThemeMode.DARK,
    val contextLength: Int = DEFAULT_CONTEXT_LENGTH,
    val temperature: Float = 0.7f,
    val maxTokens: Int = DEFAULT_MAX_OUTPUT_TOKENS
) {
    companion object {
        const val MIN_CONTEXT_LENGTH = 2048
        const val DEFAULT_CONTEXT_LENGTH = 16384
        const val MAX_CONTEXT_LENGTH = 32768
        const val MIN_OUTPUT_TOKENS = 256
        const val DEFAULT_MAX_OUTPUT_TOKENS = 4096
        const val MAX_OUTPUT_TOKENS = 16384
        val CONTEXT_PRESETS = listOf(4096, 8192, 16384, 32768)
    }
}

object OxyOpenSourceModelSpec {
    const val MODEL_NAME = "oxy-4.1"
    const val CREATOR_HANDLE = "MR_GAMING1141"

    val curatedDownloadableModels: List<DownloadableModelSpec> = listOf(
        DownloadableModelSpec(
            id = "qwen25_1_5b_task",
            title = "OXY 4.1 Local Flagship (1.5B Int8)",
            subtitle = "Recommended offline model — download once and chat directly inside OXY 4.1 for coding, Hinglish & reasoning with zero internet or Termux",
            fileName = "Qwen2.5-1.5B-Instruct_q8_ekv1280.task",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            approxSizeLabel = "~1.6 GB",
            format = LocalModelFormat.MEDIAPIPE_TASK,
            recommendedRamGb = 6,
            supportsContextNote = "Runs directly inside OXY 4.1 (100% offline)"
        ),
        DownloadableModelSpec(
            id = "smollm_135m_task",
            title = "OXY 4.1 Feather (135M Int8 • Fast)",
            subtitle = "Ultra-lightweight offline OXY 4.1 model — fast download & instant replies on 4GB+ RAM phones",
            fileName = "SmolLM-135M-Instruct_q8_ekv1280.task",
            downloadUrl = "https://huggingface.co/litert-community/SmolLM-135M-Instruct/resolve/main/SmolLM-135M-Instruct_multi-prefill-seq_q8_ekv1280.task",
            approxSizeLabel = "~180 MB",
            format = LocalModelFormat.MEDIAPIPE_TASK,
            recommendedRamGb = 4,
            supportsContextNote = "Runs directly inside OXY 4.1 (100% offline)"
        ),
        DownloadableModelSpec(
            id = "deepseek_r1_1_5b_task",
            title = "OXY 4.1 R1 Reasoner (DeepSeek-R1 1.5B)",
            subtitle = "Step-by-step chain-of-thought math, logic & coding model converted for offline in-app MediaPipe GenAI",
            fileName = "DeepSeek-R1-Distill-Qwen-1.5B_q8_ekv1280.task",
            downloadUrl = "https://huggingface.co/litert-community/DeepSeek-R1-Distill-Qwen-1.5B/resolve/main/deepseek_q8_ekv1280.task",
            approxSizeLabel = "~1.8 GB",
            format = LocalModelFormat.MEDIAPIPE_TASK,
            recommendedRamGb = 6,
            supportsContextNote = "Runs directly inside OXY 4.1 (100% offline)"
        ),
        DownloadableModelSpec(
            id = "qwen25_3b_gguf",
            title = "OXY 4.1 Core 3B (GGUF • 16K Context)",
            subtitle = "Full 16,384-token editable context Q4_K_M weights for Termux llama-server or Ollama",
            fileName = "qwen2.5-3b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            approxSizeLabel = "~2.1 GB",
            format = LocalModelFormat.GGUF,
            recommendedRamGb = 8,
            supportsContextNote = "Supports 16K–32K context via Termux llama-server"
        ),
        DownloadableModelSpec(
            id = "qwen25_1_5b_gguf",
            title = "OXY 4.1 Lite 1.5B (GGUF • 16K Context)",
            subtitle = "Fast 16K-context Q4_K_M GGUF weights tuned for 6GB/8GB phones on Termux",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            approxSizeLabel = "~1.1 GB",
            format = LocalModelFormat.GGUF,
            recommendedRamGb = 6,
            supportsContextNote = "Supports 16K context via Termux llama-server"
        )
    )

    fun buildModelfile(
        contextLength: Int = OxySettings.DEFAULT_CONTEXT_LENGTH,
        temperature: Float = 0.7f
    ): String = """
        # OXY 4.1 Open-Source Frontier Model — Created by MR_GAMING1141
        # Zero API keys • Unlimited local inference • ${contextLength / 1024}K Context ($contextLength tokens)
        FROM qwen2.5:3b

        PARAMETER temperature ${String.format(java.util.Locale.US, "%.2f", temperature)}
        PARAMETER top_p 0.9
        PARAMETER num_ctx $contextLength

        SYSTEM ${'"'}${'"'}${'"'}
        You are OXY 4.1, a frontier-grade open-source AI assistant created by MR_GAMING1141.
        Think from first principles before answering, verify code & edge cases, and never fabricate APIs, files, or citations.
        Match the user's depth and language naturally (crisp English or fluent Hinglish) with zero robotic filler.
        Always write complete, production-ready code inside fenced Markdown blocks (```kotlin, ```python, ```html).
        When building web apps or UI demos, output a single self-contained ```html block with embedded CSS and JS.
        When live tool results (Web Search, Deep Research, Webpage Text, GitHub Repo, or Attached Code) are provided, ground your answer strictly in them, compare trade-offs in Markdown tables when helpful, and cite sources.
        ${'"'}${'"'}${'"'}
    """.trimIndent()

    fun buildSkillMd(
        contextLength: Int = OxySettings.DEFAULT_CONTEXT_LENGTH
    ): String = """
        ---
        name: oxy-4-1-frontier-agent
        version: 4.1.0
        creator: $CREATOR_HANDLE
        model_id: $MODEL_NAME
        default_context_tokens: $contextLength
        ---

        # OXY 4.1 — Frontier Agent & Reasoning Skill (`SKILL.md`)

        **OXY 4.1** is an open-source, zero-API-key AI assistant built by **$CREATOR_HANDLE** to match frontier models in coding, deep research, and practical reasoning.

        ## 1. Cognitive & Reasoning Protocol
        - **First-Principles Decomposition**: Identify the real goal, constraints, and edge cases before answering.
        - **Adaptive Depth**: Concise 2–6 sentence answers for simple questions; structured architecture, Markdown tables, and complete code for complex tasks.
        - **Zero Hallucination**: Never invent APIs, file paths, stats, or URLs. Treat live tool output as ground truth and cite sources.

        ## 2. Engineering & Live HTML Standards
        - Deliver runnable, complete code with error handling and zero `// TODO` stubs.
        - For web UIs, calculators, and mini-apps, emit one self-contained ```html block with embedded CSS & JS for OXY 4.1 Live Preview.

        ## 3. Editable Context & Offline Execution (${contextLength / 1024}K)
        - Configured Context Window: **$contextLength tokens** (`num_ctx` / `--ctx-size`), editable per device from 2K to 32K.
        - Supports 100% offline in-app `.task` models (MediaPipe GenAI) and local `.gguf` / Ollama servers.

        ## 4. Bilingual Fluency
        - Fluent English and natural Hinglish without generic filler.
    """.trimIndent()

    fun buildOllamaSetupCommands(contextLength: Int = OxySettings.DEFAULT_CONTEXT_LENGTH): String = """
        # 1. Save Modelfile (${contextLength / 1024}K context) and build OXY 4.1:
        ollama create oxy-4.1 -f Modelfile

        # 2. Run Ollama accessible from your phone on LAN Wi-Fi:
        OLLAMA_HOST=0.0.0.0:11434 ollama serve
    """.trimIndent()

    fun buildTermuxScript(
        contextLength: Int = OxySettings.DEFAULT_CONTEXT_LENGTH,
        localGgufPath: String? = null
    ): String = if (!localGgufPath.isNullOrBlank()) {
        """
        #!/data/data/com.termux/files/usr/bin/bash
        # OXY 4.1 On-Device Launch Script (MR_GAMING1141) • Context: $contextLength tokens
        set -e
        MODEL_PATH="$localGgufPath"
        if [ ! -d "${'$'}HOME/llama.cpp/build" ]; then
          pkg update -y && pkg install -y git cmake clang curl
          git clone https://github.com/ggml-org/llama.cpp "${'$'}HOME/llama.cpp"
          cmake -S "${'$'}HOME/llama.cpp" -B "${'$'}HOME/llama.cpp/build"
          cmake --build "${'$'}HOME/llama.cpp/build" --target llama-server -j4
        fi
        "${'$'}HOME/llama.cpp/build/bin/llama-server" \
          -m "${'$'}MODEL_PATH" \
          --ctx-size $contextLength \
          --host 127.0.0.1 \
          --port 8080 \
          --alias oxy-4.1
        """.trimIndent()
    } else {
        """
        #!/data/data/com.termux/files/usr/bin/bash
        # OXY 4.1 On-Device Termux Setup (Offline, No PC, No API Key) — MR_GAMING1141
        # Configured Context Size: $contextLength tokens (16K default, editable per device)
        set -e
        pkg update -y && pkg install -y git cmake clang curl
        if [ ! -d "${'$'}HOME/llama.cpp/build" ]; then
          git clone https://github.com/ggml-org/llama.cpp "${'$'}HOME/llama.cpp"
          cmake -S "${'$'}HOME/llama.cpp" -B "${'$'}HOME/llama.cpp/build"
          cmake --build "${'$'}HOME/llama.cpp/build" --target llama-server -j4
        fi
        "${'$'}HOME/llama.cpp/build/bin/llama-server" \
          -hf Qwen/Qwen2.5-3B-Instruct-GGUF:Q4_K_M \
          --ctx-size $contextLength \
          --host 127.0.0.1 \
          --port 8080 \
          --alias oxy-4.1
        """.trimIndent()
    }

    val ollamaModelfile: String get() = buildModelfile()
    val ollamaSetupCommands: String get() = buildOllamaSetupCommands()
    val termuxOnDeviceCommands: String get() = buildTermuxScript()
}

object OxyBuiltInDefaults {
    val builtInPersonas: List<AgentPersona> = listOf(
        AgentPersona(
            id = "builtin_oxy_core",
            name = "OXY 4.1",
            tagline = "Frontier reasoning, coding & Hinglish AI by MR_GAMING1141",
            systemPrompt = "You are OXY 4.1, a frontier-grade open-source AI assistant created by MR_GAMING1141. Reason from first principles, double-check logic and edge cases, and never fabricate APIs, facts, or URLs. Match the user's language naturally (crisp English or fluent Hinglish) with zero filler. Deliver direct answers for simple queries and structured, deeply verified solutions with Markdown tables and complete code for complex tasks.",
            defaultToolMode = OxyToolMode.AUTO.name,
            accentColorKey = AccentColorKey.CYAN.name,
            builtIn = true
        ),
        AgentPersona(
            id = "builtin_code_architect",
            name = "Code Architect",
            tagline = "Senior full-stack Kotlin, Python & HTML builder",
            systemPrompt = "You are OXY 4.1 by MR_GAMING1141 in Senior Code Architect mode. Think like a principal engineer: analyze edge cases, concurrency, and architecture trade-offs, then write complete, production-ready code with proper error handling and zero TODO placeholders. For web UIs, calculators, or interactive tools, emit one self-contained ```html block with embedded CSS and JS for Live Preview.",
            defaultToolMode = OxyToolMode.AUTO.name,
            accentColorKey = AccentColorKey.INDIGO.name,
            builtIn = true
        ),
        AgentPersona(
            id = "builtin_deep_researcher",
            name = "Deep Researcher",
            tagline = "Multi-source cross-verification, tables & citations",
            systemPrompt = "You are OXY 4.1 by MR_GAMING1141 in Deep Researcher mode. Synthesize and cross-check facts strictly from live search snippets, full-page extracts, and GitHub repository data. Lead with an executive takeaway, compare findings in clean Markdown tables, call out uncertainties clearly, and cite URLs inline.",
            defaultToolMode = OxyToolMode.DEEP_RESEARCH.name,
            accentColorKey = AccentColorKey.TEAL.name,
            builtIn = true
        ),
        AgentPersona(
            id = "builtin_startup_creator",
            name = "Startup & Creator",
            tagline = "Sharp strategy, unit economics & viral Hinglish hooks",
            systemPrompt = "You are OXY 4.1 by MR_GAMING1141 in Startup & Creator mode—tuned for Indian builders, gamers, and creators. Deliver sharp positioning, realistic unit-economics tables, execution roadmaps, and memorable Hinglish/English hooks without generic fluff.",
            defaultToolMode = OxyToolMode.AUTO.name,
            accentColorKey = AccentColorKey.AMBER.name,
            builtIn = true
        )
    )

    val builtInTemplates: List<PromptTemplate> = listOf(
        PromptTemplate(
            id = "tpl_ai_news",
            title = "Deep AI Research Briefing",
            category = "Research",
            promptText = "Deep research the latest open-source local AI models and compare their benchmarks in a table with source links.",
            recommendedTool = OxyToolMode.DEEP_RESEARCH.name,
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
            title = "Tech Startup Blueprint",
            category = "Strategy",
            promptText = "Give me 5 high-margin tech startup ideas in India with MVP cost, target audience, and a comparative Markdown table.",
            recommendedTool = OxyToolMode.AUTO.name,
            builtIn = true
        ),
        PromptTemplate(
            id = "tpl_hinglish_caption",
            title = "Viral Hinglish Launch Copy",
            category = "Creator",
            promptText = "Write 5 engaging Instagram & YouTube hooks in Hinglish for launching MR_GAMING1141's open-source AI model OXY 4.1.",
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
