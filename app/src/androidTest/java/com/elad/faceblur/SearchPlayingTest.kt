package com.elad.faceblur

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.models.ModelSeed
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import com.elad.faceblur.ui.FaceBlurTheme
import com.elad.faceblur.ui.MainScreen
import com.elad.faceblur.ui.seekMs
import java.io.File
import org.junit.After
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The preview while faces are first searched, on a device: a frame the search has not reached is drawn by the GPU under a strong
 * blur of the whole of it, a searched one is shown, the video plays, and the detector made ahead and the grouping model run.
 */
@RunWith(AndroidJUnit4::class)
class SearchPlayingTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext

    @Before fun seed() = ModelSeed.install()

    // (The grouping model would change what other tests find: only this class has it.)
    @After fun dropIdentity() {
        inst.runOnMainSync { ModelStore.get(ctx).delete(PackId.IDENTITY) }
    }

    private fun sample(vararg names: String): File {
        val here = inst.context.assets.list("samples")?.toList().orEmpty()
        val name = names.firstOrNull { it in here } ?: error("no sample")
        val f = File(ctx.cacheDir, "sp_$name")
        inst.context.assets.open("samples/$name").use { i -> f.outputStream().use { i.copyTo(it) } }
        return f
    }

    private fun <T> main(block: () -> T): T {
        var out: Result<T>? = null
        inst.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    /** (The screen's effects wait on the test's clock: it is moved while waiting.) */
    private fun waitFor(ms: Long, what: String, cond: () -> Boolean) {
        val t0 = System.currentTimeMillis()
        while (!main(cond)) {
            if (System.currentTimeMillis() - t0 > ms) fail("timed out: $what")
            rule.mainClock.advanceTimeBy(100)
            Thread.sleep(100)
        }
    }

    /** Waits for the player's surface to show a picture (not the blurred cover, nor nothing yet). */
    private fun waitForPicture(ctrl: EditorController, what: String) {
        val t0 = System.currentTimeMillis()
        while (sharpest(picture()).let { it <= SHARP }) {
            if (System.currentTimeMillis() - t0 > 30_000) fail("$what: ${playState(ctrl)}")
            rule.mainClock.advanceTimeBy(100)
            Thread.sleep(100)
        }
    }

    private fun settle(ms: Long) {
        val t0 = System.currentTimeMillis()
        waitFor(ms + 10_000, "settle") { System.currentTimeMillis() - t0 > ms }
    }

    private fun open(src: File): EditorController {
        val vm = main { MainViewModel(ctx.applicationContext as Application) }
        rule.setContent {
            FaceBlurTheme(vm.prefs.themeMode, vm.prefs.palette) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { MainScreen(vm) }
            }
        }
        main { vm.load(Uri.fromFile(src)) }
        waitFor(60_000, "editor open") { vm.state is UiState.Editing }
        return main { (vm.state as UiState.Editing).editor.also { it.autoPlay = false; it.pauser(); it.lowMemoryOverride = false } }
    }

    private fun texture(v: View): TextureView? = when (v) {
        is TextureView -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { texture(v.getChildAt(it)) }
        else -> null
    }

    private fun playerView(v: View): PlayerView? = when (v) {
        is PlayerView -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { playerView(v.getChildAt(it)) }
        else -> null
    }

    /** Why nothing plays, for a failure's message. */
    private fun playState(ctrl: EditorController): String = main {
        val p = playerView(rule.activity.window.decorView)?.player
        "state ${p?.playbackState} playWhenReady ${p?.playWhenReady} isPlaying ${p?.isPlaying} suppressed ${p?.playbackSuppressionReason} " +
            "position ${p?.currentPosition} of ${p?.duration} error ${p?.playerError?.errorCodeName}; locked ${ctrl.playLocked} " +
            "ready ${ctrl.searchPlayReady} failed ${ctrl.searchPlayerFailed} covered ${ctrl.preview?.covered} draws ${ctrl.preview?.guardedDraws} " +
            "frame ${ctrl.frame} epoch ${ctrl.playerEpoch} searching ${ctrl.findFacesProgress} notice ${ctrl.notice}"
    }

    /** What the player's own surface shows (nothing drawn over it by the screen). */
    private fun picture(): Bitmap = main { texture(rule.activity.window.decorView)?.getBitmap(90, 160) ?: error("no video surface") }

    private fun channels(c: Int) = intArrayOf((c shr 16) and 255, (c shr 8) and 255, c and 255)

    private fun brightest(b: Bitmap): Int {
        var most = 0
        for (y in 0 until b.height) for (x in 0 until b.width) most = maxOf(most, channels(b.getPixel(x, y)).max())
        return most
    }

    /** The largest step between neighbouring pixels: a video's own frame has large ones, the cover's blur only small ones. */
    private fun sharpest(b: Bitmap): Int {
        var most = 0
        for (y in 0 until b.height) for (x in 0 until b.width) {
            val c = channels(b.getPixel(x, y))
            for ((dx, dy) in listOf(1 to 0, 0 to 1)) {
                if (x + dx >= b.width || y + dy >= b.height) continue
                val d = channels(b.getPixel(x + dx, y + dy))
                for (k in 0..2) most = maxOf(most, kotlin.math.abs(c[k] - d[k]))
            }
        }
        return most
    }

    private companion object {
        /** At most this step in a covered frame (a sigma of 5.5% of the long side leaves 15 of the hardest edge at this size)... */
        const val SOFT = 20
        /** ...and more than this in a frame of the video (these samples have over 100). */
        const val SHARP = 40
    }

    @Test
    fun aFrameAheadOfTheSearchIsBlurredWholeASearchedOneIsShownAndItPlays() {
        val ctrl = open(sample("walk.mp4", "classroom.mp4"))
        main { ctrl.prepareDetector() }
        waitFor(180_000, "detector made ahead") { !ctrl.enginePreparing }
        main {
            ctrl.findFaces()
            // Slow enough that the checks below all happen while it runs.
            ctrl.searchGuard!!.feed.slowMs = 200
        }
        val feed = main { ctrl.searchGuard!!.feed }
        // Every check is of a running search: one that ended early fails here, it never passes unchecked.
        fun stillSearching(what: String) = main { if (ctrl.findFacesProgress == null) fail("the search ended before $what was checked: ${ctrl.notice}") }
        waitFor(60_000, "the preview opens") { ctrl.searchPlayReady || ctrl.findFacesProgress == null }
        stillSearching("the preview")

        main { ctrl.seek(ctrl.model.frameCount - 1) }
        waitFor(30_000, "the last frame is covered") { ctrl.preview?.covered == true || ctrl.findFacesProgress == null }
        settle(1_000)
        val ahead = picture()
        stillSearching("a frame ahead")
        // Blurred (no detail), darkened (no full white), and the video's own colours (not a flat fill).
        if (sharpest(ahead) > SOFT) fail("a frame ahead of the search shows the picture (step ${sharpest(ahead)})")
        if (brightest(ahead) > 200) fail("a frame ahead of the search is not darkened (brightest ${brightest(ahead)})")
        var least = 255
        var most = 0
        for (y in 0 until ahead.height) for (x in 0 until ahead.width) channels(ahead.getPixel(x, y))[1].let { least = minOf(least, it); most = maxOf(most, it) }
        if (most - least < 6) fail("a frame ahead of the search is a flat fill, not the blurred video ($least..$most)")

        waitFor(240_000, "half a second searched") { ctrl.findFacesProgress == null || feed.untilUs > 500_000L }
        stillSearching("a searched frame")
        main { ctrl.seek(1) }
        settle(500)
        main { ctrl.seek(0) }
        // (A time the renderer hands over that the guard can't place would leave this covered for good.)
        waitFor(30_000, "a searched frame is shown") { ctrl.findFacesProgress == null || ctrl.preview?.covered == false }
        settle(500)
        val shown = sharpest(picture())
        stillSearching("a searched frame")
        if (shown <= SHARP) fail("a searched frame is still covered (step $shown)")
        val from = System.currentTimeMillis()
        // (Asked again: a play asked for while the player is being made again is refused, with a word why.)
        while (!main { if (!ctrl.playing) ctrl.starter(); ctrl.playing }) {
            if (System.currentTimeMillis() - from > 30_000 || main { ctrl.findFacesProgress == null }) fail("it does not play: ${playState(ctrl)}")
            rule.mainClock.advanceTimeBy(100)
            Thread.sleep(100)
        }
        // (Printed with the run's output: how long a search makes the player wait is worth knowing.)
        inst.sendStatus(0, Bundle().apply { putString("stream", "\nplaying during the search after ${System.currentTimeMillis() - from} ms: ${playState(ctrl)}\n") })
        stillSearching("playing")
        main { ctrl.pauser() }

        // A paused frame the search has not reached clears by itself once it does.
        val ahead2 = main { ctrl.frameAt(feed.untilUs + 1_500_000L) }
        main { ctrl.seek(ahead2) }
        waitFor(30_000, "covered ahead of the search") { ctrl.preview?.covered == true || ctrl.findFacesProgress == null }
        stillSearching("a paused covered frame")
        waitFor(120_000, "the paused frame clears by itself") { ctrl.preview?.covered == false || ctrl.findFacesProgress == null }
        stillSearching("the paused frame clearing")
        waitForPicture(ctrl, "the paused frame is still covered")
        feed.slowMs = 0

        waitFor(300_000, "faces found") { ctrl.findFacesProgress == null }
        main {
            if (ctrl.session.subtitlesOnly || ctrl.model.tracks.isEmpty()) fail("no faces came in: ${ctrl.notice}")
            if (ctrl.searchGuard != null) fail("the search's preview outlived it")
        }
        // The ordinary player after it finds its frames: nothing is left covered.
        main { ctrl.seek(ctrl.model.frameCount / 2) }
        waitForPicture(ctrl, "the finished preview is not sharp")
    }

    /** A video whose picture starts after its sound: the player's first frame is where the file's reading says. */
    @Test
    fun aVideoThatStartsAfterItsSoundIsReadAsThePlayerCountsIt() {
        val f = File(ctx.cacheDir, "delayed.mp4")
        inst.context.assets.open("delayed/delayed-video.mp4").use { i -> f.outputStream().use { i.copyTo(it) } }
        val ctrl = open(f)
        waitFor(30_000, "a frame is drawn") { ctrl.preview?.clock?.startUs != null }
        main {
            val drawn = ctrl.preview!!.clock.startUs
            if (drawn != 300_000L) fail("the player's first frame is $drawn")
        }
        // Moved and back: the editor's frame is the one asked for.
        main { ctrl.seek(10) }
        waitForPicture(ctrl, "the preview is not sharp")
        settle(1_000)
        main { if (ctrl.frame != 10) fail("asked for frame 10, at ${ctrl.frame}") }
        val at = main { playerView(rule.activity.window.decorView)?.player?.currentPosition ?: -1L }
        // (Frame 10 of a video whose first frame is at 0.3 s, at 10 frames a second.)
        if (at !in 1_200L..1_400L) fail("the player is at $at ms: ${playState(ctrl)}")
    }

    /**
     * An HEVC file cut at an open-GOP keyframe: it has frames before the keyframe that can't be decoded, so the container's first
     * time is not the first drawn frame's. A seek lands on its frame, a redraw stays on it, and the frames a search finds are on
     * the player's clock.
     */
    @Test
    fun aFileThatOpensWithUndecodableFramesStaysInStep() {
        val f = File(ctx.cacheDir, "open-gop.mp4")
        inst.context.assets.open("hevc/open-gop.mp4").use { i -> f.outputStream().use { i.copyTo(it) } }
        val ctrl = open(f)
        waitFor(30_000, "a frame is drawn") { ctrl.preview?.clock?.startUs != null }
        steadyFrames(ctrl, "before a search")
        main { ctrl.findFaces() }
        waitFor(300_000, "searched") { ctrl.findFacesProgress == null && !ctrl.session.subtitlesOnly }
        waitFor(30_000, "a frame is drawn after the search") { ctrl.preview?.clock?.startUs != null }
        main {
            val drawn = ctrl.preview!!.clock.startUs
            val first = ctrl.model.times[0]
            if (first != drawn) fail("the search's first frame is $first, the player's $drawn")
        }
        steadyFrames(ctrl, "after a search")
    }

    private fun steadyFrames(ctrl: EditorController, what: String) {
        fun position() = main { playerView(rule.activity.window.decorView)?.player?.currentPosition ?: -1L }
        for (k in listOf(12, 5, 20)) {
            main { ctrl.seek(k) }
            waitForPicture(ctrl, "$what: not sharp at $k")
            settle(1_000)
            val at = position()
            val asked = main { seekMs(ctrl.model.times, k) }
            if (at != asked) fail("$what: frame $k is at $asked ms, the player at $at")
            main { ctrl.refresher() }
            settle(1_000)
            if (position() != at) fail("$what: a redraw moved from $at to ${position()}")
            main { if (ctrl.frame != k) fail("$what: asked for frame $k, at ${ctrl.frame}") }
        }
    }

    @Test
    fun facesAreGroupedAsPartOfDetection() {
        ModelSeed.install(listOf(PackId.IDENTITY))
        val ctrl = open(sample("classroom.mp4", "walk.mp4"))
        main { ctrl.findFaces() }
        waitFor(300_000, "faces found") { ctrl.findFacesProgress == null && !ctrl.session.subtitlesOnly }
        val blurs = main { ctrl.model.blursOn }
        assumeTrue("the sample gave fewer than two blurs: nothing to group", main { ctrl.model.tracks.size } >= 2)
        waitFor(240_000, "grouped") { ctrl.peopleProgress == null && ctrl.model.compared.isNotEmpty() }
        main {
            if (ctrl.model.blursOn != blurs) fail("grouping changed what is blurred")
            if (ctrl.notice?.startsWith("איחוד הפנים נכשל") == true) fail(ctrl.notice.orEmpty())
        }
    }
}
