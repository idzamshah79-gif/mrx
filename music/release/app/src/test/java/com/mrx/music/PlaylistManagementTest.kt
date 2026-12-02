package com.mrx.music

import com.mrx.music.data.PlaylistPortability
import com.mrx.music.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistManagementTest {

    private val trackA = Song(
        videoId = "abc123",
        title = "Glass Horizon",
        artist = "MD ELFIE",
        thumbnailUrl = "https://example.com/a.jpg",
        durationText = "3:45",
    )
    private val trackB = Song(
        videoId = "def456",
        title = "midnight loop",
        artist = "Alpha Artist",
        thumbnailUrl = "https://example.com/b.jpg",
        durationText = "2:10",
    )
    private val trackC = Song(
        videoId = "ghi789",
        title = "Sunrise",
        artist = "Beta Band",
        thumbnailUrl = null,
        durationText = "4:20",
    )

    @Test
    fun `moveSong reorders items without mutating input list`() {
        val original = listOf(trackA, trackB, trackC)
        val reordered = PlaylistPortability.moveSong(original, fromIndex = 0, toIndex = 2)
        assertEquals(listOf("def456", "ghi789", "abc123"), reordered.map { it.videoId })
        assertEquals(listOf("abc123", "def456", "ghi789"), original.map { it.videoId })
    }

    @Test
    fun `sortSongs orders cleanly by title artist and duration`() {
        val original = listOf(trackA, trackB, trackC)
        assertEquals(
            listOf("abc123", "def456", "ghi789"),
            PlaylistPortability.sortSongs(original, PlaylistPortability.SortMode.TITLE_ASC).map { it.videoId },
        )
        assertEquals(
            listOf("def456", "ghi789", "abc123"),
            PlaylistPortability.sortSongs(original, PlaylistPortability.SortMode.ARTIST_ASC).map { it.videoId },
        )
        assertEquals(
            listOf("def456", "abc123", "ghi789"),
            PlaylistPortability.sortSongs(original, PlaylistPortability.SortMode.DURATION_ASC).map { it.videoId },
        )
    }

    @Test
    fun `m3u and json round-trips preserve playlist title and tracks`() {
        val m3u = PlaylistPortability.exportM3u("MRX Favorites", listOf(trackA, trackB))
        assertTrue(m3u.contains("#EXTM3U"))
        assertTrue(m3u.contains("#PLAYLIST:MRX Favorites"))

        val (parsedTitle, parsedSongs) = PlaylistPortability.importM3u(m3u)
        assertEquals("MRX Favorites", parsedTitle)
        assertEquals(listOf("abc123", "def456"), parsedSongs.map { it.videoId })
        assertEquals("Glass Horizon", parsedSongs[0].title)
        assertEquals("MD ELFIE", parsedSongs[0].artist)

        val jsonText = PlaylistPortability.exportJson("Studio Mix", listOf(trackA, trackC))
        val parsedJson = PlaylistPortability.importJson(jsonText)
        assertNotNull(parsedJson)
        assertEquals("Studio Mix", parsedJson!!.first)
        assertEquals(listOf("abc123", "ghi789"), parsedJson.second.map { it.videoId })
    }
}
