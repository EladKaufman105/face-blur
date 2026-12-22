package com.elad.faceblur.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertHasClickAction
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
 * The editor-first screens on the JVM: the status line in each of its states, the cover over the picture while faces are first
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
        BlurFacts(searched = true, wanted = true, blurs = 3, blursOn = 3, people = 3, peopleBlurred = 3, grouping = 0.6f),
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

    @Composable
    private fun Phone() {
        val scheme = MaterialTheme.colorScheme
        PhoneSheetLayout(
            state = SheetState(SheetSnap.PEEK),
            keyboard = false,
            topBar = { Box(Modifier.fillMaxWidth().height(48.dp).background(scheme.surface)) },
            video = { m ->
                Box(m.fillMaxWidth().background(scheme.surfaceContainer), Alignment.Center) { SearchingCover() }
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

    private fun phone(name: String, hebrew: Boolean) {
        show(hebrew) { Phone() }
        shot(name)
        val video = rule.onNodeWithTag("sheet.video").getBoundsInRoot()
        val strip = rule.onNodeWithTag(Tags.STATUS_STRIP).getBoundsInRoot()
        assertTrue("the line is under the video, never over it", strip.top.value >= video.bottom.value - 0.5f)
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

    /** The picture while the search runs and the preview plays: the frame it has not reached is dark blocks (drawn by the effect; a stand-in here) with the line over it. */
    @Composable
    private fun PlayingCovered() {
        Box(Modifier.fillMaxWidth().height(360.dp).background(androidx.compose.ui.graphics.Color(0xFF1F1F1F)), Alignment.Center) {
            SearchingHere()
        }
    }

    @Test fun searchingHereHe() {
        show { PlayingCovered() }
        rule.onNodeWithText("עדיין מחפש פנים כאן").assertExists()
        shot("29-searching-here-he-360x640")
    }

    @Test fun searchingHereEn() {
        show(hebrew = false) { PlayingCovered() }
        rule.onNodeWithText("Still finding faces here").assertExists()
        shot("30-searching-here-en-360x640")
    }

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
