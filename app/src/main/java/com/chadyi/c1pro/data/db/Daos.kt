package com.chadyi.c1pro.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class RecordingListItem(
    val id: Long,
    val penSessionId: Int?,
    val title: String,
    val sourceType: String,
    val wavFilePath: String,
    val createdAtMs: Long,
    val durationMs: Long,
    val status: String,
    val hasSummary: Boolean,
    val highlightCount: Int,
    val segmentCount: Int
)

@Dao
interface RecordingDao {
    @Query(
        """
        SELECT r.id, r.penSessionId, r.title, r.sourceType, r.wavFilePath,
               r.createdAtMs, r.durationMs, r.status,
               (LENGTH(r.summaryMarkdown) > 0) AS hasSummary,
               (SELECT COUNT(*) FROM highlights h WHERE h.recordingId = r.id) AS highlightCount,
               (SELECT COUNT(*) FROM transcript_segments s WHERE s.recordingId = r.id) AS segmentCount
        FROM recordings r
        ORDER BY r.createdAtMs DESC
        """
    )
    fun observeRecordingList(): Flow<List<RecordingListItem>>

    @Query("SELECT * FROM recordings WHERE id = :id")
    fun observeRecording(id: Long): Flow<RecordingEntity?>

    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun getRecordingById(id: Long): RecordingEntity?

    @Query("SELECT * FROM recordings WHERE penSessionId = :penSessionId LIMIT 1")
    suspend fun getByPenSessionId(penSessionId: Int): RecordingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(recording: RecordingEntity): Long

    @Update
    suspend fun update(recording: RecordingEntity)

    @Query("UPDATE recordings SET durationMs = :durationMs, status = :status WHERE id = :id")
    suspend fun updateProgress(id: Long, durationMs: Long, status: String)

    @Query("UPDATE recordings SET title = :title WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String)

    @Query(
        "UPDATE recordings SET summaryMarkdown = :markdown, summaryTemplateId = :templateId, summaryModelUsed = :model WHERE id = :id"
    )
    suspend fun updateSummary(id: Long, markdown: String, templateId: String, model: String)

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface TranscriptDao {
    @Query("SELECT * FROM transcript_segments WHERE recordingId = :recordingId ORDER BY startMs ASC, id ASC")
    fun observeSegments(recordingId: Long): Flow<List<TranscriptSegmentEntity>>

    @Query("SELECT * FROM transcript_segments WHERE recordingId = :recordingId ORDER BY startMs ASC, id ASC")
    suspend fun getSegments(recordingId: Long): List<TranscriptSegmentEntity>

    @Insert
    suspend fun insert(segment: TranscriptSegmentEntity): Long

    @Insert
    suspend fun insertAll(segments: List<TranscriptSegmentEntity>)

    @Query("DELETE FROM transcript_segments WHERE recordingId = :recordingId")
    suspend fun deleteForRecording(recordingId: Long)

    @Query(
        "UPDATE transcript_segments SET speakerLabel = :newLabel, speakerId = :speakerId WHERE recordingId = :recordingId AND speakerLabel = :oldLabel"
    )
    suspend fun renameSpeakerInRecording(
        recordingId: Long,
        oldLabel: String,
        newLabel: String,
        speakerId: Long?
    )

    @Query("UPDATE transcript_segments SET speakerLabel = :newLabel, speakerId = :speakerId WHERE id = :segmentId")
    suspend fun updateSegmentSpeaker(segmentId: Long, newLabel: String, speakerId: Long?)
}

@Dao
interface HighlightDao {
    @Query("SELECT * FROM highlights WHERE recordingId = :recordingId ORDER BY timestampMs ASC")
    fun observeHighlights(recordingId: Long): Flow<List<HighlightEntity>>

    @Query("SELECT * FROM highlights WHERE recordingId = :recordingId ORDER BY timestampMs ASC")
    suspend fun getHighlights(recordingId: Long): List<HighlightEntity>

    @Insert
    suspend fun insert(highlight: HighlightEntity): Long

    @Update
    suspend fun update(highlight: HighlightEntity)

    @Query("DELETE FROM highlights WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface SpeakerProfileDao {
    @Query("SELECT * FROM speaker_profiles ORDER BY name ASC")
    fun observeProfiles(): Flow<List<SpeakerProfileEntity>>

    @Query("SELECT * FROM speaker_profiles ORDER BY name ASC")
    suspend fun getAllProfiles(): List<SpeakerProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: SpeakerProfileEntity): Long

    @Delete
    suspend fun delete(profile: SpeakerProfileEntity)
}
