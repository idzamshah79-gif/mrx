package com.mrx.music.db.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "local_tracks",
    indices = [
        Index(value = ["local_uri"]),
        Index(value = ["video_id"]),
        Index(value = ["title"]),
    ],
)
data class LocalTrackEntity(
    @PrimaryKey
    @ColumnInfo(name = "track_key")
    val trackKey: String,
    @ColumnInfo(name = "video_id")
    val videoId: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "artist")
    val artist: String,
    @ColumnInfo(name = "album_id")
    val albumId: String? = null,
    @ColumnInfo(name = "album_name")
    val albumName: String? = null,
    @ColumnInfo(name = "thumbnail_url")
    val thumbnailUrl: String? = null,
    @ColumnInfo(name = "duration_text")
    val durationText: String? = null,
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long = 0L,
    @ColumnInfo(name = "local_uri")
    val localUri: String? = null,
    @ColumnInfo(name = "local_path")
    val localPath: String? = null,
    @ColumnInfo(name = "date_added_sec")
    val dateAddedSec: Long? = null,
    @ColumnInfo(name = "date_modified_sec")
    val dateModifiedSec: Long? = null,
    @ColumnInfo(name = "track_number")
    val trackNumber: Int? = null,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long,
)

@Entity(
    tableName = "favorite_tracks",
    foreignKeys = [
        ForeignKey(
            entity = LocalTrackEntity::class,
            parentColumns = ["track_key"],
            childColumns = ["track_key"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["added_at_ms"]),
        Index(value = ["sort_order"]),
    ],
)
data class FavoriteTrackEntity(
    @PrimaryKey
    @ColumnInfo(name = "track_key")
    val trackKey: String,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int,
    @ColumnInfo(name = "added_at_ms")
    val addedAtMs: Long,
)

@Entity(
    tableName = "playlists",
    indices = [
        Index(value = ["source_type", "sort_order"]),
    ],
)
data class PlaylistEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "source_type")
    val sourceType: String,
    @ColumnInfo(name = "is_system_liked")
    val isSystemLiked: Boolean = false,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long,
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlist_id", "track_key"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlist_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = LocalTrackEntity::class,
            parentColumns = ["track_key"],
            childColumns = ["track_key"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["playlist_id", "position"]),
        Index(value = ["track_key"]),
    ],
)
data class PlaylistTrackCrossRef(
    @ColumnInfo(name = "playlist_id")
    val playlistId: String,
    @ColumnInfo(name = "track_key")
    val trackKey: String,
    @ColumnInfo(name = "position")
    val position: Int,
    @ColumnInfo(name = "added_at_ms")
    val addedAtMs: Long,
)

@Entity(
    tableName = "listening_history",
    foreignKeys = [
        ForeignKey(
            entity = LocalTrackEntity::class,
            parentColumns = ["track_key"],
            childColumns = ["track_key"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["played_at_ms"]),
        Index(value = ["track_key", "played_at_ms"]),
    ],
)
data class ListeningHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,
    @ColumnInfo(name = "track_key")
    val trackKey: String,
    @ColumnInfo(name = "played_at_ms")
    val playedAtMs: Long,
    @ColumnInfo(name = "listened_ms")
    val listenedMs: Long,
    @ColumnInfo(name = "play_count_delta")
    val playCountDelta: Int = 1,
)

@Entity(
    tableName = "listening_progress",
    foreignKeys = [
        ForeignKey(
            entity = LocalTrackEntity::class,
            parentColumns = ["track_key"],
            childColumns = ["track_key"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["updated_at_ms"]),
    ],
)
data class ListeningProgressEntity(
    @PrimaryKey
    @ColumnInfo(name = "track_key")
    val trackKey: String,
    @ColumnInfo(name = "position_ms")
    val positionMs: Long,
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long,
    @ColumnInfo(name = "completed")
    val completed: Boolean = false,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long,
)

@Entity(
    tableName = "download_records",
    foreignKeys = [
        ForeignKey(
            entity = LocalTrackEntity::class,
            parentColumns = ["track_key"],
            childColumns = ["track_key"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["status"]),
        Index(value = ["updated_at_ms"]),
        Index(value = ["track_key"]),
    ],
)
data class DownloadRecordEntity(
    @PrimaryKey
    @ColumnInfo(name = "video_id")
    val videoId: String,
    @ColumnInfo(name = "track_key")
    val trackKey: String? = null,
    @ColumnInfo(name = "local_uri")
    val localUri: String? = null,
    @ColumnInfo(name = "temp_path")
    val tempPath: String? = null,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "artist")
    val artist: String,
    @ColumnInfo(name = "album_name")
    val albumName: String? = null,
    @ColumnInfo(name = "thumbnail_url")
    val thumbnailUrl: String? = null,
    @ColumnInfo(name = "duration_text")
    val durationText: String? = null,
    @ColumnInfo(name = "download_format")
    val downloadFormat: String? = null,
    @ColumnInfo(name = "status")
    val status: String,
    @ColumnInfo(name = "byte_size")
    val byteSize: Long = 0L,
    @ColumnInfo(name = "date_added_sec")
    val dateAddedSec: Long? = null,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long,
)

@Entity(
    tableName = "search_history_records",
    indices = [
        Index(value = ["kind", "recorded_at_ms"]),
    ],
)
data class SearchHistoryRecordEntity(
    @PrimaryKey
    @ColumnInfo(name = "entry_key")
    val entryKey: String,
    @ColumnInfo(name = "kind")
    val kind: String,
    @ColumnInfo(name = "entity_id")
    val entityId: String,
    @ColumnInfo(name = "query_text")
    val queryText: String,
    @ColumnInfo(name = "subtitle")
    val subtitle: String? = null,
    @ColumnInfo(name = "thumbnail_url")
    val thumbnailUrl: String? = null,
    @ColumnInfo(name = "entity_type")
    val entityType: String? = null,
    @ColumnInfo(name = "recorded_at_ms")
    val recordedAtMs: Long,
)
