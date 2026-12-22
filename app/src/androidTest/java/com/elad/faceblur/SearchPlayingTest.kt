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
import java.io.File
import org.junit.After
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The preview while faces are first searched, on a device: a frame the search has not reached is drawn by the GPU as dark blocks,
 * a searched one is shown, the video plays, and the detector made ahead and the grouping model run.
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

    private fun brightest(b: Bitmap): Int {
        var most = 0
        for (y in 0 until b.height) for (x in 0 until b.width) {
            val c = b.getPixel(x, y)
            most = maxOf(most, (c shr 16) and 255, (c shr 8) and 255, c and 255)
        }
        return most
    }

    @Test
    fun aFrameAheadOfTheSearchIsDarkBlocksASearchedOneIsShownAndItPlays() {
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
        val ahead = brightest(picture())
        stillSearching("a frame ahead")
        if (ahead > 64) fail("a frame ahead of the search shows the picture (brightest $ahead)")

        waitFor(240_000, "half a second searched") { ctrl.findFacesProgress == null || feed.untilUs > 500_000L }
        stillSearching("a searched frame")
        main { ctrl.seek(1) }
        settle(500)
        main { ctrl.seek(0) }
        // (A time the renderer hands over that the guard can't place would leave this covered for good.)
        waitFor(30_000, "a searched frame is shown") { ctrl.findFacesProgress == null || ctrl.preview?.covered == false }
        settle(500)
        val shown = brightest(picture())
        stillSearching("a searched frame")
        if (shown <= 64) fail("a searched frame is still blocks")
        main { ctrl.starter() }
        val from = System.currentTimeMillis()
        while (!main { ctrl.playing }) {
            if (System.currentTimeMillis() - from > 30_000 || main { ctrl.findFacesProgress == null }) fail("it does not play: ${playState(ctrl)}")
            rule.mainClock.advanceTimeBy(100)
            Thread.sleep(100)
        }
        // (Printed with the run's output: how long a search makes the player wait is worth knowing.)
        inst.sendStatus(0, Bundle().apply { putString("stream", "\nplaying during the search after ${System.currentTimeMillis() - from} ms: ${playState(ctrl)}\n") })
        stillSearching("playing")
        feed.slowMs = 0
        main { ctrl.pauser() }

        waitFor(300_000, "faces found") { ctrl.findFacesProgress == null }
        main {
            if (ctrl.session.subtitlesOnly || ctrl.model.tracks.isEmpty()) fail("no faces came in: ${ctrl.notice}")
            if (ctrl.searchGuard != null) fail("the search's preview outlived it")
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
