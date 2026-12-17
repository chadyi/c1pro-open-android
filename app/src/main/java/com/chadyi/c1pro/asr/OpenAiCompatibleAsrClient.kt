package com.chadyi.c1pro.asr

import com.chadyi.c1pro.audio.AudioPreprocessConfig
import com.chadyi.c1pro.audio.AudioPreprocessor
import com.chadyi.c1pro.data.settings.AsrProviderConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

data class BatchTranscriptSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speakerLabel: String = ""
)

/**
 * OpenAI-compatible chunked streaming ASR client (works with OpenAI Whisper, gpt-4o-transcribe,
 * SiliconFlow SenseVoiceSmall, Groq Whisper, or self-hosted Faster-Whisper).
 */
class OpenAiChunkStreamingAsrClient(
    private val config: AsrProviderConfig,
    private val okHttpClient: OkHttpClient = defaultHttpClient()
) : StreamingAsrClient {

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val BYTES_PER_SEC = SAMPLE_RATE * 2 // 16-bit mono

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        fun wrapPcmAsWav(pcm: ByteArray, sampleRate: Int = 16000, channels: Int = 1): ByteArray {
            val byteRate = sampleRate * channels * 2
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36 + pcm.size)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(1)
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort((channels * 2).toShort())
            header.putShort(16)
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(pcm.size)
            return header.array() + pcm
        }

        fun computeRms(pcm: ByteArray): Double {
            if (pcm.size < 2) return 0.0
            var sumSq = 0.0
            val count = pcm.size / 2
            for (i in 0 until count) {
                val lo = pcm[i * 2].toInt() and 0xFF
                val hi = pcm[i * 2 + 1].toInt()
                val sample = (hi shl 8) or lo
                sumSq += sample.toDouble() * sample.toDouble()
            }
            return sqrt(sumSq / count) / 32768.0
        }
    }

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
        if (config.apiKey.isBlank() && !config.endpointUrl.startsWith("http://127.0.0.1") && !config.endpointUrl.startsWith("http://localhost")) {
            _events.tryEmit(AsrEvent.Error("请先在「设置 -> 语音转写引擎」填写 ${config.name} 的 API Key"))
            return
        }
        stopped.set(false)
        processedMs = 0L
        synchronized(buffer) { buffer.reset() }
        _events.tryEmit(AsrEvent.Connected(config.name))
    }

    override fun feedPcm(pcm16Le: ByteArray) {
        if (stopped.get() || pcm16Le.isEmpty()) return
        val chunkThresholdBytes = (config.chunkSeconds.coerceIn(3, 20)) * BYTES_PER_SEC
        var chunkToUpload: ByteArray? = null
        var chunkStartMs = 0L
        var chunkEndMs = 0L

        synchronized(buffer) {
            buffer.write(pcm16Le)
            if (buffer.size() >= chunkThresholdBytes) {
                chunkToUpload = buffer.toByteArray()
                buffer.reset()
                chunkStartMs = processedMs
                val durationMs = (chunkToUpload!!.size.toLong() * 1000L) / BYTES_PER_SEC
                processedMs += durationMs
                chunkEndMs = processedMs
            }
        }

        chunkToUpload?.let { pcm ->
            dispatchChunk(pcm, chunkStartMs, chunkEndMs)
        }
    }

    override fun stop() {
        if (stopped.getAndSet(true)) return
        val remaining = synchronized(buffer) {
            val bytes = buffer.toByteArray()
            buffer.reset()
            bytes
        }
        if (remaining.size >= BYTES_PER_SEC / 2) {
            val startMs = processedMs
            val endMs = startMs + (remaining.size.toLong() * 1000L) / BYTES_PER_SEC
            dispatchChunk(remaining, startMs, endMs, closeAfter = true)
        } else {
            _events.tryEmit(AsrEvent.Closed)
            scope.cancel()
        }
    }

    private fun dispatchChunk(pcm: ByteArray, startMs: Long, endMs: Long, closeAfter: Boolean = false) {
        scope.launch {
            try {
                // Skip pure dead silence (lowered from 0.004 to 0.0018 for quiet mics)
                if (computeRms(pcm) > 0.0018) {
                    val wavBytes = wrapPcmAsWav(pcm)
                    val segments = BatchAsrTranscriber.transcribeWavBytes(config, wavBytes, startMs, okHttpClient, json)
                    for (seg in segments) {
                        if (seg.text.isNotBlank()) {
                            _events.tryEmit(AsrEvent.FinalResult(seg.text, seg.startMs, seg.endMs, seg.speakerLabel))
                        }
                    }
                }
            } catch (e: Exception) {
                _events.tryEmit(AsrEvent.Error("${config.name}: ${e.message}"))
            } finally {
                if (closeAfter) {
                    _events.tryEmit(AsrEvent.Closed)
                    scope.cancel()
                }
            }
        }
    }
}

/**
 * Full-file batch transcriber for synced/imported recordings (automatically splits large WAV files
 * into safe chunks under 18 MB to stay within OpenAI/Groq/SiliconFlow upload limits).
 */
object BatchAsrTranscriber {

    suspend fun transcribeWavFile(
        config: AsrProviderConfig,
        wavFile: File,
        preprocessConfig: AudioPreprocessConfig? = null,
        onProgress: (Float) -> Unit = {}
    ): Result<List<BatchTranscriptSegment>> = withContext(Dispatchers.IO) {
        if (!wavFile.exists()) return@withContext Result.failure(IllegalArgumentException("音频文件不存在"))
        if (config.apiKey.isBlank() && !config.endpointUrl.contains("127.0.0.1") && !config.endpointUrl.contains("localhost")) {
            return@withContext Result.failure(IllegalStateException("请先在设置中填写离线转写引擎的 API Key"))
        }

        val client = OpenAiChunkStreamingAsrClient.defaultHttpClient()
        val json = Json { ignoreUnknownKeys = true }

        try {
            val allBytes = wavFile.readBytes()
            if (allBytes.size <= 44) {
                return@withContext Result.failure(IllegalStateException("音频内容为空"))
            }

            // Detect PCM chunk layout (skip standard 44B WAV header)
            val pcmData = allBytes.copyOfRange(44, allBytes.size)
            val bytesPerSec = 32_000 // 16kHz 16-bit mono
            val maxChunkBytes = 10 * 60 * bytesPerSec // 10 minutes = 19.2 MB (< 25 MB API limit)
            val totalChunks = ((pcmData.size + maxChunkBytes - 1) / maxChunkBytes).coerceAtLeast(1)

            val allSegments = mutableListOf<BatchTranscriptSegment>()
            for (idx in 0 until totalChunks) {
                val startByte = idx * maxChunkBytes
                val endByte = minOf(pcmData.size, startByte + maxChunkBytes)
                val rawSlice = pcmData.copyOfRange(startByte, endByte)
                val asrSlice = AudioPreprocessor.preprocessPcmForAsrIfNeeded(rawSlice, preprocessConfig)
                val baseOffsetMs = (startByte.toLong() * 1000L) / bytesPerSec
                val wavChunk = OpenAiChunkStreamingAsrClient.wrapPcmAsWav(asrSlice)
                val segs = transcribeWavBytes(config, wavChunk, baseOffsetMs, client, json)
                allSegments.addAll(segs)
                onProgress((idx + 1).toFloat() / totalChunks.toFloat())
            }
            Result.success(allSegments)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun transcribeWavBytes(
        config: AsrProviderConfig,
        wavBytes: ByteArray,
        baseOffsetMs: Long,
        client: OkHttpClient,
        json: Json
    ): List<BatchTranscriptSegment> {
        val modelName = config.model.ifBlank { "whisper-1" }
        val useVerboseJson = modelName.contains("whisper", ignoreCase = true)
        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                "audio.wav",
                wavBytes.toRequestBody("audio/wav".toMediaType())
            )
            .addFormDataPart("model", modelName)
            .addFormDataPart("response_format", if (useVerboseJson) "verbose_json" else "json")

        if (config.language.isNotBlank()) {
            val lang = config.language.substringBefore("-").trim()
            if (lang.isNotEmpty()) bodyBuilder.addFormDataPart("language", lang)
        }
        if (config.hotwords.isNotBlank()) {
            bodyBuilder.addFormDataPart("prompt", config.hotwords.trim())
        }

        val reqBuilder = Request.Builder()
            .url(config.endpointUrl.trim())
            .post(bodyBuilder.build())
        if (config.apiKey.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer ${config.apiKey.trim()}")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}: ${respBody.take(200)}")
            }
            val root = json.parseToJsonElement(respBody).jsonObject
            val segArray = root["segments"]?.jsonArray
            if (segArray != null && segArray.isNotEmpty()) {
                return segArray.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val txt = obj["text"]?.jsonPrimitive?.content?.trim().orEmpty()
                    if (txt.isEmpty()) return@mapNotNull null
                    val sMs = baseOffsetMs + ((obj["start"]?.jsonPrimitive?.doubleOrNull ?: 0.0) * 1000.0).toLong()
                    val eMs = baseOffsetMs + ((obj["end"]?.jsonPrimitive?.doubleOrNull ?: 0.0) * 1000.0).toLong()
                    BatchTranscriptSegment(sMs, eMs.coerceAtLeast(sMs), txt)
                }
            }
            val fullText = root["text"]?.jsonPrimitive?.content?.trim().orEmpty()
            return if (fullText.isNotEmpty()) {
                val estDuration = ((wavBytes.size - 44).coerceAtLeast(0).toLong() * 1000L) / 32_000L
                listOf(BatchTranscriptSegment(baseOffsetMs, baseOffsetMs + estDuration, fullText))
            } else {
                emptyList()
            }
        }
    }
}
