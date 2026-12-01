package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.edit.EditShape
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Regression (owner's test of 2.1.0-beta.46): when the video area changed size (the alert strip coming and going, the sheet opening) the blur
 * outlines were drawn at the old size and place: offset from the face, larger than it, partly or wholly outside the video. Here the real
 * [PhoneSheetLayout] holds a stage whose height changes (an alert strip shown and hidden, the sheet moved between its snaps, the selected
 * clip's bar), with the real [VideoFrame] and [VideoRectCanvas] inside it. The stage is bright green and the video's own rect dark grey,
 * so any pixel the overlay draws beyond the video's rect is seen. On every frame of the changes the overlay's bounds are asserted to be the
 * video's rect, and that rect inside the stage; where the layout has settled, the pixels are checked too. Shots go to app/build/overlay-shots/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class OverlayTracksStageTest {
    @get:Rule val rule = createComposeRule()
    private val out = File("build/overlay-shots").also { it.mkdirs() }
    private val stageColor = Color(0xFF00FF00)
    private val videoColor = Color(0xFF202020)

    private val sheet = SheetState(SheetSnap.PEEK)
    private var alert by mutableStateOf(false)
    private var bar by mutableStateOf(false)

    // Normalized to the video: inside, straddling the right edge, wholly beyond it, above the top.
    private val shapes = listOf(
        EditShape(6, 0.35f, 0.40f, 0.15f, 0.10f, false),
        EditShape(7, 1.00f, 0.50f, 0.20f, 0.12f, true),
        EditShape(8, 1.45f, 0.50f, 0.18f, 0.12f, false),
        EditShape(9, 0.30f, -0.20f, 0.18f, 0.10f, false),
    )

    @Composable
    private fun Harness() {
        val label = android.graphics.Paint()
        EditorTheme {
            Box(Modifier.size(360.dp, 800.dp).background(Color.Black)) {
                PhoneSheetLayout(
                    state = sheet,
                    keyboard = false,
                    topBar = { Box(Modifier.fillMaxWidth().height(56.dp).background(Color(0xFF05060F))) },
                    video = { m ->
                        Box(m.background(stageColor).testTag("stage"), contentAlignment = Alignment.Center) {
                            VideoFrame(9f / 16f) {
                                Box(Modifier.fillMaxSize().background(videoColor))
                                VideoRectCanvas(Modifier.fillMaxSize().testTag("overlay")) { drawBlurShapes(shapes, 7, false, label) }
                            }
                        }
                    },
                    transport = { Box(Modifier.fillMaxWidth().height(SheetSpec.TRANSPORT.dp)) },
                    timeline = { _, _ -> Box(Modifier.fillMaxSize().background(Color(0xFF14162A))) },
                    alert = { if (alert) AlertStrip(listOf(StripAlert("alert.test", "x", text = null))) },
                    groups = { SheetGroupRow(null, emptySet()) { } },
                    body = { Box(Modifier.fillMaxSize()) },
                    stageExtra = { if (bar) Box(Modifier.fillMaxWidth().height(64.dp).background(Color(0xFF30334A))) },
                )
            }
        }
    }

    private fun bounds(tag: String) = rule.onNodeWithTag(tag).getBoundsInRoot()
    private fun stageH() = bounds("stage").let { it.bottom.value - it.top.value }

    /** The overlay is the video's rect, and that rect is inside the stage, centred. */
    private fun assertTracks(what: String) {
        val o = bounds("overlay")
        val v = bounds(Tags.VIDEO_FRAME)
        val s = bounds("stage")
        fun near(a: Float, b: Float) = kotlin.math.abs(a - b) <= 0.6f
        assertTrue("$what: the overlay ${o.left},${o.top},${o.right},${o.bottom} is not the video's rect ${v.left},${v.top},${v.right},${v.bottom}",
            near(o.left.value, v.left.value) && near(o.top.value, v.top.value) && near(o.right.value, v.right.value) && near(o.bottom.value, v.bottom.value))
        assertTrue("$what: the video's rect is not inside the stage", v.left.value >= s.left.value - 0.6f && v.right.value <= s.right.value + 0.6f && v.top.value >= s.top.value - 0.6f && v.bottom.value <= s.bottom.value + 0.6f)
        assertTrue("$what: the video is not centred", near((v.left.value + v.right.value) / 2, (s.left.value + s.right.value) / 2) && near((v.top.value + v.bottom.value) / 2, (s.top.value + s.bottom.value) / 2))
        assertTrue("$what: the video is not 9:16 (${v.right.value - v.left.value} x ${v.bottom.value - v.top.value})", kotlin.math.abs((v.right.value - v.left.value) / (v.bottom.value - v.top.value) - 9f / 16f) < 0.01f)
    }

    /** Nothing but the stage's green outside the video's rect, and the shapes drawn inside it (all in pixels). */
    private fun assertPixels(what: String) {
        val stageNode = rule.onNodeWithTag("stage")
        // (Roborazzi's capture, read back: Compose's captureToImage times out under Robolectric's native graphics.)
        val png = File(out, "pixels-stage.png")
        stageNode.captureRoboImage(png.path)
        val bmp = android.graphics.BitmapFactory.decodeFile(png.path)
        val v = rule.onNodeWithTag(Tags.VIDEO_FRAME).fetchSemanticsNode().boundsInRoot
        val s = stageNode.fetchSemanticsNode().boundsInRoot
        var outside = 0
        var inside = 0
        for (y in 0 until bmp.height) for (x in 0 until bmp.width) {
            val px = bmp.getPixel(x, y)
            val gx = x + s.left
            val gy = y + s.top
            val inV = gx >= v.left + 1 && gx < v.right - 1 && gy >= v.top + 1 && gy < v.bottom - 1
            val edge = !inV && gx >= v.left - 1 && gx < v.right + 1 && gy >= v.top - 1 && gy < v.bottom + 1
            if (inV) { if (px != videoColor.toArgb()) inside++ } else if (!edge && px != stageColor.toArgb()) outside++
        }
        assertEquals("$what: pixels drawn outside the video's rect", 0, outside)
        assertTrue("$what: the shapes inside the video are drawn", inside > 300)
    }

    private fun settle(what: String, shot: String) {
        rule.waitForIdle()
        assertTracks(what)
        assertPixels(what)
        rule.onRoot().captureRoboImage(File(out, "$shot.png").path)
    }

    /** Steps the clock frame by frame through a change, checking the overlay on each. */
    private fun watch(what: String, frames: Int = 40, change: () -> Unit) {
        rule.mainClock.autoAdvance = false
        val heights = HashSet<Int>()
        heights += (stageH() * 10).toInt()
        change()
        repeat(frames) {
            rule.mainClock.advanceTimeByFrame()
            assertTracks("$what, frame $it")
            heights += (stageH() * 10).toInt()
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTrue("$what: the stage's height did not change in the test", heights.size > 1)
    }

    @Test fun overlayFollowsTheVideoRectWhileTheStageChangesSize() {
        rule.setContent { Harness() }
        settle("start", "after-1-start")
        val h0 = stageH()
        // An alert strip comes in (the stage shrinks), and goes (it grows back).
        watch("alert in") { alert = true }
        settle("alert shown", "after-2-alert-strip")
        assertTrue("the stage did not shrink for the alert", stageH() < h0 - 1f)
        watch("alert out") { alert = false }
        settle("alert gone", "after-3-alert-gone")
        assertEquals("the stage is not back to its height", h0, stageH(), 0.6f)
        // The selected clip's bar (it takes its own room under the timeline).
        watch("bar in") { bar = true }
        settle("bar shown", "after-4-clip-bar")
        watch("bar out") { bar = false }
        // The sheet opens to full and back to peek (the stage's height glides).
        watch("sheet up", 30) { sheet.set(SheetSnap.FULL) }
        settle("sheet full", "after-5-sheet-full")
        watch("sheet down", 30) { sheet.set(SheetSnap.PEEK) }
        settle("sheet peek", "after-6-sheet-peek")
    }
}
