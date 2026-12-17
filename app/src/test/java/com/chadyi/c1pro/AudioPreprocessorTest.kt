package com.chadyi.c1pro

import com.chadyi.c1pro.audio.AudioPreprocessConfig
import com.chadyi.c1pro.audio.AudioPreprocessor
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class AudioPreprocessorTest {

    private fun makeSine(sampleCount: Int, freqHz: Double, amplitude: Float, sampleRate: Int = 16000): FloatArray {
        return FloatArray(sampleCount) { i ->
            (amplitude * sin(2.0 * PI * freqHz * i / sampleRate)).toFloat()
        }
    }

    private fun rms(samples: FloatArray, start: Int = 0, end: Int = samples.size): Float {
        var sumSq = 0.0
        val count = (end - start).coerceAtLeast(1)
        for (i in start until end) {
            sumSq += samples[i].toDouble() * samples[i].toDouble()
        }
        return sqrt(sumSq / count).toFloat()
    }

    @Test
    fun liftsQuietC1ProSpeechWithoutPumpingSilenceOrClippingLoudBursts() {
        val preprocessor = AudioPreprocessor(
            AudioPreprocessConfig(
                highPassEnabled = true,
                agcEnabled = true,
                fixedGainDb = 12f,
                maxAgcGainDb = 24f,
                targetRms = 0.14f
            )
        )

        // 1. Quiet room floor (~ -72 dBFS) for 0.6s should stay quiet (no wild hiss pumping)
        val quietFloor = makeSine(9600, freqHz = 300.0, amplitude = 0.00035f)
        val outFloor = preprocessor.processFloatSamples(quietFloor)
        val floorRms = rms(outFloor, 3200, outFloor.size)
        assertTrue("Silence floor should stay below 0.015 RMS, got $floorRms", floorRms < 0.015f)

        // 2. Soft C1 Pro speech (~ -52 dBFS, amp = 0.0035) for 1.0s should be lifted clearly toward ~ -17 dBFS
        val softSpeech = makeSine(16000, freqHz = 440.0, amplitude = 0.0035f)
        val outSpeech = preprocessor.processFloatSamples(softSpeech)
        val speechRms = rms(outSpeech, 6400, outSpeech.size)
        assertTrue("Soft C1 Pro speech should lift above 0.07 RMS, got $speechRms", speechRms > 0.07f)
        assertTrue("Soft speech should not overshoot 0.25 RMS, got $speechRms", speechRms < 0.25f)

        // 3. Sudden loud shout near mic (amp = 0.85) must be soft-limited safely below 0.995
        val loudShout = makeSine(6400, freqHz = 440.0, amplitude = 0.85f)
        val outShout = preprocessor.processFloatSamples(loudShout)
        val maxPeak = outShout.maxOf { abs(it) }
        assertTrue("Loud shout must be soft-limited <= 0.995, got $maxPeak", maxPeak <= 0.995f)
    }

    @Test
    fun highPassFilterAttenuatesDcOffsetAndLowRumble() {
        val preprocessor = AudioPreprocessor(
            AudioPreprocessConfig(
                highPassEnabled = true,
                agcEnabled = false,
                fixedGainDb = 0f,
                maxAgcGainDb = 0f
            )
        )
        // Constant DC offset + 25 Hz desk rumble
        val rumble = FloatArray(16000) { i ->
            0.3f + (0.2f * sin(2.0 * PI * 25.0 * i / 16000.0)).toFloat()
        }
        val filtered = preprocessor.processFloatSamples(rumble)
        val tailRms = rms(filtered, 8000, filtered.size)
        assertTrue("85Hz HPF should strip DC + 25Hz rumble below 0.08 RMS, got $tailRms", tailRms < 0.08f)
    }

    @Test
    fun onTheFlyAsrPreprocessLeavesInputBufferUntouchedAndLiftsQuietRawPcm() {
        val rawFloat = makeSine(16000, freqHz = 440.0, amplitude = 0.004f)
        val rawBytes = ByteArray(rawFloat.size * 2)
        for (i in rawFloat.indices) {
            val s = (rawFloat[i] * 32767f).toInt().coerceIn(-32768, 32767)
            rawBytes[i * 2] = (s and 0xFF).toByte()
            rawBytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        val rawSnapshot = rawBytes.copyOf()

        val boostedBytes = AudioPreprocessor.preprocessPcmForAsrIfNeeded(rawBytes, AudioPreprocessConfig())
        assertTrue("Original raw PCM array must never be mutated", rawBytes.contentEquals(rawSnapshot))

        val boostedFloat = FloatArray(boostedBytes.size / 2) { i ->
            val lo = boostedBytes[i * 2].toInt() and 0xFF
            val hi = boostedBytes[i * 2 + 1].toInt()
            ((hi shl 8) or lo).toShort() / 32768f
        }
        val outRms = rms(boostedFloat, 6400, boostedFloat.size)
        assertTrue("Quiet raw PCM sent to batch ASR should be lifted above 0.07 RMS, got $outRms", outRms > 0.07f)
    }
}
