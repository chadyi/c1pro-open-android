package com.chadyi.c1pro.asr

import kotlinx.coroutines.flow.Flow

sealed class AsrEvent {
    data class Connected(val providerName: String) : AsrEvent()
    data class PartialResult(
        val text: String,
        val startMs: Long,
        val speakerLabel: String = ""
    ) : AsrEvent()

    data class FinalResult(
        val text: String,
        val startMs: Long,
        val endMs: Long,
        val speakerLabel: String = ""
    ) : AsrEvent()

    data class Error(val message: String) : AsrEvent()
    data object Closed : AsrEvent()
}

interface StreamingAsrClient {
    val events: Flow<AsrEvent>
    fun start()
    fun feedPcm(pcm16Le: ByteArray)
    fun stop()
}
