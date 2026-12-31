package com.elad.faceblur.edit

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.subs.PcmFile
import com.elad.faceblur.template.TemplateRunner
import com.elad.faceblur.template.TemplateSettings
import com.elad.faceblur.pipeline.VideoInfo
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Each card's Cancel stops its own task only, and a cancelled template leaves nothing of its running step to land afterwards. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TaskCancelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun controller(context: Context? = null): EditorController {
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0)
        return EditorController(session, scope, context)
    }

    /** A controller with ten seconds of sound: a tone, four silent seconds, the tone again. */
    private fun withSound(): EditorController {
        val ctrl = controller(ApplicationProvider.getApplicationContext())
        val w = PcmFile.create(tmp.newFolder(), "sound")
        val x = FloatArray(160_000) { if (it in 32_000 until 96_000) 0f else (0.3 * sin(2 * PI * 440.0 * it / 16_000)).toFloat() }
        w.write(x, x.size)
        ctrl.holdSound(w.finish())
        return ctrl
    }

    private fun turn() = shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)

    /** Lets the main thread and the background ones work until [done] (or for long enough). */
    private fun settle(done: () -> Boolean = { false }) {
        var i = 0
        while (i++ < 100 && !done()) {
            turn()
            Thread.sleep(20)
        }
    }

    /** As the app starts a template (MainViewModel.applyTemplateAsync). */
    private fun launchTemplate(ctrl: EditorController, s: TemplateSettings) {
        val job = scope.launch(start = CoroutineStart.LAZY) { TemplateRunner.applyProcessing(ctrl, s) }
        ctrl.templateJob = job
        job.start()
    }

    private fun startTemplate(ctrl: EditorController, s: TemplateSettings) {
        launchTemplate(ctrl, s)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Runs the main thread's tasks one at a time until [done], waiting for the background threads between them. */
    private fun step(what: String, done: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        var i = 0
        while (!done() && i++ < 5_000) if (main.isIdle) Thread.sleep(2) else main.runOneTask()
        assertTrue(what, done())
    }

    /**
     * Starts a template and stops in the middle of its step, [turns] main-thread tasks after [busy] became true, with the next one
     * already waiting: 0, the step's work has not begun; 1, the sound was read; 2, the result is there and lands with the next task.
     * One task at a time. 0 is always reached; a background part that ends before the main thread could suspend posts nothing, so one task
     * can then cover two of these places, or land the result: false when it landed, which says nothing about a cancel.
     */
    private fun startTemplateInto(ctrl: EditorController, s: TemplateSettings, turns: Int, busy: () -> Boolean): Boolean {
        launchTemplate(ctrl, s)
        step("the template's step starts", busy)
        val main = shadowOf(Looper.getMainLooper())
        repeat(turns) {
            step("the step goes on") { !main.isIdle || !busy() }
            if (!busy()) return false
            main.runOneTask()
        }
        step("the step's next task waits") { !main.isIdle || !busy() }
        return busy()
    }

    /** A controller whose template was stopped by [startTemplateInto]: tried again, on a new one, while the result landed first. */
    private fun stoppedInto(s: TemplateSettings, turns: Int, busy: (EditorController) -> Boolean): EditorController {
        repeat(50) {
            val ctrl = withSound()
            if (startTemplateInto(ctrl, s, turns) { busy(ctrl) }) return ctrl
            settle { ctrl.templateJob?.isActive != true }
        }
        throw AssertionError("the step always landed before turn $turns")
    }

    private val cut = TemplateSettings(cutSilences = true, minPauseMs = 500)
    private val loud = TemplateSettings().let { it.copy(audio = it.audio.copy(loud = true)) }

    // ------------------------------------------------------------------ the cards

    @Test fun eachCardStopsItsOwnTaskOnly() {
        val stops = TaskStop.entries - TaskStop.DOWNLOAD
        for (a in stops) {
            for (b in stops - a) {
                val ctrl = controller()
                val first = Job()
                val second = Job()
                ctrl.standIn(a, first)
                ctrl.standIn(b, second)
                ctrl.stopTask(a)
                assertTrue("$a stops", first.isCancelled)
                assertFalse("$a leaves $b", second.isCancelled)
            }
        }
    }

    @Test fun closingStopsTheHeavyWorkTogether() {
        val ctrl = controller()
        val jobs = listOf(TaskStop.SUBTITLES, TaskStop.SPEAKERS, TaskStop.PEOPLE).map { stop -> Job().also { ctrl.standIn(stop, it) } }
        ctrl.cancelSubtitles()
        assertTrue(jobs.all { it.isCancelled })
    }

    // ------------------------------------------------------------------ a template's cancel

    @Test fun aTemplatesCutsLandWhenItIsLetRun() {
        val ctrl = withSound()
        startTemplate(ctrl, cut)
        settle { ctrl.cutCount > 0 && !ctrl.cutBusy }
        assertTrue("the sound has a silence to cut", ctrl.cutCount > 0)
    }

    @Test fun aCancelledTemplateCutsNothing() {
        for (turns in 0..2) {
            val ctrl = stoppedInto(cut, turns) { it.cutBusy }
            ctrl.stopTemplate()
            settle()
            assertEquals("cancelled after $turns", 0, ctrl.cutCount)
            assertFalse(ctrl.cutBusy)
            assertNull(ctrl.templateJob)
        }
    }

    @Test fun aTemplatesLoudnessLandsWhenItIsLetRun() {
        val ctrl = withSound()
        startTemplate(ctrl, loud)
        settle { ctrl.audio.loud }
        assertTrue(ctrl.audio.loud)
    }

    @Test fun aCancelledTemplateChangesNoLoudness() {
        for (turns in 0..2) {
            val ctrl = stoppedInto(loud, turns) { it.loudnessBusy }
            ctrl.stopTemplate()
            settle()
            assertFalse("cancelled after $turns", ctrl.audio.loud)
            assertFalse(ctrl.loudnessBusy)
        }
    }

    @Test fun theUsersOwnCutAndPeoplePassGoOn() {
        val ctrl = withSound()
        val people = Job()
        ctrl.standIn(TaskStop.PEOPLE, people)
        ctrl.cutSilences(500)
        startTemplate(ctrl, cut)
        ctrl.stopTemplate()
        settle { ctrl.cutCount > 0 && !ctrl.cutBusy }
        assertTrue("the person's cut still lands", ctrl.cutCount > 0)
        assertFalse("the person's people pass goes on", people.isCancelled)
    }

    @Test fun aCancelledTemplatePutsSteadyingBackOff() {
        val ctrl = controller(ApplicationProvider.getApplicationContext())
        startTemplate(ctrl, TemplateSettings(stabilize = 2))
        ctrl.stopTemplate()
        settle()
        assertEquals(0, ctrl.stabilizeLevel)
        assertNull(ctrl.stabilizeProgress)
    }

    // ------------------------------------------------------------------ cancel during a wait for the detection

    @Test fun theSpeechRunCancelledWhileItWaitsForTheDetectionNeverStarts() {
        val ctrl = controller(ApplicationProvider.getApplicationContext())
        ctrl.lowMemoryOverride = true
        ctrl.findFacesProgress = 0.4f
        ctrl.generateSubtitles("model", "he")
        turn()
        assertTrue(ctrl.subsWaitForFaces)
        ctrl.stopTask(TaskStop.SUBTITLES)
        turn()
        assertNull(ctrl.subsProgress)
        ctrl.findFacesProgress = null
        settle()
        assertNull("it started after its Cancel", ctrl.subsProgress)
    }

    @Test fun aDetectionThatWaitsForAFollowingSaysSo() {
        val ctrl = controller()
        ctrl.findFacesProgress = 0f
        assertFalse(ctrl.detectWaitsForFollow)
        ctrl.trackingProgress = 0.3f
        assertTrue(ctrl.detectWaitsForFollow)
    }
}
