package com.ramphal.uploadfiletestapp

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.*
import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Entity(tableName = "downloaded_files")
data class DownloadedFile(
    @PrimaryKey val mediaId: Long, // The MediaStore ID (Long)
    val fileName: String,          // The filename (e.g., "test_2026.mp4")
    val uriString: String,         // The Uri as a string for quick access
    val category: String,          // e.g., "Videos", "Images"
    val timestamp: Long = System.currentTimeMillis()
)


@Dao
interface DownloadDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFile(file: DownloadedFile)

    @Query("SELECT * FROM downloaded_files ORDER BY timestamp DESC")
    suspend fun getAllFiles(): List<DownloadedFile>

    @Query("SELECT * FROM downloaded_files WHERE mediaId = :id")
    suspend fun getFileById(id: Long): DownloadedFile?

    @Query("SELECT * FROM downloaded_files ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestDownload(): DownloadedFile?

    @Delete
    suspend fun deleteFile(file: DownloadedFile)
}

@Database(entities = [DownloadedFile::class], version = 1)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "download_db"
                ).build()
                INSTANCE = instance
                instance
            }
        }
    }
}