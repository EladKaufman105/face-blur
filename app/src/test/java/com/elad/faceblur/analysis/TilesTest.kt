package com.elad.faceblur.analysis

import com.elad.faceblur.gen.DetectConst
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Extended detection's tiles, the plain parts (docs/web-detection.md, `web/tests/tiles.cjs` checks the same rules on the web side): the
 * plan, the flat tiles, the mapping back to the frame with the seam drop, and the privacy floor: the tiles only ever ADD detections.
 */
class TilesTest {
    private fun det(cx: Float, cy: Float, w: Float, h: Float, score: Float, verify: Float = 0f) = Det(Box(cx, cy, w, h), score, verify)
    private fun key(d: Det) = "${d.box.cx},${d.box.cy},${d.score}"

    // ------------------------------------------------------------------ the constants

    @Test
    fun constantsAreTheWebs() {
        assertEquals(640, DetectConst.TILE_SIDE)
        assertEquals(DetectConst.YUNET_SIDE, DetectConst.TILE_SIDE)
        assertEquals(0.15f, DetectConst.TILE_OVERLAP, 0f)
        assertEquals(1920, DetectConst.TILE_DECODE_SIDE)
        assertEquals(36, DetectConst.MAX_TILE_CHECKS)
        assertEquals(8, DetectConst.FLAT_RANGE)
    }

    // ------------------------------------------------------------------ the plan

    @Test
    fun noTilesForAFrameTheFinePassRunsWhole() {
        // Up to 5% over the fine pass's side (as RetinaFaceDetector's own resize rounding).
        for ((w, h, side) in listOf(Triple(544, 960, 960), Triple(1280, 720, 1280), Triple(1008, 576, 960), Triple(640, 360, 960), Triple(720, 1280, 1280), Triple(1000, 700, 960))) {
            assertTrue("tiles for $w x $h at $side", Tiles.plan(w, h, side).isEmpty())
        }
    }

    /** Tiles the web's `tilePlan` makes (tests/tiles.cjs' plan, printed from `web/src/lib/tiles.ts`): the same frames give the same tiles. */
    @Test
    fun planIsTheWebs() {
        fun p(vararg v: Int) = v.toList().chunked(4).map { Tile(it[0], it[1], it[2], it[3]) }
        val phone = p(0, 0, 608, 544, 496, 0, 608, 544, 0, 460, 608, 544, 496, 460, 608, 544, 0, 919, 608, 544, 496, 919, 608, 544, 0, 1379, 608, 544, 496, 1379, 608, 544)
        assertEquals(phone, Tiles.plan(1080, 1920, 960))
        assertEquals(phone, Tiles.plan(1080, 1920, 1280))
        assertEquals(p(0, 0, 544, 608, 460, 0, 544, 608, 919, 0, 544, 608, 1379, 0, 544, 608, 0, 496, 544, 608, 460, 496, 544, 608, 919, 496, 544, 608, 1379, 496, 544, 608), Tiles.plan(1920, 1080, 960))
        assertEquals(p(0, 0, 480, 416, 403, 0, 480, 416, 805, 0, 480, 416, 0, 330, 480, 416, 403, 330, 480, 416, 805, 330, 480, 416), Tiles.plan(1280, 720, 960))
        val k = Tiles.plan(3840, 2160, 1280)
        assertEquals(28, k.size)
        assertEquals(Tile(535, 0, 640, 640), k[1])
        assertEquals(Tile(3210, 1551, 640, 640), k.last())
    }

    @Test
    fun theBugsFrameIsEightTilesOfAtMost640() {
        for (side in listOf(960, 1280, 640)) {
            val p = Tiles.plan(1080, 1920, side)
            assertEquals("1080 x 1920 at $side", 8, p.size)
            assertTrue(p.none { it.w > 640 || it.h > 640 || it.w % 32 != 0 || it.h % 32 != 0 })
        }
    }

    private var seed = 7L
    private fun rnd(n: Int): Int {
        seed = (seed * 1664525L + 1013904223L) and 0xFFFFFFFFL
        return (seed % n).toInt()
    }

    @Test
    fun everyPixelIsInSomeTileWithOverlapOnEverySeam() {
        val sizes = arrayListOf(1080 to 1920, 1920 to 1080, 3840 to 2160, 1280 to 720, 720 to 1280, 2160 to 3840, 1000 to 700)
        repeat(100) { sizes += (64 + rnd(2400)) to (64 + rnd(2400)) }
        for ((w, h) in sizes) {
            val p = Tiles.plan(w, h, 960)
            if (maxOf(w, h) <= 960 * 1.05) {
                assertTrue("tiles for a small frame $w x $h", p.isEmpty())
                continue
            }
            assertTrue("no tiles for $w x $h", p.isNotEmpty())
            assertTrue("a bad tile in $w x $h", p.none { it.w > 640 || it.h > 640 || it.x < 0 || it.y < 0 || it.x >= w || it.y >= h })
            val covered = BooleanArray(w * h)
            for (t in p) for (y in t.y until minOf(h, t.y + t.h)) java.util.Arrays.fill(covered, y * w + t.x, y * w + minOf(w, t.x + t.w), true)
            assertFalse("a pixel of $w x $h is in no tile", covered.any { !it })
            val xs = p.map { it.x }.distinct().sorted()
            val ys = p.map { it.y }.distinct().sorted()
            val tw = p.maxOf { it.w }
            val th = p.maxOf { it.h }
            for (k in 1 until xs.size) assertTrue("no overlap on a vertical seam in $w x $h", xs[k - 1] + tw - xs[k] >= 0.1 * minOf(tw, w) - 32)
            for (k in 1 until ys.size) assertTrue("no overlap on a horizontal seam in $w x $h", ys[k - 1] + th - ys[k] >= 0.1 * minOf(th, h) - 32)
        }
    }

    @Test
    fun aFaceOf40PxAnywhereIsWholeInSomeTile() {
        for ((w, h) in listOf(1080 to 1920, 1920 to 1080, 3840 to 2160)) {
            val p = Tiles.plan(w, h, 960)
            repeat(400) {
                val x = rnd(w - 40)
                val y = rnd(h - 40)
                assertTrue("a 40 px face at $x,$y is cut by every tile of $w x $h", p.any { x >= it.x && y >= it.y && x + 40 <= minOf(w, it.x + it.w) && y + 40 <= minOf(h, it.y + it.h) })
            }
        }
    }

    @Test
    fun nativeFrameIsTheFramesOwnSizeUpTo1920() {
        assertEquals(1080 to 1920, Tiles.nativeSize(1080, 1920))
        assertEquals(1920 to 1080, Tiles.nativeSize(1920, 1080))
        assertEquals(1920 to 1080, Tiles.nativeSize(3840, 2160))
        assertEquals(1080 to 1920, Tiles.nativeSize(2160, 3840))
        assertEquals(1280 to 720, Tiles.nativeSize(1280, 720))
    }

    // ------------------------------------------------------------------ flat tiles

    @Test
    fun flatTilesHaveNoFace() {
        assertTrue(Tiles.isFlat(0.0, 0.0))
        assertTrue(Tiles.isFlat(16.0, 20.0))
        assertTrue(Tiles.isFlat(120.0, 127.0))
        assertFalse(Tiles.isFlat(0.0, 40.0))
        assertFalse(Tiles.isFlat(100.0, 200.0))
        assertFalse(Tiles.isFlat(100.0, 108.0))
    }

    // ------------------------------------------------------------------ a tile's faces back in the frame

    @Test
    fun mapsATilesFaceIntoTheFrame() {
        // A tile at (320, 640), 640 x 640, in a 1080 x 1920 frame; a face in its middle.
        val t = Tile(320, 640, 640, 640)
        val m = Tiles.map(listOf(det(0.5f, 0.5f, 0.05f, 0.05f, 0.7f, 0.2f)), t, 640, 640, 1080, 1920)
        assertEquals(1, m.size)
        assertEquals((320f + 320f) / 1080f, m[0].box.cx, 1e-6f)
        assertEquals((640f + 320f) / 1920f, m[0].box.cy, 1e-6f)
        assertEquals(32f / 1080f, m[0].box.w, 1e-6f)
        assertEquals(32f / 1920f, m[0].box.h, 1e-6f)
        assertEquals(0.7f, m[0].score, 0f)
        assertEquals(0.2f, m[0].verify, 0f)
    }

    @Test
    fun aBoxOnASeamIsDroppedButOneOnTheFramesEdgeIsKept() {
        val t = Tile(320, 640, 640, 640)
        val seam = det(0.01f, 0.5f, 0.04f, 0.05f, 0.9f)
        assertEquals(0, Tiles.map(listOf(seam), t, 640, 640, 1080, 1920).size)
        assertEquals(1, Tiles.map(listOf(seam), t.copy(x = 0), 640, 640, 1080, 1920).size)
        // The right and bottom seams too.
        assertEquals(0, Tiles.map(listOf(det(0.99f, 0.5f, 0.04f, 0.05f, 0.9f)), t, 640, 640, 1080, 1920).size)
        assertEquals(0, Tiles.map(listOf(det(0.5f, 0.99f, 0.04f, 0.04f, 0.9f)), t, 640, 640, 1080, 1920).size)
        // The last tile's right side is the frame's edge (its canvas is wider than the frame).
        assertEquals(1, Tiles.map(listOf(det(0.99f, 0.5f, 0.04f, 0.05f, 0.9f)), Tile(480, 640, 640, 640), 600, 640, 1080, 1920).size)
        // The top and left of the very first tile are the frame's edge too.
        assertEquals(1, Tiles.map(listOf(det(0.01f, 0.01f, 0.01f, 0.01f, 0.9f)), Tile(0, 0, 608, 544), 608, 544, 1080, 1920).size)
    }

    // ------------------------------------------------------------------ the privacy floor: the tiles only add

    @Test
    fun tilesOnlyAddAndNeverChangeADefaultBox() {
        val kept = listOf(det(0.3f, 0.3f, 0.1f, 0.1f, 0.9f, 0.9f), det(0.6f, 0.6f, 0.08f, 0.08f, 0.45f, 0.1f), det(0.4f, 0.9f, 0.03f, 0.03f, 0.42f))
        val before = kept.map { listOf(it.box.cx, it.box.cy, it.box.w, it.box.h, it.score, it.verify) }
        val seen = listOf(det(0.1f, 0.1f, 0.03f, 0.03f, 0.5f))
        val found = listOf(
            det(0.31f, 0.3f, 0.09f, 0.1f, 0.8f),   // overlaps a default face that is surer of it (0.9): not extra
            det(0.6f, 0.6f, 0.08f, 0.08f, 0.44f),  // the same face as the 0.45 default one, a hair weaker: not extra
            det(0.8f, 0.2f, 0.02f, 0.03f, 0.6f),   // a new small face
            det(0.805f, 0.2f, 0.02f, 0.03f, 0.5f), // the same new face again (two tiles): once
            det(0.2f, 0.8f, 0.02f, 0.03f, 0.35f),  // under the cut
            det(0.1f, 0.1f, 0.03f, 0.03f, 0.3f),   // under the cut anyway
            det(0.4f, 0.9f, 0.03f, 0.03f, 0.9f),   // the same face as a weak default one (0.42): the tile's stronger detection is extra, beside it
            det(0.1f, 0.1f, 0.03f, 0.03f, 0.95f),  // the pool's weaker detection (0.5) of this face does not hide the tile's 0.95: extra
        )
        val x = Tiles.extras(kept, seen, found, 0.4f)
        assertEquals(before, kept.map { listOf(it.box.cx, it.box.cy, it.box.w, it.box.h, it.score, it.verify) })
        assertEquals(1, seen.size)
        assertEquals(
            listOf(det(0.4f, 0.9f, 0.03f, 0.03f, 0.9f), det(0.1f, 0.1f, 0.03f, 0.03f, 0.95f), det(0.8f, 0.2f, 0.02f, 0.03f, 0.6f)).map(::key).sorted(),
            x.map(::key).sorted(),
        )
        // No extra is a default Det itself.
        for (e in x) for (k in kept + seen) assertNotSame(k, e)
        // The bug: a default 0.42 box and the same face from a tile at 0.9: the tile's is an extra (the track needs its score), the default box stays as it is.
        val weak = listOf(det(0.5f, 0.5f, 0.03f, 0.03f, 0.42f))
        val w = Tiles.extras(weak, emptyList(), listOf(det(0.5f, 0.5f, 0.03f, 0.03f, 0.9f)), 0.4f)
        assertEquals(1, w.size)
        assertEquals(0.9f, w[0].score, 0f)
        assertEquals(0.42f, weak[0].score, 0f)
        // A lower cut (a higher sensitivity) keeps every extra a higher one has, and may add.
        val lo = Tiles.extras(kept, seen, found, 0.3f)
        assertTrue(lo.size >= x.size)
        assertTrue(x.all { e -> lo.any { it.box.cx == e.box.cx && it.box.cy == e.box.cy && it.box.w == e.box.w } })
        // No two extras are one face.
        for (e in lo) for (o in lo) if (o !== e) assertTrue(Geometry.iou(o.box, e.box) <= DetectConst.SAME_FACE_IOU)
    }

    @Test
    fun anExtraIsNeverHiddenByAWeakerDefaultAndNeverDuplicatesAStrongerOne() {
        // Random faces: whatever the tiles find, an extra has no default (or earlier extra) over it that is as sure of it, and nothing is changed.
        repeat(200) {
            fun rd(): Det = det((10 + rnd(80)) / 100f, (10 + rnd(80)) / 100f, (2 + rnd(8)) / 100f, (2 + rnd(8)) / 100f, (20 + rnd(80)) / 100f)
            val kept = List(rnd(6)) { rd() }
            val seen = List(rnd(4)) { rd() }
            val found = List(rnd(10)) { rd() }
            val snapshot = (kept + seen + found).map { Triple(it.box.cx, it.score, it.verify) }
            val out = Tiles.extras(kept, seen, found, 0.4f)
            assertEquals(snapshot, (kept + seen + found).map { Triple(it.box.cx, it.score, it.verify) })
            for (e in out) {
                assertTrue(e.score >= 0.4f)
                for (k in kept + seen) assertFalse(k.score >= e.score && Geometry.iou(k.box, e.box) > DetectConst.SAME_FACE_IOU)
                assertTrue(found.any { it === e })
            }
        }
    }

    @Test
    fun theCropRecheckIsCappedAtTheLikeliest36() {
        val many = List(50) { det((it % 10) / 12f + 0.05f, (it / 10) / 6f + 0.05f, 0.01f, 0.01f, 0.4f + it / 100f) }
        val c = Tiles.checks(many)
        assertEquals(36, c.size)
        assertTrue(c.all { it.score >= many.sortedByDescending { d -> d.score }[35].score })
        assertSame(many.maxByOrNull { it.score }, c.first())
    }

    // ------------------------------------------------------------------ the cost in the stats

    @Test
    fun statsSayWhatTheTilesCost() {
        val base = StatsSnapshot(
            atMs = 0, frames = 100, frameMs = 100, waitMs = 0, detections = 100, detectMs = 9000, fineUs = 0, coarseUs = 0, gpuCallUs = 0, yunetUs = 0,
            cropUs = 0, crops = 0, accelerator = "cpu", precision = "fp32", gpuMs = 0f, gpuQueueMs = 0f, noGpu = null, side = 960, every = 1,
            lite = false, workers = 3, maxWorkers = 3, mode = "extended",
        )
        assertFalse(base.summary().contains("tiles"))
        val run = base.copy(tiles = 800, tileFrames = 100, tileUs = 5_000_000, tilesOn = true)
        assertTrue(run.summary(), run.summary().contains("tiles 800 (50 ms a frame)"))
        assertFalse(run.summary().contains("stopped"))
        assertTrue(run.copy(tilesOn = false).summary().contains("stopped"))
    }

    // ------------------------------------------------------------------ the pace and the tiles

    private fun step(p: Pacing, tilesOn: Boolean, blocked: Boolean, gpu: Boolean = false) = DetectTuning.adaptWithTiles(
        p, tilesOn, blocked = blocked, relaxed = !blocked, gpuActive = gpu, gpuSlow = false, mode = DetectMode.EXTENDED,
        baseEvery = 1, maxEvery = 1, lowSide = 640, fineSide = 960,
    )

    @Test
    fun aWindowThatWouldLowerTheDetectionEndsTheTilesInstead() {
        val start = Pacing(1, 960, false)
        // What develop does with this window (3 workers, the tiles make every detection several times longer: the frames wait): the CPU's side 640, lite.
        val (dev, devStep) = DetectTuning.adapt(start, blocked = true, relaxed = false, gpuActive = false, gpuSlow = false, mode = DetectMode.EXTENDED, baseEvery = 1, maxEvery = 1, lowSide = 640, fineSide = 960)
        assertEquals(PaceStep.SIDE, devStep)
        // With the tiles on, the same window changes nothing but the tiles.
        val (p1, s1, on1) = step(start, tilesOn = true, blocked = true)
        assertEquals(start, p1)
        assertEquals(PaceStep.NONE, s1)
        assertFalse(on1)
        // The next window (the default detection alone, as on develop) lowers it as develop does.
        val (p2, s2, on2) = step(p1, tilesOn = on1, blocked = true)
        assertEquals(dev, p2)
        assertEquals(devStep, s2)
        assertFalse(on2)
    }

    @Test
    fun tilesNeverMoveAWindowThatKeepsUp() {
        // Not blocked (relaxed or in between): the window is develop's, whatever the tiles are doing, and they stay on.
        for (p in listOf(Pacing(1, 960, false), Pacing(1, 640, true))) for (gpu in listOf(false, true)) {
            val (np, s, on) = step(p, tilesOn = true, blocked = false, gpu = gpu)
            val (dp, ds) = DetectTuning.adapt(p, false, true, gpu, false, DetectMode.EXTENDED, 1, 1, 640, 960)
            assertEquals(dp, np)
            assertEquals(ds, s)
            assertTrue(on)
        }
        // A tile time many times the default's, summed over the workers, is not taken out of the wait any more: extras are the sensitivity's only.
        assertEquals(1500L, DetectTuning.blockedWithoutExtras(1500L, 0L))
    }

    @Test
    fun aBlockedWindowEndsTheTilesWhateverElseCouldBeLowered() {
        // A GPU that is not slow: develop's adapt has nothing to lower in Extended (its rate can't step), the tiles still end and nothing else changes.
        val gpuP = Pacing(1, 960, false)
        assertEquals(PaceStep.NONE, DetectTuning.adapt(gpuP, true, false, true, false, DetectMode.EXTENDED, 1, 1, 640, 960).second)
        val (p1, s1, on1) = step(gpuP, tilesOn = true, blocked = true, gpu = true)
        assertEquals(gpuP, p1)
        assertEquals(PaceStep.NONE, s1)
        assertFalse(on1)
        // The CPU's side is already at its lowest: the same.
        val low = Pacing(1, 640, true)
        val (p2, s2, on2) = step(low, tilesOn = true, blocked = true)
        assertEquals(low, p2)
        assertEquals(PaceStep.NONE, s2)
        assertFalse(on2)
    }

    @Test
    fun theWindowsWhileTheStoppedTilesFinishAreNotJudged() {
        val start = Pacing(1, 960, false)
        // Tiles off, but tiled runs still in the workers: a blocked window (their waits) changes nothing, even a slow GPU (their contention).
        for (gpuSlow in listOf(false, true)) {
            val (p, s, on) = DetectTuning.adaptWithTiles(start, false, blocked = true, relaxed = false, gpuActive = true, gpuSlow = gpuSlow, mode = DetectMode.EXTENDED, baseEvery = 1, maxEvery = 1, lowSide = 640, fineSide = 960, tilesDraining = true)
            assertEquals(start, p)
            assertEquals(PaceStep.NONE, s)
            assertFalse(on)
        }
        // Drained: the same window is develop's again.
        val (dp, ds) = DetectTuning.adapt(start, true, false, false, false, DetectMode.EXTENDED, 1, 1, 640, 960)
        val (p, s, _) = DetectTuning.adaptWithTiles(start, false, blocked = true, relaxed = false, gpuActive = false, gpuSlow = false, mode = DetectMode.EXTENDED, baseEvery = 1, maxEvery = 1, lowSide = 640, fineSide = 960, tilesDraining = false)
        assertEquals(dp, p)
        assertEquals(ds, s)
    }

    @Test
    fun aSlowGpuAlsoEndsTheTilesFirst() {
        val start = Pacing(1, 960, false)
        val (p, s, on) = DetectTuning.adaptWithTiles(start, true, blocked = true, relaxed = false, gpuActive = true, gpuSlow = true, mode = DetectMode.EXTENDED, baseEvery = 1, maxEvery = 1, lowSide = 640, fineSide = 960)
        assertEquals(start, p)
        assertEquals(PaceStep.NONE, s)
        assertFalse(on)
        val (_, s2, _) = DetectTuning.adaptWithTiles(p, false, blocked = true, relaxed = false, gpuActive = true, gpuSlow = true, mode = DetectMode.EXTENDED, baseEvery = 1, maxEvery = 1, lowSide = 640, fineSide = 960)
        assertEquals(PaceStep.GPU_OFF, s2)
    }
}
