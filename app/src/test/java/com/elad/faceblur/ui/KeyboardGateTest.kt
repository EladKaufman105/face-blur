package com.elad.faceblur.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.blurStatusOf
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A 360 x 640 phone with the keyboard up (292 dp of stage): what face blur asks for is in the strip, in view, and the timeline stays
 * on screen, also at a large font.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class KeyboardGateTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var font by mutableStateOf(1f)

    private fun controller(subtitlesOnly: Boolean): EditorController {
        val analysis = AnalysisResult(LongArray(30) { it * 33_333L }, IntArray(0), FloatArray(60), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 1_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0, subtitlesOnly = subtitlesOnly)
        return EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main))
    }

    private fun show(ctrl: EditorController) {
        val facts = ctrl.blurFacts()
        val status = blurStatusOf(facts)
        rule.setContent {
            EditorTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                    Box(Modifier.size(360.dp, 292.dp)) {
                        PhoneSheetLayout(
                            state = SheetState(SheetSnap.HALF), keyboard = true,
                            topBar = { Box(Modifier.fillMaxWidth().height(56.dp)) },
                            video = { m -> Box(m) },
                            transport = { },
                            timeline = { _, _ -> Box(Modifier.fillMaxSize()) },
                            alert = { EditorAlertStrip(ctrl, sheet = true, blur = blurGate(status) { }) },
                            groups = { },
                            body = { },
                            keyboardKeepsTimeline = keepsTimelineUnderKeyboard(status, facts, false),
                        )
                    }
                }
            }
        }
    }

    private fun height(tag: String) = rule.onNodeWithTag(tag).getBoundsInRoot().let { (it.bottom - it.top).value }

    private fun check(subtitlesOnly: Boolean, detecting: Boolean = false) {
        val ctrl = controller(subtitlesOnly)
        // Face blur asked for on the unsearched one (without that the line says only "off", which may hide).
        if (subtitlesOnly) ctrl.session.blurWanted = true
        if (detecting) ctrl.findFacesProgress = 0.4f
        show(ctrl)
        for (f in listOf(1f, 1.3f, 2f)) {
            rule.runOnIdle { font = f }
            rule.waitForIdle()
            rule.onNodeWithTag(Tags.BLUR_GATE).assertIsDisplayed()
            val tl = height("sheet.timeline")
            assertTrue("font $f: the timeline is $tl dp", tl >= 23f)
            val bottom = rule.onNodeWithTag("sheet.timeline").getBoundsInRoot().bottom.value
            val sheet = rule.onNodeWithTag("sheet.sheet").getBoundsInRoot()
            assertTrue("font $f: the timeline reaches the sheet", bottom <= sheet.top.value + 0.5f)
            assertTrue("font $f: the sheet is ${height("sheet.sheet")} dp", height("sheet.sheet") >= 55f)
            assertTrue("font $f: the video is ${height("sheet.video")} dp", height("sheet.video") >= 71f)
        }
    }

    /** Faces never searched: the line that says so (a Blocked or Check status). */
    @Test fun anUnsearchedVideo() = check(subtitlesOnly = true)

    /** A detection running: the video is not protected yet, and it is said with the keyboard up too. */
    @Test fun aRunningDetection() = check(subtitlesOnly = true, detecting = true)

    /** Searched and nothing found: blocked. */
    @Test fun noFacesFound() = check(subtitlesOnly = false)
}
