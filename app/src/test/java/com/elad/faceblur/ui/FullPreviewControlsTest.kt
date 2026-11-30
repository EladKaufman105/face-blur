package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The full-screen preview's controls ([FullPreviewControls]): exit, play / pause, a seek bar and the time are there; they hide when asked (the
 * preview hides them 2.5 s after the last touch while playing) and come back; the buttons call back; the labels are in Hebrew and English.
 * Shots go to app/build/full-preview-shots/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class FullPreviewControlsTest {
    @get:Rule val rule = createComposeRule()
    private val out = File("build/full-preview-shots").also { it.mkdirs() }
    @After fun reset() { I18n.lang = Lang.HE }

    private var visible by mutableStateOf(true)
    private var playing by mutableStateOf(false)
    private var exits = 0
    private var toggles = 0
    private var seeks = ArrayList<Float>()

    private fun show(hebrew: Boolean) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        rule.setContent {
            EditorTheme {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    FullPreviewControls(visible, playing, 0.25f, "0:03 / 0:12", { toggles++; playing = !playing }, { seeks += it }, { exits++ })
                }
            }
        }
        rule.waitForIdle()
    }

    @Test fun controlsShowHideAndCallBack() {
        show(hebrew = true)
        rule.onNodeWithTag(Tags.FULL_CONTROLS).assertIsDisplayed()
        rule.onNodeWithTag(Tags.FULL_EXIT).assertIsDisplayed()
        rule.onNodeWithTag(Tags.FULL_PLAY).assertIsDisplayed()
        rule.onNodeWithTag(Tags.FULL_SEEK).assertIsDisplayed()
        rule.onNodeWithTag(Tags.FULL_TIME).assertTextEquals("0:03 / 0:12")
        rule.onRoot().captureRoboImage(File(out, "controls-he.png").path)
        rule.onNodeWithTag(Tags.FULL_PLAY).performClick()
        rule.waitForIdle()
        assertEquals(1, toggles)
        rule.onNodeWithTag(Tags.FULL_EXIT).performClick()
        assertEquals(1, exits)
        // Hidden (the preview does this 2.5 s after the last touch while playing), and back.
        visible = false
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.FULL_CONTROLS).assertDoesNotExist()
        visible = true
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.FULL_CONTROLS).assertIsDisplayed()
    }

    @Test fun english() {
        show(hebrew = false)
        rule.onNodeWithTag(Tags.FULL_EXIT).assertIsDisplayed()
        rule.onRoot().captureRoboImage(File(out, "controls-en.png").path)
    }
}
