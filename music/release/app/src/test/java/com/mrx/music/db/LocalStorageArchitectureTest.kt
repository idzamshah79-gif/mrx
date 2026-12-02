package com.mrx.music.db

import com.mrx.music.data.OfflinePlaylists
import com.mrx.music.data.model.Song
import com.mrx.music.data.settings.SettingsDataStore
import com.mrx.music.download.SavedSongMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalStorageArchitectureTest {

    @Test
    fun `canonicalTrackKey stays stable across videoId and localUri tracks without collisions`() {
        val online = Song(videoId = "abc123", title = "Track A", artist = "Artist", thumbnailUrl = null)
        val localA = Song(videoId = "", title = "Local A", artist = "Artist", thumbnailUrl = null, localUri = "content://media/external/audio/media/10")
        val localB = Song(videoId = "", title = "Local B", artist = "Artist", thumbnailUrl = null, localUri = "content://media/external/audio/media/11")

        assertEquals("abc123", LocalLibraryRepository.canonicalTrackKey(online))
        assertEquals("uri:content://media/external/audio/media/10", LocalLibraryRepository.canonicalTrackKey(localA))
        assertNotEquals(
            LocalLibraryRepository.canonicalTrackKey(localA),
            LocalLibraryRepository.canonicalTrackKey(localB),
        )
    }

    @Test
    fun `buildOrderedRefs preserves deterministic playlist order and eliminates duplicate track entries`() {
        val s1 = Song(videoId = "id1", title = "One", artist = "Artist", thumbnailUrl = null)
        val s2 = Song(videoId = "id2", title = "Two", artist = "Artist", thumbnailUrl = null)
        val dupS1 = Song(videoId = "id1", title = "One", artist = "Artist", thumbnailUrl = null)

        val (tracks, refs) = LocalLibraryRepository.buildOrderedRefs(
            playlistDbId = LocalLibraryRepository.offlinePlaylistDbId(OfflinePlaylists.LIKED_ID),
            songs = listOf(s1, s2, dupS1),
            nowMs = 1_700_000_000_000L,
        )

        assertEquals(2, tracks.size)
        assertEquals(2, refs.size)
        assertEquals("id1", refs[0].trackKey)
        assertEquals(0, refs[0].position)
        assertEquals("id2", refs[1].trackKey)
        assertEquals(1, refs[1].position)
    }

    @Test
    fun `toDownloadRecordEntity maps completed download status and canonical foreign key`() {
        val meta = SavedSongMetadata(
            videoId = "vid_dl_1",
            title = "Downloaded Song",
            artist = "Artist",
            albumName = "Album",
            uri = "file:///storage/emulated/0/Music/MRX Music/song.flac",
            downloadFormat = "FLAC",
            dateAddedSeconds = 1_700_000_123L,
        )

        val entity = LocalLibraryRepository.toDownloadRecordEntity("vid_dl_1", meta, nowMs = 99L)
        assertEquals("vid_dl_1", entity.videoId)
        assertEquals("vid_dl_1", entity.trackKey)
        assertEquals("COMPLETED", entity.status)
        assertEquals("FLAC", entity.downloadFormat)
        assertEquals(meta.uri, entity.localUri)
    }

    @Test
    fun `SettingsDataStore accepts theme audio playback repeat shuffle prefs and rejects secrets or blobs`() {
        val allowed = listOf(
            "theme",
            "app_font",
            "audio_quality_wifi",
            "audio_quality_cellular",
            "repeat_mode",
            "shuffle_enabled",
            "playback_speed",
            "crossfade",
            "wifi_only_downloads",
        )
        for (key in allowed) {
            assertTrue("Expected $key to mirror into DataStore", SettingsDataStore.isSettingsDataStoreKey(key))
        }

        val forbidden = listOf(
            "",
            "   ",
            "lastfm_session_key",
            "lastfm_api_key",
            "lastfm_secret",
            "listenbrainz_token",
            "spotify_spdc_token",
            "webdav_password",
            "smb_password",
            "custom_api_token",
            "session_cookie_value",
            "my_client_secret",
            "search_history",
            "addon_search_history",
            "downloaded_tracks",
            "downloaded_tracks_metadata",
            "downloaded_collections",
            "pending_download_jobs_v1",
        )
        for (key in forbidden) {
            assertFalse("Expected $key to be excluded from DataStore", SettingsDataStore.isSettingsDataStoreKey(key))
        }
    }

    @Test
    fun `Room schema version stays non-destructive and migration array is consistent`() {
        assertTrue(MrxLocalDatabase.SCHEMA_VERSION >= 1)
        assertEquals(MrxLocalDatabase.SCHEMA_VERSION - 1, MrxLocalDatabase.ALL_MIGRATIONS.size)
    }
}
