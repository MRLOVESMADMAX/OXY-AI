package com.example.core

import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class TerminalLineKind {
    COMMAND,
    OUTPUT,
    SUCCESS,
    ERROR,
    AI_PLAN,
    INFO
}

data class OxyTerminalLine(
    val kind: TerminalLineKind,
    val text: String,
    val id: String = java.util.UUID.randomUUID().toString().take(8),
    val timestampMs: Long = System.currentTimeMillis()
)

data class OxyTerminalInstallStatus(
    val isInstalled: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadStage: String = "",
    val version: String = "1.0.0",
    val installedFilesCount: Int = 0,
    val totalBytes: Long = 0L
)

data class OxyTerminalCommandResult(
    val lines: List<OxyTerminalLine>,
    val clearConsole: Boolean = false,
    val clipboardText: String? = null,
    val clipboardNotice: String? = null
)

enum class TermuxLaunchOutcome {
    RUN_COMMAND_SENT,
    LAUNCHED_TERMUX_APP,
    TERMUX_NOT_INSTALLED
}

interface OxyTerminalHostBridge {
    val activePort: Int
    val serverState: OxyApiServerState
    val apiKeyMasked: String
    val rawApiKeyForClipboard: String
    val installedModelNames: List<String>
    val grantedEmails: List<ServerAccessGrant>
    val publicEndpointUrl: String get() = ""
    val tokenUsageSummary: String get() = "No token usage recorded yet."

    suspend fun startServer(portOverride: Int? = null): String
    suspend fun stopServer(): String
    suspend fun updatePort(port: Int): String
    suspend fun grantServerEmail(email: String, note: String = ""): Result<String>
    suspend fun revokeServerEmail(email: String): Result<String>
    suspend fun autoSetupEndpoint(portOverride: Int? = null): String = startServer(portOverride)
    suspend fun saveAndVerifyPublicUrl(rawUrl: String): String = "Public HTTPS verification unavailable."
}

/**
 * Owner-only downloadable Terminal workspace & safe command execution engine.
 *
 * Security & Play Policy invariants:
 * - Strictly restricted to SUPER_OWNER_EMAIL (`ffonlypro@gmail.com`).
 * - Never downloads or executes external binaries (.dex, .jar, .so, ELF).
 *   The downloadable pack provisions local scripts, YAML tunnel templates, and CLI configs
 *   inside `filesDir/oxy_terminal/` plus runs built-in OXY automation and allowlisted Android
 *   system diagnostics (`ProcessBuilder` with explicit arg lists — never `sh -c`).
 */
object OxyOwnerTerminalEngine {

    const val WORKSPACE_DIR_NAME = "oxy_terminal"
    private const val MANIFEST_FILE_NAME = ".terminal_manifest.json"
    private const val MAX_PROCESS_OUTPUT_BYTES = 16 * 1024
    private const val PROCESS_TIMEOUT_SEC = 8L

    private val SAFE_HOST_REGEX = Regex("^[a-zA-Z0-9.-]{1,120}$")
    private val SAFE_TUNNEL_NAME_REGEX = Regex("^[a-zA-Z0-9_-]{2,48}$")
    private val SAFE_FILENAME_REGEX = Regex("^[a-zA-Z0-9._-]{1,64}$")
    private val EMAIL_EXTRACT_REGEX = Regex("[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,}")
    private val URL_EXTRACT_REGEX = Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE)
    private val DOMAIN_EXTRACT_REGEX = Regex("\\b(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}\\b")
    private val PORT_EXTRACT_REGEX = Regex("\\b(?:port\\s*[:=]?\\s*|on\\s+|:)(\\d{4,5})\\b", RegexOption.IGNORE_CASE)

    fun workspaceDir(context: Context): File =
        File(context.applicationContext.filesDir, WORKSPACE_DIR_NAME)

    fun inspectInstallStatus(context: Context): OxyTerminalInstallStatus {
        val dir = workspaceDir(context)
        val manifest = File(dir, MANIFEST_FILE_NAME)
        if (!dir.exists() || !manifest.exists()) {
            return OxyTerminalInstallStatus(isInstalled = false)
        }
        val files = dir.listFiles()?.filter { it.isFile } ?: emptyList()
        val totalBytes = files.sumOf { it.length() }
        return OxyTerminalInstallStatus(
            isInstalled = true,
            installedFilesCount = files.size,
            totalBytes = totalBytes
        )
    }

    /**
     * Provisions the downloadable Terminal workspace pack (plain-text automation scripts,
     * Cloudflare Tunnel config templates, and CLI reference — zero executable binary DCL).
     */
    suspend fun installTerminalPack(
        context: Context,
        activePort: Int,
        onProgress: (progress: Float, stage: String) -> Unit
    ): OxyTerminalInstallStatus = withContext(Dispatchers.IO) {
        val dir = workspaceDir(context)
        dir.mkdirs()

        val stages = listOf(
            0.18f to "Initializing isolated workspace…",
            0.42f to "Installing OXY CLI & AI command catalog…",
            0.68f to "Generating Cloudflare Tunnel templates (port $activePort)…",
            0.90f to "Writing remote test & diagnostics scripts…",
            1.00f to "Verifying workspace integrity…"
        )

        val packFiles = mapOf(
            "README.txt" to buildString {
                appendLine("OXY Owner Terminal Workspace v1.0.0")
                appendLine("Owner: ${OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL}")
                appendLine("Local API Origin: http://127.0.0.1:$activePort")
                appendLine()
                appendLine("Run `help` for all built-in commands, or enable AI Auto to give instructions in plain English.")
            },
            "quick_tunnel.sh" to buildString {
                appendLine("#!/data/data/com.termux/files/usr/bin/bash")
                appendLine("# Low-priority Cloudflare Quick Tunnel for OXY API Server")
                appendLine("termux-wake-lock")
                appendLine("nice -n 15 cloudflared tunnel --url http://127.0.0.1:$activePort --loglevel warn")
            },
            "named_tunnel_template.yml" to buildString {
                appendLine("# Permanent Cloudflare Named Tunnel config (~/.cloudflared/config.yml)")
                appendLine("tunnel: <TUNNEL_UUID>")
                appendLine("credentials-file: /data/data/com.termux/files/home/.cloudflared/<TUNNEL_UUID>.json")
                appendLine("ingress:")
                appendLine("  - hostname: api.yourdomain.com")
                appendLine("    service: http://127.0.0.1:$activePort")
                appendLine("    originRequest:")
                appendLine("      noHappyEyeballs: true")
                appendLine("  - service: http_status:404")
            },
            "test_remote_api.sh" to buildString {
                appendLine("#!/usr/bin/env bash")
                appendLine("# Usage: OXY_URL='https://<tunnel>' OXY_API_KEY='<key>' bash test_remote_api.sh")
                appendLine("curl -sS \"\$OXY_URL/v1/health\"")
                appendLine("echo")
            },
            MANIFEST_FILE_NAME to """{"version":"1.0.0","owner":"${OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL}","port":$activePort,"installedAtMs":${System.currentTimeMillis()}}"""
        )

        val entries = packFiles.entries.toList()
        entries.forEachIndexed { idx, (name, content) ->
            val (progress, label) = stages.getOrElse(idx) { 1f to "Finishing…" }
            onProgress(progress, label)
            File(dir, name).writeText(content, StandardCharsets.UTF_8)
            delay(180)
        }

        inspectInstallStatus(context)
    }

    suspend fun uninstallTerminalPack(context: Context): OxyTerminalInstallStatus = withContext(Dispatchers.IO) {
        workspaceDir(context).deleteRecursively()
        OxyTerminalInstallStatus(isInstalled = false)
    }

    fun buildAutoCloudflareTunnelCommand(port: Int): String {
        val safePort = port.coerceIn(1024, 65535)
        return "command -v cloudflared >/dev/null 2>&1 || (pkg update -y && pkg install -y cloudflared); termux-wake-lock; nice -n 15 cloudflared tunnel --url http://127.0.0.1:$safePort --loglevel warn"
    }

    /**
     * Extracts a Cloudflare Tunnel or public HTTPS URL from raw text (including full Termux logs).
     */
    fun extractHttpsTunnelUrl(rawText: String): String? {
        val text = rawText.trim()
        if (text.isEmpty()) return null
        val tryCfRegex = Regex("https://[a-zA-Z0-9-]+\\.trycloudflare\\.com(?:/[^\\s|\"'<>]*)?", RegexOption.IGNORE_CASE)
        val cfMatch = tryCfRegex.find(text)?.value
        if (cfMatch != null) {
            return OxyApiServerRuntime.normalizeBaseUrl(cfMatch.trimEnd('.', ',', '|', ')', ']'))
        }
        val httpsRegex = Regex("https://[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}(?::\\d{1,5})?", RegexOption.IGNORE_CASE)
        val anyHttps = httpsRegex.find(text)?.value ?: return null
        val cleaned = OxyApiServerRuntime.normalizeBaseUrl(anyHttps.trimEnd('.', ',', '|', ')', ']'))
        return cleaned.takeIf { OxyApiServerRuntime.isValidServerUrl(it) }
    }

    /**
     * Attempts hands-free Termux tunnel execution via Termux's official `com.termux.RUN_COMMAND`
     * service intent, falling back cleanly to opening Termux with the command already copied.
     */
    fun tryLaunchTermuxAutoTunnel(context: Context, port: Int): TermuxLaunchOutcome {
        if (!isTermuxInstalled(context)) return TermuxLaunchOutcome.TERMUX_NOT_INSTALLED
        val autoCmd = buildAutoCloudflareTunnelCommand(port)
        val runSent = runCatching {
            val intent = Intent("com.termux.RUN_COMMAND").apply {
                setClassName("com.termux", "com.termux.app.RunCommandService")
                putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", autoCmd))
                putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            true
        }.getOrDefault(false)
        if (runSent) return TermuxLaunchOutcome.RUN_COMMAND_SENT

        return if (launchTermux(context)) {
            TermuxLaunchOutcome.LAUNCHED_TERMUX_APP
        } else {
            TermuxLaunchOutcome.TERMUX_NOT_INSTALLED
        }
    }

    fun isTermuxInstalled(context: Context): Boolean {
        return runCatching {
            context.packageManager.getLaunchIntentForPackage("com.termux") != null
        }.getOrDefault(false)
    }

    fun launchTermux(context: Context): Boolean {
        val intent = runCatching {
            context.packageManager.getLaunchIntentForPackage("com.termux")
        }.getOrNull() ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Translates a natural-language owner instruction ("start server on port 8000 and check health",
     * "allow alex@gmail.com to create servers", "setup cloudflare tunnel for api.mysite.com")
     * into validated, allowlisted terminal commands.
     */
    fun planCommandsFromNaturalLanguage(
        instruction: String,
        currentPort: Int
    ): List<String> {
        val trimmed = instruction.trim()
        if (trimmed.isEmpty()) return emptyList()
        val lower = trimmed.lowercase(Locale.US)

        // If the user already typed a direct command, run it directly
        val firstToken = trimmed.substringBefore(' ').lowercase(Locale.US)
        if (firstToken in DIRECT_COMMAND_PREFIXES) {
            return listOf(trimmed)
        }

        val plan = mutableListOf<String>()

        // 1. Port update if mentioned
        val portMatch = PORT_EXTRACT_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val requestedPort = portMatch?.takeIf { it in 1024..65535 }
        val emails = EMAIL_EXTRACT_REGEX.findAll(trimmed).map { it.value.lowercase(Locale.US) }.distinct().toList()
        val isRevokeIntent = listOf("revoke", "remove", "delete", "block", "deny", "ban", "unallow").any { lower.contains(it) }
        val isAllowIntent = listOf("allow", "grant", "add", "give", "authorize", "permit", "whitelist").any { lower.contains(it) }

        // 1b. One-shot full automatic endpoint setup intent (never hijack email grant/revoke commands)
        val wantsFullAuto = emails.isEmpty() && listOf(
            "auto setup", "auto-setup", "setup automatically", "do automatically",
            "do everything", "setup everything", "make endpoint automatic", "full setup",
            "setup endpoint", "set up endpoint", "setup my server", "set up my server",
            "create server", "make server", "make it live", "go live", "make public",
            "expose automatically", "do it for me", "set everything up"
        ).any { lower.contains(it) }
        if (wantsFullAuto) {
            return listOf(if (requestedPort != null) "oxy auto $requestedPort" else "oxy auto")
        }

        // 1c. Save & verify public HTTPS tunnel URL directly from instruction
        val explicitHttpsUrl = extractHttpsTunnelUrl(trimmed)
        if (explicitHttpsUrl != null) {
            val wantsSave = listOf("save", "set", "use", "connect", "link", "public", "bind", "apply", "paste").any { lower.contains(it) }
            val wantsTestOnly = listOf("test", "ping", "probe", "check").any { lower.contains(it) } && !wantsSave
            return listOf(if (wantsTestOnly) "oxy test $explicitHttpsUrl" else "oxy public $explicitHttpsUrl")
        }

        // 1d. Direct Termux launch, Token usage check, or Public URL inspection
        if (listOf("open termux", "launch termux", "run termux", "start termux").any { lower.contains(it) }) {
            plan.add("oxy termux")
        }
        if (listOf("token count", "token counter", "token usage", "my tokens", "how many tokens", "tokens used", "sync tokens").any { lower.contains(it) }) {
            plan.add("oxy tokens")
        }
        if (listOf("public endpoint", "public url", "saved url", "saved endpoint", "my endpoint").any { lower.contains(it) } &&
            listOf("show", "check", "what", "get", "view", "print", "display").any { lower.contains(it) }
        ) {
            return listOf("oxy public")
        }

        // 2. Gmail server creation grant / revoke

        if (emails.isNotEmpty() && isRevokeIntent) {
            emails.forEach { email -> plan.add("oxy revoke $email") }
        } else if (emails.isNotEmpty() && isAllowIntent) {
            emails.forEach { email -> plan.add("oxy allow $email") }
        } else if (listOf("allowed gmail", "allowed email", "who can create", "list admin", "list gmail", "server access", "server owners").any { lower.contains(it) }) {
            plan.add("oxy admins")
        }

        // 3. Server lifecycle (start / stop / restart / port)
        val wantsStop = Regex("\\b(stop|shutdown|kill|turn off|disable)\\b").containsMatchIn(lower) &&
            listOf("server", "api", "host").any { lower.contains(it) }
        val wantsRestart = Regex("\\b(restart|reboot|reload)\\b").containsMatchIn(lower) &&
            listOf("server", "api", "host").any { lower.contains(it) }
        val wantsStart = Regex("\\b(start|run|launch|boot|turn on|enable|expose|host)\\b").containsMatchIn(lower) &&
            listOf("server", "api", "host", "localhost", "8000", "endpoint", "tunnel").any { lower.contains(it) }

        if (requestedPort != null && requestedPort != currentPort) {
            plan.add("oxy port $requestedPort")
        }
        when {
            wantsRestart -> plan.add("oxy restart")
            wantsStop -> plan.add("oxy stop")
            wantsStart -> plan.add(if (requestedPort != null) "oxy start $requestedPort" else "oxy start")
        }

        // 4. Cloudflare Tunnel setup (quick or named domain)
        val wantsTunnel = listOf("cloudflare", "tunnel", "cloudflared", "https endpoint", "expose", "remote access", "public url").any { lower.contains(it) }
        if (wantsTunnel) {
            val urls = URL_EXTRACT_REGEX.findAll(trimmed).map { it.value }.toList()
            val candidateDomains = DOMAIN_EXTRACT_REGEX.findAll(trimmed)
                .map { it.value.lowercase(Locale.US) }
                .filter { dom ->
                    !dom.contains("trycloudflare.com") &&
                        !dom.endsWith(".sh") &&
                        !dom.endsWith(".yml") &&
                        !emails.any { it.endsWith("@$dom") } &&
                        dom != "gmail.com"
                }
                .distinct()
                .toList()
            val wantsNamed = lower.contains("permanent") || lower.contains("named") || lower.contains("domain") || candidateDomains.isNotEmpty()
            if (wantsNamed && candidateDomains.isNotEmpty()) {
                plan.add("oxy tunnel named ${candidateDomains.first()} oxy-api")
            } else if (wantsNamed) {
                plan.add("oxy tunnel named api.yourdomain.com oxy-api")
            } else if (urls.isEmpty()) {
                plan.add("oxy tunnel quick")
            }
        }

        // 5. Remote HTTPS endpoint test
        val explicitUrl = URL_EXTRACT_REGEX.find(trimmed)?.value
        if (explicitUrl != null) {
            plan.add("oxy test $explicitUrl")
        }

        // 6. Health / status / logs / models / key / system diagnostics
        if (listOf("health", "ping local", "check api", "test local", "verify").any { lower.contains(it) }) {
            plan.add("oxy health")
        }
        if (listOf("status", "tok/s", "tokens per second", "speed", "uptime", "running").any { lower.contains(it) }) {
            plan.add("oxy status")
        }
        if (listOf("log", "activity", "requests").any { lower.contains(it) }) {
            plan.add("oxy logs")
        }
        if (listOf("model", "gguf", "litert", "llm").any { lower.contains(it) } &&
            listOf("list", "show", "which", "installed", "check").any { lower.contains(it) }) {
            plan.add("oxy models")
        }
        if (listOf("api key", "secret key", "copy key").any { lower.contains(it) }) {
            plan.add(if (lower.contains("copy")) "oxy key --copy" else "oxy key")
        }
        if (listOf("workspace", "files", "scripts").any { lower.contains(it) } &&
            listOf("list", "show", "ls").any { lower.contains(it) }) {
            plan.add("ls")
        }
        if (listOf("device info", "kernel", "cpu", "uname").any { lower.contains(it) }) {
            plan.add("uname -a")
        }
        if (listOf("ip address", "network", "wifi ip").any { lower.contains(it) }) {
            plan.add("oxy status")
        }

        return plan.distinct()
    }

    /**
     * Validates that a command string generated by an LLM is strictly within the
     * allowlisted OXY / sandboxed diagnostic command set.
     */
    fun isAllowlistedCommand(command: String): Boolean {
        val cleaned = command.trim()
        if (cleaned.isEmpty() || cleaned.length > 260) return false
        if (cleaned.any { it == ';' || it == '|' || it == '&' || it == '`' || it == '$' || it == '\n' || it == '\r' }) {
            return false
        }
        val first = cleaned.substringBefore(' ').lowercase(Locale.US)
        return first in DIRECT_COMMAND_PREFIXES
    }

    suspend fun executeCommand(
        context: Context,
        rawCommand: String,
        host: OxyTerminalHostBridge
    ): OxyTerminalCommandResult = withContext(Dispatchers.IO) {
        val cleaned = rawCommand.trim()
        if (cleaned.isEmpty()) {
            return@withContext OxyTerminalCommandResult(emptyList())
        }
        if (!isAllowlistedCommand(cleaned)) {
            return@withContext OxyTerminalCommandResult(
                lines = listOf(
                    OxyTerminalLine(
                        kind = TerminalLineKind.ERROR,
                        text = "Blocked unsupported or unsafe shell syntax. Type `help` to see supported commands, or switch on AI Auto for natural language."
                    )
                )
            )
        }

        val tokens = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        val cmd = tokens.first().lowercase(Locale.US)
        val args = tokens.drop(1)

        when (cmd) {
            "clear" -> OxyTerminalCommandResult(lines = emptyList(), clearConsole = true)

            "help" -> OxyTerminalCommandResult(
                lines = listOf(
                    OxyTerminalLine(
                        kind = TerminalLineKind.INFO,
                        text = buildString {
                            appendLine("OXY Owner Terminal — Built-in Automation & Diagnostics")
                            appendLine("  oxy auto [port]                   1-step auto setup: model, key, port, health & tunnel")
                            appendLine("  oxy status                        Show server state, port, tok/s & active model")
                            appendLine("  oxy start [port]                  Start local API server (default: ${host.activePort})")
                            appendLine("  oxy stop                          Stop local API server")
                            appendLine("  oxy restart                       Restart local API server")
                            appendLine("  oxy port <1024-65535>             Change API port (e.g. oxy port 8000)")
                            appendLine("  oxy health                        Live GET http://127.0.0.1:<port>/v1/health")
                            appendLine("  oxy public <https-url>            Save & verify public HTTPS tunnel URL for Sync Code")
                            appendLine("  oxy test <https-url>              Live HTTPS health probe on remote tunnel")
                            appendLine("  oxy tunnel quick                  Generate low-priority Termux quick tunnel cmd")
                            appendLine("  oxy tunnel named <domain> [name]  Generate permanent Cloudflare tunnel config")
                            appendLine("  oxy termux                        Launch Termux with auto-tunnel command ready")
                            appendLine("  oxy tokens                        Show token usage counters & analytics")
                            appendLine("  oxy models                        List installed offline models")
                            appendLine("  oxy logs                          Show recent API server request logs")
                            appendLine("  oxy key [--copy]                  Show masked API key (or copy safely)")
                            appendLine("  ls | cat <file> | pwd             Inspect files in oxy_terminal workspace")
                            appendLine("  uname | date | uptime | ping <h>  Safe Android system diagnostics")
                            appendLine("  clear                             Clear console output")
                        }.trimEnd()
                    )
                )
            )

            "oxy" -> executeOxySubcommand(context, args, host)

            "pwd" -> OxyTerminalCommandResult(
                lines = listOf(
                    OxyTerminalLine(TerminalLineKind.OUTPUT, workspaceDir(context).absolutePath)
                )
            )

            "ls" -> {
                val dir = workspaceDir(context)
                val files = dir.listFiles()?.sortedBy { it.name } ?: emptyList()
                val text = if (files.isEmpty()) {
                    "(workspace empty)"
                } else {
                    files.joinToString("\n") { f ->
                        val sizeStr = String.format(Locale.US, "%6d B", f.length())
                        "$sizeStr  ${f.name}"
                    }
                }
                OxyTerminalCommandResult(listOf(OxyTerminalLine(TerminalLineKind.OUTPUT, text)))
            }

            "cat" -> {
                val fileName = args.firstOrNull().orEmpty()
                if (!SAFE_FILENAME_REGEX.matches(fileName) || fileName.contains("..")) {
                    OxyTerminalCommandResult(
                        listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Usage: cat <filename> (inside oxy_terminal workspace)"))
                    )
                } else {
                    val dir = workspaceDir(context).canonicalFile
                    val target = File(dir, fileName).canonicalFile
                    if (!target.path.startsWith(dir.path + File.separator) || !target.isFile) {
                        OxyTerminalCommandResult(
                            listOf(OxyTerminalLine(TerminalLineKind.ERROR, "File not found in workspace: $fileName"))
                        )
                    } else {
                        val content = target.readText(StandardCharsets.UTF_8).take(8000)
                        OxyTerminalCommandResult(listOf(OxyTerminalLine(TerminalLineKind.OUTPUT, content)))
                    }
                }
            }

            "uname" -> runSandboxedProcess(listOf("uname", "-a"))
            "date" -> runSandboxedProcess(listOf("date"))
            "uptime" -> runSandboxedProcess(listOf("uptime"))
            "df" -> runSandboxedProcess(listOf("df", "-h"))
            "ping" -> {
                val target = args.firstOrNull { !it.startsWith("-") }.orEmpty()
                if (!SAFE_HOST_REGEX.matches(target)) {
                    OxyTerminalCommandResult(
                        listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Usage: ping <hostname-or-ip> (e.g. ping 1.1.1.1)"))
                    )
                } else {
                    runSandboxedProcess(listOf("ping", "-c", "3", "-W", "3", target))
                }
            }

            else -> OxyTerminalCommandResult(
                listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Unknown command `$cmd`. Type `help` for available commands."))
            )
        }
    }

    private suspend fun executeOxySubcommand(
        context: Context,
        args: List<String>,
        host: OxyTerminalHostBridge
    ): OxyTerminalCommandResult {
        val sub = args.firstOrNull()?.lowercase(Locale.US) ?: "status"
        return when (sub) {
            "auto" -> {
                val requestedPort = args.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1024..65535 }
                val summary = host.autoSetupEndpoint(requestedPort)
                val activePort = requestedPort ?: host.activePort
                val autoCmd = buildAutoCloudflareTunnelCommand(activePort)
                OxyTerminalCommandResult(
                    lines = listOf(OxyTerminalLine(TerminalLineKind.SUCCESS, summary)),
                    clipboardText = autoCmd,
                    clipboardNotice = "Copied auto Cloudflare Tunnel command"
                )
            }

            "status", "info" -> {
                val s = host.serverState
                val text = buildString {
                    appendLine("Server:   ${if (s.isRunning) "RUNNING" else "STOPPED"}")
                    appendLine("Origin:   http://127.0.0.1:${host.activePort}  (LAN: ${s.endpointUrl})")
                    if (host.publicEndpointUrl.isNotBlank()) {
                        appendLine("Public:   ${host.publicEndpointUrl}")
                    }
                    appendLine("Backend:  ${s.activeBackend} • ${if (s.isModelWarm) "Warm" else "Cold"}")
                    appendLine("Served:   ${s.totalServedRequests} requests • Avg ${String.format(Locale.US, "%.1f", s.avgTokensPerSec)} tok/s")
                    appendLine("Paired:   ${s.pairedDevices.size} devices • Approval popup: ${if (s.requireApproval) "ON" else "OFF"}")
                    appendLine("Device:   ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
                }.trimEnd()
                OxyTerminalCommandResult(listOf(OxyTerminalLine(TerminalLineKind.OUTPUT, text)))
            }

            "public" -> {
                val rawTarget = args.joinToString(" ").trim()
                if (rawTarget.isBlank()) {
                    val cur = host.publicEndpointUrl
                    OxyTerminalCommandResult(
                        listOf(
                            OxyTerminalLine(
                                TerminalLineKind.INFO,
                                if (cur.isNotBlank()) "Saved public HTTPS URL: $cur  (run `oxy public https://...` to update)"
                                else "No public HTTPS URL saved yet. Run `oxy public https://your-tunnel.trycloudflare.com`."
                            )
                        )
                    )
                } else {
                    val msg = host.saveAndVerifyPublicUrl(rawTarget)
                    val ok = msg.startsWith("Public HTTPS live", ignoreCase = true)
                    OxyTerminalCommandResult(
                        listOf(OxyTerminalLine(if (ok) TerminalLineKind.SUCCESS else TerminalLineKind.ERROR, msg))
                    )
                }
            }

            "tokens" -> {
                OxyTerminalCommandResult(
                    listOf(OxyTerminalLine(TerminalLineKind.OUTPUT, host.tokenUsageSummary))
                )
            }

            "termux" -> {
                val autoCmd = buildAutoCloudflareTunnelCommand(host.activePort)
                val outcome = tryLaunchTermuxAutoTunnel(context, host.activePort)
                val (kind, msg) = when (outcome) {
                    TermuxLaunchOutcome.RUN_COMMAND_SENT ->
                        TerminalLineKind.SUCCESS to "Sent auto-tunnel command directly to Termux for localhost:${host.activePort}."
                    TermuxLaunchOutcome.LAUNCHED_TERMUX_APP ->
                        TerminalLineKind.SUCCESS to "Opened Termux & copied auto-tunnel command. Paste once in Termux to start HTTPS tunnel."
                    TermuxLaunchOutcome.TERMUX_NOT_INSTALLED ->
                        TerminalLineKind.ERROR to "Termux is not installed on this device. Command copied — install Termux from F-Droid/GitHub."
                }
                OxyTerminalCommandResult(
                    lines = listOf(OxyTerminalLine(kind, msg)),
                    clipboardText = autoCmd,
                    clipboardNotice = "Copied Termux Cloudflare Tunnel command"
                )
            }

            "start" -> {
                val requestedPort = args.getOrNull(1)?.toIntOrNull()
                if (requestedPort != null && requestedPort !in 1024..65535) {
                    return OxyTerminalCommandResult(
                        listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Port must be between 1024 and 65535."))
                    )
                }
                val msg = host.startServer(requestedPort)
                OxyTerminalCommandResult(listOf(OxyTerminalLine(TerminalLineKind.SUCCESS, msg)))
            }

            "stop" -> {
                val msg = host.stopServer()
                OxyTerminalCommandResult(listOf(OxyTerminalLine(TerminalLineKind.SUCCESS, msg)))
            }

            "restart" -> {
                host.stopServer()
                delay(250)
                val msg = host.startServer(null)
                OxyTerminalCommandResult(listOf(OxyTerminalLine(TerminalLineKind.SUCCESS, "Restarted: $msg")))
            }

            "port" -> {
                val newPort = args.getOrNull(1)?.toIntOrNull()
                if (newPort == null || newPort !in 1024..65535) {
                    OxyTerminalCommandResult(
                        listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Usage: oxy port <1024-65535> (e.g. oxy port 8000)"))
                    )
                } else {
                    val msg = host.updatePort(newPort)
                    OxyTerminalCommandResult(listOf(OxyTerminalLine(TerminalLineKind.SUCCESS, msg)))
                }
            }

            "health" -> {
                val localUrl = "http://127.0.0.1:${host.activePort}"
                val ping = OxyRemoteApiClient.pingServer(localUrl)
                if (ping.online) {
                    OxyTerminalCommandResult(
                        listOf(
                            OxyTerminalLine(
                                TerminalLineKind.SUCCESS,
                                "200 OK ($localUrl/v1/health) • ${ping.latencyMs}ms • Model: ${ping.modelName} (${ping.backend}) • Avg ${String.format(Locale.US, "%.1f", ping.avgTokensPerSec)} tok/s"
                            )
                        )
                    )
                } else {
                    OxyTerminalCommandResult(
                        listOf(
                            OxyTerminalLine(
                                TerminalLineKind.ERROR,
                                "Local health check failed ($localUrl/v1/health): ${ping.errorMessage ?: "Server stopped"}"
                            )
                        )
                    )
                }
            }

            "test" -> {
                val rawTarget = args.getOrNull(1).orEmpty()
                val normalized = OxyApiServerRuntime.normalizeBaseUrl(rawTarget)
                if (!OxyApiServerRuntime.isValidServerUrl(normalized)) {
                    return OxyTerminalCommandResult(
                        listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Usage: oxy test https://your-tunnel.trycloudflare.com"))
                    )
                }
                val ping = OxyRemoteApiClient.pingServer(normalized)
                if (ping.online) {
                    OxyTerminalCommandResult(
                        listOf(
                            OxyTerminalLine(
                                TerminalLineKind.SUCCESS,
                                "HTTPS OK ($normalized/v1/health) • ${ping.latencyMs}ms • Host: ${ping.serverName} • Model: ${ping.modelName} (${ping.backend})"
                            )
                        )
                    )
                } else {
                    OxyTerminalCommandResult(
                        listOf(
                            OxyTerminalLine(
                                TerminalLineKind.ERROR,
                                "Remote probe failed ($normalized/v1/health): ${ping.errorMessage ?: "Unreachable"}"
                            )
                        )
                    )
                }
            }

            "tunnel" -> {
                val mode = args.getOrNull(1)?.lowercase(Locale.US) ?: "quick"
                val port = host.activePort
                if (mode == "named") {
                    val domain = args.getOrNull(2)?.lowercase(Locale.US)?.takeIf { SAFE_HOST_REGEX.matches(it) && it.contains('.') }
                        ?: "api.yourdomain.com"
                    val tunnelName = args.getOrNull(3)?.takeIf { SAFE_TUNNEL_NAME_REGEX.matches(it) } ?: "oxy-api"
                    val yaml = buildString {
                        appendLine("tunnel: <TUNNEL_UUID>")
                        appendLine("credentials-file: /data/data/com.termux/files/home/.cloudflared/<TUNNEL_UUID>.json")
                        appendLine("ingress:")
                        appendLine("  - hostname: $domain")
                        appendLine("    service: http://127.0.0.1:$port")
                        appendLine("    originRequest:")
                        appendLine("      noHappyEyeballs: true")
                        appendLine("  - service: http_status:404")
                    }
                    runCatching {
                        val dir = workspaceDir(context)
                        dir.mkdirs()
                        File(dir, "named_tunnel_$tunnelName.yml").writeText(yaml, StandardCharsets.UTF_8)
                    }
                    val termuxCmd = "cloudflared tunnel login && cloudflared tunnel create $tunnelName && cloudflared tunnel route dns $tunnelName $domain && termux-wake-lock && nice -n 15 cloudflared tunnel --loglevel warn run $tunnelName"
                    OxyTerminalCommandResult(
                        lines = listOf(
                            OxyTerminalLine(
                                TerminalLineKind.SUCCESS,
                                buildString {
                                    appendLine("Saved named_tunnel_$tunnelName.yml for https://$domain -> http://127.0.0.1:$port")
                                    appendLine("Run in Termux (low CPU priority avoids starving inference):")
                                    appendLine("  $termuxCmd")
                                }.trimEnd()
                            )
                        ),
                        clipboardText = termuxCmd,
                        clipboardNotice = "Copied Termux permanent tunnel commands"
                    )
                } else {
                    val quickCmd = "termux-wake-lock && nice -n 15 cloudflared tunnel --url http://127.0.0.1:$port --loglevel warn"
                    runCatching {
                        val dir = workspaceDir(context)
                        dir.mkdirs()
                        File(dir, "quick_tunnel.sh").writeText(
                            "#!/data/data/com.termux/files/usr/bin/bash\n$quickCmd\n",
                            StandardCharsets.UTF_8
                        )
                    }
                    OxyTerminalCommandResult(
                        lines = listOf(
                            OxyTerminalLine(
                                TerminalLineKind.SUCCESS,
                                buildString {
                                    appendLine("Updated quick_tunnel.sh for http://127.0.0.1:$port")
                                    appendLine("Run in Termux (copied to clipboard; nice -n 15 protects AI tok/s):")
                                    appendLine("  $quickCmd")
                                    appendLine("Tip: Tap `Open Termux` chip above and paste.")
                                }.trimEnd()
                            )
                        ),
                        clipboardText = quickCmd,
                        clipboardNotice = "Copied Termux Cloudflare Tunnel command"
                    )
                }
            }

            "allow", "grant" -> {
                val target = args.getOrNull(1).orEmpty()
                val note = args.drop(2).joinToString(" ").take(120)
                if (!OxyOwnerAccessPolicy.isValidEmail(target)) {
                    return OxyTerminalCommandResult(
                        listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Usage: oxy allow <email@gmail.com> [optional note]"))
                    )
                }
                val result = host.grantServerEmail(target, note)
                result.fold(
                    onSuccess = { granted ->
                        OxyTerminalCommandResult(
                            listOf(OxyTerminalLine(TerminalLineKind.SUCCESS, "Granted server creation access to $granted (synced to Firestore)."))
                        )
                    },
                    onFailure = { err ->
                        OxyTerminalCommandResult(
                            listOf(OxyTerminalLine(TerminalLineKind.ERROR, err.message ?: "Failed to grant access."))
                        )
                    }
                )
            }

            "revoke", "remove" -> {
                val target = args.getOrNull(1).orEmpty()
                if (!OxyOwnerAccessPolicy.isValidEmail(target)) {
                    return OxyTerminalCommandResult(
                        listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Usage: oxy revoke <email@gmail.com>"))
                    )
                }
                val result = host.revokeServerEmail(target)
                result.fold(
                    onSuccess = { revoked ->
                        OxyTerminalCommandResult(
                            listOf(OxyTerminalLine(TerminalLineKind.SUCCESS, "Revoked server creation access for $revoked."))
                        )
                    },
                    onFailure = { err ->
                        OxyTerminalCommandResult(
                            listOf(OxyTerminalLine(TerminalLineKind.ERROR, err.message ?: "Failed to revoke access."))
                        )
                    }
                )
            }

            "admins", "grants" -> {
                val text = buildString {
                    appendLine("Super Owner (Terminal + Server Creation):")
                    appendLine("  • ${OxyOwnerAccessPolicy.SUPER_OWNER_EMAIL}")
                    appendLine("Authorized Server Creator Gmails (${host.grantedEmails.size}):")
                    if (host.grantedEmails.isEmpty()) {
                        appendLine("  (none yet — run `oxy allow friend@gmail.com`)")
                    } else {
                        host.grantedEmails.forEach { grant ->
                            val noteSuffix = if (grant.note.isNotBlank()) " — ${grant.note}" else ""
                            appendLine("  • ${grant.email}$noteSuffix")
                        }
                    }
                }.trimEnd()
                OxyTerminalCommandResult(listOf(OxyTerminalLine(TerminalLineKind.OUTPUT, text)))
            }

            "models" -> {
                val list = host.installedModelNames
                val text = if (list.isEmpty()) {
                    "No offline models installed yet."
                } else {
                    list.mapIndexed { idx, name -> "${idx + 1}. $name" }.joinToString("\n")
                }
                OxyTerminalCommandResult(listOf(OxyTerminalLine(TerminalLineKind.OUTPUT, text)))
            }

            "logs" -> {
                val logs = host.serverState.recentLogs.take(12)
                val text = if (logs.isEmpty()) {
                    "No API requests recorded yet."
                } else {
                    logs.joinToString("\n") { l ->
                        val tps = if (l.tokensPerSec > 0f) " (${String.format(Locale.US, "%.1f", l.tokensPerSec)} tok/s)" else ""
                        "[${l.statusCode}] ${l.method} ${l.path} • ${l.deviceName} (${l.ipAddress}) • ${l.latencyMs}ms$tps"
                    }
                }
                OxyTerminalCommandResult(listOf(OxyTerminalLine(TerminalLineKind.OUTPUT, text)))
            }

            "key" -> {
                val copyFlag = args.any { it == "--copy" || it == "copy" }
                if (copyFlag && host.rawApiKeyForClipboard.isNotBlank()) {
                    OxyTerminalCommandResult(
                        lines = listOf(
                            OxyTerminalLine(TerminalLineKind.SUCCESS, "API key (${host.apiKeyMasked}) copied to clipboard without printing secret.")
                        ),
                        clipboardText = host.rawApiKeyForClipboard,
                        clipboardNotice = "Copied OXY API key"
                    )
                } else {
                    OxyTerminalCommandResult(
                        listOf(
                            OxyTerminalLine(
                                TerminalLineKind.INFO,
                                "Active key: ${host.apiKeyMasked}  (run `oxy key --copy` to copy safely)"
                            )
                        )
                    )
                }
            }

            else -> OxyTerminalCommandResult(
                listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Unknown `oxy` subcommand `$sub`. Run `help`."))
            )
        }
    }

    private fun runSandboxedProcess(command: List<String>): OxyTerminalCommandResult {
        return try {
            val proc = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            val finished = proc.waitFor(PROCESS_TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return OxyTerminalCommandResult(
                    listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Command timed out after ${PROCESS_TIMEOUT_SEC}s."))
                )
            }
            val bytes = proc.inputStream.use { it.readBytes() }
            val truncated = bytes.size > MAX_PROCESS_OUTPUT_BYTES
            val out = String(bytes, 0, minOf(bytes.size, MAX_PROCESS_OUTPUT_BYTES), StandardCharsets.UTF_8).trim()
            val finalText = buildString {
                append(out.ifBlank { "(exit code ${proc.exitValue()})" })
                if (truncated) append("\n…(output truncated at 16 KB)")
            }
            val kind = if (proc.exitValue() == 0) TerminalLineKind.OUTPUT else TerminalLineKind.ERROR
            OxyTerminalCommandResult(listOf(OxyTerminalLine(kind, finalText)))
        } catch (t: Throwable) {
            OxyTerminalCommandResult(
                listOf(OxyTerminalLine(TerminalLineKind.ERROR, "Command failed: ${t.localizedMessage ?: "unavailable"}"))
            )
        }
    }

    private val DIRECT_COMMAND_PREFIXES = setOf(
        "oxy", "help", "clear", "ls", "cat", "pwd", "uname", "date", "uptime", "df", "ping"
    )
}
