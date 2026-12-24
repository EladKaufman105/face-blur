package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.edit.BlurFacts
import com.elad.faceblur.edit.StripFix
import com.elad.faceblur.edit.blurStatusOf
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.prefs.ThemeMode
import com.elad.faceblur.template.BuiltInTemplates
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The editor-first screens on the JVM: the status line in each of its states, the label on the picture while faces are first
 * searched, the one-time hint and the template sheet (the real composables; the video and the timeline are stand-ins).
 * The pictures go to app/build/shots.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class EditorFirstShotsTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() { I18n.lang = Lang.HE }

    private fun show(hebrew: Boolean = true, content: @Composable () -> Unit) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FaceBlurTheme(ThemeMode.DARK) {
                CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Surface(color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
        rule.mainClock.advanceTimeBy(1500)
    }

    private fun shot(name: String) = rule.onRoot().captureRoboImage("build/shots/$name.png")

    /** Every state the line has, in the order a video can meet them. */
    private val states = listOf(
        BlurFacts(searched = false, wanted = false),
        BlurFacts(searched = false, wanted = true, detecting = 0f),
        BlurFacts(searched = false, wanted = true, detecting = 0.42f),
        BlurFacts(searched = true, wanted = true, blurs = 3, blursOn = 3, people = 3, peopleBlurred = 3),
        BlurFacts(searched = true, wanted = true, blurs = 3, blursOn = 2, people = 3, peopleBlurred = 2),
        BlurFacts(searched = true, wanted = true, blurs = 3, blursOn = 3, people = 3, peopleBlurred = 3, lowConfidence = true),
        BlurFacts(searched = true, wanted = true),
        BlurFacts(searched = true, wanted = true, blurs = 2, people = 2),
        BlurFacts(searched = false, wanted = true),
        BlurFacts(searched = false, wanted = true, failed = true),
        BlurFacts(searched = false, wanted = true, blurs = 1, blursOn = 1, people = 1, peopleBlurred = 1),
        BlurFacts(searched = false, wanted = false, blurs = 1, blursOn = 1, people = 1, peopleBlurred = 1),
    )

    @Composable
    private fun AllStates() {
        Column(Modifier.fillMaxSize()) { for (f in states) StatusStrip(blurStatusOf(f), onFix = {}) }
    }

    @Test fun statesHe() { show { AllStates() }; shot("20-strip-he-360x640") }

    @Test fun statesEn() { show(hebrew = false) { AllStates() }; shot("21-strip-en-360x640") }

    @Test fun offHasOneButtonThatTurnsItOn() {
        var tapped: StripFix? = null
        show { StatusStrip(blurStatusOf(BlurFacts(searched = false, wanted = false)), onFix = { tapped = it }) }
        rule.onNodeWithTag(Tags.STATUS_FIX).assertHasClickAction()
        val b = rule.onNodeWithTag(Tags.STATUS_FIX).getBoundsInRoot()
        assertTrue("a touch target", (b.bottom - b.top).value >= 44f && (b.right - b.left).value >= 44f)
        rule.onNodeWithTag(Tags.STATUS_FIX).performClick()
        assertEquals(StripFix.DETECT, tapped)
    }

    private val whole = BlurFacts(searched = true, wanted = true, blurs = 3, blursOn = 3, people = 3, peopleBlurred = 3)

    /** The "check" notices beside a running task: suspected holes (several, one) and a lighter detection, each with its close button. */
    private fun notices(name: String, hebrew: Boolean, fontScale: Float = 1f) {
        org.robolectric.RuntimeEnvironment.setFontScale(fontScale)
        show(hebrew) {
            Column(Modifier.fillMaxSize()) {
                StatusStrip(blurStatusOf(whole.copy(holes = 3)), onFix = {}, tasks = listOf(com.elad.faceblur.edit.detectionTask(0.4f)))
                StatusStrip(blurStatusOf(whole.copy(holes = 1)), onFix = {})
                StatusStrip(blurStatusOf(whole.copy(lowConfidence = true)), onFix = {})
            }
        }
        shot(name)
    }

    @Test fun noticeHe() = notices("33-check-notice-he-360x640", true)

    @Test fun noticeEn() = notices("34-check-notice-en-360x640", false)

    @Test fun noticeLargeFont() = notices("35-check-notice-he-font13-360x640", true, 1.3f)

    @Test
    fun theNoticeHasACloseButton() {
        var tapped: StripFix? = null
        show { StatusStrip(blurStatusOf(whole.copy(holes = 2)), onFix = { tapped = it }) }
        val b = rule.onNodeWithTag(Tags.STATUS_CLOSE).assertHasClickAction().getBoundsInRoot()
        assertTrue("a touch target", (b.bottom - b.top).value >= 44f && (b.right - b.left).value >= 44f)
        rule.onNodeWithTag(Tags.STATUS_CLOSE).performClick()
        assertEquals(StripFix.CLOSE_CHECK, tapped)
        rule.onNodeWithTag(Tags.STATUS_FIX).performClick()
        assertEquals(StripFix.NEXT_HOLE, tapped)
    }

    @Test
    fun whatSaysFacesAreNotBlurredCannotBeClosed() {
        show {
            Column {
                for (f in listOf(
                    whole.copy(blursOn = 0, peopleBlurred = 0, checkDone = true),
                    whole.copy(blursOn = 2, peopleBlurred = 2, checkDone = true),
                    BlurFacts(searched = false, wanted = true, failed = true, checkDone = true),
                    BlurFacts(searched = false, wanted = true, blurs = 1, blursOn = 1, people = 1, peopleBlurred = 1, checkDone = true),
                )) StatusStrip(blurStatusOf(f), onFix = {})
            }
        }
        rule.onNodeWithTag(Tags.STATUS_CLOSE).assertDoesNotExist()
    }

    @Composable
    private fun Phone() {
        val scheme = MaterialTheme.colorScheme
        PhoneSheetLayout(
            state = SheetState(SheetSnap.PEEK),
            keyboard = false,
            topBar = { Box(Modifier.fillMaxWidth().height(48.dp).background(scheme.surface)) },
            video = { m ->
                Box(m.fillMaxWidth().background(Color.Black), Alignment.Center) { Picture(9f / 16f); NotYetBlurred(modifier = Modifier.matchParentSize()) }
            },
            transport = { Box(Modifier.fillMaxWidth().height(48.dp).background(scheme.surface)) },
            timeline = { _, h -> Box(Modifier.fillMaxWidth().height(h).background(scheme.surfaceContainerLow)) },
            alert = {},
            groups = { Box(Modifier.fillMaxWidth().height(56.dp).background(scheme.surfaceContainerHigh)) },
            body = { Text("") },
            status = { StatusStrip(blurStatusOf(BlurFacts(searched = false, wanted = true, detecting = 0.42f)), onFix = {}) },
            stageExtra = { EditorHint(onDismiss = {}) },
        )
    }

    /** A stand-in for the video's own frame ([aspect]: width over height). */
    @Composable
    private fun Picture(aspect: Float) {
        Box(Modifier.aspectRatio(aspect).background(Brush.verticalGradient(listOf(Color(0xFFE8E2D0), Color(0xFF5B7A8C)))))
    }

    private fun phone(name: String, hebrew: Boolean) {
        show(hebrew) { Phone() }
        shot(name)
        val video = rule.onNodeWithTag("sheet.video").getBoundsInRoot()
        val strip = rule.onNodeWithTag(Tags.STATUS_STRIP).getBoundsInRoot()
        assertTrue("the line is under the video, never over it", strip.top.value >= video.bottom.value - 0.5f)
        val label = rule.onNodeWithTag(Tags.NOT_YET_BLURRED).assertIsDisplayed().getBoundsInRoot()
        assertTrue("the label is on the video's stage", label.top.value >= video.top.value && label.bottom.value <= video.bottom.value)
        assertTrue("two or three lines, a narrow video does not squeeze it", (label.bottom - label.top).value <= 80f && (label.right - label.left).value >= 200f)
    }

    @Test fun searchingHe() = phone("22-searching-he-360x640", true)

    @Test fun searchingEn() = phone("23-searching-en-360x640", false)

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun searchingHeTall() = phone("24-searching-he-412x915", true)

    @Composable
    private fun Sheet() {
        val rows = BuiltInTemplates.all.map { templateRow(it) }
        TemplateSheetContent(rows, rows.firstOrNull { it.blurs }?.id, {}, emptyList(), {}, {}, {}, Modifier.padding(top = Space.M))
    }

    @Test fun templatesHe() { show { Sheet() }; shot("25-templates-he-360x640") }

    @Test fun templatesEn() { show(hebrew = false) { Sheet() }; shot("26-templates-en-360x640") }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun templatesHeTall() { show { Sheet() }; shot("27-templates-he-412x915") }

    /** A wide video on a narrow phone, and the full screen with its controls: the label is whole, at the top, clear of the bars. */
    private fun wide(name: String, hebrew: Boolean) {
        show(hebrew) { Box(Modifier.fillMaxWidth().background(Color.Black)) { Picture(16f / 9f); NotYetBlurred(modifier = Modifier.matchParentSize()) } }
        rule.onNodeWithText(if (hebrew) "הפנים עוד לא טושטשו · הטשטוש יופיע בסיום" else "Faces aren't blurred yet · the blur appears when it's done").assertIsDisplayed()
        shot(name)
    }

    @Test fun notYetBlurredWideHe() = wide("29-not-yet-blurred-wide-he-360x640", true)

    @Test fun notYetBlurredWideEn() = wide("30-not-yet-blurred-wide-en-360x640", false)

    private fun full(name: String, hebrew: Boolean) {
        show(hebrew) {
            Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
                Picture(9f / 16f)
                NotYetBlurred(full = true, modifier = Modifier.matchParentSize())
                FullPreviewControls(true, true, 0.25f, "0:03 / 0:12", {}, {}, {})
            }
        }
        val label = rule.onNodeWithTag(Tags.NOT_YET_BLURRED).assertIsDisplayed().getBoundsInRoot()
        val exit = rule.onNodeWithTag(Tags.FULL_EXIT).getBoundsInRoot()
        assertTrue("under the exit button", label.top.value >= exit.bottom.value - 0.5f)
        shot(name)
    }

    @Test fun notYetBlurredFullHe() = full("31-not-yet-blurred-full-he-360x640", true)

    @Test fun notYetBlurredFullEn() = full("32-not-yet-blurred-full-en-360x640", false)

    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    @Test fun originalNotice() {
        show {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.S)) {
                Box(Modifier.fillMaxWidth().height(200.dp).background(MaterialTheme.colorScheme.surfaceContainer), Alignment.TopCenter) { OriginalNotice() }
                EditorHint(onDismiss = {})
            }
        }
        shot("28-original-notice-he")
    }
}
