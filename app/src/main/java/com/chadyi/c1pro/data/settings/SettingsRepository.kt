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

    private fun migrateIfNeeded(settings: AppSettings): AppSettings {
        if (settings.schemaVersion >= 2) return settings
        val existingAsrIds = settings.asrProviders.map { it.id }.toSet()
        val newVolcAsr = DefaultPresets.asrProviders().filter {
            it.id in setOf("volcengine_bigmodel_streaming", "volcengine_flash_batch") && it.id !in existingAsrIds
        }
        val existingLlmIds = settings.llmProviders.map { it.id }.toSet()
        val newVolcLlm = DefaultPresets.llmProviders().filter {
            it.id == "volcengine_ark" && it.id !in existingLlmIds
        }
        val mergedAsr = if (newVolcAsr.isNotEmpty()) {
            // Insert right after local_sherpa_offline for easy visibility
            val firstIdx = settings.asrProviders.indexOfFirst { it.id == "local_sherpa_offline" }
            if (firstIdx >= 0) {
                settings.asrProviders.take(firstIdx + 1) + newVolcAsr + settings.asrProviders.drop(firstIdx + 1)
            } else {
                newVolcAsr + settings.asrProviders
            }
        } else {
            settings.asrProviders
        }
        return settings.copy(
            schemaVersion = 2,
            asrProviders = mergedAsr,
            llmProviders = settings.llmProviders + newVolcLlm
        )
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val raw = prefs[KEY_SETTINGS_JSON]
        if (raw.isNullOrBlank()) {
            AppSettings()
        } else {
            try {
                migrateIfNeeded(jsonCodec.decodeFromString<AppSettings>(raw))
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
                    migrateIfNeeded(jsonCodec.decodeFromString<AppSettings>(it))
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
            val decoded = migrateIfNeeded(jsonCodec.decodeFromString<AppSettings>(rawJson))
            context.settingsDataStore.edit { prefs ->
                prefs[KEY_SETTINGS_JSON] = jsonCodec.encodeToString(decoded)
            }
            Result.success(decoded)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
