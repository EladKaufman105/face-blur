package com.elad.faceblur

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elad.faceblur.analysis.Box
import com.elad.faceblur.analysis.Det
import com.elad.faceblur.analysis.DetectMode
import com.elad.faceblur.analysis.DetectTuning
import com.elad.faceblur.analysis.FaceAnalyzer
import com.elad.faceblur.analysis.FaceDetector
import com.elad.faceblur.analysis.OpenCv
import com.elad.faceblur.analysis.RetinaFaceDetector
import com.elad.faceblur.models.ModelSeed
import com.elad.faceblur.models.ModelStore
import com.elad.faceblur.models.PackId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Small, distant faces in Extended detection (a privacy test), the app's side of web/tests/smallfaces.cjs: a 1080 x 1920 portrait frame with
 * 12 faces 15 to 30 px tall (faces of the test-media clips, scaled down, on a wall: the same layout as web/tests/smallfaces.json), of which the
 * default detection (the frame at 720 x 1280, the fine pass at 960 px on the CPU) found 1 before the tiles (the web measured the same).
 *  - the default detection's boxes are the same with and without the tiles (the frame it gets is the same: the tiles only read the frame at its own
 *    size) and every extra it had before is still there;
 *  - with the tiles most of the 12 faces are covered, and clearly more than without;
 *  - the whole analyzer (Extended, 8 frames of it, with the frame at its own size beside the 1280 one) blurs most of them, and normal detection does not.
 * The time of the tiles is written to smallfaces/smallfaces.txt (the CI pulls it).
 */
@RunWith(AndroidJUnit4::class)
class SmallFacesTest {
    @Before
    fun seed() = ModelSeed.install(listOf(PackId.FACES))

    /** A face of a clip: the crop (px of the clip's frame at [t] s), where it goes in the 1080 x 1920 frame and at what size, and its label (x, y, w, h). */
    private class Spec(val clip: String, val t: Double, val crop: IntArray, val at: IntArray, val size: IntArray, val face: IntArray)

    private val faces = listOf(
        Spec("classroom.mp4", 0.3, intArrayOf(252, 569, 117, 155), intArrayOf(113, 81), intArrayOf(36, 48), intArrayOf(120, 90, 23, 30)),
        Spec("classroom.mp4", 0.3, intArrayOf(514, 497, 79, 101), intArrayOf(534, 142), intArrayOf(33, 42), intArrayOf(540, 150, 20, 26)),
        Spec("classroom.mp4", 0.3, intArrayOf(919, 498, 79, 101), intArrayOf(925, 103), intArrayOf(28, 35), intArrayOf(930, 110, 17, 22)),
        Spec("classroom.mp4", 0.3, intArrayOf(1236, 514, 134, 159), intArrayOf(325, 255), intArrayOf(24, 29), intArrayOf(330, 260, 15, 18)),
        Spec("classroom.mp4", 1.0, intArrayOf(1177, 432, 123, 152), intArrayOf(746, 295), intArrayOf(21, 26), intArrayOf(750, 300, 13, 16)),
        Spec("classroom.mp4", 3.1, intArrayOf(1326, 366, 133, 160), intArrayOf(173, 422), intArrayOf(37, 45), intArrayOf(180, 430, 23, 28)),
        Spec("walk.mp4", 7.0, intArrayOf(161, 173, 76, 97), intArrayOf(594, 463), intArrayOf(30, 38), intArrayOf(600, 470, 19, 24)),
        Spec("walk.mp4", 7.0, intArrayOf(469, 89, 96, 128), intArrayOf(956, 414), intArrayOf(24, 32), intArrayOf(960, 420, 15, 20)),
        Spec("headpose.mp4", 0.5, intArrayOf(439, 71, 180, 193), intArrayOf(415, 605), intArrayOf(25, 27), intArrayOf(420, 610, 16, 17)),
        Spec("headpose.mp4", 0.5, intArrayOf(32, 118, 152, 168), intArrayOf(852, 631), intArrayOf(43, 48), intArrayOf(860, 640, 27, 30)),
        Spec("headpose.mp4", 5.0, intArrayOf(98, 66, 134, 186), intArrayOf(235, 852), intArrayOf(29, 40), intArrayOf(240, 860, 18, 25)),
        Spec("headpose.mp4", 6.5, intArrayOf(518, 41, 152, 214), intArrayOf(695, 1004), intArrayOf(24, 34), intArrayOf(700, 1010, 15, 21)),
    )
    private val background = Spec("classroom.mp4", 0.3, intArrayOf(300, 0, 253, 450), intArrayOf(0, 0), intArrayOf(W, H), intArrayOf(0, 0, 0, 0))

    private fun clipFrame(name: String, t: Double): Bitmap {
        val inst = InstrumentationRegistry.getInstrumentation()
        val f = File(inst.targetContext.cacheDir, name)
        if (!f.exists()) inst.context.assets.open("samples/$name").use { i -> f.outputStream().use { i.copyTo(it) } }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.absolutePath)
            return r.getFrameAtTime((t * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST) ?: throw AssertionError("no frame of $name at $t s")
        } finally {
            r.release()
        }
    }

    /** [crop] of [src], kept inside it. */
    private fun cropOf(src: Bitmap, crop: IntArray): Rect {
        val x = crop[0].coerceIn(0, src.width - 2)
        val y = crop[1].coerceIn(0, src.height - 2)
        return Rect(x, y, (x + crop[2]).coerceAtMost(src.width), (y + crop[3]).coerceAtMost(src.height))
    }

    /** The 1080 x 1920 frame: a wall (a crop of the classroom, scaled up) with the 12 faces on it. */
    private fun fixture(): Bitmap {
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        val cache = HashMap<String, Bitmap>()
        fun src(s: Spec) = cache.getOrPut("${s.clip}@${s.t}") { clipFrame(s.clip, s.t) }
        val wall = src(background)
        canvas.drawBitmap(wall, cropOf(wall, background.crop), Rect(0, 0, W, H), smooth)
        for (f in faces) {
            val s = src(f)
            val r = cropOf(s, f.crop)
            val face = Bitmap.createScaledBitmap(Bitmap.createBitmap(s, r.left, r.top, r.width(), r.height()), f.size[0], f.size[1], true)
            canvas.drawBitmap(face, f.at[0].toFloat(), f.at[1].toFloat(), null)
        }
        return out
    }

    private fun toBgr(b: Bitmap): Mat {
        val rgba = Mat()
        Utils.bitmapToMat(b, rgba)
        val bgr = Mat()
        Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
        rgba.release()
        return bgr
    }

    /** Whether [b] (fractions of the frame) blurs the labelled face: at least 60% of it inside the box, the box at most 6 times its area. */
    private fun blurs(b: Box, f: IntArray): Boolean {
        val lx = f[0].toFloat() / W
        val ly = f[1].toFloat() / H
        val lw = f[2].toFloat() / W
        val lh = f[3].toFloat() / H
        val ox = maxOf(0f, minOf(b.cx + b.w / 2, lx + lw) - maxOf(b.cx - b.w / 2, lx))
        val oy = maxOf(0f, minOf(b.cy + b.h / 2, ly + lh) - maxOf(b.cy - b.h / 2, ly))
        return ox * oy >= 0.6f * lw * lh && b.w * b.h <= 6 * lw * lh
    }

    private fun covered(boxes: List<Box>) = faces.count { f -> boxes.any { blurs(it, f.face) } }

    private fun same(a: List<Det>, b: List<Det>, what: String) {
        assertEquals("$what: the number of boxes", a.size, b.size)
        for (i in a.indices) {
            val x = a[i]
            val y = b[i]
            val msg = "$what: box $i"
            assertEquals(msg, x.box.cx, y.box.cx, 1e-5f)
            assertEquals(msg, x.box.cy, y.box.cy, 1e-5f)
            assertEquals(msg, x.box.w, y.box.w, 1e-5f)
            assertEquals(msg, x.box.h, y.box.h, 1e-5f)
            assertEquals(msg, x.score, y.score, 1e-5f)
            assertEquals(msg, x.verify, y.verify, 1e-5f)
        }
    }

    private fun note(line: String) {
        android.util.Log.i("ONIT", "SmallFacesTest: $line")
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "smallfaces").apply { mkdirs() }
        File(dir, "smallfaces.txt").appendText(line + "\n")
    }

    @Test
    fun tilesFindTheSmallFacesAndNeverChangeTheDefaultBoxes() {
        OpenCv.ensureLoaded()
        val bmp = fixture()
        val nat = toBgr(bmp)
        // The frame the analyzer hands the detector: 1280 px at most (the same frame with and without tiles).
        val frame = Mat()
        Imgproc.resize(nat, frame, Size(720.0, 1280.0), 0.0, 0.0, Imgproc.INTER_AREA)
        val store = ModelStore.get(InstrumentationRegistry.getInstrumentation().targetContext)
        val files = store.acquire(PackId.FACES)
        try {
            FaceDetector(files[RetinaFaceDetector.MODEL]!!.absolutePath, files[FaceDetector.YUNET_MODEL]!!.absolutePath).use { det ->
                for (s in listOf(0f, 1f)) {
                    val cut = DetectTuning.thresholds(s).cut
                    // Warm up (the first run builds the nets), then time both.
                    det.detect(frame, sensitivity = s)
                    val t0 = System.nanoTime()
                    val base = det.detect(frame, sensitivity = s)
                    val baseMs = (System.nanoTime() - t0) / 1_000_000
                    val baseExtras = det.lastExtras
                    val t1 = System.nanoTime()
                    val tiled = det.detect(frame, sensitivity = s, native = nat)
                    val tiledMs = (System.nanoTime() - t1) / 1_000_000
                    val tiledExtras = det.lastExtras
                    assertTrue("the tiles failed", !det.tileFailed)
                    assertTrue("no tile ran", det.lastTiles > 0)

                    // The default detection is the same with the tiles; and they only added extras: every one it had before is still there, first.
                    same(base, tiled, "default boxes at sensitivity $s")
                    // And the detector is not left changed by the tiled run: the same call again gives the same boxes.
                    same(base, det.detect(frame, sensitivity = s), "default boxes after a tiled run at sensitivity $s")
                    assertTrue("tiles removed an extra", tiledExtras.size >= baseExtras.size)
                    same(baseExtras, tiledExtras.take(baseExtras.size), "the extras before the tiles at sensitivity $s")

                    val without = covered((base + baseExtras).filter { it.score >= cut }.map { it.box })
                    val with = covered((tiled + tiledExtras).filter { it.score >= cut }.map { it.box })
                    note("detector, sensitivity $s: ${faces.size} faces, covered $without without the tiles, $with with; ${det.lastTiles} tiles, ${tiledExtras.size - baseExtras.size} extras; " +
                        "a frame $baseMs ms without, $tiledMs ms with (tiles ${det.lastTileUs / 1000} ms)")
                    assertTrue("with the tiles $with of ${faces.size} small faces (without: $without)", with >= 5)
                    assertTrue("the tiles added too little: $with of ${faces.size}, without $without", with >= without + 2)
                }
            }
        } finally {
            store.release(PackId.FACES)
            nat.release()
            frame.release()
        }
    }

    /** The whole analyzer on [n] identical frames: how many of the labelled faces a track covers in the middle one, and the pass's counters. */
    private fun analyze(mode: DetectMode, bmp: Bitmap, n: Int = 8): Pair<Int, String> {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val small = Bitmap.createScaledBitmap(bmp, 720, 1280, true)
        fun buf(b: Bitmap) = ByteBuffer.allocateDirect(b.width * b.height * 4).order(ByteOrder.nativeOrder()).also { b.copyPixelsToBuffer(it); it.rewind() }
        val main = buf(small)
        val native = buf(bmp)
        val a = FaceAnalyzer(ctx, mode, 8f, 0f)
        try {
            for (i in 0 until n) a.onFrame(main, 720, 1280, i * 125_000L, 0, true, native, W, H)
            val stats = a.snapshot().summary()
            a.result().use { r ->
                val mid = n / 2
                val boxes = r.tracks.mapNotNull { it[mid] }
                return covered(boxes) to stats
            }
        } finally {
            a.close()
        }
    }

    @Test
    fun extendedAnalysisBlursTheSmallFacesAndNormalDoesNot() {
        val bmp = fixture()
        val (extended, stats) = analyze(DetectMode.EXTENDED, bmp)
        val (normal, _) = analyze(DetectMode.NORMAL, bmp)
        note("analyzer: extended covers $extended of ${faces.size}, normal $normal; $stats")
        assertTrue("extended covers $extended of ${faces.size} small faces", extended >= 5)
        assertTrue("extended ($extended) is not clearly better than normal ($normal)", extended >= normal + 2)
        assertTrue("the stats don't say the tiles ran: $stats", stats.contains("tiles "))
    }

    private companion object {
        const val W = 1080
        const val H = 1920
    }
}
