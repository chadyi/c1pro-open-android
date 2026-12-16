package com.chadyi.c1pro.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        RecordingEntity::class,
        TranscriptSegmentEntity::class,
        HighlightEntity::class,
        SpeakerProfileEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun recordingDao(): RecordingDao
    abstract fun transcriptDao(): TranscriptDao
    abstract fun highlightDao(): HighlightDao
    abstract fun speakerProfileDao(): SpeakerProfileDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "c1pro_open.db"
                ).fallbackToDestructiveMigration().build().also { instance = it }
            }
        }
    }
}
