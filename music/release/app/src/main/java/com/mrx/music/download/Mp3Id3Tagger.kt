package com.mrx.music.download

import com.mrx.music.data.lyrics.WORD_LYRICS_FIELD
import java.io.ByteArrayOutputStream

/**
 * Writes an ID3v2.4 metadata header (title, artist, album, USLT lyrics,
 * optional `TXXX` word-timed lyrics, and front-cover `APIC`) onto an MP3
 * byte buffer while preserving the MPEG audio frames verbatim.
 *
 * Replaces any valid leading ID3v2 tag (`v2.2`/`v2.3`/`v2.4`) and otherwise
 * prepends before raw MPEG sync frames (`0xFF 0xE0+` with valid layer bits).
 * Unrecognized, corrupt, or metadata-free inputs return the exact [bytes]
 * reference unchanged so [MediaTagger] skips rewriting the file.
 */
object Mp3Id3Tagger {

    private val ID3_MAGIC = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte())
    private const val ID3_HEADER_SIZE = 10
    private const val VERSION_MAJOR_4: Byte = 4
    private const val ENCODING_UTF8: Byte = 3
    private const val PICTURE_TYPE_FRONT_COVER: Byte = 3

    fun tag(
        bytes: ByteArray,
        title: String,
        artist: String,
        album: String?,
        lyrics: String?,
        cover: ByteArray?,
        coverMime: String,
        wordLyrics: String? = null,
    ): ByteArray {
        val frames = buildFrames(
            title = title,
            artist = artist,
            album = album,
            lyrics = lyrics,
            cover = cover,
            coverMime = coverMime,
            wordLyrics = wordLyrics,
        )
        if (frames.isEmpty()) return bytes

        val audioStart = locateAudioStart(bytes) ?: return bytes
        if (frames.size > MAX_SYNCSAFE_SIZE) return bytes

        val tagSize = syncsafe(frames.size)
        val audioLen = bytes.size - audioStart
        return runCatching {
            val out = ByteArrayOutputStream(ID3_HEADER_SIZE + frames.size + audioLen)
            out.write(ID3_MAGIC)
            out.write(VERSION_MAJOR_4.toInt())
            out.write(0) // minor revision
            out.write(0) // flags
            out.write(tagSize)
            out.write(frames)
            out.write(bytes, audioStart, audioLen)
            out.toByteArray()
        }.getOrDefault(bytes)
    }

    private fun buildFrames(
        title: String,
        artist: String,
        album: String?,
        lyrics: String?,
        cover: ByteArray?,
        coverMime: String,
        wordLyrics: String?,
    ): ByteArray {
        val body = ByteArrayOutputStream()
        if (title.isNotBlank()) writeTextFrame(body, "TIT2", title)
        if (artist.isNotBlank()) writeTextFrame(body, "TPE1", artist)
        if (!album.isNullOrBlank()) writeTextFrame(body, "TALB", album)
        if (!lyrics.isNullOrBlank()) writeUsltFrame(body, lyrics)
        if (!wordLyrics.isNullOrBlank()) writeTxxxFrame(body, WORD_LYRICS_FIELD, wordLyrics)
        if (cover != null && cover.isNotEmpty()) {
            val mime = coverMime.ifBlank { "image/jpeg" }
            writeApicFrame(body, mime, cover)
        }
        return body.toByteArray()
    }

    private fun locateAudioStart(bytes: ByteArray): Int? {
        if (bytes.size >= ID3_HEADER_SIZE &&
            bytes[0] == ID3_MAGIC[0] &&
            bytes[1] == ID3_MAGIC[1] &&
            bytes[2] == ID3_MAGIC[2]
        ) {
            val major = bytes[3].toInt() and 0xFF
            if (major !in 2..4) return null
            val b6 = bytes[6].toInt() and 0xFF
            val b7 = bytes[7].toInt() and 0xFF
            val b8 = bytes[8].toInt() and 0xFF
            val b9 = bytes[9].toInt() and 0xFF
            if ((b6 or b7 or b8 or b9) and 0x80 != 0) return null
            val payloadSize = (b6 shl 21) or (b7 shl 14) or (b8 shl 7) or b9
            val footerSize = if (bytes[5].toInt() and 0x10 != 0 && major == 4) ID3_HEADER_SIZE else 0
            val audioStart = ID3_HEADER_SIZE + payloadSize + footerSize
            return audioStart.takeIf { it in ID3_HEADER_SIZE..bytes.size }
        }

        if (isMpegFrameSync(bytes)) return 0
        return null
    }

    private fun isMpegFrameSync(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        return first == 0xFF && (second and 0xE0) == 0xE0 && (second and 0x06) != 0
    }

    private fun writeTextFrame(out: ByteArrayOutputStream, frameId: String, text: String) {
        val textBytes = text.toByteArray(Charsets.UTF_8)
        val payload = ByteArray(1 + textBytes.size)
        payload[0] = ENCODING_UTF8
        textBytes.copyInto(payload, destinationOffset = 1)
        writeFrame(out, frameId, payload)
    }

    private fun writeTxxxFrame(out: ByteArrayOutputStream, description: String, value: String) {
        val descBytes = description.toByteArray(Charsets.UTF_8)
        val valBytes = value.toByteArray(Charsets.UTF_8)
        val payload = ByteArrayOutputStream(2 + descBytes.size + valBytes.size)
        payload.write(ENCODING_UTF8.toInt())
        payload.write(descBytes)
        payload.write(0)
        payload.write(valBytes)
        writeFrame(out, "TXXX", payload.toByteArray())
    }

    private fun writeUsltFrame(out: ByteArrayOutputStream, lyrics: String) {
        val lyricsBytes = lyrics.toByteArray(Charsets.UTF_8)
        val payload = ByteArrayOutputStream(5 + lyricsBytes.size)
        payload.write(ENCODING_UTF8.toInt())
        payload.write("eng".toByteArray(Charsets.ISO_8859_1))
        payload.write(0) // empty description terminator
        payload.write(lyricsBytes)
        writeFrame(out, "USLT", payload.toByteArray())
    }

    private fun writeApicFrame(out: ByteArrayOutputStream, mime: String, cover: ByteArray) {
        val mimeBytes = mime.toByteArray(Charsets.ISO_8859_1)
        val payload = ByteArrayOutputStream(4 + mimeBytes.size + cover.size)
        payload.write(ENCODING_UTF8.toInt())
        payload.write(mimeBytes)
        payload.write(0) // MIME terminator
        payload.write(PICTURE_TYPE_FRONT_COVER.toInt())
        payload.write(0) // empty description terminator
        payload.write(cover)
        writeFrame(out, "APIC", payload.toByteArray())
    }

    private fun writeFrame(out: ByteArrayOutputStream, frameId: String, payload: ByteArray) {
        if (payload.size > MAX_SYNCSAFE_SIZE) return
        out.write(frameId.toByteArray(Charsets.ISO_8859_1))
        out.write(syncsafe(payload.size))
        out.write(0)
        out.write(0)
        out.write(payload)
    }

    private fun syncsafe(value: Int): ByteArray = byteArrayOf(
        ((value ushr 21) and 0x7F).toByte(),
        ((value ushr 14) and 0x7F).toByte(),
        ((value ushr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte(),
    )

    private const val MAX_SYNCSAFE_SIZE = 0x0FFF_FFFF
}
