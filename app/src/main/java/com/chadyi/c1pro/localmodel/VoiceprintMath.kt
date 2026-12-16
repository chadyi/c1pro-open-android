package com.chadyi.c1pro.localmodel

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Pure JVM math utilities for voiceprint embedding serialization, L2 normalization,
 * cosine similarity matching, multi-sample averaging, and online unknown-speaker clustering.
 */
object VoiceprintMath {

    fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) sumSq += v.toDouble() * v.toDouble()
        val norm = sqrt(sumSq)
        if (norm < 1e-12) return vec.copyOf()
        return FloatArray(vec.size) { i -> (vec[i] / norm).toFloat() }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return -1f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            dot += av * bv
            normA += av * av
            normB += bv * bv
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom < 1e-12) 0f else (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    fun averageNormalized(vectors: List<FloatArray>): FloatArray {
        if (vectors.isEmpty()) return FloatArray(0)
        val dim = vectors.first().size
        val acc = DoubleArray(dim)
        var valid = 0
        for (v in vectors) {
            if (v.size != dim) continue
            val norm = l2Normalize(v)
            for (i in 0 until dim) acc[i] += norm[i].toDouble()
            valid++
        }
        if (valid == 0) return FloatArray(0)
        val avg = FloatArray(dim) { i -> (acc[i] / valid).toFloat() }
        return l2Normalize(avg)
    }

    fun floatArrayToBytes(vec: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(vec.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vec) buf.putFloat(v)
        return buf.array()
    }

    fun bytesToFloatArray(bytes: ByteArray): FloatArray {
        if (bytes.size < 4 || bytes.size % 4 != 0) return FloatArray(0)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = bytes.size / 4
        return FloatArray(count) { buf.getFloat() }
    }

    fun pcm16LeToFloatArray(pcm: ByteArray): FloatArray {
        val count = pcm.size / 2
        val out = FloatArray(count)
        for (i in 0 until count) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val sample = (hi shl 8) or lo
            out[i] = (sample / 32768.0f).coerceIn(-1.0f, 1.0f)
        }
        return out
    }
}

data class EnrolledVoiceprint(
    val profileId: Long,
    val name: String,
    val embedding: FloatArray
)

data class SpeakerMatchResult(
    val speakerId: Long?,
    val speakerLabel: String,
    val score: Float,
    val isEnrolledMatch: Boolean
)

/**
 * Stateful session speaker resolver:
 * 1. First checks enrolled named speaker profiles (cosine similarity >= enrolledThreshold).
 * 2. If unmatched, clusters dynamically against unknown speaker centroids in the same recording
 *    so distinct unknown voices are cleanly labeled "说话人 1", "说话人 2", etc.
 */
class OnlineSpeakerClusterer(
    private val enrolled: List<EnrolledVoiceprint>,
    private val enrolledThreshold: Float = 0.58f,
    private val clusterThreshold: Float = 0.52f,
    private val unknownPrefix: String = "说话人"
) {
    private data class DynamicCluster(
        val label: String,
        var centroid: FloatArray,
        var count: Int
    )

    private val dynamicClusters = mutableListOf<DynamicCluster>()

    fun identify(rawEmbedding: FloatArray): SpeakerMatchResult {
        if (rawEmbedding.isEmpty()) {
            return SpeakerMatchResult(null, "", 0f, false)
        }
        val vec = VoiceprintMath.l2Normalize(rawEmbedding)

        // 1. Try enrolled profiles first
        var bestProfile: EnrolledVoiceprint? = null
        var bestScore = -1f
        for (prof in enrolled) {
            val sim = VoiceprintMath.cosineSimilarity(vec, prof.embedding)
            if (sim > bestScore) {
                bestScore = sim
                bestProfile = prof
            }
        }
        if (bestProfile != null && bestScore >= enrolledThreshold) {
            return SpeakerMatchResult(
                speakerId = bestProfile.profileId,
                speakerLabel = bestProfile.name,
                score = bestScore,
                isEnrolledMatch = true
            )
        }

        // 2. Dynamic clustering for unknown speakers
        var bestCluster: DynamicCluster? = null
        var bestClusterScore = -1f
        for (cluster in dynamicClusters) {
            val sim = VoiceprintMath.cosineSimilarity(vec, cluster.centroid)
            if (sim > bestClusterScore) {
                bestClusterScore = sim
                bestCluster = cluster
            }
        }
        if (bestCluster != null && bestClusterScore >= clusterThreshold) {
            // Moving average centroid update
            val n = bestCluster.count.toFloat()
            val updated = FloatArray(vec.size) { i ->
                (bestCluster.centroid[i] * n + vec[i]) / (n + 1f)
            }
            bestCluster.centroid = VoiceprintMath.l2Normalize(updated)
            bestCluster.count += 1
            return SpeakerMatchResult(null, bestCluster.label, bestClusterScore, false)
        }

        val newLabel = "$unknownPrefix ${dynamicClusters.size + 1}"
        dynamicClusters.add(DynamicCluster(newLabel, vec, 1))
        return SpeakerMatchResult(null, newLabel, 1.0f, false)
    }
}
