package com.elad.faceblur.ui

import android.net.Uri
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elad.faceblur.UiState
import com.elad.faceblur.audio.Mp3Export
import com.elad.faceblur.i18n.I18n
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.i18n.t
import com.elad.faceblur.pipeline.Outcome
import com.elad.faceblur.pipeline.VideoInfo
import com.elad.faceblur.prefs.AppPrefs
import com.elad.faceblur.prefs.ThemeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The done screen: what it says, that no privacy line is lost or pushed off the first screen, and what its buttons do. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class DoneScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun reset() { I18n.lang = Lang.HE }

    private class Shown(val view: ResultView, val canEdit: Boolean = true, val actions: ResultActions = ResultActions(onBack = {}))

    private var shown by mutableStateOf<Shown?>(null)
    private var started = false
    private var font by mutableStateOf(1f)

    /** The screen at what a 360 x 640 phone leaves after its system bars. */
    private fun show(s: Shown, hebrew: Boolean = true) {
        I18n.lang = if (hebrew) Lang.HE else Lang.EN
        shown = s
        if (!started) {
            started = true
            rule.setContent { Harness() }
        }
        rule.waitForIdle()
    }

    @Composable
    private fun Harness() {
        val s = shown ?: return
        FaceBlurTheme(ThemeMode.DARK) {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (I18n.lang == Lang.HE) LayoutDirection.Rtl else LayoutDirection.Ltr,
                LocalDensity provides Density(LocalDensity.current.density, font),
            ) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.size(360.dp, Fold)) { ResultScreen(s.view, s.canEdit, s.actions, aspect = 9f / 16f) }
                }
            }
        }
    }

    private val Fold = 568.dp

    private fun done(
        subsOnly: Boolean = false,
        fast: Boolean = false,
        selfie: Boolean = false,
        hdr: Boolean = false,
        srtFiles: Int = 0,
        masked: Boolean = false,
        leftOut: Int = 0,
        failed: Boolean = false,
    ) = UiState.Done(
        VideoInfo(Uri.EMPTY, "walk", 1080, 1920, 0, 10_000, 8_000_000, hdr, 30f, null),
        Outcome.Saved(
            Uri.EMPTY, 2, hdr, 300, 1000, 1000, srtFiles, masked, leftOut, failed,
            name = "VID_20261222_101010_blur_20261222_101500.mp4", bytes = 12_345_678,
        ),
        canEdit = true, subsOnly = subsOnly, fast = fast, selfie = selfie,
    )

    // Unclipped: a line under the fold is clipped by the scroll and would otherwise report a bottom inside it.
    private fun bottomOf(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().bottom

    @Test fun everyPrivacyLineIsOnTheFirstScreenWhole() {
        for (hebrew in listOf(true, false)) for (scale in listOf(1f, 1.3f, 1.5f)) {
            font = scale
            I18n.lang = if (hebrew) Lang.HE else Lang.EN
            val cases = listOf(
                videoResult(done(), false),
                videoResult(done(fast = true, hdr = true), false),
                videoResult(done(selfie = true, hdr = true), false),
                videoResult(done(fast = true, hdr = true, leftOut = 3), true),
                videoResult(done(fast = true, srtFiles = 2, masked = true, leftOut = 3), true),
                videoResult(done(selfie = true, failed = true), true),
            )
            for (view in cases) {
                show(Shown(view, actions = ResultActions(onBack = {}, onSaveSrt = {})), hebrew)
                rule.onNodeWithText(view.note.text).assertExists()
                assertTrue("$hebrew $scale: the note ends at ${bottomOf(Tags.RESULT_NOTE)} for $view", bottomOf(Tags.RESULT_NOTE) <= Fold)
                // The subtitle lines come after it, never between it and the title.
                for (i in view.subtitles.indices) {
                    val line = rule.onAllNodesWithTag(Tags.RESULT_SUBTITLES)[i].getUnclippedBoundsInRoot()
                    assertTrue("$hebrew $scale: $view", line.top >= bottomOf(Tags.RESULT_NOTE))
                }
                for (fact in view.subtitles) rule.onNodeWithText(fact.text).assertExists()
                rule.onAllNodesWithTag(Tags.RESULT_SUBTITLES).assertCountEquals(view.subtitles.size)
                view.note.tag?.let { rule.onNodeWithTag(it, useUnmergedTree = true).assertExists() }
            }
        }
    }

    @Test fun theNoteAndTheSubtitleFactsAreTodaysCases() {
        assertEquals(fastDetectionText(), videoResult(done(fast = true), false).note.text)
        assertEquals(Tags.SELFIE_WARNING, videoResult(done(selfie = true), false).note.tag)
        assertNull(videoResult(done(), false).note.tag)
        assertEquals(t("כדאי לעבור על הסרטון לפני פרסום: זיהוי אוטומטי עלול לפספס פנים מסובבות, מוסתרות או קטנות מאוד."), videoResult(done(), true).note.text)
        assertNull(videoResult(done(subsOnly = true), true).faces)
        assertEquals(2, videoResult(done(), false).faces)

        assertEquals(emptyList<SubtitleFact>(), subtitleFacts(0, false, 0, false))
        assertEquals(listOf(false), subtitleFacts(1, true, 0, false).map { it.warn })
        assertTrue(subtitleFacts(1, true, 0, false)[0].text.endsWith(t(" (המילים המצופצפות מוסתרות)")))
        assertEquals(listOf(false, true), subtitleFacts(1, false, 2, false).map { it.warn })
        assertEquals(t("לא נשמר SRT: כל הכתוביות עלולות להראות מילה מצופצפת"), subtitleFacts(0, false, 2, false).single().text)
        assertEquals(t("לא נשמר SRT: השמירה נכשלה"), subtitleFacts(0, false, 2, true).single().text)
        assertTrue(subtitleFacts(0, false, 0, true).single().warn)
    }

    @Test fun nothingIsSaidAboutFacesWhenBlurWasNeverOn() {
        show(Shown(videoResult(done(subsOnly = true), false)))
        rule.onAllNodesWithText("פנים", substring = true).assertCountEquals(0)
    }

    @Test fun anUnknownSizeIsLeftOutAndASmallOneIsNeverZero() {
        assertNull(resultSizeText(0))
        assertEquals(ltr("12 KB"), resultSizeText(12_000))
        assertEquals(ltr("0.2 MB"), resultSizeText(200_000))
        assertEquals(listOf(t("נשמר בגלריה")), videoFacts(0, null, false))
        assertEquals(listOf(t("נשמר בגלריה"), t("פנים אחת"), t("HDR נשמר")), videoFacts(0, 1, true))
        assertEquals(listOf(ltr("Download/ONIT")), audioFacts(0))
    }

    @Test fun aVideoWithNoNameOrSizeHasNoEmptyPlaces() {
        show(Shown(ResultView.Video("", 0, null, false, emptyList(), ResultNote("note"))))
        rule.onAllNodesWithTag(Tags.RESULT_FILE).assertCountEquals(0)
        rule.onAllNodesWithTag(Tags.RESULT_FACT, useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodesWithTag(Tags.RESULT_DOT, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("0.0 MB", substring = true).assertCountEquals(0)
    }

    @Test fun aSeparatorNeverStartsOrEndsALine() {
        // The packing alone, at every width.
        for (max in 1..400) {
            val rows = factRows(listOf(90, 60, 50, 70), 12, max)
            assertEquals(listOf(0, 1, 2, 3), rows.flatten())
            for (row in rows) if (row.size > 1) assertTrue("$max: $row", row.sumOf { listOf(90, 60, 50, 70)[it] } + 12 * (row.size - 1) <= max)
        }
        // And on the screen: every dot that is drawn has a fact before it and after it on its own line.
        val view = ResultView.Video("a.mp4", 12_345_678, 2, true, emptyList(), ResultNote("note"))
        for (hebrew in listOf(true, false)) for (scale in listOf(1f, 1.5f, 2f)) {
            font = scale
            show(Shown(view), hebrew)
            val facts = placed(Tags.RESULT_FACT)
            val dots = placed(Tags.RESULT_DOT)
            assertEquals(4, facts.size)
            val lines = facts.map { it.top }.distinct()
            assertEquals("$hebrew $scale", facts.size - lines.size, dots.size)
            for (dot in dots) {
                val line = facts.filter { it.top == dot.top }
                assertTrue("$hebrew $scale", line.any { it.center.x < dot.center.x } && line.any { it.center.x > dot.center.x })
            }
        }
    }

    /** The places of the nodes with this tag that are drawn. */
    private fun placed(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
        .filter { it.layoutInfo.isPlaced }.map { it.boundsInRoot }

    private fun lines(tag: String): Int {
        val out = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.single().lineCount
    }

    private fun bounds(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    @Test fun theNameTheFactsAndTheQuietButtonsTakeOneLineEach() {
        val long = ResultView.Video("VID_20261222_101010_from_the_market_tour_blur_20261222_101500.mp4", 12_345_678, 2, false, emptyList(), ResultNote("note"))
        for (hebrew in listOf(true, false)) for (scale in listOf(1f, 1.15f)) {
            font = scale
            show(Shown(long, actions = ResultActions(onBack = {}, onSaveSrt = {})), hebrew)
            val where = "$hebrew $scale"
            assertEquals(where, 1, lines(Tags.RESULT_FILE))
            if (scale == 1f) assertEquals(where, 1, placed(Tags.RESULT_FACT).map { it.top }.distinct().size)
            assertEquals(where, 1, lines(Tags.RESULT_OPEN))
            assertEquals(where, 1, lines(Tags.SRT_SAVE_DONE))
            val open = bounds(Tags.RESULT_OPEN)
            val save = bounds(Tags.SRT_SAVE_DONE)
            assertEquals(where, open.top, save.top)
            assertTrue("$where: the longer label gets more room", save.right - save.left > open.right - open.left)
        }
    }

    @Test fun aLargeFontStacksTheQuietButtonsFullWidth() {
        for (hebrew in listOf(true, false)) {
            font = 1.5f
            show(Shown(videoResult(done(), true), actions = ResultActions(onBack = {}, onSaveSrt = {})), hebrew)
            val open = bounds(Tags.RESULT_OPEN)
            val save = bounds(Tags.SRT_SAVE_DONE)
            assertTrue("$hebrew", save.top >= open.bottom)
            assertEquals(open.left, save.left)
            assertEquals(open.right, save.right)
        }
    }

    @Test fun theDetailsLinkStartsWhereTheMessageDoes() {
        show(Shown(ResultView.Failed("message", "trace", retry = true)), hebrew = false)
        val message = rule.onNodeWithText("message").getUnclippedBoundsInRoot()
        val link = rule.onNodeWithText(t("פרטים טכניים"), useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(message.left.value, link.left.value, 0.5f)
        rule.onNodeWithTag(Tags.RESULT_DETAILS).assertHeightIsAtLeast(48.dp)
    }

    @Test fun theArrowAndTheSystemsBackGoToTheEditor() {
        var back = 0
        show(Shown(videoResult(done(), false), actions = ResultActions(onBack = { back++ })))
        rule.onNodeWithText("חזרה לעריכה").assertExists()
        rule.onNodeWithTag(Tags.RESULT_BACK).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, back)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(2, back)
        rule.onNodeWithTag(Tags.RESULT_HOME).assertExists()
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    /** As MainScreen lays them out: the settings are up, and the export ends under them. */
    @Test fun backClosesTheSettingsOverAResultThatArrivedUnderThem() {
        var settings by mutableStateOf(false)
        var arrived by mutableStateOf<String?>(null)
        var stepsAside by mutableStateOf(true)
        var edits = 0
        var closes = 0
        val prefs = AppPrefs(rule.activity).apply { updateLang(Lang.HE) }
        val info = done().info
        rule.setContent {
            FaceBlurTheme(ThemeMode.DARK) {
                Box {
                    val enabled = !(stepsAside && settings)
                    when (arrived) {
                        "video" -> DoneRoute(done(), null, onEdit = { edits++ }, onHome = {}, onNew = {}, backEnabled = enabled)
                        "mp3" -> AudioDoneRoute(
                            UiState.AudioDone(info, Mp3Export.Result(Uri.EMPTY, "walk.mp3", 1000, 10f), canEdit = true),
                            onEdit = { edits++ }, onHome = {}, onNew = {}, backEnabled = enabled,
                        )
                        "failed" -> FailedExportRoute(UiState.Failed(info, "message", canEdit = true), onEdit = { edits++ }, onRetry = {}, backEnabled = enabled)
                    }
                    if (settings) SettingsRoute(prefs, onClose = { closes++; settings = false }, onTemplates = {})
                }
            }
        }
        fun arriveUnderSettings(screen: String) {
            arrived = null
            settings = true
            rule.waitForIdle()
            arrived = screen
            rule.waitForIdle()
        }
        for (screen in listOf("video", "mp3", "failed")) {
            edits = 0
            closes = 0
            arriveUnderSettings(screen)
            back()
            assertEquals("$screen: the settings close", 1, closes)
            assertEquals("$screen: the result stays", 0, edits)
            back()
            assertEquals("$screen: now it is the result's", 1, edits)
        }
        // The same without stepping aside is the fault: the screen under the settings takes Back.
        // This is what shows the checks above can fail.
        stepsAside = false
        edits = 0
        closes = 0
        arriveUnderSettings("failed")
        back()
        assertEquals(0, closes)
        assertEquals(1, edits)
    }

    private val picture = SemanticsMatcher("the picture") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "פקדי הנגן" }

    @Test fun theControlsStayAfterPlayAndATapOnAPausedPictureKeepsThem() {
        var playing by mutableStateOf(false)
        rule.setContent {
            FaceBlurTheme(ThemeMode.DARK) {
                Box(Modifier.size(300.dp)) { VideoControls(playing, 0, 10_000, { playing = !playing }, {}) }
            }
        }
        rule.mainClock.autoAdvance = false
        fun press(node: SemanticsNodeInteraction) {
            node.performSemanticsAction(SemanticsActions.OnClick)
            // The state change reaches the composition first, then time passes over it.
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(500)
        }
        press(rule.onNode(picture))
        press(rule.onNodeWithTag(Tags.RESULT_PLAY))
        assertTrue(playing)
        rule.onNodeWithTag(Tags.RESULT_PLAY).assertExists()
        rule.mainClock.advanceTimeBy(3000)
        rule.onAllNodesWithTag(Tags.RESULT_PLAY).assertCountEquals(0)
        press(rule.onNode(picture))
        rule.onNodeWithTag(Tags.RESULT_PLAY).assertExists()
    }

    private fun bufferingPlayer(): ExoPlayer = rule.runOnUiThread {
        ExoPlayer.Builder(rule.activity).build().apply {
            setMediaItem(MediaItem.fromUri("file:///nothing.mp4"))
            prepare()
        }
    }

    @Test fun aBufferingVideoCanStillBePaused() {
        val exo = bufferingPlayer()
        rule.runOnUiThread {
            assertEquals(Player.STATE_BUFFERING, exo.playbackState)
            val playback = ResultPlayback(exo, 1f)
            playback.toggle()
            assertTrue(exo.playWhenReady)
            playback.toggle()
            assertFalse(exo.playWhenReady)
            exo.release()
        }
    }

    @Test fun theDisplayStaysOnOnlyWhileTheVideoPlays() {
        val exo = bufferingPlayer()
        val playback = ResultPlayback(exo, 1f)
        var present by mutableStateOf(true)
        rule.setContent {
            FaceBlurTheme(ThemeMode.DARK) { if (present) ResultVideo(playback, Modifier.size(300.dp)) }
        }
        fun texture(v: View): TextureView? =
            v as? TextureView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { texture(g.getChildAt(it)) } }
        fun keptOn() = rule.runOnUiThread { texture(rule.activity.window.decorView)?.keepScreenOn }
        fun playing(on: Boolean) {
            rule.runOnUiThread { playback.playing = on }
            rule.waitForIdle()
        }
        rule.waitForIdle()
        assertEquals(false, keptOn())
        playing(true)
        assertEquals(true, keptOn())
        playing(false)
        assertEquals(false, keptOn())
        playing(true)
        // Leaving takes the view, and its flag, away.
        present = false
        rule.waitForIdle()
        assertNull(keptOn())
        rule.runOnUiThread { exo.release() }
    }

    @Test fun withoutAnEditorTheTopRowGoesHomeAndSaysSoOnce() {
        show(Shown(videoResult(done(), false), canEdit = false))
        rule.onAllNodesWithText("למסך הבית").assertCountEquals(1)
        rule.onAllNodesWithTag(Tags.RESULT_HOME).assertCountEquals(0)
    }

    @Test fun aDoubleTapSharesOnce() {
        var shares = 0
        show(Shown(videoResult(done(), false), actions = ResultActions(onBack = {}, onShare = { shares++ })))
        rule.onNodeWithTag(Tags.RESULT_SHARE).performScrollTo().assertHeightIsAtLeast(56.dp).performClick().performClick()
        assertEquals(1, shares)
    }

    @Test fun theGateOpensAgainAfterItsTime() {
        var now = 0L
        var runs = 0
        val gate = OnceGate(1000) { now }
        gate.run { runs++ }
        now = 999
        gate.run { runs++ }
        now = 1000
        gate.run { runs++ }
        assertEquals(2, runs)
    }

    @Test fun openWithNoAppSaysSo() {
        show(Shown(videoResult(done(), false), actions = ResultActions(onBack = {}, onOpen = { false })))
        rule.onAllNodesWithTag(Tags.RESULT_OPEN_FAILED).assertCountEquals(0)
        rule.onNodeWithTag(Tags.RESULT_OPEN).performScrollTo().performClick()
        rule.onNodeWithTag(Tags.RESULT_OPEN_FAILED).assertExists()
    }

    @Test fun saveSubtitlesIsThereOnlyWithSubtitles() {
        var saves = 0
        show(Shown(videoResult(done(), false)))
        rule.onAllNodesWithTag(Tags.SRT_SAVE_DONE).assertCountEquals(0)
        show(Shown(videoResult(done(), true), actions = ResultActions(onBack = {}, onSaveSrt = { saves++ })))
        rule.onNodeWithTag(Tags.SRT_SAVE_DONE).performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, saves)
    }

    @Test fun theTitleIsAHeadingAndIsReadWhenTheScreenAppears() {
        show(Shown(videoResult(done(), false)))
        rule.onNodeWithTag(Tags.RESULT_TITLE).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "הסרטון מוכן")).assertExists()
    }

    @Test fun aFailedExportKeepsItsActionsAndFoldsTheDetails() {
        var retries = 0
        var back = 0
        show(Shown(ResultView.Failed("message", "Trace line", retry = true), actions = ResultActions(onBack = { back++ }, onRetry = { retries++ })))
        rule.onAllNodesWithText("Trace line").assertCountEquals(0)
        rule.onNodeWithTag(Tags.RESULT_DETAILS).performScrollTo().performClick()
        rule.onNodeWithText("Trace line").assertExists()
        rule.onNodeWithTag(Tags.RESULT_PRIMARY).performScrollTo().performClick()
        rule.onNodeWithTag(Tags.RESULT_SECONDARY).performScrollTo().performClick()
        assertEquals(1, retries)
        assertEquals(1, back)
    }
}
