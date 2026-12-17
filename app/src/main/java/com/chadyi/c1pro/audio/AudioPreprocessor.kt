package com.chadyi.c1pro.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

data class AudioPreprocessConfig(
    val highPassEnabled: Boolean = true,
    val agcEnabled: Boolean = true,
    val fixedGainDb: Float = 12f,
    val maxAgcGainDb: Float = 24f,
    val targetRms: Float = 0.14f // ~ -17 dBFS, optimal loudness for ASR & voiceprint
)

data class ProcessedPcmResult(
    val pcm16Le: ByteArray,
    val rmsNormalized: Float,
    val appliedGainDb: Float
)

/**
 * Pure-Kotlin real-time 16 kHz speech frontend preprocessor tailored for Sogou C1 Pro's
 * low-gain high-headroom dual MEMS microphones (and Android phone mic).
 *
 * Pipeline:
 * 1. 85 Hz 1st-order High-Pass Filter (removes DC offset, desk thumps, pocket handling noise)
 * 2. Fixed base pre-gain (compensates for raw -55..-70 dBFS C1 Pro Opus floor)
 * 3. Noise-floor-aware Automatic Gain Control (AGC): lifts speech smoothly toward -17 dBFS
 *    without pumping quiet background hiss during silence
 * 4. Smooth soft-knee limiter (tanh saturation above 0.85 prevents digital clipping)
 */
class AudioPreprocessor(
    private val config: AudioPreprocessConfig = AudioPreprocessConfig(),
    private val sampleRate: Int = 16000
) {
    // 1st-order high-pass filter state (fc = 85 Hz)
    private val hpfAlpha: Float = run {
        val rc = 1.0 / (2.0 * PI * 85.0)
        val dt = 1.0 / sampleRate
        (rc / (rc + dt)).toFloat()
    }
    private var prevIn: Float = 0f
    private var prevOut: Float = 0f

    // Adaptive AGC state
    private var noiseFloorRms: Float = 0.0008f
    private var currentAgcGain: Float = 1.0f

    private val baseLinearGain: Float = dbToLinear(config.fixedGainDb.coerceIn(0f, 30f))
    private val maxAgcLinearGain: Float = dbToLinear(config.maxAgcGainDb.coerceIn(0f, 36f))

    fun reset() {
        prevIn = 0f
        prevOut = 0f
        noiseFloorRms = 0.0008f
        currentAgcGain = 1.0f
    }

    fun processPcm16Le(pcm16Le: ByteArray): ProcessedPcmResult {
        if (pcm16Le.size < 2) {
            return ProcessedPcmResult(pcm16Le, 0f, config.fixedGainDb)
        }
        val sampleCount = pcm16Le.size / 2
        val floats = FloatArray(sampleCount)
        for (i in 0 until sampleCount) {
            val lo = pcm16Le[i * 2].toInt() and 0xFF
            val hi = pcm16Le[i * 2 + 1].toInt()
            floats[i] = ((hi shl 8) or lo) / 32768f
        }

        val processed = processFloatSamples(floats)
        val outBytes = ByteArray(sampleCount * 2)
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val clamped = processed[i].coerceIn(-1.0f, 1.0f)
            sumSq += clamped.toDouble() * clamped.toDouble()
            val s = (clamped * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBytes[i * 2] = (s and 0xFF).toByte()
            outBytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }

        val postRms = sqrt(sumSq / sampleCount).toFloat()
        // Perceptual meter scaling so normal speaking volume fills ~45-80% of waveform bar
        val meter = (postRms * 3.8f).coerceIn(0.03f, 1.0f)
        val totalGainDb = linearToDb(baseLinearGain * currentAgcGain)
        return ProcessedPcmResult(outBytes, meter, totalGainDb)
    }

    fun processFloatSamples(samples: FloatArray): FloatArray {
        if (samples.isEmpty()) return samples
        val out = FloatArray(samples.size)

        // Process in 20 ms (320-sample) sub-frames so AGC tracks speech syllables cleanly
        val frameSize = (sampleRate / 50).coerceAtLeast(160)
        var offset = 0
        while (offset < samples.size) {
            val end = minOf(samples.size, offset + frameSize)
            val len = end - offset

            // Stage 1 + 2: High-pass filter + base pre-gain
            var sumSq = 0.0
            for (i in offset until end) {
                var x = samples[i]
                if (config.highPassEnabled) {
                    val y = hpfAlpha * (prevOut + x - prevIn)
                    prevIn = x
                    prevOut = y
                    x = y
                }
                val boosted = x * baseLinearGain
                out[i] = boosted
                sumSq += boosted.toDouble() * boosted.toDouble()
            }

            val frameRms = sqrt(sumSq / len).toFloat()

            // Stage 3: Noise-floor-aware smooth AGC
            val frameGain = if (config.agcEnabled) {
                // Track ambient noise floor (drops fast, rises slowly on steady floor)
                if (frameRms < noiseFloorRms) {
                    noiseFloorRms = noiseFloorRms * 0.85f + frameRms * 0.15f
                } else if (frameRms < noiseFloorRms * 2.2f) {
                    noiseFloorRms = noiseFloorRms * 0.992f + frameRms * 0.008f
                }
                noiseFloorRms = noiseFloorRms.coerceIn(0.0003f, 0.035f)

                val speechThreshold = (noiseFloorRms * 1.9f).coerceAtLeast(0.0012f)
                val isSpeech = frameRms > speechThreshold
                val desiredGain = if (isSpeech) {
                    // Active speech: lift smoothly toward targetRms (-17 dBFS), attenuate loud shouts down to 0.20x
                    (config.targetRms / frameRms).coerceIn(0.20f, maxAgcLinearGain)
                } else {
                    // Silence / room floor: gently relax gain toward 1.0x instead of pumping static hiss
                    1.0f
                }

                // Fast attack on loud bursts, moderate lift on speech onset, gentle release during pauses
                val alpha = when {
                    isSpeech && desiredGain < currentAgcGain -> 0.55f
                    isSpeech -> 0.18f
                    else -> 0.08f
                }
                currentAgcGain = (currentAgcGain * (1f - alpha) + desiredGain * alpha)
                    .coerceIn(0.20f, maxAgcLinearGain)
                currentAgcGain
            } else {
                currentAgcGain = 1.0f
                1.0f
            }

            // Stage 4: Apply AGC gain + soft-knee limiter (tanh above 0.82)
            for (i in offset until end) {
                out[i] = softLimit(out[i] * frameGain)
            }

            offset = end
        }
        return out
    }

    private fun softLimit(x: Float): Float {
        val knee = 0.82f
        val ax = abs(x)
        if (ax <= knee) return x
        val sign = if (x >= 0f) 1f else -1f
        val excess = (ax - knee) / (1f - knee)
        val limited = knee + (1f - knee) * tanh(excess.toDouble()).toFloat()
        return sign * limited.coerceAtMost(0.99f)
    }

    companion object {
        fun dbToLinear(db: Float): Float = 10.0.pow(db / 20.0).toFloat()

        fun linearToDb(linear: Float): Float {
            val safe = linear.coerceAtLeast(1e-6f)
            return (20.0 * ln(safe.toDouble()) / ln(10.0)).toFloat()
        }

        /**
         * Applies on-the-fly HPF + smart adaptive AGC to in-memory 16 kHz PCM16 bytes right before
         * sending them to batch/cloud ASR, without modifying the untouched raw WAV stored on disk.
         */
        fun preprocessPcmForAsrIfNeeded(
            pcm16Le: ByteArray,
            config: AudioPreprocessConfig?
        ): ByteArray {
            if (config == null || pcm16Le.size < 2) return pcm16Le
            if (!config.agcEnabled && !config.highPassEnabled && config.fixedGainDb <= 0f) return pcm16Le

            val sampleCount = pcm16Le.size / 2
            var sumSq = 0.0
            for (i in 0 until sampleCount) {
                val lo = pcm16Le[i * 2].toInt() and 0xFF
                val hi = pcm16Le[i * 2 + 1].toInt()
                val s = ((hi shl 8) or lo).toShort() / 32768.0
                sumSq += s * s
            }
            val overallRms = sqrt(sumSq / sampleCount).toFloat()

            val effective = when {
                !config.agcEnabled -> config
                overallRms < 0.035f -> config
                overallRms < 0.075f -> config.copy(
                    fixedGainDb = 0f,
                    maxAgcGainDb = config.maxAgcGainDb.coerceAtMost(16f)
                )
                else -> config.copy(agcEnabled = false, fixedGainDb = 0f)
            }
            if (!effective.agcEnabled && !effective.highPassEnabled && effective.fixedGainDb <= 0f) {
                return pcm16Le
            }
            return AudioPreprocessor(effective).processPcm16Le(pcm16Le).pcm16Le
        }

        /**
         * Applies on-the-fly HPF + smart adaptive AGC to in-memory 16 kHz float samples for local
         * offline ASR or speaker voiceprint extraction without altering raw WAV files on disk.
         */
        fun preprocessFloatSamplesForAsrIfNeeded(
            rawSamples: FloatArray,
            config: AudioPreprocessConfig?
        ): FloatArray {
            if (config == null || rawSamples.isEmpty()) return rawSamples
            if (!config.agcEnabled && !config.highPassEnabled && config.fixedGainDb <= 0f) return rawSamples

            var sumSq = 0.0
            for (s in rawSamples) {
                sumSq += s.toDouble() * s.toDouble()
            }
            val overallRms = sqrt(sumSq / rawSamples.size).toFloat()

            val effective = when {
                !config.agcEnabled -> config
                overallRms < 0.035f -> config
                overallRms < 0.075f -> config.copy(
                    fixedGainDb = 0f,
                    maxAgcGainDb = config.maxAgcGainDb.coerceAtMost(16f)
                )
                else -> config.copy(agcEnabled = false, fixedGainDb = 0f)
            }
            if (!effective.agcEnabled && !effective.highPassEnabled && effective.fixedGainDb <= 0f) {
                return rawSamples
            }
            return AudioPreprocessor(effective).processFloatSamples(rawSamples)
        }
    }
}
