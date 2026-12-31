package com.elad.faceblur.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box as FaceBox
import com.elad.faceblur.edit.BlurStatus
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.EditorTask
import com.elad.faceblur.edit.TaskKind
import com.elad.faceblur.edit.blurStatusOf
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.subs.ModelManager
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.subs.SubtitleStyle
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.TreeMap

/**
 * Face blur off has no line under the video and is turned on in the Faces menu; a selected blur's size and strength sliders follow
 * what they set. Screenshots go to app/build/shots.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class BlurControlsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun reset() { I18n.lang = Lang.HE }

    private fun controller(subtitlesOnly: Boolean = false): EditorController {
        val tracks = if (subtitlesOnly) emptyList() else (0..1).map { k ->
            TreeMap<Int, FaceBox>().apply { for (f in 0..120) put(f, FaceBox(0.3f + 0.4f * k, 0.4f, 0.15f, 0.1f)) }
        }
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), tracks, 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0, subtitlesOnly = subtitlesOnly)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), context, ModelManager(context))
    }

    private fun show(content: @Composable () -> Unit) {
        I18n.lang = Lang.HE
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, LocalSidePanel provides true) {
                EditorTheme { Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) { content() } }
            }
        }
        rule.waitForIdle()
    }

    private fun shot(name: String) = rule.onRoot().captureRoboImage(File("build/shots/00-0-$name.png").path)

    private fun shown(tag: String): Float = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

    /** A finger that slides the slider [part] of its width (negative: to the left, which is "more" right to left). */
    private fun slide(tag: String, part: Float) {
        rule.onNodeWithTag(tag).performScrollTo().performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(width * part / 4f, 0f)) }
            up()
        }
        rule.waitForIdle()
    }

    private fun sizeText(scale: Float) = rule.onNodeWithText("×%.1f".format(scale), substring = true)

    @Test fun theSizeSliderFollowsTheSlidePinchUndoAndTheSelection() {
        val ctrl = controller()
        val (a, b) = ctrl.model.tracks.map { it.id }
        ctrl.select(a)
        show { PropertiesPanel(ctrl, busy = false, SubtitleStyle()) }
        assertEquals(1f, shown(Tags.PROPS_SIZE), 0.01f)
        slide(Tags.PROPS_SIZE, -0.3f)
        val slid = ctrl.model.track(a)!!.scale
        assertTrue("the slide changed the blur: $slid", slid > 1.2f)
        assertEquals("the thumb is where the blur is", slid, shown(Tags.PROPS_SIZE), 0.01f)
        sizeText(slid).assertExists()
        shot("selected-blur-he-390x844")
        // One slide is one undo step.
        rule.runOnUiThread { ctrl.undo() }
        rule.waitForIdle()
        assertEquals(1f, ctrl.model.track(a)!!.scale, 0.001f)
        assertEquals(1f, shown(Tags.PROPS_SIZE), 0.01f)
        sizeText(1f).assertExists()
        rule.runOnUiThread { ctrl.redo() }
        rule.waitForIdle()
        assertEquals(slid, shown(Tags.PROPS_SIZE), 0.01f)
        // A pinch on the video.
        rule.runOnUiThread { ctrl.scaleSelectedBy(0.75f) }
        rule.waitForIdle()
        assertEquals(ctrl.model.track(a)!!.scale, shown(Tags.PROPS_SIZE), 0.01f)
        sizeText(ctrl.model.track(a)!!.scale).assertExists()
        // Another blur has its own.
        rule.runOnUiThread { ctrl.select(b) }
        rule.waitForIdle()
        assertEquals(1f, shown(Tags.PROPS_SIZE), 0.01f)
        sizeText(1f).assertExists()
    }

    @Test fun theStrengthOfAllFacesIsUnderTheSizeAndTheSolidCoverHasNone() {
        val ctrl = controller()
        ctrl.select(ctrl.model.tracks.first().id)
        show { PropertiesPanel(ctrl, busy = false, SubtitleStyle()) }
        rule.onNodeWithText(t("עוצמת הטשטוש (כל הפנים)")).assertExists()
        assertEquals(0.6f, shown(Tags.PROPS_STRENGTH), 0.01f)
        slide(Tags.PROPS_STRENGTH, -0.35f)
        val strength = ctrl.session.settings.strength
        assertTrue("stronger: $strength", strength > 0.7f)
        assertEquals(strength, shown(Tags.PROPS_STRENGTH), 0.01f)
        rule.onNodeWithText("${Math.round(strength * 100)}%", substring = true).assertExists()
        // Set elsewhere (the Faces menu), shown here.
        rule.runOnUiThread { ctrl.setBlur(strength = 0.2f) }
        rule.waitForIdle()
        assertEquals(0.2f, shown(Tags.PROPS_STRENGTH), 0.01f)
        rule.runOnUiThread { ctrl.setBlur(mode = BlurMode.SOLID) }
        rule.waitForIdle()
        rule.onAllNodesWithTag(Tags.PROPS_STRENGTH).assertCountEquals(0)
    }

    @Test fun theFacesMenuSaysWhereStrengthAndSizeAre() {
        val ctrl = controller()
        show { BlurPanel(ctrl, busy = false) {} }
        rule.onNodeWithText(t("עיצוב הטשטוש: סגנון, עוצמה וגודל")).assertExists()
        shot("faces-menu-he-390x844")
        rule.onNodeWithTag(Tags.FACE_LOOK).performScrollTo().performClick()
        rule.waitForIdle()
        shot("faces-menu-look-he-390x844")
    }

    // ------------------------------------------------------------------ off

    @Test fun offHasNoLineAndTakesNoRoom() {
        show { Column { StatusStrip(BlurStatus.Off, onFix = {}) } }
        rule.onAllNodesWithTag(Tags.STATUS_STRIP).assertCountEquals(0)
        rule.onAllNodesWithTag(Tags.STATUS_FIX).assertCountEquals(0)
        rule.onAllNodesWithTag(Tags.TASK_STRIP).assertCountEquals(0)
    }

    @Test fun offShowsOnlyTheRunningTasks() {
        show { Column { StatusStrip(BlurStatus.Off, onFix = {}, tasks = listOf(EditorTask("subs", TaskKind.SPEECH, "speech", 0.4f))) } }
        rule.onNodeWithTag(Tags.TASK_STRIP).assertExists()
        rule.onAllNodesWithTag(Tags.STATUS_STRIP).assertCountEquals(0)
    }

    /** The way to turn blur on, from off. Asked for and then waiting for its model, or cancelled, it never reads off again. */
    @Test fun theFacesMenuTurnsBlurOnAndACancelStillSaysNotBlurred() {
        val ctrl = controller(subtitlesOnly = true)
        ctrl.packReadyOverride = false
        assertEquals(BlurStatus.Off, blurStatusOf(ctrl.blurFacts()))
        show { Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.L)) { FacesList(ctrl) } }
        rule.onNodeWithTag(Tags.FIND_FACES).performScrollTo().performClick()
        rule.waitForIdle()
        assertTrue("waiting for its model", blurStatusOf(ctrl.blurFacts()) is BlurStatus.Blocked)
        rule.runOnUiThread { ctrl.cancelFindFaces() }
        rule.waitForIdle()
        assertTrue("cancelled", blurStatusOf(ctrl.blurFacts()) is BlurStatus.Blocked)
        assertTrue(ctrl.blurFacts().warnNoBlur)
    }
}
