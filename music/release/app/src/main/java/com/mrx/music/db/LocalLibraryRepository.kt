package com.mrx.music.db

import android.content.Context
import com.mrx.music.data.OfflinePlaylist
import com.mrx.music.data.OfflinePlaylists
import com.mrx.music.data.model.SearchHistoryEntity
import com.mrx.music.data.model.Song
import com.mrx.music.data.spotify.LocalPlaylist
import com.mrx.music.db.dao.LocalLibraryDao
import com.mrx.music.db.entities.DownloadRecordEntity
import com.mrx.music.db.entities.FavoriteTrackEntity
import com.mrx.music.db.entities.ListeningHistoryEntity
import com.mrx.music.db.entities.ListeningProgressEntity
import com.mrx.music.db.entities.LocalTrackEntity
import com.mrx.music.db.entities.PlaylistEntity
import com.mrx.music.db.entities.PlaylistTrackCrossRef
import com.mrx.music.db.entities.SearchHistoryRecordEntity
import com.mrx.music.download.SavedSongMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Thread-safe repository bridging MRX Music's synchronous UI/player stores
 * with the durable ACID Room database ([MrxLocalDatabase]).
 *
 * All writes are serialized through [writeMutex] on [ioScope] so rapid bursts
 * never race or downgrade newer state, and uninitialized JVM unit-test callers
 * degrade cleanly to no-ops.
 */
object LocalLibraryRepository {

    const val SOURCE_OFFLINE = "OFFLINE"
    const val SOURCE_LOCAL = "LOCAL"
    const val KIND_ENTITY_SEARCH = "ENTITY"
    const val KIND_ADDON_SEARCH = "ADDON"

    @Volatile
    private var db: MrxLocalDatabase? = null

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()

    fun init(context: Context): MrxLocalDatabase {
        val database = MrxLocalDatabase.getInstance(context)
        db = database
        return database
    }

    fun databaseOrNull(): MrxLocalDatabase? = db

    private fun daoOrNull(): LocalLibraryDao? = db?.localLibraryDao()

    internal fun canonicalTrackKey(song: Song): String =
        canonicalTrackKey(song.videoId, song.localUri)

    internal fun canonicalTrackKey(videoId: String?, localUri: String?): String {
        val vid = videoId?.trim().orEmpty()
        if (vid.isNotEmpty()) return vid
        val uri = localUri?.trim().orEmpty()
        if (uri.isNotEmpty()) return "uri:$uri"
        return "unknown"
    }

    internal fun offlinePlaylistDbId(id: String): String = "offline:$id"

    internal fun localPlaylistDbId(id: String): String = "local:$id"

    internal fun toLocalTrackEntity(
        song: Song,
        durationMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
    ): LocalTrackEntity = LocalTrackEntity(
        trackKey = canonicalTrackKey(song),
        videoId = song.videoId.ifBlank { song.localUri.orEmpty() },
        title = song.title,
        artist = song.artist,
        albumId = song.albumId,
        albumName = song.albumName,
        thumbnailUrl = song.thumbnailUrl,
        durationText = song.durationText,
        durationMs = durationMs.coerceAtLeast(0L),
        localUri = song.localUri,
        localPath = song.localPath,
        dateAddedSec = song.localDateAddedSeconds,
        dateModifiedSec = song.localDateModifiedSeconds,
        trackNumber = song.trackNumber,
        updatedAtMs = nowMs,
    )

    internal fun buildOrderedRefs(
        playlistDbId: String,
        songs: List<Song>,
        nowMs: Long,
    ): Pair<List<LocalTrackEntity>, List<PlaylistTrackCrossRef>> {
        val seenKeys = LinkedHashSet<String>(songs.size)
        val tracks = ArrayList<LocalTrackEntity>(songs.size)
        val refs = ArrayList<PlaylistTrackCrossRef>(songs.size)
        for (song in songs) {
            val key = canonicalTrackKey(song)
            if (!seenKeys.add(key)) continue
            tracks += toLocalTrackEntity(song, nowMs = nowMs)
            refs += PlaylistTrackCrossRef(
                playlistId = playlistDbId,
                trackKey = key,
                position = refs.size,
                addedAtMs = nowMs,
            )
        }
        return tracks to refs
    }

    internal fun toDownloadRecordEntity(
        videoId: String,
        meta: SavedSongMetadata,
        nowMs: Long = System.currentTimeMillis(),
    ): DownloadRecordEntity = DownloadRecordEntity(
        videoId = videoId,
        trackKey = canonicalTrackKey(videoId, meta.uri),
        localUri = meta.uri,
        tempPath = null,
        title = meta.title,
        artist = meta.artist,
        albumName = meta.albumName,
        thumbnailUrl = meta.thumbnailUrl,
        durationText = meta.durationText,
        downloadFormat = meta.downloadFormat,
        status = "COMPLETED",
        byteSize = 0L,
        dateAddedSec = meta.dateAddedSeconds,
        updatedAtMs = nowMs,
    )

    fun syncOfflinePlaylists(list: List<OfflinePlaylist>) {
        val dao = daoOrNull() ?: return
        val snapshot = list.toList()
        ioScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                val tracksByKey = LinkedHashMap<String, LocalTrackEntity>()
                val playlists = ArrayList<PlaylistEntity>(snapshot.size)
                val refs = ArrayList<PlaylistTrackCrossRef>()
                val favs = ArrayList<FavoriteTrackEntity>()

                snapshot.forEachIndexed { index, playlist ->
                    val dbId = offlinePlaylistDbId(playlist.id)
                    val isLiked = playlist.id == OfflinePlaylists.LIKED_ID
                    playlists += PlaylistEntity(
                        id = dbId,
                        title = playlist.title,
                        sourceType = SOURCE_OFFLINE,
                        isSystemLiked = isLiked,
                        sortOrder = index,
                        createdAtMs = now,
                        updatedAtMs = now,
                    )
                    val (plTracks, plRefs) = buildOrderedRefs(dbId, playlist.songs, now)
                    plTracks.forEach { tracksByKey[it.trackKey] = it }
                    refs += plRefs
                    if (isLiked) {
                        plRefs.forEachIndexed { favIdx, ref ->
                            favs += FavoriteTrackEntity(
                                trackKey = ref.trackKey,
                                sortOrder = favIdx,
                                addedAtMs = now,
                            )
                        }
                    }
                }
                writeMutex.withLock {
                    dao.replacePlaylistsForSourceTx(
                        sourceType = SOURCE_OFFLINE,
                        tracks = tracksByKey.values.toList(),
                        playlists = playlists,
                        refs = refs,
                    )
                    dao.replaceFavoritesTx(tracks = emptyList(), favorites = favs)
                }
            }
        }
    }

    fun syncLocalPlaylists(list: List<LocalPlaylist>) {
        val dao = daoOrNull() ?: return
        val snapshot = list.toList()
        ioScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                val tracksByKey = LinkedHashMap<String, LocalTrackEntity>()
                val playlists = ArrayList<PlaylistEntity>(snapshot.size)
                val refs = ArrayList<PlaylistTrackCrossRef>()

                snapshot.forEachIndexed { index, playlist ->
                    val dbId = localPlaylistDbId(playlist.id)
                    playlists += PlaylistEntity(
                        id = dbId,
                        title = playlist.title,
                        sourceType = SOURCE_LOCAL,
                        isSystemLiked = false,
                        sortOrder = index,
                        createdAtMs = now,
                        updatedAtMs = now,
                    )
                    val (plTracks, plRefs) = buildOrderedRefs(dbId, playlist.songs, now)
                    plTracks.forEach { tracksByKey[it.trackKey] = it }
                    refs += plRefs
                }
                writeMutex.withLock {
                    dao.replacePlaylistsForSourceTx(
                        sourceType = SOURCE_LOCAL,
                        tracks = tracksByKey.values.toList(),
                        playlists = playlists,
                        refs = refs,
                    )
                }
            }
        }
    }

    internal fun syncSavedDownloads(
        savedMetadata: Map<String, SavedSongMetadata>,
    ) {
        val dao = daoOrNull() ?: return
        val snapshot = savedMetadata.toMap()
        ioScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                val tracks = LinkedHashMap<String, LocalTrackEntity>(snapshot.size)
                val records = ArrayList<DownloadRecordEntity>(snapshot.size)
                for ((vid, meta) in snapshot) {
                    val key = canonicalTrackKey(vid, meta.uri)
                    tracks[key] = LocalTrackEntity(
                        trackKey = key,
                        videoId = vid,
                        title = meta.title,
                        artist = meta.artist,
                        albumName = meta.albumName,
                        thumbnailUrl = meta.thumbnailUrl,
                        durationText = meta.durationText,
                        localUri = meta.uri,
                        dateAddedSec = meta.dateAddedSeconds,
                        updatedAtMs = now,
                    )
                    records += toDownloadRecordEntity(vid, meta, now)
                }
                writeMutex.withLock {
                    dao.replaceCompletedDownloadsTx(
                        tracks = tracks.values.toList(),
                        downloads = records,
                    )
                }
            }
        }
    }

    fun recordPlaySample(
        song: Song,
        listenedMs: Long,
        countsAsPlay: Boolean,
        positionMs: Long = listenedMs,
        durationMs: Long = 0L,
    ) {
        val dao = daoOrNull() ?: return
        ioScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                val key = canonicalTrackKey(song)
                val track = toLocalTrackEntity(song, durationMs = durationMs, nowMs = now)
                val completed = durationMs > 0L && positionMs >= (durationMs * 9L / 10L)
                val progress = ListeningProgressEntity(
                    trackKey = key,
                    positionMs = positionMs.coerceAtLeast(0L),
                    durationMs = durationMs.coerceAtLeast(0L),
                    completed = completed || countsAsPlay,
                    updatedAtMs = now,
                )
                val history = if (countsAsPlay) {
                    ListeningHistoryEntity(
                        trackKey = key,
                        playedAtMs = now,
                        listenedMs = listenedMs.coerceAtLeast(0L),
                        playCountDelta = 1,
                    )
                } else {
                    null
                }
                writeMutex.withLock {
                    dao.recordPlaybackSampleTx(track, history, progress)
                }
            }
        }
    }

    fun updateTrackProgress(
        song: Song,
        positionMs: Long,
        durationMs: Long = 0L,
    ) {
        val dao = daoOrNull() ?: return
        ioScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                val key = canonicalTrackKey(song)
                val track = toLocalTrackEntity(song, durationMs = durationMs, nowMs = now)
                val completed = durationMs > 0L && positionMs >= (durationMs * 9L / 10L)
                val progress = ListeningProgressEntity(
                    trackKey = key,
                    positionMs = positionMs.coerceAtLeast(0L),
                    durationMs = durationMs.coerceAtLeast(0L),
                    completed = completed,
                    updatedAtMs = now,
                )
                writeMutex.withLock {
                    dao.recordPlaybackSampleTx(track, null, progress)
                }
            }
        }
    }

    fun syncEntitySearchHistory(entries: List<SearchHistoryEntity>) {
        val dao = daoOrNull() ?: return
        val snapshot = entries.toList()
        ioScope.launch {
            runCatching {
                val rows = snapshot.map { item ->
                    SearchHistoryRecordEntity(
                        entryKey = "entity:${item.id}",
                        kind = KIND_ENTITY_SEARCH,
                        entityId = item.id,
                        queryText = item.title,
                        subtitle = item.subtitle,
                        thumbnailUrl = item.artworkUrl,
                        entityType = item.entityType.name,
                        recordedAtMs = item.timestamp,
                    )
                }
                writeMutex.withLock {
                    dao.replaceSearchHistoryKindTx(KIND_ENTITY_SEARCH, rows)
                }
            }
        }
    }

    fun syncAddonSearchHistory(queries: List<String>) {
        val dao = daoOrNull() ?: return
        val snapshot = queries.toList()
        ioScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                val rows = snapshot.mapIndexed { idx, q ->
                    SearchHistoryRecordEntity(
                        entryKey = "addon:${q.lowercase()}",
                        kind = KIND_ADDON_SEARCH,
                        entityId = q,
                        queryText = q,
                        subtitle = null,
                        thumbnailUrl = null,
                        entityType = "ADDON_QUERY",
                        recordedAtMs = (now - idx).coerceAtLeast(0L),
                    )
                }
                writeMutex.withLock {
                    dao.replaceSearchHistoryKindTx(KIND_ADDON_SEARCH, rows)
                }
            }
        }
    }
}
