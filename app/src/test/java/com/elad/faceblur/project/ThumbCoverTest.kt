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

/** The picture is the first frame: it is complete only when every blur that is on has a box there or right after. */
class ThumbCoverTest {
    private fun box(cx: Float) = Box(cx, 0.5f, 0.2f, 0.2f)

    private fun track(id: Int, start: Int, end: Int, manual: Boolean = false, off: Boolean = false) =
        EditTrack(id, manual, TreeMap<Int, Box>().apply { put(start, box(0.5f)); put(end, box(0.5f)) }, start, end, off = off)

    private fun cover(vararg tracks: EditTrack, frameUs: Long = 33_333L): ThumbCover {
        val model = EditModel(LongArray(100) { it * frameUs }, IntArray(0), FloatArray(200), 16f / 9f, emptyMap(), 30f, emptyList())
        model.restore(EditState(tracks.toList(), emptyList(), emptyList(), tracks.size, 0))
        return thumbCover(model, 1.6f)
    }

    @Test
    fun onlyABlurOnTheFirstFramesCompletesThePicture() {
        // 30 fps: frames 0..4 are within 150 ms.
        assertTrue(cover(track(0, 0, 60)).complete)
        assertTrue(cover(track(0, 4, 60)).complete)
        assertFalse(cover(track(0, 5, 60)).complete)
        assertFalse(cover(track(0, THUMB_FRAMES - 1, 60)).complete)
        // 60 fps: twice as many frames in the same time.
        assertTrue(cover(track(0, 8, 60), frameUs = 16_667L).complete)
        assertFalse(cover(track(0, 10, 60), frameUs = 16_667L).complete)
    }

    @Test
    fun aLateBlurIsStillExtraCover() {
        val late = cover(track(0, 10, 60))
        assertFalse(late.complete)
        assertTrue(late.faces.isNotEmpty())
        assertEquals(0, cover(track(0, THUMB_FRAMES, 60)).faces.size)
    }

    @Test
    fun aFaceThatMovedBetweenFrame0And25IsCoveredWhereItStarts() {
        val moving = EditTrack(0, false, TreeMap<Int, Box>().apply { put(0, box(0.2f)); put(25, box(0.8f)) }, 0, 25)
        val c = cover(moving)
        assertTrue(c.complete)
        assertTrue(c.faces.any { it.cx == 0.2f })
        assertTrue(c.faces.any { it.cx == 0.8f })
        // Seen only once it got there: its box at frame 25 says nothing about the picture.
        val there = EditTrack(0, false, TreeMap<Int, Box>().apply { put(25, box(0.8f)) }, 25, 40)
        assertFalse(cover(there).complete)
    }

    @Test
    fun oneCoveredAndOneLateIsIncomplete() {
        assertFalse(cover(track(0, 0, 40), track(1, 50, 60)).complete)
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
