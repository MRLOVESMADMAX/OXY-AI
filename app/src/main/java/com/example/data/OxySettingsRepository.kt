package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.DailyTokenEntry
import com.example.data.model.LocalAccountProfile
import com.example.data.model.OxyResponseStyle
import com.example.data.model.OxySettings
import com.example.data.model.OxyThemeMode
import com.example.data.model.OxyTokenUsageStats
import com.example.data.model.TokenUsageSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val Context.oxySettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "oxy_agent_settings"
)

class OxySettingsRepository(private val context: Context) {
    private object Keys {
        val ON_DEVICE_MODEL_PATH = stringPreferencesKey("on_device_model_path")
        val TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")
        val AUTO_READ_VOICE_MODE = booleanPreferencesKey("auto_read_voice_mode")
        val ACTIVE_PERSONA_ID = stringPreferencesKey("active_persona_id")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val CONTEXT_LENGTH = intPreferencesKey("context_length")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val DEEP_THINK_ENABLED = booleanPreferencesKey("deep_think_enabled")
        val HAS_COMPLETED_INITIAL_MODEL_PICKER = booleanPreferencesKey("has_completed_initial_model_picker")
        val TURBO_SPEED_MODE = booleanPreferencesKey("turbo_speed_mode")
        val PREFERRED_WEB_UI_THEME_ID = stringPreferencesKey("preferred_web_ui_theme_id")
        val LIFETIME_INPUT_TOKENS = longPreferencesKey("lifetime_input_tokens")
        val LIFETIME_OUTPUT_TOKENS = longPreferencesKey("lifetime_output_tokens")
        val LIFETIME_TURNS = intPreferencesKey("lifetime_turns")
        val DAILY_TOKEN_USAGE_MAP = stringPreferencesKey("daily_token_usage_map")
        val TOKEN_USAGE_OWNER_UID = stringPreferencesKey("token_usage_owner_uid")
        val LOCAL_ACCOUNT_ID = stringPreferencesKey("local_account_id")
        val LOCAL_ACCOUNT_NAME = stringPreferencesKey("local_account_name")
        val LOCAL_ACCOUNT_SIGNED_IN = booleanPreferencesKey("local_account_signed_in")
        val API_SERVER_KEY = stringPreferencesKey("api_server_key")
        val API_SERVER_PORT = intPreferencesKey("api_server_port")
        val API_REQUIRE_APPROVAL = booleanPreferencesKey("api_require_approval")
        val REMOTE_API_ENABLED = booleanPreferencesKey("remote_api_enabled")
        val REMOTE_API_BASE_URL = stringPreferencesKey("remote_api_base_url")
        val REMOTE_API_KEY = stringPreferencesKey("remote_api_key")
        val REMOTE_SERVER_NAME = stringPreferencesKey("remote_server_name")
        val REMOTE_MODEL_NAME = stringPreferencesKey("remote_model_name")
        val LOCAL_DEVICE_ID = stringPreferencesKey("local_device_id")
        val API_PAIRED_DEVICES_JSON = stringPreferencesKey("api_paired_devices_json")
        val API_PUBLIC_ENDPOINT_URL = stringPreferencesKey("api_public_endpoint_url")
        val GEMINI_SIDE_BRAIN_ENABLED = booleanPreferencesKey("gemini_side_brain_enabled")
        val MAX_CONTEXT_MIGRATED_V63 = booleanPreferencesKey("max_context_migrated_v63")
        val RESPONSE_STYLE = stringPreferencesKey("response_style")
    }

    val settingsFlow: Flow<OxySettings> = context.oxySettingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            OxySettings(
                onDeviceModelPath = prefs[Keys.ON_DEVICE_MODEL_PATH] ?: "",
                ttsSpeechRate = prefs[Keys.TTS_SPEECH_RATE] ?: 1.0f,
                autoReadAloudVoiceMode = prefs[Keys.AUTO_READ_VOICE_MODE] ?: true,
                activePersonaId = prefs[Keys.ACTIVE_PERSONA_ID] ?: "builtin_oxy_core",
                themeMode = OxyThemeMode.safeValueOf(prefs[Keys.THEME_MODE]),
                contextLength = (prefs[Keys.CONTEXT_LENGTH] ?: OxySettings.DEFAULT_CONTEXT_LENGTH)
                    .coerceIn(OxySettings.MIN_CONTEXT_LENGTH, OxySettings.MAX_CONTEXT_LENGTH),
                temperature = (prefs[Keys.TEMPERATURE] ?: 0.45f).coerceIn(0.0f, 1.5f),
                maxTokens = (prefs[Keys.MAX_TOKENS] ?: OxySettings.DEFAULT_MAX_OUTPUT_TOKENS)
                    .coerceIn(OxySettings.MIN_OUTPUT_TOKENS, OxySettings.MAX_OUTPUT_TOKENS),
                deepThinkEnabled = prefs[Keys.DEEP_THINK_ENABLED] ?: false,
                hasCompletedInitialModelPicker = prefs[Keys.HAS_COMPLETED_INITIAL_MODEL_PICKER] ?: false,
                turboSpeedMode = prefs[Keys.TURBO_SPEED_MODE] ?: true,
                preferredWebUiThemeId = prefs[Keys.PREFERRED_WEB_UI_THEME_ID] ?: "obsidian_glass",
                apiServerKey = prefs[Keys.API_SERVER_KEY] ?: "",
                apiServerPort = (prefs[Keys.API_SERVER_PORT] ?: OxySettings.DEFAULT_API_PORT).coerceIn(1024, 65535),
                apiRequireApproval = prefs[Keys.API_REQUIRE_APPROVAL] ?: true,
                apiPublicEndpointUrl = prefs[Keys.API_PUBLIC_ENDPOINT_URL] ?: "",
                remoteApiEnabled = prefs[Keys.REMOTE_API_ENABLED] ?: false,
                remoteApiBaseUrl = prefs[Keys.REMOTE_API_BASE_URL] ?: "",
                remoteApiKey = prefs[Keys.REMOTE_API_KEY] ?: "",
                remoteServerName = prefs[Keys.REMOTE_SERVER_NAME] ?: "",
                remoteModelName = prefs[Keys.REMOTE_MODEL_NAME] ?: "",
                localDeviceId = prefs[Keys.LOCAL_DEVICE_ID] ?: "",
                geminiSideBrainEnabled = prefs[Keys.GEMINI_SIDE_BRAIN_ENABLED] ?: true,
                responseStyle = OxyResponseStyle.safeValueOf(prefs[Keys.RESPONSE_STYLE])
            )
        }

    val tokenUsageFlow: Flow<OxyTokenUsageStats> = context.oxySettingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val dailyMap = parseDailyUsageString(prefs[Keys.DAILY_TOKEN_USAGE_MAP].orEmpty())
            val lifetimeIn = (prefs[Keys.LIFETIME_INPUT_TOKENS] ?: 0L).coerceAtLeast(0L)
            val lifetimeOut = (prefs[Keys.LIFETIME_OUTPUT_TOKENS] ?: 0L).coerceAtLeast(0L)
            val lifetimeTurns = (prefs[Keys.LIFETIME_TURNS] ?: 0).coerceAtLeast(0)
            aggregateTokenUsage(
                dailyMap = dailyMap,
                lifetimeInput = lifetimeIn,
                lifetimeOutput = lifetimeOut,
                lifetimeTurns = lifetimeTurns,
                todayDateStr = todayDateKey()
            )
        }

    val localAccountFlow: Flow<LocalAccountProfile> = context.oxySettingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val savedName = prefs[Keys.LOCAL_ACCOUNT_NAME].orEmpty()
            val savedId = prefs[Keys.LOCAL_ACCOUNT_ID].orEmpty()
            val signedIn = prefs[Keys.LOCAL_ACCOUNT_SIGNED_IN] ?: false
            LocalAccountProfile(
                accountId = savedId,
                displayName = savedName,
                isSignedIn = signedIn && savedId.isNotBlank()
            )
        }

    val pairedDevicesJsonFlow: Flow<String> = context.oxySettingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> prefs[Keys.API_PAIRED_DEVICES_JSON].orEmpty() }

    suspend fun readLocalTokenUsageSnapshot(): Pair<String, TokenUsageSnapshot> {
        val prefs = context.oxySettingsDataStore.data
            .catch { exception ->
                if (exception is IOException) {
                    emit(androidx.datastore.preferences.core.emptyPreferences())
                } else {
                    throw exception
                }
            }
            .first()
        val ownerUid = prefs[Keys.TOKEN_USAGE_OWNER_UID].orEmpty()
        val snapshot = TokenUsageSnapshot(
            userId = ownerUid,
            lifetimeInputTokens = (prefs[Keys.LIFETIME_INPUT_TOKENS] ?: 0L).coerceAtLeast(0L),
            lifetimeOutputTokens = (prefs[Keys.LIFETIME_OUTPUT_TOKENS] ?: 0L).coerceAtLeast(0L),
            lifetimeTurns = (prefs[Keys.LIFETIME_TURNS] ?: 0).coerceAtLeast(0).toLong(),
            dailyUsage = prefs[Keys.DAILY_TOKEN_USAGE_MAP].orEmpty()
        )
        return ownerUid to snapshot
    }

    suspend fun applySyncedTokenUsageSnapshot(ownerUid: String, snapshot: TokenUsageSnapshot) {
        val safeIn = snapshot.lifetimeInputTokens.coerceAtLeast(0L)
        val safeOut = snapshot.lifetimeOutputTokens.coerceAtLeast(0L)
        val safeTurns = snapshot.lifetimeTurns.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val cleanDaily = serializeDailyUsageMap(
            parseDailyUsageString(snapshot.dailyUsage),
            todayDateKey()
        )
        context.oxySettingsDataStore.edit { prefs ->
            if (ownerUid.isNotBlank()) {
                prefs[Keys.TOKEN_USAGE_OWNER_UID] = ownerUid
            }
            prefs[Keys.DAILY_TOKEN_USAGE_MAP] = cleanDaily
            prefs[Keys.LIFETIME_INPUT_TOKENS] = safeIn
            prefs[Keys.LIFETIME_OUTPUT_TOKENS] = safeOut
            prefs[Keys.LIFETIME_TURNS] = safeTurns
        }
    }

    suspend fun recordTokenUsage(
        inputTokens: Int,
        outputTokens: Int,
        ownerUid: String? = null
    ): TokenUsageSnapshot {
        val safeIn = inputTokens.coerceAtLeast(0).toLong()
        val safeOut = outputTokens.coerceAtLeast(0).toLong()
        if (safeIn == 0L && safeOut == 0L) {
            return readLocalTokenUsageSnapshot().second
        }
        val today = todayDateKey()
        var resulting = TokenUsageSnapshot()
        context.oxySettingsDataStore.edit { prefs ->
            if (!ownerUid.isNullOrBlank()) {
                prefs[Keys.TOKEN_USAGE_OWNER_UID] = ownerUid
            }
            val daily = parseDailyUsageString(prefs[Keys.DAILY_TOKEN_USAGE_MAP].orEmpty()).toMutableMap()
            val prev = daily[today] ?: (0L to 0L)
            daily[today] = (prev.first + safeIn) to (prev.second + safeOut)
            val serializedDaily = serializeDailyUsageMap(daily, today)
            val nextIn = (prefs[Keys.LIFETIME_INPUT_TOKENS] ?: 0L).coerceAtLeast(0L) + safeIn
            val nextOut = (prefs[Keys.LIFETIME_OUTPUT_TOKENS] ?: 0L).coerceAtLeast(0L) + safeOut
            val nextTurns = (prefs[Keys.LIFETIME_TURNS] ?: 0).coerceAtLeast(0) + 1
            prefs[Keys.DAILY_TOKEN_USAGE_MAP] = serializedDaily
            prefs[Keys.LIFETIME_INPUT_TOKENS] = nextIn
            prefs[Keys.LIFETIME_OUTPUT_TOKENS] = nextOut
            prefs[Keys.LIFETIME_TURNS] = nextTurns
            resulting = TokenUsageSnapshot(
                userId = ownerUid.orEmpty().ifBlank { prefs[Keys.TOKEN_USAGE_OWNER_UID].orEmpty() },
                lifetimeInputTokens = nextIn,
                lifetimeOutputTokens = nextOut,
                lifetimeTurns = nextTurns.toLong(),
                dailyUsage = serializedDaily
            )
        }
        return resulting
    }

    suspend fun resetTokenUsage(ownerUid: String? = null): TokenUsageSnapshot {
        var resolvedUid = ownerUid.orEmpty()
        context.oxySettingsDataStore.edit { prefs ->
            if (!ownerUid.isNullOrBlank()) {
                prefs[Keys.TOKEN_USAGE_OWNER_UID] = ownerUid
            } else {
                resolvedUid = prefs[Keys.TOKEN_USAGE_OWNER_UID].orEmpty()
            }
            prefs[Keys.DAILY_TOKEN_USAGE_MAP] = ""
            prefs[Keys.LIFETIME_INPUT_TOKENS] = 0L
            prefs[Keys.LIFETIME_OUTPUT_TOKENS] = 0L
            prefs[Keys.LIFETIME_TURNS] = 0
        }
        return TokenUsageSnapshot(
            userId = resolvedUid,
            lifetimeInputTokens = 0L,
            lifetimeOutputTokens = 0L,
            lifetimeTurns = 0L,
            dailyUsage = ""
        )
    }

    suspend fun signInLocalAccount(displayName: String): LocalAccountProfile {
        val cleanName = displayName.trim().ifBlank { "Offline Builder" }.take(40)
        val slug = cleanName.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "builder" }
        val accountId = "local_$slug"
        context.oxySettingsDataStore.edit { prefs ->
            prefs[Keys.LOCAL_ACCOUNT_ID] = accountId
            prefs[Keys.LOCAL_ACCOUNT_NAME] = cleanName
            prefs[Keys.LOCAL_ACCOUNT_SIGNED_IN] = true
        }
        return LocalAccountProfile(
            accountId = accountId,
            displayName = cleanName,
            isSignedIn = true
        )
    }

    suspend fun signOutLocalAccount() {
        context.oxySettingsDataStore.edit { prefs ->
            prefs[Keys.LOCAL_ACCOUNT_SIGNED_IN] = false
        }
    }

    suspend fun updateOnDeviceModelPath(path: String) {
        context.oxySettingsDataStore.edit { prefs ->
            prefs[Keys.ON_DEVICE_MODEL_PATH] = path.trim()
        }
    }

    suspend fun updateTtsSpeechRate(rate: Float) {
        context.oxySettingsDataStore.edit {
            it[Keys.TTS_SPEECH_RATE] = rate.coerceIn(0.6f, 1.8f)
        }
    }

    suspend fun updateAutoReadVoiceMode(enabled: Boolean) {
        context.oxySettingsDataStore.edit {
            it[Keys.AUTO_READ_VOICE_MODE] = enabled
        }
    }

    suspend fun updateActivePersonaId(personaId: String) {
        context.oxySettingsDataStore.edit {
            it[Keys.ACTIVE_PERSONA_ID] = personaId
        }
    }

    suspend fun updateThemeMode(mode: OxyThemeMode) {
        context.oxySettingsDataStore.edit {
            it[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun ensureMaxContextLimitOnce() {
        context.oxySettingsDataStore.edit { prefs ->
            if (prefs[Keys.MAX_CONTEXT_MIGRATED_V63] != true) {
                prefs[Keys.CONTEXT_LENGTH] = OxySettings.MAX_CONTEXT_LENGTH
                prefs[Keys.MAX_TOKENS] = OxySettings.MAX_OUTPUT_TOKENS
                prefs[Keys.MAX_CONTEXT_MIGRATED_V63] = true
            }
        }
    }

    suspend fun updateContextLength(contextLength: Int) {
        context.oxySettingsDataStore.edit {
            it[Keys.MAX_CONTEXT_MIGRATED_V63] = true
            it[Keys.CONTEXT_LENGTH] = contextLength.coerceIn(
                OxySettings.MIN_CONTEXT_LENGTH,
                OxySettings.MAX_CONTEXT_LENGTH
            )
        }
    }

    suspend fun updateTemperature(temperature: Float) {
        context.oxySettingsDataStore.edit {
            it[Keys.TEMPERATURE] = temperature.coerceIn(0.0f, 1.5f)
        }
    }

    suspend fun updateMaxTokens(maxTokens: Int) {
        context.oxySettingsDataStore.edit {
            it[Keys.MAX_CONTEXT_MIGRATED_V63] = true
            it[Keys.MAX_TOKENS] = maxTokens.coerceIn(
                OxySettings.MIN_OUTPUT_TOKENS,
                OxySettings.MAX_OUTPUT_TOKENS
            )
        }
    }

    suspend fun updateDeepThinkEnabled(enabled: Boolean) {
        context.oxySettingsDataStore.edit {
            it[Keys.DEEP_THINK_ENABLED] = enabled
        }
    }

    suspend fun updateTurboSpeedMode(enabled: Boolean) {
        context.oxySettingsDataStore.edit {
            it[Keys.TURBO_SPEED_MODE] = enabled
        }
    }

    suspend fun updateGeminiSideBrainEnabled(enabled: Boolean) {
        context.oxySettingsDataStore.edit {
            it[Keys.GEMINI_SIDE_BRAIN_ENABLED] = enabled
        }
    }

    suspend fun updateResponseStyle(style: OxyResponseStyle) {
        context.oxySettingsDataStore.edit {
            it[Keys.RESPONSE_STYLE] = style.name
        }
    }

    suspend fun updatePreferredWebUiThemeId(themeId: String) {
        context.oxySettingsDataStore.edit {
            it[Keys.PREFERRED_WEB_UI_THEME_ID] = themeId.trim().ifBlank { "obsidian_glass" }
        }
    }

    suspend fun updateHasCompletedInitialModelPicker(completed: Boolean) {
        context.oxySettingsDataStore.edit {
            it[Keys.HAS_COMPLETED_INITIAL_MODEL_PICKER] = completed
        }
    }

    suspend fun updateApiServerKey(apiKey: String) {
        context.oxySettingsDataStore.edit {
            it[Keys.API_SERVER_KEY] = apiKey.trim()
        }
    }

    suspend fun updateApiServerPort(port: Int) {
        context.oxySettingsDataStore.edit {
            it[Keys.API_SERVER_PORT] = port.coerceIn(1024, 65535)
        }
    }

    suspend fun updateApiRequireApproval(requireApproval: Boolean) {
        context.oxySettingsDataStore.edit {
            it[Keys.API_REQUIRE_APPROVAL] = requireApproval
        }
    }

    suspend fun updateApiPublicEndpointUrl(url: String) {
        context.oxySettingsDataStore.edit {
            it[Keys.API_PUBLIC_ENDPOINT_URL] = url.trim()
        }
    }

    suspend fun updateLocalDeviceId(deviceId: String) {
        context.oxySettingsDataStore.edit {
            it[Keys.LOCAL_DEVICE_ID] = deviceId.trim()
        }
    }

    suspend fun updateRemoteApiConfig(
        enabled: Boolean,
        baseUrl: String,
        apiKey: String,
        serverName: String,
        modelName: String
    ) {
        context.oxySettingsDataStore.edit {
            it[Keys.REMOTE_API_ENABLED] = enabled
            it[Keys.REMOTE_API_BASE_URL] = baseUrl.trim().trimEnd('/')
            it[Keys.REMOTE_API_KEY] = apiKey.trim()
            it[Keys.REMOTE_SERVER_NAME] = serverName.trim()
            it[Keys.REMOTE_MODEL_NAME] = modelName.trim()
        }
    }

    suspend fun updateRemoteApiEnabled(enabled: Boolean) {
        context.oxySettingsDataStore.edit {
            it[Keys.REMOTE_API_ENABLED] = enabled
        }
    }

    suspend fun updateRemoteModelName(modelName: String) {
        context.oxySettingsDataStore.edit {
            it[Keys.REMOTE_MODEL_NAME] = modelName.trim()
        }
    }

    suspend fun updatePairedDevicesJson(rawJson: String) {
        context.oxySettingsDataStore.edit {
            it[Keys.API_PAIRED_DEVICES_JSON] = rawJson
        }
    }

    suspend fun clearRemoteApiConfig() {
        context.oxySettingsDataStore.edit {
            it[Keys.REMOTE_API_ENABLED] = false
            it[Keys.REMOTE_API_BASE_URL] = ""
            it[Keys.REMOTE_API_KEY] = ""
            it[Keys.REMOTE_SERVER_NAME] = ""
            it[Keys.REMOTE_MODEL_NAME] = ""
        }
    }

    companion object {
        private const val MS_PER_DAY = 86_400_000L

        internal fun todayDateKey(nowMs: Long = System.currentTimeMillis()): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            return fmt.format(Date(nowMs))
        }

        private fun parseDateKeyEpochDay(dateKey: String): Long? {
            return runCatching {
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = fmt.parse(dateKey.trim()) ?: return null
                parsed.time / MS_PER_DAY
            }.getOrNull()
        }

        internal fun parseDailyUsageString(raw: String): Map<String, Pair<Long, Long>> {
            if (raw.isBlank()) return emptyMap()
            val out = linkedMapOf<String, Pair<Long, Long>>()
            raw.split(';').forEach { entry ->
                val parts = entry.split(':')
                if (parts.size != 2) return@forEach
                val dateKey = parts[0].trim()
                val nums = parts[1].split(',')
                if (nums.size != 2) return@forEach
                val inp = nums[0].trim().toLongOrNull() ?: return@forEach
                val outp = nums[1].trim().toLongOrNull() ?: return@forEach
                if (dateKey.length == 10 && inp >= 0L && outp >= 0L) {
                    out[dateKey] = inp to outp
                }
            }
            return out
        }

        internal fun serializeDailyUsageMap(
            map: Map<String, Pair<Long, Long>>,
            todayDateStr: String
        ): String {
            val todayDay = parseDateKeyEpochDay(todayDateStr)
            return map.entries
                .filter { (key, _) ->
                    if (todayDay == null) true
                    else {
                        val d = parseDateKeyEpochDay(key)
                        d != null && (todayDay - d) in -1L..35L
                    }
                }
                .sortedByDescending { it.key }
                .take(36)
                .joinToString(";") { (key, pair) -> "$key:${pair.first},${pair.second}" }
        }

        private fun formatDateKeyFromEpochDay(epochDay: Long): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return fmt.format(Date(epochDay * MS_PER_DAY))
        }

        private fun shortWeekdayLabel(epochDay: Long, isToday: Boolean): String {
            if (isToday) return "Today"
            val fmt = SimpleDateFormat("EEE", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return fmt.format(Date(epochDay * MS_PER_DAY)).take(3)
        }

        internal fun aggregateTokenUsage(
            dailyMap: Map<String, Pair<Long, Long>>,
            lifetimeInput: Long,
            lifetimeOutput: Long,
            lifetimeTurns: Int,
            todayDateStr: String
        ): OxyTokenUsageStats {
            val todayDay = parseDateKeyEpochDay(todayDateStr)
            var todayIn = 0L
            var todayOut = 0L
            var weekIn = 0L
            var weekOut = 0L
            var monthIn = 0L
            var monthOut = 0L
            var peakDay = 0L

            for ((dateKey, counts) in dailyMap) {
                val (inp, outp) = counts
                val daySum = (inp + outp).coerceAtLeast(0L)
                if (daySum > peakDay) peakDay = daySum
                if (dateKey == todayDateStr) {
                    todayIn += inp
                    todayOut += outp
                }
                val entryDay = parseDateKeyEpochDay(dateKey)
                val ageDays = if (todayDay != null && entryDay != null) todayDay - entryDay else Long.MAX_VALUE
                if (ageDays in 0L..6L) {
                    weekIn += inp
                    weekOut += outp
                }
                if (ageDays in 0L..29L) {
                    monthIn += inp
                    monthOut += outp
                }
            }

            val last7Days = if (todayDay != null) {
                (6L downTo 0L).map { offset ->
                    val day = todayDay - offset
                    val key = formatDateKeyFromEpochDay(day)
                    val counts = dailyMap[key] ?: (0L to 0L)
                    DailyTokenEntry(
                        dateKey = key,
                        dayLabel = shortWeekdayLabel(day, isToday = offset == 0L),
                        inputTokens = counts.first.coerceAtLeast(0L),
                        outputTokens = counts.second.coerceAtLeast(0L)
                    )
                }
            } else {
                emptyList()
            }

            val activeStreakDays = if (todayDay != null) {
                val hasTodayUsage = dailyMap[todayDateStr]?.let { it.first + it.second > 0L } == true
                var cursorDay = if (hasTodayUsage) todayDay else todayDay - 1L
                var streak = 0
                for (i in 0 until 36) {
                    val key = formatDateKeyFromEpochDay(cursorDay)
                    val total = dailyMap[key]?.let { it.first + it.second } ?: 0L
                    if (total > 0L) {
                        streak++
                        cursorDay--
                    } else {
                        break
                    }
                }
                streak
            } else {
                0
            }

            val resolvedIn = maxOf(lifetimeInput, monthIn)
            val resolvedOut = maxOf(lifetimeOutput, monthOut)
            val safeTurns = lifetimeTurns.coerceAtLeast(0).toLong()
            val avgPerTurn = if (safeTurns > 0L) (resolvedIn + resolvedOut) / safeTurns else 0L

            return OxyTokenUsageStats(
                todayInputTokens = todayIn,
                todayOutputTokens = todayOut,
                weekInputTokens = weekIn,
                weekOutputTokens = weekOut,
                monthInputTokens = monthIn,
                monthOutputTokens = monthOut,
                lifetimeInputTokens = resolvedIn,
                lifetimeOutputTokens = resolvedOut,
                lifetimeTurns = safeTurns,
                last7Days = last7Days,
                activeStreakDays = activeStreakDays,
                avgTokensPerTurn = avgPerTurn,
                peakDayTokens = peakDay
            )
        }

        internal fun mergeTokenUsageSnapshots(
            local: TokenUsageSnapshot,
            cloud: TokenUsageSnapshot,
            todayDateStr: String = todayDateKey()
        ): TokenUsageSnapshot {
            val localDaily = parseDailyUsageString(local.dailyUsage)
            val cloudDaily = parseDailyUsageString(cloud.dailyUsage)
            val mergedDaily = linkedMapOf<String, Pair<Long, Long>>()
            (localDaily.keys + cloudDaily.keys).forEach { dateKey ->
                val l = localDaily[dateKey] ?: (0L to 0L)
                val c = cloudDaily[dateKey] ?: (0L to 0L)
                mergedDaily[dateKey] = maxOf(l.first, c.first) to maxOf(l.second, c.second)
            }
            val mergedDailyInSum = mergedDaily.values.sumOf { it.first }
            val mergedDailyOutSum = mergedDaily.values.sumOf { it.second }
            val mergedIn = maxOf(
                local.lifetimeInputTokens.coerceAtLeast(0L),
                cloud.lifetimeInputTokens.coerceAtLeast(0L),
                mergedDailyInSum
            )
            val mergedOut = maxOf(
                local.lifetimeOutputTokens.coerceAtLeast(0L),
                cloud.lifetimeOutputTokens.coerceAtLeast(0L),
                mergedDailyOutSum
            )
            val mergedTurns = maxOf(
                local.lifetimeTurns.coerceAtLeast(0L),
                cloud.lifetimeTurns.coerceAtLeast(0L)
            )
            return TokenUsageSnapshot(
                userId = cloud.userId.ifBlank { local.userId },
                lifetimeInputTokens = mergedIn,
                lifetimeOutputTokens = mergedOut,
                lifetimeTurns = mergedTurns,
                dailyUsage = serializeDailyUsageMap(mergedDaily, todayDateStr)
            )
        }
    }
}
