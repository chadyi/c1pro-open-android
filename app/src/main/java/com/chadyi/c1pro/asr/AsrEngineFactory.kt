package com.chadyi.c1pro.asr

import com.chadyi.c1pro.data.settings.AsrEngineType
import com.chadyi.c1pro.data.settings.AsrProviderConfig

object AsrEngineFactory {
    fun createStreamingClient(
        config: AsrProviderConfig,
        speakerPrefix: String = "说话人"
    ): StreamingAsrClient {
        return when (config.engineType) {
            AsrEngineType.DASHSCOPE_REALTIME -> DashScopeRealtimeAsrClient(config, speakerPrefix)
            AsrEngineType.DEEPGRAM_REALTIME -> DeepgramRealtimeAsrClient(config, speakerPrefix)
            AsrEngineType.OPENAI_CHUNK_STREAMING,
            AsrEngineType.CUSTOM_OPENAI_BATCH -> OpenAiChunkStreamingAsrClient(config)
        }
    }
}
