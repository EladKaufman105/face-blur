package com.elad.faceblur.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.TimedWord
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.subs.ModelManager
import com.elad.faceblur.subs.SubtitleStyle
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The "Google Translate" credit beside machine translations, on a 360 dp phone, in both languages and at twice the text size. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class TranslateCreditTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File("build/shots").also { it.mkdirs() }

    @After fun reset() { I18n.lang = Lang.HE }

    private var hebrew by mutableStateOf(true)
    private var font by mutableFloatStateOf(1f)

    private fun controller(translation: String = "Hello everyone"): EditorController {
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0)
        session.model.setSentences(listOf(NewCue(1000, 3400, "שלום לכולם", translation, "he", listOf(TimedWord(1000, 1400), TimedWord(3000, 3400)))))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), context, ModelManager(context))
    }

    private fun show(content: @Composable () -> Unit) {
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(
                LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(density, font),
            ) {
                EditorTheme { key(hebrew, font) { Surface(color = MaterialTheme.colorScheme.surfaceContainer) { content() } } }
            }
        }
    }

    private fun each(block: (String) -> Unit) {
        for (he in listOf(true, false)) for (scale in listOf(1f, 2f)) {
            rule.runOnIdle {
                I18n.lang = if (he) Lang.HE else Lang.EN
                hebrew = he
                font = scale
            }
            rule.waitForIdle()
            block("${if (he) "he" else "en"}-${scale.toInt()}x")
        }
    }

    private fun credits() = rule.onAllNodesWithTag(Tags.TRANSLATE_CREDIT).fetchSemanticsNodes().size

    /** Once, whole inside the screen's width. */
    private fun assertCredit(what: String) {
        assertEquals("$what: credits", 1, credits())
        val b = rule.onNodeWithTag(Tags.TRANSLATE_CREDIT).getUnclippedBoundsInRoot()
        assertTrue("$what: $b", b.left >= 0.dp && b.right <= 360.dp)
    }

    private fun lines(text: String): Int {
        val node = rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single().lineCount
    }

    @Test fun theListHasOneCreditInViewOverTheLines() {
        val ctrl = controller()
        show { AllSubtitlesPanel(ctrl) }
        rule.runOnIdle { ctrl.listEditor = true }
        each { what ->
            assertCredit(what)
            rule.onNodeWithTag(Tags.TRANSLATE_CREDIT).assertIsDisplayed()
            val credit = rule.onNodeWithTag(Tags.TRANSLATE_CREDIT).getUnclippedBoundsInRoot()
            val list = rule.onNodeWithTag(Tags.LINE_LIST).getUnclippedBoundsInRoot()
            assertTrue("$what: the credit $credit is not over the list $list", credit.bottom <= list.top)
            rule.onRoot().captureRoboImage(File(out, "credit-list-$what.png").path)
        }
    }

    @Test fun noTranslationNoCredit() {
        val ctrl = controller(translation = "")
        show { AllSubtitlesPanel(ctrl) }
        rule.runOnIdle { ctrl.listEditor = true }
        rule.waitForIdle()
        assertEquals(0, credits())
    }

    @Test fun theSubtitlesPanelNamesGoogleOnWhatStartsATranslation() {
        // One line translated and one not: the credit, and the button that translates the rest.
        val ctrl = controller()
        ctrl.model.setSentences(
            listOf(
                NewCue(1000, 3400, "שלום לכולם", "Hello everyone", "he", listOf(TimedWord(1000, 1400), TimedWord(3000, 3400))),
                NewCue(6000, 8400, "תודה", "", "he", listOf(TimedWord(6000, 8400))),
            ),
        )
        show { SubtitlesPanel(ctrl, ExportOptions(), {}) }
        each { what ->
            assertCredit(what)
            val action = t("השלמת תרגום עם Google")
            rule.onNodeWithText(action).performScrollTo()
            if (what.endsWith("1x")) assertEquals("$what: the action's name", 1, lines(action))
            rule.onRoot().captureRoboImage(File(out, "credit-action-$what.png").path)
        }
    }

    @Test fun theSelectedSubtitleHasTheCredit() {
        val ctrl = controller()
        ctrl.selectCue(ctrl.model.cues.first().id)
        show { PropertiesPanel(ctrl, busy = false, SubtitleStyle()) }
        each { what ->
            rule.onNodeWithTag(Tags.TRANSLATE_CREDIT).performScrollTo().assertIsDisplayed()
            assertCredit(what)
            rule.onRoot().captureRoboImage(File(out, "credit-selected-$what.png").path)
        }
    }

    @Test fun theSubtitleEditorDialogHasTheCredit() {
        val ctrl = controller()
        ctrl.selectCue(ctrl.model.cues.first().id)
        show { CueEditorDialog(ctrl) }
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.TRANSLATE_CREDIT).assertIsDisplayed()
        rule.onNode(isDialog()).captureRoboImage(File(out, "credit-dialog-he-1x.png").path)
    }

    @Test fun aTapOnTheCreditSaysGooglesDisclaimer() {
        show { TranslateCredit() }
        rule.onNodeWithTag(Tags.TRANSLATE_CREDIT).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(GOOGLE_TRANSLATE_DISCLAIMER).assertExists()
        rule.onNode(isDialog()).captureRoboImage(File(out, "credit-about-he-1x.png").path)
    }
}
