package com.elad.faceblur.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import android.net.Uri
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.VideoInfo
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The export sheet on a short phone (360 x 640 dp): its warning and its button are in view without scrolling. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class ExportSheetFitTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun theWarningAndTheExportButtonAreInViewOnAShortPhone() {
        val info = VideoInfo(Uri.parse("file:///x.mp4"), "x.mp4", 1920, 1080, 0, 20_000L, 8_000_000, false, 30f, null, "video/avc")
        rule.setContent {
            EditorTheme {
                ExportSheet(
                    info, ExportOptions(), {}, onExport = {}, onDismiss = {},
                    hasSubs = true, hasTranslation = true, onEditWatermark = {}, onSaveTemplate = {},
                    audioOnly = false, onAudioOnly = {}, noBlur = true,
                )
            }
        }
        rule.waitForIdle()
        for (tag in listOf(Tags.NO_BLUR_WARNING, Tags.EXPORT_GO)) {
            val b = rule.onNodeWithTag(tag).getBoundsInRoot()
            assertTrue("$tag is at ${b.top}..${b.bottom}, past the 640 dp screen", b.bottom <= 640.dp && b.top >= 0.dp)
        }
    }

    /** What a fast or selfie detection may have missed is said again where the video leaves; not where no blur goes out anyway. */
    @Test
    fun theFooterRepeatsWhatFastAndSelfieDetectionMayMiss() {
        val info = VideoInfo(Uri.parse("file:///x.mp4"), "x.mp4", 1920, 1080, 0, 20_000L, 8_000_000, false, 30f, null, "video/avc")
        var noBlur by mutableStateOf(false)
        rule.setContent {
            EditorTheme {
                ExportSheetBody(
                    info, ExportOptions(), {}, onExport = {}, hasSubs = false, hasTranslation = false, action = "Export",
                    onEditWatermark = null, onSaveTemplate = null, audioOnly = false, onAudioOnly = null, noBlur = noBlur,
                    fast = true, selfie = true,
                )
            }
        }
        for (tag in listOf("export.fastNote", "export.selfieNote")) rule.onNodeWithTag(tag).assertIsDisplayed()
        noBlur = true
        rule.waitForIdle()
        for (tag in listOf("export.fastNote", "export.selfieNote")) rule.onNodeWithTag(tag).assertDoesNotExist()
    }
}
