package com.mrx.music

import com.mrx.music.chords.ChordEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChordEngineTest {

    @Test
    fun `lookupVoicing covers all 14 essential chords`() {
        val core = listOf("C", "Cm", "D", "Dm", "E", "Em", "F", "Fm", "G", "Gm", "A", "Am", "B", "Bm")
        for (name in core) {
            val voicing = ChordEngine.lookupVoicing(name)
            assertNotNull("Expected voicing for $name", voicing)
            assertEquals("Expected 6 strings for $name", 6, voicing!!.frets.size)
            assertEquals("Expected 6 fingers for $name", 6, voicing.fingers.size)
        }
    }

    @Test
    fun `transposeChord preserves minor extensions and slash bass notes`() {
        assertEquals("D", ChordEngine.transposeChord("C", 2))
        assertEquals("F#m7", ChordEngine.transposeChord("Em7", 2))
        assertEquals("D/A", ChordEngine.transposeChord("C/G", 2))
        assertEquals("G", ChordEngine.transposeChord("A", -2))
        assertEquals("Am", ChordEngine.transposeChord("Am", 12))
    }

    @Test
    fun `capo adjusts fingering shape to sounding pitch`() {
        val soundingCWithCapo3 = ChordEngine.lookupVoicing("C", transposeSemitones = 0, capo = 3)
        val openA = ChordEngine.lookupVoicing("A")
        assertNotNull(soundingCWithCapo3)
        assertNotNull(openA)
        // With capo at 3, sounding C uses open A fingering shape.
        assertEquals(openA!!.frets, soundingCWithCapo3!!.frets)
        assertEquals("C", soundingCWithCapo3.name)
    }

    @Test
    fun `parseChordPro distinguishes timestamped vs manual unsynced sheets honestly`() {
        val unsynced = ChordEngine.parseChordPro(
            """
            {title:Night Drive}
            {artist:MD ELFIE}
            {capo:2}
            [Verse]
            [Am]Driving down [F]Pacific coast
            """.trimIndent(),
        )
        assertEquals("Night Drive", unsynced.title)
        assertEquals("MD ELFIE", unsynced.artist)
        assertEquals(2, unsynced.capo)
        assertEquals(ChordEngine.ChordSyncMode.MANUAL_UNSYNCED, unsynced.syncMode)
        assertEquals(-1, ChordEngine.activeLineIndex(unsynced, 10_000L))
        assertTrue(unsynced.uniqueChords.containsAll(listOf("Am", "F")))

        val synced = ChordEngine.parseChordPro(
            """
            [00:05.00][C]First line
            [00:12.50][G]Second line
            """.trimIndent(),
        )
        assertEquals(ChordEngine.ChordSyncMode.TIMESTAMPED, synced.syncMode)
        assertEquals(-1, ChordEngine.activeLineIndex(synced, 2_000L))
        assertEquals(0, ChordEngine.activeLineIndex(synced, 5_000L))
        assertEquals(1, ChordEngine.activeLineIndex(synced, 14_000L))
    }
}
