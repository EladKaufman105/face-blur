package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.edit.EditShape
import com.elad.faceblur.edit.liveBlurRunning
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The full-screen preview where the GPU effect failed on the device (effects level 2: the plain video): the blurs are solid shapes, not
 * nothing, and "the live blur is running" is [liveBlurRunning] (available and no failed effect), not just "available". And what a tap on the
 * timeline inside a cut goes to ([cutBarKey]): a sound, subtitle or clip under the finger wins; the cut's bar opens at its edge only.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class FullScreenFallbackTest {
    @get:Rule val rule = createComposeRule()
    private val out = File("build/overlay-shots").also { it.mkdirs() }

    @Test fun liveBlurIsNotRunningOnceItsEffectFailed() {
        assertTrue(liveBlurRunning(previewAvailable = true, effectsLevel = 0))
        assertTrue(liveBlurRunning(previewAvailable = true, effectsLevel = 1))
        assertFalse("level 2 is the plain video", liveBlurRunning(previewAvailable = true, effectsLevel = 2))
        assertFalse(liveBlurRunning(previewAvailable = false, effectsLevel = 0))
        assertFalse(liveBlurRunning(previewAvailable = false, effectsLevel = 2))
    }

    @Test fun solidShapesAreDrawnWhereTheBlurCannotBe() {
        val shapes = listOf(EditShape(1, 0.5f, 0.5f, 0.2f, 0.1f, false))
        rule.setContent {
            Box(Modifier.size(200.dp, 200.dp).background(Color.Black).testTag("v")) {
                VideoRectCanvas(Modifier.fillMaxSize()) { drawSolidBlurShapes(shapes) }
            }
        }
        rule.waitForIdle()
        val png = File(out, "solid-fallback.png")
        rule.onNodeWithTag("v").captureRoboImage(png.path)
        val bmp = android.graphics.BitmapFactory.decodeFile(png.path)
        assertEquals("the shape's centre is the solid colour", SolidBlur.toArgb(), bmp.getPixel(bmp.width / 2, bmp.height / 2))
        assertEquals("outside the shape is the picture", Color.Black.toArgb(), bmp.getPixel(3, 3))
    }

    @Test fun aSoundACueOrAClipUnderTheFingerWinsInsideACut() {
        val any = { 1000L }
        val edge = { null as Long? }
        assertEquals("the filmstrip or an empty lane: the cut's bar", 1000L, cutBarKey(false, false, false, any, edge))
        assertNull("a clip under the finger", cutBarKey(false, false, true, any, edge))
        assertNull("a subtitle under the finger", cutBarKey(false, true, false, any, edge))
        assertNull("a sound under the finger", cutBarKey(true, false, false, any, edge))
        assertEquals("at the cut's edge the bar opens even over a clip", 1000L, cutBarKey(false, false, true, any, { 1000L }))
    }
}
