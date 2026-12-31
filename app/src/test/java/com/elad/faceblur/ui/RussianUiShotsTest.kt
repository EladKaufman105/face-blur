package com.elad.faceblur.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.DetectMode
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.NewCue
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.prefs.ThemeMode
import com.elad.faceblur.subs.SubtitleStyle
import com.elad.faceblur.template.BuiltInTemplates
import com.elad.faceblur.template.TemplateStore
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Russian screens (the longest words of the app's languages): home, settings, the editor's faces and subtitles panels, the
 * export sheet with its warnings and the tab bar, on a 360 dp phone and (home, settings) a tablet, in app/build/shots: CI
 * prints them in its log.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class RussianUiShotsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun russian() { I18n.lang = Lang.RU }

    @After fun reset() { I18n.lang = Lang.HE }

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        FaceBlurTheme(ThemeMode.DARK) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(Modifier.background(MaterialTheme.colorScheme.background)) { content() }
            }
        }
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.setContent { Themed(content) }
        capture(name)
    }

    private fun capture(name: String) {
        // The logo's opening motion ends before the picture is taken.
        rule.mainClock.advanceTimeBy(2000)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Composable
    private fun Home(wide: Boolean) {
        val now = System.currentTimeMillis()
        val projects = listOf(
            project("a", "Интервью на улице", now, blurs = 7, cues = 22),
            project("b", "ראיון 2 (ONIT)", now - 86_400_000L, blurs = 1),
            project("c", "1000328672", now - 40 * 86_400_000L, unfinished = true),
        )
        HomeLayout(projects, wide, false, false, ProjectActions(), onPick = {}, onBatch = {}, onSettings = {}, picture = { null })
    }

    @Composable
    private fun SettingsPage(wide: Boolean) = SettingsFrame(t("הגדרות"), wide, onBack = {}) {
        SettingsBody(SettingsState(Lang.RU, ThemeMode.DARK, t("שואלים בכל פעם"), "1.4.0"), SettingsActions())
    }

    private fun controller(cues: Boolean = true): EditorController {
        val analysis = AnalysisResult(LongArray(180) { it * 33_333L }, IntArray(0), FloatArray(360), emptyMap(), emptyList(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 6_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0, subtitlesOnly = false)
        val ctrl = EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), ApplicationProvider.getApplicationContext())
        if (cues) ctrl.model.setSentences(
            listOf(
                NewCue(1000, 2000, "Привет! Встречаемся в 12:30, ещё успеем.", "", "ru", emptyList()),
                NewCue(2500, 3500, "שלום לכולם", "", "he", emptyList()),
            ),
        )
        return ctrl
    }

    @Composable
    private fun Panel(group: ToolGroup, tab: Int, hasCues: Boolean = true, content: @Composable () -> Unit) {
        val tabs = tabsOf(group, hasCues = hasCues)
        CompositionLocalProvider(
            LocalPanelTabs provides PanelTabs(tabs, tabs.getOrNull(tab), group.tint) {},
            LocalSidePanel provides true,
            LocalSheetPanel provides true,
        ) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) { Column { content() } }
        }
    }

    @Test fun home() = shot("00-ru-01-home-360") { Home(false) }

    @Test fun settings() = shot("00-ru-02-settings-360") { SettingsPage(false) }

    @Test fun faces() {
        val ctrl = controller()
        shot("00-ru-03-faces-360") { Panel(ToolGroup.FACES, 0) { BlurPanel(ctrl, false) {} } }
    }

    @Test fun subtitlesMake() {
        val ctrl = controller(cues = false)
        shot("00-ru-04-subtitles-make-360") { Panel(ToolGroup.SUBTITLES, 0, hasCues = false) { SubtitlesPanel(ctrl, ExportOptions(), {}) } }
    }

    @Test fun subtitlesText() {
        val ctrl = controller()
        shot("00-ru-05-subtitles-text-360") { Panel(ToolGroup.SUBTITLES, 1) { SubtitlesPanel(ctrl, ExportOptions(), {}) } }
    }

    /** The export sheet with every warning that fits: no blur is not one of them, so the fast and selfie notes and a bleep that may show. */
    @Test fun exportWarnings() {
        val info = VideoInfo(Uri.parse("file:///x.mp4"), "x.mp4", 1920, 1080, 0, 20_000L, 8_000_000, false, 30f, null, "video/avc")
        shot("00-ru-06-export-warnings-360") {
            ExportSheetBody(
                info, ExportOptions(), {}, onExport = {}, hasSubs = true, hasTranslation = true, action = t("ייצוא"),
                onEditWatermark = {}, onSaveTemplate = {}, audioOnly = false, onAudioOnly = {}, noBlur = false,
                fast = true, maskWarn = 2,
            )
        }
    }

    @Test fun exportNoBlur() {
        val info = VideoInfo(Uri.parse("file:///x.mp4"), "x.mp4", 1920, 1080, 0, 20_000L, 8_000_000, false, 30f, null, "video/avc")
        shot("00-ru-07-export-no-blur-360") {
            ExportSheetBody(
                info, ExportOptions(), {}, onExport = {}, hasSubs = false, hasTranslation = false, action = t("ייצוא"),
                onEditWatermark = null, onSaveTemplate = null, audioOnly = false, onAudioOnly = null, noBlur = true,
            )
        }
    }

    /** The phone editor's tab bar, with a count beside a tab. */
    @Test fun tabBar() = shot("00-ru-10-tab-bar-360") {
        // The row fills what it is given: the height the sheet gives it.
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth().height(64.dp)) {
            SheetGroupRow(ToolGroup.SUBTITLES, setOf(ToolGroup.SUBTITLES, ToolGroup.SOUND), counts = mapOf(ToolGroup.SOUND to 2)) {}
        }
    }

    /** The subtitle style with its hand tuning open (the place chips, among them «Ниже»). */
    @Config(qualifiers = "w360dp-h2600dp-mdpi")
    @Test fun subtitleStyle() {
        rule.setContent { Themed { SubtitleStylePanel(SubtitleStyle(), {}) {} } }
        rule.onNodeWithTag(Tags.SUB_FINE).performClick()
        capture("00-ru-11-subtitle-style-360")
    }

    /** The four detection modes beside each other. */
    @Test fun detection() = shot("00-ru-12-detection-360") {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.padding(Space.L)) { DetectionControls(DetectMode.EXTENDED, 0.4f, {}, {}) }
        }
    }

    /** "Save the changes?" of the template editor: its three buttons. */
    @Test fun leaveTemplate() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        rule.setContent { Themed { TemplateEditorScreen(TemplateStore(context), BuiltInTemplates.all.first(), onClose = {}, onSaved = {}) } }
        rule.onNodeWithTag(Tags.TEMPLATE_EDITOR_NAME).performTextInput("2")
        rule.onNodeWithTag(Tags.TEMPLATE_EDITOR_CLOSE).performClick()
        rule.waitForIdle()
        rule.onNode(isDialog()).captureRoboImage("build/shots/00-ru-13-leave-template-360.png")
    }

    /** Settings > Models: what each model gives. */
    @Config(qualifiers = "w360dp-h2600dp-mdpi")
    @Test fun models() = shot("00-ru-14-models-360") {
        Column(Modifier.padding(Space.L).verticalScroll(rememberScrollState())) { ModelsSettingsContent() }
    }

    /** The export sheet of a translated video, whole: the subtitle choice with the original. */
    @Config(qualifiers = "w360dp-h2000dp-mdpi")
    @Test fun exportTranslated() {
        val info = VideoInfo(Uri.parse("file:///x.mp4"), "x.mp4", 1920, 1080, 0, 20_000L, 8_000_000, false, 30f, null, "video/avc")
        shot("00-ru-15-export-translated-360") {
            ExportSheetBody(
                info, ExportOptions(), {}, onExport = {}, hasSubs = true, hasTranslation = true, action = t("ייצוא"),
                onEditWatermark = {}, onSaveTemplate = {}, audioOnly = false, onAudioOnly = {}, noBlur = false,
            )
        }
    }

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun homeTablet() = shot("00-ru-08-home-1280x800") { Home(true) }

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun settingsTablet() = shot("00-ru-09-settings-1280x800") { SettingsPage(true) }
}
