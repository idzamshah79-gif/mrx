package com.mrx.music.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.mrx.music.db.entities.DownloadRecordEntity
import com.mrx.music.db.entities.FavoriteTrackEntity
import com.mrx.music.db.entities.ListeningHistoryEntity
import com.mrx.music.db.entities.ListeningProgressEntity
import com.mrx.music.db.entities.LocalTrackEntity
import com.mrx.music.db.entities.PlaylistEntity
import com.mrx.music.db.entities.PlaylistTrackCrossRef
import com.mrx.music.db.entities.SearchHistoryRecordEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalLibraryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrack(track: LocalTrackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTracks(tracks: List<LocalTrackEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylists(playlists: List<PlaylistEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistTrackRefs(refs: List<PlaylistTrackCrossRef>)

    @Query(
        "DELETE FROM playlist_tracks WHERE playlist_id IN (SELECT id FROM playlists WHERE source_type = :sourceType)",
    )
    suspend fun deletePlaylistTrackRefsForSource(sourceType: String)

    @Query("DELETE FROM playlists WHERE source_type = :sourceType")
    suspend fun deletePlaylistsForSource(sourceType: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFavorites(favorites: List<FavoriteTrackEntity>)

    @Query("DELETE FROM favorite_tracks")
    suspend fun clearFavorites()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertListeningHistory(event: ListeningHistoryEntity)

    @Query(
        "DELETE FROM listening_history WHERE id NOT IN (SELECT id FROM listening_history ORDER BY played_at_ms DESC LIMIT :keepLimit)",
    )
    suspend fun trimListeningHistory(keepLimit: Int = 5000)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertListeningProgress(progress: ListeningProgressEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDownloads(downloads: List<DownloadRecordEntity>)

    @Query("DELETE FROM download_records WHERE status = :status")
    suspend fun deleteDownloadsWithStatus(status: String)

    @Query("DELETE FROM download_records WHERE video_id = :videoId")
    suspend fun deleteDownloadByVideoId(videoId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSearchHistory(entries: List<SearchHistoryRecordEntity>)

    @Query("DELETE FROM search_history_records WHERE kind = :kind")
    suspend fun deleteSearchHistoryByKind(kind: String)

    @Transaction
    suspend fun replacePlaylistsForSourceTx(
        sourceType: String,
        tracks: List<LocalTrackEntity>,
        playlists: List<PlaylistEntity>,
        refs: List<PlaylistTrackCrossRef>,
    ) {
        if (tracks.isNotEmpty()) upsertTracks(tracks)
        deletePlaylistTrackRefsForSource(sourceType)
        deletePlaylistsForSource(sourceType)
        if (playlists.isNotEmpty()) upsertPlaylists(playlists)
        if (refs.isNotEmpty()) insertPlaylistTrackRefs(refs)
    }

    @Transaction
    suspend fun replaceFavoritesTx(
        tracks: List<LocalTrackEntity>,
        favorites: List<FavoriteTrackEntity>,
    ) {
        if (tracks.isNotEmpty()) upsertTracks(tracks)
        clearFavorites()
        if (favorites.isNotEmpty()) upsertFavorites(favorites)
    }

    @Transaction
    suspend fun recordPlaybackSampleTx(
        track: LocalTrackEntity,
        historyEvent: ListeningHistoryEntity?,
        progress: ListeningProgressEntity,
    ) {
        upsertTrack(track)
        upsertListeningProgress(progress)
        if (historyEvent != null) {
            insertListeningHistory(historyEvent)
            trimListeningHistory()
        }
    }

    @Transaction
    suspend fun replaceCompletedDownloadsTx(
        tracks: List<LocalTrackEntity>,
        downloads: List<DownloadRecordEntity>,
    ) {
        if (tracks.isNotEmpty()) upsertTracks(tracks)
        deleteDownloadsWithStatus("COMPLETED")
        if (downloads.isNotEmpty()) upsertDownloads(downloads)
    }

    @Transaction
    suspend fun replaceSearchHistoryKindTx(
        kind: String,
        entries: List<SearchHistoryRecordEntity>,
    ) {
        deleteSearchHistoryByKind(kind)
        if (entries.isNotEmpty()) upsertSearchHistory(entries)
    }

    @Query("SELECT * FROM playlists WHERE source_type = :sourceType ORDER BY sort_order ASC")
    fun observePlaylistsBySource(sourceType: String): Flow<List<PlaylistEntity>>

    @Query(
        "SELECT t.* FROM local_tracks t INNER JOIN playlist_tracks pt ON t.track_key = pt.track_key WHERE pt.playlist_id = :playlistId ORDER BY pt.position ASC",
    )
    suspend fun getOrderedTracksForPlaylist(playlistId: String): List<LocalTrackEntity>

    @Query(
        "SELECT t.* FROM local_tracks t INNER JOIN favorite_tracks f ON t.track_key = f.track_key ORDER BY f.sort_order ASC",
    )
    fun observeFavoriteTracks(): Flow<List<LocalTrackEntity>>

    @Query("SELECT * FROM listening_history ORDER BY played_at_ms DESC LIMIT :limit")
    fun observeRecentHistory(limit: Int = 100): Flow<List<ListeningHistoryEntity>>

    @Query("SELECT * FROM listening_progress WHERE track_key = :trackKey")
    suspend fun getProgressForTrack(trackKey: String): ListeningProgressEntity?

    @Query("SELECT * FROM listening_progress ORDER BY updated_at_ms DESC LIMIT :limit")
    fun observeRecentProgress(limit: Int = 50): Flow<List<ListeningProgressEntity>>

    @Query("SELECT * FROM download_records ORDER BY updated_at_ms DESC")
    fun observeDownloads(): Flow<List<DownloadRecordEntity>>

    @Query("SELECT * FROM search_history_records WHERE kind = :kind ORDER BY recorded_at_ms DESC")
    fun observeSearchHistory(kind: String): Flow<List<SearchHistoryRecordEntity>>

    @Query("SELECT COUNT(*) FROM playlists")
    suspend fun countPlaylists(): Int

    @Query("SELECT COUNT(*) FROM favorite_tracks")
    suspend fun countFavorites(): Int

    @Query("SELECT COUNT(*) FROM download_records WHERE status = 'COMPLETED'")
    suspend fun countCompletedDownloads(): Int
}
