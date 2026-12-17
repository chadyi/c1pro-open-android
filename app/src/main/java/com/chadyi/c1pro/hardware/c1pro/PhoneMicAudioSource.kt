package com.chadyi.c1pro.hardware.c1pro

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Fallback 16 kHz mono PCM16 audio capture using the Android phone's built-in microphone.
 * Uses AudioSource.MIC (better consistent gain across OEM Android ROMs than VOICE_RECOGNITION)
 * plus optional hardware NoiseSuppressor, feeding into our AudioPreprocessor AGC pipeline.
 */
class PhoneMicAudioSource {

    companion object {
        const val SAMPLE_RATE = 16000
    }

    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var captureJob: Job? = null

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        onPcmChunk: (pcm16Le: ByteArray, rmsNormalized: Float) -> Unit
    ): Boolean {
        stop()
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(6400)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (_: Exception) {
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }

        audioRecord = record
        try {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
        } catch (_: Exception) {
        }

        record.startRecording()

        captureJob = scope.launch(Dispatchers.IO) {
            val shortBuf = ShortArray(1600) // 100 ms per chunk at 16 kHz
            while (isActive) {
                val read = record.read(shortBuf, 0, shortBuf.size)
                if (read > 0) {
                    val bytes = ByteArray(read * 2)
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = shortBuf[i].toInt()
                        bytes[i * 2] = (s and 0xFF).toByte()
                        bytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                        sumSq += s.toDouble() * s.toDouble()
                    }
                    val rms = sqrt(sumSq / read) / 32768.0
                    val normalized = (rms * 4.5).toFloat().coerceIn(0f, 1f)
                    onPcmChunk(bytes, normalized)
                }
            }
        }
        return true
    }

    fun stop() {
        captureJob?.cancel()
        captureJob = null
        try {
            noiseSuppressor?.release()
        } catch (_: Exception) {
        }
        noiseSuppressor = null
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
    }
}
