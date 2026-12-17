package com.chadyi.c1pro.asr

import com.chadyi.c1pro.data.db.SpeakerProfileEntity
import com.chadyi.c1pro.data.settings.AppSettings
import com.chadyi.c1pro.data.settings.AsrEngineType
import com.chadyi.c1pro.data.settings.AsrProviderConfig
import com.chadyi.c1pro.localmodel.LocalOfflineAsrEngine
import com.chadyi.c1pro.localmodel.LocalSherpaStreamingAsrClient
import com.chadyi.c1pro.localmodel.LocalVoiceprintEngine

object AsrEngineFactory {
    fun createStreamingClient(
        config: AsrProviderConfig,
        settings: AppSettings,
        localOfflineAsrEngine: LocalOfflineAsrEngine,
        localVoiceprintEngine: LocalVoiceprintEngine,
        enrolledProfiles: List<SpeakerProfileEntity>
    ): StreamingAsrClient {
        val speakerPrefix = settings.speakerSettings.defaultSpeakerPrefix
        return when (config.engineType) {
            AsrEngineType.LOCAL_SHERPA_OFFLINE -> LocalSherpaStreamingAsrClient(
                localAsrEngine = localOfflineAsrEngine,
                voiceprintEngine = localVoiceprintEngine,
                asrModelId = settings.localModelSettings.activeOfflineAsrModelId,
                language = settings.localModelSettings.offlineLanguage,
                vadThreshold = settings.audioPreprocessSettings.vadThreshold,
                enableVoiceprint = settings.speakerSettings.localVoiceprintEnabled,
                voiceprintModelId = settings.localModelSettings.activeVoiceprintModelId,
                enrolledProfiles = enrolledProfiles,
                voiceprintThreshold = settings.speakerSettings.voiceprintSimilarityThreshold,
                speakerPrefix = speakerPrefix
            )

            AsrEngineType.VOLCENGINE_BIGMODEL_STREAMING -> VolcengineRealtimeAsrClient(config, speakerPrefix)
            AsrEngineType.VOLCENGINE_FLASH_BATCH -> VolcengineFlashChunkStreamingAsrClient(config, speakerPrefix)
            AsrEngineType.DASHSCOPE_REALTIME -> DashScopeRealtimeAsrClient(config, speakerPrefix)
            AsrEngineType.DEEPGRAM_REALTIME -> DeepgramRealtimeAsrClient(config, speakerPrefix)
            AsrEngineType.OPENAI_CHUNK_STREAMING,
            AsrEngineType.CUSTOM_OPENAI_BATCH -> OpenAiChunkStreamingAsrClient(config)
        }
    }
}
