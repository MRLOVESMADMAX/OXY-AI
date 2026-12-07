package com.example.core

import com.example.agent.GenerationOutcome
import com.example.data.model.ChatMessage
import com.example.data.model.OxyToolMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

data class OxyPairHandshakeResult(
    val approved: Boolean,
    val serverName: String = "",
    val modelName: String = "",
    val backend: String = "",
    val message: String = ""
)

data class OxyServerPingResult(
    val online: Boolean,
    val latencyMs: Long = 0L,
    val serverName: String = "",
    val modelName: String = "",
    val backend: String = "",
    val isModelWarm: Boolean = false,
    val avgTokensPerSec: Float = 0f,
    val availableModelsCount: Int = 0,
    val errorMessage: String? = null
)

data class OxyRemoteModelInfo(
    val id: String,
    val fileName: String,
    val sizeMb: Long = 0L,
    val isActive: Boolean = false
)

/**
 * Client for connecting a primary device to another device running OXY API Server over Wi-Fi/LAN.
 * Supports 1-tap pairing, health/latency diagnostics, remote host model switching, and real-time
 * SSE token streaming while the host runs the heavy offline LLM.
 */
object OxyRemoteApiClient {

    private const val CLIENT_USER_AGENT = "OXY-Android-Client/4.8"

    private fun openHttpConnection(
        endpointUrl: String,
        method: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): HttpURLConnection {
        return (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            // Never silently follow redirects so Authorization headers cannot leak across hosts.
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", CLIENT_USER_AGENT)
        }
    }

    suspend fun pingServer(baseUrl: String): OxyServerPingResult = withContext(Dispatchers.IO) {
        val normalizedUrl = OxyApiServerRuntime.normalizeBaseUrl(baseUrl)
        if (!OxyApiServerRuntime.isValidServerUrl(normalizedUrl)) {
            return@withContext OxyServerPingResult(
                online = false,
                errorMessage = "Invalid server URL."
            )
        }
        val startMs = System.currentTimeMillis()
        val conn = openHttpConnection(
            endpointUrl = "$normalizedUrl/v1/health",
            method = "GET",
            connectTimeoutMs = 8_000,
            readTimeoutMs = 10_000
        )
        try {
            val code = conn.responseCode
            val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (code in 200..299 && json != null) {
                OxyServerPingResult(
                    online = true,
                    latencyMs = latency,
                    serverName = json.optString("serverName", "OXY Server"),
                    modelName = json.optString("model", "Offline Model"),
                    backend = json.optString("backend", "CPU"),
                    isModelWarm = json.optBoolean("isModelWarm", false),
                    avgTokensPerSec = json.optDouble("avgTokensPerSec", 0.0).toFloat(),
                    availableModelsCount = json.optInt("availableModelsCount", 0)
                )
            } else {
                OxyServerPingResult(
                    online = false,
                    latencyMs = latency,
                    errorMessage = "Server returned HTTP $code"
                )
            }
        } catch (t: Throwable) {
            val fallbackMsg = if (normalizedUrl.startsWith("https://", ignoreCase = true)) {
                "Remote HTTPS endpoint unreachable. Verify Cloudflare Tunnel is active."
            } else {
                "Host unreachable on Wi-Fi/LAN"
            }
            OxyServerPingResult(
                online = false,
                errorMessage = t.localizedMessage ?: fallbackMsg
            )
        } finally {
            conn.disconnect()
        }
    }

    suspend fun fetchRemoteModels(
        baseUrl: String,
        apiKey: String,
        localDeviceId: String,
        localDeviceName: String
    ): Result<List<OxyRemoteModelInfo>> = withContext(Dispatchers.IO) {
        val normalizedUrl = OxyApiServerRuntime.normalizeBaseUrl(baseUrl)
        if (!OxyApiServerRuntime.isValidServerUrl(normalizedUrl)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid server URL"))
        }
        val conn = openHttpConnection(
            endpointUrl = "$normalizedUrl/v1/models",
            method = "GET",
            connectTimeoutMs = 8_000,
            readTimeoutMs = 15_000
        ).apply {
            setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            setRequestProperty("X-Oxy-Device-Id", localDeviceId)
            setRequestProperty("X-Oxy-Device-Name", localDeviceName)
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (code !in 200..299 || json == null) {
                val msg = json?.optString("error").orEmpty().ifBlank { "HTTP $code" }
                return@withContext Result.failure(IllegalStateException(msg))
            }
            val arr = json.optJSONArray("data") ?: JSONArray()
            val models = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val fileName = obj.optString("file_name").trim().ifBlank { id }
                    if (id.isNotBlank()) {
                        add(
                            OxyRemoteModelInfo(
                                id = id,
                                fileName = fileName,
                                sizeMb = obj.optLong("size_mb", 0L),
                                isActive = obj.optBoolean("active", false)
                            )
                        )
                    }
                }
            }
            Result.success(models)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun selectRemoteModel(
        baseUrl: String,
        apiKey: String,
        localDeviceId: String,
        localDeviceName: String,
        fileName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val normalizedUrl = OxyApiServerRuntime.normalizeBaseUrl(baseUrl)
        if (!OxyApiServerRuntime.isValidServerUrl(normalizedUrl)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid server URL"))
        }
        val conn = openHttpConnection(
            endpointUrl = "$normalizedUrl/v1/models/select",
            method = "POST",
            connectTimeoutMs = 8_000,
            readTimeoutMs = 25_000
        ).apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            setRequestProperty("X-Oxy-Device-Id", localDeviceId)
            setRequestProperty("X-Oxy-Device-Name", localDeviceName)
        }
        try {
            val payload = JSONObject().put("file_name", fileName).toString().toByteArray(StandardCharsets.UTF_8)
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (code in 200..299 && json?.optBoolean("switched", false) == true) {
                Result.success(json.optString("model", fileName))
            } else {
                val msg = json?.optString("error").orEmpty().ifBlank { "Switch failed (HTTP $code)" }
                Result.failure(IllegalStateException(msg))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun requestPairing(
        baseUrl: String,
        apiKey: String,
        localDeviceId: String,
        localDeviceName: String
    ): OxyPairHandshakeResult = withContext(Dispatchers.IO) {
        val normalizedUrl = OxyApiServerRuntime.normalizeBaseUrl(baseUrl)
        if (!OxyApiServerRuntime.isValidServerUrl(normalizedUrl)) {
            return@withContext OxyPairHandshakeResult(
                approved = false,
                message = "Enter a valid HTTPS tunnel URL (e.g. https://your-tunnel.trycloudflare.com) or LAN URL (e.g. http://192.168.1.42:8000)"
            )
        }
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return@withContext OxyPairHandshakeResult(
                approved = false,
                message = "Enter the OXY API key shown on your host device."
            )
        }

        val conn = openHttpConnection(
            endpointUrl = "$normalizedUrl/v1/pair",
            method = "POST",
            connectTimeoutMs = 10_000,
            readTimeoutMs = 65_000
        ).apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $cleanKey")
            setRequestProperty("X-Oxy-Device-Id", localDeviceId)
            setRequestProperty("X-Oxy-Device-Name", localDeviceName)
        }

        try {
            val payload = JSONObject().apply {
                put("deviceId", localDeviceId)
                put("deviceName", localDeviceName)
            }.toString().toByteArray(StandardCharsets.UTF_8)
            conn.outputStream.use { it.write(payload) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()

            if (code in 200..299 && json?.optBoolean("approved", false) == true) {
                OxyPairHandshakeResult(
                    approved = true,
                    serverName = json.optString("serverName", "OXY Server"),
                    modelName = json.optString("model", "Offline Model"),
                    backend = json.optString("backend", ""),
                    message = "Connected to ${json.optString("serverName", "OXY Server")}"
                )
            } else {
                val errMsg = json?.optString("error").orEmpty().ifBlank {
                    when (code) {
                        401 -> "Invalid OXY API key."
                        403 -> "Sync request was denied on the host device."
                        429 -> "Too many failed attempts. Wait 60 seconds and try again."
                        else -> "Server returned HTTP $code"
                    }
                }
                OxyPairHandshakeResult(approved = false, message = errMsg)
            }
        } catch (t: Throwable) {
            val fallbackMsg = if (normalizedUrl.startsWith("https://", ignoreCase = true)) {
                "Could not reach remote HTTPS endpoint. Verify Cloudflare Tunnel is running in Termux."
            } else {
                "Could not reach OXY API Server. Ensure both devices are on the same Wi-Fi/hotspot."
            }
            OxyPairHandshakeResult(
                approved = false,
                message = t.localizedMessage ?: fallbackMsg
            )
        } finally {
            conn.disconnect()
        }
    }

    suspend fun streamRemoteChat(
        baseUrl: String,
        apiKey: String,
        localDeviceId: String,
        localDeviceName: String,
        userPrompt: String,
        recentHistory: List<ChatMessage>,
        toolMode: OxyToolMode,
        toolContext: String,
        deepThinkEnabled: Boolean,
        activeProjectContext: String?,
        turnId: String,
        onStatsUpdate: suspend (tokensPerSec: Float, elapsedMs: Long) -> Unit,
        onTokenDelta: suspend (accumulatedText: String) -> Unit
    ): GenerationOutcome = withContext(Dispatchers.IO) {
        val normalizedUrl = OxyApiServerRuntime.normalizeBaseUrl(baseUrl)
        if (!OxyApiServerRuntime.isValidServerUrl(normalizedUrl)) {
            throw IllegalStateException("Invalid remote OXY server URL. Check the OXY API tab.")
        }

        val startMs = System.currentTimeMillis()
        val messagesArr = JSONArray()
        recentHistory.takeLast(20).forEach { msg ->
            val content = (msg.activeBranch()?.content ?: msg.content).trim()
            if (content.isNotBlank()) {
                messagesArr.put(
                    JSONObject()
                        .put("role", if (msg.role == "assistant") "assistant" else "user")
                        .put("content", content)
                )
            }
        }
        messagesArr.put(
            JSONObject()
                .put("role", "user")
                .put("content", userPrompt)
        )

        val requestJson = JSONObject().apply {
            put("stream", true)
            put("messages", messagesArr)
            put("deep_think", deepThinkEnabled)
            put("tool_mode", toolMode.name)
            put("max_tokens", 65536)
            if (toolContext.isNotBlank()) put("tool_context", toolContext.take(24000))
            if (!activeProjectContext.isNullOrBlank()) put("project_context", activeProjectContext.take(32000))
        }

        val conn = openHttpConnection(
            endpointUrl = "$normalizedUrl/v1/chat/completions",
            method = "POST",
            connectTimeoutMs = 12_000,
            readTimeoutMs = 180_000
        ).apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            setRequestProperty("X-Oxy-Device-Id", localDeviceId)
            setRequestProperty("X-Oxy-Device-Name", localDeviceName)
        }

        try {
            val payloadBytes = requestJson.toString().toByteArray(StandardCharsets.UTF_8)
            conn.outputStream.use { it.write(payloadBytes) }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                val errMsg = runCatching { JSONObject(errBody).optString("error") }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: "Remote OXY Server error (HTTP $code)"
                throw IllegalStateException(errMsg)
            }

            val accumulated = StringBuilder()
            var finalTextOverride: String? = null
            var remoteModelName = "OXY Server"
            var latestTps = 0f
            var inputTokens = 0
            var outputTokens = 0
            var wasTruncated = false
            var sawStreamTerminator = false
            var lastUiEmitMs = 0L

            BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val dataStr = line.substring(5).trim()
                    if (dataStr == "[DONE]") {
                        sawStreamTerminator = true
                        break
                    }
                    if (dataStr.isEmpty()) continue

                    val chunk = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                    val sseError = chunk.optString("error", "").trim()
                    if (sseError.isNotBlank()) {
                        throw IllegalStateException(sseError)
                    }
                    val modelStr = chunk.optString("model", "").trim()
                    if (modelStr.isNotBlank()) remoteModelName = modelStr
                    val tps = chunk.optDouble("oxy_tps", -1.0)
                    if (tps > 0.0) latestTps = tps.toFloat()

                    val finalText = chunk.optString("oxy_final_text", "")
                    if (finalText.isNotEmpty()) {
                        sawStreamTerminator = true
                        finalTextOverride = finalText
                        inputTokens = chunk.optInt("oxy_input_tokens", inputTokens)
                        outputTokens = chunk.optInt("oxy_output_tokens", outputTokens)
                        wasTruncated = chunk.optBoolean("oxy_was_truncated", false)
                        onTokenDelta(finalText)
                        continue
                    }

                    val fullSnapshot = chunk.optString("oxy_accumulated", "")
                    if (fullSnapshot.isNotEmpty()) {
                        accumulated.setLength(0)
                        accumulated.append(fullSnapshot)
                    } else {
                        val delta = chunk.optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("delta")
                            ?.optString("content", "")
                            .orEmpty()
                        if (delta.isNotEmpty()) {
                            accumulated.append(delta)
                        }
                    }

                    val now = System.currentTimeMillis()
                    if (accumulated.isNotEmpty() && (lastUiEmitMs == 0L || now - lastUiEmitMs >= 55L)) {
                        lastUiEmitMs = now
                        val elapsed = (now - startMs).coerceAtLeast(1L)
                        val estTps = if (latestTps > 0f) latestTps else ((accumulated.length / 3.4f) / (elapsed.coerceAtLeast(250L) / 1000f)).coerceIn(1f, 320f)
                        onStatsUpdate(estTps, elapsed)
                        onTokenDelta(accumulated.toString())
                    }
                }
            }

            if (!sawStreamTerminator && accumulated.isNotEmpty()) {
                wasTruncated = true
            }

            val finalAnswer = (finalTextOverride ?: accumulated.toString()).trim()
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val secStr = String.format(Locale.US, "%.1fs", elapsed / 1000f)
            val resolvedOut = if (outputTokens > 0) outputTokens else (finalAnswer.length / 3.4f).toInt().coerceAtLeast(1)
            val resolvedIn = if (inputTokens > 0) inputTokens else (userPrompt.length / 3.4f).toInt().coerceAtLeast(1)
            val finalTps = if (latestTps > 0f) latestTps else (resolvedOut / (elapsed.coerceAtLeast(250L) / 1000f)).coerceIn(0f, 320f)

            GenerationOutcome(
                fullText = finalAnswer,
                engineUsedLabel = "Remote • $remoteModelName • ${finalTps.toInt().coerceAtLeast(1)} tok/s • $secStr",
                tokensPerSec = finalTps,
                elapsedMs = elapsed,
                wasTruncated = wasTruncated,
                turnId = turnId,
                completedSingleTurn = true,
                inputTokens = resolvedIn,
                outputTokens = resolvedOut
            )
        } finally {
            conn.disconnect()
        }
    }
}
