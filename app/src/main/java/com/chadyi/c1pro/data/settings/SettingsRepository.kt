package com.chadyi.c1pro.data.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.settingsDataStore by preferencesDataStore(name = "c1pro_open_settings")

class SettingsRepository(private val context: Context) {

    companion object {
        private val KEY_SETTINGS_JSON = stringPreferencesKey("app_settings_json")

        val jsonCodec = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val raw = prefs[KEY_SETTINGS_JSON]
        if (raw.isNullOrBlank()) {
            AppSettings()
        } else {
            try {
                jsonCodec.decodeFromString<AppSettings>(raw)
            } catch (_: Exception) {
                AppSettings()
            }
        }
    }

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        context.settingsDataStore.edit { prefs ->
            val current = prefs[KEY_SETTINGS_JSON]?.let {
                try {
                    jsonCodec.decodeFromString<AppSettings>(it)
                } catch (_: Exception) {
                    AppSettings()
                }
            } ?: AppSettings()
            val updated = transform(current)
            prefs[KEY_SETTINGS_JSON] = jsonCodec.encodeToString(updated)
        }
    }

    suspend fun exportSettingsJson(): String {
        val current = getSettings()
        return jsonCodec.encodeToString(current)
    }

    suspend fun importSettingsJson(rawJson: String): Result<AppSettings> {
        return try {
            val decoded = jsonCodec.decodeFromString<AppSettings>(rawJson)
            context.settingsDataStore.edit { prefs ->
                prefs[KEY_SETTINGS_JSON] = jsonCodec.encodeToString(decoded)
            }
            Result.success(decoded)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
