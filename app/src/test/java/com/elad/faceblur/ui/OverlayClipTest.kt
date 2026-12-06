package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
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
 * Regression: a blur's ellipse (a face at the frame's edge, or a held / steadied blur) was drawn by an unclipped canvas, so it showed in
 * the black bars beside a portrait video. Every overlay goes through [VideoRectCanvas], which clips to the displayed video's rect. The
 * stage here is a loud colour (not black), so a single stray pixel outside the video's rect fails the test. Shots go to
 * app/build/overlay-shots/ (`before-` is the old, unclipped canvas).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class OverlayClipTest {
    @get:Rule val rule = createComposeRule()
    private val out = File("build/overlay-shots").also { it.mkdirs() }
    private val stageColor = Color(0xFF00FF00)
    private val videoColor = Color(0xFF202020)

    // Normalized to the video: one inside, one straddling the right edge, one wholly beyond it (the owner's ellipse), one above the top.
    private val shapes = listOf(
        EditShape(6, 0.35f, 0.40f, 0.15f, 0.10f, false),
        EditShape(7, 1.00f, 0.50f, 0.20f, 0.12f, true),
        EditShape(8, 1.45f, 0.50f, 0.18f, 0.12f, false),
        EditShape(9, 0.30f, -0.20f, 0.18f, 0.10f, false),
    )

    private fun stage(videoAspect: Float, clipped: Boolean, selected: Int?) {
        rule.setContent {
            val label = android.graphics.Paint()
            Box(Modifier.size(360.dp, 400.dp).background(stageColor).testTag("stage"), contentAlignment = Alignment.Center) {
                val m = Modifier.aspectRatio(videoAspect, matchHeightConstraintsFirst = videoAspect < 1f).background(videoColor).testTag("video")
                Box(m) {
                    if (clipped) VideoRectCanvas(Modifier.fillMaxSize()) { drawBlurShapes(shapes, selected, false, label) }
                    else Canvas(Modifier.fillMaxSize()) { drawBlurShapes(shapes, selected, false, label) }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun check(name: String, aspect: Float) {
        stage(aspect, clipped = true, selected = 7)
        rule.onRoot().captureRoboImage(File(out, "after-$name.png").path)
        val stageNode = rule.onNodeWithTag("stage")
        val png = File(out, "pixels-$name.png")
        stageNode.captureRoboImage(png.path)
        val bmp = android.graphics.BitmapFactory.decodeFile(png.path)
        val v = rule.onNodeWithTag("video").fetchSemanticsNode().boundsInRoot
        val s = stageNode.fetchSemanticsNode().boundsInRoot
        var outside = 0
        var inside = 0
        for (y in 0 until bmp.height) for (x in 0 until bmp.width) {
            val px = bmp.getPixel(x, y)
            val inVideo = x + s.left >= v.left + 1 && x + s.left < v.right - 1 && y + s.top >= v.top + 1 && y + s.top < v.bottom - 1
            val nearEdge = !inVideo && x + s.left >= v.left - 1 && x + s.left < v.right + 1 && y + s.top >= v.top - 1 && y + s.top < v.bottom + 1
            if (inVideo) { if (px != videoColor.toArgb()) inside++ }
            else if (!nearEdge && px != stageColor.toArgb()) outside++
        }
        assertEquals("$name: pixels drawn outside the video's rect", 0, outside)
        assertTrue("$name: the shapes inside the video are drawn", inside > 500)
    }

    @Test fun portraitVideoDrawsNothingInTheBars() = check("portrait-9x16", 9f / 16f)
    @Test fun landscapeVideoDrawsNothingInTheBars() = check("landscape-16x9", 16f / 9f)

    /** The old canvas, for the "before" picture (and proof that the test sees the bug). */
    @Test fun theOldUnclippedCanvasLeaksIntoTheBars() {
        stage(9f / 16f, clipped = false, selected = 7)
        rule.onRoot().captureRoboImage(File(out, "before-portrait-9x16.png").path)
        val png = File(out, "pixels-old.png")
        rule.onNodeWithTag("stage").captureRoboImage(png.path)
        val bmp = android.graphics.BitmapFactory.decodeFile(png.path)
        val v = rule.onNodeWithTag("video").fetchSemanticsNode().boundsInRoot
        val s = rule.onNodeWithTag("stage").fetchSemanticsNode().boundsInRoot
        var leaked = 0
        for (y in 0 until bmp.height) for (x in 0 until bmp.width)
            if (x + s.left >= v.right + 2 && bmp.getPixel(x, y) != stageColor.toArgb()) leaked++
        assertTrue("the unclipped canvas should leak (else the test proves nothing)", leaked > 0)
    }
}
