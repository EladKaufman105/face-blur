package com.elad.faceblur.analysis

import com.elad.faceblur.gen.DetectConst
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import java.io.Closeable
import kotlin.math.abs
import kotlin.math.max

/**
 * Detector ensemble, tuned on labeled frames of real rescue footage:
 *  - RetinaFace-MobileNetV2 is the main detector.
 *  - YuNet adds faces RetinaFace misses (and raises the score where both agree); it runs at
 *    640 px at most, for the faces RetinaFace's fine pass is weakest on (big, tilted, close).
 *  - Detections are re-checked on a centered 192 px crop: clutter (knees, gloves, walls)
 *    almost never survives that, real faces often do. The tracker uses it as evidence, and only
 *    where a face is uncertain or new: a clear face that has been followed for several
 *    detections already has all the evidence it needs, so it isn't checked again.
 */
class FaceDetector(retinaPath: String, private val yunetPath: String, gpu: GpuFaceNet? = null, half: HalfPrecision? = null) : Closeable {

    private val retina = RetinaFaceDetector(retinaPath, gpu, half)
    private var yunet: FaceDetectorYN? = null
    private var yunetSize = Size(0.0, 0.0)
    // YuNet at the lower pool threshold, for a sensitivity above 0 (made only then).
    private var yunetPool: FaceDetectorYN? = null
    private var yunetPoolSize = Size(0.0, 0.0)
    // Fast detection's YuNet stream: YuNet at the frame's full size, from its own lower threshold (made only then).
    private var yunetStream: FaceDetectorYN? = null
    private var yunetStreamSize = Size(0.0, 0.0)
    private val faces = Mat()
    private val row = FloatArray(15)
    private val crop = Mat()
    private val yunetInput = Mat()
    // Extended's tiles (see [Tiles]): the canvas a tile is cut onto, its gray copy for the flat check, YuNet's nets by tile size.
    private var tileCanvas: Mat? = null
    private val tileGray = Mat()
    private var tileBytes = ByteArray(0)
    private val tileNets = HashMap<Long, FaceDetectorYN>()

    // Where the last [detect] call spent its time, in microseconds (read by the same worker
    // thread right after the call).
    var lastFineUs = 0L
        private set
    var lastCoarseUs = 0L
        private set
    /** Of the fine and coarse passes, the time in calls to the GPU (prep, wait for its thread, inference). */
    var lastGpuCallUs = 0L
        private set
    var lastYunetUs = 0L
        private set
    /** The last [detectStream] call's time, in microseconds. */
    var lastStreamUs = 0L
        private set
    var lastCropUs = 0L
        private set
    var lastCrops = 0
        private set
    /** The last [detect] call's extra detections, for a sensitivity above 0 (see [DetectTuning]); else empty. */
    var lastExtras: List<Det> = emptyList()
        private set
    /**
     * The last [detect] call's time on a sensitivity's extra work, in microseconds: the pool's
     * decoding, YuNet's whole run (see [DetectTuning.blockedWithoutExtras]), the pool's fusion and
     * the extra crops. FaceAnalyzer keeps it out of the pacing.
     */
    var lastExtraUs = 0L
        private set
    /** The last [detect] call's time on the tiles (the passes, their merge and crop re-check), in microseconds; 0 when they didn't run. Not part of [lastExtraUs]: the pace sees it as it is (see [DetectTuning.adaptWithTiles]). */
    var lastTileUs = 0L
        private set
    /** The tiles the last [detect] call ran the detectors on (flat ones are skipped). */
    var lastTiles = 0
        private set
    /** The tiles failed (a model, memory): they stay off for this detector, and the default detection is untouched. */
    var tileFailed = false
        private set

    /**
     * @param lite a slow device: no YuNet, and crops only for uncertain faces.
     * @param followed boxes of clear faces already found in several detections in a row: a clear
     *   face there isn't re-checked.
     * @param cpuSide the fine pass's long side when it runs on the CPU.
     * @param coarseMaySkip the coarse pass may be left out when the GPU's fine pass found only
     *   small faces (see [RetinaFaceDetector.detect]).
     * @param sensitivity 0..1 (see [DetectTuning]): above 0, the faces that only lower thresholds
     *   find are left in [lastExtras] (re-checked on a crop too; their time in [lastExtraUs]).
     *   What is returned is the same whatever it is.
     *   YuNet runs once either way: above 0 from the pool's threshold, its default faces those
     *   over 0.4 of them (see [yunetDefault]).
     *
     * @param native Extended detection's frame at its own size (up to [DetectConst.TILE_DECODE_SIDE] px, BGR), beside [bgr]: when the fine pass
     *   shrinks it, it is also run in tiles ([Tiles]) and the faces only they find are left in [lastExtras]. [bgr] is the only input of the
     *   default detection: what is returned is the same with or without [native]. A failure of the tiles ends them ([tileFailed]), never the frame.
     *
     * Afterwards the time each part took is in the `last...` properties.
     */
    fun detect(
        bgr: Mat,
        lite: Boolean = false,
        followed: List<Box> = emptyList(),
        cpuSide: Int = RetinaFaceDetector.CPU_FINE_SIDE,
        coarseMaySkip: Boolean = false,
        sensitivity: Float = 0f,
        native: Mat? = null,
    ): List<Det> {
        val w = bgr.cols()
        val h = bgr.rows()
        val more = sensitivity > 0f
        val rfPool = if (more) ArrayList<Det>() else null
        val rf = retina.detect(bgr, RF_THRESHOLD, cpuSide, coarseMaySkip, DetectTuning.POOL_RF, rfPool)
        lastFineUs = retina.lastFineUs
        lastCoarseUs = retina.lastCoarseUs
        lastGpuCallUs = retina.lastGpuCallUs
        val y0 = System.nanoTime()
        val ynPool = if (!more || lite) emptyList() else runYunet(bgr, w, h, pool = true)
        val yn = if (lite) emptyList() else if (more) yunetDefault(ynPool) else runYunet(bgr, w, h)
        lastYunetUs = (System.nanoTime() - y0) / 1000

        val kept = DetectTuning.fuse(rf, yn)
        var cropUs = 0L
        var crops = 0
        for (d in kept) {
            val clear = d.score >= CLEAR
            if (lite && clear) continue
            if (clear && followed.any { Geometry.iou(it, d.box) > 0.3f }) continue
            val c0 = System.nanoTime()
            d.verify = verify(bgr, d.box)
            cropUs += (System.nanoTime() - c0) / 1000
            crops++
        }
        // A sensitivity above 0: the pool's faces that aren't one of those, from the cut up, re-checked too (the likeliest first).
        // Their crops don't vouch for nor strike the GPU or fp16: those decide as at sensitivity 0.
        val e0 = System.nanoTime()
        lastExtras = if (rfPool == null) emptyList() else {
            val pool = DetectTuning.fuse(rfPool, ynPool, DetectTuning.POOL_YUNET_ONLY)
            DetectTuning.extras(kept, pool, DetectTuning.thresholds(sensitivity).cut).also { extra ->
                for (d in DetectTuning.extraChecks(extra)) {
                    val c0 = System.nanoTime()
                    d.verify = verify(bgr, d.box, judge = false)
                    cropUs += (System.nanoTime() - c0) / 1000
                    crops++
                }
            }
        }
        lastExtraUs = if (rfPool == null) 0L else retina.lastPoolUs + lastYunetUs + (System.nanoTime() - e0) / 1000
        // Extended's tiles: the frame's own size in pieces, after the default detection is done (it is never touched). Their time is in the detection's own time: the pace sees it, and the first window that would lower anything ends the tiles instead.
        lastTileUs = 0L
        lastTiles = 0
        if (native != null && !lite && !tileFailed) {
            val tt = System.nanoTime()
            try {
                val found = tileExtras(native, bgr, kept, lastExtras, more, DetectTuning.thresholds(sensitivity).cut, cpuSide)
                lastExtras = lastExtras + found
            } catch (t: Throwable) {
                android.util.Log.w("ONIT", "tiles stopped: $t")
                tileFailed = true
            }
            lastTileUs = (System.nanoTime() - tt) / 1000
        }
        lastCropUs = cropUs
        lastCrops = crops
        return kept
    }

    /**
     * The faces only the tiles find ([Tiles.extras]) in [native], re-checked on a crop of it. Throws on any failure: the caller drops them all
     * and ends the tiles; [kept] and [seen] are never changed. [frame] is the frame the default detection ran on (its fine pass decides the plan).
     */
    private fun tileExtras(native: Mat, frame: Mat, kept: List<Det>, seen: List<Det>, more: Boolean, cut: Float, cpuSide: Int): List<Det> {
        val fw = native.cols()
        val fh = native.rows()
        val plan = Tiles.plan(fw, fh, retina.fineSide(frame.cols(), frame.rows(), cpuSide))
        if (plan.isEmpty()) return emptyList()
        // The tiles' candidates come from the pool's lower thresholds above sensitivity 0, as the default detection's pool does.
        val rfThr = if (more) DetectTuning.POOL_RF else RF_THRESHOLD
        val ynThr = if (more) DetectTuning.POOL_YUNET else YUNET_THRESHOLD
        val ynOnly = if (more) DetectTuning.POOL_YUNET_ONLY else DetectConst.FUSE_YUNET_ONLY
        val pool = ArrayList<Det>()
        for (t in plan) {
            val rw = minOf(t.w, fw - t.x)
            val rh = minOf(t.h, fh - t.y)
            val canvas = tileCanvas?.takeIf { it.cols() == t.w && it.rows() == t.h } ?: Mat(t.h, t.w, CvType.CV_8UC3, Scalar(0.0, 0.0, 0.0)).also {
                tileCanvas?.release()
                tileCanvas = it
            }
            // Black where the tile reaches past the frame (the canvas is a multiple of 32, as the model's input).
            if (rw < t.w || rh < t.h) canvas.setTo(Scalar(0.0, 0.0, 0.0))
            val src = native.submat(Rect(t.x, t.y, rw, rh))
            val dst = canvas.submat(Rect(0, 0, rw, rh))
            src.copyTo(dst)
            // A flat tile (letterbox bars, padding, a plain wall) has no face: its brightest and darkest luma are close.
            Imgproc.cvtColor(dst, tileGray, Imgproc.COLOR_BGR2GRAY)
            src.release()
            dst.release()
            val n = rw * rh
            if (tileBytes.size != n) tileBytes = ByteArray(n)
            tileGray.get(0, 0, tileBytes)
            var lo = 255
            var hi = 0
            for (i in 0 until n) {
                val v = tileBytes[i].toInt() and 0xFF
                if (v < lo) lo = v
                if (v > hi) hi = v
            }
            if (Tiles.isFlat(lo.toDouble(), hi.toDouble())) continue
            lastTiles++
            val rf = retina.detectPlain(canvas, rfThr, judge = false)
            val yn = runTileYunet(canvas, t.w, t.h, ynThr, more)
            pool += Tiles.map(DetectTuning.fuse(rf, yn, ynOnly), t, rw, rh, fw, fh)
        }
        val found = Tiles.extras(kept, seen, pool, cut)
        // Re-checked on a crop of the frame at its own size, the likeliest first; not the default detection's, so nothing is judged by it.
        val checked = ArrayList<Det>(found.size)
        for (d in found) checked += Det(d.box, d.score, d.verify)
        for (d in Tiles.checks(checked)) d.verify = verify(native, d.box, judge = false)
        return checked
    }

    /** YuNet on a tile at its own size ([w] x [h], at most 640 px: no scaling), from [threshold]; one net per tile size. */
    private fun runTileYunet(tile: Mat, w: Int, h: Int, threshold: Float, more: Boolean): List<Det> {
        val key = (w.toLong() shl 33) or (h.toLong() shl 1) or (if (more) 1L else 0L)
        val net = tileNets.getOrPut(key) {
            FaceDetectorYN.create(yunetPath, "", Size(w.toDouble(), h.toDouble()), threshold, DetectConst.YUNET_NMS, POOL_TOP_K)
        }
        net.detect(tile, faces)
        val n = if (faces.empty()) 0 else faces.rows()
        val out = ArrayList<Det>(n)
        for (r in 0 until n) {
            faces.get(r, 0, row)
            val bw = row[2]
            val bh = row[3]
            if (bw <= 1f || bh <= 1f) continue
            out += Det(Box((row[0] + bw / 2) / w, (row[1] + bh / 2) / h, bw / w, bh / h), row[14])
        }
        return out
    }

    /**
     * Fast detection's YuNet stream: YuNet at [bgr]'s own size (no scaling: a face the frame has at 20 px is
     * 20 px to the model), from [DetectTuning.HYBRID_YUNET_THRESHOLD], as the tracker's detections
     * ([DetectTuning.streamDets]: scores on its scale, no crop re-check). The net's input size is the
     * frame's (OpenCV pads it to a multiple of 32 itself, as it does for any size); it is made again only
     * when the size changes. A failure throws: the analysis fails rather than going on without the stream.
     */
    fun detectStream(bgr: Mat): List<Det> {
        val t0 = System.nanoTime()
        val out = DetectTuning.streamDets(runYunet(bgr, bgr.cols(), bgr.rows(), stream = true))
        lastStreamUs = (System.nanoTime() - t0) / 1000
        return out
    }

    private fun runYunet(bgr: Mat, fw: Int, fh: Int, pool: Boolean = false, stream: Boolean = false): List<Det> {
        val s = if (stream) 1f else minOf(1f, YUNET_SIDE.toFloat() / max(fw, fh))
        val w = max(16, (fw * s).toInt())
        val h = max(16, (fh * s).toInt())
        val input = if (s < 1f) {
            Imgproc.resize(bgr, yunetInput, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            yunetInput
        } else bgr
        val size = Size(w.toDouble(), h.toDouble())
        val net = if (stream) {
            // topK above the model's anchors (33,600 at 1280 x 1280, the most a frame has here): nothing is cut before the NMS.
            yunetStream?.takeIf { yunetStreamSize == size } ?: FaceDetectorYN.create(yunetPath, "", size, DetectTuning.HYBRID_YUNET_THRESHOLD, DetectConst.YUNET_NMS, STREAM_TOP_K).also {
                yunetStream = it
                yunetStreamSize = size
            }
        } else if (pool) {
            // topK above the model's anchors (8,400 at 640 x 640): nothing is cut before the NMS (see [yunetDefault]).
            yunetPool?.takeIf { yunetPoolSize == size } ?: FaceDetectorYN.create(yunetPath, "", size, DetectTuning.POOL_YUNET, DetectConst.YUNET_NMS, POOL_TOP_K).also {
                yunetPool = it
                yunetPoolSize = size
            }
        } else {
            yunet?.takeIf { yunetSize == size } ?: FaceDetectorYN.create(yunetPath, "", size, YUNET_THRESHOLD, DetectConst.YUNET_NMS, 5000).also {
                yunet = it
                yunetSize = size
            }
        }
        net.detect(input, faces)
        val n = if (faces.empty()) 0 else faces.rows()
        val out = ArrayList<Det>(n)
        for (r in 0 until n) {
            faces.get(r, 0, row)
            val bw = row[2]
            val bh = row[3]
            if (bw <= 1f || bh <= 1f) continue
            out += Det(Box((row[0] + bw / 2) / w, (row[1] + bh / 2) / h, bw / w, bh / h), row[14])
        }
        return out
    }

    /**
     * YuNet's default faces (score threshold 0.4) from its faces at the pool's lower threshold, as
     * if it had run at 0.4: OpenCV's NMSBoxes keeps the candidates over the threshold (strictly),
     * stable-sorted by score, highest first, and keeps each one that overlaps no face kept
     * before it. Candidates under 0.4 come after every one over it, so they can't change which of
     * those are kept, nor their order: the faces over 0.4 of the pool's are the same faces, in the
     * same order. (The default net's topK of 5000 never cuts: the pool's net has none below the
     * anchors' number, and over 5000 candidates over 0.4 would be more faces, never fewer.)
     */
    private fun yunetDefault(pool: List<Det>): List<Det> = pool.filter { it.score > YUNET_THRESHOLD }

    /** Re-detect on a square crop twice the box size, scaled to 192 px. */
    /** [judge] false: a sensitivity's extra crop, which leaves the GPU's and fp16's checks alone (see [RetinaFaceDetector.detectPlain]). */
    private fun verify(bgr: Mat, b: Box, judge: Boolean = true): Float {
        val w = bgr.cols()
        val h = bgr.rows()
        val cx = b.cx * w
        val cy = b.cy * h
        val r = max(b.w * w, b.h * h)
        val k = VERIFY_SIDE / (2f * r)
        val m = Mat(2, 3, org.opencv.core.CvType.CV_64F)
        m.put(0, 0, k.toDouble(), 0.0, (-(cx - r) * k).toDouble(), 0.0, k.toDouble(), (-(cy - r) * k).toDouble())
        Imgproc.warpAffine(
            bgr, crop, m, Size(VERIFY_SIDE.toDouble(), VERIFY_SIDE.toDouble()),
            if (k < 1f) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR, org.opencv.core.Core.BORDER_REPLICATE,
        )
        m.release()
        var best = 0f
        val s = VERIFY_SIDE.toFloat()
        for (d in retina.detectPlain(crop, 0.05f, judge)) {
            if (abs(d.box.cx * s - s / 2) < s * 0.25f && abs(d.box.cy * s - s / 2) < s * 0.25f && d.box.w * s > s * 0.2f) {
                best = max(best, d.score)
            }
        }
        return best
    }

    override fun close() {
        retina.close()
        faces.release()
        crop.release()
        yunetInput.release()
        tileCanvas?.release()
        tileCanvas = null
        tileGray.release()
        // FaceDetectorYN has no public release (OpenCV's Java class frees its native net in finalize): dropping the references is all there is, as for the other nets.
        tileNets.clear()
        yunet = null
        yunetPool = null
        yunetStream = null
    }

    companion object {
        const val YUNET_MODEL = "face_detection_yunet_2023mar.onnx"
        // The values are in shared/detect/detect.json, shared with the web app (generated into DetectConst).
        private const val RF_THRESHOLD = DetectConst.RF_THRESHOLD
        private const val VERIFY_SIDE = DetectConst.VERIFY_SIDE
        /** A face this sure counts as strong evidence by itself (see [OfflineTracker]). */
        const val CLEAR = DetectConst.CLEAR
        private const val YUNET_SIDE = DetectConst.YUNET_SIDE
        private const val YUNET_THRESHOLD = DetectConst.YUNET_THRESHOLD
        private const val POOL_TOP_K = 20000
        /** Over the anchors of a 1280 x 1280 frame (160 x 160 + 80 x 80 + 40 x 40 = 33,600): the stream's NMS sees every candidate. */
        private const val STREAM_TOP_K = 40000
    }
}
