package com.chadyi.c1pro.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val penSessionId: Int? = null,
    val title: String,
    val sourceType: String, // C1PRO_BLE, C1PRO_WIFI, C1PRO_USB, PHONE_MIC
    val wavFilePath: String,
    val avoFilePath: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val durationMs: Long = 0L,
    val status: String = "DONE", // RECORDING, TRANSCRIBING, DONE
    val summaryMarkdown: String = "",
    val summaryTemplateId: String = "",
    val summaryModelUsed: String = ""
)

@Entity(
    tableName = "transcript_segments",
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("recordingId")]
)
data class TranscriptSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val recordingId: Long,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val isFinal: Boolean = true,
    // Speaker diarization & Phase 2 voiceprint link
    val speakerId: Long? = null,
    val speakerLabel: String = "",
    val confidence: Float = 1.0f
)

@Entity(
    tableName = "highlights",
    foreignKeys = [
        ForeignKey(
            entity = RecordingEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("recordingId")]
)
data class HighlightEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val recordingId: Long,
    val timestampMs: Long,
    val label: String = "重点",
    val note: String = "",
    val triggerSource: String = "UI_BUTTON", // VOLUME_KEY, NOTIFICATION, UI_BUTTON
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * Speaker directory & Phase 2 local voiceprint profile schema.
 * In V1: stores named speakers & color tags mapped onto cloud diarization labels.
 * In V2: embeddingBlob stores 192/256-dim float32 CAM++ / 3D-Speaker ONNX voiceprint vectors.
 */
@Entity(tableName = "speaker_profiles")
data class SpeakerProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val roleOrNotes: String = "",
    val colorHex: String = "#2563EB",
    val embeddingBlob: ByteArray? = null,
    val sampleAudioPath: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpeakerProfileEntity) return false
        return id == other.id &&
            name == other.name &&
            roleOrNotes == other.roleOrNotes &&
            colorHex == other.colorHex &&
            embeddingBlob.contentEquals(other.embeddingBlob) &&
            sampleAudioPath == other.sampleAudioPath &&
            createdAtMs == other.createdAtMs
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + roleOrNotes.hashCode()
        result = 31 * result + colorHex.hashCode()
        result = 31 * result + (embeddingBlob?.contentHashCode() ?: 0)
        return result
    }
}
