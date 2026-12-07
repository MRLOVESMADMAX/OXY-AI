package com.example.core

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.agent.OxyAiEngine
import com.example.data.model.ChatMessage
import com.example.data.model.InstalledLocalModel
import com.example.data.model.OxyBuiltInDefaults
import com.example.data.model.OxySettings
import com.example.data.model.OxyToolMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val API_SERVER_TAG = "OxyApiServer"
private const val MAX_REQUEST_BODY_BYTES = 1024 * 1024
private const val MAX_HEADERS = 64
private const val PAIR_APPROVAL_TIMEOUT_MS = 60_000L
private const val AUTH_RATE_LIMIT_WINDOW_MS = 60_000L
private const val AUTH_RATE_LIMIT_MAX_FAILURES = 10
private const val MAX_ACTIVITY_LOGS = 25

data class OxyPairedDevice(
    val deviceId: String,
    val deviceName: String,
    val ipAddress: String,
    val approvedAtMs: Long = System.currentTimeMillis(),
    val lastSeenMs: Long = System.currentTimeMillis(),
    val requestCount: Int = 0
)

data class OxyPendingPairRequest(
    val requestId: String,
    val deviceId: String,
    val deviceName: String,
    val ipAddress: String,
    val requestedAtMs: Long = System.currentTimeMillis()
)

data class OxyApiRequestLog(
    val id: String = UUID.randomUUID().toString().take(8),
    val timestampMs: Long = System.currentTimeMillis(),
    val method: String,
    val path: String,
    val deviceName: String,
    val ipAddress: String,
    val statusCode: Int,
    val latencyMs: Long = 0L,
    val tokensPerSec: Float = 0f
)

data class OxyApiServerState(
    val isRunning: Boolean = false,
    val port: Int = OxySettings.DEFAULT_API_PORT,
    val localIpAddress: String = "127.0.0.1",
    val apiKey: String = "",
    val requireApproval: Boolean = true,
    val activeRequests: Int = 0,
    val queuedRequests: Int = 0,
    val totalServedRequests: Int = 0,
    val totalTokensServed: Long = 0L,
    val avgTokensPerSec: Float = 0f,
    val startedAtMs: Long = 0L,
    val isModelWarm: Boolean = false,
    val activeBackend: String = "CPU",
    val pairedDevices: List<OxyPairedDevice> = emptyList(),
    val recentLogs: List<OxyApiRequestLog> = emptyList(),
    val pendingRequest: OxyPendingPairRequest? = null,
    val lastError: String? = null
) {
    val endpointUrl: String
        get() = "http://$localIpAddress:$port"
}

/**
 * Lightweight, secure LAN HTTP/1.1 + SSE server that lets an older Android device host its
 * local offline LLM for other devices on the same Wi-Fi/hotspot, with Bearer API-key auth,
 * per-IP brute-force throttling, interactive Allow/Deny device pairing popup, remote model
 * switching, background model pre-warming, and live privacy-safe telemetry.
 */
object OxyApiServerRuntime {
    private val _state = MutableStateFlow(OxyApiServerState())
    val state: StateFlow<OxyApiServerState> = _state.asStateFlow()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    private var settingsProvider: (() -> OxySettings)? = null

    @Volatile
    private var installedModelsProvider: (() -> List<InstalledLocalModel>)? = null

    @Volatile
    private var onSwitchHostModel: (suspend (InstalledLocalModel) -> Boolean)? = null

    @Volatile
    private var onPairedDevicesChanged: ((List<OxyPairedDevice>) -> Unit)? = null

    @Volatile
    private var hostAppContext: Context? = null

    private val approvedDevices = ConcurrentHashMap<String, OxyPairedDevice>()
    private val pendingApprovals = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val authFailuresByIp = ConcurrentHashMap<String, MutableList<Long>>()
    private val serverLock = Any()
    private val approvalMutex = Mutex()
    private val inferenceQueueMutex = Mutex()

    fun generateSecureApiKey(): String {
        val bytes = ByteArray(20)
        SecureRandom().nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return "oxy_$hex"
    }

    fun generateDeviceId(): String = "dev_${UUID.randomUUID().toString().replace("-", "").take(16)}"

    fun currentDeviceDisplayName(): String {
        val mfg = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val combined = when {
            model.isBlank() -> "Android Device"
            mfg.isBlank() || model.startsWith(mfg, ignoreCase = true) -> model
            else -> "$mfg $model"
        }
        return combined.take(36)
    }

    fun encodeSyncBundle(baseUrl: String, apiKey: String): String {
        val cleanUrl = normalizeBaseUrl(baseUrl)
        val cleanKey = apiKey.trim()
        return "oxy-sync://$cleanUrl|$cleanKey"
    }

    fun parseSyncBundle(raw: String): Pair<String, String>? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("oxy-sync://", ignoreCase = true)) return null
        val payload = trimmed.substring("oxy-sync://".length)
        val sepIdx = payload.lastIndexOf('|')
        if (sepIdx <= 0 || sepIdx >= payload.lastIndex) return null
        val url = normalizeBaseUrl(payload.substring(0, sepIdx))
        val key = payload.substring(sepIdx + 1).trim()
        if (!isValidServerUrl(url) || key.length < 8) return null
        return url to key
    }

    private val SAFE_CLIENT_IP_REGEX = Regex("^[0-9a-fA-F:.]{3,45}$")
    private val IPV4_HOST_REGEX = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")

    fun normalizeBaseUrl(rawUrl: String): String {
        val cleaned = rawUrl.trim().trimEnd('/')
        if (cleaned.isEmpty()) return ""
        if (cleaned.startsWith("http://", ignoreCase = true) ||
            cleaned.startsWith("https://", ignoreCase = true)
        ) {
            return cleaned
        }
        // Reject any explicit non-HTTP scheme (e.g. file://, javascript:, content:, ftp://)
        if (cleaned.contains("://") || Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:(?!\\d+$)").containsMatchIn(cleaned)) {
            return ""
        }
        val hostPart = cleaned.substringBefore('/').lowercase(Locale.US)
        val isLocalOrExplicitPort = hostPart.contains(':') ||
            hostPart == "localhost" ||
            hostPart.endsWith(".local") ||
            IPV4_HOST_REGEX.matches(hostPart)
        return if (isLocalOrExplicitPort) "http://$cleaned" else "https://$cleaned"
    }

    internal fun isLoopbackAddress(ip: String): Boolean {
        val trimmed = ip.trim().lowercase(Locale.US)
        return trimmed == "127.0.0.1" ||
            trimmed.startsWith("127.") ||
            trimmed == "::1" ||
            trimmed == "0:0:0:0:0:0:0:1"
    }

    /**
     * Resolves the real client IP when traffic arrives through a local reverse proxy
     * (such as Termux `cloudflared` connecting to 127.0.0.1:8000). Forwarded headers are
     * ONLY trusted when the TCP socket peer itself is loopback, preventing IP spoofing on LAN.
     */
    internal fun resolveClientIp(socketIp: String, headers: Map<String, String>): String {
        if (!isLoopbackAddress(socketIp)) return socketIp
        val cfIp = headers["cf-connecting-ip"]?.trim().orEmpty()
        if (SAFE_CLIENT_IP_REGEX.matches(cfIp)) return cfIp
        val xffFirst = headers["x-forwarded-for"]
            ?.substringBefore(',')
            ?.trim()
            .orEmpty()
        if (SAFE_CLIENT_IP_REGEX.matches(xffFirst)) return xffFirst
        return socketIp
    }

    fun isValidServerUrl(rawUrl: String): Boolean {
        val normalized = normalizeBaseUrl(rawUrl)
        if (normalized.isBlank() || normalized.any { it.isWhitespace() }) return false
        return runCatching {
            val uri = java.net.URI(normalized)
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            val port = uri.port
            (scheme == "http" || scheme == "https") &&
                !host.isNullOrBlank() &&
                !host.contains(':') &&
                (port == -1 || port in 1..65535)
        }.getOrDefault(false)
    }

    internal fun verifyBearerToken(authHeader: String?, expectedKey: String): Boolean {
        if (authHeader.isNullOrBlank() || expectedKey.isBlank()) return false
        val trimmed = authHeader.trim()
        if (!trimmed.startsWith("Bearer ", ignoreCase = true)) return false
        val provided = trimmed.substring(7).trim()
        if (provided.isEmpty()) return false
        return MessageDigest.isEqual(
            provided.toByteArray(StandardCharsets.UTF_8),
            expectedKey.toByteArray(StandardCharsets.UTF_8)
        )
    }

    internal fun isIpRateLimited(ipAddress: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val list = authFailuresByIp[ipAddress] ?: return false
        synchronized(list) {
            list.removeAll { nowMs - it > AUTH_RATE_LIMIT_WINDOW_MS }
            return list.size >= AUTH_RATE_LIMIT_MAX_FAILURES
        }
    }

    internal fun recordAuthFailure(ipAddress: String, nowMs: Long = System.currentTimeMillis()) {
        val list = authFailuresByIp.computeIfAbsent(ipAddress) { mutableListOf() }
        synchronized(list) {
            list.removeAll { nowMs - it > AUTH_RATE_LIMIT_WINDOW_MS }
            list.add(nowMs)
        }
    }

    internal fun clearRateLimitStateForTests() {
        authFailuresByIp.clear()
    }

    fun serializePairedDevices(devices: List<OxyPairedDevice>): String {
        return devices.take(32).joinToString(prefix = "[", postfix = "]", separator = ",") { d ->
            buildString {
                append('{')
                append("\"deviceId\":\"").append(escapeJsonString(d.deviceId)).append("\",")
                append("\"deviceName\":\"").append(escapeJsonString(d.deviceName)).append("\",")
                append("\"ipAddress\":\"").append(escapeJsonString(d.ipAddress)).append("\",")
                append("\"approvedAtMs\":").append(d.approvedAtMs).append(',')
                append("\"lastSeenMs\":").append(d.lastSeenMs).append(',')
                append("\"requestCount\":").append(d.requestCount)
                append('}')
            }
        }
    }

    fun deserializePairedDevices(rawJson: String): List<OxyPairedDevice> {
        val trimmed = rawJson.trim()
        if (trimmed.length < 2 || !trimmed.startsWith("[") || !trimmed.endsWith("]")) return emptyList()
        return runCatching {
            val objRegex = Regex("""\{[^{}]*\}""")
            val out = mutableListOf<OxyPairedDevice>()
            for (match in objRegex.findAll(trimmed)) {
                val obj = match.value
                val id = extractJsonStringField(obj, "deviceId").orEmpty().trim()
                if (id.length < 4) continue
                out.add(
                    OxyPairedDevice(
                        deviceId = id,
                        deviceName = extractJsonStringField(obj, "deviceName").orEmpty().ifBlank { "Paired Device" }.take(40),
                        ipAddress = extractJsonStringField(obj, "ipAddress").orEmpty(),
                        approvedAtMs = extractJsonLongField(obj, "approvedAtMs") ?: 0L,
                        lastSeenMs = extractJsonLongField(obj, "lastSeenMs") ?: 0L,
                        requestCount = (extractJsonLongField(obj, "requestCount") ?: 0L).toInt().coerceAtLeast(0)
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun escapeJsonString(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (c in raw) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code >= 0x20) sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun extractJsonStringField(jsonObj: String, key: String): String? {
        val pattern = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:[^"\\]|\\.)*)"""")
        val raw = pattern.find(jsonObj)?.groupValues?.getOrNull(1) ?: return null
        return raw
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
            .replace("\\\\", "\\")
    }

    private fun extractJsonLongField(jsonObj: String, key: String): Long? {
        val pattern = Regex(""""${Regex.escape(key)}"\s*:\s*(-?\d+)""")
        return pattern.find(jsonObj)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    fun restorePairedDevices(
        devices: List<OxyPairedDevice>,
        onChanged: ((List<OxyPairedDevice>) -> Unit)? = null
    ) {
        if (onChanged != null) {
            onPairedDevicesChanged = onChanged
        }
        devices.forEach { d ->
            approvedDevices.putIfAbsent(d.deviceId, d)
        }
        val list = approvedDevices.values.sortedByDescending { it.lastSeenMs }
        _state.update { it.copy(pairedDevices = list) }
    }

    fun clearActivityLogs() {
        _state.update { it.copy(recentLogs = emptyList()) }
    }

    fun resolveLocalWifiIpv4(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val candidates = mutableListOf<Pair<Int, String>>()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                val priority = when {
                    name.startsWith("wlan") -> 1
                    name.startsWith("ap") || name.startsWith("swlan") -> 2
                    name.startsWith("eth") -> 3
                    else -> 4
                }
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress.orEmpty()
                        if (ip.isNotBlank()) {
                            candidates.add(priority to ip)
                        }
                    }
                }
            }
            candidates.minByOrNull { it.first }?.second ?: "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }

    fun syncConfig(apiKey: String, port: Int, requireApproval: Boolean) {
        val ip = resolveLocalWifiIpv4()
        val runner = hostAppContext?.let { OxyBackgroundTaskRuntime.getOrCreateRunner(it) }
        _state.update {
            it.copy(
                apiKey = apiKey,
                port = port.coerceIn(1024, 65535),
                requireApproval = requireApproval,
                localIpAddress = ip,
                isModelWarm = runner?.isEngineWarm ?: it.isModelWarm,
                activeBackend = runner?.currentBackendLabel ?: it.activeBackend
            )
        }
    }

    fun startServer(
        context: Context,
        apiKey: String,
        port: Int,
        requireApproval: Boolean,
        getSettings: () -> OxySettings,
        getInstalledModels: () -> List<InstalledLocalModel> = { emptyList() },
        onSwitchModel: (suspend (InstalledLocalModel) -> Boolean)? = null,
        onPairedChanged: ((List<OxyPairedDevice>) -> Unit)? = null
    ): Result<String> {
        val safePort = port.coerceIn(1024, 65535)
        if (apiKey.trim().length < 12) {
            return Result.failure(IllegalArgumentException("Generate an OXY API key first."))
        }
        synchronized(serverLock) {
            stopServerInternal(context)
            hostAppContext = context.applicationContext
            settingsProvider = getSettings
            installedModelsProvider = getInstalledModels
            onSwitchHostModel = onSwitchModel
            if (onPairedChanged != null) {
                onPairedDevicesChanged = onPairedChanged
            }
            val ip = resolveLocalWifiIpv4()
            return try {
                val socket = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", safePort))
                }
                serverSocket = socket
                val now = System.currentTimeMillis()
                val runner = OxyBackgroundTaskRuntime.getOrCreateRunner(context.applicationContext)
                _state.update {
                    it.copy(
                        isRunning = true,
                        port = safePort,
                        localIpAddress = ip,
                        apiKey = apiKey.trim(),
                        requireApproval = requireApproval,
                        startedAtMs = now,
                        isModelWarm = runner.isEngineWarm,
                        activeBackend = runner.currentBackendLabel,
                        lastError = null
                    )
                }
                val endpoint = "http://$ip:$safePort"
                OxyBackgroundTaskRuntime.beginTask(
                    context = context.applicationContext,
                    taskId = BG_API_SERVER_TASK_ID,
                    title = "OXY API Server active",
                    detail = "$endpoint • Pre-warming model…"
                )
                // Pre-warm active offline model in background so first remote prompt streams at 15+ tok/s
                OxyBackgroundTaskRuntime.scope.launch(Dispatchers.IO) {
                    val cfg = getSettings()
                    if (cfg.onDeviceModelPath.isNotBlank()) {
                        val warmRes = runner.warmUpModel(
                            modelPath = cfg.onDeviceModelPath,
                            contextLength = cfg.contextLength,
                            turboSpeedMode = cfg.turboSpeedMode
                        )
                        _state.update {
                            it.copy(
                                isModelWarm = runner.isEngineWarm,
                                activeBackend = runner.currentBackendLabel
                            )
                        }
                        if (warmRes.isSuccess && _state.value.isRunning) {
                            OxyBackgroundTaskRuntime.updateTaskProgress(
                                context = context.applicationContext,
                                title = "OXY API Server ready",
                                detail = "$endpoint • ${cfg.localModelDisplayName} (${runner.currentBackendLabel})",
                                force = true
                            )
                        }
                    }
                }
                acceptJob = OxyBackgroundTaskRuntime.scope.launch(Dispatchers.IO) {
                    while (isActive && !socket.isClosed) {
                        val client = try {
                            socket.accept()
                        } catch (_: Throwable) {
                            break
                        }
                        launch(Dispatchers.IO) {
                            handleClientSocket(client)
                        }
                    }
                }
                Result.success(endpoint)
            } catch (t: Throwable) {
                Log.e(API_SERVER_TAG, "Failed to start OXY API server on port $safePort", t)
                _state.update {
                    it.copy(
                        isRunning = false,
                        lastError = t.localizedMessage ?: "Port $safePort is unavailable"
                    )
                }
                Result.failure(t)
            }
        }
    }

    fun stopServer(context: Context?) {
        synchronized(serverLock) {
            stopServerInternal(context)
        }
    }

    private fun stopServerInternal(context: Context?) {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        pendingApprovals.values.forEach { it.complete(false) }
        pendingApprovals.clear()
        _state.update {
            it.copy(
                isRunning = false,
                activeRequests = 0,
                queuedRequests = 0,
                startedAtMs = 0L,
                pendingRequest = null
            )
        }
        OxyBackgroundTaskRuntime.finishTask(
            context = context ?: hostAppContext,
            taskId = BG_API_SERVER_TASK_ID
        )
    }

    fun resolvePendingApproval(requestId: String, allow: Boolean) {
        val pending = _state.value.pendingRequest
        if (pending != null && pending.requestId == requestId) {
            if (allow) {
                val device = OxyPairedDevice(
                    deviceId = pending.deviceId,
                    deviceName = pending.deviceName,
                    ipAddress = pending.ipAddress
                )
                approvedDevices[device.deviceId] = device
                refreshPairedDevicesState()
            }
            _state.update {
                if (it.pendingRequest?.requestId == requestId) it.copy(pendingRequest = null) else it
            }
        }
        pendingApprovals.remove(requestId)?.complete(allow)
    }

    fun revokePairedDevice(deviceId: String) {
        approvedDevices.remove(deviceId)
        refreshPairedDevicesState()
    }

    fun clearAllPairedDevices() {
        approvedDevices.clear()
        refreshPairedDevicesState()
    }

    private fun refreshPairedDevicesState() {
        val list = approvedDevices.values.sortedByDescending { it.lastSeenMs }
        _state.update { it.copy(pairedDevices = list) }
        onPairedDevicesChanged?.invoke(list)
    }

    private fun appendActivityLog(
        method: String,
        path: String,
        deviceName: String,
        ipAddress: String,
        statusCode: Int,
        latencyMs: Long,
        tokensPerSec: Float = 0f
    ) {
        val entry = OxyApiRequestLog(
            method = method,
            path = path,
            deviceName = deviceName.ifBlank { "Client" }.take(32),
            ipAddress = ipAddress,
            statusCode = statusCode,
            latencyMs = latencyMs.coerceAtLeast(0L),
            tokensPerSec = tokensPerSec
        )
        _state.update { cur ->
            cur.copy(recentLogs = (listOf(entry) + cur.recentLogs).take(MAX_ACTIVITY_LOGS))
        }
    }

    private suspend fun requestHostDeviceApproval(
        deviceId: String,
        deviceName: String,
        ipAddress: String
    ): Boolean = approvalMutex.withLock {
        val existing = approvedDevices[deviceId]
        if (existing != null) {
            approvedDevices[deviceId] = existing.copy(ipAddress = ipAddress, lastSeenMs = System.currentTimeMillis())
            refreshPairedDevicesState()
            return@withLock true
        }
        if (!_state.value.requireApproval) {
            val autoDevice = OxyPairedDevice(deviceId = deviceId, deviceName = deviceName, ipAddress = ipAddress)
            approvedDevices[deviceId] = autoDevice
            refreshPairedDevicesState()
            return@withLock true
        }
        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<Boolean>()
        pendingApprovals[reqId] = deferred
        _state.update {
            it.copy(
                pendingRequest = OxyPendingPairRequest(
                    requestId = reqId,
                    deviceId = deviceId,
                    deviceName = deviceName,
                    ipAddress = ipAddress
                )
            )
        }
        val approved = withTimeoutOrNull(PAIR_APPROVAL_TIMEOUT_MS) {
            deferred.await()
        } ?: false
        pendingApprovals.remove(reqId)
        _state.update {
            if (it.pendingRequest?.requestId == reqId) it.copy(pendingRequest = null) else it
        }
        approved
    }

    private suspend fun handleClientSocket(socket: Socket) {
        val socketIp = socket.inetAddress?.hostAddress ?: "unknown"
        val reqStartMs = System.currentTimeMillis()
        socket.use { sock ->
            sock.soTimeout = 15_000
            runCatching { sock.tcpNoDelay = true }
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream(), 8192)
            val req = readHttpRequest(input, output) ?: return
            val remoteIp = resolveClientIp(socketIp, req.headers)
            val path = req.path.substringBefore('?')
            val clientName = req.headers["x-oxy-device-name"].orEmpty().trim().ifBlank { "API Client" }.take(36)

            when {
                req.method == "GET" && (path == "/v1/health" || path == "/health") -> {
                    val cfg = settingsProvider?.invoke() ?: OxySettings()
                    val snap = _state.value
                    val installedCount = installedModelsProvider?.invoke()?.size ?: 0
                    val uptimeSec = if (snap.startedAtMs > 0L) ((System.currentTimeMillis() - snap.startedAtMs) / 1000L).coerceAtLeast(0L) else 0L
                    val json = JSONObject().apply {
                        put("status", "ok")
                        put("serverName", currentDeviceDisplayName())
                        put("model", cfg.localModelDisplayName)
                        put("backend", snap.activeBackend)
                        put("isModelWarm", snap.isModelWarm)
                        put("requireApproval", snap.requireApproval)
                        put("uptimeSec", uptimeSec)
                        put("activeRequests", snap.activeRequests)
                        put("queuedRequests", snap.queuedRequests)
                        put("totalServedRequests", snap.totalServedRequests)
                        put("avgTokensPerSec", snap.avgTokensPerSec.toDouble())
                        put("availableModelsCount", installedCount)
                    }
                    writeJsonResponse(output, 200, "OK", json)
                    appendActivityLog(req.method, path, clientName, remoteIp, 200, System.currentTimeMillis() - reqStartMs)
                }

                req.method == "POST" && path == "/v1/pair" -> {
                    if (isIpRateLimited(remoteIp)) {
                        writeErrorJson(output, 429, "Too many invalid authentication attempts. Wait 60 seconds.")
                        appendActivityLog(req.method, path, clientName, remoteIp, 429, System.currentTimeMillis() - reqStartMs)
                        return
                    }
                    val expectedKey = _state.value.apiKey
                    if (!verifyBearerToken(req.headers["authorization"], expectedKey)) {
                        recordAuthFailure(remoteIp)
                        writeErrorJson(output, 401, "Invalid OXY API key")
                        appendActivityLog(req.method, path, clientName, remoteIp, 401, System.currentTimeMillis() - reqStartMs)
                        return
                    }
                    val bodyJson = runCatching { JSONObject(req.body) }.getOrNull()
                    val deviceId = bodyJson?.optString("deviceId").orEmpty().trim()
                        .ifBlank { req.headers["x-oxy-device-id"].orEmpty().trim() }
                    val deviceName = bodyJson?.optString("deviceName").orEmpty().trim()
                        .ifBlank { "Remote Device" }.take(40)
                    if (deviceId.length < 4 || deviceId.length > 80) {
                        writeErrorJson(output, 400, "Missing or invalid deviceId")
                        appendActivityLog(req.method, path, deviceName, remoteIp, 400, System.currentTimeMillis() - reqStartMs)
                        return
                    }
                    sock.soTimeout = 65_000
                    val approved = requestHostDeviceApproval(
                        deviceId = deviceId,
                        deviceName = deviceName,
                        ipAddress = remoteIp
                    )
                    if (!approved) {
                        writeErrorJson(output, 403, "Sync request denied or timed out on host device")
                        appendActivityLog(req.method, path, deviceName, remoteIp, 403, System.currentTimeMillis() - reqStartMs)
                        return
                    }
                    val cfg = settingsProvider?.invoke() ?: OxySettings()
                    val okJson = JSONObject().apply {
                        put("approved", true)
                        put("serverName", currentDeviceDisplayName())
                        put("model", cfg.localModelDisplayName)
                        put("backend", _state.value.activeBackend)
                        put("deviceId", deviceId)
                    }
                    writeJsonResponse(output, 200, "OK", okJson)
                    appendActivityLog(req.method, path, deviceName, remoteIp, 200, System.currentTimeMillis() - reqStartMs)
                }

                req.method == "GET" && path == "/v1/status" -> {
                    val authedDeviceId = authorizeDeviceRequest(req, remoteIp, output, reqStartMs) ?: return
                    val cfg = settingsProvider?.invoke() ?: OxySettings()
                    val snap = _state.value
                    val uptimeSec = if (snap.startedAtMs > 0L) ((System.currentTimeMillis() - snap.startedAtMs) / 1000L).coerceAtLeast(0L) else 0L
                    val statusJson = JSONObject().apply {
                        put("status", "ok")
                        put("serverName", currentDeviceDisplayName())
                        put("activeModel", cfg.localModelDisplayName)
                        put("backend", snap.activeBackend)
                        put("isModelWarm", snap.isModelWarm)
                        put("uptimeSec", uptimeSec)
                        put("activeRequests", snap.activeRequests)
                        put("queuedRequests", snap.queuedRequests)
                        put("totalServedRequests", snap.totalServedRequests)
                        put("totalTokensServed", snap.totalTokensServed)
                        put("avgTokensPerSec", snap.avgTokensPerSec.toDouble())
                        put("pairedDevicesCount", snap.pairedDevices.size)
                    }
                    writeJsonResponse(output, 200, "OK", statusJson)
                    val devLabel = approvedDevices[authedDeviceId]?.deviceName ?: clientName
                    appendActivityLog(req.method, path, devLabel, remoteIp, 200, System.currentTimeMillis() - reqStartMs)
                }

                req.method == "GET" && path == "/v1/models" -> {
                    val authedDeviceId = authorizeDeviceRequest(req, remoteIp, output, reqStartMs) ?: return
                    val cfg = settingsProvider?.invoke() ?: OxySettings()
                    val installed = installedModelsProvider?.invoke().orEmpty()
                    val dataArr = JSONArray()
                    if (installed.isNotEmpty()) {
                        installed.forEach { m ->
                            val isActive = m.absolutePath == cfg.onDeviceModelPath
                            val badge = com.example.data.model.OxyOpenSourceModelSpec.curatedDownloadableModels
                                .firstOrNull { it.fileName.equals(m.fileName, ignoreCase = true) }
                                ?.shortBadge ?: m.fileName.substringBeforeLast('.').take(26)
                            dataArr.put(
                                JSONObject().apply {
                                    put("id", badge)
                                    put("file_name", m.fileName)
                                    put("size_mb", (m.sizeBytes / (1024L * 1024L)).coerceAtLeast(1L))
                                    put("active", isActive)
                                    put("object", "model")
                                    put("owned_by", "oxy-local")
                                }
                            )
                        }
                    } else {
                        dataArr.put(
                            JSONObject().apply {
                                put("id", cfg.localModelDisplayName)
                                put("file_name", cfg.onDeviceModelPath.substringAfterLast('/'))
                                put("size_mb", 0)
                                put("active", true)
                                put("object", "model")
                                put("owned_by", "oxy-local")
                            }
                        )
                    }
                    val resp = JSONObject().apply {
                        put("object", "list")
                        put("active_model", cfg.localModelDisplayName)
                        put("data", dataArr)
                    }
                    writeJsonResponse(output, 200, "OK", resp)
                    val devLabel = approvedDevices[authedDeviceId]?.deviceName ?: clientName
                    appendActivityLog(req.method, path, devLabel, remoteIp, 200, System.currentTimeMillis() - reqStartMs)
                }

                req.method == "POST" && path == "/v1/models/select" -> {
                    val authedDeviceId = authorizeDeviceRequest(req, remoteIp, output, reqStartMs) ?: return
                    val devLabel = approvedDevices[authedDeviceId]?.deviceName ?: clientName
                    val bodyJson = runCatching { JSONObject(req.body) }.getOrNull()
                    val requestedFileName = bodyJson?.optString("file_name").orEmpty().trim()
                        .ifBlank { bodyJson?.optString("model").orEmpty().trim() }
                    val installed = installedModelsProvider?.invoke().orEmpty()
                    val matched = installed.firstOrNull {
                        it.fileName.equals(requestedFileName, ignoreCase = true) ||
                            it.fileName.substringBeforeLast('.').equals(requestedFileName, ignoreCase = true)
                    }
                    if (matched == null) {
                        writeErrorJson(output, 404, "Requested model is not installed on host device")
                        appendActivityLog(req.method, path, devLabel, remoteIp, 404, System.currentTimeMillis() - reqStartMs)
                        return
                    }
                    val switched = onSwitchHostModel?.invoke(matched) == true
                    if (!switched) {
                        writeErrorJson(output, 500, "Could not switch host model")
                        appendActivityLog(req.method, path, devLabel, remoteIp, 500, System.currentTimeMillis() - reqStartMs)
                        return
                    }
                    val updatedCfg = settingsProvider?.invoke() ?: OxySettings()
                    val resp = JSONObject().apply {
                        put("switched", true)
                        put("model", updatedCfg.localModelDisplayName)
                        put("file_name", matched.fileName)
                    }
                    writeJsonResponse(output, 200, "OK", resp)
                    appendActivityLog(req.method, path, devLabel, remoteIp, 200, System.currentTimeMillis() - reqStartMs)
                }

                req.method == "POST" && path == "/v1/chat/completions" -> {
                    val authedDeviceId = authorizeDeviceRequest(req, remoteIp, output, reqStartMs) ?: return
                    handleChatCompletions(req.body, output, sock, authedDeviceId, clientName, remoteIp, reqStartMs)
                }

                else -> {
                    writeErrorJson(output, 404, "Endpoint not found")
                    appendActivityLog(req.method, path, clientName, remoteIp, 404, System.currentTimeMillis() - reqStartMs)
                }
            }
        }
    }

    /**
     * Verifies Bearer token (with per-IP rate limiting) and interactive device approval.
     * Returns the authenticated device ID on success, or null after writing the HTTP error.
     */
    private suspend fun authorizeDeviceRequest(
        req: ParsedHttpRequest,
        remoteIp: String,
        output: OutputStream,
        reqStartMs: Long
    ): String? {
        val path = req.path.substringBefore('?')
        val deviceName = req.headers["x-oxy-device-name"].orEmpty().trim().ifBlank { "External API Client" }.take(40)
        if (isIpRateLimited(remoteIp)) {
            writeErrorJson(output, 429, "Too many failed auth attempts. Wait 60 seconds.")
            appendActivityLog(req.method, path, deviceName, remoteIp, 429, System.currentTimeMillis() - reqStartMs)
            return null
        }
        val expectedKey = _state.value.apiKey
        if (!verifyBearerToken(req.headers["authorization"], expectedKey)) {
            recordAuthFailure(remoteIp)
            writeErrorJson(output, 401, "Invalid OXY API key")
            appendActivityLog(req.method, path, deviceName, remoteIp, 401, System.currentTimeMillis() - reqStartMs)
            return null
        }
        val deviceId = req.headers["x-oxy-device-id"].orEmpty().trim()
        if (_state.value.requireApproval) {
            if (deviceId.isBlank()) {
                writeErrorJson(output, 403, "Device pairing approval required. Pair from the OXY API tab first.")
                appendActivityLog(req.method, path, deviceName, remoteIp, 403, System.currentTimeMillis() - reqStartMs)
                return null
            }
            val existing = approvedDevices[deviceId]
            if (existing == null) {
                val approved = requestHostDeviceApproval(deviceId, deviceName, remoteIp)
                if (!approved) {
                    writeErrorJson(output, 403, "Device not approved on host device.")
                    appendActivityLog(req.method, path, deviceName, remoteIp, 403, System.currentTimeMillis() - reqStartMs)
                    return null
                }
            } else {
                approvedDevices[deviceId] = existing.copy(ipAddress = remoteIp, lastSeenMs = System.currentTimeMillis())
                refreshPairedDevicesState()
            }
        }
        return deviceId.ifBlank { "external_$remoteIp" }
    }

    private suspend fun handleChatCompletions(
        body: String,
        output: OutputStream,
        socket: Socket,
        deviceId: String,
        fallbackDeviceName: String,
        remoteIp: String,
        reqStartMs: Long
    ) {
        val devLabel = approvedDevices[deviceId]?.deviceName ?: fallbackDeviceName
        val bodyJson = runCatching { JSONObject(body) }.getOrNull()
        if (bodyJson == null) {
            writeErrorJson(output, 400, "Invalid JSON payload")
            appendActivityLog("POST", "/v1/chat/completions", devLabel, remoteIp, 400, System.currentTimeMillis() - reqStartMs)
            return
        }
        val messagesArr = bodyJson.optJSONArray("messages")
        if (messagesArr == null || messagesArr.length() == 0) {
            writeErrorJson(output, 400, "messages array is required")
            appendActivityLog("POST", "/v1/chat/completions", devLabel, remoteIp, 400, System.currentTimeMillis() - reqStartMs)
            return
        }
        val history = mutableListOf<ChatMessage>()
        val customSystemParts = mutableListOf<String>()
        var latestUserPrompt = ""
        for (i in 0 until messagesArr.length()) {
            val item = messagesArr.optJSONObject(i) ?: continue
            val role = item.optString("role", "user").lowercase()
            val content = item.optString("content", "").trim()
            if (content.isBlank()) continue
            when (role) {
                "system" -> customSystemParts.add(content.take(4000))
                "user" -> {
                    if (latestUserPrompt.isNotBlank()) {
                        history.add(ChatMessage(id = "h_$i", role = "user", content = latestUserPrompt))
                    }
                    latestUserPrompt = content
                }
                "assistant" -> history.add(ChatMessage(id = "h_$i", role = "assistant", content = content))
            }
        }
        if (latestUserPrompt.isBlank()) {
            writeErrorJson(output, 400, "No user prompt found in messages")
            appendActivityLog("POST", "/v1/chat/completions", devLabel, remoteIp, 400, System.currentTimeMillis() - reqStartMs)
            return
        }

        val streamRequested = bodyJson.optBoolean("stream", true)
        val deepThink = bodyJson.optBoolean("deep_think", false)
        val toolModeName = bodyJson.optString("tool_mode", OxyToolMode.AUTO.name)
        val toolContext = bodyJson.optString("tool_context", "")
        val projectContext = bodyJson.optString("project_context", "").takeIf { it.isNotBlank() }
        val customTemp = if (bodyJson.has("temperature") && !bodyJson.isNull("temperature")) {
            bodyJson.optDouble("temperature", -1.0).toFloat().takeIf { it in 0.0f..1.5f }
        } else null
        val customMaxTokens = if (bodyJson.has("max_tokens") && !bodyJson.isNull("max_tokens")) {
            bodyJson.optInt("max_tokens", -1).takeIf { it in 64..65536 }
        } else null

        val ctx = hostAppContext
        val rawCfg = settingsProvider?.invoke() ?: OxySettings()
        // Never allow the host server to loop back to a remote server!
        val hostSettings = rawCfg.copy(
            remoteApiEnabled = false,
            temperature = customTemp ?: rawCfg.temperature,
            maxTokens = customMaxTokens ?: rawCfg.maxTokens
        )
        if (ctx == null || hostSettings.onDeviceModelPath.isBlank()) {
            writeErrorJson(output, 503, "Host device has no active offline model selected.")
            appendActivityLog("POST", "/v1/chat/completions", devLabel, remoteIp, 503, System.currentTimeMillis() - reqStartMs)
            return
        }

        val runner = OxyBackgroundTaskRuntime.getOrCreateRunner(ctx)
        if (!runner.isModelFileReady(hostSettings.onDeviceModelPath)) {
            writeErrorJson(output, 503, "Host device model file is missing or not ready.")
            appendActivityLog("POST", "/v1/chat/completions", devLabel, remoteIp, 503, System.currentTimeMillis() - reqStartMs)
            return
        }

        val effectivePersona = if (customSystemParts.isNotEmpty()) {
            OxyBuiltInDefaults.builtInPersonas.first().copy(
                id = "api_custom_persona",
                systemPrompt = customSystemParts.joinToString("\n").take(6000)
            )
        } else {
            OxyBuiltInDefaults.builtInPersonas.first()
        }

        socket.soTimeout = 180_000
        _state.update { it.copy(queuedRequests = it.queuedRequests + 1) }

        val engine = OxyAiEngine(onDeviceRunner = runner)
        val completionId = "chatcmpl-${UUID.randomUUID().toString().take(12)}"
        val modelLabel = hostSettings.localModelDisplayName
        var finalStatus = 200
        var servedTps = 0f

        inferenceQueueMutex.withLock {
            _state.update {
                it.copy(
                    queuedRequests = (it.queuedRequests - 1).coerceAtLeast(0),
                    activeRequests = it.activeRequests + 1
                )
            }
            OxyBackgroundTaskRuntime.updateTaskProgress(
                context = ctx,
                title = "OXY API Server grinding for $devLabel…",
                detail = "Running $modelLabel on ${_state.value.endpointUrl}",
                force = true
            )

            try {
                if (streamRequested) {
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: text/event-stream; charset=utf-8\r\n")
                        append("Cache-Control: no-cache, no-transform\r\n")
                        append("X-Accel-Buffering: no\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    output.write(headers.toByteArray(StandardCharsets.UTF_8))
                    output.flush()

                    var lastSentFull = ""
                    var latestTps = 0f
                    var streamBroken = false
                    val sseChannel = Channel<SseDeltaFrame>(capacity = Channel.UNLIMITED)

                    val outcome = coroutineScope {
                        // Dedicated async SSE writer so WAN/Cloudflare Tunnel I/O never blocks
                        // the on-device LLM inference thread or drops tokens/sec.
                        val writerJob = launch(Dispatchers.IO) {
                            while (true) {
                                val first = sseChannel.receiveCatching().getOrNull() ?: break
                                if (streamBroken) continue

                                var batchDelta = StringBuilder()
                                var batchRewrite: String? = null
                                var batchTps = first.tps

                                fun mergeFrame(frame: SseDeltaFrame) {
                                    if (frame.fullRewrite != null) {
                                        batchRewrite = frame.fullRewrite
                                        batchDelta = StringBuilder()
                                    } else if (batchRewrite != null) {
                                        batchRewrite = batchRewrite + frame.delta
                                    } else {
                                        batchDelta.append(frame.delta)
                                    }
                                    if (frame.tps > 0f) batchTps = frame.tps
                                }

                                mergeFrame(first)
                                // Coalesce any burst of tokens already queued to cut HTTP/2 frame overhead.
                                while (true) {
                                    val next = sseChannel.tryReceive().getOrNull() ?: break
                                    mergeFrame(next)
                                }

                                val deltaStr = batchDelta.toString()
                                if (deltaStr.isEmpty() && batchRewrite == null) continue

                                val chunkJsonStr = buildSseChunkJsonString(
                                    completionId = completionId,
                                    modelLabel = modelLabel,
                                    delta = deltaStr,
                                    fullRewrite = batchRewrite,
                                    tps = batchTps
                                )
                                try {
                                    val sseLine = "data: $chunkJsonStr\n\n"
                                    output.write(sseLine.toByteArray(StandardCharsets.UTF_8))
                                    output.flush()
                                } catch (_: Throwable) {
                                    streamBroken = true
                                }
                            }
                        }

                        try {
                            engine.generateReplyStream(
                                userPrompt = latestUserPrompt,
                                toolMode = OxyToolMode.safeValueOf(toolModeName),
                                toolContext = toolContext,
                                persona = effectivePersona,
                                activeMemories = emptyList(),
                                recentHistory = history,
                                settings = hostSettings,
                                deepThinkEnabled = deepThink,
                                activeProjectContext = projectContext,
                                onStatsUpdate = { tps, _ -> latestTps = tps },
                                onTokenDelta = { accumulated ->
                                    if (accumulated != lastSentFull && !streamBroken) {
                                        val isAppend = accumulated.startsWith(lastSentFull)
                                        val deltaPiece = if (isAppend) {
                                            accumulated.substring(lastSentFull.length)
                                        } else {
                                            ""
                                        }
                                        val fullRewrite = if (isAppend) null else accumulated
                                        lastSentFull = accumulated
                                        sseChannel.trySend(
                                            SseDeltaFrame(
                                                delta = deltaPiece,
                                                fullRewrite = fullRewrite,
                                                tps = latestTps
                                            )
                                        )
                                    }
                                }
                            )
                        } finally {
                            sseChannel.close()
                            writerJob.join()
                        }
                    }

                    servedTps = outcome.tokensPerSec
                    if (!streamBroken) {
                        val finalEvent = JSONObject().apply {
                            put("id", completionId)
                            put("object", "chat.completion.chunk")
                            put("model", modelLabel)
                            put("oxy_final_text", outcome.fullText)
                            put("oxy_tps", outcome.tokensPerSec.toDouble())
                            put("oxy_input_tokens", outcome.inputTokens)
                            put("oxy_output_tokens", outcome.outputTokens)
                            put("oxy_was_truncated", outcome.wasTruncated)
                            put("oxy_engine_label", outcome.engineUsedLabel)
                            put(
                                "choices",
                                JSONArray().put(
                                    JSONObject().apply {
                                        put("index", 0)
                                        put("delta", JSONObject())
                                        put("finish_reason", "stop")
                                    }
                                )
                            )
                        }
                        output.write("data: $finalEvent\n\ndata: [DONE]\n\n".toByteArray(StandardCharsets.UTF_8))
                        output.flush()
                    }
                    recordServedStats(deviceId, outcome.tokensPerSec, outcome.inputTokens + outcome.outputTokens, runner.currentBackendLabel)
                } else {
                    val outcome = engine.generateReplyStream(
                        userPrompt = latestUserPrompt,
                        toolMode = OxyToolMode.safeValueOf(toolModeName),
                        toolContext = toolContext,
                        persona = effectivePersona,
                        activeMemories = emptyList(),
                        recentHistory = history,
                        settings = hostSettings,
                        deepThinkEnabled = deepThink,
                        activeProjectContext = projectContext,
                        onTokenDelta = {}
                    )
                    servedTps = outcome.tokensPerSec
                    val resp = JSONObject().apply {
                        put("id", completionId)
                        put("object", "chat.completion")
                        put("model", modelLabel)
                        put(
                            "choices",
                            JSONArray().put(
                                JSONObject().apply {
                                    put("index", 0)
                                    put(
                                        "message",
                                        JSONObject()
                                            .put("role", "assistant")
                                            .put("content", outcome.fullText)
                                    )
                                    put("finish_reason", "stop")
                                }
                            )
                        )
                        put(
                            "usage",
                            JSONObject()
                                .put("prompt_tokens", outcome.inputTokens)
                                .put("completion_tokens", outcome.outputTokens)
                                .put("total_tokens", outcome.inputTokens + outcome.outputTokens)
                        )
                    }
                    writeJsonResponse(output, 200, "OK", resp)
                    recordServedStats(deviceId, outcome.tokensPerSec, outcome.inputTokens + outcome.outputTokens, runner.currentBackendLabel)
                }
            } catch (t: Throwable) {
                finalStatus = 500
                Log.w(API_SERVER_TAG, "API completion error: ${t.message}")
                runCatching {
                    val errMsg = t.localizedMessage ?: "Host generation failed"
                    if (streamRequested) {
                        val errJson = JSONObject().put("error", errMsg).toString()
                        output.write("data: $errJson\n\ndata: [DONE]\n\n".toByteArray(StandardCharsets.UTF_8))
                        output.flush()
                    } else {
                        writeErrorJson(output, 500, errMsg)
                    }
                }
            } finally {
                _state.update {
                    it.copy(
                        activeRequests = (it.activeRequests - 1).coerceAtLeast(0),
                        isModelWarm = runner.isEngineWarm,
                        activeBackend = runner.currentBackendLabel
                    )
                }
                appendActivityLog(
                    method = "POST",
                    path = "/v1/chat/completions",
                    deviceName = devLabel,
                    ipAddress = remoteIp,
                    statusCode = finalStatus,
                    latencyMs = System.currentTimeMillis() - reqStartMs,
                    tokensPerSec = servedTps
                )
                val snap = _state.value
                val tpsLabel = if (snap.avgTokensPerSec > 0f) {
                    String.format(Locale.US, " • %.1f tok/s", snap.avgTokensPerSec)
                } else ""
                OxyBackgroundTaskRuntime.updateTaskProgress(
                    context = ctx,
                    title = "OXY API Server active",
                    detail = "${snap.endpointUrl} • ${snap.totalServedRequests} served$tpsLabel",
                    force = true
                )
            }
        }
    }

    private fun recordServedStats(
        deviceId: String,
        tps: Float,
        tokensDelta: Int,
        backend: String
    ) {
        approvedDevices[deviceId]?.let { existing ->
            approvedDevices[deviceId] = existing.copy(
                lastSeenMs = System.currentTimeMillis(),
                requestCount = existing.requestCount + 1
            )
            refreshPairedDevicesState()
        }
        _state.update { cur ->
            val nextCount = cur.totalServedRequests + 1
            val nextAvg = when {
                tps <= 0f -> cur.avgTokensPerSec
                cur.avgTokensPerSec <= 0f -> tps
                else -> (cur.avgTokensPerSec * 0.7f) + (tps * 0.3f)
            }
            cur.copy(
                totalServedRequests = nextCount,
                totalTokensServed = cur.totalTokensServed + tokensDelta.coerceAtLeast(0),
                avgTokensPerSec = nextAvg,
                activeBackend = backend
            )
        }
    }

    private data class SseDeltaFrame(
        val delta: String,
        val fullRewrite: String?,
        val tps: Float
    )

    internal fun buildSseChunkJsonString(
        completionId: String,
        modelLabel: String,
        delta: String,
        fullRewrite: String?,
        tps: Float
    ): String {
        return buildString(128 + delta.length + (fullRewrite?.length ?: 0)) {
            append("{\"id\":\"").append(escapeJsonString(completionId))
            append("\",\"object\":\"chat.completion.chunk\",\"model\":\"")
            append(escapeJsonString(modelLabel)).append('"')
            if (fullRewrite != null) {
                append(",\"oxy_accumulated\":\"").append(escapeJsonString(fullRewrite)).append('"')
            }
            if (tps > 0f) {
                append(",\"oxy_tps\":").append(String.format(Locale.US, "%.2f", tps))
            }
            append(",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"")
            append(escapeJsonString(delta))
            append("\"},\"finish_reason\":null}]}")
        }
    }

    private data class ParsedHttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String
    )

    private fun readHttpRequest(
        input: BufferedInputStream,
        output: OutputStream? = null
    ): ParsedHttpRequest? {
        val requestLine = readAsciiLine(input) ?: return null
        val parts = requestLine.trim().split(" ")
        if (parts.size < 2) return null
        val method = parts[0].uppercase()
        val path = parts[1]

        val headers = mutableMapOf<String, String>()
        var headerCount = 0
        while (headerCount < MAX_HEADERS) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[key] = value
                headerCount++
            }
        }

        if (output != null && headers["expect"]?.equals("100-continue", ignoreCase = true) == true) {
            runCatching {
                output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                output.flush()
            }
        }

        val isChunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_REQUEST_BODY_BYTES) ?: 0
        val body = when {
            isChunked -> readChunkedBody(input, MAX_REQUEST_BODY_BYTES)
            contentLength > 0 -> {
                val buf = ByteArray(contentLength)
                var offset = 0
                while (offset < contentLength) {
                    val read = input.read(buf, offset, contentLength - offset)
                    if (read <= 0) break
                    offset += read
                }
                String(buf, 0, offset, StandardCharsets.UTF_8)
            }
            else -> ""
        }
        return ParsedHttpRequest(method = method, path = path, headers = headers, body = body)
    }

    internal fun readChunkedBody(
        input: BufferedInputStream,
        maxBytes: Int = MAX_REQUEST_BODY_BYTES
    ): String {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val sizeLine = readAsciiLine(input) ?: break
            val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (chunkSize <= 0) {
                // Consume trailing headers/blank line after 0-byte terminal chunk
                while (true) {
                    val trailer = readAsciiLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            var remaining = chunkSize
            while (remaining > 0) {
                val toRead = minOf(remaining, buf.size)
                val read = input.read(buf, 0, toRead)
                if (read <= 0) return baos.toString(StandardCharsets.UTF_8.name())
                val allowed = (maxBytes - baos.size()).coerceAtLeast(0)
                if (allowed > 0) {
                    baos.write(buf, 0, minOf(read, allowed))
                }
                remaining -= read
            }
            // Consume CRLF terminating this chunk
            readAsciiLine(input)
        }
        return baos.toString(StandardCharsets.UTF_8.name())
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream(128)
        var count = 0
        while (count < 8192) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString(StandardCharsets.UTF_8.name())
            }
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                baos.write(b)
                count++
            }
        }
        return baos.toString(StandardCharsets.UTF_8.name())
    }

    private fun writeJsonResponse(output: OutputStream, statusCode: Int, statusText: String, json: JSONObject) {
        val payload = json.toString().toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${payload.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(StandardCharsets.UTF_8))
        output.write(payload)
        output.flush()
    }

    private fun writeErrorJson(output: OutputStream, statusCode: Int, message: String) {
        val statusText = when (statusCode) {
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            429 -> "Too Many Requests"
            503 -> "Service Unavailable"
            else -> "Internal Server Error"
        }
        writeJsonResponse(output, statusCode, statusText, JSONObject().put("error", message))
    }

    private const val BG_API_SERVER_TASK_ID = "oxy_api_server"
}
