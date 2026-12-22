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
