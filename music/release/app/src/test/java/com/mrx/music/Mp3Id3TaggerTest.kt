package com.mrx.music

import com.mrx.music.data.lyrics.EmbeddedLyrics
import com.mrx.music.data.remote.EmbeddedArt
import com.mrx.music.download.MediaTagger
import com.mrx.music.download.Mp3Id3Tagger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies MP3 ID3v2.4 tagging guarantees: round-trip compatibility with
 * [EmbeddedLyrics] and [EmbeddedArt], MPEG audio frame preservation, existing
 * ID3 header replacement, and identity return on invalid or empty input.
 */
class Mp3Id3TaggerTest {

    private class ArrayReader(private val bytes: ByteArray) : EmbeddedArt.Reader {
        override val size: Long get() = bytes.size.toLong()
        override fun read(offset: Long, length: Int): ByteArray {
            if (offset < 0 || offset >= bytes.size || length <= 0) return ByteArray(0)
            val end = minOf(offset + length, bytes.size.toLong()).toInt()
            return bytes.copyOfRange(offset.toInt(), end)
        }
    }

    private val rawMpegAudio = byteArrayOf(
        0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64.toByte(),
        0x11, 0x22, 0x33, 0x44, 0x55, 0x66,
    )
    private val sampleJpeg = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0x4A, 0x46,
    )
    private val sampleLrc = "[00:02.50]MRX Music line one\n[00:07.00]слова песни"

    @Test
    fun `mediaTagger advertises mp3 support`() {
        assertTrue(MediaTagger.carriesTags("mp3"))
    }

    @Test
    fun `tags raw mpeg stream and preserves audio frames verbatim`() {
        val tagged = Mp3Id3Tagger.tag(
            bytes = rawMpegAudio,
            title = "Midnight Glass",
            artist = "Mohd Elfie",
            album = "MRX Sessions",
            lyrics = sampleLrc,
            cover = sampleJpeg,
            coverMime = "image/jpeg",
        )

        assertNotSame(rawMpegAudio, tagged)
        assertEquals(sampleLrc, EmbeddedLyrics.fromBytes(tagged))

        val pic = EmbeddedArt.extract(ArrayReader(tagged))
        assertEquals("image/jpeg", pic?.mime)
        assertArrayEquals(sampleJpeg, pic?.bytes)

        val tail = tagged.copyOfRange(tagged.size - rawMpegAudio.size, tagged.size)
        assertArrayEquals(rawMpegAudio, tail)
    }

    @Test
    fun `replaces existing id3 header without corrupting trailing mpeg frames`() {
        val legacyTag = "ID3".toByteArray() + byteArrayOf(3, 0, 0, 0, 0, 0, 6) + ByteArray(6)
        val input = legacyTag + rawMpegAudio

        val tagged = Mp3Id3Tagger.tag(
            bytes = input,
            title = "Track Two",
            artist = "MRX Artist",
            album = null,
            lyrics = "[00:01.00]Updated words",
            cover = sampleJpeg,
            coverMime = "image/jpeg",
        )

        assertEquals("[00:01.00]Updated words", EmbeddedLyrics.fromBytes(tagged))
        assertEquals("image/jpeg", EmbeddedArt.extract(ArrayReader(tagged))?.mime)
        val tail = tagged.copyOfRange(tagged.size - rawMpegAudio.size, tagged.size)
        assertArrayEquals(rawMpegAudio, tail)
    }

    @Test
    fun `returns original reference when nothing to write or format is invalid`() {
        val unchanged = Mp3Id3Tagger.tag(
            bytes = rawMpegAudio,
            title = "",
            artist = "",
            album = null,
            lyrics = null,
            cover = null,
            coverMime = "image/jpeg",
        )
        assertSame(rawMpegAudio, unchanged)

        val bogus = "NOTMP3DATA".toByteArray()
        assertSame(
            bogus,
            Mp3Id3Tagger.tag(bogus, "Title", "Artist", "Album", sampleLrc, sampleJpeg, "image/jpeg"),
        )

        val truncatedId3 = "ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 1, 0) + ByteArray(8)
        assertSame(
            truncatedId3,
            Mp3Id3Tagger.tag(truncatedId3, "Title", "Artist", null, sampleLrc, null, "image/jpeg"),
        )
    }
}
