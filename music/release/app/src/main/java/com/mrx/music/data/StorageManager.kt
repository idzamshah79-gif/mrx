package com.mrx.music.data

import android.content.Context
import android.os.StatFs
import com.mrx.music.chords.ChordSheetStore
import com.mrx.music.download.Downloads
import com.mrx.music.playback.AudioCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Inspects on-device MRX Music storage accurately and exposes safe cache cleanup.
 *
 * Protected user data (offline Downloads, OfflinePlaylists, LocalPlaylistStore, ListeningStats,
 * ListeningStreakStore, and saved ChordSheetStore files) is strictly excluded from cache deletion.
 */
object StorageManager {

    data class StorageSummary(
        val audioCacheBytes: Long,
        val artworkCacheBytes: Long,
        val canvasCacheBytes: Long,
        val shareAndUpdateCacheBytes: Long,
        val downloadedTracksCount: Int,
        val downloadedStorageBytes: Long,
        val savedPlaylistsCount: Int,
        val savedChordSheetsBytes: Long,
        val deviceFreeBytes: Long,
        val deviceTotalBytes: Long,
    ) {
        val disposableNonAudioCacheBytes: Long
            get() = artworkCacheBytes + canvasCacheBytes + shareAndUpdateCacheBytes

        val totalClearableCacheBytes: Long
            get() = audioCacheBytes + disposableNonAudioCacheBytes
    }

    suspend fun inspect(context: Context): StorageSummary = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val audioCacheDir = File(app.noBackupFilesDir, "audio_cache")
        val legacyAudioDir = File(app.cacheDir, "audio")
        val imageCacheDir = File(app.cacheDir, "image_cache")
        val canvasDir = File(app.cacheDir, "canvas")
        val sharedDir = File(app.cacheDir, "shared")
        val updatesDir = File(app.cacheDir, "updates")
        val downloadsDir = File(app.filesDir, "downloads")
        val offlineHlsDir = File(app.filesDir, "offline-hls")

        val stats = runCatching { StatFs(app.filesDir.absolutePath) }.getOrNull()
        val freeBytes = stats?.availableBytes ?: 0L
        val totalBytes = stats?.totalBytes ?: 0L

        StorageSummary(
            audioCacheBytes = dirSize(audioCacheDir) + dirSize(legacyAudioDir),
            artworkCacheBytes = dirSize(imageCacheDir),
            canvasCacheBytes = dirSize(canvasDir),
            shareAndUpdateCacheBytes = dirSize(sharedDir) + dirSize(updatesDir),
            downloadedTracksCount = Downloads.saved.value.size,
            downloadedStorageBytes = dirSize(downloadsDir) + dirSize(offlineHlsDir),
            savedPlaylistsCount = OfflinePlaylists.playlists.value.size +
                com.mrx.music.data.spotify.LocalPlaylistStore.playlists.value.size,
            savedChordSheetsBytes = ChordSheetStore.directorySizeBytes(),
            deviceFreeBytes = freeBytes,
            deviceTotalBytes = totalBytes,
        )
    }

    /**
     * Clears transient artwork, temporary export shares, and downloaded installer APKs
     * WITHOUT touching cached audio songs, downloads, playlists, listening history, or chords.
     */
    suspend fun clearSafeTemporaryCaches(context: Context): StorageSummary = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        clearDirectoryContents(File(app.cacheDir, "image_cache"))
        clearDirectoryContents(File(app.cacheDir, "shared"))
        clearDirectoryContents(File(app.cacheDir, "updates"))
        inspect(app)
    }

    /** Clears Canvas video cache and temporary caches cleanly (does NOT touch audio downloads). */
    suspend fun clearVisualAndTempCaches(context: Context): StorageSummary = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        clearSafeTemporaryCaches(app)
        clearDirectoryContents(File(app.cacheDir, "canvas"))
        inspect(app)
    }

    /** Clears ALL caches including ExoPlayer streamed audio cache after explicit user confirmation. */
    suspend fun clearAllCaches(context: Context, onAudioCacheCleared: () -> Unit = {}) {
        clearVisualAndTempCaches(context)
        AudioCache.clear(onAudioCacheCleared)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return "%.1f KB".format(java.util.Locale.US, kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return "%.1f MB".format(java.util.Locale.US, mb)
        val gb = mb / 1024.0
        return "%.2f GB".format(java.util.Locale.US, gb)
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var sum = 0L
        dir.listFiles()?.forEach { child ->
            sum += dirSize(child)
        }
        return sum
    }

    private fun clearDirectoryContents(dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        dir.listFiles()?.forEach { child ->
            if (child.name == "cached_content_index.exi" || child.name == "uid") return@forEach
            if (child.isDirectory) child.deleteRecursively() else child.delete()
        }
    }
}
