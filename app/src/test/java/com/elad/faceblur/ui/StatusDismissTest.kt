package com.elad.faceblur.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.edit.BlurFacts
import com.elad.faceblur.edit.BlurStatus
import com.elad.faceblur.edit.StripFix
import com.elad.faceblur.edit.blurStatusOf
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The status line's "protected" thrown away, sideways or by its X: only that state, and the closable notices, can be. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class StatusDismissTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() { I18n.lang = Lang.HE }

    private val whole = BlurFacts(searched = true, wanted = true, blurs = 3, blursOn = 3, people = 3, peopleBlurred = 3)
    private var facts by mutableStateOf(whole)
    private val tapped = mutableListOf<StripFix>()

    /** The line as the editor shows it: thrown away, it is remembered in the facts. */
    private fun show(hebrew: Boolean = true, still: Boolean = false) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        rule.setContent {
            FaceBlurTheme(ThemeMode.DARK) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalReducedMotion provides still,
                ) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Column {
                            StatusStrip(
                                blurStatusOf(facts),
                                onFix = { fix ->
                                    tapped += fix
                                    if (fix == StripFix.CLOSE_OK) facts = facts.copy(okDone = true)
                                    if (fix == StripFix.CLOSE_CHECK) facts = facts.copy(checkDone = true)
                                },
                                okDone = facts.okDone,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun line() = rule.onNodeWithTag(Tags.STATUS_STRIP)

    /** A finger from the middle of the line, [part] of its width to the side (down by [down] of its height), in [ms]. */
    private fun finger(part: Float, down: Float = 0f, ms: Long = 200) {
        line().performTouchInput { swipe(center, center + Offset(width * part, height * down), ms) }
        rule.waitForIdle()
    }

    private fun throwsAway(part: Float, hebrew: Boolean, still: Boolean = false) {
        show(hebrew, still)
        finger(part)
        assertEquals(listOf(StripFix.CLOSE_OK), tapped)
        line().assertDoesNotExist()
    }

    @Test fun swipedLeftRightToLeft() = throwsAway(-0.6f, hebrew = true)

    @Test fun swipedRightRightToLeft() = throwsAway(0.6f, hebrew = true)

    @Test fun swipedLeftLeftToRight() = throwsAway(-0.6f, hebrew = false)

    @Test fun swipedRightLeftToRight() = throwsAway(0.6f, hebrew = false)

    @Test fun swipedWithMotionReduced() = throwsAway(-0.6f, hebrew = true, still = true)

    @Test fun aTapAShortSwipeAndAVerticalMoveLeaveIt() {
        show()
        line().performClick()
        finger(0.15f, ms = 2000)
        finger(-0.15f, ms = 2000)
        finger(0.05f, down = 3f)
        finger(0f, down = -3f)
        assertEquals(emptyList<StripFix>(), tapped)
        line().assertExists()
    }

    @Test fun theCloseButtonDoesTheSameAndAddsNoHeight() {
        show()
        val b = line().getBoundsInRoot()
        assertEquals(48f, (b.bottom - b.top).value, 0.5f)
        rule.onNodeWithTag(Tags.STATUS_CLOSE).performClick()
        rule.waitForIdle()
        assertEquals(listOf(StripFix.CLOSE_OK), tapped)
        line().assertDoesNotExist()
    }

    @Test fun aClosableNoticeIsSwipedAsItsButtonClosesIt() {
        facts = whole.copy(lowConfidence = true)
        show()
        finger(0.6f)
        assertEquals(listOf(StripFix.CLOSE_CHECK), tapped)
        // "Protected" stands in its place.
        line().assertExists()
        rule.onNodeWithTag(Tags.STATUS_FIX).assertDoesNotExist()
    }

    /** Privacy: thrown away hides "protected" and nothing else, and what has no close button can't be thrown. */
    @Test fun everyOtherStateShowsAndStays() {
        facts = whole.copy(okDone = true)
        // (Still: a running detection's icon never stops moving.)
        show(still = true)
        line().assertDoesNotExist()
        // Off has no line at all.
        facts = BlurFacts(searched = false, wanted = false)
        rule.waitForIdle()
        line().assertDoesNotExist()
        for (f in listOf(
            BlurFacts(searched = false, wanted = true, detecting = 0.4f),
            BlurFacts(searched = false, wanted = true),
            BlurFacts(searched = false, wanted = true, failed = true),
            whole.copy(blursOn = 0, peopleBlurred = 0),
            whole.copy(blurs = 0, blursOn = 0, people = 0, peopleBlurred = 0),
            whole.copy(blursOn = 2, peopleBlurred = 2),
            whole.copy(searched = false),
            whole.copy(holes = 2),
            whole.copy(lowConfidence = true),
        )) {
            facts = f.copy(okDone = true)
            rule.waitForIdle()
            line().assertExists()
            val closable = (blurStatusOf(f) as? BlurStatus.Check)?.closable == true
            if (!closable) {
                finger(-0.6f)
                finger(0.6f)
                line().assertExists()
                rule.onNodeWithTag(Tags.STATUS_CLOSE).assertDoesNotExist()
            }
        }
        assertEquals(emptyList<StripFix>(), tapped)
        facts = whole.copy(okDone = true)
        rule.waitForIdle()
        line().assertDoesNotExist()
    }

    /** A warning that arrives under a finger that is throwing "protected" away is not moved or hidden by it. */
    @Test fun aWarningThatArrivesMidSwipeStays() {
        show()
        line().performTouchInput { down(center); moveBy(Offset(-width * 0.6f, 0f)) }
        facts = whole.copy(blursOn = 2, peopleBlurred = 2)
        rule.waitForIdle()
        line().performTouchInput { moveBy(Offset(-width * 0.1f, 0f)); up() }
        rule.waitForIdle()
        assertEquals(emptyList<StripFix>(), tapped)
        line().assertExists()
    }

    /** A notice about other places is another notice: the swipe under way closes nothing, and the new line stands whole. */
    private fun placesChangeMidSwipe(to: BlurFacts) {
        facts = whole.copy(holes = 1, places = listOf(3))
        show()
        val at = line().getBoundsInRoot()
        line().performTouchInput { down(center); moveBy(Offset(-width * 0.6f, 0f)) }
        rule.waitForIdle()
        assertNotEquals(at.left, line().getBoundsInRoot().left)
        facts = to
        rule.waitForIdle()
        line().performTouchInput { moveBy(Offset(-width * 0.1f, 0f)); up() }
        rule.waitForIdle()
        assertEquals(emptyList<StripFix>(), tapped)
        assertStandsAt(at)
    }

    /** The line where it stood, side to side (another notice's words may be taller). */
    private fun assertStandsAt(at: DpRect) {
        val now = line().getBoundsInRoot()
        assertEquals(at.left to at.right, now.left to now.right)
    }

    @Test fun morePlacesMidDragCloseNothing() = placesChangeMidSwipe(whole.copy(holes = 3, places = listOf(3, 7, 9)))

    @Test fun otherPlacesMidDragCloseNothing() = placesChangeMidSwipe(whole.copy(holes = 1, places = listOf(7)))

    @Test fun otherPlacesDuringTheSlideOutCloseNothing() {
        facts = whole.copy(holes = 1, places = listOf(3))
        show()
        val at = line().getBoundsInRoot()
        rule.mainClock.autoAdvance = false
        line().performTouchInput { swipe(center, center + Offset(-width * 0.6f, 0f), 200) }
        // (Let go, and on its way out.)
        rule.mainClock.advanceTimeBy(64)
        assertNotEquals(at.left, line().getBoundsInRoot().left)
        facts = whole.copy(holes = 1, places = listOf(7))
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertEquals(emptyList<StripFix>(), tapped)
        assertStandsAt(at)
    }

    private fun midSwipe(name: String, hebrew: Boolean) {
        show(hebrew)
        line().performTouchInput { down(center); moveBy(Offset(-width * 0.25f, 0f)) }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test fun pictureHe() = midSwipe("36-status-mid-swipe-he-360x640", true)

    @Test fun pictureEn() = midSwipe("37-status-mid-swipe-en-360x640", false)
}
