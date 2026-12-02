package com.mrx.music

import com.mrx.music.data.model.Song
import com.mrx.music.ui.replay.PosterPolicy
import com.mrx.music.ui.replay.PosterUndoStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PosterStudioPolicyTest {

    private fun song(id: String) = Song(
        videoId = id,
        title = "Track $id",
        artist = "MD ELFIE",
        thumbnailUrl = null,
    )

    @Test
    fun `enforceMaxTracks deduplicates and caps at five songs`() {
        val raw = listOf(
            song("1"), song("2"), song("2"), song("3"),
            song("4"), song("5"), song("6"), song("7"),
        )
        val capped = PosterPolicy.enforceMaxTracks(raw)
        assertEquals(5, capped.size)
        assertEquals(listOf("1", "2", "3", "4", "5"), capped.map { it.videoId })
    }

    @Test
    fun `zoom pan and scale clamping stay within studio bounds`() {
        assertEquals(PosterPolicy.MIN_ZOOM, PosterPolicy.clampZoom(0.2f), 0.0001f)
        assertEquals(PosterPolicy.MAX_ZOOM, PosterPolicy.clampZoom(5.0f), 0.0001f)
        assertEquals(-1f, PosterPolicy.clampPan(-4f), 0.0001f)
        assertEquals(1f, PosterPolicy.clampPan(4f), 0.0001f)
        assertEquals(PosterPolicy.MIN_SCALE, PosterPolicy.clampCardScale(0.1f), 0.0001f)
        assertEquals(PosterPolicy.MAX_SCALE, PosterPolicy.clampCardScale(3.0f), 0.0001f)
    }

    @Test
    fun `undo stack supports push undo and redo accurately`() {
        val s0 = PosterPolicy.StudioState(customHeadline = "Night Mix")
        val s1 = s0.copy(backdrop = PosterPolicy.BackdropTone.CRIMSON_TINT)
        val s2 = s1.copy(layout = PosterPolicy.GlassLayout.FLOATING_PILL)

        val stack = PosterUndoStack(s0)
        assertFalse(stack.canUndo)
        stack.push(s1)
        stack.push(s2)
        assertTrue(stack.canUndo)

        val undone = stack.undo()
        assertNotNull(undone)
        assertEquals(s1, undone)
        assertTrue(stack.canRedo)

        val redone = stack.redo()
        assertEquals(s2, redone)
    }

    @Test
    fun `selection guard requires 1 to 5 tracks and moveTrack reorders cleanly`() {
        assertFalse(PosterPolicy.hasExportableSelection(emptyList()))
        val three = listOf(song("1"), song("2"), song("3"))
        assertTrue(PosterPolicy.hasExportableSelection(three))
        assertFalse(PosterPolicy.hasExportableSelection((1..6).map { song(it.toString()) }))

        val moved = PosterPolicy.moveTrack(three, fromIndex = 2, toIndex = 0)
        assertEquals(listOf("3", "1", "2"), moved.map { it.videoId })
        assertEquals(0.45f, PosterPolicy.clampCardOffset(0.9f), 0.0001f)
    }
}
