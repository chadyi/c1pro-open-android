package com.chadyi.c1pro.asr

import com.chadyi.c1pro.data.settings.AsrProviderConfig
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deepgram Real-time WebSocket Streaming ASR client (/v1/listen).
 * Supports raw linear16 16kHz PCM, smart_format punctuation, interim results, and real-time speaker diarization.
 */
class DeepgramRealtimeAsrClient(
    private val config: AsrProviderConfig,
    private val speakerPrefix: String = "说话人",
    private val okHttpClient: OkHttpClient = defaultWsClient()
) : StreamingAsrClient {

    companion object {
        private fun defaultWsClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val _events = MutableSharedFlow<AsrEvent>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val events: Flow<AsrEvent> = _events.asSharedFlow()

    private val stopped = AtomicBoolean(false)
    private var webSocket: WebSocket? = null

    override fun start() {
        if (config.apiKey.isBlank()) {
            _events.tryEmit(AsrEvent.Error("请先在「设置 -> 语音转写引擎」填写 Deepgram API Key"))
            return
        }
        stopped.set(false)

        val rawUrl = config.endpointUrl.trim().replaceFirst("wss://", "https://").replaceFirst("ws://", "http://")
        val builder = rawUrl.toHttpUrlOrNull()?.newBuilder()
        if (builder == null) {
            _events.tryEmit(AsrEvent.Error("Deepgram 地址无效: ${config.endpointUrl}"))
            return
        }
        builder.addQueryParameter("model", config.model.ifBlank { "nova-3" })
        builder.addQueryParameter("encoding", "linear16")
        builder.addQueryParameter("sample_rate", "16000")
        builder.addQueryParameter("channels", "1")
        builder.addQueryParameter("smart_format", config.enablePunctuation.toString())
        builder.addQueryParameter("interim_results", config.interimResults.toString())
        if (config.enableDiarization) {
            builder.addQueryParameter("diarize", "true")
        }
        if (config.language.isNotBlank()) {
            builder.addQueryParameter("language", config.language.trim())
        }
        if (config.hotwords.isNotBlank()) {
            config.hotwords.split(",", "，", "\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(20)
                .forEach { kw -> builder.addQueryParameter("keywords", kw) }
        }

        val finalWsUrl = builder.build().toString()
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")

        val request = Request.Builder()
            .url(finalWsUrl)
            .addHeader("Authorization", "Token ${config.apiKey.trim()}")
            .build()

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _events.tryEmit(AsrEvent.Connected(config.name))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                parseDeepgramMessage(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!stopped.get()) {
                    val code = response?.code?.let { " (HTTP $it)" } ?: ""
                    _events.tryEmit(AsrEvent.Error("Deepgram 连接失败$code: ${t.message}"))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _events.tryEmit(AsrEvent.Closed)
            }
        })
    }

    private fun parseDeepgramMessage(raw: String) {
        try {
            val root = json.parseToJsonElement(raw).jsonObject
            if (root["type"]?.jsonPrimitive?.content != "Results") return

            val isFinal = root["is_final"]?.jsonPrimitive?.booleanOrNull ?: false
            val startSec = root["start"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val durationSec = root["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val startMs = (startSec * 1000.0).toLong()
            val endMs = ((startSec + durationSec) * 1000.0).toLong()

            val alt = root["channel"]?.jsonObject
                ?.get("alternatives")?.jsonArray
                ?.firstOrNull()?.jsonObject ?: return

            val transcript = alt["transcript"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (transcript.isEmpty()) return

            // Pick dominant speaker from words array if diarization is enabled
            val words = alt["words"]?.jsonArray
            val speakerCounts = mutableMapOf<Int, Int>()
            words?.forEach { elem ->
                val spk = elem.jsonObject["speaker"]?.jsonPrimitive?.intOrNull
                if (spk != null) {
                    speakerCounts[spk] = (speakerCounts[spk] ?: 0) + 1
                }
            }
            val topSpeaker = speakerCounts.maxByOrNull { it.value }?.key
            val speakerLabel = if (topSpeaker != null) "$speakerPrefix ${topSpeaker + 1}" else ""

            if (isFinal) {
                _events.tryEmit(AsrEvent.FinalResult(transcript, startMs, endMs, speakerLabel))
            } else if (config.interimResults) {
                _events.tryEmit(AsrEvent.PartialResult(transcript, startMs, speakerLabel))
            }
        } catch (_: Exception) {
        }
    }

    override fun feedPcm(pcm16Le: ByteArray) {
        if (stopped.get() || pcm16Le.isEmpty()) return
        webSocket?.send(pcm16Le.toByteString(0, pcm16Le.size))
    }

    override fun stop() {
        if (stopped.getAndSet(true)) return
        webSocket?.let { ws ->
            ws.send("""{"type":"CloseStream"}""")
            ws.close(1000, "client stop")
        }
        webSocket = null
    }
}
