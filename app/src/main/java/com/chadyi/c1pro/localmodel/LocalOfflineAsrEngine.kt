package com.chadyi.c1pro.localmodel

import com.chadyi.c1pro.asr.AsrEvent
import com.chadyi.c1pro.asr.BatchTranscriptSegment
import com.chadyi.c1pro.asr.StreamingAsrClient
import com.chadyi.c1pro.audio.AudioPreprocessConfig
import com.chadyi.c1pro.audio.AudioPreprocessor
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * On-device offline ASR engine powered by sherpa-onnx v2.0.4.
 * Supports SenseVoice, Paraformer, NVIDIA Parakeet TDT, and OpenAI Whisper downloaded at runtime.
 * Integrates AudioPreprocessor (HPF + smart AGC) + Silero VAD + LocalVoiceprintEngine!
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

    fun createSileroVad(
        threshold: Float = 0.28f,
        maxSpeechSec: Float = 8f
    ): Vad? {
        val vadFile = modelManager.resolveSingleOnnxFile("silero_vad_int8") ?: return null
        return try {
            val cfg = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = vadFile.absolutePath,
                    threshold = threshold.coerceIn(0.10f, 0.75f),
                    minSilenceDuration = 0.45f,
                    minSpeechDuration = 0.20f,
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
     * Automatically normalizes quiet recordings via AudioPreprocessor before VAD & recognition.
     */
    suspend fun transcribeWavFileLocally(
        wavFile: File,
        asrModelId: String,
        language: String,
        vadThreshold: Float,
        preprocessConfig: AudioPreprocessConfig,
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
        val rawSamples = VoiceprintMath.pcm16LeToFloatArray(pcmBytes)
        if (rawSamples.isEmpty()) return@withContext Result.success(emptyList())

        // Compute overall RMS so a single loud tap never masks a quiet C1 Pro recording
        var sumSq = 0.0
        for (s in rawSamples) {
            sumSq += s.toDouble() * s.toDouble()
        }
        val overallRms = sqrt(sumSq / rawSamples.size).toFloat()
        val allSamples = when {
            !preprocessConfig.agcEnabled -> rawSamples
            overallRms < 0.03f -> AudioPreprocessor(preprocessConfig).processFloatSamples(rawSamples)
            overallRms < 0.07f -> AudioPreprocessor(
                preprocessConfig.copy(fixedGainDb = 0f, maxAgcGainDb = preprocessConfig.maxAgcGainDb.coerceAtMost(16f))
            ).processFloatSamples(rawSamples)
            else -> rawSamples
        }

        val useVp = enableVoiceprint && voiceprintEngine.isReady(voiceprintModelId)
        val clusterer = if (useVp) {
            voiceprintEngine.buildSessionClusterer(enrolledProfiles, voiceprintThreshold, speakerPrefix)
        } else {
            null
        }

        val segments = mutableListOf<BatchTranscriptSegment>()
        val vad = createSileroVad(threshold = vadThreshold, maxSpeechSec = 12f)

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
                val step = 16000 * 8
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
 * Serialized real-time local streaming ASR client for live recording (C1 Pro BLE or Phone Mic).
 * Fixes the 320-sample-vs-512-sample Silero VAD framing bug by accumulating arbitrary PCM chunk
 * sizes into an exact contiguous 512-sample ring buffer on a single serialized worker coroutine!
 */
class LocalSherpaStreamingAsrClient(
    private val localAsrEngine: LocalOfflineAsrEngine,
    private val voiceprintEngine: LocalVoiceprintEngine,
    private val asrModelId: String,
    private val language: String,
    private val vadThreshold: Float,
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

    private val pcmChannel = Channel<ByteArray>(capacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val stopped = AtomicBoolean(false)

    override fun start() {
        stopped.set(false)
        scope.launch {
            val spec = ModelCatalog.byId(asrModelId)
            val rec = localAsrEngine.ensureRecognizer(asrModelId, language)
            if (rec == null || spec == null) {
                _events.tryEmit(
                    AsrEvent.Error("本地模型尚未下载，请前往「设置 -> 离线模型下载中心」下载 ${spec?.name ?: asrModelId}")
                )
                return@launch
            }

            val vad = localAsrEngine.createSileroVad(threshold = vadThreshold, maxSpeechSec = 6f)
            val useVp = enableVoiceprint && voiceprintEngine.isReady(voiceprintModelId)
            val clusterer = if (useVp) {
                voiceprintEngine.buildSessionClusterer(enrolledProfiles, voiceprintThreshold, speakerPrefix)
            } else {
                null
            }

            val modeHint = buildString {
                append("本地离线 · ${spec.name}")
                if (vad != null) append(" + VAD")
                if (useVp) append(" + 声纹")
            }
            _events.tryEmit(AsrEvent.Connected(modeHint))

            // Contiguous float sample accumulator (handles 320-sample C1 Pro frames cleanly!)
            val sampleQueue = FloatArray(16000 * 10)
            var queueLen = 0
            var totalFedSamples = 0L

            // Live partial preview buffer while user is mid-sentence
            val partialSpeechBuf = FloatArray(16000 * 6)
            var partialLen = 0
            var samplesSinceLastPartial = 0

            try {
                for (pcmBytes in pcmChannel) {
                    val incoming = VoiceprintMath.pcm16LeToFloatArray(pcmBytes)
                    if (incoming.isEmpty()) continue

                    // Append safely to contiguous sampleQueue
                    if (queueLen + incoming.size > sampleQueue.size) {
                        queueLen = 0 // safety guard against extreme stall
                    }
                    System.arraycopy(incoming, 0, sampleQueue, queueLen, incoming.size)
                    queueLen += incoming.size

                    if (vad != null) {
                        val win = 512
                        var consumed = 0
                        while (consumed + win <= queueLen) {
                            val slice = sampleQueue.copyOfRange(consumed, consumed + win)
                            vad.acceptWaveform(slice)
                            consumed += win

                            if (vad.isSpeechDetected()) {
                                val room = partialSpeechBuf.size - partialLen
                                val copyN = minOf(win, room)
                                if (copyN > 0) {
                                    System.arraycopy(slice, 0, partialSpeechBuf, partialLen, copyN)
                                    partialLen += copyN
                                    samplesSinceLastPartial += copyN
                                }
                                // Emit live interim subtitle every ~1.6s while speaking
                                if (partialLen >= 16000 && samplesSinceLastPartial >= 25600) {
                                    samplesSinceLastPartial = 0
                                    val preview = localAsrEngine.decodeSamples(
                                        partialSpeechBuf.copyOf(partialLen),
                                        asrModelId,
                                        language
                                    )
                                    if (preview.isNotBlank()) {
                                        _events.tryEmit(AsrEvent.PartialResult(preview, (totalFedSamples * 1000L) / 16000L))
                                    }
                                }
                            } else if (partialLen > 0) {
                                partialLen = 0
                                samplesSinceLastPartial = 0
                            }

                            while (!vad.empty()) {
                                val seg = vad.front()
                                vad.pop()
                                partialLen = 0
                                samplesSinceLastPartial = 0
                                val startMs = (seg.start * 1000L) / 16000L
                                val endMs = startMs + (seg.samples.size * 1000L) / 16000L
                                decodeAndEmit(seg.samples, startMs, endMs, useVp, clusterer)
                            }
                            totalFedSamples += win
                        }
                        // Shift leftover <512 tail samples to front (ZERO dropped samples!)
                        val leftover = queueLen - consumed
                        if (leftover > 0 && consumed > 0) {
                            System.arraycopy(sampleQueue, consumed, sampleQueue, 0, leftover)
                        }
                        queueLen = leftover
                    } else {
                        // Clean 3.5-second fixed window fallback when Silero VAD isn't installed
                        val chunkSamples = (16000 * 3.5f).toInt()
                        while (queueLen >= chunkSamples) {
                            val chunk = sampleQueue.copyOfRange(0, chunkSamples)
                            val startMs = (totalFedSamples * 1000L) / 16000L
                            val endMs = startMs + (chunkSamples * 1000L) / 16000L
                            totalFedSamples += chunkSamples
                            val leftover = queueLen - chunkSamples
                            if (leftover > 0) {
                                System.arraycopy(sampleQueue, chunkSamples, sampleQueue, 0, leftover)
                            }
                            queueLen = leftover
                            decodeAndEmit(chunk, startMs, endMs, useVp, clusterer)
                        }
                    }
                }

                // Flush trailing audio on stop()
                if (vad != null) {
                    if (queueLen > 0) {
                        val padded = FloatArray(512)
                        System.arraycopy(sampleQueue, 0, padded, 0, minOf(queueLen, 512))
                        vad.acceptWaveform(padded)
                    }
                    vad.flush()
                    while (!vad.empty()) {
                        val seg = vad.front()
                        vad.pop()
                        val startMs = (seg.start * 1000L) / 16000L
                        val endMs = startMs + (seg.samples.size * 1000L) / 16000L
                        decodeAndEmit(seg.samples, startMs, endMs, useVp, clusterer)
                    }
                } else if (queueLen >= 4800) {
                    val tail = sampleQueue.copyOfRange(0, queueLen)
                    val startMs = (totalFedSamples * 1000L) / 16000L
                    decodeAndEmit(tail, startMs, startMs + (tail.size * 1000L) / 16000L, useVp, clusterer)
                }
            } finally {
                vad?.release()
                _events.tryEmit(AsrEvent.Closed)
            }
        }
    }

    private fun decodeAndEmit(
        samples: FloatArray,
        startMs: Long,
        endMs: Long,
        useVp: Boolean,
        clusterer: OnlineSpeakerClusterer?
    ) {
        val text = localAsrEngine.decodeSamples(samples, asrModelId, language)
        if (text.isBlank()) return
        val speakerLabel = if (useVp && clusterer != null) {
            voiceprintEngine.extractEmbedding(samples, voiceprintModelId)?.let { emb ->
                clusterer.identify(emb).speakerLabel
            }.orEmpty()
        } else {
            ""
        }
        _events.tryEmit(AsrEvent.FinalResult(text, startMs, endMs, speakerLabel))
    }

    override fun feedPcm(pcm16Le: ByteArray) {
        if (stopped.get() || pcm16Le.isEmpty()) return
        pcmChannel.trySend(pcm16Le)
    }

    override fun stop() {
        if (stopped.getAndSet(true)) return
        pcmChannel.close()
    }
}
