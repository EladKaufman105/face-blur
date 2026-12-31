package com.elad.faceblur.ui

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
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
            CompositionLocalProvider(LocalLayoutDirection provides if (I18n.lang.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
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

    /** A finger at [at] in the question's window, as a real one: through the window, which is where the sheet watches them. */
    private fun finger(action: Int, at: Offset, downTime: Long) {
        rule.waitForIdle() // (the window laid out; the test's clock does not move)
        rule.runOnUiThread {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            ShadowDialog.getLatestDialog().window!!.decorView.dispatchTouchEvent(event)
            event.recycle()
        }
        rule.mainClock.advanceTimeByFrame()
    }

    private fun press(at: Offset, held: Long = 40) {
        val down = SystemClock.uptimeMillis()
        finger(MotionEvent.ACTION_DOWN, at, down)
        rule.mainClock.advanceTimeBy(held)
        finger(MotionEvent.ACTION_UP, at, down)
    }

    private var asked by mutableStateOf("לשמור SRT בלי הסתרה?")

    private fun srtQuestion(atOnce: Boolean) {
        rule.setContent {
            Themed(ThemeMode.DARK) {
                if (open) {
                    AskSheet(
                        t(asked),
                        onDismiss = { answers += "dismiss" },
                        leave = Answer(t("ביטול")) { answers += "leave" },
                        go = Answer(t("שמור")) { answers += "go" },
                        atOnce = atOnce,
                    )
                }
            }
        }
    }

    /** The question, shown and settled, then another in its place: a new one, with its answers where they were. */
    private fun askAnotherInPlace(atOnce: Boolean) {
        srtQuestion(atOnce)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        changeQuestion(100)
    }

    /** Another question in the same window, and [then] milliseconds of it. */
    private fun changeQuestion(then: Long) {
        val next = "להוריד בחבילת הגלישה?"
        asked = next
        rule.waitForIdle() // (the change reaches the composition; the frames that follow draw it)
        rule.mainClock.advanceTimeBy(then)
        rule.onNodeWithText(next).assertExists()
    }

    /**
     * The second tap of a double tap comes as the question appears: a press that goes down in its first 500 ms does nothing, however
     * late it lifts; one that goes down after them answers.
     */
    private fun aHeldPressFromTheFirstMoments(atOnce: Boolean) {
        askAnotherInPlace(atOnce)
        rule.waitForIdle()
        val go = rule.onNodeWithText("שמור").fetchSemanticsNode().boundsInWindow.center
        press(go, held = 600)
        rule.mainClock.advanceTimeBy(100)
        assertEquals(emptyList<String>(), answers)
        press(go)
        rule.mainClock.advanceTimeBy(100)
        assertEquals(listOf("go"), answers)
    }

    @Test fun aHeldPressFromTheFirstMomentsDoesNotAnswerASheet() = aHeldPressFromTheFirstMoments(atOnce = false)

    @Test fun aHeldPressFromTheFirstMomentsDoesNotAnswerACard() = aHeldPressFromTheFirstMoments(atOnce = true)

    /** The same outside the sheet: a tap on the scrim that started too early leaves the question there. */
    @Test
    fun aHeldPressOnTheScrimDoesNotCloseTheSheetEarly() {
        askAnotherInPlace(atOnce = false)
        val scrim = Offset(20f, 40f)
        press(scrim, held = 600)
        rule.mainClock.advanceTimeBy(600)
        assertEquals(emptyList<String>(), answers)
        press(scrim)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(listOf("dismiss"), answers)
    }

    /** A finger already down when a question takes another's place answers neither of them. */
    @Test
    fun aPressThatStartedOnTheQuestionBeforeDoesNotCount() {
        srtQuestion(atOnce = false)
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(600)
        rule.mainClock.autoAdvance = false
        val scrim = Offset(20f, 40f)
        val down = SystemClock.uptimeMillis()
        finger(MotionEvent.ACTION_DOWN, scrim, down)
        changeQuestion(600)
        finger(MotionEvent.ACTION_UP, scrim, down)
        rule.mainClock.advanceTimeBy(600)
        assertEquals(emptyList<String>(), answers)
    }

    /** An answer with no finger (the semantics' click) is not taken in the first moments either. */
    @Test
    fun anAnswerInTheFirstMomentsDoesNothing() {
        rule.mainClock.autoAdvance = false
        srtQuestion(atOnce = false)
        rule.mainClock.advanceTimeBy(100)
        click("שמור")
        click("ביטול")
        rule.mainClock.advanceTimeBy(300)
        click("שמור")
        assertEquals(emptyList<String>(), answers)
        rule.mainClock.advanceTimeBy(300)
        click("שמור")
        assertEquals(listOf("go"), answers)
    }

    /** A wait that a cancel must end at once is a plain dialog: Back is its dismissal, with nothing to animate first. */
    @Test
    fun aWaitIsDismissedAtOnce() {
        rule.setContent {
            Themed(ThemeMode.DARK) {
                AskSheet(null, onDismiss = { answers += "dismiss" }, leave = Answer(t("ביטול")) {}, atOnce = true) { Text(t("מחכה לתרגום…")) }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        assertEquals(listOf("dismiss"), answers)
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

    /**
     * The words run the way the app does, not the phone (here a left-to-right one): a button's label that mixes Hebrew or Arabic with
     * "Wi-Fi" once ran left to right in the question's sheet.
     */
    private fun wordsRunTheAppsWay(lang: Lang) {
        I18n.lang = lang
        val way = if (lang.rtl) ResolvedTextDirection.Rtl else ResolvedTextDirection.Ltr
        val title = t("להוריד בחבילת הגלישה?")
        val text = t("ההורדה היא %s. ברשת סלולרית זה עלול לעלות כסף.").format(modelSize(30_600_000L))
        val wait = t("חכה ל-Wi-Fi")
        val now = t("הורד עכשיו")
        rule.setContent {
            Themed(ThemeMode.DARK) {
                Column {
                    PanelButton(t("רק Wi-Fi"), {})
                    SmallButton(t("ממתין ל-Wi-Fi"), {})
                    ActionItem(null, t("כל הורדה מחכה ל-Wi-Fi."), {})
                }
                AskSheet(title, onDismiss = {}, leave = Answer(wait) {}, go = Answer(now) {}, text = text)
            }
        }
        rule.waitForIdle()
        for (words in listOf(title, text, wait, now, t("רק Wi-Fi"), t("ממתין ל-Wi-Fi"), t("כל הורדה מחכה ל-Wi-Fi."))) {
            val laid = laidOut(words)
            assertEquals(words, way, laid.getParagraphDirection(0))
        }
        // And what is seen: in a right-to-left label the Latin word, said last, is to the left of the first one.
        if (lang.rtl) {
            val laid = laidOut(wait)
            assertTrue(laid.getBoundingBox(wait.indexOf('W')).left < laid.getBoundingBox(0).left)
        }
    }

    private fun laidOut(words: String): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(words, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(out) }
        return out.single()
    }

    @Test fun hebrewRunsRightToLeft() = wordsRunTheAppsWay(Lang.HE)

    @Test fun arabicRunsRightToLeft() = wordsRunTheAppsWay(Lang.AR)

    @Test fun englishRunsLeftToRight() = wordsRunTheAppsWay(Lang.EN)

    @Test fun russianRunsLeftToRight() = wordsRunTheAppsWay(Lang.RU)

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
