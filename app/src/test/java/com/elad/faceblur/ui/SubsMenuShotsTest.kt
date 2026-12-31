package com.elad.faceblur.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import com.elad.faceblur.subs.ModelManager
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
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
 * Pictures of Subtitles > Create, Subtitles > Text and the open line, from the real panel, in Hebrew, Russian and twice the text.
 * The editor is always dark. CI prints them in the android job's log (ci/print-shots.py), which shows a limited number: the names
 * sort first.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp-xhdpi")
class SubsMenuShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File("build/shots").also { it.mkdirs() }

    @After fun reset() { I18n.lang = Lang.HE }

    private enum class Scene { CREATE, MAKE, TEXT, LINE, WORD, HIDDEN }

    private fun controller(cues: Boolean, untranslated: Boolean = false): EditorController {
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0, subtitlesOnly = false)
        if (cues) {
            session.model.setSentences(
                listOf(
                    NewCue(
                        1000, 3400, "היום נצלם את החצר", "Today we film the yard", "he",
                        listOf(TimedWord(1000, 1400), TimedWord(1500, 2100), TimedWord(2200, 2500), TimedWord(2600, 3400)),
                    ),
                    NewCue(4000, 6000, "ואז דנה אמרה את הקוד", "Then they said the code", "he", emptyList()),
                    NewCue(6500, 8400, "תודה ולהתראות", if (untranslated) "" else "Thanks, bye", "he", emptyList()),
                ),
            )
        }
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), context, ModelManager(context), null)
    }

    private fun shoot(scene: Scene, lang: Lang, font: Float = 1f, variant: String) {
        I18n.lang = lang
        val ctrl = controller(cues = scene != Scene.CREATE, untranslated = scene == Scene.MAKE)
        val making = scene == Scene.CREATE || scene == Scene.MAKE
        // The switch as the person turns it: no language is chosen for them.
        if (making) ctrl.changeTranslateOnCreate(true)
        val tab = if (making) 0 else 1
        val tabs = tabsOf(ToolGroup.SUBTITLES, hasCues = scene != Scene.CREATE)
        rule.setContent {
            // The theme around everything, as in the app: a tint read outside it would be the light theme's.
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (lang == Lang.HE) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalDensity provides Density(LocalDensity.current.density, font),
                    LocalPanelTabs provides PanelTabs(tabs, tabs.getOrNull(tab), ToolGroup.SUBTITLES.tint) {},
                    LocalSidePanel provides true,
                    LocalSheetPanel provides true,
                ) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
                        Column { if (making) SubtitlesPanel(ctrl, ExportOptions(), {}) else AllSubtitlesPanel(ctrl) }
                    }
                }
            }
        }
        rule.waitForIdle()
        if (!making) rule.runOnIdle { ctrl.listEditor = true }
        rule.waitForIdle()
        if (scene == Scene.LINE || scene == Scene.WORD || scene == Scene.HIDDEN) {
            tap(Tags.line(ctrl.model.cues.minBy { it.startMs }.id))
        }
        // A bleep hides the translation; the word stays chosen for the bar, unless the picture is of the hidden translation.
        if (scene == Scene.WORD) tap(Tags.word(1))
        if (scene == Scene.HIDDEN) {
            rule.runOnIdle { ctrl.toggleBleepWord(1) }
            rule.waitForIdle()
        }
        rule.onRoot().captureRoboImage(File(out, "00-0-0-0-0-0-0-subs-${scene.name.lowercase()}-$variant.png").path)
    }

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test fun createHe() = shoot(Scene.CREATE, Lang.HE, variant = "he")
    @Test fun createRu() = shoot(Scene.CREATE, Lang.RU, variant = "ru")
    @Test fun createLarge() = shoot(Scene.CREATE, Lang.HE, 2f, "he-2x")
    @Test fun makeHe() = shoot(Scene.MAKE, Lang.HE, variant = "he")
    @Test fun makeRu() = shoot(Scene.MAKE, Lang.RU, variant = "ru")
    @Test fun makeLarge() = shoot(Scene.MAKE, Lang.HE, 2f, "he-2x")
    @Test fun textHe() = shoot(Scene.TEXT, Lang.HE, variant = "he")
    @Test fun textRu() = shoot(Scene.TEXT, Lang.RU, variant = "ru")
    @Test fun textLarge() = shoot(Scene.TEXT, Lang.HE, 2f, "he-2x")
    @Test fun lineHe() = shoot(Scene.LINE, Lang.HE, variant = "he")
    @Test fun lineRu() = shoot(Scene.LINE, Lang.RU, variant = "ru")
    @Test fun lineLarge() = shoot(Scene.LINE, Lang.HE, 2f, "he-2x")
    @Test fun wordHe() = shoot(Scene.WORD, Lang.HE, variant = "he")
    @Test fun wordRu() = shoot(Scene.WORD, Lang.RU, variant = "ru")
    @Test fun hiddenHe() = shoot(Scene.HIDDEN, Lang.HE, variant = "he")
    @Test fun hiddenRu() = shoot(Scene.HIDDEN, Lang.RU, variant = "ru")
    @Test fun hiddenLarge() = shoot(Scene.HIDDEN, Lang.HE, 2f, "he-2x")

    @Test @Config(qualifiers = "w320dp-h1000dp-xhdpi")
    fun narrowestLargestText() = shoot(Scene.WORD, Lang.RU, 2f, "ru-320-2x")
}
