package com.elad.faceblur

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.i18n.Lang
import com.elad.faceblur.analysis.Box
import com.elad.faceblur.analysis.FaceAnalyzer
import com.elad.faceblur.edit.BlurStatus
import com.elad.faceblur.edit.EditorController
import com.elad.faceblur.edit.blurStatusOf
import com.elad.faceblur.models.ModelSeed
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import com.elad.faceblur.ui.FaceBlurTheme
import com.elad.faceblur.ui.MainScreen
import com.elad.faceblur.ui.Tags
import com.elad.faceblur.ui.seekMs
import java.io.File
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The preview while faces are first searched, on a device: the video plays as it was, labelled, and is blurred when the search
 * ends; and the detector made ahead and the grouping model run.
 */
@RunWith(AndroidJUnit4::class)
class SearchPlayingTest {
    private companion object {
        /** The frames of walk.mp4 judged as they play: a sharp face, nearly in place. */
        const val PLAYED_FROM = 60
        const val PLAYED_TO = 85
        /** A picture may lag the editor's frame by up to this many frames. */
        const val STILL_FRAMES = 5
        /** A bare face must have at least this much [detail] to be judged. */
        const val BARE_DETAIL = 2.25f
        /** A blurred face keeps less than this part of the bare one's detail. */
        const val BLURRED_AT_MOST = 0.6f
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext

    @Before fun seed() = ModelSeed.install()

    // (The grouping model would change what other tests find: only this class has it.)
    @After fun dropIdentity() {
        FaceAnalyzer.slowFramesMs = 0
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

    /** Waits for the player's surface to show a picture (not nothing yet). */
    private fun waitForPicture(ctrl: EditorController, what: String) {
        val t0 = System.currentTimeMillis()
        while (brightest(picture()) <= 64) {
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
        val vm = main { MainViewModel(ctx.applicationContext as Application).apply { prefs.updateLang(Lang.HE) } }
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
            "failed ${ctrl.searchPlayerFailed} covering ${ctrl.awaitingBlurredFrame} " +
            "frame ${ctrl.frame} epoch ${ctrl.playerEpoch} searching ${ctrl.findFacesProgress} notice ${ctrl.notice}"
    }

    /** What the player's own surface shows (nothing drawn over it by the screen). */
    private fun picture(w: Int = 90, h: Int = 160): Bitmap = main { texture(rule.activity.window.decorView)?.getBitmap(w, h) ?: error("no video surface") }

    private fun brightest(b: Bitmap): Int {
        var most = 0
        for (y in 0 until b.height) for (x in 0 until b.width) {
            val c = b.getPixel(x, y)
            most = maxOf(most, (c shr 16) and 255, (c shr 8) and 255, c and 255)
        }
        return most
    }

    /** The mean step between neighbouring pixels inside [box]: blur takes a face's detail, so it falls. */
    private fun detail(b: Bitmap, box: Box): Float {
        fun green(x: Int, y: Int) = (b.getPixel(x, y) shr 8) and 255
        var sum = 0
        var n = 0
        val x0 = ((box.cx - box.w / 4) * b.width).toInt().coerceIn(0, b.width - 2)
        val x1 = ((box.cx + box.w / 4) * b.width).toInt().coerceIn(x0 + 1, b.width - 1)
        val y0 = ((box.cy - box.h / 4) * b.height).toInt().coerceIn(0, b.height - 2)
        val y1 = ((box.cy + box.h / 4) * b.height).toInt().coerceIn(y0 + 1, b.height - 1)
        for (y in y0 until y1) for (x in x0 until x1) {
            sum += abs(green(x + 1, y) - green(x, y)) + abs(green(x, y + 1) - green(x, y))
            n += 2
        }
        return sum / n.toFloat()
    }

    /** The labels on screen, read from its semantics as they are now: never waiting for it to be idle (while playing it never is). */
    private fun labelled(): Int = main {
        fun count(n: SemanticsNode): Int =
            (if (n.config.getOrNull(SemanticsProperties.TestTag) == Tags.NOT_YET_BLURRED) 1 else 0) + n.children.sumOf { count(it) }
        fun roots(v: View): List<RootForTest> = when (v) {
            is RootForTest -> listOf(v)
            is ViewGroup -> (0 until v.childCount).flatMap { roots(v.getChildAt(it)) }
            else -> emptyList()
        }
        roots(rule.activity.window.decorView).sumOf { count(it.semanticsOwner.unmergedRootSemanticsNode) }
    }

    /** Plays from where it is until it is playing (the player may take a while to start). */
    private fun play(ctrl: EditorController) {
        val from = System.currentTimeMillis()
        while (!main { if (!ctrl.playing) ctrl.starter(); ctrl.playing }) {
            if (System.currentTimeMillis() - from > 30_000 || main { ctrl.findFacesProgress == null }) fail("it does not play: ${playState(ctrl)}")
            rule.mainClock.advanceTimeBy(100)
            Thread.sleep(100)
        }
    }

    /**
     * The blurs on frame [f] that barely moved over the frames before it, so a picture a few frames off the editor's frame is
     * still judged in the right place.
     */
    private fun stillFaces(ctrl: EditorController, f: Int): List<Box> = ctrl.model.tracks.mapNotNull { t ->
        val now = ctrl.model.boxAt(t, f) ?: return@mapNotNull null
        val before = ctrl.model.boxAt(t, f - STILL_FRAMES) ?: return@mapNotNull null
        now.takeIf { abs(now.cx - before.cx) < now.w * 0.3f && abs(now.cy - before.cy) < now.h * 0.3f }
    }

    /**
     * The paused picture of frame [f]: once the editor is on it, the picture has changed from another frame's, and two readings
     * half a second apart are the same.
     */
    private fun still(ctrl: EditorController, f: Int): Bitmap {
        main { ctrl.seek(f + 24) }
        settle(1_000)
        val away = picture(360, 640)
        main { ctrl.seek(f) }
        val t0 = System.currentTimeMillis()
        var last: Bitmap? = null
        while (System.currentTimeMillis() - t0 < 30_000) {
            settle(500)
            val now = picture(360, 640)
            if (main { ctrl.frame } == f && !now.sameAs(away) && last?.sameAs(now) == true) return now
            last = now
        }
        fail("the picture of frame $f did not settle: ${playState(ctrl)}")
        error("unreachable")
    }

    /**
     * Fails unless [face] is blurred in [seen], against [plain], the same frame with the blur view off. False: the bare face has
     * too little detail to tell. A dark or empty picture has no detail either, so it never passes.
     */
    private fun judged(seen: Bitmap, plain: Bitmap, face: Box, what: String): Boolean {
        val bare = detail(plain, face)
        if (bare < BARE_DETAIL) return false
        val blurred = detail(seen, face)
        if (brightest(seen) <= 64) fail("$what: the picture is dark")
        if (blurred >= bare * BLURRED_AT_MOST) fail("$what: not blurred, detail $blurred, without the blur $bare")
        return true
    }

    /**
     * The search ends while the video plays: it goes on playing, and the first frames seen from then on have their faces blurred
     * (each against the same frame with the blur view off).
     */
    private fun endsWhilePlaying(ctrl: EditorController) {
        main { ctrl.seek(PLAYED_FROM) }
        settle(500)
        play(ctrl)
        // Playing: now the rest of the search may go at its own speed.
        FaceAnalyzer.slowFramesMs = 0
        val t0 = System.currentTimeMillis()
        // Kept just before and in the frames judged below, so those are what plays when the search ends.
        while (main {
                if (ctrl.findFacesProgress != null) {
                    if (!ctrl.playing) ctrl.starter() else if (ctrl.frame !in PLAYED_FROM - 3..PLAYED_FROM + 6) ctrl.seek(PLAYED_FROM)
                }
                ctrl.findFacesProgress != null
            }
        ) {
            if (System.currentTimeMillis() - t0 > 300_000) fail("the search does not end: ${playState(ctrl)}")
            rule.mainClock.advanceTimeBy(50)
            Thread.sleep(50)
        }
        main { if (ctrl.session.subtitlesOnly || ctrl.model.tracks.isEmpty()) fail("no faces came in: ${ctrl.notice}") }
        // The first pictures of what plays on, with the frame each is of: taken as soon as the cover is off.
        val seen = linkedMapOf<Int, Bitmap>()
        val t1 = System.currentTimeMillis()
        while (main {
                if (!ctrl.awaitingBlurredFrame && ctrl.playing) {
                    val f = ctrl.frame
                    if (f in PLAYED_FROM..PLAYED_TO && f !in seen && stillFaces(ctrl, f).isNotEmpty()) {
                        seen[f] = texture(rule.activity.window.decorView)?.getBitmap(360, 640) ?: error("no video surface")
                    }
                }
                seen.size < 4 && (seen.isEmpty() || ctrl.frame <= PLAYED_TO)
            }
        ) {
            if (System.currentTimeMillis() - t1 > 60_000 || (seen.isEmpty() && main { ctrl.frame } > PLAYED_TO)) {
                fail("no frame with a face was seen playing on after the search: ${playState(ctrl)}")
            }
            rule.mainClock.advanceTimeBy(30)
            Thread.sleep(30)
        }
        if (labelled() != 0) fail("the label stayed after the blurs came in")
        main { ctrl.pauser(); ctrl.togglePreview() }
        var checked = 0
        for ((f, picture) in seen) {
            val plain = still(ctrl, f)
            for (face in main { stillFaces(ctrl, f) }) if (judged(picture, plain, face, "as the search ended, frame $f")) checked++
        }
        if (checked == 0) fail("no face seen as the search ended had the detail to be judged: frames ${seen.keys}")
        main { ctrl.togglePreview() }
    }

    /** How many pixels of two pictures of one size differ plainly. */
    private fun differ(a: Bitmap, b: Bitmap): Int {
        var n = 0
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            if (maxOf(abs(((p shr 16) and 255) - ((q shr 16) and 255)), abs(((p shr 8) and 255) - ((q shr 8) and 255)), abs((p and 255) - (q and 255))) > 24) n++
        }
        return n
    }

    /** The video picture's rectangle on the screen, after every scale above it. */
    private fun onScreen(v: View): android.graphics.RectF = android.graphics.RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()).also {
        val m = android.graphics.Matrix()
        v.transformMatrixToGlobal(m)
        m.mapRect(it)
    }

    /**
     * The picture fills the video's own rectangle (where the outlines and subtitles are drawn), and is still the one of frame [frame]:
     * [ref] is what the player's surface showed before the box changed size.
     */
    private fun checkPicture(ctrl: EditorController, frame: Int, ref: Bitmap, most: Int, what: String) {
        val now = picture(360, 640)
        main {
            val root = rule.activity.window.decorView
            val view = playerView(root) ?: error("no player view")
            val host = view.parent as View
            val surface = texture(root) ?: error("no video surface")
            val r = onScreen(surface)
            val box = onScreen(host)
            val tol = 2f + box.width() * 0.01f
            if (abs(r.left - box.left) > tol || abs(r.top - box.top) > tol || abs(r.right - box.right) > tol || abs(r.bottom - box.bottom) > tol) {
                fail("$what: the picture is drawn at $r, the video's rectangle is $box")
            }
            if (ctrl.frame != frame) fail("$what: the editor moved to frame ${ctrl.frame} from $frame")
        }
        val n = differ(ref, now)
        if (n > most) fail("$what: the paused picture changed ($n pixels differ, at most $most): another frame, or drawn out of place")
    }

    @Test
    fun aPausedPictureStaysTheSameFrameAndInPlaceAsItsBoxChangesSize() {
        // A tall clip: its box on a phone is as tall as the room, so every change of the room changes it (a wide one keeps the screen's width).
        val ctrl = open(sample("stress_cuts.mp4"))
        main { ctrl.findFaces() }
        waitFor(300_000, "search") { ctrl.findFacesProgress == null && !ctrl.awaitingBlurredFrame }
        main { ctrl.pauser(); if (ctrl.model.tracks.isEmpty()) fail("no faces came in: ${ctrl.notice}") }
        fun show(f: Int): Bitmap {
            main { ctrl.seek(f) }
            settle(1_500)
            waitForPicture(ctrl, "no picture at frame $f")
            return picture(360, 640)
        }
        // A frame that its neighbour plainly differs from, so that another frame is told apart.
        val last = main { ctrl.frameCount - 2 }
        var frame = 0
        var apart = 0
        for (f in listOf(10, 30, 45, 100, 130).filter { it < last }) {
            val d = differ(show(f), show(f + 1))
            if (d > apart) { apart = d; frame = f }
        }
        if (apart < 200) fail("no two neighbouring frames of the sample differ enough ($apart pixels)")
        val most = apart / 4
        val ref = show(frame)
        fun height(): Int = main { (playerView(rule.activity.window.decorView)!!.parent as View).height }
        fun surfaceSize(): String = main { texture(rule.activity.window.decorView)!!.let { "${it.width}x${it.height}" } }
        val surface = surfaceSize()
        val first = height()
        var resized = false
        val blur = main { ctrl.model.tracks.first().id }
        val steps = listOf<Pair<String, () -> Unit>>(
            "a blur selected (the bar comes)" to { ctrl.select(blur) },
            "the selection cleared (the bar goes)" to { ctrl.deselect() },
            "the faces panel open" to { ctrl.blurPanel = true },
            "the panel closed" to { ctrl.blurPanel = false },
        )
        for ((what, step) in steps) {
            main(step)
            // On every step of the glide, not only where it ends.
            repeat(12) {
                rule.mainClock.advanceTimeBy(40)
                Thread.sleep(40)
                checkPicture(ctrl, frame, ref, most, "$what, on the way ($it)")
            }
            settle(1_000)
            checkPicture(ctrl, frame, ref, most, what)
            if (height() != first) resized = true
            // The surface is never told of the box: that is what keeps the player from drawing another frame.
            if (surfaceSize() != surface) fail("$what: the video's surface changed size, $surface to ${surfaceSize()}")
        }
        if (!resized) fail("the video's box never changed size: nothing was checked")
        // Full screen and back: the view may be given a new surface, which must get this frame again.
        for (full in listOf(true, false)) {
            main { ctrl.fullPreview = full }
            settle(2_500)
            waitForPicture(ctrl, "no picture, full screen $full")
            checkPicture(ctrl, frame, ref, most, if (full) "full screen" else "back from full screen")
        }
    }

    @Test
    fun theVideoPlaysAsItWasLabelledUntilTheSearchEndsThenBlurred() {
        // (The frames judged at the end are this clip's: a man walking up to the camera, sharp and nearly in place.)
        val ctrl = open(sample("walk.mp4"))
        main { ctrl.prepareDetector() }
        waitFor(180_000, "detector made ahead") { !ctrl.enginePreparing }
        // Slow enough that the checks below all happen while it runs.
        FaceAnalyzer.slowFramesMs = 200
        main { ctrl.findFaces() }
        // Every check is of a running search: one that ended early fails here, it never passes unchecked.
        fun check(what: String) {
            rule.mainClock.advanceTimeBy(100)
            val shown = labelled()
            main {
                if (ctrl.findFacesProgress == null) fail("the search ended before $what was checked: ${ctrl.notice}")
                if (ctrl.playLocked) fail("$what: locked: ${playState(ctrl)}")
                if (blurStatusOf(ctrl.blurFacts()) !is BlurStatus.Detecting) fail("$what: it could be saved")
            }
            if (shown != 1) fail("$what: the label is not there ($shown)")
        }
        check("the start")
        main { ctrl.seek(ctrl.model.frameCount - 1) }
        settle(1_000)
        waitForPicture(ctrl, "a frame far ahead of the search is not the video's own")
        check("a seek")
        main { ctrl.seek(0) }
        settle(500)
        play(ctrl)
        check("playing")
        main { if (!ctrl.playing) fail("it stopped playing under the check: ${playState(ctrl)}") }
        main { ctrl.pauser() }
        main { ctrl.fullPreview = true }
        settle(1_000)
        check("full screen")
        main { ctrl.fullPreview = false }
        settle(1_000)
        check("back from full screen")
        endsWhilePlaying(ctrl)
        // Paused, on sharp faces: blurred in the preview, against the same frame with the blur view off.
        for (frame in listOf(60, 65, 70, 80)) {
            val blurred = still(ctrl, frame)
            main { ctrl.togglePreview() }
            val plain = still(ctrl, frame)
            main { ctrl.togglePreview() }
            val judged = main { stillFaces(ctrl, frame) }.count { judged(blurred, plain, it, "paused, frame $frame") }
            if (judged == 0) fail("frame $frame has no face with the detail to be judged")
        }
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
        val before = main { ctrl.preview }
        main { ctrl.findFaces() }
        waitFor(300_000, "searched") { ctrl.findFacesProgress == null && !ctrl.session.subtitlesOnly }
        // The search's frames start later than the container's, so a new player takes over: it is the one to wait for. (The one
        // before it shows the video's own picture until then, so a picture on screen does not tell them apart.)
        waitFor(30_000, "a frame is drawn after the search") { ctrl.preview.let { it != null && it !== before && it.clock.startUs != null } }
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
            val asked = main { seekMs(ctrl.model.times, k) }
            // (A player just made seeks only once it has drawn its first frame, which may take a slow emulator a while.)
            val t0 = System.currentTimeMillis()
            while (position() != asked && System.currentTimeMillis() - t0 < 30_000) settle(100)
            settle(1_000)
            val at = position()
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
            if (ctrl.notice?.startsWith("מיזוג הפנים נכשל") == true) fail(ctrl.notice.orEmpty())
        }
    }
}
