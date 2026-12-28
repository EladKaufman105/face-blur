package com.elad.faceblur.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box as FaceBox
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
import com.elad.faceblur.pipeline.Watermark
import com.elad.faceblur.prefs.ThemeMode
import com.elad.faceblur.subs.ModelManager
import com.elad.faceblur.subs.SubtitleStyle
import com.elad.faceblur.template.BuiltInTemplates
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.TreeMap

/**
 * The buttons of the tool menus (PanelButtons.kt), on the real panels: screenshots (CI prints them, ci/print-shots.py) and the rules:
 * alternatives are equally wide, an action is a row over the whole width, and no name is clipped, also with large text.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h1100dp-xhdpi")
class PanelButtonsShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File("build/shots").also { it.mkdirs() }

    @After fun reset() { I18n.lang = Lang.HE }

    private fun controller(cues: Boolean = true): EditorController {
        val tracks = (0..2).map { k -> TreeMap<Int, FaceBox>().apply { for (f in 0..120) put(f, FaceBox(0.2f + 0.3f * k, 0.4f, 0.15f, 0.1f)) } }
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), tracks, 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0)
        if (cues) {
            session.model.setSentences(listOf(NewCue(1000, 3400, "שלום לכולם", "", "he", listOf(TimedWord(1000, 1400), TimedWord(3000, 3400)))))
        }
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), context, ModelManager(context))
    }

    private var font by mutableStateOf(1f)

    private fun show(he: Boolean = true, light: Boolean = false, scale: Float = 1f, content: @Composable () -> Unit) {
        I18n.lang = if (he) Lang.HE else Lang.EN
        font = scale
        val body: @Composable () -> Unit = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) { content() }
        }
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (he) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(LocalDensity.current.density, font),
                LocalSidePanel provides true,
            ) {
                if (light) FaceBlurTheme(ThemeMode.LIGHT) { body() } else EditorTheme { body() }
            }
        }
        rule.waitForIdle()
    }

    /** Named to be printed first: ci/print-shots.py prints a limited number. */
    private fun shoot(name: String) = rule.onRoot().captureRoboImage(File(out, "00-0-buttons-$name.png").path)

    private fun bounds(text: String): DpRect = rule.onNodeWithText(text).getBoundsInRoot()
    private val DpRect.w get() = (right - left).value
    private val DpRect.h get() = (bottom - top).value

    /** Side by side or one under the other, the alternatives are as wide and as tall as each other, and big enough to touch. */
    private fun assertPair(a: DpRect, b: DpRect) {
        assertEquals("equal widths", a.w, b.w, 1f)
        assertEquals("equal heights", a.h, b.h, 1f)
        assertTrue("48dp to touch", a.h >= 47.5f)
    }

    private fun assertNamedPair(a: String, b: String) {
        assertPair(bounds(a), bounds(b))
        assertWhole(a, b)
    }

    private fun assertRows(vararg texts: String) {
        for (text in texts) {
            val r = bounds(text)
            assertTrue("$text: a row over the whole width, not a button that hugs its text (${r.w})", r.w >= 300f)
            assertTrue("$text: at least 52dp (${r.h})", r.h >= 51.5f)
            assertWhole(text)
        }
    }

    /**
     * The names on the buttons are whole: no ellipsis, and no word broken across lines (what a squeezed button does). By the lines
     * themselves: the semantics' own overflow flag is set for texts that wrap their width.
     */
    private fun assertWhole(vararg names: String) {
        for (name in names) {
            val node = rule.onNode(hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            val results = mutableListOf<TextLayoutResult>()
            node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val r = results.single()
            for (i in 0 until r.lineCount) {
                assertFalse("cut with an ellipsis: $name", r.isLineEllipsized(i))
                if (i < r.lineCount - 1) assertTrue("a word broken across lines: $name", name[r.getLineEnd(i) - 1].isWhitespace())
            }
        }
    }

    // ------------------------------------------------------------------ faces

    private fun faces(name: String, he: Boolean = true, light: Boolean = false, scale: Float = 1f, merge: Boolean = false) {
        val ctrl = controller()
        show(he, light, scale) { Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.L)) { FacesList(ctrl) } }
        if (merge) {
            rule.onNodeWithText(t("מזג והפרד ידנית")).performClick()
            rule.waitForIdle()
        }
        shoot(name)
        assertOneLineTileNames()
        if (merge) {
            // The mode shows only its own two buttons and the way out.
            assertNamedPair(t("מזג"), t("הפרד"))
            assertTrue("done merging takes the width", bounds(t("סיום מיזוג")).w >= 300f)
            assertWhole(t("סיום מיזוג"))
            for (tag in listOf(Tags.FACE_ALL, Tags.FACE_NONE)) rule.onNodeWithTag(tag).assertDoesNotExist()
            for (text in listOf("אחד פנים של אותו אדם", "מזג והפרד ידנית", "זהה פנים שוב")) rule.onNodeWithText(t(text)).assertDoesNotExist()
        } else {
            assertPair(rule.onNodeWithTag(Tags.FACE_ALL).getBoundsInRoot(), rule.onNodeWithTag(Tags.FACE_NONE).getBoundsInRoot())
            assertWhole(t("הכל"), t("אף אחד"))
            assertRows(t("אחד פנים של אותו אדם"), t("מזג והפרד ידנית"), t("זהה פנים שוב"))
        }
    }

    /** The word on each face tile is one line, also with large text. */
    private fun assertOneLineTileNames() {
        val nodes = rule.onAllNodes(hasText(t("מטושטש")) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(3, nodes.size)
        for (node in nodes) {
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            assertEquals("a tile's word on one line", 1, results.single().lineCount)
        }
    }

    @Test fun facesHe() = faces("01-faces-he")
    @Test fun facesEn() = faces("02-faces-en", he = false)
    @Test fun facesLight() = faces("03-faces-light", light = true)
    /** A taller screen, so the whole list is on it with large text. */
    @Config(qualifiers = "w360dp-h2000dp-xhdpi")
    @Test fun facesLargeText() = faces("04-faces-large", scale = 1.8f)
    @Test fun facesMerge() = faces("05-faces-merge", merge = true)

    /** Privacy: where merging stops being possible (one blur left) the mode ends, and a tile turns its blur off and on again, as its hint says. */
    @Test fun mergeModeEndsWithOneBlurLeft() {
        val ctrl = controller()
        show { Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.L)) { FacesList(ctrl) } }
        rule.onNodeWithText(t("מזג והפרד ידנית")).performClick()
        rule.waitForIdle()
        val ids = ctrl.model.tracks.map { it.id }
        for (id in ids.drop(1)) rule.runOnUiThread { ctrl.select(id); ctrl.deleteSelected() }
        rule.waitForIdle()
        rule.onNodeWithText(t("סיום מיזוג")).assertDoesNotExist()
        rule.onNodeWithTag(Tags.FACE_TILE).performClick()
        rule.waitForIdle()
        assertEquals("a tap turns the blur off", 0, ctrl.model.blursOn)
        rule.onNodeWithTag(Tags.FACE_TILE).performClick()
        rule.waitForIdle()
        assertEquals("a tap turns it back on", 1, ctrl.model.blursOn)
        // Undo brings the other blurs back, not the mode.
        rule.runOnUiThread { repeat(4) { ctrl.undo() } }
        rule.waitForIdle()
        assertEquals(3, ctrl.model.tracks.size)
        rule.onNodeWithText(t("סיום מיזוג")).assertDoesNotExist()
    }

    /** The mode's row is at the foot of a long list: its hint and first tiles come into view. */
    @Config(qualifiers = "w360dp-h260dp-xhdpi")
    @Test fun mergeModeShowsItsTiles() {
        val ctrl = controller()
        show { Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.L)) { FacesList(ctrl) } }
        rule.onNodeWithText(t("מזג והפרד ידנית")).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(t("בחר שני אנשים שהם אותו אדם, או אדם אחד כדי להפריד אותו.")).assertIsDisplayed()
        rule.onAllNodes(androidx.compose.ui.test.hasTestTag(Tags.FACE_TILE))[0].assertIsDisplayed()
    }

    // ------------------------------------------------------------------ cut

    private fun cut(name: String, pending: Boolean, scale: Float = 1f) {
        val ctrl = controller()
        if (pending) ctrl.startCutHere()
        show(scale = scale) { CutPanel(ctrl) }
        shoot(name)
        assertRows(t("הסר \"אממ\" ו\"אה\""), t("חיתוך לפי הטקסט"))
        assertTrue("the main job takes the width", bounds(t("הסר שתיקות")).w >= 300f)
        assertWhole(t("הסר שתיקות"))
        if (pending) assertNamedPair(t("סיים כאן (%.1f שנ׳)").format(0f), t("ביטול"))
        else assertRows(t("התחל חיתוך כאן"))
    }

    @Test fun cutHe() = cut("06-cut", pending = false)
    @Test fun cutPending() = cut("07-cut-pending", pending = true)
    @Test fun cutLargeText() = cut("08-cut-large", pending = true, scale = 2f)

    // ------------------------------------------------------------------ picture

    @Test fun background() {
        val ctrl = controller()
        show { BackgroundPanel(ctrl) }
        shoot("09-background")
        assertTrue(bounds(t("זהה אנשים")).w >= 300f)
        assertWhole(t("זהה אנשים"))
    }

    @Test fun watermark() {
        show { WatermarkPanel(Watermark(image = true), {}, {}) }
        shoot("10-watermark")
    }

    // ------------------------------------------------------------------ subtitles

    private fun subtitles(name: String, cues: Boolean) {
        val ctrl = controller(cues)
        show { SubtitlesPanel(ctrl, ExportOptions(), {}) }
        shoot(name)
        // The rows are further down the page than a screen shows: each is scrolled to, then measured whole.
        fun rows(vararg texts: String) = texts.forEach { rule.onNodeWithText(it).performScrollTo(); assertRows(it) }
        rows(t("ייבוא קובץ SRT"))
        if (cues) rows(t("כל הכתוביות"), t("עיצוב"), t("שמור כתוביות (SRT)"), t("הוסף כתובית"), t("זיהוי דוברים")) else rows(t("או כתוב כתוביות בעצמך"))
    }

    @Test fun subtitlesMade() = subtitles("11-subtitles", cues = true)
    @Test fun subtitlesNew() = subtitles("12-subtitles-new", cues = false)

    @Test fun subtitlesList() {
        val ctrl = controller()
        show { AllSubtitlesPanel(ctrl) }
        rule.runOnIdle { ctrl.listEditor = true }
        rule.waitForIdle()
        shoot("13-subtitles-list")
        assertRows(t("שמור כתוביות (SRT)"), t("הוסף כתובית כאן"), t("חפש והחלף"))
    }

    // ------------------------------------------------------------------ the selection's panel

    private fun blur(name: String, scale: Float) {
        val ctrl = controller()
        ctrl.select(ctrl.model.tracks.first().id)
        show(scale = scale) { PropertiesPanel(ctrl, busy = false, SubtitleStyle()) }
        shoot(name)
        assertNamedPair(t("התחלה כאן"), t("סוף כאן"))
        assertNamedPair(t("עקוב אחורה"), t("עקוב קדימה"))
        assertNamedPair(t("פצל כאן"), t("מחק"))
    }

    @Test fun selectedBlur() = blur("14-selected-blur", 1f)
    @Test fun selectedBlurLargeText() = blur("15-selected-blur-large", 2f)

    @Test fun selectedSubtitle() {
        val ctrl = controller()
        ctrl.selectCue(ctrl.model.cues.first().id)
        show { PropertiesPanel(ctrl, busy = false, SubtitleStyle()) }
        shoot("16-selected-subtitle")
        assertNamedPair(t("התחלה כאן"), t("סוף כאן"))
        assertNamedPair(t("פצל כאן"), t("מזג"))
        assertNamedPair(t("מזג"), t("מחק"))
    }

    // ------------------------------------------------------------------ templates

    @Test fun templates() {
        val rows = BuiltInTemplates.all.map { templateRow(it) }
        show { TemplateSheetContent(rows, rows.first().id, {}, emptyList(), {}, {}, {}, Modifier.padding(top = Space.M)) }
        shoot("17-templates")
        assertRows(t("שמור את ההגדרות כתבנית"))
    }

    // ------------------------------------------------------------------ the pair itself

    @Test fun shortNamesSitSideBySide() {
        show { Box(Modifier.padding(Space.L)) { PanelPair { PanelButton("אב", {}); PanelButton("גדהוז", {}) } } }
        val a = bounds("אב")
        val b = bounds("גדהוז")
        assertPair(a, b)
        assertEquals("one row", a.top.value, b.top.value, 0.5f)
        assertEquals("half each", 160f, a.w, 1f)
        assertWhole("אב", "גדהוז")
    }

    @Test fun longNamesGoOneUnderTheOther() {
        val long = "שם ארוך מאוד שלא נכנס בחצי מהרוחב"
        show { Box(Modifier.padding(Space.L)) { PanelPair { PanelButton("אב", {}); PanelButton(long, {}) } } }
        val a = bounds("אב")
        val b = bounds(long)
        assertEquals("each the whole width", 328f, a.w, 1f)
        assertEquals("each the whole width", 328f, b.w, 1f)
        assertTrue("one under the other, with a gap", b.top.value >= a.bottom.value + 7f)
        assertWhole("אב", long)
    }
}
