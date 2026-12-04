package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.LocalServerType
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxySettings
import com.example.data.model.OxyThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.oxySettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "oxy_agent_settings"
)

class OxySettingsRepository(private val context: Context) {
    private object Keys {
        val ENGINE_MODE = stringPreferencesKey("engine_mode")
        val LOCAL_SERVER_URL = stringPreferencesKey("local_server_url")
        val LOCAL_SERVER_TYPE = stringPreferencesKey("local_server_type")
        val LOCAL_MODEL_NAME = stringPreferencesKey("local_model_name")
        val ON_DEVICE_MODEL_PATH = stringPreferencesKey("on_device_model_path")
        val AUTO_FALLBACK_TO_CLOUD = booleanPreferencesKey("auto_fallback_to_cloud")
        val TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")
        val AUTO_READ_VOICE_MODE = booleanPreferencesKey("auto_read_voice_mode")
        val ACTIVE_PERSONA_ID = stringPreferencesKey("active_persona_id")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val CONTEXT_LENGTH = intPreferencesKey("context_length")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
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
                engineMode = OxyEngineMode.safeValueOf(prefs[Keys.ENGINE_MODE]),
                localServerUrl = prefs[Keys.LOCAL_SERVER_URL] ?: "http://127.0.0.1:11434/api/chat",
                localServerType = LocalServerType.safeValueOf(prefs[Keys.LOCAL_SERVER_TYPE]),
                localModelName = prefs[Keys.LOCAL_MODEL_NAME] ?: "oxy-4.1",
                onDeviceModelPath = prefs[Keys.ON_DEVICE_MODEL_PATH] ?: "",
                autoFallbackToCloud = prefs[Keys.AUTO_FALLBACK_TO_CLOUD] ?: true,
                ttsSpeechRate = prefs[Keys.TTS_SPEECH_RATE] ?: 1.0f,
                autoReadAloudVoiceMode = prefs[Keys.AUTO_READ_VOICE_MODE] ?: true,
                activePersonaId = prefs[Keys.ACTIVE_PERSONA_ID] ?: "builtin_oxy_core",
                themeMode = OxyThemeMode.safeValueOf(prefs[Keys.THEME_MODE]),
                contextLength = (prefs[Keys.CONTEXT_LENGTH] ?: OxySettings.DEFAULT_CONTEXT_LENGTH)
                    .coerceIn(OxySettings.MIN_CONTEXT_LENGTH, OxySettings.MAX_CONTEXT_LENGTH),
                temperature = (prefs[Keys.TEMPERATURE] ?: 0.7f).coerceIn(0.0f, 1.5f),
                maxTokens = (prefs[Keys.MAX_TOKENS] ?: OxySettings.DEFAULT_MAX_OUTPUT_TOKENS)
                    .coerceIn(OxySettings.MIN_OUTPUT_TOKENS, OxySettings.MAX_OUTPUT_TOKENS)
            )
        }

    suspend fun updateEngineMode(mode: OxyEngineMode) {
        context.oxySettingsDataStore.edit { it[Keys.ENGINE_MODE] = mode.name }
    }

    suspend fun updateLocalServerConfig(
        url: String,
        serverType: LocalServerType,
        modelName: String
    ) {
        context.oxySettingsDataStore.edit { prefs ->
            prefs[Keys.LOCAL_SERVER_URL] = url.trim()
            prefs[Keys.LOCAL_SERVER_TYPE] = serverType.name
            prefs[Keys.LOCAL_MODEL_NAME] = modelName.trim().ifBlank { "oxy-4.1" }
        }
    }

    suspend fun updateOnDeviceModelPath(path: String) {
        context.oxySettingsDataStore.edit { prefs ->
            prefs[Keys.ON_DEVICE_MODEL_PATH] = path.trim()
        }
    }

    suspend fun updateAutoFallbackToCloud(enabled: Boolean) {
        context.oxySettingsDataStore.edit {
            it[Keys.AUTO_FALLBACK_TO_CLOUD] = enabled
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
}
