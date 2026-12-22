package com.elad.faceblur.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbPrivacyTest {
    @Test
    fun aProjectWithBlursShowsItsPictureOnlyWhenItWasDrawnWithThem() {
        assertEquals(ThumbUse.PICTURE, thumbUse(blurs = 0, thumbStamp = 0, unfinished = false))
        assertEquals(ThumbUse.PICTURE, thumbUse(blurs = 3, thumbStamp = THUMB_STAMP, unfinished = false))
        assertEquals(ThumbUse.STAND_IN, thumbUse(blurs = 3, thumbStamp = 0, unfinished = false))
        assertEquals(ThumbUse.STAND_IN, thumbUse(blurs = 1, thumbStamp = THUMB_STAMP + 1, unfinished = false))
    }

    @Test
    fun theFileNeverGetsABareFrameOnceThereIsABlurOrAWaitingDetection() {
        for (blurs in 0..2) for (pending in listOf(false, true)) for (frame in listOf(false, true)) for (complete in listOf(null, false, true)) {
            val w = thumbWrite(blurs, pending, frame, complete)
            val case = "$blurs $pending $frame $complete -> $w"
            if (blurs > 0 || pending) assertTrue(case, w == ThumbWrite.COVERED || w == ThumbWrite.COARSE || w == ThumbWrite.NONE)
            if (w == ThumbWrite.COVERED) assertTrue(case, !pending && frame && complete == true)
        }
        assertEquals(ThumbWrite.COVERED, thumbWrite(1, false, true, true))
        assertEquals(ThumbWrite.COARSE, thumbWrite(1, false, true, false))
        assertEquals(ThumbWrite.COARSE, thumbWrite(0, true, true, true))
        assertEquals(ThumbWrite.NONE, thumbWrite(1, false, true, null))
        assertEquals(ThumbWrite.NONE, thumbWrite(1, false, false, true))
        assertEquals(ThumbWrite.REAL, thumbWrite(0, false, true, true))
        assertEquals(ThumbWrite.KEEP, thumbWrite(0, false, false, true))
    }

    @Test
    fun anUnfinishedDetectionNeverShowsAPicture() {
        for (blurs in 0..2) for (stamp in 0..THUMB_STAMP) assertEquals(ThumbUse.PLACEHOLDER, thumbUse(blurs, stamp, unfinished = true))
    }

    /** A checkerboard of single pixels: any pixel left as it was inside a blur would show the detail. */
    private fun board(w: Int, h: Int) = IntArray(w * h) { if ((it % w + it / w) % 2 == 0) 0xff000000.toInt() else 0xffffffff.toInt() }

    @Test
    fun theFacesAreCoveredByAFewBlocksAndTheRestStays() {
        val w = 100
        val h = 80
        val px = board(w, h)
        coverFaces(px, w, h, listOf(ThumbEllipse(0.5f, 0.5f, 0.2f, 0.25f)))
        val inside = ArrayList<Int>()
        for (y in 0 until h) for (x in 0 until w) {
            val dx = (x + 0.5f - 50f) / 20f
            val dy = (y + 0.5f - 40f) / 20f
            if (dx * dx + dy * dy <= 1f) inside.add(px[y * w + x])
        }
        // Grey blocks: no black and no white left anywhere in the face.
        assertTrue(inside.none { it == 0xff000000.toInt() || it == 0xffffffff.toInt() })
        assertTrue("${inside.toSet().size} colors", inside.toSet().size <= 25)
        assertEquals(board(w, h)[0], px[0])
        assertEquals(board(w, h)[w * h - 1], px[w * h - 1])
    }

    @Test
    fun aFaceAtTheEdgeIsCoveredWithoutGoingOutside() {
        val px = board(40, 40)
        coverFaces(px, 40, 40, listOf(ThumbEllipse(0f, 0f, 0.3f, 0.3f), ThumbEllipse(1f, 1f, 0.3f, 0.3f)))
        assertTrue(px[0] != board(40, 40)[0])
        assertTrue(px[40 * 40 - 1] != board(40, 40)[40 * 40 - 1])
    }

    @Test
    fun theStandInKeepsNoDetail() {
        val w = 320
        val h = 180
        val c = coarse(board(w, h), w, h)
        assertEquals(96, c.width)
        assertEquals(54, c.height)
        val greys = c.pixels.map { it and 0xff }
        assertTrue("${greys.min()}..${greys.max()}", greys.max() - greys.min() <= 8)
    }
}
