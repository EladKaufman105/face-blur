package com.elad.faceblur.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.analysis.AnalysisResult
import com.elad.faceblur.analysis.Box as FaceBox
import com.elad.faceblur.edit.EditSession
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.effects.BlurMode
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.pipeline.Settings
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.prefs.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.TreeMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The label of a first search with everything that can share its stage (the guides' menu, a message, the add hint, subtitles at the
 * top, the full screen's own notices and controls), on short and tall stages at font scales 1 to 2: the label is whole, inside the
 * stage, and nothing is over it. The real composables; the video is a black box.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class NoticeStackTest {
    @get:Rule val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @After fun reset() {
        I18n.lang = Lang.HE
        scope.cancel()
    }

    private val ctrl by lazy {
        val times = LongArray(30) { it * 33_333L }
        val analysis = AnalysisResult(times, IntArray(0), FloatArray(60), emptyMap(), emptyList<TreeMap<Int, FaceBox>>(), 1080, 1920, 0, 30f, null)
        val info = VideoInfo(Uri.EMPTY, "walk.mp4", 1080, 1920, 0, 1_000, 8_000_000, false, 30f, null)
        EditorController(EditSession(info, Settings(BlurMode.BLUR, 0.6f, 1.6f, false), analysis, 0, subtitlesOnly = true), scope, ApplicationProvider.getApplicationContext())
    }

    private data class Stage(
        val width: Dp, val height: Dp, val font: Float, val full: Boolean = false, val low: Boolean = false,
        val menu: Boolean = false, val message: Boolean = false, val adding: Boolean = false,
    ) {
        override fun toString() = "${width.value.toInt()}x${height.value.toInt()} font=$font" +
            listOf("full" to full, "subtitles-top" to low, "guides" to menu, "message" to message, "add" to adding).filter { it.second }.joinToString("") { " " + it.first }
    }

    private var stage by mutableStateOf(Stage(360.dp, 320.dp, 1f))

    @Composable
    private fun BoxScope.Corner() {
        Box(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(40.dp).testTag(Tags.FULL_OPEN))
    }

    /** The stage as the editor makes it (see EditorVideoArea). */
    @Composable
    private fun TheStage(s: Stage) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, s.font)) {
            Box(Modifier.size(s.width, s.height).clipToBounds().background(Color.Black).testTag(STAGE)) {
                if (!s.full) Corner()
                NotYetBlurred(
                    s.full, s.low, Modifier.matchParentSize(),
                    top = {
                        if (s.menu) SafeZoneBar(ctrl.safePlatform, {}, false, {}, {})
                        if (s.full) FullPreviewNotices(ctrl)
                    },
                    foot = { if (!s.full) EditorMessages(ctrl, Modifier.testTag(Tags.EDITOR_MESSAGES)) },
                )
                if (s.full) FullPreviewControls(true, true, 0.25f, "0:03 / 0:12", {}, {}, {})
            }
        }
    }

    private fun show(hebrew: Boolean) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FaceBlurTheme(ThemeMode.DARK) {
                CompositionLocalProvider(LocalLayoutDirection provides if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr) { TheStage(stage) }
            }
        }
    }

    private fun bounds(tag: String): DpRect = rule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()

    private fun overlap(a: DpRect, b: DpRect) =
        a.left.value < b.right.value - 0.5f && b.left.value < a.right.value - 0.5f && a.top.value < b.bottom.value - 0.5f && b.top.value < a.bottom.value - 0.5f

    private var messages = 0

    private fun check(s: Stage, short: Boolean? = null) {
        // (Set on the screen's own thread and told at once: the test's clock is held, and nothing else would take the change in.)
        rule.runOnUiThread {
            stage = s
            // (A new text every time: one already up goes by its own time.)
            ctrl.notice = if (s.message) "A message that is long enough to take two lines on a narrow stage, and more ${++messages}" else null
            ctrl.addMode = s.adding
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeBy(1500)
        val box = bounds(STAGE)
        val label = bounds(Tags.NOT_YET_BLURRED)
        assertTrue("$s: the label is cut: $label in $box", label.left.value >= box.left.value - 0.5f && label.right.value <= box.right.value + 0.5f && label.top.value >= box.top.value - 0.5f && label.bottom.value <= box.bottom.value + 0.5f)
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag(Tags.NOT_YET_BLURRED).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val text = layouts.single()
        // (By its lines: a one-line text that wraps its content is told as overflowing by a rounding.)
        assertFalse("$s: the label's text is cut at its foot", text.didOverflowHeight)
        for (line in 0 until text.lineCount) {
            assertFalse("$s: the label's text is shortened", text.isLineEllipsized(line))
            val wide = text.getLineRight(line) - text.getLineLeft(line)
            assertTrue("$s: line $line of the label is wider than it: $wide in ${text.size}", wide <= text.size.width + 2f)
        }
        val said = text.layoutInput.text.text
        val whole = if (I18n.lang == Lang.HE) "הפנים עוד לא טושטשו · הטשטוש יופיע בסיום" else "Faces aren't blurred yet · the blur appears when it's done"
        assertTrue("$s: \"$said\"", said == whole || said == whole.substringBefore(" · "))
        if (short != null) assertEquals("$s: \"$said\"", short, said != whole)
        val others = buildList {
            if (s.menu) add("the guides' menu" to bounds(Tags.SAFE_ZONE + ".chooser"))
            if (!s.full && (s.message || s.adding)) add("the messages" to bounds(Tags.EDITOR_MESSAGES))
            if (s.full && s.message) add("the message" to bounds(Tags.FULL_NOTICE))
            if (s.full) {
                add("the exit button" to bounds(Tags.FULL_EXIT))
                add("the play button" to bounds(Tags.FULL_PLAY))
                add("the seek bar" to bounds(Tags.FULL_SEEK))
            } else {
                add("the full-screen button" to bounds(Tags.FULL_OPEN))
            }
        }
        for ((what, b) in others) assertFalse("$s: $what is over the label: $b, $label", overlap(label, b))
        // Nothing of the column over anything else of it either.
        val column = others.filter { !it.first.endsWith("button") && it.first != "the seek bar" }
        for (i in column.indices) for (j in i + 1 until column.size) assertFalse("$s: ${column[i].first} over ${column[j].first}", overlap(column[i].second, column[j].second))
        if (s.message && s.height >= 320.dp) {
            val m = bounds(if (s.full) Tags.FULL_NOTICE else Tags.EDITOR_MESSAGES)
            assertTrue("$s: the case has no message on screen", m.bottom.value - m.top.value > 20f)
            if (s.full) for (tag in listOf(Tags.FULL_EXIT, Tags.FULL_PLAY)) assertFalse("$s: the message is over $tag", overlap(m, bounds(tag)))
        }
        // At its edge.
        if (s.low) assertTrue("$s: the label is not at the foot: $label", box.bottom.value - label.bottom.value <= 80.5f)
        else assertTrue("$s: the label is not at the top: $label", label.top.value - box.top.value <= 72.5f)
    }

    private val fonts = listOf(1f, 1.3f, 1.5f, 2f)

    /** Temporary: what failed, as a picture, so it is seen in the log. */
    private fun <T> told(name: String, block: () -> T): T = try {
        block()
    } catch (e: Throwable) {
        val bitmap = android.graphics.Bitmap.createBitmap(720, 640, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.BLACK; textSize = 22f }
        (e.toString() + " @ " + e.stackTrace.firstOrNull { "NoticeStackTest" in it.className }).chunked(60).forEachIndexed { i, line -> canvas.drawText(line, 8f, 30f + 28f * i, paint) }
        java.io.File("build/shots").mkdirs()
        java.io.File("build/shots/00-failure-$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        throw e
    }

    private fun combinations(hebrew: Boolean) = told("combos-$hebrew") {
        show(hebrew)
        for (font in fonts) for (height in listOf(72, 96, 120, 320)) for (low in listOf(false, true)) {
            for ((menu, message, adding) in listOf(Triple(false, false, false), Triple(true, false, false), Triple(false, true, false), Triple(false, false, true), Triple(true, true, true))) {
                check(Stage(360.dp, height.dp, font, low = low, menu = menu, message = message, adding = adding), short = if (height >= 320) false else null)
            }
        }
        // Full screen, upright and on its side.
        for (font in fonts) for ((w, h) in listOf(360 to 640, 640 to 360)) for (low in listOf(false, true)) for (message in listOf(false, true)) {
            check(Stage(w.dp, h.dp, font, full = true, low = low, message = message), short = false)
        }
    }

    @Config(qualifiers = "w640dp-h640dp-xhdpi")
    @Test fun nothingIsOverTheLabelHe() = combinations(true)

    @Config(qualifiers = "w640dp-h640dp-xhdpi")
    @Test fun nothingIsOverTheLabelEn() = combinations(false)

    /** With the search's player failed the cover takes the taps: the button that asks for one is off. */
    @Test fun noBlurIsAskedForUnderTheCoverOfAFailedPlayer() {
        ctrl.packReadyOverride = true
        ctrl.lowMemoryOverride = false
        ctrl.analyzeOverride = { awaitCancellation() }
        rule.setContent { FaceBlurTheme(ThemeMode.DARK) { AddBlurButton(ctrl, busy = false) } }
        rule.runOnIdle { ctrl.findFaces() }
        rule.onNodeWithTag(Tags.ADD_BLUR).assertIsEnabled()
        rule.runOnIdle {
            ctrl.onSearchPlayerError()
            ctrl.onSearchPlayerError()
        }
        rule.onNodeWithTag(Tags.ADD_BLUR).assertIsNotEnabled()
    }

    /** The hardest ones, to be looked at. */
    private fun worst(name: String, hebrew: Boolean, s: Stage) {
        stage = s
        show(hebrew)
        rule.onRoot().captureRoboImage("build/shots/$name.png")
        told(name) { check(s) }
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test fun shotShortFont2() = worst("33-stack-short-font2-he", true, Stage(360.dp, 72.dp, 2f, menu = true, message = true, adding = true))

    @Test fun shotShortEnFont2() = worst("34-stack-short-font2-en", false, Stage(360.dp, 96.dp, 2f, low = true, message = true))

    @Test fun shotAllFont15() = worst("35-stack-all-font15-he", true, Stage(360.dp, 320.dp, 1.5f, menu = true, message = true, adding = true))

    @Test fun shotLowAllFont2() = worst("36-stack-subtitles-top-font2-he", true, Stage(360.dp, 320.dp, 2f, low = true, menu = true, message = true, adding = true))

    @Test fun shotFullFont2() = worst("37-stack-full-font2-he", true, Stage(360.dp, 640.dp, 2f, full = true, message = true))

    private companion object {
        const val STAGE = "test.stage"
    }
}
