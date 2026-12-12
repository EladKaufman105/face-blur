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
    fun aBoxInThePaddingIsPaddingAndOneOnTheFrameIsNot() {
        val lb = Letterbox(640, 480, 1280, 736) // 149 px of padding left and right
        // A 60 px square in the left padding, and one in the middle.
        assertTrue(lb.isPadding(60f / 1280, 0.5f, 60f / 1280, 60f / 736))
        assertTrue(!lb.isPadding(0.5f, 0.5f, 60f / 1280, 60f / 736))
        // A box half in and half out is still kept (a face cut by the frame's edge): only under a quarter on the frame goes.
        assertTrue(!lb.isPadding(149f / 1280, 0.5f, 100f / 1280, 100f / 736))
        assertTrue(lb.isPadding((149f - 40f) / 1280, 0.5f, 100f / 1280, 100f / 736))
        assertEquals(0.5f, lb.visible(149f / 1280, 0.5f, 100f / 1280, 100f / 736), 1e-3f)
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

    // ---- the comparison with the CPU ----

    private fun det(cx: Float, cy: Float, s: Float, score: Float) = Det(Box(cx, cy, s, s), score)

    @Test
    fun theGpuAgreesWhenItFindsTheCpusFaces() {
        val cpu = listOf(det(0.3f, 0.3f, 0.1f, 0.9f), det(0.7f, 0.6f, 0.1f, 0.4f))
        val gpu = listOf(det(0.301f, 0.3f, 0.1f, 0.88f), det(0.7f, 0.6f, 0.1f, 0.42f))
        assertTrue(RetinaFaceDetector.candidatesAgree(gpu, cpu, 0.35f))
    }

    @Test
    fun aGpuThatMissesAFaceTheCpuFindsDisagrees() {
        val cpu = listOf(det(0.3f, 0.3f, 0.1f, 0.9f), det(0.7f, 0.6f, 0.1f, 0.5f))
        // A clear face missing.
        assertTrue(!RetinaFaceDetector.candidatesAgree(listOf(det(0.7f, 0.6f, 0.1f, 0.5f)), cpu, 0.35f))
        // A weak one (under the threshold, over the pool's) missing.
        val weakCpu = listOf(det(0.5f, 0.5f, 0.1f, 0.25f))
        assertTrue(!RetinaFaceDetector.candidatesAgree(emptyList(), weakCpu, 0.35f))
        // The same weak face seen by the GPU at a lower score is enough.
        assertTrue(RetinaFaceDetector.candidatesAgree(listOf(det(0.5f, 0.5f, 0.1f, 0.12f)), weakCpu, 0.35f))
        // A face the GPU scores far lower than the CPU: the GPU doesn't see it.
        assertTrue(!RetinaFaceDetector.candidatesAgree(listOf(det(0.5f, 0.5f, 0.1f, 0.06f)), listOf(det(0.5f, 0.5f, 0.1f, 0.5f)), 0.35f))
    }

    @Test
    fun aGpuThatSeesAClearFaceTheCpuDoesNotDisagrees() {
        assertTrue(!RetinaFaceDetector.candidatesAgree(listOf(det(0.5f, 0.5f, 0.1f, 0.9f)), emptyList(), 0.35f))
    }
}
