package com.mrx.music.data

import com.mrx.music.data.model.Song
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI

/**
 * Pure Kotlin playlist manipulation and portability helpers (reorder, sort, M3U/JSON import & export)
 * shared by [OfflinePlaylists] and [com.mrx.music.data.spotify.LocalPlaylistStore].
 */
object PlaylistPortability {

    enum class SortMode {
        CUSTOM,
        TITLE_ASC,
        ARTIST_ASC,
        DURATION_ASC,
    }

    @Serializable
    private data class ExportedSong(
        val videoId: String,
        val title: String,
        val artist: String,
        val thumbnailUrl: String? = null,
        val durationText: String? = null,
        val albumId: String? = null,
        val albumName: String? = null,
        val localUri: String? = null,
        val localPath: String? = null,
    )

    @Serializable
    private data class ExportedPlaylist(
        val format: String = "mrx-music-playlist-v1",
        val title: String,
        val songs: List<ExportedSong>,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    /** Moves one track from [fromIndex] to [toIndex] without mutating the source list. */
    fun moveSong(songs: List<Song>, fromIndex: Int, toIndex: Int): List<Song> {
        if (fromIndex !in songs.indices || toIndex !in songs.indices || fromIndex == toIndex) {
            return songs
        }
        val mutable = songs.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        return mutable
    }

    /** Returns a copy of [songs] ordered by [mode]. */
    fun sortSongs(songs: List<Song>, mode: SortMode): List<Song> = when (mode) {
        SortMode.CUSTOM -> songs
        SortMode.TITLE_ASC -> songs.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        SortMode.ARTIST_ASC -> songs.sortedWith(
            compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.artist }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title },
        )
        SortMode.DURATION_ASC -> songs.sortedWith(
            compareBy<Song> { parseDurationSeconds(it.durationText) ?: Long.MAX_VALUE }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title },
        )
    }

    /** Serializes a playlist into extended M3U8 text. */
    fun exportM3u(title: String, songs: List<Song>): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#PLAYLIST:${title.trim().ifEmpty { "MRX Playlist" }}")
        for (song in songs) {
            val seconds = parseDurationSeconds(song.durationText) ?: -1L
            val label = listOfNotNull(
                song.artist.takeIf { it.isNotBlank() },
                song.title.takeIf { it.isNotBlank() },
            ).joinToString(" - ").ifEmpty { song.videoId }
            appendLine("#EXTINF:$seconds,$label")
            val target = song.localPath?.takeIf { it.isNotBlank() }
                ?: song.localUri?.takeIf { it.isNotBlank() }
                ?: "https://music.youtube.com/watch?v=${song.videoId}"
            appendLine(target)
        }
    }

    /**
     * Parses extended M3U text into a `(title, songs)` pair.
     * Local URIs/paths are delegated to [resolveLocalSong] when present.
     */
    fun importM3u(
        raw: String,
        fallbackTitle: String = "Imported Playlist",
        resolveLocalSong: (String) -> Song? = { null },
    ): Pair<String, List<Song>> {
        var title = fallbackTitle
        var pendingExtInfTitle: String? = null
        var pendingArtist: String? = null
        var pendingDuration: String? = null
        val imported = mutableListOf<Song>()

        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#PLAYLIST:", ignoreCase = true)) {
                val parsed = line.substringAfter(':').trim()
                if (parsed.isNotEmpty()) title = parsed
                continue
            }
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                val meta = line.substringAfter(':')
                val durationPart = meta.substringBefore(',').trim().toLongOrNull()
                pendingDuration = durationPart?.takeIf { it > 0L }?.let(::formatSeconds)
                val label = meta.substringAfter(',', "").trim()
                val splitIdx = label.indexOf(" - ")
                if (splitIdx > 0) {
                    pendingArtist = label.substring(0, splitIdx).trim()
                    pendingExtInfTitle = label.substring(splitIdx + 3).trim()
                } else {
                    pendingArtist = ""
                    pendingExtInfTitle = label
                }
                continue
            }
            if (line.startsWith("#")) continue

            val videoId = extractYouTubeVideoId(line)
            val resolvedLocal = if (videoId == null) resolveLocalSong(line) else null
            val song = resolvedLocal ?: if (videoId != null) {
                Song(
                    videoId = videoId,
                    title = pendingExtInfTitle?.ifEmpty { videoId } ?: videoId,
                    artist = pendingArtist.orEmpty(),
                    thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                    durationText = pendingDuration,
                )
            } else {
                val baseName = line.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
                Song(
                    videoId = "local_${Integer.toHexString(line.hashCode())}",
                    title = pendingExtInfTitle?.ifEmpty { baseName } ?: baseName,
                    artist = pendingArtist.orEmpty(),
                    thumbnailUrl = null,
                    durationText = pendingDuration,
                    localUri = if (line.contains("://")) line else null,
                    localPath = if (!line.contains("://")) line else null,
                )
            }
            imported += song
            pendingExtInfTitle = null
            pendingArtist = null
            pendingDuration = null
        }
        return title to imported
    }

    /** Exports a playlist to structured JSON compatible across MRX Android and MRX Web. */
    fun exportJson(title: String, songs: List<Song>): String {
        val payload = ExportedPlaylist(
            title = title,
            songs = songs.map {
                ExportedSong(
                    videoId = it.videoId,
                    title = it.title,
                    artist = it.artist,
                    thumbnailUrl = it.thumbnailUrl,
                    durationText = it.durationText,
                    albumId = it.albumId,
                    albumName = it.albumName,
                    localUri = it.localUri,
                    localPath = it.localPath,
                )
            },
        )
        return json.encodeToString(payload)
    }

    /** Imports an MRX JSON playlist payload produced by [exportJson]. */
    fun importJson(raw: String): Pair<String, List<Song>>? {
        val payload = runCatching { json.decodeFromString<ExportedPlaylist>(raw) }.getOrNull() ?: return null
        val songs = payload.songs.map {
            Song(
                videoId = it.videoId,
                title = it.title,
                artist = it.artist,
                thumbnailUrl = it.thumbnailUrl,
                durationText = it.durationText,
                albumId = it.albumId,
                albumName = it.albumName,
                localUri = it.localUri,
                localPath = it.localPath,
            )
        }
        return payload.title to songs
    }

    internal fun parseDurationSeconds(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        val parts = text.trim().split(':').map { it.toLongOrNull() ?: return null }
        return when (parts.size) {
            2 -> parts[0] * 60L + parts[1]
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            else -> null
        }
    }

    private fun formatSeconds(total: Long): String {
        val mins = total / 60L
        val secs = total % 60L
        return "$mins:%02d".format(java.util.Locale.ROOT, secs)
    }

    private fun extractYouTubeVideoId(location: String): String? {
        val uri = runCatching { URI(location) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(java.util.Locale.ROOT).orEmpty()
        if ("youtu.be" in host) {
            return uri.path?.trim('/')?.takeIf { it.isNotEmpty() }
        }
        if ("youtube.com" in host || "music.youtube.com" in host) {
            val query = uri.rawQuery.orEmpty()
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq > 0 && pair.substring(0, eq) == "v") {
                    return pair.substring(eq + 1).takeIf { it.isNotEmpty() }
                }
            }
        }
        return null
    }
}
