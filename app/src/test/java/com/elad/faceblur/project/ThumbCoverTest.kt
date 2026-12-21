package com.elad.faceblur.project

import com.elad.faceblur.analysis.Box
import com.elad.faceblur.edit.EditModel
import com.elad.faceblur.edit.EditState
import com.elad.faceblur.edit.EditTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TreeMap

/** A picture is complete only when every blur that is on has a box in the video's first frames. */
class ThumbCoverTest {
    private fun track(id: Int, start: Int, end: Int, manual: Boolean = false, off: Boolean = false) =
        EditTrack(id, manual, TreeMap<Int, Box>().apply { put(start, Box(0.5f, 0.5f, 0.2f, 0.2f)); put(end, Box(0.5f, 0.5f, 0.2f, 0.2f)) }, start, end, off = off)

    private fun cover(vararg tracks: EditTrack): ThumbCover {
        val model = EditModel(LongArray(100) { it * 33_333L }, IntArray(0), FloatArray(200), 16f / 9f, emptyMap(), 30f, emptyList())
        model.restore(EditState(tracks.toList(), emptyList(), emptyList(), tracks.size, 0))
        return thumbCover(model, 1.6f)
    }

    @Test
    fun aBlurThatStartsAfterTheFirstFramesLeavesThePictureIncomplete() {
        val late = cover(track(0, THUMB_FRAMES, 60))
        assertFalse(late.complete)
        assertEquals(0, late.faces.size)
        val last = cover(track(0, THUMB_FRAMES - 1, 60))
        assertTrue(last.complete)
    }

    @Test
    fun oneCoveredAndOneLateIsIncomplete() {
        val c = cover(track(0, 0, 40), track(1, 50, 60))
        assertFalse(c.complete)
        assertTrue(c.faces.isNotEmpty())
    }

    @Test
    fun allBlursTurnedOffIsIncomplete() {
        assertFalse(cover(track(0, 0, 40, off = true), track(1, 0, 40, off = true)).complete)
        // One off and one on and covered: the one that is off is the user's choice to show.
        assertTrue(cover(track(0, 0, 40, off = true), track(1, 0, 40)).complete)
    }

    @Test
    fun aBlurAddedByHandFurtherOnIsIncomplete() {
        assertFalse(cover(track(0, 60, 90, manual = true)).complete)
    }

    @Test
    fun noBlursAtAllIsComplete() {
        assertTrue(cover().complete)
    }
}
