package com.elad.faceblur.ui

import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.SubTiming
import com.elad.faceblur.edit.TimedWord
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.project.projectFields
import com.elad.faceblur.project.subTimingOf
import com.elad.faceblur.subs.SubtitleStyle
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The subtitles' timing and "no gaps" in the subtitles panel: they act on what shows at once and are kept with the project. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class TimingControlsTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() { I18n.lang = Lang.HE }

    private fun controller(): EditorController {
        val analysis = AnalysisResult(LongArray(180) { it * 33_333L }, IntArray(0), FloatArray(360), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 6_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0, subtitlesOnly = true)
        val ctrl = EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), ApplicationProvider.getApplicationContext())
        ctrl.model.setSentences(
            listOf(
                NewCue(1000, 1500, "שלום", "", "he", listOf(TimedWord(1100, 1400))),
                NewCue(2000, 2500, "לכולם", "", "he", listOf(TimedWord(2100, 2400))),
            ),
        )
        return ctrl
    }

    private var hebrew by mutableStateOf(true)

    /** The list, with "Split and timing" open. */
    private fun show(ctrl: EditorController) {
        ctrl.listEditor = true
        ctrl.splitFoldOpen = true
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                EditorTheme { androidx.compose.runtime.key(hebrew) { AllSubtitlesPanel(ctrl) } }
            }
        }
        rule.waitForIdle()
    }

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun value(ms: Int) = rule.onNodeWithTag(Tags.SHIFT_VALUE).assertTextEquals(shiftText(ms))

    @Test fun theStepsTheSliderAndResetMoveWhatShows() {
        val ctrl = controller()
        show(ctrl)
        value(0)
        rule.onNodeWithTag(Tags.SHIFT_RESET).assertDoesNotExist()
        // Just before the first subtitle's stored start: nothing shows yet.
        assertEquals(null, ctrl.shownCueAt(900))
        tap(Tags.SHIFT_LATER)
        tap(Tags.SHIFT_LATER)
        assertEquals(100, ctrl.subTiming.shiftMs)
        value(100)
        rule.onNodeWithTag(Tags.SHIFT_SLIDER).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(-310f) }
        rule.waitForIdle()
        assertEquals(-300, ctrl.subTiming.shiftMs)
        value(-300)
        assertEquals("שלום", ctrl.shownCueAt(900)?.he)
        tap(Tags.SHIFT_EARLIER)
        assertEquals(-350, ctrl.subTiming.shiftMs)
        tap(Tags.SHIFT_RESET)
        assertEquals(0, ctrl.subTiming.shiftMs)
        value(0)
        assertEquals(null, ctrl.shownCueAt(900))
    }

    @Test fun noGapsHoldsASubtitleAndBothAreKeptWithTheProject() {
        val ctrl = controller()
        show(ctrl)
        rule.onNodeWithTag(Tags.NO_GAPS).performScrollTo().assertIsOff()
        assertEquals(null, ctrl.shownCueAt(1700))
        tap(Tags.NO_GAPS)
        rule.onNodeWithTag(Tags.NO_GAPS).assertIsOn()
        assertEquals("שלום", ctrl.shownCueAt(1700)?.he)
        tap(Tags.SHIFT_LATER)
        val saved = JSONObject(ctrl.projectFields(SubtitleStyle()).toString())
        assertEquals(SubTiming(50, true), subTimingOf(saved))
        // A project saved before them.
        saved.remove("timing")
        assertEquals(SubTiming(), subTimingOf(saved))
    }

    /** Every way of setting a subtitle's times by hand, with the subtitles shifted: nothing changes, and a message with a Reset says why. */
    @Test fun handTimesWithAShiftChangeNothingAndOfferAReset() {
        val ctrl = controller()
        rule.setContent { EditorTheme { EditorMessages(ctrl) } }
        rule.waitForIdle()
        val id = ctrl.model.cues.first().id
        ctrl.selectCue(id)
        fun lines() = ctrl.model.cues.map { listOf(it.id, it.startMs, it.endMs, it.he, it.wi) }
        val untouched = lines()
        ctrl.model.editCueTexts(id, "טקסט אחר", "")
        val before = lines()
        ctrl.changeTiming(SubTiming(-100, true))
        val acts = listOf<Pair<String, () -> Unit>>(
            "add here" to { assertEquals(-1, ctrl.addCueHere(dialog = false)) },
            "start here" to { ctrl.setSelectedCueEdgeHere(true) },
            "end here" to { ctrl.setSelectedCueEdgeHere(false) },
            "a dragged edge" to { assertEquals(false, ctrl.beginCueTrim()); ctrl.trimCueTo(id, false, 1_900_000L) },
        )
        for ((name, act) in acts) {
            ctrl.timesRefused = false
            act()
            assertEquals(name, before, lines())
            assertEquals(name, true, ctrl.timesRefused)
            rule.waitForIdle()
            rule.onNodeWithText(timesRefusedText()).assertExists()
        }
        // The Reset in the message: the shift goes back to 0, the message goes, and nothing was edited by itself.
        rule.onNodeWithText(t("איפוס")).performClick()
        rule.waitForIdle()
        assertEquals(0, ctrl.subTiming.shiftMs)
        assertEquals(true, ctrl.subTiming.noGaps)
        rule.onNodeWithText(timesRefusedText()).assertDoesNotExist()
        assertEquals(before, lines())
        // No undo step was made by the refused ones: the next undo is the typing's.
        ctrl.model.undo()
        assertEquals(untouched, lines())
        ctrl.model.redo()
        // And now they work.
        ctrl.setSelectedCueEdgeHere(false)
        assertEquals(1100L, ctrl.model.cue(id)?.endMs)
        assertEquals(true, ctrl.beginCueTrim())
        ctrl.trimCueTo(id, false, 1_900_000L)
        assertEquals(1900L, ctrl.model.cue(id)?.endMs)
        assertEquals(false, ctrl.timesRefused)
    }

    /** An imported .srt is taken as written: the shift goes back to 0, so the file's times are the ones shown. */
    @Test fun anImportSetsTheShiftToZero() {
        val ctrl = controller()
        ctrl.changeTiming(SubTiming(-500))
        ctrl.importSubtitles(listOf(NewCue(100, 900, "ראשונה", "", "he", null), NewCue(3000, 3600, "שנייה", "", "he", null)))
        assertEquals(0, ctrl.subTiming.shiftMs)
        assertEquals(listOf(100L to 900L, 3000L to 3600L), ctrl.model.srtCues(true).map { it.startMs to it.endMs })
    }

    @Test fun screenshots() {
        val ctrl = controller()
        ctrl.changeTiming(SubTiming(-100, true))
        show(ctrl)
        val out = File("build/shots").also { it.mkdirs() }
        for (he in listOf(true, false)) {
            I18n.lang = if (he) Lang.HE else Lang.EN
            hebrew = he
            rule.waitForIdle()
            rule.onNodeWithTag(Tags.SHIFT_SLIDER).performScrollTo()
            rule.waitForIdle()
            rule.onRoot().captureRoboImage(File(out, "subtiming-${if (he) "he" else "en"}-390.png").path)
        }
    }
}
