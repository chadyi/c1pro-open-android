package com.chadyi.c1pro

import com.chadyi.c1pro.audio.DoubleTapDetector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubleTapDetectorTest {

    private fun makePcm(ms: Int, amplitude: Short): ByteArray {
        val samples = (16000 * ms) / 1000
        val out = ByteArray(samples * 2)
        val lo = (amplitude.toInt() and 0xFF).toByte()
        val hi = ((amplitude.toInt() shr 8) and 0xFF).toByte()
        for (i in 0 until samples) {
            out[i * 2] = lo
            out[i * 2 + 1] = hi
        }
        return out
    }

    @Test
    fun detectsCrispDoubleTapAndIgnoresContinuousSpeech() {
        val detector = DoubleTapDetector(sensitivity = 0.6f)

        // Quiet ambient 400ms
        assertFalse(detector.feedPcm16Le(makePcm(400, 300)))

        // First crisp 60ms tap
        assertFalse(detector.feedPcm16Le(makePcm(60, 22000)))
        // 240ms gap between taps
        assertFalse(detector.feedPcm16Le(makePcm(240, 300)))
        // Second crisp 60ms tap + trailing quiet frame
        val hit = detector.feedPcm16Le(makePcm(60, 23000) + makePcm(60, 300))
        assertTrue(hit)

        // Continuous sustained loud voice (500ms) must NOT trigger
        val detector2 = DoubleTapDetector(sensitivity = 0.6f)
        assertFalse(detector2.feedPcm16Le(makePcm(300, 300)))
        assertFalse(detector2.feedPcm16Le(makePcm(500, 24000) + makePcm(100, 300)))
    }
}
