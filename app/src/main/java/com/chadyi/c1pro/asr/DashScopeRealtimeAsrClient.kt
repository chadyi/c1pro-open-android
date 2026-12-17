package com.chadyi.c1pro.asr

import com.chadyi.c1pro.data.settings.AsrProviderConfig
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Alibaba Cloud DashScope Paraformer / Fun-ASR Real-time WebSocket ASR client.
 * Protocol: wss://dashscope.aliyuncs.com/api-ws/v1/inference
 */
class DashScopeRealtimeAsrClient(
    private val config: AsrProviderConfig,
    private val speakerPrefix: String = "说话人",
    private val okHttpClient: OkHttpClient = defaultWsClient()
) : StreamingAsrClient {

    companion object {
        private fun defaultWsClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val _events = MutableSharedFlow<AsrEvent>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val events: Flow<AsrEvent> = _events.asSharedFlow()

    private val taskId = UUID.randomUUID().toString().replace("-", "")
    private val taskStarted = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    private val preStartQueue = ConcurrentLinkedQueue<ByteArray>()
    private var webSocket: WebSocket? = null

    override fun start() {
        if (config.apiKey.isBlank()) {
            _events.tryEmit(AsrEvent.Error("请先在「设置 -> 语音转写引擎」填写阿里云 DashScope API Key"))
            return
        }
        stopped.set(false)
        taskStarted.set(false)
        preStartQueue.clear()

        val request = Request.Builder()
            .url(config.endpointUrl.trim())
            .addHeader("Authorization", "Bearer ${config.apiKey.trim()}")
            .build()

        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val runTask = buildRunTaskPayload()
                webSocket.send(runTask)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleServerJson(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!stopped.get()) {
                    val codeHint = response?.code?.let { " (HTTP $it)" } ?: ""
                    _events.tryEmit(AsrEvent.Error("DashScope 连接失败$codeHint: ${t.message}"))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _events.tryEmit(AsrEvent.Closed)
            }
        })
    }

    private fun buildRunTaskPayload(): String {
        val langHints = config.language
            .split(",", " ", ";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val obj = buildJsonObject {
            putJsonObject("header") {
                put("action", "run-task")
                put("task_id", taskId)
                put("streaming", "duplex")
            }
            putJsonObject("payload") {
                put("task_group", "audio")
                put("task", "asr")
                put("function", "recognition")
                put("model", config.model.ifBlank { "paraformer-realtime-v2" })
                putJsonObject("parameters") {
                    put("format", "pcm")
                    put("sample_rate", 16000)
                    put("disfluency_removal_enabled", false)
                    put("punctuation_prediction_enabled", config.enablePunctuation)
                    // Note: paraformer-realtime-v2 WebSocket does not accept diarization_enabled
                    // (diarization is batch filetrans only; passing it causes InvalidParameter task-failed).
                    if (langHints.isNotEmpty()) {
                        putJsonArray("language_hints") {
                            langHints.forEach { add(JsonPrimitive(it)) }
                        }
                    }
                    if (config.hotwords.isNotBlank() && !config.hotwords.contains(" ")) {
                        // DashScope supports vocabulary_id if user passes a vocabulary ID
                        put("vocabulary_id", config.hotwords.trim())
                    }
                }
                putJsonObject("input") {}
            }
        }
        return obj.toString()
    }

    private fun handleServerJson(raw: String) {
        try {
            val root = json.parseToJsonElement(raw).jsonObject
            val header = root["header"]?.jsonObject ?: return
            val event = header["event"]?.jsonPrimitive?.contentOrNull ?: return
            when (event) {
                "task-started" -> {
                    taskStarted.set(true)
                    _events.tryEmit(AsrEvent.Connected(config.name))
                    flushPreStartQueue()
                }

                "result-generated" -> {
                    val sentence = root["payload"]
                        ?.jsonObject?.get("output")
                        ?.jsonObject?.get("sentence")
                        ?.jsonObject ?: return

                    val text = sentence["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (text.isEmpty()) return

                    val beginMs = sentence["begin_time"]?.jsonPrimitive?.longOrNull ?: 0L
                    val endMs = sentence["end_time"]?.jsonPrimitive?.longOrNull ?: beginMs
                    val isFinal = sentence["sentence_end"]?.jsonPrimitive?.booleanOrNull
                        ?: (sentence["stash"]?.jsonPrimitive?.booleanOrNull == false && endMs > beginMs)

                    val spkId = sentence["speaker_id"]?.jsonPrimitive?.intOrNull
                    val speakerLabel = if (spkId != null) "$speakerPrefix ${spkId + 1}" else ""

                    if (isFinal) {
                        _events.tryEmit(AsrEvent.FinalResult(text, beginMs, endMs, speakerLabel))
                    } else if (config.interimResults) {
                        _events.tryEmit(AsrEvent.PartialResult(text, beginMs, speakerLabel))
                    }
                }

                "task-failed" -> {
                    val errCode = header["error_code"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val errMsg = header["error_message"]?.jsonPrimitive?.contentOrNull ?: "识别任务失败"
                    val detail = if (errCode.isNotBlank()) "$errCode: $errMsg" else errMsg
                    _events.tryEmit(AsrEvent.Error("DashScope: $detail"))
                }

                "task-finished" -> {
                    webSocket?.close(1000, "finished")
                }
            }
        } catch (_: Exception) {
        }
    }

    override fun feedPcm(pcm16Le: ByteArray) {
        if (stopped.get() || pcm16Le.isEmpty()) return
        if (!taskStarted.get()) {
            if (preStartQueue.size < 40) {
                preStartQueue.add(pcm16Le)
            }
            return
        }
        sendChunkedBinary(pcm16Le)
    }

    private fun flushPreStartQueue() {
        while (true) {
            val chunk = preStartQueue.poll() ?: break
            sendChunkedBinary(chunk)
        }
    }

    private fun sendChunkedBinary(pcm: ByteArray) {
        val ws = webSocket ?: return
        val step = 3200 // 100 ms of 16kHz 16-bit mono PCM
        var offset = 0
        while (offset < pcm.size) {
            val len = minOf(step, pcm.size - offset)
            ws.send(pcm.toByteString(offset, len))
            offset += len
        }
    }

    override fun stop() {
        if (stopped.getAndSet(true)) return
        val ws = webSocket
        if (ws != null && taskStarted.get()) {
            val finish = buildJsonObject {
                putJsonObject("header") {
                    put("action", "finish-task")
                    put("task_id", taskId)
                    put("streaming", "duplex")
                }
                putJsonObject("payload") {
                    putJsonObject("input") {}
                }
            }.toString()
            ws.send(finish)
            ws.close(1000, "client stop")
        } else {
            ws?.cancel()
        }
        webSocket = null
        preStartQueue.clear()
    }
}
