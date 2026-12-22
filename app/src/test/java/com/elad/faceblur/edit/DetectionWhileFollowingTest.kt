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
import java.time.Duration
import java.util.TreeMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A detection asked for while a blur is being followed waits for the following: the followed blur comes through whole, whatever
 * asked (a template, the pack's arrival). And a run waits for every earlier one, also stopped ones.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DetectionWhileFollowingTest {
    private val before = LongArray(30) { it * 33_333L }

    private fun analysis(times: LongArray, tracks: Int) = AnalysisResult(
        times, IntArray(0), FloatArray(times.size * 2), emptyMap(),
        List(tracks) { TreeMap<Int, Box>().apply { for (f in times.indices) put(f, Box(0.2f + 0.3f * it, 0.8f, 0.1f, 0.1f)) } },
        1080, 1920, 0, 30f, null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var passes = 0
    private val gate = CompletableDeferred<Unit>()

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

    private fun controller(searched: Boolean, after: LongArray = before): EditorController {
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 1_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis(before, 0), 0, subtitlesOnly = !searched)
        val c = EditorController(session, scope, ApplicationProvider.getApplicationContext())
        c.packReadyOverride = true
        c.analyzeOverride = { passes++; analysis(after, 1) }
        return c
    }

    /** A blur placed by hand, and its following: frames 5 to 20 once [gate] opens. */
    private fun follow(c: EditorController): Int {
        val id = c.model.add(5, 0.3f, 0.3f, 0.1f, 0.1f)
        c.trackingProgress = 0f
        c.trackJob = scope.launch {
            try {
                gate.await()
                val path = TreeMap<Int, Box>()
                for (f in 5..20) path[f] = Box(0.3f + f * 0.01f, 0.3f, 0.1f, 0.1f)
                c.model.applyTracking(id, path, fresh = true, undoable = false)
            } finally {
                c.trackingProgress = null
            }
        }
        return id
    }

    private fun waitsFor(c: EditorController) {
        idle()
        assertEquals("the pass ran beside the following", 0, passes)
        assertNotNull("the following was dropped", c.trackingProgress)
        assertEquals("not said to be preparing", 0f, c.findFacesProgress)
        assertTrue(c.session.blurWanted)
    }

    private fun wholeAfter(c: EditorController, after: LongArray) {
        gate.complete(Unit)
        idle()
        assertEquals(1, passes)
        assertNull(c.findFacesProgress)
        assertFalse(c.session.subtitlesOnly)
        val t = c.model.tracks.single { it.manual }
        assertTrue("starts at ${after[t.start]}", Math.abs(after[t.start] - before[5]) <= 34_000L)
        assertTrue("ends at ${after[t.end]}", Math.abs(after[t.end] - before[20]) <= 34_000L)
        for (f in t.start..t.end) assertNotNull("frame $f bare", c.model.boxAt(t, f))
        val last = c.model.boxAt(t, t.end)!!
        assertEquals("the followed path is gone", 0.5f, last.cx, 0.02f)
    }

    private val others = listOf(before, LongArray(60) { it * 16_666L }, LongArray(15) { it * 66_666L })

    @Test
    fun aTemplateDuringAFollowing() {
        for (after in others) {
            val g = DetectionWhileFollowingTest()
            val c = g.controller(searched = false, after = after)
            g.follow(c)
            assertNull(c.detectWith(DetectMode.NORMAL, 0f))
            g.waitsFor(c)
            g.wholeAfter(c, after)
        }
    }

    @Test
    fun thePackArrivingDuringAFollowing() {
        val c = controller(searched = false)
        c.packReadyOverride = false
        c.findFaces()
        assertNotNull(c.awaitingPack)
        follow(c)
        c.packReadyOverride = true
        c.packArrived()
        waitsFor(c)
        wholeAfter(c, before)
    }

    @Test
    fun aRerunWaitsToo() {
        val c = controller(searched = true)
        follow(c)
        c.detectWith(DetectMode.EXTENDED, 0f)
        waitsFor(c)
        gate.complete(Unit)
        idle()
        assertEquals(1, passes)
        val t = c.model.tracks.single { it.manual }
        assertEquals(5, t.start)
        assertEquals(20, t.end)
    }

    @Test
    fun cancellingTheWaitingDetectionLeavesTheFollowingGoing() {
        val c = controller(searched = false)
        follow(c)
        c.findFaces()
        idle()
        c.cancelFindFaces()
        idle()
        assertNotNull(c.trackingProgress)
        assertTrue(c.trackJob!!.isActive)
        gate.complete(Unit)
        idle()
        assertEquals(0, passes)
        assertEquals(20, c.model.tracks.single().end)
    }

    @Test
    fun closingEndsBoth() {
        val c = controller(searched = false)
        follow(c)
        c.findFaces()
        idle()
        c.cancelFindFaces()
        c.markClosed()
        c.cancelTracking()
        gate.complete(Unit)
        idle()
        assertEquals(0, passes)
        assertTrue(c.trackJob!!.isCancelled)
        assertNull(c.findFacesProgress)
    }

    @Test
    fun theLastRunWaitsForEveryStoppedOne() {
        val c = controller(searched = false)
        c.analyzeOverride = {
            // The first pass takes its time to stop.
            if (++passes == 1) withContext(NonCancellable) { gate.await() }
            analysis(before, 1)
        }
        c.findFaces(); idle()
        assertEquals(1, passes)
        c.cancelFindFaces()
        c.findFaces(); idle()
        c.cancelFindFaces()
        c.findFaces(); idle()
        assertEquals("a run started beside one that had not wound down", 1, passes)
        c.cancelFindFaces(); idle()
        var free = false
        scope.launch { c.awaitDetection(); free = true }
        idle()
        assertFalse("what waits for the detection went on while a stopped one still runs", free)
        c.findFaces(); idle()
        assertEquals(1, passes)
        gate.complete(Unit); idle()
        assertEquals(2, passes)
        assertTrue(free)
    }
}
