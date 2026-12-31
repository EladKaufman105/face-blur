package com.elad.faceblur.ui

import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** The questions' sheet: back is the leaving answer, one tap gives one answer; its pictures in app/build/shots. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class AskSheetTest {
    @get:Rule val rule = createComposeRule()

    private val answers = mutableListOf<String>()
    private var open by mutableStateOf(true)

    @After fun reset() { I18n.lang = Lang.HE }

    @Composable
    private fun Themed(theme: ThemeMode, content: @Composable () -> Unit) {
        FaceBlurTheme(theme) {
            CompositionLocalProvider(LocalLayoutDirection provides if (I18n.lang == Lang.RU) LayoutDirection.Ltr else LayoutDirection.Rtl) {
                Box(Modifier) { content() }
            }
        }
    }

    private fun question(theme: ThemeMode = ThemeMode.DARK) {
        rule.setContent {
            Themed(theme) {
                if (open) {
                    AskSheet(
                        t("להוריד בחבילת הגלישה?"),
                        onDismiss = { answers += "dismiss"; open = false },
                        leave = Answer(t("חכה ל-Wi-Fi")) { answers += "leave" },
                        go = Answer(t("הורד עכשיו")) { answers += "go" },
                        text = t("ההורדה היא %s. ברשת סלולרית זה עלול לעלות כסף.").format(modelSize(30_600_000L)),
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun click(text: String) = rule.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun backIsTheWayOutAndNeverTheOtherAnswer() {
        question()
        rule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(listOf("dismiss"), answers)
    }

    @Test
    fun aSecondTapBeforeTheSheetIsGoneDoesNothing() {
        question()
        rule.mainClock.autoAdvance = false
        click("הורד עכשיו")
        click("הורד עכשיו")
        click("חכה ל-Wi-Fi")
        assertEquals(listOf("go"), answers)
        // A question that is still there a moment later can be answered again.
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        click("חכה ל-Wi-Fi")
        assertEquals(listOf("go", "leave"), answers)
    }

    @Test
    fun theAnswersAreSideBySideTheLeavingOneFirst() {
        question()
        val leave = rule.onNodeWithText("חכה ל-Wi-Fi").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).getBoundsInRoot()
        val go = rule.onNodeWithText("הורד עכשיו").getBoundsInRoot()
        assertEquals(leave.top, go.top)
        // Right to left: the start is the right side.
        assertTrue(leave.left > go.left)
        rule.onNodeWithTag(Tags.ASK_SHEET).captureRoboImage("build/shots/00-0-0-0-0-0-0-a-ask-he-dark.png")
    }

    @Test
    fun light() {
        question(ThemeMode.LIGHT)
        rule.onNodeWithTag(Tags.ASK_SHEET).captureRoboImage("build/shots/00-0-0-0-0-0-0-b-ask-he-light.png")
    }

    /** Large text and long words: the answers stack, the leaving one at the bottom. */
    @Test
    fun largeTextStacksTheAnswers() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        question()
        val leave = rule.onNodeWithText("חכה ל-Wi-Fi").getBoundsInRoot()
        val go = rule.onNodeWithText("הורד עכשיו").getBoundsInRoot()
        assertTrue(leave.top >= go.bottom)
        rule.onNodeWithTag(Tags.ASK_SHEET).captureRoboImage("build/shots/00-0-0-0-0-0-0-c-ask-he-2x.png")
    }

    /** Three answers ("Save the changes?"), in Russian; a disabled one stays disabled. */
    @Test
    fun threeAnswers() {
        I18n.lang = Lang.RU
        rule.setContent {
            Themed(ThemeMode.DARK) {
                AskSheet(
                    t("לשמור את השינויים?"),
                    onDismiss = {},
                    leave = Answer(t("המשך לערוך")) {},
                    go = Answer(t("שמור"), enabled = false) {},
                    discard = Answer(t("בטל שינויים")) {},
                    text = t("עשית שינויים בתבנית שלא נשמרו."),
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(t("שמור")).assertIsNotEnabled()
        rule.onNodeWithTag(Tags.ASK_SHEET).captureRoboImage("build/shots/00-0-0-0-0-0-0-d-ask-ru-three.png")
    }

    @Test
    fun aMessageHasOneButton() {
        rule.setContent {
            Themed(ThemeMode.DARK) {
                if (open) AskSheet(t("ה-SRT לא נשמר"), onDismiss = { open = false }, leave = Answer(t("סגור")) { open = false })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("סגור").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.ASK_SHEET).assertDoesNotExist()
    }
}
