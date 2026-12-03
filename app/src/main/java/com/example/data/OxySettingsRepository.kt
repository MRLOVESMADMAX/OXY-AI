package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.LocalServerType
import com.example.data.model.OxyEngineMode
import com.example.data.model.OxySettings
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
        val AUTO_FALLBACK_TO_CLOUD = booleanPreferencesKey("auto_fallback_to_cloud")
        val TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")
        val ACTIVE_PERSONA_ID = stringPreferencesKey("active_persona_id")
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
                autoFallbackToCloud = prefs[Keys.AUTO_FALLBACK_TO_CLOUD] ?: true,
                ttsSpeechRate = prefs[Keys.TTS_SPEECH_RATE] ?: 1.0f,
                activePersonaId = prefs[Keys.ACTIVE_PERSONA_ID] ?: "builtin_oxy_core"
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

    suspend fun updateActivePersonaId(personaId: String) {
        context.oxySettingsDataStore.edit {
            it[Keys.ACTIVE_PERSONA_ID] = personaId
        }
    }
}
