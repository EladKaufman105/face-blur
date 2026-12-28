package com.elad.faceblur.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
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
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.pipeline.Watermark
import com.elad.faceblur.subs.ModelManager
import com.elad.faceblur.subs.SubtitleStyle
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.TreeMap

/**
 * Every panel under the shared header starts on the header's 16 dp side margin, and the names of a group's tabs are whole on a 360 dp
 * phone.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class PanelMarginsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File("build/shots").also { it.mkdirs() }

    @After fun reset() { I18n.lang = Lang.HE }

    private class Shown(val name: String, val group: ToolGroup, val tab: Int, val content: @Composable (EditorController) -> Unit, val before: (EditorController) -> Unit = {})

    private val panels = listOf(
        Shown("faces", ToolGroup.FACES, 0, { BlurPanel(it, false) {} }),
        Shown("cut", ToolGroup.EDIT, 0, { CutPanel(it) }),
        Shown("stabilize", ToolGroup.EDIT, 1, { StabilizePanel(it) }),
        Shown("background", ToolGroup.PICTURE, 0, { BackgroundPanel(it) }),
        Shown("format", ToolGroup.PICTURE, 1, { FramePanel(ExportOptions(), {}, {}) }),
        Shown("watermark", ToolGroup.PICTURE, 2, { WatermarkPanel(Watermark(), {}, {}) }),
        Shown("create", ToolGroup.SUBTITLES, 0, { SubtitlesPanel(it, ExportOptions(), {}) }),
        Shown("text", ToolGroup.SUBTITLES, 1, { AllSubtitlesPanel(it) }),
        Shown("style", ToolGroup.SUBTITLES, 2, { SubtitleStylePanel(SubtitleStyle(), {}) {} }),
        Shown("cleanup", ToolGroup.SOUND, 0, { VoicePanel(it) }, { it.soundTab = SoundTab.CLEAN.index }),
        Shown("voice", ToolGroup.SOUND, 1, { VoicePanel(it) }, { it.soundTab = SoundTab.VOICE.index }),
        Shown("effects", ToolGroup.SOUND, 2, { VoicePanel(it) }, { it.soundTab = SoundTab.SFX.index }),
    )

    private fun controller(): EditorController {
        val tracks = (0..2).map { k -> TreeMap<Int, FaceBox>().apply { for (f in 0..120) put(f, FaceBox(0.2f + 0.3f * k, 0.4f, 0.15f, 0.1f)) } }
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), tracks, 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0)
        session.model.setSentences(listOf(NewCue(1000, 3400, "שלום לכולם", "", "he", listOf(TimedWord(1000, 1400), TimedWord(3000, 3400)))))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), context, ModelManager(context))
    }

    private var shown by mutableStateOf<Shown?>(null)
    private var hebrew by mutableStateOf(true)
    private var font by mutableFloatStateOf(1f)

    private fun show() {
        val ctrl = controller()
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(
                LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(density, font),
            ) {
                EditorTheme {
                    val s = shown ?: return@EditorTheme
                    key(s.name, hebrew, font) {
                        s.before(ctrl)
                        val tabs = tabsOf(s.group, true)
                        CompositionLocalProvider(LocalPanelTabs provides PanelTabs(tabs, tabs.getOrNull(s.tab), MaterialTheme.colorScheme.primary) {}) {
                            Surface(color = MaterialTheme.colorScheme.surfaceContainer) { s.content(ctrl) }
                        }
                    }
                }
            }
        }
    }

    private fun set(s: Shown, he: Boolean, scale: Float = 1f) {
        I18n.lang = if (he) Lang.HE else Lang.EN
        hebrew = he
        font = scale
        shown = s
        rule.waitForIdle()
    }

    private val wrong = LinkedHashSet<String>()

    /** Fails with [wrong], drawn as a picture too: the CI log shows a failed assertion's line and not its message, but it prints the pictures. */
    private fun verdict(name: String) {
        if (wrong.isEmpty()) return
        val picture = Bitmap.createBitmap(720, 40 + 30 * wrong.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = Paint().apply { color = android.graphics.Color.BLACK; textSize = 22f }
        wrong.forEachIndexed { i, line -> canvas.drawText(line, 8f, 36f + 30 * i, paint) }
        File(out, "00-0-0-$name-failures.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fail(wrong.joinToString("\n"))
    }

    @Test fun everyPanelStartsOnTheHeadersMargin() {
        show()
        for (s in panels) {
            for (he in listOf(true, false)) {
                set(s, he)
                val at = "${s.name} ${if (he) "he" else "en"}"
                if (s.name in listOf("background", "style", "effects")) rule.onRoot().captureRoboImage(File(out, "00-1-margins-${s.name}-${if (he) "he" else "en"}.png").path)
                val px = rule.activity.resources.displayMetrics.density
                val width = 360 * px
                val under = rule.onNodeWithTag(Tags.PANEL_DONE).fetchSemanticsNode().boundsInRoot.bottom
                // What is drawn under the header, but for what is as wide as the screen (the scrolling containers) and sliders, whose
                // semantics box is wider than they are.
                val starts = rule.onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true).fetchSemanticsNodes()
                    .filter { !it.config.contains(SemanticsProperties.ProgressBarRangeInfo) }
                    .map { it.boundsInRoot }
                    .filter { it.top >= under && it.width > 0 && it.height > 0 && it.width < width - 1 }
                    .map { (if (he) width - it.right else it.left) / px }
                val start = starts.minOrNull()
                // 16 dp; 20 where the first thing is a segment, inside its track's 4 dp.
                if (start == null || start < 15.5f || start > 20.5f) wrong.add("$at: the content starts at $start dp")
            }
        }
        verdict("margins")
    }

    @Test fun tabNamesAreWholeOnANarrowPhone() {
        show()
        for (s in panels.filter { tabsOf(it.group, true).size > 1 }) {
            for (he in listOf(true, false)) {
                for (scale in listOf(1f, 1.15f)) {
                    set(s, he, scale)
                    if (s.name == "background") rule.onRoot().captureRoboImage(File(out, "00-1-tabs-${if (he) "he" else "en"}-x$scale.png").path)
                    val tab = tabsOf(s.group, true)[s.tab]
                    val node = rule.onNode(
                        hasAnyAncestor(hasTestTag(tab.tag)) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                        useUnmergedTree = true,
                    ).fetchSemanticsNode()
                    val results = mutableListOf<TextLayoutResult>()
                    node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
                    if (results.single().isLineEllipsized(0)) wrong.add("${s.name} ${if (he) "he" else "en"} x$scale: \"${tab.label}\" is cut")
                }
            }
        }
        verdict("tabs")
    }

    /**
     * At every width and font scale, sizing the tabs by their names cuts no name that an equal segment shows whole, and makes no tab
     * narrower than an equal one unless it keeps 48 dp.
     */
    @Test
    @Config(qualifiers = "w412dp-h800dp-xhdpi")
    fun tabsSizedByNameCutNothingThatEqualTabsShow() {
        var tabs by mutableStateOf(emptyList<GroupTab>())
        var width by mutableFloatStateOf(360f)
        var round by mutableStateOf("")
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(
                LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(density, font),
            ) {
                EditorTheme {
                    if (tabs.isEmpty()) return@EditorTheme
                    key(round) {
                        CompositionLocalProvider(LocalPanelTabs provides PanelTabs(tabs, tabs[0], MaterialTheme.colorScheme.primary) {}) {
                            Box(Modifier.width(width.dp)) { PanelHeader("", MaterialTheme.colorScheme.primary, {}) }
                        }
                    }
                }
            }
        }
        val px = rule.activity.resources.displayMetrics.density
        for (he in listOf(true, false)) {
            I18n.lang = if (he) Lang.HE else Lang.EN
            val rows = ToolGroup.entries.flatMap { listOf(tabsOf(it, true), tabsOf(it, false)) }.filter { it.size > 1 }.distinct()
            for (row in rows) {
                for (w in listOf(320f, 360f, 393f)) {
                    for (scale in listOf(1f, 1.15f, 1.3f, 1.5f, 2f)) {
                        hebrew = he
                        font = scale
                        width = w
                        tabs = row
                        round = "$he ${row.map { it.tag }} $w $scale"
                        rule.waitForIdle()
                        val widths = row.map { rule.onNodeWithTag(it.tag).fetchSemanticsNode().boundsInRoot.width }
                        // The tabs share one row, so this is what each would be if they were equal.
                        val equal = widths.sum() / row.size
                        row.forEachIndexed { i, tab ->
                            val at = "${tab.label} ${w.toInt()} x$scale"
                            val node = rule.onNode(hasAnyAncestor(hasTestTag(tab.tag)) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
                                .fetchSemanticsNode()
                            val results = mutableListOf<TextLayoutResult>()
                            node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
                            val laid = results.single()
                            val input = laid.layoutInput
                            val whole = TextMeasurer(input.fontFamilyResolver, input.density, input.layoutDirection)
                                .measure(input.text, input.style, softWrap = false).size.width
                            if (whole <= equal - 2 * Space.XS.value * px - 1 && laid.isLineEllipsized(0)) wrong.add("$at: cut, though whole in an equal tab")
                            if (widths[i] < equal - 1.5f && widths[i] < MinTouch.value * px - 1.5f) wrong.add("$at: ${widths[i] / px} dp, equal ${equal / px}")
                        }
                    }
                }
            }
        }
        verdict("tabfit")
    }
}

