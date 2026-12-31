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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The open line's buttons and its translation on the way after a bleep: screenshots CI prints in the android job's log
 * (ci/print-shots.py; named to sort first), and every button there with the narrowest screen and the largest text.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-xhdpi")
class CensorShotsTest {
    @get:Rule val rule = createComposeRule()

    private val out = File("build/shots").also { it.mkdirs() }

    @After fun reset() { I18n.lang = Lang.HE }

    private enum class State { CHOSEN, BLEEPED, TRANSLATING }

    private fun controller(state: State): EditorController {
        val analysis = AnalysisResult(LongArray(900) { it * 33_333L }, IntArray(0), FloatArray(1800), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(android.net.Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 30_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0, subtitlesOnly = true)
        val ctrl = EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), ApplicationProvider.getApplicationContext())
        val spoken = "וגם יש פה אושר עד ליד, זה פשוט טוב."
        val words = spoken.split(" ").indices.map { TimedWord(12_400L + it * 300, 12_600L + it * 300) }
        ctrl.model.setSentences(listOf(NewCue(12_400, 15_200, spoken, "", "he", words), NewCue(16_000, 18_000, "תודה", "Thanks", "he", null)))
        val c = ctrl.model.cues[0]
        ctrl.model.fillIfUnchanged(ctrl.model.sentenceJob(c.id, true)!!, "And there's so much joy here, it's just good.", true)
        if (state != State.CHOSEN) ctrl.model.toggleBleepWord(c.wi!![3])
        ctrl.selectCue(c.id)
        return ctrl
    }

    private var scene by mutableIntStateOf(0)
    private var draw by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var rtl by mutableStateOf(true)
    private var fontScale by mutableStateOf(1f)
    private var light by mutableStateOf(false)
    private var started = false

    private fun show(lang: Lang, scale: Float, lightTheme: Boolean, content: @Composable () -> Unit) {
        I18n.lang = lang
        rtl = lang == Lang.HE || lang == Lang.AR
        fontScale = scale
        light = lightTheme
        draw = content
        scene++
        if (!started) {
            started = true
            rule.setContent {
                val d = LocalDensity.current
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalDensity provides Density(d.density, fontScale),
                ) {
                    key(scene) {
                        val body: @Composable () -> Unit = {
                            Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
                                Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.M)) { draw?.invoke() }
                            }
                        }
                        if (light) FaceBlurTheme(ThemeMode.LIGHT, content = body) else EditorTheme(content = body)
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private val actions = LineActions({}, {}, {}, {}, { _, _ -> }, {}, { false }, {}, {}, {})

    private fun shoot(state: State, lang: Lang, size: String, scale: Float = 1f, lightTheme: Boolean = false) {
        val ctrl = controller(state)
        val id = ctrl.model.cues[0].id
        show(lang, scale, lightTheme) {
            val d = openLineData(ctrl, id)!!
            OpenLine(
                if (state == State.TRANSLATING) d.copy(translate = EditorController.LineTranslate.RUNNING, hidden = HiddenKind.TRANSLATING) else d,
                actions,
            )
        }
        if (state != State.TRANSLATING) {
            rule.onNodeWithText("אושר").performScrollTo().performClick()
            rule.waitForIdle()
        }
        val theme = if (lightTheme) "-light" else ""
        rule.onRoot().captureRoboImage(File(out, "00-0-0-0-0-censor-${state.name.lowercase()}-${lang.name.lowercase()}-$size$theme.png").path)
    }

    @Test fun openLine() {
        for (lang in listOf(Lang.HE, Lang.EN, Lang.RU, Lang.AR)) for (state in State.entries) shoot(state, lang, "360")
    }

    @Test fun openLineLight() {
        for (state in State.entries) shoot(state, Lang.HE, "360", lightTheme = true)
    }

    private fun whole(lang: Lang, vararg tags: String) {
        for (tag in tags) {
            rule.onNodeWithTag(tag).performScrollTo()
            val node = rule.onNodeWithTag(tag).fetchSemanticsNode()
            org.junit.Assert.assertTrue("$tag $lang", node.size.width > 0 && node.boundsInRoot.width >= node.size.width - 1)
        }
    }

    @Test @Config(qualifiers = "w320dp-h900dp-xhdpi")
    fun narrowWithLargeText() {
        for (lang in listOf(Lang.HE, Lang.EN, Lang.AR, Lang.RU)) {
            shoot(State.BLEEPED, lang, "320x2", scale = 2f)
            // The bar holds the chosen word's actions; with the word let go, the line's. Both are whole.
            whole(lang, Tags.LINE_CLOSE, Tags.ACT_CUT, Tags.ACT_BEEP)
            rule.onNodeWithText("אושר").performScrollTo().performClick()
            rule.waitForIdle()
            whole(lang, Tags.LINE_CUT, Tags.LINE_SPLIT, Tags.LINE_MERGE, Tags.LINE_DELETE)
        }
    }
}
