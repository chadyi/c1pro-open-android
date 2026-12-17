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
        if (settings.schemaVersion >= 4) return settings
        var cur = settings

        if (cur.schemaVersion < 2) {
            val existingAsrIds = cur.asrProviders.map { it.id }.toSet()
            val newVolcAsr = DefaultPresets.asrProviders().filter {
                it.id in setOf("volcengine_bigmodel_streaming", "volcengine_flash_batch") && it.id !in existingAsrIds
            }
            val existingLlmIds = cur.llmProviders.map { it.id }.toSet()
            val newVolcLlm = DefaultPresets.llmProviders().filter {
                it.id == "volcengine_ark" && it.id !in existingLlmIds
            }
            val mergedAsr = if (newVolcAsr.isNotEmpty()) {
                val firstIdx = cur.asrProviders.indexOfFirst { it.id == "local_sherpa_offline" }
                if (firstIdx >= 0) {
                    cur.asrProviders.take(firstIdx + 1) + newVolcAsr + cur.asrProviders.drop(firstIdx + 1)
                } else {
                    newVolcAsr + cur.asrProviders
                }
            } else {
                cur.asrProviders
            }
            cur = cur.copy(
                schemaVersion = 2,
                asrProviders = mergedAsr,
                llmProviders = cur.llmProviders + newVolcLlm
            )
        }

        if (cur.schemaVersion < 3) {
            // Upgrade v0.5.0 Volcengine 1.0 preset defaults cleanly to 2.0 (preserving user keys/appId)
            val upgradedAsr = cur.asrProviders.map { asr ->
                when {
                    asr.id == "volcengine_bigmodel_streaming" && asr.model == "volc.bigasr.sauc.duration" -> asr.copy(
                        name = "火山引擎 · 流式语音识别 2.0 (Seed-ASR 2.0)",
                        model = "volc.seedasr.sauc.duration"
                    )

                    asr.id == "volcengine_flash_batch" && asr.model == "volc.bigasr.auc_turbo" -> asr.copy(
                        name = "火山引擎 · 录音文件识别 2.0 (Seed-ASR 2.0 + 说话人)",
                        endpointUrl = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit",
                        model = "volc.seedasr.auc"
                    )

                    else -> asr
                }
            }
            cur = cur.copy(schemaVersion = 3, asrProviders = upgradedAsr)
        }

        if (cur.schemaVersion < 4) {
            val existingTplIds = cur.promptTemplates.map { it.id }.toSet()
            val allDayTpl = DefaultPresets.promptTemplates().firstOrNull {
                it.id == "all_day_lifelog" && it.id !in existingTplIds
            }
            val mergedTemplates = if (allDayTpl != null) {
                val meetingIdx = cur.promptTemplates.indexOfFirst { it.id == "meeting_highlight_focus" }
                if (meetingIdx >= 0) {
                    cur.promptTemplates.take(meetingIdx + 1) + allDayTpl + cur.promptTemplates.drop(meetingIdx + 1)
                } else {
                    listOf(allDayTpl) + cur.promptTemplates
                }
            } else {
                cur.promptTemplates
            }
            cur = cur.copy(schemaVersion = 4, promptTemplates = mergedTemplates)
        }
        return cur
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
