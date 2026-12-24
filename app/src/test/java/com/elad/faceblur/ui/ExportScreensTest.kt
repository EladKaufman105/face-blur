package com.elad.faceblur.ui

import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.pipeline.AudioStep
import com.elad.faceblur.pipeline.ExportFacts
import com.elad.faceblur.pipeline.ExportHistory
import com.elad.faceblur.pipeline.ExportOptions
import com.elad.faceblur.pipeline.ExportQuality
import com.elad.faceblur.pipeline.ExportSnapshot
import com.elad.faceblur.pipeline.ExportStats
import com.elad.faceblur.pipeline.VideoInfo
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/**
 * The export sheet's qualities in real numbers, and the export's progress screen (the stats' tiles and charts, the live picture's
 * room): behaviour, and pictures in app/build/shots (export23-*).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h1000dp-xhdpi")
class ExportScreensTest {
    @get:Rule val rule = createComposeRule()

    @After fun reset() { I18n.lang = Lang.HE }

    private fun video(source: Int, w: Int = 2160, h: Int = 3840) =
        VideoInfo(Uri.parse("file:///x.mp4"), "x", w, h, 0, 49_000L, source + 128_000, false, 30f, null, "video/avc")

    private class Scene(val width: Dp, val height: Dp, val hebrew: Boolean, val font: Float = 1f)

    private var scene by mutableStateOf(Scene(360.dp, 640.dp, true))

    private fun content(body: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            val s = scene
            I18n.lang = if (s.hebrew) Lang.HE else Lang.EN
            EditorTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (s.hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalDensity provides Density(LocalDensity.current.density, s.font),
                ) {
                    androidx.compose.runtime.key(s) {
                        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.size(s.width, s.height).testTag("screen")) { body() }
                    }
                }
            }
        }
    }

    private fun show(s: Scene) {
        I18n.lang = if (s.hebrew) Lang.HE else Lang.EN
        rule.runOnIdle { scene = s }
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        rule.onNodeWithTag("screen").captureRoboImage("build/shots/export23-$name.png")
    }

    private fun SemanticsNodeInteraction.overflows(): Boolean {
        val out = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        // Not hasVisualOverflow: the layout the semantics hand back says so for a text that shows whole.
        val r = out.first()
        val cut = r.didOverflowHeight || (0 until r.lineCount).any { r.isLineEllipsized(it) }
        return cut
    }

    @Test
    fun theSheetsLineAndSizesFollowTheChosenQuality() {
        var options by mutableStateOf(ExportOptions())
        var info by mutableStateOf(video(20_000_000))
        scene = Scene(360.dp, 800.dp, false)
        content {
            androidx.compose.runtime.key(info) {
                ExportSheetBody(
                    info, options, { options = it }, onExport = {}, hasSubs = false, hasTranslation = false, action = "Export",
                    onEditWatermark = {}, onSaveTemplate = null, audioOnly = false, onAudioOnly = null, noBlur = false,
                )
            }
        }
        val line = { rule.onNodeWithTag(Tags.EXPORT_ESTIMATE) }
        line().performScrollTo()
        // 4K at 20 Mbps is below the recommended rate: High changes nothing, and says so.
        line().assertTextContains("${ltr("2160p")} as the source", substring = true)
        line().assertTextContains("20.0 Mbps", substring = true)
        line().assertTextContains("123 MB", substring = true)
        assertEquals(3, rule.onAllNodesWithTag("export.optionSize", useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithTag(Tags.EXPORT_SAME).assertDoesNotExist()
        rule.onNodeWithText("High").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.EXPORT_SAME).assertExists()
        line().assertTextContains("20.0 Mbps", substring = true)
        rule.onNodeWithText("Saver").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(Tags.EXPORT_SAME).assertDoesNotExist()
        line().assertTextContains("${ltr("2160p")} as the source", substring = true)
        line().assertTextContains("10.0 Mbps", substring = true)
        line().assertTextContains("62 MB", substring = true)
        line().assertTextContains("half the original", substring = true)
        // A lower resolution is the chips' alone, and the line says it.
        rule.onNodeWithText(ltr("1080p")).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1080, options.shortSide)
        assertEquals(ExportQuality.SAVER, options.quality)
        line().assertTextContains("(source ", substring = true)
        line().assertTextContains("of \"Original\"", substring = true)
        rule.runOnIdle { options = ExportOptions(); info = video(20_000_000, 1080, 1920) }
        for (he in listOf(true, false)) {
            for (size in listOf(360.dp to 640.dp, 412.dp to 915.dp, 360.dp to 800.dp)) {
                for (font in listOf(1f, 1.3f)) {
                    show(Scene(size.first, size.second, he, font))
                    rule.onNodeWithTag(Tags.EXPORT_ESTIMATE).performScrollTo()
                    val sizes = rule.onAllNodesWithTag("export.optionSize", useUnmergedTree = true)
                    for (i in 0..2) assertTrue("an option's size is cut at ${size.first} font $font he=$he", !sizes[i].overflows())
                }
            }
        }
        for ((name, s) in listOf("he-360" to Scene(360.dp, 640.dp, true), "en-360" to Scene(360.dp, 640.dp, false), "he-412" to Scene(412.dp, 915.dp, true), "he-360-font13" to Scene(360.dp, 800.dp, true, 1.3f))) {
            show(s)
            rule.runOnIdle { options = ExportOptions(quality = ExportQuality.SAVER) }
            rule.onNodeWithTag(Tags.EXPORT_QUALITY_NOTE).performScrollTo()
            shot("sheet-saver-$name")
            rule.runOnIdle { options = ExportOptions(quality = ExportQuality.HIGH); info = video(3_000_000, 1080, 1920) }
            rule.onNodeWithTag(Tags.EXPORT_QUALITY_NOTE).performScrollTo()
            shot("sheet-same-$name")
            rule.runOnIdle { info = video(20_000_000, 1080, 1920) }
        }
    }

    // ---- the progress screen

    private val facts = ExportFacts(
        srcWidth = 2160, srcHeight = 3840, width = 2160, height = 3840, mime = "video/hevc", encoder = "c2.x.hevc", hardware = true,
        bitrate = 10_500_000, fps = 30f, outFps = 30f, totalFrames = 1459, audio = listOf(AudioStep.COPY),
    )

    /** The stats after [ms] of an export that reads its counters five times a second; 0 frames at the start. */
    private fun stats(ms: Long, f: ExportFacts = facts): ExportStats {
        val h = ExportHistory()
        var out: ExportStats? = null
        var frames = 0.0
        var t = 0L
        while (t <= ms) {
            out = h.add(ExportSnapshot(t, frames.toInt(), frames * 0.2, f))
            t += 200
            frames += 0.2 * (84 + 30 * sin(t / 900.0))
        }
        return out!!
    }

    private var shown by mutableStateOf<ExportStats?>(null)
    private var open by mutableStateOf(true)
    private var portrait by mutableStateOf(true)
    private var header by mutableStateOf(true)

    private fun picture(portrait: Boolean): Bitmap {
        val b = Bitmap.createBitmap(if (portrait) 270 else 480, if (portrait) 480 else 270, Bitmap.Config.ARGB_8888)
        b.eraseColor(0xFF5A6B78.toInt())
        return b
    }

    private fun working() = content {
        val tall = androidx.compose.runtime.remember(portrait) { picture(portrait) }
        Column {
            // The header's room (the app gives it to the open stats on a phone).
            Spacer(Modifier.height(if (header) 72.dp else 0.dp))
            WorkingLayout(
                wide = scene.width >= 840.dp,
                frameAspect = tall.width.toFloat() / tall.height,
                frame = { m -> LiveFrame(tall, isLive = true, label = "live", modifier = m) },
                progress = {
                    ExportProgressCard(
                        mp3 = false, progress = 0.47f, elapsedMs = 7_000, leftMs = 8_000,
                        showStats = open, stats = shown, onPercent = { open = !open }, onCancel = {},
                    )
                },
            )
        }
    }

    private fun bounds(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()

    private fun sameHeight(a: String, b: String) {
        val x = bounds("exportStat.$a")
        val y = bounds("exportStat.$b")
        assertEquals("$a and $b", x.height.value, y.height.value, 0.6f)
        assertEquals("$a and $b start together", x.top.value, y.top.value, 0.6f)
    }

    private fun moreDetails() {
        rule.onNodeWithText(if (scene.hebrew) "עוד פרטים" else "More details").performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test
    fun theStatsTilesAreOneHeightARowAndTheChartsSpanThem() {
        shown = stats(400)
        working()
        for (he in listOf(true, false)) {
            for (font in listOf(1f, 1.3f)) {
                show(Scene(360.dp, 800.dp, he, font))
                moreDetails()
                for ((ms, _) in listOf(400L to "start", 15_000L to "15s", 180_000L to "3min")) {
                    rule.runOnIdle { shown = stats(ms) }
                    rule.waitForIdle()
                    sameHeight("FPS", "FRAMES")
                    sameHeight("BLUR", "ENCODER")
                    sameHeight("BITRATE", "AUDIO")
                    // The charts are as wide as their tiles inside (the padding each side).
                    for (cell in listOf("FPS", "BLUR")) {
                        val tile = bounds("exportStat.$cell")
                        val chart = bounds("exportStat.chart.$cell")
                        assertEquals("$cell chart", (tile.width - Space.M * 2).value, chart.width.value, 1f)
                    }
                    for (inner in listOf("chart.FPS" to "FPS", "chart.BLUR" to "BLUR", "framesBar" to "FRAMES")) {
                        val tile = bounds("exportStat.${inner.second}")
                        val part = bounds("exportStat.${inner.first}")
                        assertTrue("${inner.first} is out of its tile", part.left >= tile.left && part.right <= tile.right && part.bottom <= tile.bottom)
                    }
                }
            }
        }
    }

    /** From two samples on the chart is drawn across its whole width (not a sliver at one edge). */
    @Test
    fun aChartOfTwoSamplesReachesBothEdges() {
        shown = stats(400)
        assertEquals(2, shown!!.fpsHistory.values.size)
        working()
        show(Scene(360.dp, 800.dp, true))
        val file = File("build/tmp/export23-chart.png").also { it.parentFile?.mkdirs() }
        fun chart(): Bitmap {
            rule.waitForIdle()
            rule.onNodeWithTag("exportStat.chart.FPS", useUnmergedTree = true).performScrollTo().captureRoboImage(file.path)
            return BitmapFactory.decodeFile(file.path)
        }
        val two = chart()
        rule.runOnIdle { shown = stats(0) }
        val none = chart()
        for (x in listOf(2, two.width / 2, two.width - 3)) assertNotEquals("nothing drawn at $x of ${two.width}", none.getPixel(x, none.height - 3), two.getPixel(x, two.height - 3))
    }

    @Test
    fun theLivePictureIsNeverASliver() {
        shown = stats(15_000)
        working()
        for (he in listOf(true, false)) {
            for (size in listOf(360.dp to 640.dp, 412.dp to 915.dp, 360.dp to 800.dp)) {
                for (font in listOf(1f, 1.3f)) {
                    for (tall in listOf(true, false)) {
                        rule.runOnIdle { portrait = tall; open = false }
                        show(Scene(size.first, size.second, he, font))
                        for (stage in 0..2) {
                            if (stage == 1) rule.runOnIdle { open = true }
                            if (stage == 2) moreDetails()
                            rule.waitForIdle()
                            val b = rule.onNodeWithTag(LIVE_FRAME_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot()
                            // A wide picture's own height at full width is less than the minimum: then all of it.
                            val own = (size.first - Space.XL * 2) * (if (tall) 480f / 270f else 270f / 480f)
                            val least = if (own < MIN_LIVE_HEIGHT) own else MIN_LIVE_HEIGHT
                            assertTrue("${size.first}x${size.second} font $font tall=$tall stage $stage: ${b.height}, under $least", b.height >= least - 1.dp)
                            assertTrue("wider than the screen: ${b.width}", abs(b.width.value) <= (size.first - Space.XL * 2).value + 1f)
                        }
                    }
                }
            }
        }
    }

    /** The bar and Cancel are on the screen, whole, however much the stats show (checked with the header still there: the worst case). */
    @Test
    fun cancelAndTheBarAreAlwaysOnTheScreen() {
        shown = stats(15_000)
        open = false
        working()
        for (he in listOf(true, false)) {
            // 360x400: a short split-screen window.
            for (size in listOf(360.dp to 640.dp, 360.dp to 800.dp, 412.dp to 915.dp, 360.dp to 400.dp)) {
                for (font in listOf(1f, 1.3f, 2f)) {
                    rule.runOnIdle { open = false }
                    show(Scene(size.first, size.second, he, font))
                    for (stage in 0..2) {
                        if (stage == 1) rule.runOnIdle { open = true }
                        if (stage == 2) moreDetails()
                        rule.waitForIdle()
                        val what = "${size.first}x${size.second} font $font he=$he stage $stage"
                        val cancel = rule.onNodeWithText(if (he) "ביטול" else "Cancel")
                        cancel.assertIsDisplayed()
                        for ((name, node) in listOf("Cancel" to cancel, "the bar" to rule.onNodeWithTag("work.bar", useUnmergedTree = true))) {
                            val b = node.getUnclippedBoundsInRoot()
                            assertTrue("$what: $name ends at ${b.bottom}", b.top >= 0.dp && b.bottom <= size.second + 0.5.dp)
                            assertEquals("$what: $name is cut", b.height.value, node.getBoundsInRoot().height.value, 0.6f)
                        }
                        assertTrue("$what: Cancel is squeezed", cancel.getUnclippedBoundsInRoot().height >= 40.dp)
                    }
                }
            }
        }
    }

    /** A 16:9 picture is lower than 200 dp at full width: it is shown when its own height fits, not only when 200 dp do. */
    @Test
    fun aWidePictureIsShownWhereItsOwnHeightFits() {
        shown = stats(15_000)
        open = false
        portrait = false
        header = false
        working()
        val own = (360.dp - Space.XL * 2) * (270f / 480f)
        show(Scene(360.dp, 800.dp, true))
        // How much the screen needs, measured on a tall one: then one with room for that, but not for a 200 dp picture.
        val picture = rule.onNodeWithTag(LIVE_FRAME_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(own.value, picture.height.value, 1f)
        val cancelBottom = rule.onNodeWithText("ביטול").getUnclippedBoundsInRoot().bottom
        // Picture, gap and card with its padding, plus the screen's padding above and below.
        val used = cancelBottom + Space.L - picture.top + Space.L * 2
        show(Scene(360.dp, used + 10.dp, true))
        assertEquals(own.value, rule.onNodeWithTag(LIVE_FRAME_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot().height.value, 1f)
    }

    @Test
    fun picturesOfTheProgressScreen() {
        shown = stats(15_000)
        working()
        val sizes = listOf("360x640" to (360.dp to 640.dp), "412x915" to (412.dp to 915.dp), "360x800" to (360.dp to 800.dp))
        for (he in listOf(true, false)) {
            for ((name, size) in sizes) {
                if (!he && name != "360x800") continue
                val lang = if (he) "he" else "en"
                rule.runOnIdle { open = false; header = true; shown = stats(15_000) }
                show(Scene(size.first, size.second, he))
                shot("work-$name-$lang-1closed")
                rule.runOnIdle { open = true; header = false }
                shot("work-$name-$lang-2open")
                moreDetails()
                shot("work-$name-$lang-3details")
            }
        }
        rule.runOnIdle { open = true; header = false; shown = stats(400) }
        show(Scene(360.dp, 800.dp, true))
        shot("work-360x800-he-start")
        // Three minutes in, of a longer video (the frames stay under their total).
        rule.runOnIdle { shown = stats(180_000, facts.copy(totalFrames = 36_000)) }
        moreDetails()
        shot("work-360x800-he-3min-details")
        // The whole card, however long, with the details open.
        show(Scene(360.dp, 1400.dp, true))
        moreDetails()
        shot("work-card-he-details")
        show(Scene(360.dp, 1400.dp, true, 1.3f))
        moreDetails()
        shot("work-card-he-font13")
        rule.runOnIdle { shown = stats(15_000, facts.copy(width = 1080, height = 1920, audio = listOf(AudioStep.VOICE, AudioStep.SFX, AudioStep.CUTS))) }
        show(Scene(360.dp, 1400.dp, false, 1.3f))
        moreDetails()
        shot("work-card-en-font13-resized")
        show(Scene(1280.dp, 800.dp, true))
        shot("work-tablet-he")
    }
}
