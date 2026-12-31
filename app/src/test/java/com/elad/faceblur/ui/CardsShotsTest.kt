package com.elad.faceblur.ui

import android.net.Uri
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.elad.faceblur.MainViewModel
import com.elad.faceblur.batch.Batch
import com.elad.faceblur.batch.BatchItem
import com.elad.faceblur.batch.ItemStatus
import com.elad.faceblur.models.ModelDownloads
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import java.io.RandomAccessFile
import org.junit.Assert.assertTrue
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box as FaceBox
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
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
import com.elad.faceblur.template.BuiltInTemplates
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.TreeMap

/** Pictures of the menus laid out as cards (CI prints them, ci/print-shots.py). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class CardsShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val out = File("build/shots").also { it.mkdirs() }
    private val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 10_000, 8_000_000, false, 30f, null)

    @After fun reset() {
        I18n.lang = Lang.HE
        ModelDownloads.resetForTest()
        ModelStore.resetForTest()
    }

    private fun controller(searched: Boolean = true): EditorController {
        val tracks = (0 until if (searched) 3 else 0).map { k -> TreeMap<Int, FaceBox>().apply { for (f in 0..120) put(f, FaceBox(0.2f + 0.3f * k, 0.4f, 0.15f, 0.1f)) } }
        val analysis = AnalysisResult(LongArray(300) { it * 33_333L }, IntArray(0), FloatArray(600), emptyMap(), tracks, 1080, 1920, 0, 30f, null)
        val session = EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0, subtitlesOnly = !searched)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return EditorController(session, CoroutineScope(SupervisorJob() + Dispatchers.Main), context, ModelManager(context))
    }

    private fun shot(name: String, lang: Lang = Lang.HE, light: Boolean = false, scale: Float = 1f, content: @Composable () -> Unit) {
        I18n.lang = lang
        val body: @Composable () -> Unit = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) { content() }
        }
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (lang == Lang.HE) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(LocalDensity.current.density, scale),
                LocalSidePanel provides true,
            ) {
                if (light) FaceBlurTheme(ThemeMode.LIGHT) { body() } else EditorTheme { body() }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(File(out, "00-0-0-cards-$name.png").path)
    }

    private fun faces(name: String, lang: Lang = Lang.HE, light: Boolean = false, scale: Float = 1f) {
        val ctrl = controller()
        shot(name, lang, light, scale) { BlurPanel(ctrl, busy = false) {} }
    }

    @Test fun facesDark() = faces("01-faces")
    @Test fun facesLight() = faces("02-faces-light", light = true)
    @Test fun facesRussian() = faces("03-faces-ru", Lang.RU)
    @Test fun facesLarge() = faces("04-faces-2x", scale = 2f)

    private val mark = Watermark(text = "@walk")

    @Test fun watermarkDark() = shot("05-watermark") { WatermarkPanel(mark, {}, {}) }
    @Test fun watermarkRussian() = shot("06-watermark-ru", Lang.RU, scale = 1.3f) { WatermarkPanel(mark, {}, {}) }

    private fun templates(name: String, lang: Lang, light: Boolean = false) = shot(name, lang, light) {
        val rows = BuiltInTemplates.all.map(::templateRow)
        TemplateSheetContent(rows, rows.first().id, {}, emptyList(), {}, {}, {})
    }

    @Test fun templateSheet() = templates("07-templates", Lang.HE)
    @Test fun templateSheetLight() = templates("08-templates-ru-light", Lang.RU, light = true)

    private fun export(name: String, lang: Lang, light: Boolean = false) = shot(name, lang, light) {
        ExportSheetBody(
            info, ExportOptions(), {}, onExport = {}, hasSubs = true, hasTranslation = true, action = t("ייצא"),
            onEditWatermark = {}, onSaveTemplate = {}, audioOnly = false, onAudioOnly = {}, noBlur = true,
        )
    }

    @Test fun exportSheet() = export("09-export", Lang.HE)
    @Test fun exportSheetLight() = export("10-export-ru-light", Lang.RU, light = true)

    @Test fun properties() {
        val ctrl = controller()
        ctrl.select(ctrl.model.tracks.first().id)
        shot("11-properties") { PropertiesPanel(ctrl, busy = false, com.elad.faceblur.subs.SubtitleStyle()) }
    }

    @Test fun cut() {
        val ctrl = controller()
        shot("12-cut") { CutPanel(ctrl) }
    }

    @Test fun background() {
        val ctrl = controller()
        shot("13-background") { BackgroundPanel(ctrl) }
    }

    @Test fun sound() {
        val ctrl = controller()
        shot("14-sound") { VoicePanel(ctrl) }
    }

    /** The face pack as installed (sparse files of the right sizes): the usual state, with no download card in the menu. */
    private fun installFaces() {
        ModelDownloads.resetForTest()
        ModelStore.resetForTest()
        val store = ModelStore.get(ApplicationProvider.getApplicationContext())
        store.dir.mkdirs()
        for (f in store.registry[PackId.FACES].files) RandomAccessFile(File(store.dir, f.name), "rw").use { it.setLength(f.size) }
        assertTrue(store.markInstalled(PackId.FACES))
    }

    private fun assertWhole(tag: String) {
        val node = rule.onNodeWithTag(tag).fetchSemanticsNode()
        val shown = node.boundsInRoot
        assertTrue("$tag is cut: $shown of ${node.size}", shown.height >= node.size.height - 1)
        assertTrue("$tag is below the screen: $shown", shown.bottom <= rule.onRoot().fetchSemanticsNode().size.height + 1)
    }

    /** Faces with nothing searched yet, in the phone's tool sheet as it opens: "find faces" is there without scrolling. */
    private fun notSearched(name: String, width: Int, height: Int, snap: SheetSnap) {
        installFaces()
        val ctrl = controller(searched = false)
        shot(name) {
            Column(Modifier.size(width.dp, height.dp)) {
                Box(Modifier.height(24.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    PhoneSheetLayout(
                        state = SheetState(snap),
                        keyboard = false,
                        topBar = { Box(Modifier.fillMaxWidth().height(56.dp)) },
                        video = { m -> Box(m.background(Color.Black)) },
                        transport = { Box(Modifier.fillMaxWidth().height(48.dp)) },
                        timeline = { _, _ -> Box(Modifier.fillMaxSize()) },
                        alert = {},
                        groups = { SheetGroupRow(ToolGroup.FACES, emptySet()) {} },
                        body = {
                            CompositionLocalProvider(LocalSheetPanel provides true) { BlurPanel(ctrl, busy = false) {} }
                        },
                    )
                }
                Box(Modifier.height(24.dp))
            }
        }
        assertWhole(Tags.FIND_FACES)
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun findFacesIsInViewOnAHalfOpenSheet() = notSearched("15-not-searched", 390, 844, SheetSnap.HALF)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun findFacesIsInViewOnASmallPhone() = notSearched("16-not-searched-small", 360, 640, SheetSnap.FULL)

    /** A template that needs a model that is missing: the button is off, and the model's card says why without scrolling. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun templateMissingModelIsInView() {
        val rows = BuiltInTemplates.all.map(::templateRow)
        shot("17-template-missing") { TemplateSheetContent(rows, rows.first().id, {}, listOf(PackId.FACES), {}, {}, {}) }
        assertWhole(Tags.modelCard(PackId.FACES))
    }

    /**
     * With a missing model at any text size, a short or usual phone, Hebrew and Russian: the choices, "save as template", X and the
     * whole of Apply can still be reached (pinned or scrolled to).
     */
    @Test fun templateMissingModelLeavesEverythingReachable() {
        val rows = BuiltInTemplates.all.map(::templateRow)
        var case by mutableStateOf(Triple(Lang.HE, 1f, 640))
        rule.setContent {
            val (lang, scale, height) = case
            CompositionLocalProvider(
                LocalLayoutDirection provides if (lang == Lang.HE) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(LocalDensity.current.density, scale),
            ) {
                key(case) {
                    EditorTheme {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.size(360.dp, height.dp)) {
                            TemplateSheetContent(rows, rows.first().id, {}, listOf(PackId.FACES), {}, {}, {})
                        }
                    }
                }
            }
        }
        for (lang in listOf(Lang.HE, Lang.RU)) for (scale in listOf(1f, 1.5f, 2f)) for (height in listOf(640, 780)) {
            rule.runOnUiThread {
                I18n.lang = lang
                case = Triple(lang, scale, height)
            }
            rule.waitForIdle()
            val at = "$lang ${scale}x 360x$height"
            rule.onNodeWithContentDescription(t("סגור")).assertIsDisplayed()
            for (tag in listOf(Tags.TEMPLATE_ROW_NONE, Tags.templateRow(rows.last().id), Tags.TEMPLATE_SAVE, Tags.TEMPLATE_APPLY)) {
                val node = rule.onNodeWithTag(tag)
                // A pinned one has no scroll to be brought into view by.
                runCatching { node.performScrollTo() }
                rule.waitForIdle()
                val found = node.fetchSemanticsNode()
                assertTrue("$at: $tag is cut (${found.boundsInRoot} of ${found.size})", found.boundsInRoot.height >= found.size.height - 1)
                node.assertIsDisplayed()
            }
            rule.onNodeWithContentDescription(t("סגור")).assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun templateMissingModelLargeText() {
        val rows = BuiltInTemplates.all.map(::templateRow)
        shot("19-template-missing-2x", scale = 2f) { TemplateSheetContent(rows, rows.first().id, {}, listOf(PackId.FACES), {}, {}, {}) }
    }

    /** A finished batch: the video that needs a look has its red "check" button. */
    @Test fun batchNeedsCheck() {
        val items = listOf(ItemStatus.NO_FACES, ItemStatus.SAVED).mapIndexed { i, st ->
            BatchItem(i, Uri.EMPTY, "walk$i.mp4", 10_000, null).apply { status = st; projectId = "p$i" }
        }
        val batch = Batch(items, com.elad.faceblur.template.TemplateSettings(), "ONIT").apply { finished = true }
        val vm = MainViewModel(ApplicationProvider.getApplicationContext())
        shot("18-batch-check") {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { BatchRunContent(vm, batch) }
        }
    }

    /** A padding stored from another slider's range never reads as under 0% or over 100%. */
    @Test
    fun areaPercentStaysInRange() {
        assertEquals(0, areaPercent(1.1f))
        assertEquals(50, areaPercent(1.6f))
        assertEquals(100, areaPercent(2.4f))
    }
}
