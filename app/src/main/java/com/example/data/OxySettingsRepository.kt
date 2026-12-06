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
import com.example.data.model.LocalAccountProfile
import com.example.data.model.OxySettings
import com.example.data.model.OxyThemeMode
import com.example.data.model.OxyTokenUsageStats
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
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
        val GEMINI_SIDE_BRAIN_ENABLED = booleanPreferencesKey("gemini_side_brain_enabled")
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
                remoteApiEnabled = prefs[Keys.REMOTE_API_ENABLED] ?: false,
                remoteApiBaseUrl = prefs[Keys.REMOTE_API_BASE_URL] ?: "",
                remoteApiKey = prefs[Keys.REMOTE_API_KEY] ?: "",
                remoteServerName = prefs[Keys.REMOTE_SERVER_NAME] ?: "",
                remoteModelName = prefs[Keys.REMOTE_MODEL_NAME] ?: "",
                localDeviceId = prefs[Keys.LOCAL_DEVICE_ID] ?: "",
                geminiSideBrainEnabled = prefs[Keys.GEMINI_SIDE_BRAIN_ENABLED] ?: true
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

    suspend fun recordTokenUsage(inputTokens: Int, outputTokens: Int) {
        val safeIn = inputTokens.coerceAtLeast(0).toLong()
        val safeOut = outputTokens.coerceAtLeast(0).toLong()
        if (safeIn == 0L && safeOut == 0L) return
        val today = todayDateKey()
        context.oxySettingsDataStore.edit { prefs ->
            val daily = parseDailyUsageString(prefs[Keys.DAILY_TOKEN_USAGE_MAP].orEmpty()).toMutableMap()
            val prev = daily[today] ?: (0L to 0L)
            daily[today] = (prev.first + safeIn) to (prev.second + safeOut)
            prefs[Keys.DAILY_TOKEN_USAGE_MAP] = serializeDailyUsageMap(daily, today)
            prefs[Keys.LIFETIME_INPUT_TOKENS] = (prefs[Keys.LIFETIME_INPUT_TOKENS] ?: 0L) + safeIn
            prefs[Keys.LIFETIME_OUTPUT_TOKENS] = (prefs[Keys.LIFETIME_OUTPUT_TOKENS] ?: 0L) + safeOut
            prefs[Keys.LIFETIME_TURNS] = (prefs[Keys.LIFETIME_TURNS] ?: 0) + 1
        }
    }

    suspend fun resetTokenUsage() {
        context.oxySettingsDataStore.edit { prefs ->
            prefs[Keys.DAILY_TOKEN_USAGE_MAP] = ""
            prefs[Keys.LIFETIME_INPUT_TOKENS] = 0L
            prefs[Keys.LIFETIME_OUTPUT_TOKENS] = 0L
            prefs[Keys.LIFETIME_TURNS] = 0
        }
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

    suspend fun updateContextLength(contextLength: Int) {
        context.oxySettingsDataStore.edit {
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

            for ((dateKey, counts) in dailyMap) {
                val (inp, outp) = counts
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

            return OxyTokenUsageStats(
                todayInputTokens = todayIn,
                todayOutputTokens = todayOut,
                weekInputTokens = weekIn,
                weekOutputTokens = weekOut,
                monthInputTokens = monthIn,
                monthOutputTokens = monthOut,
                lifetimeInputTokens = maxOf(lifetimeInput, monthIn),
                lifetimeOutputTokens = maxOf(lifetimeOutput, monthOut),
                lifetimeTurns = lifetimeTurns.coerceAtLeast(0).toLong()
            )
        }
    }
}
