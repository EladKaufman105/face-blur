package com.elad.faceblur.edit

import com.elad.faceblur.analysis.Box
import com.elad.faceblur.analysis.DetectMode
import java.util.TreeMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** "Run detection again": the merge rules (the web's tests/choices.cjs checks the same ones). */
class RerunMergeTest {
    private val n = 120

    private fun path(first: Int, last: Int, cx: Float, cy: Float) =
        TreeMap<Int, Box>().apply { for (f in first..last) put(f, Box(cx, cy, 0.1f, 0.12f)) }

    private fun model(vararg autos: TreeMap<Int, Box>) = EditModel(
        LongArray(n) { it * 33_333L }, IntArray(0), FloatArray(n * 2), 16f / 9f, emptyMap(), 30f, autos.toList(),
    )

    private fun ids(m: EditModel) = m.tracks.map { it.id }

    @Test
    fun addKeepsEveryBlurAsItWasAndOnlyTakesFacesThatAreNotOneOfThem() {
        val m = model(path(0, 49, 0.2f, 0.3f), path(60, 79, 0.4f, 0.4f))
        val manualId = m.add(10, 0.7f, 0.3f, 0.1f, 0.12f)
        m.toggleOff(m.tracks[1].id)
        val before = m.tracks.map { it.id to (it.start to it.end) }
        // The same face again (a little moved), another face, the face of the turned-off blur, and one of the manual blur.
        val found = listOf(path(0, 49, 0.21f, 0.31f), path(0, 59, 0.9f, 0.1f), path(60, 79, 0.4f, 0.41f), path(10, 40, 0.7f, 0.3f))
        val r = m.rerun(found, RerunMode.ADD)
        assertEquals(1 to 0, r.added to r.removed)
        assertEquals(before, m.tracks.take(before.size).map { it.id to (it.start to it.end) })
        assertEquals(before.size + 1, m.tracks.size)
        assertTrue(m.track(manualId)!!.manual)
        assertTrue(m.tracks[1].off)
        assertFalse(m.tracks.last().manual)
        assertEquals(m.tracks.size, ids(m).toSet().size)
    }

    @Test
    fun replaceTakesOutTheAutomaticBlursNobodyTouchedAndKeepsTheRest() {
        val m = model(path(0, 49, 0.2f, 0.3f), path(0, 49, 0.5f, 0.7f), path(60, 79, 0.4f, 0.4f), path(5, 30, 0.85f, 0.85f), path(70, 100, 0.1f, 0.1f))
        val untouched = m.tracks[0].id
        val moved = m.tracks[1].id
        val scaled = m.tracks[2].id
        val off = m.tracks[3].id
        val trimmed = m.tracks[4].id
        val manual = m.add(10, 0.7f, 0.3f, 0.1f, 0.12f)
        m.beginGesture(); m.moveBy(moved, 20, 0.01f, 0f)
        m.beginGesture(); m.setScale(scaled, 1.4f)
        m.toggleOff(off)
        m.setEnd(trimmed, 90)
        val found = listOf(path(0, 49, 0.21f, 0.31f), path(0, 49, 0.5f, 0.71f), path(60, 79, 0.9f, 0.9f))
        val r2 = m.rerun(found, RerunMode.REPLACE)
        val added = r2.added
        val removed = r2.removed
        // Only the untouched one went; of the found faces, the one on the moved blur is not added twice.
        assertEquals(setOf(moved, scaled, off, trimmed, manual), m.tracks.map { it.id }.filter { it in setOf(moved, scaled, off, trimmed, manual) }.toSet())
        assertNull(m.track(untouched))
        assertEquals(1, removed)
        assertEquals(2, added)
        assertEquals(5 + 1 + 1, m.tracks.size)
    }

    @Test
    fun addAndReplaceAreOneUndoStepEach() {
        val m = model(path(0, 49, 0.2f, 0.3f))
        val base = m.tracks.size
        val depth = m.undoDepth
        m.rerun(listOf(path(0, 49, 0.8f, 0.8f), path(10, 30, 0.1f, 0.9f)), RerunMode.ADD)
        assertEquals(base + 2, m.tracks.size)
        assertEquals(depth + 1, m.undoDepth)
        assertTrue(m.undo())
        assertEquals(base, m.tracks.size)
        assertTrue(m.redo())
        m.rerun(listOf(path(0, 49, 0.2f, 0.3f)), RerunMode.REPLACE)
        assertEquals(1, m.tracks.size)
        assertTrue(m.undo())
        assertEquals(base + 2, m.tracks.size)
    }

    @Test
    fun nothingNewIsNoChangeAndNoUndoStep() {
        val m = model(path(0, 49, 0.2f, 0.3f))
        val depth = m.undoDepth
        val v = m.version
        val none = m.rerun(listOf(path(0, 49, 0.2f, 0.3f)), RerunMode.ADD)
        assertEquals(0, none.added + none.removed)
        assertEquals(depth, m.undoDepth)
        assertEquals(v, m.version)
    }

    @Test
    fun addNeverLeavesFewerBlursOnRandomRuns() {
        val r = Random(7)
        repeat(300) {
            fun any(k: Int) = List(k) { val a = r.nextInt(0, 80); path(a, a + r.nextInt(5, 40), r.nextFloat(), r.nextFloat()) }
            val m = model(*any(r.nextInt(0, 6)).toTypedArray())
            repeat(r.nextInt(0, 3)) { m.add(r.nextInt(0, 100), r.nextFloat(), r.nextFloat(), 0.1f, 0.12f) }
            val old = m.tracks.toList()
            val paths = old.map { it.id to it.path.toSortedMap().toMap() }
            m.rerun(any(r.nextInt(0, 6)), RerunMode.ADD)
            assertTrue(m.tracks.size >= old.size)
            old.forEachIndexed { k, t -> assertSame(t, m.tracks[k]) }
            // (An unedited blur may only gain frames: every frame it had is still there, the same box.)
            for ((id, was) in paths) for ((f, b) in was) assertSame(b, m.track(id)!!.path[f])
            val m2 = model(*any(3).toTypedArray())
            val manual = m2.add(5, 0.5f, 0.5f, 0.1f, 0.12f)
            m2.rerun(any(4), RerunMode.REPLACE)
            assertNotNull(m2.track(manual))
        }
    }

    @Test
    fun theProjectsDetectionNeverGetsWeakerByAnAdd() {
        val D = DetectMode.entries
        // Replace: the new run's own.
        for (a in D) for (b in D) assertEquals(b, RerunMerge.detectAfter(a, b, RerunMode.REPLACE))
        // Add: a notice that either run had stays (selfie over fast), else extended over normal.
        assertEquals(DetectMode.FAST, RerunMerge.detectAfter(DetectMode.FAST, DetectMode.NORMAL, RerunMode.ADD))
        assertEquals(DetectMode.FAST, RerunMerge.detectAfter(DetectMode.NORMAL, DetectMode.FAST, RerunMode.ADD))
        assertEquals(DetectMode.FAST, RerunMerge.detectAfter(DetectMode.FAST, DetectMode.EXTENDED, RerunMode.ADD))
        assertEquals(DetectMode.SELFIE, RerunMerge.detectAfter(DetectMode.FAST, DetectMode.SELFIE, RerunMode.ADD))
        assertEquals(DetectMode.SELFIE, RerunMerge.detectAfter(DetectMode.SELFIE, DetectMode.NORMAL, RerunMode.ADD))
        assertEquals(DetectMode.EXTENDED, RerunMerge.detectAfter(DetectMode.NORMAL, DetectMode.EXTENDED, RerunMode.ADD))
        assertEquals(DetectMode.EXTENDED, RerunMerge.detectAfter(DetectMode.EXTENDED, DetectMode.NORMAL, RerunMode.ADD))
        assertEquals(DetectMode.NORMAL, RerunMerge.detectAfter(DetectMode.NORMAL, DetectMode.NORMAL, RerunMode.ADD))
        for (a in D) for (b in D) {
            val r = RerunMerge.detectAfter(a, b, RerunMode.ADD)
            if (a == DetectMode.FAST || a == DetectMode.SELFIE || b == DetectMode.FAST || b == DetectMode.SELFIE) assertTrue("$a $b", r == DetectMode.FAST || r == DetectMode.SELFIE)
        }
        assertEquals(0.5f, RerunMerge.sensitivityAfter(0.5f, 0.2f, RerunMode.ADD))
        assertEquals(0.2f, RerunMerge.sensitivityAfter(0.5f, 0.2f, RerunMode.REPLACE))
    }

    @Test
    fun foundFacesMoveToThisModelsFramesWhenTheTimesDiffer() {
        val from = LongArray(100) { it * 33_333L }
        val to = LongArray(50) { it * 66_666L }
        val moved = RerunMerge.remap(path(20, 50, 0.3f, 0.3f), from, to)
        assertEquals(10, moved.firstKey())
        assertEquals(25, moved.lastKey())
        assertEquals(16, moved.size)
        // The same frames: the very same path.
        val p = path(1, 5, 0.1f, 0.1f)
        assertSame(p, RerunMerge.remap(p, from, from.copyOf()))
    }

    @Test
    fun aFoundFaceLongerThanAnUneditedBlurComesInAsANewBlurForTheMissingFramesAndNothingIsMoved() {
        val m = model(path(0, 10, 0.3f, 0.3f))
        val id = m.tracks[0].id
        val depth = m.undoDepth
        val r = m.rerun(listOf(path(0, 109, 0.3f, 0.3f)), RerunMode.ADD)
        assertEquals(1, r.added)
        assertEquals(2, m.tracks.size)
        assertEquals(10, m.track(id)!!.end)
        assertEquals(11, m.tracks[1].start)
        assertEquals(109, m.tracks[1].end)
        assertEquals((0..109).toSet(), frames(m))
        assertEquals(depth + 1, m.undoDepth)
        assertTrue(m.undo())
        assertEquals(1, m.tracks.size)
    }

    private fun driftPath(first: Int, last: Int, driftFrom: Int, driftTo: Int) = TreeMap<Int, Box>().apply {
        for (f in first..last) put(f, if (f in driftFrom..driftTo) Box(0.8f, 0.8f, 0.1f, 0.12f) else Box(0.3f, 0.3f, 0.1f, 0.12f))
    }

    private fun drifted(from: Int, to: Int): EditModel {
        val m = model(driftPath(0, 99, from, to))
        m.rerun(listOf(path(0, 99, 0.3f, 0.3f)), RerunMode.ADD)
        return m
    }

    /** Frames of the found face (0-99 at 0.3, 0.3) that a blur really has on the face. */
    private fun onFace(m: EditModel): Set<Int> = m.tracks.flatMap { t -> m.shownBoxes(t).filter { (_, b) -> kotlin.math.abs(b.cx - 0.3f) < 0.05f }.keys }.toSet()

    @Test
    fun aBlurThatDriftedOffTheFaceDoesNotCoverTheFramesItDriftedOn() {
        // Fewer than half the frames, more than half, and in the middle.
        for ((from, to) in listOf(70 to 99, 30 to 99, 30 to 60)) {
            val m = drifted(from, to)
            assertEquals("$from-$to", (0..99).toSet(), onFace(m))
        }
    }

    @Test
    fun theNewBlurIsOffOnlyWhenTheNearestMatchingBlurIs() {
        // A blur split in 0-30 (off) and 31-60 (on); the face found on 0-109: frames 61-109 are next to the one that is on.
        val m = model(path(0, 60, 0.3f, 0.3f))
        val first = m.tracks[0].id
        val second = m.split(first, 31)!!
        m.toggleOff(first)
        m.rerun(listOf(path(0, 109, 0.3f, 0.3f)), RerunMode.ADD)
        assertEquals(3, m.tracks.size)
        assertTrue(m.track(first)!!.off)
        assertFalse(m.track(second)!!.off)
        assertEquals(61, m.tracks[2].start)
        assertFalse(m.tracks[2].off)
    }

    private fun frames(m: EditModel): Set<Int> = m.renderTracks().flatMap { it.keys }.toSet()

    @Test
    fun anEditedBlurIsNeverTouchedAndTheFoundFramesItMissesComeInAsANewBlur() {
        // A blur on 0-10, nudged on one frame; the face is found on 0-109.
        val m = model(path(0, 10, 0.3f, 0.3f))
        val id = m.tracks[0].id
        m.beginGesture(); m.moveBy(id, 5, 0.001f, 0f)
        val r = m.rerun(listOf(path(0, 109, 0.3f, 0.3f)), RerunMode.ADD)
        assertEquals(1, r.added)
        assertEquals(10, m.track(id)!!.end)
        assertEquals(11, m.tracks[1].start)
        assertFalse(m.tracks[1].manual)
        assertEquals((0..109).toSet(), frames(m))
        // A blur on 0-60 split at 30; the face is found on 0-109.
        val m2 = model(path(0, 60, 0.3f, 0.3f))
        m2.split(m2.tracks[0].id, 30)
        m2.rerun(listOf(path(0, 109, 0.3f, 0.3f)), RerunMode.ADD)
        assertEquals(3, m2.tracks.size)
        assertEquals((0..109).toSet(), frames(m2))
        assertEquals(29, m2.tracks[0].end)
        // In the middle of an edited blur: both ends.
        val m3 = model(path(40, 60, 0.3f, 0.3f))
        m3.setScale(m3.tracks[0].id, 1.2f)
        m3.rerun(listOf(path(0, 109, 0.3f, 0.3f)), RerunMode.ADD)
        assertEquals(3, m3.tracks.size)
        assertEquals((0..109).toSet(), frames(m3))
    }

    @Test
    fun theNewBlurIsTurnedOffWhenTheOnlyMatchingBlurIs() {
        val m = model(path(0, 10, 0.3f, 0.3f))
        val id = m.tracks[0].id
        m.toggleOff(id)
        m.rerun(listOf(path(0, 109, 0.3f, 0.3f)), RerunMode.ADD)
        assertEquals(2, m.tracks.size)
        assertTrue(m.tracks[1].off)
        assertEquals(11, m.tracks[1].start)
        assertTrue(m.renderTracks().isEmpty())
    }

    @Test
    fun addLeavesNoFoundFrameWithoutABlurOnTheFaceUnlessTheNearestMatchingBlurIsOff() {
        val r = Random(11)
        repeat(400) {
            val a = r.nextInt(0, 40)
            val last = a + r.nextInt(3, 60)
            val d0 = r.nextInt(a, last + 1)
            val m = model(driftPath(a, last, d0, d0 + r.nextInt(0, 40)))
            val off = r.nextInt(4) == 0
            when (r.nextInt(3)) { 0 -> m.setScale(m.tracks[0].id, 1.3f); 1 -> m.split(m.tracks[0].id, m.tracks[0].start + 1); else -> {} }
            if (off) m.toggleOff(m.tracks[0].id)
            val f = r.nextInt(0, 30)
            val found = path(f, f + r.nextInt(5, 80), 0.3f, 0.3f)
            m.rerun(listOf(found), RerunMode.ADD)
            val face = Box(0.3f, 0.3f, 0.1f, 0.12f)
            val on = m.tracks.filter { !it.off }.flatMap { t -> m.shownBoxes(t).filter { (_, b) -> com.elad.faceblur.analysis.Geometry.iou(b, face) > 0.3f }.keys }.toSet()
            if (!off) assertTrue("$a $last $d0 $f", found.keys.all { it in on })
        }
    }

    private val faceBox = Box(0.5f, 0.5f, 0.2f, 0.2f)
    private val farBox = Box(0.1f, 0.1f, 0.05f, 0.05f)
    private fun boxes(a: Int, b: Int, box: (Int) -> Box) = TreeMap<Int, Box>().apply { for (f in a..b) put(f, box(f)) }
    private fun runs(p: RerunMerge.Plan) = p.add.mapIndexed { i, r -> Triple(r.firstKey(), r.lastKey(), i in p.addOff) }

    @Test
    fun anOnBlurThatDriftedOffTheFaceIsNotCoveredByAnOffBlursBox() {
        // ON blur 0-19 on the face until 11, drifted 12-19; an OFF blur 12-19 is on the face. Found 0-19: 12-19 come in ON.
        val m = RerunMerge.Existing(1, false, boxes(0, 19) { if (it < 12) faceBox else farBox }, false)
        val k = RerunMerge.Existing(2, true, boxes(12, 19) { faceBox }, true)
        val p = RerunMerge.plan(listOf(m, k), listOf(boxes(0, 19) { faceBox }), RerunMode.ADD)
        assertEquals(listOf(Triple(12, 19, false)), runs(p))
    }

    @Test
    fun theOnOffStateIsDecidedPerFrameByTheNearestMatchingBlur() {
        // OFF blur 0-3 (drifted 2-3), ON blur 100-150; found 0-150: the frames nearer the ON blur come in ON.
        val k = RerunMerge.Existing(1, true, boxes(0, 3) { if (it < 2) faceBox else farBox }, true)
        val m = RerunMerge.Existing(2, false, boxes(100, 150) { faceBox }, false)
        val p = RerunMerge.plan(listOf(k, m), listOf(boxes(0, 150) { faceBox }), RerunMode.ADD)
        assertEquals(listOf(Triple(2, 51, true), Triple(52, 99, false)), runs(p))
    }

    @Test
    fun addCoversEveryFoundFrameWithSeveralMixedDriftingBlurs() {
        val r = Random(5)
        repeat(600) { round ->
            val ex = List(r.nextInt(2, 5)) { i ->
                val a = r.nextInt(0, 120)
                val b = a + r.nextInt(2, 50)
                val d0 = r.nextInt(a, b + 3)
                val d1 = d0 + r.nextInt(0, 30)
                RerunMerge.Existing(i, r.nextBoolean(), boxes(a, b) { if (it in d0..d1) farBox else faceBox }, r.nextInt(3) == 0)
            }
            val fa = r.nextInt(0, 100)
            val found = boxes(fa, fa + r.nextInt(5, 120)) { faceBox }
            val same = ex.filter { com.elad.faceblur.analysis.DetectTuning.sameFace(it.shown, found) }
            if (same.isEmpty()) return@repeat
            val p = RerunMerge.plan(ex, listOf(found), RerunMode.ADD)
            fun over(m: RerunMerge.Existing, k: Int) = m.shown[k]?.let { com.elad.faceblur.analysis.Geometry.iou(it, faceBox) > com.elad.faceblur.analysis.DetectTuning.SAME_FACE_IOU } == true
            for (k in found.keys) {
                fun gap(m: RerunMerge.Existing) = if (m.shown.lastKey() < k) k - m.shown.lastKey() else if (m.shown.firstKey() > k) m.shown.firstKey() - k else 0
                val best = same.minOf { gap(it) }
                val nearestOff = same.filter { gap(it) == best }.all { it.off }
                val inAddedOn = p.add.withIndex().any { (i, a) -> k in a && i !in p.addOff }
                val inAddedOff = p.add.withIndex().any { (i, a) -> k in a && i in p.addOff }
                val ok = same.any { !it.off && over(it, k) } || inAddedOn ||
                    (nearestOff && (same.any { it.off && over(it, k) } || inAddedOff))
                assertTrue("round $round frame $k", ok)
            }
        }
    }

    @Test
    fun aBlurMovedByHandAndFollowedAgainStaysEditedSoReplaceKeepsIt() {
        val m = model(path(0, 49, 0.2f, 0.3f), path(0, 49, 0.6f, 0.6f))
        val a = m.tracks[0].id
        val b = m.tracks[1].id
        assertFalse(RerunMerge.isEdited(m.tracks[0]))
        m.moveBy(a, 10, 0.02f, 0f)
        m.applyTracking(a, path(5, 40, 0.25f, 0.3f), fresh = false)
        assertTrue(m.track(a)!!.keys.isEmpty())
        assertTrue(RerunMerge.isEdited(m.track(a)!!))
        m.rerun(listOf(path(0, 49, 0.9f, 0.9f)), RerunMode.REPLACE)
        assertNotNull(m.track(a))
        assertNull(m.track(b))
        // Split and start/end count too.
        val m2 = model(path(0, 49, 0.2f, 0.3f), path(0, 49, 0.6f, 0.6f))
        val c = m2.tracks[0].id
        m2.setEnd(c, 30)
        assertTrue(RerunMerge.isEdited(m2.track(c)!!))
    }

    @Test
    fun undoingARerunPutsTheDetectionBack() {
        val m = model(path(0, 49, 0.2f, 0.3f))
        val fast = RerunMerge.Detection(DetectMode.FAST, 0f)
        m.detection = RerunMerge.Detection(DetectMode.NORMAL, 0.2f)
        m.rerun(listOf(path(0, 49, 0.8f, 0.8f)), RerunMode.REPLACE, fast)
        assertEquals(DetectMode.FAST, m.detection!!.mode)
        assertTrue(m.undo())
        assertEquals(DetectMode.NORMAL, m.detection!!.mode)
        assertEquals(0.2f, m.detection!!.sensitivity)
        assertTrue(m.redo())
        assertEquals(DetectMode.FAST, m.detection!!.mode)
    }

    @Test
    fun theRememberedChoiceIdsAreTheRegistrys() {
        assertEquals(RerunMode.ADD, RerunMode.of("add"))
        assertEquals(RerunMode.REPLACE, RerunMode.of("replace"))
        assertNull(RerunMode.of(null))
        assertNull(RerunMode.of("nope"))
        assertEquals("rerun.merge", RerunMerge.CHOICE_KEY)
    }

    // The sequence of EditorController.rerunDetection.
    private fun ctrlRerun(m: EditModel, cur: RerunMerge.Detection, faces: List<TreeMap<Int, Box>>, det: DetectMode, merge: RerunMode): RerunMerge.Detection {
        val after = RerunMerge.Detection(RerunMerge.detectAfter(cur.mode, det, merge), RerunMerge.sensitivityAfter(cur.sensitivity, 0f, merge))
        m.detection = RerunMerge.Detection(cur.mode, cur.sensitivity)
        m.rerun(faces, merge, after)
        return after
    }

    @Test
    fun anAddThatChangedNothingKeepsItsFlagsThroughUndoOfAnEarlierStep() {
        val m = model(path(0, 49, 0.2f, 0.3f))
        var d = RerunMerge.Detection(DetectMode.NORMAL, 0f)
        d = ctrlRerun(m, d, listOf(path(0, 49, 0.2f, 0.3f), path(0, 49, 0.8f, 0.8f)), DetectMode.EXTENDED, RerunMode.ADD)
        m.toggleOff(m.tracks[1].id)
        d = ctrlRerun(m, d, listOf(path(0, 49, 0.8f, 0.8f)), DetectMode.FAST, RerunMode.ADD)
        assertEquals(DetectMode.FAST, m.detection!!.mode)
        assertTrue(m.undo())
        assertEquals(DetectMode.FAST, m.detection!!.mode)
        assertTrue(m.redo())
        assertEquals(DetectMode.FAST, m.detection!!.mode)
    }

    @Test
    fun anAddThatChangedNothingKeepsItsFlagsThroughRedo() {
        val m = model(path(0, 49, 0.2f, 0.3f))
        var d = RerunMerge.Detection(DetectMode.NORMAL, 0f)
        d = ctrlRerun(m, d, listOf(path(0, 49, 0.8f, 0.8f)), DetectMode.EXTENDED, RerunMode.ADD)
        assertTrue(m.undo())
        d = m.detection!!
        d = ctrlRerun(m, d, listOf(path(0, 49, 0.2f, 0.3f)), DetectMode.SELFIE, RerunMode.ADD)
        assertEquals(DetectMode.SELFIE, m.detection!!.mode)
        assertTrue(m.redo())
        assertEquals(DetectMode.SELFIE, m.detection!!.mode)
    }
}
