package com.chadyi.c1pro.localmodel

import com.chadyi.c1pro.asr.AsrEvent
import com.chadyi.c1pro.asr.BatchTranscriptSegment
import com.chadyi.c1pro.asr.StreamingAsrClient
import com.chadyi.c1pro.data.db.SpeakerProfileEntity
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-device offline ASR engine powered by sherpa-onnx v2.0.4.
 * Supports SenseVoice, Paraformer, NVIDIA Parakeet TDT, and OpenAI Whisper downloaded at runtime.
 * Integrates Silero VAD + LocalVoiceprintEngine for 100% offline speech-to-text with speaker ID!
 */
class LocalOfflineAsrEngine(
    private val modelManager: LocalModelManager,
    private val voiceprintEngine: LocalVoiceprintEngine
) {

    @Volatile
    private var loadedModelId: String? = null
    @Volatile
    private var loadedLanguage: String? = null
    @Volatile
    private var recognizer: OfflineRecognizer? = null

    @Synchronized
    fun ensureRecognizer(modelId: String, language: String = "auto"): OfflineRecognizer? {
        val spec = ModelCatalog.byId(modelId) ?: return null
        val files = modelManager.resolveAsrFiles(modelId) ?: return null
        if (loadedModelId == modelId && loadedLanguage == language && recognizer != null) {
            return recognizer
        }
        release()

        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        val modelConfig = OfflineModelConfig(
            tokens = files.tokensFile.absolutePath,
            numThreads = threads,
            provider = "cpu",
            debug = false
        )

        when (spec.asrArch) {
            OfflineAsrArch.SENSE_VOICE -> {
                modelConfig.senseVoice = OfflineSenseVoiceModelConfig(
                    model = files.singleModelFile?.absolutePath ?: return null,
                    language = if (language.isBlank() || language == "auto") "" else language.substringBefore("-"),
                    useInverseTextNormalization = true
                )
            }

            OfflineAsrArch.PARAFORMER -> {
                modelConfig.paraformer = OfflineParaformerModelConfig(
                    model = files.singleModelFile?.absolutePath ?: return null
                )
            }

            OfflineAsrArch.NEMO_TRANSDUCER -> {
                modelConfig.modelType = "nemo_transducer"
                modelConfig.transducer = OfflineTransducerModelConfig(
                    encoder = files.encoderFile?.absolutePath ?: return null,
                    decoder = files.decoderFile?.absolutePath ?: return null,
                    joiner = files.joinerFile?.absolutePath ?: return null
                )
            }

            OfflineAsrArch.WHISPER -> {
                modelConfig.whisper = OfflineWhisperModelConfig(
                    encoder = files.encoderFile?.absolutePath ?: return null,
                    decoder = files.decoderFile?.absolutePath ?: return null,
                    language = language.substringBefore("-").ifBlank { "zh" },
                    task = "transcribe"
                )
            }

            null -> return null
        }

        return try {
            val cfg = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = modelConfig,
                decodingMethod = "greedy_search"
            )
            OfflineRecognizer(assetManager = null, config = cfg).also {
                recognizer = it
                loadedModelId = modelId
                loadedLanguage = language
            }
        } catch (_: Exception) {
            null
        }
    }

    fun createSileroVad(maxSpeechSec: Float = 12f): Vad? {
        val vadFile = modelManager.resolveSingleOnnxFile("silero_vad_int8") ?: return null
        return try {
            val cfg = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = vadFile.absolutePath,
                    threshold = 0.45f,
                    minSilenceDuration = 0.45f,
                    minSpeechDuration = 0.25f,
                    windowSize = 512,
                    maxSpeechDuration = maxSpeechSec
                ),
                sampleRate = 16000,
                numThreads = 1,
                provider = "cpu",
                debug = false
            )
            Vad(assetManager = null, config = cfg)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun decodeSamples(samples16k: FloatArray, modelId: String, language: String): String {
        if (samples16k.size < 2400) return ""
        val rec = ensureRecognizer(modelId, language) ?: return ""
        val stream = rec.createStream()
        return try {
            stream.acceptWaveform(samples16k, 16000)
            rec.decode(stream)
            rec.getResult(stream).text.trim()
        } catch (_: Exception) {
            ""
        } finally {
            stream.release()
        }
    }

    /**
     * Full-file offline transcription using downloaded sherpa-onnx ASR + Silero VAD + optional local voiceprint ID.
     */
    suspend fun transcribeWavFileLocally(
        wavFile: File,
        asrModelId: String,
        language: String,
        enableVoiceprint: Boolean,
        voiceprintModelId: String,
        enrolledProfiles: List<SpeakerProfileEntity>,
        voiceprintThreshold: Float,
        speakerPrefix: String,
        onProgress: (Float) -> Unit = {}
    ): Result<List<BatchTranscriptSegment>> = withContext(Dispatchers.IO) {
        if (!wavFile.exists() || wavFile.length() <= 44L) {
            return@withContext Result.failure(IllegalArgumentException("音频文件为空或不存在"))
        }
        val spec = ModelCatalog.byId(asrModelId)
            ?: return@withContext Result.failure(IllegalStateException("未选择有效的本地离线模型"))
        if (!modelManager.isModelInstalled(asrModelId)) {
            return@withContext Result.failure(IllegalStateException("请先在「设置 -> 离线模型下载中心」下载 ${spec.name}"))
        }
        if (ensureRecognizer(asrModelId, language) == null) {
            return@withContext Result.failure(IllegalStateException("无法初始化本地模型 ${spec.name}"))
        }

        val allBytes = wavFile.readBytes()
        val pcmBytes = allBytes.copyOfRange(44, allBytes.size)
        val allSamples = VoiceprintMath.pcm16LeToFloatArray(pcmBytes)
        if (allSamples.isEmpty()) return@withContext Result.success(emptyList())

        val useVp = enableVoiceprint && voiceprintEngine.isReady(voiceprintModelId)
        val clusterer = if (useVp) {
            voiceprintEngine.buildSessionClusterer(enrolledProfiles, voiceprintThreshold, speakerPrefix)
        } else {
            null
        }

        val segments = mutableListOf<BatchTranscriptSegment>()
        val vad = createSileroVad(maxSpeechSec = 14f)

        try {
            if (vad != null) {
                val windowSize = 512
                var offset = 0
                val totalSamples = allSamples.size
                while (offset + windowSize <= totalSamples) {
                    val slice = allSamples.copyOfRange(offset, offset + windowSize)
                    vad.acceptWaveform(slice)
                    offset += windowSize

                    while (!vad.empty()) {
                        val seg = vad.front()
                        vad.pop()
                        val startMs = (seg.start * 1000L) / 16000L
                        val endMs = startMs + (seg.samples.size * 1000L) / 16000L
                        val text = decodeSamples(seg.samples, asrModelId, language)
                        if (text.isNotBlank()) {
                            val spkLabel = identifySpeakerLabel(seg.samples, useVp, voiceprintModelId, clusterer)
                            segments.add(BatchTranscriptSegment(startMs, endMs, text, spkLabel))
                        }
                    }
                    if (offset % (16000 * 5) < windowSize) {
                        onProgress((offset.toFloat() / totalSamples).coerceIn(0.05f, 0.95f))
                    }
                }
                vad.flush()
                while (!vad.empty()) {
                    val seg = vad.front()
                    vad.pop()
                    val startMs = (seg.start * 1000L) / 16000L
                    val endMs = startMs + (seg.samples.size * 1000L) / 16000L
                    val text = decodeSamples(seg.samples, asrModelId, language)
                    if (text.isNotBlank()) {
                        val spkLabel = identifySpeakerLabel(seg.samples, useVp, voiceprintModelId, clusterer)
                        segments.add(BatchTranscriptSegment(startMs, endMs, text, spkLabel))
                    }
                }
            } else {
                // Fallback fixed 10-second windows if Silero VAD isn't downloaded yet
                val step = 16000 * 10
                var pos = 0
                while (pos < allSamples.size) {
                    val end = minOf(allSamples.size, pos + step)
                    val chunk = allSamples.copyOfRange(pos, end)
                    val startMs = (pos.toLong() * 1000L) / 16000L
                    val endMs = (end.toLong() * 1000L) / 16000L
                    val text = decodeSamples(chunk, asrModelId, language)
                    if (text.isNotBlank()) {
                        val spkLabel = identifySpeakerLabel(chunk, useVp, voiceprintModelId, clusterer)
                        segments.add(BatchTranscriptSegment(startMs, endMs, text, spkLabel))
                    }
                    pos = end
                    onProgress((pos.toFloat() / allSamples.size).coerceIn(0.05f, 0.98f))
                }
            }
            onProgress(1f)
            Result.success(segments)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            vad?.release()
        }
    }

    private fun identifySpeakerLabel(
        samples: FloatArray,
        useVp: Boolean,
        voiceprintModelId: String,
        clusterer: OnlineSpeakerClusterer?
    ): String {
        if (!useVp || clusterer == null) return ""
        val emb = voiceprintEngine.extractEmbedding(samples, voiceprintModelId) ?: return ""
        return clusterer.identify(emb).speakerLabel
    }

    @Synchronized
    fun release() {
        try {
            recognizer?.release()
        } catch (_: Exception) {
        }
        recognizer = null
        loadedModelId = null
        loadedLanguage = null
    }
}

/**
 * Real-time pseudo-streaming local ASR client for live recording (C1 Pro BLE or Phone Mic):
 * Uses Silero VAD (or 4-second sliding chunks if VAD not downloaded) + local sherpa-onnx ASR
 * + live on-device voiceprint identification!
 */
class LocalSherpaStreamingAsrClient(
    private val localAsrEngine: LocalOfflineAsrEngine,
    private val voiceprintEngine: LocalVoiceprintEngine,
    private val asrModelId: String,
    private val language: String,
    private val enableVoiceprint: Boolean,
    private val voiceprintModelId: String,
    private val enrolledProfiles: List<SpeakerProfileEntity>,
    private val voiceprintThreshold: Float,
    private val speakerPrefix: String
) : StreamingAsrClient {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _events = MutableSharedFlow<AsrEvent>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val events: Flow<AsrEvent> = _events.asSharedFlow()

    private val stopped = AtomicBoolean(false)
    private val pcmAccumulator = ByteArrayOutputStream()
    private var vad: Vad? = null
    private var clusterer: OnlineSpeakerClusterer? = null
    private var useVp: Boolean = false
    private var totalFedSamples: Long = 0L

    override fun start() {
        stopped.set(false)
        totalFedSamples = 0L
        synchronized(pcmAccumulator) { pcmAccumulator.reset() }

        scope.launch {
            val spec = ModelCatalog.byId(asrModelId)
            val rec = localAsrEngine.ensureRecognizer(asrModelId, language)
            if (rec == null || spec == null) {
                _events.tryEmit(
                    AsrEvent.Error("本地模型尚未下载，请前往「设置 -> 离线模型中心」一键下载 ${spec?.name ?: asrModelId}")
                )
                return@launch
            }
            vad = localAsrEngine.createSileroVad(maxSpeechSec = 8f)
            useVp = enableVoiceprint && voiceprintEngine.isReady(voiceprintModelId)
            if (useVp) {
                clusterer = voiceprintEngine.buildSessionClusterer(enrolledProfiles, voiceprintThreshold, speakerPrefix)
            }
            val vpSuffix = if (useVp) " + 本地声纹" else ""
            _events.tryEmit(AsrEvent.Connected("本地离线 · ${spec.name}$vpSuffix"))
        }
    }

    override fun feedPcm(pcm16Le: ByteArray) {
        if (stopped.get() || pcm16Le.isEmpty()) return
        val localVad = vad

        if (localVad != null) {
            scope.launch {
                val samples = VoiceprintMath.pcm16LeToFloatArray(pcm16Le)
                var offset = 0
                val win = 512
                while (offset + win <= samples.size) {
                    val slice = samples.copyOfRange(offset, offset + win)
                    localVad.acceptWaveform(slice)
                    offset += win
                    while (!localVad.empty()) {
                        val seg = localVad.front()
                        localVad.pop()
                        val startMs = (seg.start * 1000L) / 16000L
                        val endMs = startMs + (seg.samples.size * 1000L) / 16000L
                        decodeAndEmit(seg.samples, startMs, endMs)
                    }
                }
            }
        } else {
            // 4-second chunk fallback when Silero VAD isn't downloaded
            val thresholdBytes = 4 * 32_000
            var ready: ByteArray? = null
            var startSample = 0L
            synchronized(pcmAccumulator) {
                pcmAccumulator.write(pcm16Le)
                if (pcmAccumulator.size() >= thresholdBytes) {
                    ready = pcmAccumulator.toByteArray()
                    pcmAccumulator.reset()
                    startSample = totalFedSamples
                    totalFedSamples += ready!!.size / 2
                }
            }
            ready?.let { bytes ->
                scope.launch {
                    val samples = VoiceprintMath.pcm16LeToFloatArray(bytes)
                    val startMs = (startSample * 1000L) / 16000L
                    val endMs = startMs + (samples.size * 1000L) / 16000L
                    decodeAndEmit(samples, startMs, endMs)
                }
            }
        }
    }

    private fun decodeAndEmit(samples: FloatArray, startMs: Long, endMs: Long) {
        val text = localAsrEngine.decodeSamples(samples, asrModelId, language)
        if (text.isBlank()) return
        val speakerLabel = if (useVp && clusterer != null) {
            voiceprintEngine.extractEmbedding(samples, voiceprintModelId)?.let { emb ->
                clusterer!!.identify(emb).speakerLabel
            }.orEmpty()
        } else {
            ""
        }
        _events.tryEmit(AsrEvent.FinalResult(text, startMs, endMs, speakerLabel))
    }

    override fun stop() {
        if (stopped.getAndSet(true)) return
        scope.launch {
            try {
                vad?.let { v ->
                    v.flush()
                    while (!v.empty()) {
                        val seg = v.front()
                        v.pop()
                        val startMs = (seg.start * 1000L) / 16000L
                        val endMs = startMs + (seg.samples.size * 1000L) / 16000L
                        decodeAndEmit(seg.samples, startMs, endMs)
                    }
                    v.release()
                }
                vad = null
                val rem = synchronized(pcmAccumulator) {
                    val b = pcmAccumulator.toByteArray()
                    pcmAccumulator.reset()
                    b
                }
                if (rem.size >= 16_000) {
                    val samples = VoiceprintMath.pcm16LeToFloatArray(rem)
                    val startMs = (totalFedSamples * 1000L) / 16000L
                    decodeAndEmit(samples, startMs, startMs + (samples.size * 1000L) / 16000L)
                }
            } finally {
                _events.tryEmit(AsrEvent.Closed)
                scope.cancel()
            }
        }
    }
}
