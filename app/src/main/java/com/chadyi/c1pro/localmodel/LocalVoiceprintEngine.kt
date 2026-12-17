package com.chadyi.c1pro.localmodel

import com.chadyi.c1pro.audio.AudioPreprocessConfig
import com.chadyi.c1pro.audio.AudioPreprocessor
import com.chadyi.c1pro.data.db.SpeakerProfileEntity
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

/**
 * On-device speaker voiceprint extractor powered by sherpa-onnx (3D-Speaker CAM++ / ERes2NetV2).
 * Loads models dynamically from app-private storage (downloaded on demand by LocalModelManager).
 */
class LocalVoiceprintEngine(private val modelManager: LocalModelManager) {

    @Volatile
    private var loadedModelId: String? = null
    @Volatile
    private var extractor: SpeakerEmbeddingExtractor? = null

    @Synchronized
    private fun ensureExtractor(modelId: String): SpeakerEmbeddingExtractor? {
        val onnxFile = modelManager.resolveSingleOnnxFile(modelId) ?: return null
        if (loadedModelId == modelId && extractor != null) return extractor
        release()
        return try {
            val cfg = SpeakerEmbeddingExtractorConfig(
                model = onnxFile.absolutePath,
                numThreads = 2,
                debug = false,
                provider = "cpu"
            )
            SpeakerEmbeddingExtractor(assetManager = null, config = cfg).also {
                extractor = it
                loadedModelId = modelId
            }
        } catch (_: Exception) {
            null
        }
    }

    fun isReady(modelId: String): Boolean = modelManager.resolveSingleOnnxFile(modelId) != null

    /**
     * Extracts an L2-normalized voiceprint embedding from 16 kHz mono float samples.
     * Requires at least ~0.8 seconds of speech for stable embeddings.
     */
    @Synchronized
    fun extractEmbedding(samples16k: FloatArray, modelId: String): FloatArray? {
        if (samples16k.size < 8_000) return null // < 0.5 s is too short
        val ext = ensureExtractor(modelId) ?: return null
        val stream = ext.createStream()
        return try {
            stream.acceptWaveform(samples16k, 16000)
            stream.inputFinished()
            if (!ext.isReady(stream)) return null
            val raw = ext.compute(stream)
            VoiceprintMath.l2Normalize(raw)
        } catch (_: Exception) {
            null
        } finally {
            stream.release()
        }
    }

    suspend fun extractEmbeddingFromWavSlice(
        wavFile: File,
        startMs: Long,
        endMs: Long,
        modelId: String,
        preprocessConfig: AudioPreprocessConfig? = null
    ): FloatArray? = withContext(Dispatchers.IO) {
        val rawSamples = readWavSliceAsFloat16k(wavFile, startMs, endMs) ?: return@withContext null
        val samples = AudioPreprocessor.preprocessFloatSamplesForAsrIfNeeded(rawSamples, preprocessConfig)
        extractEmbedding(samples, modelId)
    }

    fun buildSessionClusterer(
        profiles: List<SpeakerProfileEntity>,
        threshold: Float,
        unknownPrefix: String = "说话人"
    ): OnlineSpeakerClusterer {
        val enrolled = profiles.mapNotNull { prof ->
            val blob = prof.embeddingBlob ?: return@mapNotNull null
            val vec = VoiceprintMath.bytesToFloatArray(blob)
            if (vec.isEmpty()) null else EnrolledVoiceprint(prof.id, prof.name, VoiceprintMath.l2Normalize(vec))
        }
        return OnlineSpeakerClusterer(
            enrolled = enrolled,
            enrolledThreshold = threshold.coerceIn(0.35f, 0.90f),
            clusterThreshold = (threshold - 0.06f).coerceIn(0.32f, 0.85f),
            unknownPrefix = unknownPrefix
        )
    }

    fun readWavSliceAsFloat16k(wavFile: File, startMs: Long, endMs: Long): FloatArray? {
        if (!wavFile.exists() || wavFile.length() <= 44L) return null
        val bytesPerSec = 32_000L // 16kHz 16-bit mono
        val dataLen = wavFile.length() - 44L
        val safeStart = ((startMs.coerceAtLeast(0L) * bytesPerSec) / 1000L) and 0xFFFFFFFEL
        val durMs = (endMs - startMs).coerceIn(1000L, 15_000L)
        val wantBytes = ((durMs * bytesPerSec) / 1000L) and 0xFFFFFFFEL
        val startOffset = safeStart.coerceAtMost((dataLen - 2L).coerceAtLeast(0L))
        val readLen = wantBytes.coerceAtMost(dataLen - startOffset).toInt()
        if (readLen < 8000) return null

        val buf = ByteArray(readLen)
        RandomAccessFile(wavFile, "r").use { raf ->
            raf.seek(44L + startOffset)
            raf.readFully(buf)
        }
        return VoiceprintMath.pcm16LeToFloatArray(buf)
    }

    @Synchronized
    fun release() {
        try {
            extractor?.release()
        } catch (_: Exception) {
        }
        extractor = null
        loadedModelId = null
    }
}
