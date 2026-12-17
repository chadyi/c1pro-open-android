package com.chadyi.c1pro.audio

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Incremental streaming RIFF WAV writer (16-bit signed PCM LE).
 * Writes a placeholder 44-byte header and updates chunk sizes cleanly on close.
 */
class WavFileWriter(
    val outputFile: File,
    private val sampleRate: Int = 16000,
    private val channels: Int = 1,
    private val bitsPerSample: Int = 16
) : Closeable {

    private val raf: RandomAccessFile
    private var totalAudioBytes: Long = 0L
    private var closed = false

    init {
        outputFile.parentFile?.mkdirs()
        raf = RandomAccessFile(outputFile, "rw")
        raf.setLength(0)
        raf.write(buildHeader(0L))
    }

    @Synchronized
    fun writePcm(pcmBytes: ByteArray, offset: Int = 0, length: Int = pcmBytes.size - offset) {
        if (closed || length <= 0) return
        raf.write(pcmBytes, offset, length)
        totalAudioBytes += length
    }

    val writtenBytes: Long
        get() = totalAudioBytes

    val durationMs: Long
        get() {
            val byteRate = sampleRate.toLong() * channels * (bitsPerSample / 8)
            return if (byteRate > 0) (totalAudioBytes * 1000L) / byteRate else 0L
        }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try {
            raf.seek(0)
            raf.write(buildHeader(totalAudioBytes))
        } finally {
            raf.close()
        }
    }

    private fun buildHeader(dataLength: Long): ByteArray {
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val riffChunkSize = (36L + dataLength).toInt()

        val buf = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(riffChunkSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16) // PCM fmt chunk size
        buf.putShort(1) // PCM format
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign)
        buf.putShort(bitsPerSample.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataLength.toInt())
        return buf.array()
    }

    companion object {
        /**
         * Decodes a C1 Pro .AVO file (raw concatenated 160-byte stereo Opus frames) into a standard WAV file.
         * Applies optional AudioPreprocessor (HPF + smart AGC) so C1 Pro's low-gain raw Opus is
         * normalized to clear, ASR-ready loudness. Returns duration in milliseconds.
         */
        fun convertAvoToWav(
            avoFile: File,
            wavFile: File,
            channelMode: AudioChannelMode = AudioChannelMode.STEREO_MIX,
            keepStereo: Boolean = false,
            preprocessConfig: AudioPreprocessConfig? = AudioPreprocessConfig()
        ): Long {
            val decoder = OpusFrameDecoder()
            val preprocessor = if (!keepStereo && preprocessConfig != null) AudioPreprocessor(preprocessConfig) else null
            val outChannels = if (keepStereo) 2 else 1
            WavFileWriter(wavFile, sampleRate = 16000, channels = outChannels).use { writer ->
                avoFile.inputStream().use { input ->
                    val buf = ByteArray(160 * 50) // 1 second per read
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        val chunk = if (read == buf.size) buf else buf.copyOf(read)
                        val frames = decoder.feedBytes(chunk, channelMode)
                        for (frame in frames) {
                            val bytes = if (keepStereo) {
                                frame.stereoPcm16Le
                            } else {
                                preprocessor?.processPcm16Le(frame.monoPcm16Le)?.pcm16Le ?: frame.monoPcm16Le
                            }
                            writer.writePcm(bytes)
                        }
                    }
                }
                return writer.durationMs
            }
        }
    }
}
