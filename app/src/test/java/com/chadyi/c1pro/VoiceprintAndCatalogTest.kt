package com.chadyi.c1pro

import com.chadyi.c1pro.localmodel.EnrolledVoiceprint
import com.chadyi.c1pro.localmodel.ModelCatalog
import com.chadyi.c1pro.localmodel.OnlineSpeakerClusterer
import com.chadyi.c1pro.localmodel.VoiceprintMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceprintAndCatalogTest {

    @Test
    fun modelCatalog_resolvesDirectAndMirrorUrls() {
        val senseVoice = ModelCatalog.byId("sensevoice_int8")
        assertNotNull(senseVoice)
        val direct = ModelCatalog.resolveDownloadUrl(senseVoice!!, "")
        assertTrue(direct.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/"))

        val mirrored = ModelCatalog.resolveDownloadUrl(senseVoice, "https://gh-proxy.org")
        assertTrue(mirrored.startsWith("https://gh-proxy.org/https://github.com/"))

        assertNotNull(ModelCatalog.byId("parakeet_tdt_v3_int8"))
        assertNotNull(ModelCatalog.byId("whisper_tiny"))
        assertNotNull(ModelCatalog.byId("campplus_zh_en"))
        assertNotNull(ModelCatalog.byId("silero_vad_int8"))
    }

    @Test
    fun voiceprintMath_serializationAndSimilarity() {
        val a = VoiceprintMath.l2Normalize(floatArrayOf(1f, 2f, 3f, 4f))
        val bytes = VoiceprintMath.floatArrayToBytes(a)
        val restored = VoiceprintMath.bytesToFloatArray(bytes)
        assertEquals(a.size, restored.size)
        assertEquals(1.0f, VoiceprintMath.cosineSimilarity(a, restored), 1e-4f)

        val ortho = VoiceprintMath.l2Normalize(floatArrayOf(-2f, 1f, 0f, 0f))
        assertTrue(VoiceprintMath.cosineSimilarity(a, ortho) < 0.01f)
    }

    @Test
    fun onlineSpeakerClusterer_identifiesEnrolledAndClustersUnknowns() {
        val aliceVec = VoiceprintMath.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f))
        val bobVec = VoiceprintMath.l2Normalize(floatArrayOf(0f, 1f, 0f, 0f))
        val clusterer = OnlineSpeakerClusterer(
            enrolled = listOf(EnrolledVoiceprint(10L, "张三", aliceVec)),
            enrolledThreshold = 0.60f,
            clusterThreshold = 0.55f,
            unknownPrefix = "说话人"
        )

        val m1 = clusterer.identify(floatArrayOf(0.95f, 0.1f, 0f, 0f))
        assertTrue(m1.isEnrolledMatch)
        assertEquals("张三", m1.speakerLabel)
        assertEquals(10L, m1.speakerId)

        val u1 = clusterer.identify(bobVec)
        assertFalse(u1.isEnrolledMatch)
        assertEquals("说话人 1", u1.speakerLabel)

        val u1Again = clusterer.identify(floatArrayOf(0.05f, 0.99f, 0f, 0f))
        assertEquals("说话人 1", u1Again.speakerLabel)

        val u2 = clusterer.identify(floatArrayOf(0f, 0f, 1f, 0f))
        assertEquals("说话人 2", u2.speakerLabel)
    }
}
