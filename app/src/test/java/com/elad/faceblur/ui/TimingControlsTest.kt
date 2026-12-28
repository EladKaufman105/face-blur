package com.elad.faceblur.ui

import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import com.elad.faceblur.pipeline.ExportOptions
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

    private fun show(ctrl: EditorController) {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                EditorTheme { androidx.compose.runtime.key(hebrew) { SubtitlesPanel(ctrl, ExportOptions(), {}) } }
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
        assertEquals(SubTiming(50, true, moved = true), subTimingOf(saved))
        // A project saved before them.
        saved.remove("timing")
        assertEquals(SubTiming(), subTimingOf(saved))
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
