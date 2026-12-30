package com.elad.faceblur.ui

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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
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
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.subs.SubtitleStyle
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * "Translate" and "I checked, show it" under a line edited by hand, on the open line, the tablet's panel and the subtitle editor:
 * the editor's Save and Cancel, and screenshots CI prints in the android job's log (ci/print-shots.py; named to sort first).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xhdpi")
class TranslateLineShotsTest {
    @get:Rule val rule = createComposeRule()

    private val out = File("build/shots").also { it.mkdirs() }

    @After fun reset() { I18n.lang = Lang.HE }

    private enum class State { CURRENT, EDITED, TRANSLATING, HIDDEN }
    private enum class Place { LINE, PANEL, EDITOR }
    private enum class Text { SHORT, LONG, ENGLISH }

    private fun controller(text: Text = Text.SHORT): EditorController {
        val analysis = AnalysisResult(LongArray(900) { it * 33_333L }, IntArray(0), FloatArray(1800), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(android.net.Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 30_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0, subtitlesOnly = true)
        val ctrl = EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), ApplicationProvider.getApplicationContext())
        val (spoken, translation, src) = when (text) {
            Text.SHORT -> Triple("וגם יש פה אושר עד ליד, זה פשוט טוב.", "And there's a survivor around here, too. It's just good.", "he")
            Text.LONG -> Triple(
                "אז היום אנחנו יוצאים לסיור ארוך בשכונה הישנה כדי לראות איך נראים הבתים שנבנו לפני יותר משבעים שנה ומי גר בהם היום",
                "So today we are going on a long tour of the old neighbourhood to see how the houses built over seventy years ago look and who lives there now",
                "he",
            )
            Text.ENGLISH -> Triple("And there is so much joy here, it is simply good.", "וגם יש פה המון אושר, זה פשוט טוב.", "en")
        }
        val words = spoken.split(" ").indices.map { TimedWord(12_400L + it * 100, 12_480L + it * 100) }
        val end = maxOf(15_100L, 12_400L + words.size * 100)
        ctrl.model.setSentences(
            listOf(
                NewCue(9_000, 11_000, if (src == "en") "" else "שלום", if (src == "en") "Hello" else "Hello", src, null),
                NewCue(12_400, end, if (src == "en") "" else spoken, if (src == "en") spoken else "", src, words),
                NewCue(16_000, 18_000, if (src == "en") "" else "תודה", if (src == "en") "Thanks" else "Thanks", src, null),
            ),
        )
        val c = ctrl.model.cues[1]
        val job = ctrl.model.sentenceJob(c.id, true)!!
        ctrl.model.fillGroup(c.group, translation, intoEnglish = src != "en", source = job.source)
        return ctrl
    }

    /** As the person leaves it: a corrected text, or a bleeped word with a translation corrected by hand. */
    private fun put(ctrl: EditorController, state: State) {
        val c = ctrl.model.cues[1]
        when (state) {
            State.EDITED -> ctrl.model.setCueTexts(c.id, c.srcText.replace("עד", "כהן"), c.otherText)
            State.HIDDEN -> {
                ctrl.model.toggleBleepWord(c.wi!![3])
                ctrl.model.setCueTexts(c.id, c.srcText, c.otherText.replace("survivor", "lot of joy"))
            }
            else -> Unit
        }
        ctrl.selectCue(c.id)
    }

    private var scene by mutableIntStateOf(0)
    private var draw by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var hebrew by mutableStateOf(true)
    private var fontScale by mutableStateOf(1f)
    private var started = false

    private fun show(lang: Lang, scale: Float = 1f, content: @Composable () -> Unit) {
        I18n.lang = lang
        hebrew = lang == Lang.HE || lang == Lang.AR
        fontScale = scale
        draw = content
        scene++
        if (!started) {
            started = true
            rule.setContent {
                val d = LocalDensity.current
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalDensity provides Density(d.density, fontScale),
                ) {
                    key(scene) { EditorTheme { draw?.invoke() } }
                }
            }
        }
        rule.waitForIdle()
    }

    private val actions = LineActions({}, {}, {}, {}, { _, _ -> }, {}, { false }, {}, {}, {}, {})

    @Composable
    private fun Scrolled(content: @Composable () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.M)) { content() }
    }

    private fun shoot(place: Place, state: State, lang: Lang, size: String, text: Text = Text.SHORT, scale: Float = 1f) {
        val ctrl = controller(text)
        put(ctrl, state)
        val id = ctrl.model.cues[1].id
        show(lang, scale) {
            @Suppress("UNUSED_VARIABLE") val v = ctrl.version
            when (place) {
                Place.LINE -> Scrolled {
                    val d = openLineData(ctrl, id)!!
                    OpenLine(if (state == State.TRANSLATING) d.copy(translate = EditorController.LineTranslate.RUNNING) else d, quick = false, actions)
                }
                Place.PANEL -> PropertiesPanel(ctrl, busy = false, SubtitleStyle())
                Place.EDITOR -> CueEditorDialog(ctrl)
            }
        }
        val name = "00-0-0-0-0-line-${place.name.lowercase()}-${state.name.lowercase()}-${text.name.lowercase()}-${lang.name.lowercase()}-$size.png"
        val file = File(out, name).path
        if (place == Place.EDITOR) rule.onNode(isDialog()).captureRoboImage(file) else rule.onRoot().captureRoboImage(file)
    }

    private val three = listOf(Lang.HE, Lang.EN, Lang.RU)

    @Test fun openLine() {
        for (lang in three) for (state in State.entries) shoot(Place.LINE, state, lang, "360")
    }

    @Test @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun tabletPanel() {
        for (lang in three) {
            shoot(Place.PANEL, State.EDITED, lang, "tablet")
            shoot(Place.PANEL, State.HIDDEN, lang, "tablet")
        }
    }

    @Test fun editor() {
        for (lang in three) for (state in listOf(State.CURRENT, State.EDITED, State.HIDDEN)) shoot(Place.EDITOR, state, lang, "360")
    }

    @Test fun editorLongAndLeftToRight() {
        for (lang in listOf(Lang.HE, Lang.RU)) {
            shoot(Place.EDITOR, State.CURRENT, lang, "360", Text.LONG)
            shoot(Place.EDITOR, State.CURRENT, lang, "360", Text.ENGLISH)
        }
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun editorNarrowWithLargeText() {
        for (lang in listOf(Lang.HE, Lang.EN, Lang.AR, Lang.RU)) {
            shoot(Place.EDITOR, State.HIDDEN, lang, "320x2", scale = 2f)
            rule.onNodeWithTag(Tags.CUE_SAVE).assertExistsAndShown()
            rule.onNodeWithTag(Tags.CUE_CANCEL).assertExistsAndShown()
        }
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsAndShown() {
        val node = fetchSemanticsNode()
        assertTrue(node.size.height > 0 && node.boundsInRoot.height >= node.size.height - 1)
    }

    private fun open(state: State = State.CURRENT): Pair<EditorController, Int> {
        val ctrl = controller()
        put(ctrl, state)
        ctrl.cueEditor = true
        show(Lang.HE) { if (ctrl.cueEditor) CueEditorDialog(ctrl) }
        return ctrl to ctrl.model.cues[1].id
    }

    @Test fun cancelLeavesTheSubtitleAsItWas() {
        val (ctrl, id) = open()
        val before = ctrl.model.cue(id)!!.copy()
        rule.onNodeWithTag(Tags.LINE_TRANSLATE).assertDoesNotExist()
        rule.onNodeWithTag(Tags.CUE_TEXT).performTextReplacement("טקסט אחר לגמרי")
        rule.onNodeWithTag(Tags.LINE_TRANSLATE).assertExistsAndShown()
        rule.onNodeWithTag(Tags.CUE_CANCEL).performClick()
        rule.waitForIdle()
        val after = ctrl.model.cue(id)!!
        assertEquals(before.srcText to before.otherText, after.srcText to after.otherText)
        assertEquals(before.trm, after.trm)
    }

    @Test fun saveIsOneUndoStepAndKeepsAnApproval() {
        val (ctrl, id) = open(State.HIDDEN)
        val before = ctrl.model.cue(id)!!.otherText
        rule.onNodeWithTag(Tags.CUE_TRANSLATION).performScrollTo().performTextReplacement("Checked by hand")
        rule.onNodeWithTag(Tags.LINE_APPROVE).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.LINE_APPROVE).assertDoesNotExist()
        // Nothing is saved yet.
        assertNull(ctrl.model.cue(id)!!.ok)
        rule.onNodeWithTag(Tags.CUE_SAVE).performClick()
        rule.waitForIdle()
        assertTrue(ctrl.model.translationShown(ctrl.model.cue(id)!!, true))
        ctrl.model.undo()
        assertEquals(before, ctrl.model.cue(id)!!.otherText)
        assertNull(ctrl.model.cue(id)!!.ok)
    }

    @Test fun aWordTappedAfterTypingSavesTheTextAndSplitsIt() {
        val (ctrl, id) = open()
        rule.onNodeWithTag(Tags.CUE_TEXT).performTextReplacement("אחת שתיים שלוש ארבע")
        rule.onNodeWithText("שלוש").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("אחת שתיים", ctrl.model.cue(id)!!.srcText)
        assertEquals(4, ctrl.model.cues.size)
        ctrl.model.undo()
        assertEquals(3, ctrl.model.cues.size)
        assertEquals("וגם יש פה אושר עד ליד, זה פשוט טוב.", ctrl.model.cue(id)!!.srcText)
    }

    /** A translation asked for on the line may arrive while the editor is open: Save writes nothing over a field left alone. */
    @Test fun saveKeepsATranslationThatArrivedWhileTheEditorWasOpen() {
        val (ctrl, id) = open()
        rule.onNodeWithTag(Tags.CUE_TEXT).performTextReplacement("טקסט מתוקן")
        ctrl.model.setCueTexts(id, ctrl.model.cue(id)!!.srcText, "Arrived meanwhile")
        rule.onNodeWithTag(Tags.CUE_SAVE).performClick()
        rule.waitForIdle()
        assertEquals("טקסט מתוקן", ctrl.model.cue(id)!!.srcText)
        assertEquals("Arrived meanwhile", ctrl.model.cue(id)!!.otherText)
    }

    /** A refused split says why in the editor itself: the screen's notice is behind it. */
    @Test fun aRefusedSplitSaysWhyInTheEditor() {
        val (ctrl, _) = open(State.HIDDEN)
        rule.onNodeWithTag(Tags.CUE_REFUSED).assertDoesNotExist()
        // The bleeped word is gone and the count no longer fits (a mask warning): such a line is not split.
        rule.onNodeWithTag(Tags.CUE_TEXT).performTextReplacement("וגם יש פה עד ליד, זה")
        rule.onNodeWithText("ליד,").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.CUE_REFUSED).performScrollTo().assertExistsAndShown()
        assertTrue(ctrl.cueEditor)
        assertNull(ctrl.notice)
        assertEquals(3, ctrl.model.cues.size)
    }
}
