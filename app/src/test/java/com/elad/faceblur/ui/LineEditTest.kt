package com.elad.faceblur.ui

import com.elad.faceblur.prefs.ThemeMode
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.t
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A line of the list, the open line with its word chips, the cut tab's way to them, and the option rows. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class LineEditTest {
    @get:Rule val rule = createComposeRule()

    private val line = LineData(5, 1000, "שלום לכולם", "Hello all", cutN = 1, beepN = 1, gone = false, warn = false, translationHidden = false, speaker = 0)
    private val open = OpenLineData(
        line, "שלום לכולם", "Hello all", showTranslation = true, ltr = false,
        words = listOf(WordData(0, "שלום", cut = false, beeped = false), WordData(1, "לכולם", cut = true, beeped = true)), allCut = false,
    )
    private val done = ArrayList<String>()

    private fun actions() = LineActions(
        onClose = { done += "close" }, onSeek = { done += "seek" }, onCutLine = { done += "cutLine" }, onTextFocus = {},
        onText = { s, tr -> done += "text:$s|$tr" }, onCutWord = { done += "cut:$it" }, onBleepWord = { done += "bleep:$it"; false },
        onSplit = { done += "split" }, onMerge = { done += "merge" }, onDelete = { done += "delete" },
    )

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun setOpen() {
        rule.setContent { EditorTheme { Column(Modifier.verticalScroll(rememberScrollState())) { OpenLine(open, actions()) } } }
    }

    @Test fun aWordIsAFingersTarget() {
        setOpen()
        for (k in 0..1) {
            val b = rule.onNodeWithTag(Tags.word(k)).getBoundsInRoot()
            assertTrue("word $k under 48 dp: $b", b.bottom - b.top >= 47.9.dp && b.right - b.left >= 47.9.dp)
        }
    }

    /** Text on a button filled with a feature's color keeps 4.5:1, in the dark theme and in the light one. */
    @Test fun textOnAFeaturesColorIsReadable() {
        fun contrast(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
        val pairs = ArrayList<Pair<Color, Color>>()
        rule.setContent {
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) FaceBlurTheme(mode) { for (f in Feature.entries) pairs += f.tint to f.onTint }
        }
        rule.waitForIdle()
        assertTrue(pairs.size >= Feature.entries.size * 2)
        for ((fill, text) in pairs) assertTrue("$text on $fill: ${contrast(fill, text)}", contrast(fill, text) >= 4.5f)
    }

    @Test fun aLineIsOneTapTargetThatOpens() {
        var opened = 0
        rule.setContent { EditorTheme { LineRow(line, now = false, onOpen = { opened++ }) } }
        val b = rule.onNodeWithTag(Tags.line(5)).getBoundsInRoot()
        assertTrue("row under 44 dp: $b", b.bottom - b.top >= 44.dp)
        rule.onNodeWithTag(Tags.line(5)).performClick()
        rule.waitForIdle()
        assertEquals(1, opened)
    }

    @Test fun aWordIsChosenBeforeItIsCutOrBleeped() {
        setOpen()
        rule.onNodeWithTag(Tags.ACT_CUT).assertDoesNotExist()
        rule.onNodeWithTag(Tags.ACT_BEEP).assertDoesNotExist()
        tap(Tags.word(0))
        assertTrue(done.isEmpty())
        rule.onNodeWithTag(Tags.word(0)).assertExists()
        tap(Tags.ACT_CUT)
        tap(Tags.ACT_BEEP)
        assertEquals(listOf("cut:0", "bleep:0"), done)
    }

    /** One bar: the line's actions, or a chosen word's in their place. */
    @Test fun aChosenWordTakesTheLinesPlaceInTheBar() {
        setOpen()
        val line = listOf(Tags.LINE_SPLIT, Tags.LINE_MERGE, Tags.LINE_CUT, Tags.LINE_DELETE)
        for (tag in line) rule.onNodeWithTag(tag).assertExists()
        tap(Tags.word(0))
        for (tag in line) rule.onNodeWithTag(tag).assertDoesNotExist()
        rule.onNodeWithTag(Tags.ACT_CUT).assertExists()
        rule.onNodeWithTag(Tags.ACT_BEEP).assertExists()
        // Another tap on it lets it go, and no tap bleeps by itself.
        tap(Tags.word(0))
        for (tag in line) rule.onNodeWithTag(tag).assertExists()
        rule.onNodeWithTag(Tags.ACT_BEEP).assertDoesNotExist()
        assertTrue(done.isEmpty())
    }

    @Test fun theOpenLineHoldsTheLineActions() {
        setOpen()
        for (tag in listOf(Tags.LINE_CUT, Tags.LINE_SPLIT, Tags.LINE_MERGE, Tags.LINE_DELETE, Tags.LINE_CLOSE)) tap(tag)
        assertEquals(listOf("cutLine", "split", "merge", "delete", "close"), done)
        rule.onNodeWithTag(Tags.LINE_TEXT).assertExists()
        rule.onNodeWithTag(Tags.LINE_TRANSLATION).assertExists()
    }

    @Test fun cuttingByTextOnlyOpensTheList() {
        var opened = false
        rule.setContent { EditorTheme { CutByText(hasCues = true, onOpenLines = { opened = true }, onMakeSubtitles = {}) } }
        rule.onNodeWithTag(Tags.CUT_OPEN_LIST).performClick()
        rule.waitForIdle()
        assertTrue(opened)
    }

    @Test fun theModelListAndTheSpeakerCountSayWhatIsChosen() {
        var model by mutableStateOf("a")
        var count by mutableStateOf<Int?>(null)
        rule.setContent {
            EditorTheme {
                Column {
                    OptionRows(t("מודל זיהוי דיבור"), listOf(OptionRow("a", "A", "1 MB"), OptionRow("b", "B", "2 MB", "note")), model, { "row.$it" }, { model = it })
                    SpeakerCountChips(count, 6, { count = it })
                }
            }
        }
        rule.onNodeWithTag("row.a").assertIsSelected()
        rule.onNodeWithTag("row.b").performClick()
        rule.onNodeWithTag(Tags.speakerCount(null)).assertIsSelected()
        rule.onNodeWithTag(Tags.speakerCount(3)).performClick()
        rule.waitForIdle()
        assertEquals("b", model)
        assertEquals(3, count)
        rule.onNodeWithTag(Tags.speakerCount(3)).assertIsSelected()
        // Equal circles.
        val sizes = (2..6).map { rule.onNodeWithTag(Tags.speakerCount(it)).getBoundsInRoot() }
            .map { (it.right - it.left).value.toInt() to (it.bottom - it.top).value.toInt() }.toSet()
        assertEquals(1, sizes.size)
    }
}
