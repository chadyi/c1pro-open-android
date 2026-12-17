package com.chadyi.c1pro.asr

import com.chadyi.c1pro.audio.AudioPreprocessConfig
import com.chadyi.c1pro.audio.AudioPreprocessor
import com.chadyi.c1pro.data.settings.AsrProviderConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class VolcUtterance(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val definite: Boolean,
    val speakerLabel: String = ""
)

sealed class VolcServerFrame {
    data class FullResponse(
        val sequence: Int?,
        val isLast: Boolean,
        val jsonText: String
    ) : VolcServerFrame()

    data class ErrorResponse(
        val errorCode: Int,
        val message: String
    ) : VolcServerFrame()

    data class Ack(val sequence: Int?) : VolcServerFrame()
    data object Unknown : VolcServerFrame()
}

/**
 * Volcengine (Doubao Speech) BigModel ASR v3 binary framing & authentication utilities.
 * Supports:
 * - SAUC v3 WebSocket streaming: wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async (or /bigmodel)
 * - AUC Flash v3 sync HTTP batch: https://openspeech.bytedance.com/api/v3/auc/bigmodel/recognize/flash
 */
object VolcengineAsrProtocol {
    const val PROTOCOL_VERSION = 0x1
    const val HEADER_SIZE_BLOCKS = 0x1 // 1 * 4 = 4 bytes

    const val MSG_FULL_CLIENT_REQUEST = 0x1
    const val MSG_AUDIO_ONLY_REQUEST = 0x2
    const val MSG_FULL_SERVER_RESPONSE = 0x9
    const val MSG_SERVER_ACK = 0xB
    const val MSG_SERVER_ERROR = 0xF

    const val FLAG_NO_SEQ = 0x0
    const val FLAG_POS_SEQ = 0x1
    const val FLAG_NEG_NO_SEQ = 0x2
    const val FLAG_NEG_WITH_SEQ = 0x3

    const val SERIAL_NONE = 0x0
    const val SERIAL_JSON = 0x1

    const val COMPRESS_NONE = 0x0
    const val COMPRESS_GZIP = 0x1

    const val DEFAULT_STREAMING_RESOURCE_ID = "volc.seedasr.sauc.duration"
    const val DEFAULT_FILE_RESOURCE_ID = "volc.seedasr.auc"
    const val DEFAULT_FLASH_RESOURCE_ID = "volc.bigasr.auc_turbo"

    fun deriveQueryUrl(submitUrl: String): String {
        val trimmed = submitUrl.trim().trimEnd('/')
        return when {
            trimmed.endsWith("/submit") -> trimmed.removeSuffix("/submit") + "/query"
            trimmed.endsWith("/query") -> trimmed
            else -> "$trimmed/query"
        }
    }

    fun gzip(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }

    fun gunzip(data: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        return try {
            GZIPInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
        } catch (_: Exception) {
            data
        }
    }

    fun buildHeader(
        messageType: Int,
        flags: Int,
        serialization: Int,
        compression: Int
    ): ByteArray = byteArrayOf(
        ((PROTOCOL_VERSION shl 4) or HEADER_SIZE_BLOCKS).toByte(),
        ((messageType shl 4) or (flags and 0x0F)).toByte(),
        ((serialization shl 4) or (compression and 0x0F)).toByte(),
        0x00
    )

    fun buildFullClientRequestFrame(jsonPayload: String, sequence: Int = 1): ByteArray {
        val compressed = gzip(jsonPayload.toByteArray(Charsets.UTF_8))
        val header = buildHeader(
            messageType = MSG_FULL_CLIENT_REQUEST,
            flags = FLAG_POS_SEQ,
            serialization = SERIAL_JSON,
            compression = COMPRESS_GZIP
        )
        return ByteBuffer.allocate(header.size + 4 + 4 + compressed.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(header)
            .putInt(sequence)
            .putInt(compressed.size)
            .put(compressed)
            .array()
    }

    fun buildAudioChunkFrame(pcmBytes: ByteArray, sequence: Int, isLast: Boolean = false): ByteArray {
        val compressed = if (pcmBytes.isNotEmpty()) gzip(pcmBytes) else ByteArray(0)
        val compression = if (compressed.isNotEmpty()) COMPRESS_GZIP else COMPRESS_NONE
        val seqVal = if (isLast) -kotlin.math.abs(sequence).coerceAtLeast(1) else kotlin.math.abs(sequence).coerceAtLeast(1)
        val header = buildHeader(
            messageType = MSG_AUDIO_ONLY_REQUEST,
            flags = if (isLast) FLAG_NEG_WITH_SEQ else FLAG_POS_SEQ,
            serialization = SERIAL_NONE,
            compression = compression
        )
        return ByteBuffer.allocate(header.size + 4 + 4 + compressed.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(header)
            .putInt(seqVal)
            .putInt(compressed.size)
            .put(compressed)
            .array()
    }

    fun parseServerFrame(bytes: ByteArray): VolcServerFrame {
        if (bytes.size < 4) return VolcServerFrame.Unknown

        val headerLen = (bytes[0].toInt() and 0x0F).coerceAtLeast(1) * 4
        if (bytes.size < headerLen) return VolcServerFrame.Unknown

        val messageType = (bytes[1].toInt() ushr 4) and 0x0F
        val flags = bytes[1].toInt() and 0x0F
        val compression = bytes[2].toInt() and 0x0F

        val buf = ByteBuffer.wrap(bytes, headerLen, bytes.size - headerLen).order(ByteOrder.BIG_ENDIAN)

        return when (messageType) {
            MSG_FULL_SERVER_RESPONSE -> {
                var seq: Int? = null
                val hasSequence = (flags and 0x01) != 0
                val isLast = (flags and 0x02) != 0
                if (hasSequence && buf.remaining() >= 4) {
                    seq = buf.int
                }
                if (buf.remaining() < 4) {
                    return VolcServerFrame.FullResponse(seq, isLast, "")
                }
                val payloadSize = buf.int.coerceIn(0, buf.remaining())
                val raw = ByteArray(payloadSize)
                buf.get(raw)
                val decoded = if (compression == COMPRESS_GZIP) gunzip(raw) else raw
                VolcServerFrame.FullResponse(
                    sequence = seq,
                    isLast = isLast || (seq != null && seq < 0),
                    jsonText = decoded.toString(Charsets.UTF_8)
                )
            }

            MSG_SERVER_ERROR -> {
                val errCode = if (buf.remaining() >= 4) buf.int else -1
                val msgBytes = if (buf.remaining() >= 4) {
                    val msgSize = buf.int.coerceIn(0, buf.remaining())
                    ByteArray(msgSize).also { buf.get(it) }
                } else {
                    ByteArray(buf.remaining()).also { buf.get(it) }
                }
                val decoded = if (compression == COMPRESS_GZIP) gunzip(msgBytes) else msgBytes
                VolcServerFrame.ErrorResponse(errCode, decoded.toString(Charsets.UTF_8))
            }

            MSG_SERVER_ACK -> {
                val seq = if (buf.remaining() >= 4) buf.int else null
                VolcServerFrame.Ack(seq)
            }

            else -> VolcServerFrame.Unknown
        }
    }

    /**
     * Supports all Volcengine Speech Console credential styles:
     * 1. Explicit App ID + Access Token (`X-Api-App-Key` + `X-Api-Access-Key`)
     * 2. Combined `appId:accessToken` pasted into apiKey
     * 3. Unified single API Key (`X-Api-Key`)
     */
    fun applyAuthHeaders(
        builder: Request.Builder,
        config: AsrProviderConfig,
        connectId: String,
        defaultResourceId: String,
        isHttpFlash: Boolean = false
    ) {
        val cleanAppId = config.appId.trim()
        val cleanKey = config.apiKey.trim()

        if (cleanAppId.isNotBlank()) {
            builder.addHeader("X-Api-App-Key", cleanAppId)
            builder.addHeader("X-Api-Access-Key", cleanKey)
        } else if (cleanKey.contains(":")) {
            val idx = cleanKey.indexOf(':')
            val splitApp = cleanKey.substring(0, idx).trim()
            val splitToken = cleanKey.substring(idx + 1).trim()
            if (splitApp.isNotBlank() && splitToken.isNotBlank()) {
                builder.addHeader("X-Api-App-Key", splitApp)
                builder.addHeader("X-Api-Access-Key", splitToken)
            } else {
                builder.addHeader("X-Api-Key", cleanKey)
            }
        } else {
            builder.addHeader("X-Api-Key", cleanKey)
        }

        val resourceId = config.model.trim().ifBlank { defaultResourceId }
        builder.addHeader("X-Api-Resource-Id", resourceId)
        if (isHttpFlash) {
            builder.addHeader("X-Api-Request-Id", connectId)
            builder.addHeader("X-Api-Sequence", "-1")
        } else {
            builder.addHeader("X-Api-Connect-Id", connectId)
        }
    }

    fun buildStreamingInitPayload(config: AsrProviderConfig): String {
        val lang = config.language.trim()
        val useExplicitLang = lang.isNotEmpty() &&
            !lang.equals("auto", ignoreCase = true) &&
            !lang.equals("zh", ignoreCase = true) &&
            !lang.equals("zh-CN", ignoreCase = true)

        return buildJsonObject {
            putJsonObject("user") {
                put("uid", "c1pro_open_android")
            }
            putJsonObject("audio") {
                put("format", "pcm")
                put("codec", "raw")
                put("rate", 16000)
                put("bits", 16)
                put("channel", 1)
                if (useExplicitLang) {
                    put("language", lang)
                }
            }
            putJsonObject("request") {
                put("model_name", "bigmodel")
                put("enable_itn", true)
                put("enable_punc", config.enablePunctuation)
                put("enable_ddc", true)
                put("show_utterances", true)
                put("result_type", "full")
                put("end_window_size", 800)
                if (config.hotwords.isNotBlank()) {
                    putJsonObject("corpus") {
                        val words = config.hotwords.split(",", "，", "\n")
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .take(50)
                        if (words.isNotEmpty()) {
                            put("context", "{\"hotwords\":[${words.joinToString(",") { "{\"word\":\"${it.replace("\"", "")}\"}" }}]}")
                        }
                    }
                }
            }
        }.toString()
    }

    fun parseUtterancesFromJson(
        root: JsonObject,
        speakerPrefix: String,
        defaultDefinite: Boolean = true
    ): Pair<String, List<VolcUtterance>> {
        val resultObj = root["result"]?.jsonObject ?: root
        val fullText = resultObj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val uttArray = resultObj["utterances"]?.jsonArray ?: return fullText to emptyList()

        val list = uttArray.mapNotNull { elem ->
            val obj = elem.jsonObject
            val text = obj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val startMs = obj["start_time"]?.jsonPrimitive?.longOrNull ?: 0L
            val endMs = obj["end_time"]?.jsonPrimitive?.longOrNull ?: startMs
            val definite = obj["definite"]?.jsonPrimitive?.booleanOrNull ?: defaultDefinite

            val rawSpeaker = obj["additions"]?.jsonObject?.get("speaker")?.jsonPrimitive?.contentOrNull
                ?: obj["speaker"]?.jsonPrimitive?.contentOrNull
            val speakerLabel = if (!rawSpeaker.isNullOrBlank()) {
                val num = rawSpeaker.toIntOrNull()
                if (num != null) "$speakerPrefix $num" else rawSpeaker
            } else {
                ""
            }
            VolcUtterance(text, startMs, endMs.coerceAtLeast(startMs), definite, speakerLabel)
        }
        return fullText to list
    }
}

/**
 * Volcengine Doubao BigModel Real-Time WebSocket Streaming ASR client (SAUC v3).
 * Default endpoint: wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async
 */
class VolcengineRealtimeAsrClient(
    private val config: AsrProviderConfig,
    private val speakerPrefix: String = "说话人",
    private val okHttpClient: OkHttpClient = defaultWsClient()
) : StreamingAsrClient {

    companion object {
        private const val CHUNK_BYTES = 6400 // 200 ms of 16kHz 16-bit mono PCM (Volcengine recommended)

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

    private val connectId = UUID.randomUUID().toString()
    private val readyToSend = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    private val seqCounter = AtomicInteger(1)
    private val pcmAccumulator = ByteArrayOutputStream()
    private val preOpenQueue = ConcurrentLinkedQueue<ByteArray>()
    private var webSocket: WebSocket? = null

    // Track committed utterances so cumulative server responses never emit duplicate lines
    private var committedUtteranceCount = 0
    private var lastPartialText = ""
    private var lastPartialStartMs = 0L
    private var lastPartialEndMs = 0L
    private var lastPartialSpeaker = ""

    override fun start() {
        if (config.apiKey.isBlank()) {
            _events.tryEmit(AsrEvent.Error("请先在「设置 -> 语音转写引擎」填写火山引擎 Access Token / API Key"))
            return
        }
        stopped.set(false)
        readyToSend.set(false)
        seqCounter.set(1)
        committedUtteranceCount = 0
        lastPartialText = ""
        preOpenQueue.clear()
        synchronized(pcmAccumulator) { pcmAccumulator.reset() }

        val url = config.endpointUrl.trim().ifBlank {
            "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async"
        }
        val reqBuilder = Request.Builder().url(url)
        VolcengineAsrProtocol.applyAuthHeaders(
            builder = reqBuilder,
            config = config,
            connectId = connectId,
            defaultResourceId = VolcengineAsrProtocol.DEFAULT_STREAMING_RESOURCE_ID,
            isHttpFlash = false
        )

        webSocket = okHttpClient.newWebSocket(reqBuilder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val initJson = VolcengineAsrProtocol.buildStreamingInitPayload(config)
                val initFrame = VolcengineAsrProtocol.buildFullClientRequestFrame(initJson, sequence = seqCounter.getAndIncrement())
                webSocket.send(initFrame.toByteString(0, initFrame.size))
                readyToSend.set(true)
                _events.tryEmit(AsrEvent.Connected(config.name))
                flushPreOpenQueue(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleServerBinary(bytes.toByteArray())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.isNotBlank()) {
                    handleServerJson(text, isLast = false)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!stopped.get()) {
                    val apiCode = response?.header("X-Api-Status-Code")
                    val apiMsg = response?.header("X-Api-Message")
                    val detail = when {
                        !apiCode.isNullOrBlank() || !apiMsg.isNullOrBlank() ->
                            " [$apiCode] ${apiMsg ?: t.message.orEmpty()}"
                        response != null -> " (HTTP ${response.code}): ${t.message}"
                        else -> ": ${t.message}"
                    }
                    _events.tryEmit(AsrEvent.Error("火山引擎连接失败$detail"))
                    _events.tryEmit(AsrEvent.Closed)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _events.tryEmit(AsrEvent.Closed)
            }
        })
    }

    private fun handleServerBinary(raw: ByteArray) {
        when (val frame = VolcengineAsrProtocol.parseServerFrame(raw)) {
            is VolcServerFrame.FullResponse -> {
                if (frame.jsonText.isNotBlank()) {
                    handleServerJson(frame.jsonText, frame.isLast)
                } else if (frame.isLast) {
                    flushPendingPartialAsFinal()
                    webSocket?.close(1000, "finished")
                }
            }

            is VolcServerFrame.ErrorResponse -> {
                _events.tryEmit(AsrEvent.Error("火山引擎 (${frame.errorCode}): ${frame.message}"))
            }

            is VolcServerFrame.Ack, VolcServerFrame.Unknown -> Unit
        }
    }

    private fun handleServerJson(rawJson: String, isLast: Boolean) {
        try {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val (fullText, utterances) = VolcengineAsrProtocol.parseUtterancesFromJson(
                root = root,
                speakerPrefix = speakerPrefix,
                defaultDefinite = false
            )

            if (utterances.isNotEmpty()) {
                if (utterances.size < committedUtteranceCount) {
                    committedUtteranceCount = 0
                }
                // Emit newly finalized utterances once
                while (committedUtteranceCount < utterances.size && utterances[committedUtteranceCount].definite) {
                    val u = utterances[committedUtteranceCount]
                    committedUtteranceCount++
                    lastPartialText = ""
                    _events.tryEmit(AsrEvent.FinalResult(u.text, u.startMs, u.endMs, u.speakerLabel))
                }

                // Remaining non-definite utterances form live partial text
                val pending = utterances.drop(committedUtteranceCount)
                if (pending.isNotEmpty()) {
                    val joined = pending.joinToString("") { it.text }.trim()
                    val first = pending.first()
                    val last = pending.last()
                    lastPartialText = joined
                    lastPartialStartMs = first.startMs
                    lastPartialEndMs = last.endMs
                    lastPartialSpeaker = first.speakerLabel
                    if (isLast) {
                        committedUtteranceCount = utterances.size
                        lastPartialText = ""
                        _events.tryEmit(AsrEvent.FinalResult(joined, first.startMs, last.endMs, first.speakerLabel))
                    } else if (config.interimResults && joined.isNotEmpty()) {
                        _events.tryEmit(AsrEvent.PartialResult(joined, first.startMs, first.speakerLabel))
                    }
                }
            } else if (fullText.isNotEmpty()) {
                if (isLast) {
                    lastPartialText = ""
                    _events.tryEmit(AsrEvent.FinalResult(fullText, 0L, 0L, ""))
                } else if (config.interimResults) {
                    lastPartialText = fullText
                    _events.tryEmit(AsrEvent.PartialResult(fullText, 0L, ""))
                }
            }

            if (isLast) {
                flushPendingPartialAsFinal()
                webSocket?.close(1000, "finished")
            }
        } catch (_: Exception) {
        }
    }

    private fun flushPendingPartialAsFinal() {
        val tail = lastPartialText.trim()
        if (tail.isNotEmpty()) {
            lastPartialText = ""
            _events.tryEmit(AsrEvent.FinalResult(tail, lastPartialStartMs, lastPartialEndMs, lastPartialSpeaker))
        }
    }

    override fun feedPcm(pcm16Le: ByteArray) {
        if (stopped.get() || pcm16Le.isEmpty()) return
        val readyChunks = mutableListOf<ByteArray>()
        synchronized(pcmAccumulator) {
            pcmAccumulator.write(pcm16Le)
            if (pcmAccumulator.size() >= CHUNK_BYTES) {
                val all = pcmAccumulator.toByteArray()
                pcmAccumulator.reset()
                var offset = 0
                while (offset + CHUNK_BYTES <= all.size) {
                    readyChunks.add(all.copyOfRange(offset, offset + CHUNK_BYTES))
                    offset += CHUNK_BYTES
                }
                if (offset < all.size) {
                    pcmAccumulator.write(all, offset, all.size - offset)
                }
            }
        }

        val ws = webSocket
        for (chunk in readyChunks) {
            if (!readyToSend.get() || ws == null) {
                if (preOpenQueue.size < 30) preOpenQueue.add(chunk)
            } else {
                sendAudioFrame(ws, chunk, isLast = false)
            }
        }
    }

    private fun flushPreOpenQueue(ws: WebSocket) {
        while (true) {
            val chunk = preOpenQueue.poll() ?: break
            sendAudioFrame(ws, chunk, isLast = false)
        }
    }

    private fun sendAudioFrame(ws: WebSocket, pcm: ByteArray, isLast: Boolean) {
        val seq = seqCounter.getAndIncrement()
        val frame = VolcengineAsrProtocol.buildAudioChunkFrame(pcm, sequence = seq, isLast = isLast)
        ws.send(frame.toByteString(0, frame.size))
    }

    override fun stop() {
        if (stopped.getAndSet(true)) return
        val ws = webSocket
        val remaining = synchronized(pcmAccumulator) {
            val b = pcmAccumulator.toByteArray()
            pcmAccumulator.reset()
            b
        }
        if (ws != null && readyToSend.get()) {
            sendAudioFrame(ws, remaining, isLast = true)
        } else {
            ws?.cancel()
            _events.tryEmit(AsrEvent.Closed)
        }
        preOpenQueue.clear()
    }
}

/**
 * Volcengine Doubao Audio File Recognition 2.0 (volc.seedasr.auc via /submit + /query)
 * AND legacy/turbo Flash sync recognition (volc.bigasr.auc_turbo via /recognize/flash).
 * Uploads Base64 WAV chunks directly without requiring OSS/TOS object storage,
 * supporting multi-language/dialect recognition + speaker diarization (`enable_speaker_info`).
 */
object VolcengineFlashBatchTranscriber {

    private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun transcribeWavFile(
        config: AsrProviderConfig,
        wavFile: File,
        speakerPrefix: String = "说话人",
        preprocessConfig: AudioPreprocessConfig? = null,
        onProgress: (Float) -> Unit = {}
    ): Result<List<BatchTranscriptSegment>> = withContext(Dispatchers.IO) {
        if (!wavFile.exists()) return@withContext Result.failure(IllegalArgumentException("音频文件不存在"))
        if (config.apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("请先在「设置 -> 语音转写引擎」填写火山引擎 API Key / Access Token"))
        }

        val client = defaultHttpClient()
        val json = Json { ignoreUnknownKeys = true }

        try {
            val allBytes = wavFile.readBytes()
            if (allBytes.size <= 44) {
                return@withContext Result.failure(IllegalStateException("音频内容为空"))
            }
            val pcmData = allBytes.copyOfRange(44, allBytes.size)
            val bytesPerSec = 32_000 // 16kHz 16-bit mono
            // Keep each Base64 WAV chunk <= 5 minutes (~9.6 MB raw -> ~12.8 MB Base64) safely under API gateway limits
            val maxChunkBytes = 5 * 60 * bytesPerSec
            val totalChunks = ((pcmData.size + maxChunkBytes - 1) / maxChunkBytes).coerceAtLeast(1)

            val allSegments = mutableListOf<BatchTranscriptSegment>()
            for (idx in 0 until totalChunks) {
                val startByte = idx * maxChunkBytes
                val endByte = minOf(pcmData.size, startByte + maxChunkBytes)
                val rawSlice = pcmData.copyOfRange(startByte, endByte)
                val asrSlice = AudioPreprocessor.preprocessPcmForAsrIfNeeded(rawSlice, preprocessConfig)
                val baseOffsetMs = (startByte.toLong() * 1000L) / bytesPerSec
                val wavChunk = OpenAiChunkStreamingAsrClient.wrapPcmAsWav(asrSlice)
                val segs = transcribeWavBytes(config, wavChunk, baseOffsetMs, speakerPrefix, client, json)
                allSegments.addAll(segs)
                onProgress((idx + 1).toFloat() / totalChunks.toFloat())
            }
            Result.success(allSegments)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal suspend fun transcribeWavBytes(
        config: AsrProviderConfig,
        wavBytes: ByteArray,
        baseOffsetMs: Long,
        speakerPrefix: String,
        client: OkHttpClient,
        json: Json
    ): List<BatchTranscriptSegment> {
        val url = config.endpointUrl.trim().ifBlank {
            "https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit"
        }
        val isSyncFlash = url.contains("/recognize/flash", ignoreCase = true)
        val defaultResId = if (isSyncFlash) {
            VolcengineAsrProtocol.DEFAULT_FLASH_RESOURCE_ID
        } else {
            VolcengineAsrProtocol.DEFAULT_FILE_RESOURCE_ID
        }

        val b64 = Base64.getEncoder().encodeToString(wavBytes)
        val lang = config.language.trim()
        val useExplicitLang = lang.isNotEmpty() && !lang.equals("auto", ignoreCase = true)

        val payload = buildJsonObject {
            putJsonObject("user") {
                put("uid", "c1pro_open_android")
            }
            putJsonObject("audio") {
                put("data", b64)
                put("format", "wav")
                if (useExplicitLang) {
                    put("language", if (lang.equals("zh", ignoreCase = true)) "zh-CN" else lang)
                }
            }
            putJsonObject("request") {
                put("model_name", "bigmodel")
                put("enable_itn", true)
                put("enable_punc", config.enablePunctuation)
                put("show_utterances", true)
                if (config.enableDiarization) {
                    put("enable_speaker_info", true)
                }
            }
        }.toString()

        val requestId = UUID.randomUUID().toString()
        val reqBuilder = Request.Builder()
            .url(url)
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))

        VolcengineAsrProtocol.applyAuthHeaders(
            builder = reqBuilder,
            config = config,
            connectId = requestId,
            defaultResourceId = defaultResId,
            isHttpFlash = true
        )

        var submitLogId: String? = null
        var finalBody = ""
        client.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val statusCode = resp.header("X-Api-Status-Code").orEmpty()
            val apiMsg = resp.header("X-Api-Message").orEmpty()
            submitLogId = resp.header("X-Tt-Logid")
            if (!resp.isSuccessful) {
                throw IllegalStateException("火山引擎 HTTP ${resp.code}: ${apiMsg.ifBlank { body.take(200) }}")
            }
            if (statusCode == "20000003") return emptyList()
            if (statusCode.isNotBlank() && statusCode != "20000000") {
                throw IllegalStateException("火山引擎 [$statusCode]: ${apiMsg.ifBlank { body.take(200) }}")
            }
            finalBody = body
        }

        // If async AUC 2.0 (/submit), poll /query until status == 20000000
        if (!isSyncFlash) {
            val queryUrl = VolcengineAsrProtocol.deriveQueryUrl(url)
            var done = false
            for (attempt in 0 until 160) {
                delay(if (attempt == 0) 900L else 1500L)
                val qBuilder = Request.Builder()
                    .url(queryUrl)
                    .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
                VolcengineAsrProtocol.applyAuthHeaders(
                    builder = qBuilder,
                    config = config,
                    connectId = requestId,
                    defaultResourceId = defaultResId,
                    isHttpFlash = true
                )
                submitLogId?.takeIf { it.isNotBlank() }?.let { qBuilder.addHeader("X-Tt-Logid", it) }

                client.newCall(qBuilder.build()).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val statusCode = resp.header("X-Api-Status-Code").orEmpty()
                    val apiMsg = resp.header("X-Api-Message").orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("火山引擎查询失败 HTTP ${resp.code}: ${apiMsg.ifBlank { body.take(200) }}")
                    }
                    when (statusCode) {
                        "20000001", "20000002" -> Unit // processing or queued -> continue polling
                        "20000003" -> return emptyList() // silence
                        "20000000", "" -> {
                            finalBody = body
                            done = true
                        }
                        else -> throw IllegalStateException("火山引擎 [$statusCode]: ${apiMsg.ifBlank { body.take(200) }}")
                    }
                }
                if (done) break
            }
            if (!done) {
                throw IllegalStateException("火山引擎录音文件识别超时，请稍后重试")
            }
        }

        if (finalBody.isBlank()) return emptyList()
        val root = json.parseToJsonElement(finalBody).jsonObject
        val (fullText, utterances) = VolcengineAsrProtocol.parseUtterancesFromJson(root, speakerPrefix)
        if (utterances.isNotEmpty()) {
            return utterances.map { u ->
                BatchTranscriptSegment(
                    startMs = baseOffsetMs + u.startMs,
                    endMs = baseOffsetMs + u.endMs,
                    text = u.text,
                    speakerLabel = u.speakerLabel
                )
            }
        }
        return if (fullText.isNotEmpty()) {
            val estMs = ((wavBytes.size - 44).coerceAtLeast(0).toLong() * 1000L) / 32_000L
            listOf(BatchTranscriptSegment(baseOffsetMs, baseOffsetMs + estMs, fullText))
        } else {
            emptyList()
        }
    }
}

/**
 * Chunked streaming adapter when user chooses Volcengine AUC Flash as live recording engine.
 */
class VolcengineFlashChunkStreamingAsrClient(
    private val config: AsrProviderConfig,
    private val speakerPrefix: String = "说话人",
    private val okHttpClient: OkHttpClient = OpenAiChunkStreamingAsrClient.defaultHttpClient()
) : StreamingAsrClient {

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _events = MutableSharedFlow<AsrEvent>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val events: Flow<AsrEvent> = _events.asSharedFlow()

    private val buffer = ByteArrayOutputStream()
    private val stopped = AtomicBoolean(false)
    private var processedMs: Long = 0L

    override fun start() {
        if (config.apiKey.isBlank()) {
            _events.tryEmit(AsrEvent.Error("请先在「设置 -> 语音转写引擎」填写火山引擎 Access Token / API Key"))
            return
        }
        stopped.set(false)
        processedMs = 0L
        synchronized(buffer) { buffer.reset() }
        _events.tryEmit(AsrEvent.Connected(config.name))
    }

    override fun feedPcm(pcm16Le: ByteArray) {
        if (stopped.get() || pcm16Le.isEmpty()) return
        val bytesPerSec = 32_000
        val chunkThreshold = config.chunkSeconds.coerceIn(3, 20) * bytesPerSec
        var toSend: ByteArray? = null
        var startMs = 0L

        synchronized(buffer) {
            buffer.write(pcm16Le)
            if (buffer.size() >= chunkThreshold) {
                toSend = buffer.toByteArray()
                buffer.reset()
                startMs = processedMs
                processedMs += (toSend!!.size.toLong() * 1000L) / bytesPerSec
            }
        }

        toSend?.let { pcm -> dispatchChunk(pcm, startMs, closeAfter = false) }
    }

    override fun stop() {
        if (stopped.getAndSet(true)) return
        val remaining = synchronized(buffer) {
            val b = buffer.toByteArray()
            buffer.reset()
            b
        }
        if (remaining.size >= 16_000) {
            dispatchChunk(remaining, processedMs, closeAfter = true)
        } else {
            _events.tryEmit(AsrEvent.Closed)
            scope.cancel()
        }
    }

    private fun dispatchChunk(pcm: ByteArray, baseMs: Long, closeAfter: Boolean) {
        scope.launch {
            try {
                if (OpenAiChunkStreamingAsrClient.computeRms(pcm) > 0.0018) {
                    val wav = OpenAiChunkStreamingAsrClient.wrapPcmAsWav(pcm)
                    val segs = VolcengineFlashBatchTranscriber.transcribeWavBytes(
                        config = config,
                        wavBytes = wav,
                        baseOffsetMs = baseMs,
                        speakerPrefix = speakerPrefix,
                        client = okHttpClient,
                        json = json
                    )
                    for (seg in segs) {
                        if (seg.text.isNotBlank()) {
                            _events.tryEmit(AsrEvent.FinalResult(seg.text, seg.startMs, seg.endMs, seg.speakerLabel))
                        }
                    }
                }
            } catch (e: Exception) {
                _events.tryEmit(AsrEvent.Error(e.message ?: "火山引擎转写失败"))
            } finally {
                if (closeAfter) {
                    _events.tryEmit(AsrEvent.Closed)
                    scope.cancel()
                }
            }
        }
    }
}
