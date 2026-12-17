package com.chadyi.c1pro

import com.chadyi.c1pro.asr.VolcServerFrame
import com.chadyi.c1pro.asr.VolcengineAsrProtocol
import com.chadyi.c1pro.data.settings.AsrEngineType
import com.chadyi.c1pro.data.settings.AsrProviderConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VolcengineAsrProtocolTest {

    @Test
    fun buildsValidFullClientAndAudioFrames() {
        val initFrame = VolcengineAsrProtocol.buildFullClientRequestFrame("""{"request":{"model_name":"bigmodel"}}""", sequence = 1)
        assertEquals(0x11.toByte(), initFrame[0])
        assertEquals(0x11.toByte(), initFrame[1])
        assertEquals(0x11.toByte(), initFrame[2])
        assertEquals(0x00.toByte(), initFrame[3])
        val initSeq = ByteBuffer.wrap(initFrame, 4, 4).order(ByteOrder.BIG_ENDIAN).int
        assertEquals(1, initSeq)
        val payloadLen = ByteBuffer.wrap(initFrame, 8, 4).order(ByteOrder.BIG_ENDIAN).int
        assertEquals(initFrame.size - 12, payloadLen)
        val inflated = VolcengineAsrProtocol.gunzip(initFrame.copyOfRange(12, initFrame.size)).toString(Charsets.UTF_8)
        assertTrue(inflated.contains("bigmodel"))

        val normalAudio = VolcengineAsrProtocol.buildAudioChunkFrame(ByteArray(320) { 1 }, sequence = 2, isLast = false)
        assertEquals(0x11.toByte(), normalAudio[0])
        assertEquals(0x21.toByte(), normalAudio[1])
        assertEquals(0x01.toByte(), normalAudio[2])
        assertEquals(2, ByteBuffer.wrap(normalAudio, 4, 4).order(ByteOrder.BIG_ENDIAN).int)

        val finalEmpty = VolcengineAsrProtocol.buildAudioChunkFrame(ByteArray(0), sequence = 3, isLast = true)
        assertEquals(0x11.toByte(), finalEmpty[0])
        assertEquals(0x23.toByte(), finalEmpty[1])
        assertEquals(0x00.toByte(), finalEmpty[2])
        assertEquals(-3, ByteBuffer.wrap(finalEmpty, 4, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertEquals(12, finalEmpty.size)
    }

    @Test
    fun parsesGzippedServerResponseAndErrorFrames() {
        val sampleJson = """
            {
              "result": {
                "text": "你好世界 正在测试",
                "utterances": [
                  {"text": "你好世界", "start_time": 100, "end_time": 900, "definite": true, "additions": {"speaker": "1"}},
                  {"text": "正在测试", "start_time": 950, "end_time": 1500, "definite": false}
                ]
              }
            }
        """.trimIndent()
        val gz = VolcengineAsrProtocol.gzip(sampleJson.toByteArray(Charsets.UTF_8))
        val hdr = VolcengineAsrProtocol.buildHeader(
            messageType = VolcengineAsrProtocol.MSG_FULL_SERVER_RESPONSE,
            flags = VolcengineAsrProtocol.FLAG_POS_SEQ,
            serialization = VolcengineAsrProtocol.SERIAL_JSON,
            compression = VolcengineAsrProtocol.COMPRESS_GZIP
        )
        val packet = ByteBuffer.allocate(4 + 4 + 4 + gz.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(hdr)
            .putInt(2)
            .putInt(gz.size)
            .put(gz)
            .array()

        val parsed = VolcengineAsrProtocol.parseServerFrame(packet) as VolcServerFrame.FullResponse
        assertEquals(2, parsed.sequence)
        assertFalse(parsed.isLast)

        val root = Json.parseToJsonElement(parsed.jsonText).jsonObject
        val (_, utterances) = VolcengineAsrProtocol.parseUtterancesFromJson(root, "说话人", defaultDefinite = false)
        assertEquals(2, utterances.size)
        assertEquals("你好世界", utterances[0].text)
        assertTrue(utterances[0].definite)
        assertEquals("说话人 1", utterances[0].speakerLabel)
        assertFalse(utterances[1].definite)

        // When definite field is omitted, streaming defaults to false while batch defaults to true
        val omittedDef = Json.parseToJsonElement("""{"result":{"utterances":[{"text":"测试中","start_time":0,"end_time":500}]}}""").jsonObject
        assertFalse(VolcengineAsrProtocol.parseUtterancesFromJson(omittedDef, "说话人", defaultDefinite = false).second[0].definite)
        assertTrue(VolcengineAsrProtocol.parseUtterancesFromJson(omittedDef, "说话人", defaultDefinite = true).second[0].definite)

        // Error frame test
        val errMsg = "invalid access token".toByteArray(Charsets.UTF_8)
        val errHdr = VolcengineAsrProtocol.buildHeader(
            messageType = VolcengineAsrProtocol.MSG_SERVER_ERROR,
            flags = 0,
            serialization = VolcengineAsrProtocol.SERIAL_JSON,
            compression = VolcengineAsrProtocol.COMPRESS_NONE
        )
        val errPkt = ByteBuffer.allocate(4 + 4 + 4 + errMsg.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(errHdr)
            .putInt(45000001)
            .putInt(errMsg.size)
            .put(errMsg)
            .array()

        val errParsed = VolcengineAsrProtocol.parseServerFrame(errPkt) as VolcServerFrame.ErrorResponse
        assertEquals(45000001, errParsed.errorCode)
        assertEquals("invalid access token", errParsed.message)
    }

    @Test
    fun appliesAllThreeAuthHeaderStyles() {
        val cfg1 = AsrProviderConfig(
            id = "v1",
            name = "Volc",
            engineType = AsrEngineType.VOLCENGINE_BIGMODEL_STREAMING,
            endpointUrl = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async",
            appId = "123456",
            apiKey = "tok_abc",
            model = "volc.seedasr.sauc.duration"
        )
        val b1 = Request.Builder().url("https://openspeech.bytedance.com")
        VolcengineAsrProtocol.applyAuthHeaders(b1, cfg1, "cid-1", VolcengineAsrProtocol.DEFAULT_STREAMING_RESOURCE_ID)
        val r1 = b1.build()
        assertEquals("123456", r1.header("X-Api-App-Key"))
        assertEquals("tok_abc", r1.header("X-Api-Access-Key"))
        assertEquals("volc.seedasr.sauc.duration", r1.header("X-Api-Resource-Id"))
        assertEquals("cid-1", r1.header("X-Api-Connect-Id"))

        val cfg2 = cfg1.copy(appId = "", apiKey = "999888:tok_xyz")
        val b2 = Request.Builder().url("https://openspeech.bytedance.com")
        VolcengineAsrProtocol.applyAuthHeaders(b2, cfg2, "cid-2", VolcengineAsrProtocol.DEFAULT_STREAMING_RESOURCE_ID)
        val r2 = b2.build()
        assertEquals("999888", r2.header("X-Api-App-Key"))
        assertEquals("tok_xyz", r2.header("X-Api-Access-Key"))

        val cfg3 = cfg1.copy(appId = "", apiKey = "unified_api_key_only", model = "")
        val b3 = Request.Builder().url("https://openspeech.bytedance.com")
        VolcengineAsrProtocol.applyAuthHeaders(b3, cfg3, "cid-3", VolcengineAsrProtocol.DEFAULT_FILE_RESOURCE_ID, isHttpFlash = true)
        val r3 = b3.build()
        assertEquals("unified_api_key_only", r3.header("X-Api-Key"))
        assertEquals("volc.seedasr.auc", r3.header("X-Api-Resource-Id"))
        assertEquals("cid-3", r3.header("X-Api-Request-Id"))
        assertEquals("-1", r3.header("X-Api-Sequence"))

        assertEquals(
            "https://openspeech.bytedance.com/api/v3/auc/bigmodel/query",
            VolcengineAsrProtocol.deriveQueryUrl("https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit")
        )
    }
}
