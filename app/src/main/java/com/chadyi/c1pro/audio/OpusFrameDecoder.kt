package com.chadyi.c1pro.audio

import com.chadyi.c1pro.hardware.c1pro.C1ProProtocol
import io.github.jaredmdobson.concentus.OpusDecoder
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

enum class AudioChannelMode {
    STEREO_MIX,
    LEFT_ONLY,
    RIGHT_ONLY
}

data class DecodedAudioFrame(
    val stereoPcm16Le: ByteArray,
    val monoPcm16Le: ByteArray,
    val rmsNormalized: Float,
    val sampleCountPerChannel: Int
)

/**
 * Decodes Sogou C1 Pro's 160-byte fixed-size RFC 6716 Opus frames (16 kHz, stereo, 20 ms, header 0xBC)
 * using Concentus (pure JVM/Android libopus implementation).
 */
class OpusFrameDecoder(
    private val sampleRate: Int = C1ProProtocol.OPUS_SAMPLE_RATE,
    private val channels: Int = C1ProProtocol.OPUS_CHANNELS
) {
    private val decoder = OpusDecoder(sampleRate, channels)
    private val pendingBytes = ByteArrayOutputStream()
    private val maxSamplesPerChannel = 960
    private val pcmShortBuf = ShortArray(maxSamplesPerChannel * channels)

    fun reset() {
        pendingBytes.reset()
        decoder.resetState()
    }

    /**
     * Feeds arbitrary-sized BLE audio chunks (typically 80 bytes each) and returns decoded PCM frames
     * for every complete 160-byte Opus frame assembled.
     */
    fun feedBytes(
        chunk: ByteArray,
        channelMode: AudioChannelMode = AudioChannelMode.STEREO_MIX
    ): List<DecodedAudioFrame> {
        if (chunk.isEmpty()) return emptyList()
        pendingBytes.write(chunk)
        val all = pendingBytes.toByteArray()
        val fullFrameCount = all.size / C1ProProtocol.OPUS_FRAME_BYTES
        if (fullFrameCount == 0) return emptyList()

        val consumed = fullFrameCount * C1ProProtocol.OPUS_FRAME_BYTES
        pendingBytes.reset()
        if (consumed < all.size) {
            pendingBytes.write(all, consumed, all.size - consumed)
        }

        val results = ArrayList<DecodedAudioFrame>(fullFrameCount)
        for (i in 0 until fullFrameCount) {
            val offset = i * C1ProProtocol.OPUS_FRAME_BYTES
            val decoded = decodeSingleFrame(
                opusFrame = all,
                offset = offset,
                length = C1ProProtocol.OPUS_FRAME_BYTES,
                channelMode = channelMode
            )
            if (decoded != null) {
                results.add(decoded)
            }
        }
        return results
    }

    fun decodeSingleFrame(
        opusFrame: ByteArray,
        offset: Int = 0,
        length: Int = opusFrame.size - offset,
        channelMode: AudioChannelMode = AudioChannelMode.STEREO_MIX
    ): DecodedAudioFrame? {
        if (length <= 0) return null
        val samplesPerChannel = try {
            decoder.decode(opusFrame, offset, length, pcmShortBuf, 0, maxSamplesPerChannel, false)
        } catch (_: Exception) {
            return null
        }
        if (samplesPerChannel <= 0) return null

        val stereoBytes = ByteArray(samplesPerChannel * channels * 2)
        val monoBytes = ByteArray(samplesPerChannel * 2)
        var sumSq = 0.0

        for (s in 0 until samplesPerChannel) {
            val left = pcmShortBuf[s * channels].toInt()
            val right = if (channels > 1) pcmShortBuf[s * channels + 1].toInt() else left

            // Write interleaved stereo LE
            val sIdx = s * channels * 2
            stereoBytes[sIdx] = (left and 0xFF).toByte()
            stereoBytes[sIdx + 1] = ((left shr 8) and 0xFF).toByte()
            if (channels > 1) {
                stereoBytes[sIdx + 2] = (right and 0xFF).toByte()
                stereoBytes[sIdx + 3] = ((right shr 8) and 0xFF).toByte()
            }

            val mono = when (channelMode) {
                AudioChannelMode.STEREO_MIX -> (left + right) / 2
                AudioChannelMode.LEFT_ONLY -> left
                AudioChannelMode.RIGHT_ONLY -> right
            }.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())

            val mIdx = s * 2
            monoBytes[mIdx] = (mono and 0xFF).toByte()
            monoBytes[mIdx + 1] = ((mono shr 8) and 0xFF).toByte()

            sumSq += mono.toDouble() * mono.toDouble()
        }

        val rms = sqrt(sumSq / samplesPerChannel) / 32768.0
        val normalized = (rms * 4.5).toFloat().coerceIn(0f, 1f)
        return DecodedAudioFrame(
            stereoPcm16Le = stereoBytes,
            monoPcm16Le = monoBytes,
            rmsNormalized = normalized,
            sampleCountPerChannel = samplesPerChannel
        )
    }
}
