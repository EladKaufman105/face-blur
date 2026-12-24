package com.elad.faceblur.edit

import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box
import com.elad.faceblur.analysis.DetectMode
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.project.projectFields
import java.time.Duration
import java.util.TreeMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Which detection ran goes with the faces through undo and redo (a fast or selfie run never comes back without its notice). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DetectionHistoryTest {
    private fun analysis(tracks: Int) = AnalysisResult(
        LongArray(30) { it * 33_333L }, IntArray(0), FloatArray(60), emptyMap(),
        List(tracks) { TreeMap<Int, Box>().apply { for (f in 0 until 30) put(f, Box(0.2f + 0.3f * it, 0.4f, 0.1f, 0.1f)) } },
        1080, 1920, 0, 30f, null,
    )

    private val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 1_000, 8_000_000, false, 30f, null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun unsearched(): Pair<EditSession, EditorController> {
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis(0), 0, subtitlesOnly = true)
        return session to EditorController(session, scope, ApplicationProvider.getApplicationContext())
    }

    /** What the detection's arrival does: the person's choice, then the faces with what ran. */
    private fun detected(s: EditSession, c: EditorController, mode: DetectMode) {
        c.chooseDetection(mode, 0f)
        s.adoptDetection(analysis(2), RerunMerge.Detection(mode, 0f))
    }

    @Test
    fun aFastRunsFacesComeBackByRedoWithTheirNoticeAfterAnotherChoice() {
        val (s, c) = unsearched()
        detected(s, c, DetectMode.FAST)
        c.undo()
        assertTrue(s.subtitlesOnly)
        c.chooseDetection(DetectMode.NORMAL, 0f)
        assertFalse(s.settings.fast)
        c.redo()
        assertFalse(s.subtitlesOnly)
        assertTrue("fast faces came back as a normal run", s.settings.fast)
        assertTrue(c.blurFacts().lowConfidence)
    }

    @Test
    fun theSameForASelfieRun() {
        val (s, c) = unsearched()
        detected(s, c, DetectMode.SELFIE)
        c.undo()
        c.chooseDetection(DetectMode.EXTENDED, 0f)
        c.redo()
        assertTrue(s.settings.selfie)
        assertTrue(c.blurFacts().lowConfidence)
    }

    @Test
    fun aSecondFirstDetectionIsNotOverwrittenByAnOlderOnesChoice() {
        val (s, c) = unsearched()
        detected(s, c, DetectMode.NORMAL)
        // Run again, as the editor does it: the model is told what was before, then merges.
        s.model.detection = RerunMerge.Detection(DetectMode.NORMAL, 0f)
        s.model.rerun(s.model.tracks.map { it.path }, RerunMode.REPLACE, RerunMerge.Detection(DetectMode.EXTENDED, 0f))
        c.undo()
        c.undo()
        assertTrue(s.subtitlesOnly)
        detected(s, c, DetectMode.FAST)
        c.toggleBlurOff(s.model.tracks.first().id)
        c.undo()
        assertFalse(s.subtitlesOnly)
        assertTrue(s.settings.fast)
        assertFalse(s.settings.sensitive)
        assertTrue(c.blurFacts().lowConfidence)
    }

    /** One face with a hole of half a second: seen on frames 0..29 and 45..74. */
    private fun holed() = AnalysisResult(
        LongArray(90) { it * 33_333L }, IntArray(0), FloatArray(180), emptyMap(),
        listOf(0, 45).map { from -> TreeMap<Int, Box>().apply { for (f in from until from + 30) put(f, Box(0.5f, 0.4f, 0.2f, 0.15f)) } },
        1080, 1920, 0, 30f, null,
    )

    @Test
    fun theHolesNoticeIsGoneThroughAndComesBackWithANewDetection() {
        val (s, c) = unsearched()
        s.adoptDetection(holed(), RerunMerge.Detection(DetectMode.NORMAL, 0f))
        assertEquals(1, c.blurFacts().holes)
        c.nextHole()
        assertEquals(30, c.frame)
        assertEquals(0, c.blurFacts().holes)
        s.adoptDetection(holed(), RerunMerge.Detection(DetectMode.NORMAL, 0f))
        assertTrue(s.seenHoles.isEmpty())
        assertEquals(1, c.blurFacts().holes)
    }

    /** Faces seen on [spans] (first frame, frames, x): as the shared "visit" vectors. */
    private fun spans(spans: List<Triple<Int, Int, Float>>) = AnalysisResult(
        LongArray(140) { it * 33_333L }, IntArray(0), FloatArray(280), emptyMap(),
        spans.map { (from, n, x) -> TreeMap<Int, Box>().apply { for (f in from until from + n) put(f, Box(x, 0.4f, 0.2f, 0.15f)) } },
        1080, 1920, 0, 30f, null,
    )

    /**
     * Several holes in one place: "check" marks only what it shows. The one shown fixed, the other is said, now and after the
     * project is reopened.
     */
    @Test
    fun theOtherHoleOfAPlaceIsSaidAfterAFixAlsoAfterReopening() {
        class Case(val faces: List<Triple<Int, Int, Float>>, val x: Float, val other: Int)
        val cases = listOf(
            // Two people at opposite sides, lost 3 frames apart.
            Case(listOf(Triple(0, 30, 0.2f), Triple(0, 33, 0.8f), Triple(60, 30, 0.2f), Triple(110, 30, 0.8f)), 0.2f, 33),
            // The same person lost twice within a second.
            Case(listOf(Triple(0, 30, 0.5f), Triple(40, 15, 0.5f), Triple(100, 30, 0.5f)), 0.5f, 55),
            // Two people lost on the same frame: shown together, and said again when one is fixed.
            Case(listOf(Triple(0, 30, 0.2f), Triple(0, 30, 0.8f), Triple(60, 30, 0.2f), Triple(110, 30, 0.8f)), 0.2f, 30),
        )
        for (case in cases) {
            val (s, c) = unsearched()
            s.adoptDetection(spans(case.faces), RerunMerge.Detection(DetectMode.NORMAL, 0f))
            assertEquals(1, c.blurFacts().holes)
            c.nextHole()
            assertEquals(30, c.frame)
            assertEquals("not shown yet, still said", if (case.other == 30) 0 else 1, c.blurFacts().holes)
            val kept = c.projectFields(com.elad.faceblur.subs.SubtitleStyle())
            /** A blur by hand over the hole shown. */
            fun fix(s: EditSession, c: EditorController) {
                val id = s.model.add(28, case.x, 0.4f, 0.2f, 0.15f)
                c.select(id)
                c.seek(if (case.other == 55) 41 else 58)
                c.endHere()
            }
            fix(s, c)
            assertEquals("said after the fix", 1, c.blurFacts().holes)
            c.nextHole()
            assertEquals(case.other, c.frame)
            assertEquals(0, c.blurFacts().holes)

            // Reopened: what was seen as saved before the fix, the fix in the blurs.
            val (s2, c2) = unsearched()
            s2.adoptDetection(spans(case.faces), RerunMerge.Detection(DetectMode.NORMAL, 0f))
            fix(s2, c2)
            s2.seenHoles = com.elad.faceblur.project.seenHolesOf(org.json.JSONObject(kept.toString()))
            assertEquals("said after reopening", 1, c2.blurFacts().holes)
            // Closed: a fix of one brings back nothing.
            val (s3, c3) = unsearched()
            s3.adoptDetection(spans(case.faces), RerunMerge.Detection(DetectMode.NORMAL, 0f))
            c3.closeCheck()
            assertEquals(0, c3.blurFacts().holes)
            fix(s3, c3)
            assertEquals("closed stays closed", 0, c3.blurFacts().holes)
        }
    }

    @Test
    fun closingTheNoticeClosesOnlyThePlacesItWasAbout() {
        val (s, c) = unsearched()
        // Two people lost 3 frames apart: one place, two keys.
        s.adoptDetection(spans(listOf(Triple(0, 30, 0.2f), Triple(0, 33, 0.8f), Triple(60, 30, 0.2f), Triple(110, 30, 0.8f))), RerunMerge.Detection(DetectMode.NORMAL, 0f))
        val shown = c.blurFacts().places
        assertEquals(2, shown.size)
        // The notice on screen was not about places (the lighter detection's): no place is closed by it.
        c.closeCheck(emptyList())
        assertEquals(1, c.blurFacts().holes)
        c.closeCheck(shown.take(1))
        assertEquals("the place not said stays", shown.drop(1), c.blurFacts().places)
        c.closeCheck(c.blurFacts().places)
        assertEquals(0, c.blurFacts().holes)
    }

    @Test
    fun aDetectionNotOnDiskYetIsSaidSo() {
        val (s, _) = unsearched()
        assertTrue(s.analysisOnDisk)
        s.adoptDetection(analysis(1))
        assertFalse(s.analysisOnDisk)
    }

    @Test
    fun stoppingSubtitlesThatWaitForTheDetectionLeavesNothingRunning() {
        val (_, c) = unsearched()
        c.lowMemoryOverride = true
        c.findFacesProgress = 0.3f
        c.generateSubtitles("/no/model", "he")
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(c.subsBusy)
        c.cancelSubtitles()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(c.subsProgress)
        var idle = false
        scope.launch { c.awaitIdle(); idle = true }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertTrue("awaitIdle still waits", idle)
    }

    @Test
    fun stoppedBeforeTheWaitEvenStartedToo() {
        val (_, c) = unsearched()
        c.lowMemoryOverride = true
        c.findFacesProgress = 0.3f
        c.generateSubtitles("/no/model", "he")
        c.cancelSubtitles()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(c.subsProgress)
    }

    @Test
    fun aBlurMovedToOtherFramesKeepsWhoseItIs() {
        val times = LongArray(30) { it * 33_333L }
        val other = LongArray(15) { it * 66_666L }
        val t = EditTrack(7, true, TreeMap<Int, Box>().apply { put(10, Box(0.5f, 0.5f, 0.2f, 0.2f)); put(12, Box(0.5f, 0.5f, 0.2f, 0.2f)) }, 10, 12)
        t.person = 3
        t.edited = true
        t.off = true
        val to = EditModel.remapTrack(t, times, other, 7)
        assertEquals(3, to.person)
        assertTrue(to.edited)
        assertTrue(to.manual)
        assertTrue(to.off)
    }
}
