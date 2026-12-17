package com.chadyi.c1pro.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Hardware-accelerated Android MediaExtractor + MediaCodec decoder that converts any standard
 * voice-recorder audio file (.MP3, .M4A, .AAC, .OGG, .OPUS, .FLAC, .AMR, .3GP, multi-rate .WAV)
 * into clean 16 kHz mono 16-bit PCM WAV ready for offline/cloud ASR & voiceprint extraction.
 */
object AudioTranscoder {

    private const val TARGET_SAMPLE_RATE = 16000
    private const val DECODE_TIMEOUT_US = 15_000L

    fun transcodeUriToMono16kWav(
        context: Context,
        sourceUri: Uri,
        targetWavFile: File,
        preprocessConfig: AudioPreprocessConfig? = null
    ): Long {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var wavWriter: WavFileWriter? = null
        try {
            extractor.setDataSource(context, sourceUri, null)
            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || inputFormat == null) return 0L

            extractor.selectTrack(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return 0L
            var srcSampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(inputFormat, null, null, 0)
                start()
            }

            wavWriter = WavFileWriter(targetWavFile, sampleRate = TARGET_SAMPLE_RATE, channels = 1)
            val preprocessor = preprocessConfig?.let {
                AudioPreprocessor(
                    it.copy(
                        fixedGainDb = it.fixedGainDb.coerceAtMost(4f),
                        maxAgcGainDb = it.maxAgcGainDb.coerceAtMost(16f)
                    )
                )
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false
            var resamplePos = 0.0
            var prevSample = 0f

            while (!sawOutputEos) {
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(DECODE_TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, DECODE_TIMEOUT_US)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }

                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val chunkBytes = ByteArray(bufferInfo.size)
                            outBuf.get(chunkBytes)

                            val monoSrc = downmixPcm16ToMonoShorts(chunkBytes, srcChannels)
                            val (resampledBytes, nextPos, lastSample) = resampleTo16kPcm16Le(
                                mono = monoSrc,
                                srcSampleRate = srcSampleRate,
                                startPos = resamplePos,
                                prevSample = prevSample
                            )
                            resamplePos = nextPos
                            prevSample = lastSample

                            if (resampledBytes.isNotEmpty()) {
                                val finalBytes = preprocessor?.processPcm16Le(resampledBytes)?.pcm16Le ?: resampledBytes
                                wavWriter.writePcm(finalBytes)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                }
            }

            val dur = wavWriter.durationMs
            wavWriter.close()
            wavWriter = null
            return dur
        } catch (_: Exception) {
            try {
                wavWriter?.close()
            } catch (_: Exception) {
            }
            targetWavFile.delete()
            return 0L
        } finally {
            try {
                codec?.stop()
                codec?.release()
            } catch (_: Exception) {
            }
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun downmixPcm16ToMonoShorts(pcm16: ByteArray, channels: Int): ShortArray {
        val totalShorts = pcm16.size / 2
        val frames = totalShorts / channels.coerceAtLeast(1)
        val out = ShortArray(frames)
        val bb = java.nio.ByteBuffer.wrap(pcm16).order(ByteOrder.LITTLE_ENDIAN)
        if (channels == 1) {
            for (i in 0 until frames) {
                out[i] = bb.getShort(i * 2)
            }
        } else {
            for (f in 0 until frames) {
                var sum = 0
                val base = f * channels
                for (c in 0 until channels) {
                    sum += bb.getShort((base + c) * 2).toInt()
                }
                out[f] = (sum / channels).coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }

    private fun resampleTo16kPcm16Le(
        mono: ShortArray,
        srcSampleRate: Int,
        startPos: Double,
        prevSample: Float
    ): Triple<ByteArray, Double, Float> {
        if (mono.isEmpty()) return Triple(ByteArray(0), startPos, prevSample)
        if (srcSampleRate == TARGET_SAMPLE_RATE) {
            val out = ByteArray(mono.size * 2)
            for (i in mono.indices) {
                val s = mono[i].toInt()
                out[i * 2] = (s and 0xFF).toByte()
                out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
            }
            return Triple(out, 0.0, mono.last().toFloat())
        }

        val step = srcSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        val estCount = ((mono.size - startPos) / step).toInt().coerceAtLeast(0) + 2
        val outShorts = ShortArray(estCount)
        var outIdx = 0
        var pos = startPos
        while (pos < mono.size) {
            val idx0 = pos.toInt()
            val frac = (pos - idx0).toFloat()
            val s0 = if (idx0 < 0) prevSample else mono[idx0].toFloat()
            val s1 = if (idx0 + 1 < mono.size) mono[idx0 + 1].toFloat() else s0
            val interp = (s0 + (s1 - s0) * frac).roundToInt().coerceIn(-32768, 32767)
            if (outIdx < outShorts.size) {
                outShorts[outIdx++] = interp.toShort()
            }
            pos += step
        }
        val bytes = ByteArray(outIdx * 2)
        for (i in 0 until outIdx) {
            val s = outShorts[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return Triple(bytes, pos - mono.size, mono.last().toFloat())
    }
}
