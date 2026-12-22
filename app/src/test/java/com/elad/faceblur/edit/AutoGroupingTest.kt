package com.elad.faceblur.edit

import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.models.Net
import com.elad.faceblur.models.NetworkPolicy
import com.elad.faceblur.models.NetworkRule
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.project.projectFields
import java.util.TreeMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Grouping faces into people by itself: when it runs, and what it never does. The face comparison is stood in for. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AutoGroupingTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 3_000, 8_000_000, false, 30f, null)

    /** Three blurs one after the other. */
    private fun analysis() = AnalysisResult(
        LongArray(90) { it * 33_333L }, IntArray(0), FloatArray(180), emptyMap(),
        List(3) { k -> TreeMap<Int, Box>().apply { for (f in 30 * k until 30 * k + 30) put(f, Box(0.3f, 0.4f, 0.1f, 0.1f)) } },
        1080, 1920, 0, 30f, null,
    )

    private var runs = 0

    private fun editor(groups: suspend () -> List<List<Int>> = { listOf(listOf(1, 2, 3)) }): EditorController {
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis(), 0)
        val c = EditorController(session, scope, ApplicationProvider.getApplicationContext())
        c.identityOverride = true
        c.groupOverride = { runs++; groups() }
        // As after a detection ended.
        c.groupPending = true
        return c
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @After fun end() {
        scope.cancel()
        idle()
    }

    @Test
    fun itGroupsByItselfOnceAndAnUndoneGroupingStaysUndone() {
        val c = editor()
        c.groupByItself()
        idle()
        assertEquals(1, c.model.people().size)
        assertEquals("פנים אוחדו לאנשים. אפשר לבטל.", c.notice)
        assertNull(c.peopleProgress)
        c.undo()
        assertEquals(3, c.model.people().size)
        c.groupByItself()
        c.redo()
        c.undo()
        c.groupByItself()
        idle()
        assertEquals(1, runs)
        assertEquals(3, c.model.people().size)
    }

    @Test
    fun itWaitsWhileThereAreRedoSteps() {
        val c = editor()
        c.model.toggleOff(3)
        c.undo()
        assertTrue(c.model.canRedo)
        c.groupByItself()
        idle()
        assertEquals(0, runs)
    }

    @Test
    fun aRedoThatAppearsWhileItRunsDropsTheResult() {
        val gate = CompletableDeferred<List<List<Int>>>()
        val c = editor { gate.await() }
        c.model.toggleOff(3)
        c.groupByItself()
        idle()
        c.undo()
        gate.complete(listOf(listOf(1, 2, 3)))
        idle()
        assertEquals(3, c.model.people().size)
        assertTrue(c.model.canRedo)
        assertTrue(c.model.compared.isEmpty())
    }

    @Test
    fun aBlurTurnedOffIsNeverPutWithABlurredOne() {
        val c = editor()
        c.model.toggleOff(2)
        c.groupByItself()
        idle()
        val people = c.model.people()
        assertTrue(people.all { it.allOn || it.allOff })
        assertEquals(2, people.size)
    }

    @Test
    fun cancelLeavesThemBlurredAndUngroupedForGood() {
        val gate = CompletableDeferred<List<List<Int>>>()
        val c = editor { gate.await() }
        c.groupByItself()
        idle()
        c.cancelGroupFaces()
        idle()
        assertEquals(3, c.model.people().size)
        assertEquals(3, c.model.blursOn)
        assertNull(c.peopleProgress)
        c.groupByItself()
        idle()
        assertEquals(1, runs)
    }

    @Test
    fun anExportEndsItWithoutCountingItAsTried() {
        val gate = CompletableDeferred<List<List<Int>>>()
        val c = editor { gate.await() }
        c.groupByItself()
        idle()
        c.endGroupingForNow()
        idle()
        assertNull(c.peopleProgress)
        assertTrue(c.model.compared.isEmpty())
        gate.complete(listOf(listOf(1, 2, 3)))
        idle()
        assertEquals(3, c.model.people().size)
    }

    @Test
    fun neverWhileATemplateRunsOrADetectionDoesOrWhenOff() {
        val c = editor()
        c.templateRunning = true
        c.groupByItself()
        c.templateRunning = false
        c.findFacesProgress = 0.5f
        c.groupByItself()
        c.findFacesProgress = null
        c.identityOverride = false
        c.groupByItself()
        idle()
        assertEquals(0, runs)
        assertFalse(c.peopleProgress != null)
    }

    /** Another detection ends and the run by itself looks at everything again. */
    private fun EditorController.again() {
        groupPending = true
        groupByItself()
        idle()
    }

    private fun EditorController.allIds() = listOf(model.tracks.map { it.id })

    private fun EditorController.together(a: Int, b: Int) =
        model.track(a)!!.person >= 0 && model.track(a)!!.person == model.track(b)!!.person

    /** No two of the three first blurs share a person. */
    private fun EditorController.apartStill() = listOf(1 to 2, 1 to 3, 2 to 3).none { (a, b) -> together(a, b) }

    @Test
    fun anUndoneGroupingStaysUndoneAfterASplit() {
        var groups = listOf(listOf(1, 2, 3))
        val c = editor { groups }
        c.groupByItself()
        idle()
        c.undo()
        val half = c.model.split(1, 15)!!
        groups = c.allIds()
        c.again()
        assertTrue(c.apartStill())
        assertFalse(c.together(half, 2) && c.together(half, 3))
        assertFalse(c.together(1, half))
        assertTrue(listOf(2, 3).none { c.together(half, it) })
    }

    @Test
    fun aCancelledGroupingStaysSoAfterASplitAndIsSavedAtOnce() {
        val gate = CompletableDeferred<List<List<Int>>>()
        var first = true
        lateinit var c: EditorController
        c = editor { if (first) gate.await() else c.allIds() }
        var saved = 0
        c.onCompared = { saved++ }
        c.groupByItself()
        idle()
        c.cancelGroupFaces()
        idle()
        assertEquals(1, saved)
        first = false
        val half = c.model.split(2, 45)!!
        c.again()
        assertTrue(c.apartStill())
        assertTrue(listOf(1, 2, 3).none { c.together(half, it) })
    }

    private fun newFace(c: EditorController) {
        // A face found by running detection again, away from the others.
        c.model.rerun(listOf(TreeMap<Int, Box>().apply { for (f in 0 until 20) put(f, Box(0.8f, 0.8f, 0.1f, 0.1f)) }), RerunMode.ADD)
    }

    @Test
    fun anUndoneGroupingStaysUndoneAfterAnAddAlsoOnceReopened() {
        var groups = listOf(listOf(1, 2, 3))
        val c = editor { groups }
        c.groupByItself()
        idle()
        c.undo()
        // Saved and opened again: the record goes with the project.
        val saved = c.model.exportState()
        val kept = c.projectFields(com.elad.faceblur.subs.SubtitleStyle()).getJSONArray("grouped")
        val r = editor { groups }
        r.model.restore(saved)
        for (i in 0 until kept.length()) r.model.compared.add(kept.getInt(i))
        for (x in listOf(c, r)) {
            newFace(x)
            groups = x.allIds()
            x.again()
            assertTrue(x.apartStill())
        }
    }

    @Test
    fun theTwoHalvesOfASplitAreNeverJoinedByThemselves() {
        lateinit var c: EditorController
        c = editor { c.allIds() }
        // Before any grouping looked at it.
        val half = c.model.split(1, 15)!!
        c.model.toggleOff(half)
        c.model.toggleOff(half)
        c.again()
        assertFalse(c.together(1, half))
    }

    @Test
    fun aBlurThatReplacesOneAlreadyLookedAtCountsAsLookedAt() {
        val c = editor()
        c.groupByItself()
        idle()
        c.undo()
        val found = c.model.tracks.map { TreeMap<Int, Box>(it.path) }
        c.model.rerun(found, RerunMode.REPLACE)
        assertTrue(c.model.tracks.all { it.id in c.model.compared })
    }

    @Test
    fun aReplaceKeepsTheGroupingThatWasMade() {
        val c = editor()
        c.groupByItself()
        idle()
        assertEquals(1, c.model.people().size)
        c.model.rerun(c.model.tracks.map { TreeMap<Int, Box>(it.path) }, RerunMode.REPLACE)
        assertEquals(3, c.model.tracks.size)
        assertTrue(c.model.tracks.none { it.id <= 3 })
        assertEquals("still one person", 1, c.model.people().size)
        c.again()
        assertEquals(1, c.model.people().size)
    }

    @Test
    fun aReplaceAfterAnUndoneGroupingDoesNotGroupAgain() {
        lateinit var c: EditorController
        c = editor { c.allIds() }
        c.groupByItself()
        idle()
        c.undo()
        c.model.rerun(c.model.tracks.map { TreeMap<Int, Box>(it.path) }, RerunMode.REPLACE)
        c.again()
        assertEquals(3, c.model.people().size)
    }

    @Test
    fun aReplaceWithOneGroupedAndOneLeftAlone() {
        var groups = listOf(listOf(1, 2))
        val c = editor { groups }
        c.groupByItself()
        idle()
        assertTrue(c.together(1, 2))
        c.model.rerun(c.model.tracks.sortedBy { it.start }.map { TreeMap<Int, Box>(it.path) }, RerunMode.REPLACE)
        val (a, b, alone) = c.model.tracks.sortedBy { it.start }
        assertTrue(c.together(a.id, b.id))
        assertTrue(alone.id in c.model.compared)
        groups = c.allIds()
        c.again()
        assertEquals("the one left alone stays alone", 2, c.model.people().size)
    }

    @Test
    fun aProjectThatIsOnlyOpenedIsNeverGroupedByItself() {
        val c = editor()
        c.groupPending = false
        val undo = c.model.undoDepth
        c.groupByItself()
        idle()
        assertEquals(0, runs)
        assertEquals(undo, c.model.undoDepth)
    }

    @Test
    fun theModelThatComesWithTheFacesNeverUsesMoreMobileDataThanTheRuleAllows() {
        val mb = 1_000_000L
        assertFalse(NetworkPolicy.companionWaits(NetworkRule(wifiOnly = false, askOverMb = 100), Net.METERED, 70 * mb))
        assertTrue(NetworkPolicy.companionWaits(NetworkRule(wifiOnly = false, askOverMb = 50), Net.METERED, 70 * mb))
        assertTrue(NetworkPolicy.companionWaits(NetworkRule(wifiOnly = true, askOverMb = 100), Net.METERED, 1 * mb))
        assertTrue(NetworkPolicy.companionWaits(NetworkRule(wifiOnly = false, askOverMb = 0), Net.METERED, 1 * mb))
        assertFalse(NetworkPolicy.companionWaits(NetworkRule(wifiOnly = true, askOverMb = 0), Net.UNMETERED, 70 * mb))
    }
}
