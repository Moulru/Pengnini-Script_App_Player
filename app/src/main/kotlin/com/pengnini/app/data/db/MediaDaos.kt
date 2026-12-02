package com.pengnini.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** 사용자 데이터 LEFT JOIN 공통 컬럼. video_user_data를 영상·만화·음성이 함께 쓴다. */
private const val USER_COLS = """
    COALESCE(u.rating, 0) AS rating,
    COALESCE(u.favorite, 0) AS favorite,
    COALESCE(u.tags, '') AS tags,
    COALESCE(u.lastPositionMs, 0) AS progress,
    u.customTitle AS customTitle
"""

@Dao
interface BookDao {
    @Query("SELECT b.*, $USER_COLS FROM books b LEFT JOIN video_user_data u ON u.uri = b.uri ORDER BY b.addedAt DESC")
    fun observeAll(): Flow<List<BookItem>>

    @Query("SELECT * FROM books WHERE uri = :uri")
    suspend fun get(uri: String): BookEntity?

    @Query("SELECT * FROM books WHERE folderUri = :folderUri")
    suspend fun getByFolder(folderUri: String): List<BookEntity>

    @Query("SELECT uri FROM books WHERE folderUri != :folderUri")
    suspend fun urisOutsideFolder(folderUri: String): List<String>

    @Query("SELECT folderUri, COUNT(*) AS n FROM books GROUP BY folderUri")
    fun observeCounts(): Flow<List<FolderCount>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<BookEntity>)

    @Query("UPDATE books SET pageCount = :count WHERE uri = :uri")
    suspend fun setPageCount(uri: String, count: Int)

    @Query("DELETE FROM books WHERE uri IN (:uris)")
    suspend fun deleteAll(uris: List<String>)

    @Query("DELETE FROM books WHERE folderUri = :folderUri")
    suspend fun deleteByFolder(folderUri: String)

    @Query("DELETE FROM books")
    suspend fun clear()
}

@Dao
interface AudioDao {
    @Query("SELECT w.*, $USER_COLS FROM audio_works w LEFT JOIN video_user_data u ON u.uri = w.uri ORDER BY w.addedAt DESC")
    fun observeWorks(): Flow<List<AudioWorkItem>>

    @Query("SELECT w.*, $USER_COLS FROM audio_works w LEFT JOIN video_user_data u ON u.uri = w.uri WHERE w.uri = :uri")
    fun observeWork(uri: String): Flow<AudioWorkItem?>

    @Query("SELECT * FROM audio_tracks WHERE workUri = :workUri ORDER BY position ASC")
    fun observeTracks(workUri: String): Flow<List<AudioTrackEntity>>

    @Query("SELECT * FROM audio_tracks WHERE workUri = :workUri ORDER BY position ASC")
    suspend fun getTracks(workUri: String): List<AudioTrackEntity>

    @Query("SELECT * FROM audio_tracks WHERE folderUri = :folderUri")
    suspend fun getTracksByFolder(folderUri: String): List<AudioTrackEntity>

    @Query("SELECT uri FROM audio_tracks WHERE folderUri != :folderUri AND isVideo = 1")
    suspend fun videoTrackUrisOutsideFolder(folderUri: String): List<String>

    @Query("SELECT COUNT(*) FROM audio_tracks WHERE funscriptUri = :scriptUri")
    suspend fun countByFunscript(scriptUri: String): Int

    @Query("SELECT * FROM audio_works WHERE folderUri = :folderUri")
    suspend fun getWorksByFolder(folderUri: String): List<AudioWorkEntity>

    @Query("SELECT uri FROM audio_works WHERE folderUri != :folderUri")
    suspend fun workUrisOutsideFolder(folderUri: String): List<String>

    @Query("SELECT folderUri, COUNT(*) AS n FROM audio_works GROUP BY folderUri")
    fun observeCounts(): Flow<List<FolderCount>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorks(items: List<AudioWorkEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTracks(items: List<AudioTrackEntity>)

    @Query("DELETE FROM audio_works WHERE uri IN (:uris)")
    suspend fun deleteWorks(uris: List<String>)

    @Query("DELETE FROM audio_tracks WHERE workUri IN (:workUris)")
    suspend fun deleteTracksOfWorks(workUris: List<String>)

    @Query("DELETE FROM audio_works WHERE folderUri = :folderUri")
    suspend fun deleteWorksByFolder(folderUri: String)

    @Query("DELETE FROM audio_tracks WHERE folderUri = :folderUri")
    suspend fun deleteTracksByFolder(folderUri: String)

    @Query("DELETE FROM audio_works")
    suspend fun clearWorks()

    @Query("DELETE FROM audio_tracks")
    suspend fun clearTracks()
}

@Dao
interface VoiceFolderDao {
    @Query("SELECT * FROM voice_folders")
    fun observeAll(): Flow<List<VoiceFolderEntity>>

    @Query("SELECT * FROM voice_folders")
    suspend fun getAll(): List<VoiceFolderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: VoiceFolderEntity)

    @Query("DELETE FROM voice_folders WHERE identity = :identity")
    suspend fun delete(identity: String)

    @Query("DELETE FROM voice_folders WHERE rootUri = :rootUri")
    suspend fun deleteByRoot(rootUri: String)

    @Query("DELETE FROM voice_folders")
    suspend fun clear()
}

@Dao
interface HitomiSavedDao {
    @Query("SELECT * FROM hitomi_saved ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<HitomiSavedEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM hitomi_saved WHERE id = :id)")
    suspend fun exists(id: Int): Boolean

    @Query("SELECT id FROM hitomi_saved")
    fun observeIds(): Flow<List<Int>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: HitomiSavedEntity)

    @Query("DELETE FROM hitomi_saved WHERE id = :id")
    suspend fun delete(id: Int)

    @Query("DELETE FROM hitomi_saved")
    suspend fun clear()
}

/** 등록 폴더별 항목 수(폴더 탭 요약). */
data class FolderCount(val folderUri: String, val n: Int)
