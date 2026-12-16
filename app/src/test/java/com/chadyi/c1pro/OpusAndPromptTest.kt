package com.chadyi.c1pro

import com.chadyi.c1pro.audio.AudioChannelMode
import com.chadyi.c1pro.audio.OpusFrameDecoder
import com.chadyi.c1pro.audio.WavFileWriter
import com.chadyi.c1pro.data.db.HighlightEntity
import com.chadyi.c1pro.data.db.RecordingEntity
import com.chadyi.c1pro.data.db.TranscriptSegmentEntity
import com.chadyi.c1pro.data.settings.AppSettings
import com.chadyi.c1pro.data.settings.SettingsRepository
import com.chadyi.c1pro.llm.HighlightPromptBuilder
import kotlinx.serialization.encodeToString
import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

class OpusAndPromptTest {

    @Test
    fun opusDecoder_decodesStereo160ByteFramesIntoWav() {
        // Generate two real 160-byte CBR stereo 16kHz 20ms Opus frames using Concentus encoder
        val encoder = OpusEncoder(16000, 2, OpusApplication.OPUS_APPLICATION_AUDIO).apply {
            bitrate = 64000
            useVBR = false
        }
        val pcmIn = ShortArray(320 * 2) { idx ->
            val sampleIdx = idx / 2
            (sin(2.0 * PI * 440.0 * sampleIdx / 16000.0) * 8000.0).toInt().toShort()
        }
        val frameBuf = ByteArray(160)
        val encodedLen = encoder.encode(pcmIn, 0, 320, frameBuf, 0, 160)
        assertTrue(encodedLen in 1..160)

        // Feed in 80-byte chunks just like C1 Pro BLE notifications
        val decoder = OpusFrameDecoder()
        val firstHalf = decoder.feedBytes(frameBuf.copyOfRange(0, 80), AudioChannelMode.STEREO_MIX)
        assertTrue(firstHalf.isEmpty())

        val secondHalf = decoder.feedBytes(frameBuf.copyOfRange(80, 160), AudioChannelMode.STEREO_MIX)
        assertEquals(1, secondHalf.size)
        assertEquals(320, secondHalf[0].sampleCountPerChannel)
        assertEquals(320 * 2, secondHalf[0].monoPcm16Le.size)
        assertEquals(320 * 4, secondHalf[0].stereoPcm16Le.size)

        // Verify WavFileWriter produces valid 44-byte RIFF header + PCM
        val tmpWav = File.createTempFile("c1pro_test_", ".wav")
        try {
            WavFileWriter(tmpWav, sampleRate = 16000, channels = 1).use { writer ->
                writer.writePcm(secondHalf[0].monoPcm16Le)
                assertEquals(20L, writer.durationMs)
            }
            val bytes = tmpWav.readBytes()
            assertEquals("RIFF", String(bytes, 0, 4))
            assertEquals("WAVE", String(bytes, 8, 4))
            assertEquals(44 + 640, bytes.size)
        } finally {
            tmpWav.delete()
        }
    }

    @Test
    fun highlightPromptBuilder_injectsHighlightsAndContext() {
        val settings = AppSettings()
        val rec = RecordingEntity(
            id = 1L,
            title = "产品评审会",
            sourceType = "C1PRO_BLE",
            wavFilePath = "/tmp/a.wav",
            durationMs = 120_000L
        )
        val segs = listOf(
            TranscriptSegmentEntity(1, 1L, 10_000L, 20_000L, "我们先过一下背景。", true, null, "张三"),
            TranscriptSegmentEntity(2, 1L, 55_000L, 65_000L, "下周三必须上线 v1.0 版本，预算上限 5 万。", true, null, "李四"),
            TranscriptSegmentEntity(3, 1L, 100_000L, 110_000L, "大家还有其他问题吗？", true, null, "张三")
        )
        val hls = listOf(
            HighlightEntity(1, 1L, 60_000L, "核心结论", "记住截止时间和预算", "VOLUME_KEY")
        )

        val prompt = HighlightPromptBuilder.buildUserPrompt(
            recording = rec,
            segments = segs,
            highlights = hls,
            template = settings.activeTemplate(),
            settings = settings
        )

        assertTrue(prompt.contains("产品评审会"))
        assertTrue(prompt.contains("[01:00]"))
        assertTrue(prompt.contains("核心结论"))
        assertTrue(prompt.contains("记住截止时间和预算"))
        assertTrue(prompt.contains("下周三必须上线 v1.0 版本"))
        assertTrue(prompt.contains("张三、李四"))
    }

    @Test
    fun settingsJsonBackup_roundTrip() {
        val original = AppSettings()
        val encoded = SettingsRepository.jsonCodec.encodeToString(original)
        val decoded = SettingsRepository.jsonCodec.decodeFromString<AppSettings>(encoded)
        assertEquals(original.llmProviders.size, decoded.llmProviders.size)
        assertEquals(original.asrProviders.size, decoded.asrProviders.size)
        assertEquals(original.promptTemplates.size, decoded.promptTemplates.size)
        assertEquals(original.hardwareSettings.bindToken, decoded.hardwareSettings.bindToken)
    }
}
