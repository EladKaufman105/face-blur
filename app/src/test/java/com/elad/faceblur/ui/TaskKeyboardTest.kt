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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.edit.BlurStatus
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.blurStatusOf
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The keyboard up on a 360 x 640 phone, where the strip under the video has no room: face blur's gate stays, every running task
 * keeps a Cancel that can be reached (also at a large font), and a detection is said once.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class TaskKeyboardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var font by mutableStateOf(1f)

    private fun controller(): EditorController {
        val analysis = AnalysisResult(LongArray(30) { it * 33_333L }, IntArray(0), FloatArray(60), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 1_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0)
        return EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), ApplicationProvider.getApplicationContext())
    }

    private fun show(ctrl: EditorController) {
        rule.setContent {
            val facts = ctrl.blurFacts()
            val status = blurStatusOf(facts)
            EditorTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                    Box(Modifier.size(360.dp, 292.dp)) {
                        PhoneSheetLayout(
                            state = SheetState(SheetSnap.HALF), keyboard = true,
                            topBar = { Box(Modifier.fillMaxWidth().height(56.dp)) },
                            video = { m -> Box(m) },
                            transport = { },
                            timeline = { _, _ -> Box(Modifier.fillMaxSize()) },
                            alert = {
                                EditorAlertStrip(
                                    ctrl, sheet = true, blur = blurGate(status) { },
                                    tasks = taskAlerts(ctrl, facts, detectionSaid = status is BlurStatus.Detecting),
                                )
                            },
                            groups = { },
                            body = { },
                            keyboardKeepsTimeline = keepsTimelineUnderKeyboard(status, facts, false),
                        )
                    }
                }
            }
        }
    }

    /** A blocked line and a running following: both there, and the following's Cancel stops it. */
    @Test fun aRunningTaskKeepsItsCancel() {
        val ctrl = controller()
        ctrl.trackingProgress = 0.4f
        show(ctrl)
        for (f in listOf(1f, 1.3f, 2f)) {
            rule.runOnIdle { font = f }
            rule.waitForIdle()
            rule.onNodeWithTag(Tags.BLUR_GATE).assertExists()
            rule.onNodeWithTag(Tags.taskAlert("follow") + ".action").performScrollTo().assertIsDisplayed()
            rule.onRoot().captureRoboImage("build/shots/00-task-keyboard-font${(f * 10).toInt()}-he-360x640.png")
        }
        rule.onNodeWithTag(Tags.taskAlert("follow") + ".action").performClick()
        rule.runOnIdle { assertNull(ctrl.trackingProgress) }
        rule.onNodeWithTag(Tags.taskAlert("follow")).assertDoesNotExist()
    }

    /** A running detection is face blur's gate alone; the speech run that waits for it keeps its own Cancel. */
    @Test fun aDetectionIsSaidOnce() {
        val ctrl = controller()
        ctrl.lowMemoryOverride = true
        ctrl.findFacesProgress = 0.4f
        ctrl.generateSubtitles("model", "he")
        show(ctrl)
        rule.onNodeWithTag(Tags.BLUR_GATE).assertIsDisplayed()
        rule.onNodeWithTag(Tags.taskAlert("detect")).assertDoesNotExist()
        rule.onNodeWithTag(Tags.taskAlert("subtitles") + ".action").performScrollTo().performClick()
        rule.runOnIdle { assertNull(ctrl.subsProgress) }
    }
}
