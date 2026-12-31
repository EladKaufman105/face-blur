package com.elad.faceblur.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.TimedWord
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The subtitles list itself ([AllSubtitlesPanel]), with a real controller over a session made by hand. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h915dp-xhdpi")
class LineListTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun controller(): EditorController {
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0)
        session.model.setSentences(
            listOf(
                NewCue(1000, 3400, "aa bb", "", "he", listOf(TimedWord(1000, 1400), TimedWord(3000, 3400))),
                NewCue(6000, 8400, "cc dd", "", "he", listOf(TimedWord(6000, 6400), TimedWord(8000, 8400))),
            ),
        )
        return EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main))
    }

    private fun show(ctrl: EditorController) {
        rule.setContent { EditorTheme { AllSubtitlesPanel(ctrl) } }
        rule.runOnIdle { ctrl.listEditor = true }
    }

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun type(text: String) {
        rule.onNodeWithTag(Tags.LINE_TEXT).performScrollTo().performTextReplacement(text)
        rule.waitForIdle()
    }

    @Test fun undoAfterTypingBleepingAndTypingKeepsTheBleep() {
        val ctrl = controller()
        show(ctrl)
        val id = ctrl.model.cues.minBy { it.startMs }.id
        tap(Tags.line(id))
        type("aa bb x")
        tap(Tags.word(0))
        tap(Tags.ACT_BEEP)
        type("aa bb xy")
        rule.runOnIdle { ctrl.undo() }
        rule.runOnIdle {
            assertEquals(setOf(0), ctrl.model.bleepedSet())
            assertEquals("aa bb x", ctrl.model.cue(id)!!.srcText)
        }
    }

    @Test fun theBleepsSectionOpensByItselfForAWordWithNoSubtitle() {
        val ctrl = controller()
        show(ctrl)
        rule.onNodeWithTag(Tags.BLEEP_MASK).assertDoesNotExist()
        val id = ctrl.model.cues.minBy { it.startMs }.id
        tap(Tags.line(id))
        tap(Tags.word(0))
        tap(Tags.ACT_BEEP)
        // A chosen word's actions stand in place of the line's: the word lets go first.
        tap(Tags.word(0))
        tap(Tags.LINE_DELETE)
        rule.runOnIdle { assertTrue(ctrl.bleepFoldOpen) }
        rule.onNodeWithTag(Tags.orphan(0)).assertExists()
    }

    /** With hiding switched off a saved file asks and is named unmasked for any bleep, also when no subtitle's text holds the word any more (it was respelled). */
    @Test fun aFileWithHidingOffIsUnmaskedForEveryBleep() {
        val ctrl = controller()
        show(ctrl)
        val id = ctrl.model.cues.minBy { it.startMs }.id
        tap(Tags.line(id))
        tap(Tags.word(0))
        tap(Tags.ACT_BEEP)
        rule.runOnIdle { assertEquals(false, ctrl.srtShowsBleeps) }
        type("other words")
        rule.runOnIdle { ctrl.changeAudio(ctrl.audio.copy(maskWords = false)) }
        rule.runOnIdle {
            assertTrue(ctrl.srtShowsBleeps)
            assertTrue(ctrl.srtSaveName.endsWith("-unmasked"))
        }
    }

    @Test fun theOpenLineClosesWhenItsSubtitleGoesAndOnBack() {
        val ctrl = controller()
        show(ctrl)
        val id = ctrl.model.cues.minBy { it.startMs }.id
        tap(Tags.line(id))
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.runOnIdle {
            assertNull(ctrl.openLineId)
            assertTrue(ctrl.listEditor)
        }
        tap(Tags.line(id))
        tap(Tags.LINE_DELETE)
        rule.runOnIdle { assertNull(ctrl.openLineId) }
        rule.onNodeWithTag(Tags.LINE_OPEN).assertDoesNotExist()
    }

    @Test fun aTapIntoTheTextLetsTheChosenWordGo() {
        val ctrl = controller()
        show(ctrl)
        tap(Tags.line(ctrl.model.cues.minBy { it.startMs }.id))
        tap(Tags.word(0))
        rule.onNodeWithTag(Tags.LINE_SPLIT).assertDoesNotExist()
        tap(Tags.LINE_TEXT)
        rule.onNodeWithTag(Tags.LINE_SPLIT).assertExists()
        rule.onNodeWithTag(Tags.ACT_BEEP).assertDoesNotExist()
    }
}
