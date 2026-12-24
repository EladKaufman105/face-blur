package com.elad.faceblur.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.prefs.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The X of a detection reminder: a full touch target that never makes its headline wrap where it did not, so its card stays as low as the X itself (a phone held sideways at a large font has no room to spare). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w640dp-h640dp-xhdpi")
class AlertCloseTest {
    @get:Rule val rule = createComposeRule()

    private var closable by mutableStateOf(false)
    private var closes = 0
    private val headline = "זיהוי מהיר: בקהל כדאי לבדוק"

    private fun show(width: Dp, height: Dp, font: Float) = rule.setContent {
        FaceBlurTheme(ThemeMode.DARK) {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalDensity provides Density(LocalDensity.current.density, font),
            ) {
                Box(Modifier.size(width, height)) {
                    AlertStrip(listOf(StripAlert(Tags.FAST_NOTICE, headline, onClose = if (closable) ({ closes++ }) else null)))
                }
            }
        }
    }

    private fun card(): Float {
        rule.waitForIdle()
        return rule.onNodeWithTag(Tags.FAST_NOTICE).getUnclippedBoundsInRoot().let { (it.bottom - it.top).value }
    }

    @Test fun noTallerOnAShortScreenAtTwiceTheFont() {
        // The width the emulator's landscape test really gets (EditorScreenTest).
        show(411.dp, 270.dp, 2f)
        val before = card()
        rule.runOnIdle { closable = true }
        val after = card()
        assertTrue("the headline is not on one line without the X: $before", before <= 49f)
        assertTrue("the X makes the card taller: $before, then $after", after <= 49f)
    }

    @Test fun aFullTouchTarget() {
        closable = true
        show(360.dp, 560.dp, 1f)
        assertTrue("the card is taller than the X: ${card()}", card() <= 49f)
        val x = rule.onNodeWithTag(Tags.FAST_NOTICE + ".close", useUnmergedTree = true)
        val b = x.getUnclippedBoundsInRoot()
        assertTrue("the X is small: $b", (b.right - b.left).value >= 47.5f && (b.bottom - b.top).value >= 47.5f)
        // At the card's end (the left side in Hebrew), whole inside it.
        val c = rule.onNodeWithTag(Tags.FAST_NOTICE).getUnclippedBoundsInRoot()
        assertEquals("the X is not at the card's end", c.left.value, b.left.value, 1f)
        assertTrue("the X is out of its card: $b in $c", b.top.value >= c.top.value - 0.6f && b.bottom.value <= c.bottom.value + 0.6f)
        // Near its top and its bottom edge too, over the card's padding.
        x.performTouchInput { down(Offset(width / 2f, 4f)); up() }
        x.performTouchInput { down(Offset(width / 2f, height - 4f)); up() }
        rule.runOnIdle { assertEquals(2, closes) }
    }
}
