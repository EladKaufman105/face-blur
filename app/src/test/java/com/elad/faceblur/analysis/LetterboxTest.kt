package com.elad.faceblur.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LetterboxTest {
    private val sizes = listOf(1280 to 736, 736 to 1280)
    private val eps = 1e-3f

    @Test
    fun aPortraitFrameFitsThePortraitModelAndIsCenteredWithPaddingBesideIt() {
        // The device's 464x832: scaled up 1.538 times to 714x1280, 11 px of padding each side.
        val lb = Letterbox.plan(464, 832, sizes, 960)!!
        assertEquals(736, lb.dstW); assertEquals(1280, lb.dstH)
        assertEquals(714, lb.contentW); assertEquals(1280, lb.contentH)
        assertEquals(11, lb.padX); assertEquals(0, lb.padY)
        assertEquals(1.538f, lb.scale, 1e-3f)
    }

    @Test
    fun aLandscapeFrameFitsTheLandscapeModel() {
        val lb = Letterbox.plan(640, 480, sizes, 960)!!
        assertEquals(1280, lb.dstW); assertEquals(736, lb.dstH)
        // 640x480 scales by 1.5333 to 981x736.
        assertEquals(981, lb.contentW); assertEquals(736, lb.contentH)
        assertEquals(149, lb.padX); assertEquals(0, lb.padY)
    }

    @Test
    fun aBigFrameIsScaledDown() {
        val lb = Letterbox.plan(1920, 1440, sizes, 960)!!
        assertEquals(1280 to 736, lb.dstW to lb.dstH)
        assertTrue(lb.scale < 1f)
        assertEquals(981, lb.contentW); assertEquals(736, lb.contentH)
    }

    @Test
    fun aBoxMapsBackToTheFrameOnBothOrientationsUpAndDown() {
        for ((w, h) in listOf(464 to 832, 832 to 464, 1920 to 1440, 1440 to 1920, 600 to 600)) {
            val lb = Letterbox(w, h, if (h > w) 736 else 1280, if (h > w) 1280 else 736)
            // A box that is 20% x 10% of the frame at (0.3, 0.6) of it, put into the model's space by hand.
            val fx = 0.3f; val fy = 0.6f; val fw = 0.2f; val fh = 0.1f
            val mcx = (lb.padX + fx * lb.contentW) / lb.dstW
            val mcy = (lb.padY + fy * lb.contentH) / lb.dstH
            val m = Box(mcx, mcy, fw * lb.contentW / lb.dstW, fh * lb.contentH / lb.dstH)
            val b = lb.mapBox(m)
            assertEquals("cx $w x $h", fx, b.cx, eps)
            assertEquals("cy $w x $h", fy, b.cy, eps)
            assertEquals("w $w x $h", fw, b.w, eps)
            assertEquals("h $w x $h", fh, b.h, eps)
        }
    }

    @Test
    fun landmarksMapLikeTheBoxCenter() {
        val lb = Letterbox(464, 832, 736, 1280)
        // The frame's corners and middle in the model's fractions.
        assertEquals(0f, lb.mapX(11f / 736), eps)
        assertEquals(1f, lb.mapX(725f / 736), eps)
        assertEquals(0.5f, lb.mapX(0.5f), eps)
        assertEquals(0f, lb.mapY(0f), eps)
        assertEquals(1f, lb.mapY(1f), eps)
        val lb2 = Letterbox(640, 480, 1280, 736)
        assertEquals(0f, lb2.mapX(149f / 1280), eps)
        assertEquals(1f, lb2.mapX(1130f / 1280), eps)
    }

    @Test
    fun onlyABoxThatDoesNotReachTheFrameIsPadding() {
        val lb = Letterbox(640, 480, 1280, 736) // 149 px of padding left and right
        // A 60 px square in the left padding, and one in the middle.
        assertTrue(lb.isPadding(60f / 1280, 0.5f, 60f / 1280, 60f / 736))
        assertTrue(!lb.isPadding(0.5f, 0.5f, 60f / 1280, 60f / 736))
        // A box with a sliver (2 px) on the frame is padding; one with 4 px or more is not.
        assertTrue(lb.isPadding((151f - 50f) / 1280, 0.5f, 100f / 1280, 100f / 736))
        assertTrue(!lb.isPadding((153f - 50f) / 1280, 0.5f, 100f / 1280, 100f / 736))
        assertTrue(!lb.isPadding((149f - 40f) / 1280, 0.5f, 100f / 1280, 100f / 736))
    }

    @Test
    fun aFaceCutByTheFramesEdgeIsKeptEvenWhenMostOfItsBoxIsOutside() {
        // Portrait 464x832 into 736x1280: no padding top and bottom, the frame's top edge is the model's.
        val lb = Letterbox(464, 832, 736, 1280)
        // A 100 px box centered on the top edge: half of it above the canvas (a face cut by the frame): kept.
        assertTrue(!lb.isPadding(0.5f, 0f, 100f / 736, 100f / 1280))
        // A box with only 10% of its area inside (a corner of the frame): kept (the CPU keeps it too).
        assertTrue(!lb.isPadding(11f / 736, 0f, 100f / 736, 100f / 1280))
        // Landscape with padding at the sides: a face cut by the top edge, away from the padding, is kept.
        val ls = Letterbox(640, 480, 1280, 736)
        assertTrue(!ls.isPadding(0.5f, 0.02f, 200f / 1280, 200f / 736))
        // And a face at the frame's left edge whose box reaches into the padding.
        assertTrue(!ls.isPadding((149f + 10f) / 1280, 0.5f, 100f / 1280, 100f / 736))
    }

    @Test
    fun theCoarsePassIsJudgedByWhatTheResultCameFrom() {
        val small = listOf(Det(Box(0.5f, 0.5f, 0.05f, 0.05f), 0.9f))
        // A trusted GPU result at 1280 on a frame the exact path would skip for: skipped when nothing is big.
        assertTrue(!RetinaFaceDetector.coarseWanted(true, true, null, 1280, small, 736, 1280))
        // The same after a letterbox that enlarged the frame: always runs.
        assertTrue(RetinaFaceDetector.coarseWanted(true, true, 1.54f, 1280, small, 464, 832))
        // A letterbox that shrank the frame may skip.
        assertTrue(!RetinaFaceDetector.coarseWanted(true, true, 0.77f, 981, small, 1280, 960))
        // The CPU's own result (the GPU still checked) never skips.
        assertTrue(RetinaFaceDetector.coarseWanted(true, false, 1.54f, 832, small, 464, 832))
        // Fast mode (cpuSide 640) with a trusted letterboxed GPU: its 1280 side, not 640, decides: the coarse pass runs (enlarged).
        // A CPU result under 800 px has no coarse pass; a small frame has none either.
        assertTrue(!RetinaFaceDetector.coarseWanted(false, false, null, 640, small, 464, 832))
        assertTrue(!RetinaFaceDetector.coarseWanted(false, true, null, 1280, small, 600, 400))
    }

    @Test
    fun anEnlargedFrameAlwaysGetsTheCoarsePass() {
        val small = listOf(Det(Box(0.5f, 0.5f, 0.05f, 0.05f), 0.9f))
        // 600x338 (scale 2.1) and 480x480 (1.53): under the old size gates, a close-up face outgrows the anchors.
        assertTrue(RetinaFaceDetector.coarseWanted(true, true, 2.1f, 1280, small, 600, 338))
        assertTrue(RetinaFaceDetector.coarseWanted(true, true, 1.53f, 736, small, 480, 480))
        assertTrue(RetinaFaceDetector.coarseWanted(false, true, 1.53f, 736, emptyList(), 480, 480))
        // Not enlarged, a result under 800 px or a frame under 624 px has none; the CPU's result under 800 px neither.
        assertTrue(!RetinaFaceDetector.coarseWanted(false, true, 0.9f, 736, small, 480, 480))
        assertTrue(!RetinaFaceDetector.coarseWanted(false, false, 1.53f, 736, small, 480, 480))
    }

    @Test
    fun tilesArePlannedAgainstTheSideTheResultWasMadeAt() {
        // 608x1080 Extended with a native frame of 1200 px: the CPU's 960 px result needs tiles, a trusted letterbox's 1280 would not.
        assertTrue(Tiles.plan(675, 1200, 960).isNotEmpty())
        assertTrue(Tiles.plan(675, 1200, 1280).isEmpty())
    }

    @Test
    fun theFineSideIsTheLetterboxsOnlyWhileTheGpuIsTrusted() {
        // 591x1280 (Extended's frame): the GPU model 736x1280 fits it at scale 1.
        assertEquals(960, Letterbox.fineSide(591, 1280, false, false, sizes, 960))
        assertEquals(1280, Letterbox.fineSide(591, 1280, false, true, sizes, 960))
        // 464x832 trusted: 1280 (enlarged); untrusted: the CPU's 832.
        assertEquals(1280, Letterbox.fineSide(464, 832, false, true, sizes, 960))
        assertEquals(832, Letterbox.fineSide(464, 832, false, false, sizes, 960))
        // A model's own shape: the frame's side either way (the CPU compares at that size too).
        assertEquals(1280, Letterbox.fineSide(1280, 720, true, false, sizes, 960))
        // A frame the letterbox declines: the CPU's.
        assertEquals(960, Letterbox.fineSide(1280, 1280, false, true, sizes, 960))
    }

    @Test
    fun minBoxIsInTheFramesOwnPixels() {
        val lb = Letterbox(464, 832, 736, 1280) // scaled up 1.538 times
        // A model box of 46 px is 30 px in the frame.
        assertEquals(30f, lb.minSidePx(46f / 736, 100f / 1280), 0.5f)
        // A 46 px box has the 25 frame px a minBox of 25 wants, a 38 px one (24.7) has not: the size is judged in the frame's pixels.
        assertTrue(lb.minSidePx(46f / 736, 100f / 1280) >= 25f)
        assertTrue(lb.minSidePx(38f / 736, 100f / 1280) < 25f)
        // Scaled down: a model box of 20 px is 27 frame px at 0.736.
        val down = Letterbox(1000, 1000, 1280, 736)
        assertEquals(27.2f, down.minSidePx(20f / 1280, 200f / 736), 0.5f)
    }

    @Test
    fun smallFramesAndFramesTheGpuWouldSeeSmallerStayOnTheCpu() {
        // Under a fifth of the model's area.
        assertNull(Letterbox.plan(200, 360, sizes, 960))
        // A 1280 px square: the GPU would see it at 736 px, the CPU at 960.
        assertNull(Letterbox.plan(1280, 1280, sizes, 960))
        // 1280x960: the GPU at 981 px, the CPU at 960: the GPU.
        assertNotNull(Letterbox.plan(1280, 960, sizes, 960))
        // A slow device's CPU at 640 px: the 1000 px square the GPU sees at 736 is better.
        assertNotNull(Letterbox.plan(1000, 1000, sizes, 640))
        // A frame with no model of its orientation.
        assertNull(Letterbox.plan(464, 832, listOf(1280 to 736), 960))
    }

    // ---- through the detector's decode ----

    /** One anchor's scores/offsets for the model's [w] x [h]; the anchor [at] the level and index gets [score]. */
    private fun run(w: Int, h: Int, anchor: Int, score: Float): Pair<FloatArray, FloatArray> {
        var n = 0
        for (step in intArrayOf(8, 16, 32)) n += Math.ceil(h / step.toDouble()).toInt() * Math.ceil(w / step.toDouble()).toInt() * 2
        val loc = FloatArray(n * 4)
        val conf = FloatArray(n * 2)
        for (i in 0 until n) conf[i * 2] = 1f
        conf[anchor * 2 + 1] = score
        return loc to conf
    }

    @Test
    fun decodeMapsAFaceFoundInTheModelBackToTheFrame() {
        val lb = Letterbox(464, 832, 736, 1280)
        // Anchor 0 of the first level: the top left cell, size 16 px: in the padding column (x 4..11 px).
        val (loc, conf) = run(736, 1280, 0, 0.9f)
        assertTrue(RetinaFaceDetector.decode(loc, conf, 736, 1280, 0.5f, 0f, lb).isEmpty())
        // An anchor in the middle of the frame: row 80 (y = 644 px) of 160 rows, column 46 (x = 372 px) of 92, first size (16 px).
        val idx = (80 * 92 + 46) * 2
        val (l2, c2) = run(736, 1280, idx, 0.9f)
        val d = RetinaFaceDetector.decode(l2, c2, 736, 1280, 0.5f, 0f, lb)
        assertEquals(1, d.size)
        val b = d[0].box
        assertEquals((372f - 11f) / 714f, b.cx, 1e-3f)
        assertEquals(644f / 1280f, b.cy, 1e-3f)
        assertEquals(16f / 1.538f / 464f, b.w, 1e-3f)
        assertEquals(16f / 1.538f / 832f, b.h, 1e-3f)
        // The model without a letterbox gives the same box in the model's own fractions.
        val plain = RetinaFaceDetector.decode(l2, c2, 736, 1280, 0.5f, 0f)[0].box
        assertEquals(372f / 736f, plain.cx, 1e-3f)
    }

    @Test
    fun decodeKeepsAFaceAboveMinBoxInFramePixelsAfterUpscaling() {
        val lb = Letterbox(464, 832, 736, 1280)
        val idx = (80 * 92 + 46) * 2 // the 16 px anchor: 10.4 px in the frame
        val (loc, conf) = run(736, 1280, idx, 0.9f)
        // A minBox of 12 frame px drops it (10.4 px), though it is 16 px in the model; 10 px keeps it.
        assertTrue(RetinaFaceDetector.decode(loc, conf, 736, 1280, 0.5f, 12f, lb).isEmpty())
        assertEquals(1, RetinaFaceDetector.decode(loc, conf, 736, 1280, 0.5f, 10f, lb).size)
    }

    @Test
    fun aStrongFaceInThePaddingIsDroppedAndTheRealOneStays() {
        val lb = Letterbox(640, 480, 1280, 736) // padding 149 px each side
        val n = run(1280, 736, 0, 0f).first.size / 4
        val loc = FloatArray(n * 4)
        val conf = FloatArray(n * 2)
        // The 16 px anchors of the first level: columns 160 per row, 2 anchors per cell. A real one at column 80 (x 644 px), row 46 (y 372 px)...
        val real = (46 * 160 + 80) * 2
        conf[real * 2 + 1] = 0.6f
        // ...and a stronger one in the left padding (column 5, x 44 px) on the same row.
        val pad = (46 * 160 + 5) * 2
        conf[pad * 2 + 1] = 0.95f
        val d = RetinaFaceDetector.decode(loc, conf, 1280, 736, 0.35f, 0f, lb)
        assertEquals(1, d.size)
        assertEquals(0.6f, d[0].score, 1e-6f)
    }
}
