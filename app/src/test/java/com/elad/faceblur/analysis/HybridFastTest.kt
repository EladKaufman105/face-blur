package com.elad.faceblur.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Fast detection, the hybrid: YuNet at the frame's full size on every n-th frame (15 a second, threshold 0.3: the stream) plus the
 * fused pass 2.5 a second, both into one tracker. The strides (whole frames: ceil(fps / rate), reduced when larger than the
 * target's), the stream's scoring, the merge of the two streams on a frame both ran on, which frames get which, and the tracks the
 * tracker makes from the two. web/tests/hybrid.cjs checks the same cases on the web.
 */
class HybridFastTest {
    private fun det(cx: Float, cy: Float, w: Float, h: Float, score: Float, verify: Float = 0f) = Det(Box(cx, cy, w, h), score, verify)

    private val fpsList = listOf(8f, 12f, 15f, 20f, 23.976f, 24f, 25f, 29.97f, 30f, 48f, 50f, 59.94f, 60f, 120f)

    @Test
    fun theSharedValues() {
        assertEquals(15f, DetectTuning.HYBRID_YUNET_RATE, 0f)
        assertEquals(2.5f, DetectTuning.HYBRID_FUSED_RATE, 0f)
        assertEquals(0.3f, DetectTuning.HYBRID_YUNET_THRESHOLD, 0f)
        assertEquals(5f, DetectTuning.FAST_RATE, 0f)
    }

    @Test
    fun theTargetStrides() {
        val base = mapOf(8f to 1, 12f to 1, 15f to 1, 20f to 1, 23.976f to 2, 24f to 2, 25f to 2, 29.97f to 2, 30f to 2, 48f to 3, 50f to 3, 59.94f to 4, 60f to 4, 120f to 8)
        for ((fps, b) in base) {
            assertEquals("stream at $fps", b, DetectTuning.ynCadence(fps))
            assertFalse("the target stride is not reduced at $fps", DetectTuning.hybridReduced(fps, b))
            assertTrue("a larger stride is reduced at $fps", DetectTuning.hybridReduced(fps, b + 1))
            // The fused pass: round(fps / 2.5), at least 1.
            assertEquals("fused at $fps", maxOf(1, Math.round(fps / 2.5f)), DetectTuning.fusedCadence(fps))
        }
        assertEquals(12, DetectTuning.fusedCadence(30f))
        assertEquals(24, DetectTuning.fusedCadence(60f))
    }

    @Test
    fun theRealStrideIsCeil() {
        assertEquals(2, DetectTuning.strideFor(30f, 15f))
        assertEquals(3, DetectTuning.strideFor(30f, 10f))
        assertEquals(3, DetectTuning.strideFor(30f, 14f))
        assertEquals(4, DetectTuning.strideFor(50f, 15f))
        assertEquals(2, DetectTuning.strideFor(24f, 15f))
        assertEquals(1, DetectTuning.strideFor(12f, 15f))
        assertEquals(1, DetectTuning.strideFor(30f, 100f))
        // 50 fps at 15 a second is 3.33 frames: every 4th (12.5 a second), over the target's stride 3: reduced.
        assertTrue(DetectTuning.hybridReduced(50f, DetectTuning.strideFor(50f, 15f)))
        assertEquals(15f, DetectTuning.strideRate(30f, 2), 1e-4f)
        // A stride never gives more than the rate asked for.
        for (fps in fpsList) for (rate in listOf(2.5f, 5f, 8f, 10f, 15f)) {
            if (rate < fps) assertTrue("$fps fps at $rate", DetectTuning.strideRate(fps, DetectTuning.strideFor(fps, rate)) <= rate + 1e-4f)
        }
    }

    @Test
    fun reducedWhenTheTargetIsMissed() {
        for (fps in fpsList) {
            val base = DetectTuning.ynCadence(fps)
            // A pace that holds fewer frames than the target's is a larger stride, and reads reduced.
            for (rate in listOf(1f, 2.5f, 5f, 8f, 10f, 12f, 14f)) {
                val stride = DetectTuning.strideFor(fps, rate)
                assertEquals("$fps fps at $rate a second", stride > base, DetectTuning.hybridReduced(fps, stride))
            }
        }
        // The fused pass at its own target: 12 frames at 30 fps is 2.5 a second; 13 is reduced.
        assertFalse(DetectTuning.hybridReduced(30f, 12, DetectTuning.HYBRID_FUSED_RATE))
        assertTrue(DetectTuning.hybridReduced(30f, 13, DetectTuning.HYBRID_FUSED_RATE))
    }

    @Test
    fun theStreamsFramesAndTheFusedPassesFrames() {
        for (fps in listOf(24f, 25f, 30f, 50f, 60f)) {
            val yn = DetectTuning.ynCadence(fps)
            val fused = DetectTuning.fusedCadence(fps)
            val n = (fps * 12).toInt()
            val stream = (0 until n).filter { DetectTuning.streamFrame(it, yn, fused) }
            val fusedFrames = (0 until n).filter { it % fused == 0 }
            // Every frame the fused pass runs on has the stream's run too (their faces merge there).
            assertTrue(stream.containsAll(fusedFrames))
            // The stream runs on about the target's rate (the fused pass's frames add a few).
            val rate = stream.size / 12f
            assertTrue("$fps fps: $rate a second", rate >= fps / yn - 0.01f && rate <= fps / yn + fps / fused + 0.01f)
            // The fused pass: about 2.5 a second (round(fps / 2.5) frames apart).
            assertTrue("$fps fps: ${fusedFrames.size / 12f} fused a second", abs(fusedFrames.size / 12f - fps / fused) < 0.2f)
        }
    }

    @Test
    fun theStreamsScoreIsOnTheTrackersScale() {
        val cut = DetectTuning.DEFAULT.cut
        assertEquals(cut, DetectTuning.hybridScore(0.3f), 1e-6f)
        assertEquals(1f, DetectTuning.hybridScore(1f), 1e-6f)
        assertEquals(cut + (1f - cut) / 2f, DetectTuning.hybridScore(0.65f), 1e-6f)
        assertTrue(DetectTuning.hybridScore(0.5f) > DetectTuning.hybridScore(0.4f))
        // The lowest stream face is a detection to the tracker (from the cut); a hair above the threshold starts a track under 0.45.
        assertTrue(DetectTuning.hybridScore(0.3f) >= cut - 1e-6f)
        assertTrue(DetectTuning.hybridScore(0.3f) < DetectTuning.DEFAULT.birth)
        assertEquals(0f, DetectTuning.hybridScore(-5f), 0f)
        assertEquals(1f, DetectTuning.hybridScore(5f), 0f)
        val raw = listOf(det(0.5f, 0.5f, 0.1f, 0.1f, 0.8f, 0.9f))
        val s = DetectTuning.streamDets(raw)
        assertEquals(0f, s[0].verify, 0f)
        assertEquals(DetectTuning.hybridScore(0.8f), s[0].score, 1e-6f)
        assertEquals(0.8f, raw[0].score, 0f)
        assertEquals(0.9f, raw[0].verify, 0f)
    }

    @Test
    fun theTwoStreamsMergeOnAFrameBothRanOn() {
        val a = det(0.3f, 0.3f, 0.1f, 0.1f, 0.7f, 0.8f)
        val b = det(0.7f, 0.7f, 0.1f, 0.1f, 0.5f)
        val same = det(0.302f, 0.3f, 0.1f, 0.1f, 0.9f)
        val other = det(0.5f, 0.8f, 0.1f, 0.1f, 0.45f)
        val m = DetectTuning.mergeStreams(listOf(a, b), listOf(same, other))
        assertEquals("one box per face", 3, m.size)
        val f = m.first { abs(it.box.cx - 0.3f) < 0.01f }
        assertEquals("the best score", 0.9f, f.score, 1e-6f)
        assertEquals("the re-check stays", 0.8f, f.verify, 1e-6f)
        assertTrue(m.any { it.box.cx == 0.7f } && m.any { it.box.cx == 0.5f })
        // The inputs are not changed.
        assertEquals(0f, same.verify, 0f)
        assertEquals(0.8f, a.verify, 0f)
        // A tie goes to the fused pass's face.
        val t = DetectTuning.mergeStreams(listOf(det(0.4f, 0.4f, 0.1f, 0.1f, 0.6f, 0.7f)), listOf(det(0.4f, 0.4f, 0.1f, 0.1f, 0.6f)))
        assertEquals(1, t.size)
        assertEquals(0.7f, t[0].verify, 0f)
        assertEquals(0, DetectTuning.mergeStreams(emptyList(), emptyList()).size)
        assertEquals(1, DetectTuning.mergeStreams(listOf(a), emptyList()).size)
        assertEquals(1, DetectTuning.mergeStreams(emptyList(), listOf(a)).size)
        // No face lost, none invented, one box per face (random frames).
        val r = java.util.Random(7)
        repeat(300) {
            fun mk() = List(r.nextInt(6)) { det(0.1f + r.nextFloat() * 0.8f, 0.1f + r.nextFloat() * 0.8f, 0.04f + r.nextFloat() * 0.1f, 0.04f + r.nextFloat() * 0.1f, 0.4f + r.nextFloat() * 0.6f, if (r.nextFloat() < 0.3f) r.nextFloat() else 0f) }
            val x = mk()
            val y = mk()
            val o = DetectTuning.mergeStreams(x, y)
            for (d in x + y) assertTrue("a face lost", o.any { Geometry.iou(it.box, d.box) >= 0.4f - 1e-5f && it.score >= d.score - 1e-6f })
            for (q in o) assertTrue("a box invented", (x + y).any { it.box.cx == q.box.cx && it.box.cy == q.box.cy })
            for (i in o.indices) for (j in i + 1 until o.size) assertTrue("two boxes on one face", Geometry.iou(o[i].box, o[j].box) < 0.4f)
        }
    }

    @Test
    fun aFaceOnlyTheStreamSeesIsKept() {
        val fps = 30f
        val n = 120
        val aspect = 9f / 16f
        fun at(i: Int) = Box(0.3f + 0.1f * i / n, 0.5f, 0.06f, 0.1f)
        val hybrid = HashMap<Int, List<Det>>()
        val old = HashMap<Int, List<Det>>()
        // Stream: every 2nd frame, YuNet's own score 0.55 (a small face). The old Fast: the fused pass's list, where a face only YuNet finds joins from 0.6.
        for (i in 0 until n step DetectTuning.ynCadence(fps)) hybrid[i] = DetectTuning.streamDets(listOf(Det(at(i), 0.55f)))
        for (i in 0 until n step 6) old[i] = DetectTuning.fuse(emptyList(), listOf(Det(at(i), 0.55f)))
        val motion = FloatArray(2 * n)
        val th = OfflineTracker(fps, aspect).run(n, hybrid, motion, emptyList())
        val to = OfflineTracker(fps, aspect).run(n, old, motion, emptyList())
        assertEquals("the hybrid keeps the face", 1, th.size)
        assertEquals("the old Fast loses a face YuNet alone saw at 0.55", 0, to.size)
        assertTrue("the track covers the clip: ${th[0].size} frames from ${th[0].firstKey()}", th[0].firstKey() <= 4 && th[0].size >= n - 12)
        // Both streams on a frame: merged, one track.
        val both = HashMap(hybrid)
        for (i in 0 until n step DetectTuning.fusedCadence(fps)) both[i] = DetectTuning.mergeStreams(listOf(Det(Box(at(i).cx, at(i).cy, 0.062f, 0.1f), 0.9f, 0.9f)), both[i] ?: emptyList())
        assertEquals(1, OfflineTracker(fps, aspect).run(n, both, motion, emptyList()).size)
        // A face YuNet is barely sure of (0.31) is no track on its own; one frame is none either.
        val weak = HashMap<Int, List<Det>>()
        for (i in 0 until n step 2) weak[i] = DetectTuning.streamDets(listOf(Det(at(i), 0.31f)))
        assertEquals(0, OfflineTracker(fps, aspect).run(n, weak, motion, emptyList()).size)
        assertEquals(0, OfflineTracker(fps, aspect).run(n, mapOf(10 to DetectTuning.streamDets(listOf(Det(at(10), 0.99f)))), motion, emptyList()).size)
        assertEquals(60, hybrid.size)
    }
}
