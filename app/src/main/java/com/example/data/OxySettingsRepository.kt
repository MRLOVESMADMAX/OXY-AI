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
import com.example.data.model.LocalAccountProfile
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
        val LOCAL_ACCOUNT_ID = stringPreferencesKey("local_account_id")
        val LOCAL_ACCOUNT_NAME = stringPreferencesKey("local_account_name")
        val LOCAL_ACCOUNT_SIGNED_IN = booleanPreferencesKey("local_account_signed_in")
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
                temperature = (prefs[Keys.TEMPERATURE] ?: 0.7f).coerceIn(0.0f, 1.5f),
                maxTokens = (prefs[Keys.MAX_TOKENS] ?: OxySettings.DEFAULT_MAX_OUTPUT_TOKENS)
                    .coerceIn(OxySettings.MIN_OUTPUT_TOKENS, OxySettings.MAX_OUTPUT_TOKENS),
                deepThinkEnabled = prefs[Keys.DEEP_THINK_ENABLED] ?: false,
                hasCompletedInitialModelPicker = prefs[Keys.HAS_COMPLETED_INITIAL_MODEL_PICKER] ?: false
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

    suspend fun updateHasCompletedInitialModelPicker(completed: Boolean) {
        context.oxySettingsDataStore.edit {
            it[Keys.HAS_COMPLETED_INITIAL_MODEL_PICKER] = completed
        }
    }
}
