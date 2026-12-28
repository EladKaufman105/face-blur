package com.elad.faceblur.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.edit.SubTiming
import com.elad.faceblur.edit.TimedWord
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** The measured layout of the subtitles' length and timing controls under a panel's header, on a 360 dp phone. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class SubsPanelLayoutTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() { I18n.lang = Lang.HE }

    private var hebrew by mutableStateOf(true)
    private var fontScale by mutableFloatStateOf(1f)

    private val words = listOf(1, 2, 3, 4, 5, 6, 8).map { it to 0 } + (0 to 0)
    private val chars = listOf(10, 15, 20, 25, 32, 42).map { 0 to it } + (0 to 0)

    private fun controller(): EditorController {
        val analysis = AnalysisResult(LongArray(180) { it * 33_333L }, IntArray(0), FloatArray(360), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 6_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0, subtitlesOnly = true)
        val ctrl = EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), ApplicationProvider.getApplicationContext())
        ctrl.model.setSentences(listOf(NewCue(1000, 1500, "שלום", "", "he", listOf(TimedWord(1100, 1400)))))
        ctrl.changeTiming(SubTiming(-100, true))
        return ctrl
    }

    private fun show(ctrl: EditorController) {
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(
                LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(density, fontScale),
            ) {
                EditorTheme {
                    key(hebrew, fontScale) {
                        val tabs = tabsOf(ToolGroup.SUBTITLES, true)
                        CompositionLocalProvider(LocalPanelTabs provides PanelTabs(tabs, tabs[1], Feature.SUBTITLES.tint) {}) {
                            Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
                                Column {
                                    PanelHeader(t("הטקסט"), Feature.SUBTITLES.tint, {})
                                    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.L)) { SplitControls(ctrl) }
                                }
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun box(tag: String): DpRect = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    /** Everything that is wrong, not only the first. */
    private val wrong = LinkedHashSet<String>()

    private fun expect(what: String, ok: Boolean) {
        if (!ok) wrong.add(what)
    }

    /**
     * Fails with [wrong]. The CI log shows a failed assertion's line and not its message, so the list is drawn as a picture as well, which
     * the job prints with the screenshots.
     */
    private fun verdict() {
        if (wrong.isEmpty()) return
        val picture = Bitmap.createBitmap(720, 40 + 30 * wrong.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = Paint().apply { color = android.graphics.Color.BLACK; textSize = 22f }
        wrong.forEachIndexed { i, line -> canvas.drawText(line, 8f, 36f + 30 * i, paint) }
        File("build/shots/00-0-0-layout-failures.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fail(wrong.joinToString("\n"))
    }

    private fun near(a: Dp, b: Dp, what: String) = expect("$what: $a and $b", abs(a.value - b.value) <= 1f)

    /** The cell's name: whole, and broken only between words. */
    private fun assertWhole(tag: String, what: String) {
        val node = rule.onNode(hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val r = results.single()
        val text = r.layoutInput.text.text
        // By the lines themselves: the semantics' own overflow flag is set for texts that wrap their width.
        for (line in 0 until r.lineCount) {
            expect("$what: \"$text\" ends with an ellipsis", !r.isLineEllipsized(line))
            expect("$what: \"$text\" is wider than its box", r.getLineRight(line) - r.getLineLeft(line) <= r.size.width + 1f)
        }
        expect("$what: \"$text\" is taller than its box", r.getLineBottom(r.lineCount - 1) <= r.size.height + 1f)
        val cell = box(tag)
        val name = rule.onNode(hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).getUnclippedBoundsInRoot()
        expect("$what: \"$text\" leaves its cell: $name in $cell", name.left >= cell.left && name.right <= cell.right && name.top >= cell.top && name.bottom <= cell.bottom)
        for (line in 0 until r.lineCount - 1) {
            val end = r.getLineEnd(line)
            expect("$what: \"$text\" is broken inside a word", text[end - 1] == ' ' || text[end] == ' ')
        }
    }

    private fun assertGrid(choices: List<Pair<Int, Int>>, what: String) {
        var before: List<DpRect>? = null
        for (pick in listOf(choices.first(), choices.last(), choices[1])) {
            rule.onNodeWithTag(Tags.length(pick.first, pick.second)).performScrollTo().performClick()
            rule.waitForIdle()
            rule.onNodeWithTag(Tags.length(pick.first, pick.second)).assertIsSelected()
            // (Back to the top, so every measurement is at one scroll position.)
            rule.onNodeWithTag(Tags.SPLIT_BY).performScrollTo()
            rule.waitForIdle()
            val cells = choices.map { box(Tags.length(it.first, it.second)) }
            cells.forEachIndexed { i, c ->
                near(c.width, cells[0].width, "$what: cell $i's width")
                near(c.height, cells[0].height, "$what: cell $i's height")
                near(c.top, cells[i - i % 4].top, "$what: cell $i's row")
                expect("$what: cell $i is ${c.width} x ${c.height}", c.width >= 48.dp && c.height >= 48.dp)
                expect("$what: cell $i is outside the margins: ${c.left}..${c.right}", c.left >= 15.dp && c.right <= 345.dp)
                assertWhole(Tags.length(choices[i].first, choices[i].second), what)
            }
            expect("$what: the rows touch", cells[4].top - cells[0].bottom >= 7.dp)
            before?.let { was -> cells.forEachIndexed { i, c -> near(c.left, was[i].left, "$what: cell $i moved"); near(c.height, was[i].height, "$what: cell $i grew") } }
            before = cells
        }
    }

    @Test fun headerGridAndTiming() {
        val ctrl = controller()
        show(ctrl)
        val out = File("build/shots").also { it.mkdirs() }
        val tabs = tabsOf(ToolGroup.SUBTITLES, true)
        for ((he, scale) in listOf(true to 1f, false to 1f, true to 1.5f, false to 1.5f)) {
            I18n.lang = if (he) Lang.HE else Lang.EN
            hebrew = he
            fontScale = scale
            rule.waitForIdle()
            val at = "${if (he) "he" else "en"} x$scale"
            // Saved before the checks, and named to be printed first in the CI log (ci/print-shots.py prints a limited number).
            rule.onRoot().captureRoboImage(File(out, "00-1-subs-layout-${if (he) "he" else "en"}${if (scale > 1f) "-large" else ""}-360.png").path)
            val done = box(Tags.PANEL_DONE)
            val tab = box(tabsOf(ToolGroup.SUBTITLES, true)[1].tag)
            // The tabs' strip is 2 dp around them.
            near(done.top, tab.top - 2.dp, "$at: Done's top and the tabs'")
            near(done.bottom, tab.bottom + 2.dp, "$at: Done's bottom and the tabs'")
            near(done.height, 48.dp, "$at: Done's height")
            val first = box(tabs.first().tag)
            near(if (he) done.left else done.right, if (he) 16.dp else 344.dp, "$at: Done at the margin")
            near(if (he) first.right + 2.dp else first.left - 2.dp, if (he) 344.dp else 16.dp, "$at: the tabs at the margin")
            val splitBy = box(Tags.SPLIT_BY)
            expect("$at: the gap under the header is ${splitBy.top - done.bottom}", splitBy.top - done.bottom >= 8.dp)
            near(splitBy.height, 56.dp, "$at: the words / characters switch")
            // Both of its names are whole, also with large text (where it goes under the title).
            val names = rule.onAllNodes(hasAnyAncestor(hasTestTag(Tags.SPLIT_BY)) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
            expect("$at: ${names.size} names in the switch", names.size == 2)
            for (node in names) {
                val results = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
                expect("$at: \"${results.single().layoutInput.text.text}\" is cut", !results.single().isLineEllipsized(0))
            }
            // The buttons: whole segments first, then both grids.
            rule.onNodeWithTag(Tags.length(1, 0)).assertExists()
            assertGrid(words, at)
            rule.onNodeWithTag(Tags.SHIFT_SLIDER).performScrollTo()
            rule.waitForIdle()
            // The slider fills what is between the step buttons, 8 dp from each. (Measured by the buttons: a Material slider's semantics box
            // is 10 dp wider than the slider on each side.)
            near(box(Tags.SHIFT_END_EARLIER).left, box(Tags.SHIFT_EARLIER).right + 8.dp, "$at: the left end's name")
            near(box(Tags.SHIFT_END_LATER).right, box(Tags.SHIFT_LATER).left - 8.dp, "$at: the right end's name")
            val reset = box(Tags.SHIFT_RESET)
            near(if (he) reset.left else reset.right, if (he) 16.dp else 344.dp, "$at: Reset at the margin")
            for (tag in listOf(Tags.SHIFT_EARLIER, Tags.SHIFT_LATER, Tags.SHIFT_RESET, Tags.NO_GAPS)) expect("$at: $tag is ${box(tag).height}", box(tag).height >= 48.dp)
        }
        // By characters: the same grid (the segment is picked by its words).
        I18n.lang = Lang.HE
        hebrew = true
        fontScale = 1f
        rule.waitForIdle()
        rule.onNodeWithText(t("תווים")).performClick()
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(File(out, "00-1-subs-layout-he-chars-360.png").path)
        assertGrid(chars, "characters")
        assertEquals(0, ctrl.split.words)
        verdict()
    }
}
