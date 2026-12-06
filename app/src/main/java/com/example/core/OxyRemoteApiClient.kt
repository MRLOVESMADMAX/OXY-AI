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

    suspend fun pingServer(baseUrl: String): OxyServerPingResult = withContext(Dispatchers.IO) {
        val normalizedUrl = OxyApiServerRuntime.normalizeBaseUrl(baseUrl)
        if (!OxyApiServerRuntime.isValidServerUrl(normalizedUrl)) {
            return@withContext OxyServerPingResult(
                online = false,
                errorMessage = "Invalid server URL."
            )
        }
        val startMs = System.currentTimeMillis()
        val conn = (URL("$normalizedUrl/v1/health").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 5_000
        }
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
            OxyServerPingResult(
                online = false,
                errorMessage = t.localizedMessage ?: "Host unreachable on Wi-Fi/LAN"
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
        val conn = (URL("$normalizedUrl/v1/models").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6_000
            readTimeout = 10_000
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
        val conn = (URL("$normalizedUrl/v1/models/select").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6_000
            readTimeout = 20_000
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
                message = "Enter a valid server URL like http://192.168.1.42:8787"
            )
        }
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return@withContext OxyPairHandshakeResult(
                approved = false,
                message = "Enter the OXY API key shown on your host device."
            )
        }

        val conn = (URL("$normalizedUrl/v1/pair").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 65_000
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
            OxyPairHandshakeResult(
                approved = false,
                message = t.localizedMessage ?: "Could not reach OXY API Server. Ensure both devices are on the same Wi-Fi/hotspot."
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
        recentHistory.takeLast(6).forEach { msg ->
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
            if (toolContext.isNotBlank()) put("tool_context", toolContext.take(4000))
            if (!activeProjectContext.isNullOrBlank()) put("project_context", activeProjectContext.take(5000))
        }

        val conn = (URL("$normalizedUrl/v1/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 180_000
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

            BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val dataStr = line.substring(5).trim()
                    if (dataStr == "[DONE]") break
                    if (dataStr.isEmpty()) continue

                    val chunk = runCatching { JSONObject(dataStr) }.getOrNull() ?: continue
                    val modelStr = chunk.optString("model", "").trim()
                    if (modelStr.isNotBlank()) remoteModelName = modelStr
                    val tps = chunk.optDouble("oxy_tps", -1.0)
                    if (tps > 0.0) latestTps = tps.toFloat()

                    val finalText = chunk.optString("oxy_final_text", "")
                    if (finalText.isNotEmpty()) {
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

                    val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    if (accumulated.isNotEmpty()) {
                        val estTps = if (latestTps > 0f) latestTps else ((accumulated.length / 3.4f) / (elapsed / 1000f))
                        onStatsUpdate(estTps, elapsed)
                        onTokenDelta(accumulated.toString())
                    }
                }
            }

            val finalAnswer = (finalTextOverride ?: accumulated.toString()).trim()
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val secStr = String.format(Locale.US, "%.1fs", elapsed / 1000f)
            val resolvedOut = if (outputTokens > 0) outputTokens else (finalAnswer.length / 3.4f).toInt().coerceAtLeast(1)
            val resolvedIn = if (inputTokens > 0) inputTokens else (userPrompt.length / 3.4f).toInt().coerceAtLeast(1)
            val finalTps = if (latestTps > 0f) latestTps else (resolvedOut / (elapsed / 1000f)).coerceIn(0f, 999f)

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
