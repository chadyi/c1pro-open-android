package com.chadyi.c1pro.audio

import kotlin.math.abs

/**
 * Lightweight acoustic double-tap detector operating on 16 kHz 16-bit mono PCM.
 * Detects two crisp short physical taps on the C1 Pro recorder body (150ms - 550ms apart)
 * while ignoring continuous speech or steady background noise.
 */
class DoubleTapDetector(
    private val sensitivity: Float = 0.6f // 0.2 (strict) .. 1.0 (sensitive)
) {
    private var baselinePeak: Float = 0.03f
    private var inSpike: Boolean = false
    private var spikeStartMs: Long = 0L
    private var lastTapEndMs: Long = -10_000L
    private var lastTriggerMs: Long = -10_000L
    private var totalProcessedMs: Long = 0L

    fun reset() {
        baselinePeak = 0.03f
        inSpike = false
        spikeStartMs = 0L
        lastTapEndMs = -10_000L
        lastTriggerMs = -10_000L
        totalProcessedMs = 0L
    }

    /**
     * Feeds 16 kHz mono 16-bit LE PCM bytes (typically 20ms..100ms chunks).
     * Returns true if a clean double-tap impulse pair was just detected.
     */
    fun feedPcm16Le(pcm: ByteArray): Boolean {
        if (pcm.size < 640) return false
        val frameSamples = 320 // 20 ms window at 16 kHz
        val frameBytes = frameSamples * 2
        var triggered = false
        var offset = 0

        // Threshold scales inversely with sensitivity (0.2 -> 0.58, 0.6 -> 0.36, 1.0 -> 0.20)
        val absPeakThreshold = (0.68f - sensitivity.coerceIn(0.2f, 1.0f) * 0.48f)
        val ratioThreshold = (4.6f - sensitivity.coerceIn(0.2f, 1.0f) * 1.8f)

        while (offset + frameBytes <= pcm.size) {
            var peak = 0
            for (i in 0 until frameSamples) {
                val lo = pcm[offset + i * 2].toInt() and 0xFF
                val hi = pcm[offset + i * 2 + 1].toInt()
                val s = abs((hi shl 8) or lo)
                if (s > peak) peak = s
            }
            val normPeak = peak / 32768f
            val nowMs = totalProcessedMs
            totalProcessedMs += 20L
            offset += frameBytes

            val isLoudImpulse = normPeak >= absPeakThreshold && normPeak >= (baselinePeak * ratioThreshold)

            if (!inSpike && isLoudImpulse) {
                inSpike = true
                spikeStartMs = nowMs
            } else if (inSpike && !isLoudImpulse) {
                val spikeDurMs = nowMs - spikeStartMs
                inSpike = false
                // A crisp finger tap decays within 20ms..160ms (normal speech syllables last longer)
                if (spikeDurMs in 20L..160L) {
                    val gap = nowMs - lastTapEndMs
                    if (gap in 140L..560L && (nowMs - lastTriggerMs) > 2500L) {
                        lastTriggerMs = nowMs
                        lastTapEndMs = -10_000L
                        triggered = true
                    } else {
                        lastTapEndMs = nowMs
                    }
                }
            } else if (inSpike && (nowMs - spikeStartMs) > 200L) {
                // Sustained loud speech/noise, not a percussive tap
                inSpike = false
            }

            if (!isLoudImpulse) {
                baselinePeak = baselinePeak * 0.94f + normPeak.coerceAtLeast(0.015f) * 0.06f
            }
        }
        return triggered
    }
}
