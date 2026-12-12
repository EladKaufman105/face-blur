package com.elad.faceblur.analysis

import com.elad.faceblur.gen.DetectConst
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.imgproc.Imgproc
import java.io.Closeable
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Face box, normalized to the (upright) analysis frame: center and size. [angle] is kept for
 * the renderer but is always 0: an axis-aligned ellipse around the box covers tilted and lying
 * faces better than a rotated one fitted from noisy landmarks.
 */
class Box(val cx: Float, val cy: Float, val w: Float, val h: Float, val angle: Float = 0f)

/** @param verify score of the same face re-detected on a centered, upscaled crop (0 if not). */
class Det(val box: Box, val score: Float, var verify: Float = 0f)

/**
 * RetinaFace with a MobileNetV2 backbone (yakhyo/retinaface-pytorch, MIT; trained on WIDER
 * FACE) through OpenCV DNN.
 *
 * The anchors ([priors]: steps, sizes) and the box decoding ([decode]: variances 0.1 and 0.2) are
 * adapted from the reference implementation's PriorBox and decode, biubug6/Pytorch_Retinaface
 * (https://github.com/biubug6/Pytorch_Retinaface, MIT License, "Copyright (c) 2019"), which
 * yakhyo/retinaface-pytorch follows (MIT, Copyright (c) 2024 Yakhyokhuja Valikhujaev). Licence
 * texts: shared/assets/licences/MIT.txt, see THIRD-PARTY-NOTICES.md.
 */
class RetinaFaceDetector(modelPath: String, private val gpu: GpuFaceNet? = null, private val half: HalfPrecision? = null) : Closeable {

    private val net: Net = Dnn.readNetFromONNX(modelPath)
    // The same model on OpenCV's fp16 CPU kernels (see [HalfPrecision]).
    private val net16: Net? = half?.let {
        try {
            Dnn.readNetFromONNX(modelPath).apply { setPreferableTarget(Dnn.DNN_TARGET_CPU_FP16) }
        } catch (t: Throwable) {
            android.util.Log.w("ONIT", "no fp16 face detection: $t")
            it.disable()
            null
        }
    }
    private val resized = Mat()
    // The frame letterboxed into a GPU model's input (see [Letterbox]): reused, so a frame costs one resize into its place; the padding is set when the layout changes.
    private val lbCanvas = Mat()
    private var lbLayout: Letterbox? = null
    // OpenCV's JNI layer calls java.util.ArrayList methods on this: must be a real ArrayList.
    private val outNames = arrayListOf("loc", "conf", "landmarks")

    // Where the last [detect] call spent its time, in microseconds, for whoever tunes the pace
    // (read by the same worker thread right after the call; each worker has its own detector).
    /** The fine pass, GPU or CPU, with its resize and decoding. */
    var lastFineUs = 0L
        private set
    /** The coarse 480 px pass (0 when it was skipped). */
    var lastCoarseUs = 0L
        private set
    /** Whether the last [run]'s result came from the GPU (not the CPU's own answer while the GPU is checked), and the long side it was made at, in the frame's px. */
    private var lastViaGpu = false
    private var lastRunSide = 0

    /** The long side, in the frame's px, the last [detect]'s fine pass result was really made at (what the tiles are planned against: see [Tiles.plan]). */
    var lastFineSide = 0
        private set

    /** Of the passes' time, what went into calls to the GPU: its input prep, the wait for its thread and the inference. */
    var lastGpuCallUs = 0L
        private set

    /**
     * Fine pass at the frame's size (on the GPU) or at most [CPU_FINE_SIDE] (on the CPU, where
     * it's most of the time) + coarse pass at 480 px for faces bigger than the anchors. The two
     * passes overlap; the caller's NMS merges them. How long each took is left in [lastFineUs],
     * [lastCoarseUs] and [lastGpuCallUs].
     *
     * @param coarseMaySkip this detection may leave out the coarse pass when the fine pass ran on
     *   the GPU, found a face, and none of the faces is big (see [isBig]): the caller says so on
     *   every other detection, and not while a big face was seen in the one before. A big face
     *   is the one thing only the coarse pass is for, and the tracker fills the one detection
     *   in between. Never skipped on the CPU, where the fine pass is at most 960 px.
     * @param pool when not null, also gets each pass's faces at [poolThreshold] (lower), decoded
     *   from the same run of the model: the candidates of a sensitivity above 0 (see
     *   [DetectTuning]). What is returned doesn't change with it.
     */
    fun detect(
        bgr: Mat,
        threshold: Float,
        cpuSide: Int = CPU_FINE_SIDE,
        coarseMaySkip: Boolean = false,
        poolThreshold: Float = threshold,
        pool: MutableList<Det>? = null,
    ): List<Det> {
        val w = bgr.cols()
        val h = bgr.rows()
        val out = ArrayList<Det>()
        val iw = GpuFaceNet.model32(w)
        val ih = GpuFaceNet.model32(h)
        // The GPU takes the frame as is (its size is a model's), or letterboxed into the model of its orientation, or not at all (the CPU).
        val exact = gpu?.supports(iw, ih) == true
        val lb = if (exact) null else gpu?.letterbox(w, h, cpuSide)
        // The CPU's size: the one it compares with while the GPU isn't trusted, and the one it runs at if the GPU fails.
        val fine = if (exact) max(w, h) else min(max(w, h), cpuSide)
        lastGpuCallUs = 0L
        lastPoolUs = 0L
        val t0 = System.nanoTime()
        run(bgr, fine, threshold, 0f, out, poolThreshold, pool, lb = lb)
        val t1 = System.nanoTime()
        lastFineUs = (t1 - t0) / 1000
        // Kept now: the coarse run below changes lastRunSide, and the GPU's trust may flip before the tiles are planned.
        lastFineSide = lastRunSide
        lastCoarseUs = 0L
        // Below ~800 px the fine pass's biggest anchors (512 px) already cover the biggest faces.
        if (coarseWanted(coarseMaySkip, lastViaGpu, lb?.scale, lastRunSide, out, w, h)) {
            run(bgr, COARSE_SIDE, threshold, COARSE_MIN_BOX, out, poolThreshold, pool)
            lastCoarseUs = (System.nanoTime() - t1) / 1000
        }
        return out
    }

    /**
     * The fine pass's long side for a [w] x [h] frame, in the frame's pixels: on the GPU the size it
     * sees the frame at (the frame's own on a model's shape, else letterboxed into a model, see
     * [GpuFaceNet.fineSide]), else at most [cpuSide].
     */
    fun fineSide(w: Int, h: Int, cpuSide: Int = CPU_FINE_SIDE): Int = gpu?.fineSide(w, h, cpuSide) ?: min(max(w, h), cpuSide)

    /**
     * Single pass on an image as is (used on verification crops). [judge] false: a check that
     * isn't the default detection's (a sensitivity's extra crops) neither vouches for nor
     * strikes the GPU or fp16 (their decision stays what the default detection makes it): while
     * they are still being checked, it runs on the CPU in fp32.
     */
    fun detectPlain(img: Mat, threshold: Float, judge: Boolean = true): List<Det> {
        val out = ArrayList<Det>()
        run(img, max(img.cols(), img.rows()), threshold, 0f, out, judge = judge)
        return out
    }

    /** Of the last [detect], the time decoding the pool's faces (a sensitivity above 0), in microseconds. */
    var lastPoolUs = 0L
        private set

    /**
     * @param side long side to run at; @param minBox min box side (px at that size) to keep.
     * @param pool when not null, also gets the faces at [poolThreshold] (see [detect]).
     * @param lb when not null (the default detection's fine pass on a frame the GPU has no model of
     *   its own shape for): the GPU runs the frame letterboxed, and [minBox] is in the frame's px.
     *   While the GPU isn't trusted the CPU runs too, at [side], and the two are compared in the
     *   frame's coordinates; the CPU's faces are what is returned.
     */
    private fun run(bgr: Mat, side: Int, threshold: Float, minBox: Float, out: MutableList<Det>, poolThreshold: Float = threshold, pool: MutableList<Det>? = null, judge: Boolean = true, lb: Letterbox? = null) {
        val w = bgr.cols()
        val h = bgr.rows()
        val g = gpu
        lastViaGpu = false
        lastRunSide = (max(w, h) * min(1f, side.toFloat() / max(w, h))).roundToInt()
        var raw: Pair<FloatArray, FloatArray>? = null
        if (lb != null && judge && g != null && g.active) {
            raw = letterboxed(bgr, lb, g)
            // Read once: another worker's vouch may flip it, and the two uses below must agree.
            val trusted = g.trusted
            if (raw != null && trusted) {
                // The trusted GPU's faces alone are the result, mapped back to the frame.
                val low = min(threshold, poolThreshold)
                val faces = decode(raw.first, raw.second, lb.dstW, lb.dstH, low, minBox, lb)
                out += faces.filter { it.score >= threshold }
                pool?.addAll(faces.filter { it.score >= poolThreshold })
                lastViaGpu = true
                lastRunSide = (max(w, h) * lb.scale).roundToInt()
                return
            }
        }
        val s = min(1f, side.toFloat() / max(w, h))
        val iw = max(32, ((w * s / 32f).roundToInt()) * 32)
        val ih = max(32, ((h * s / 32f).roundToInt()) * 32)
        val input = if (iw == w && ih == h) bgr else {
            Imgproc.resize(bgr, resized, Size(iw.toDouble(), ih.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            resized
        }
        if (raw != null && lb != null && g != null) {
            // The GPU isn't trusted yet: its output is compared, anchor by anchor, with the CPU's fp32 on the very same
            // letterboxed canvas (as the exact-size path does), and the CPU's own-size answer is the result.
            val onCanvas = cpuForward(net, lbCanvas, lb.dstW, lb.dstH)
            val a = decode(raw.first, raw.second, lb.dstW, lb.dstH, threshold, 0f)
            val b = decode(onCanvas.first, onCanvas.second, lb.dstW, lb.dstH, threshold, 0f)
            if (agree(a, b) && scoresAgree(raw.second, onCanvas.second)) {
                g.vouch()
            } else {
                android.util.Log.w("ONIT", "GPU faces (letterboxed ${lb.srcW}x${lb.srcH} into ${lb.dstW}x${lb.dstH}) differ from the CPU's (${a.size} vs ${b.size})${if (g.precise) "" else " in half precision"}")
                g.strike()
            }
            val ref = cpuForward(net, input, iw, ih)
            out += decode(ref.first, ref.second, iw, ih, threshold, minBox)
            if (pool != null) {
                val p0 = System.nanoTime()
                pool += decode(ref.first, ref.second, iw, ih, poolThreshold, minBox)
                lastPoolUs += (System.nanoTime() - p0) / 1000
            }
            return
        }
        val (loc, conf) = forward(input, iw, ih, threshold, minBox, judge)
        out += decode(loc, conf, iw, ih, threshold, minBox)
        if (pool != null) {
            val p0 = System.nanoTime()
            pool += decode(loc, conf, iw, ih, poolThreshold, minBox)
            lastPoolUs += (System.nanoTime() - p0) / 1000
        }
    }

    /** [bgr] letterboxed into [lb]'s model and run on the GPU [g]: the model's raw output, or null when the GPU failed. */
    private fun letterboxed(bgr: Mat, lb: Letterbox, g: GpuFaceNet): Pair<FloatArray, FloatArray>? {
        val g0 = System.nanoTime()
        val canvas = place(bgr, lb)
        val r = g.run(canvas, lb.dstW, lb.dstH)
        lastGpuCallUs += (System.nanoTime() - g0) / 1000
        return r
    }

    /**
     * The frame scaled into its place on the model's canvas: one resize straight into the canvas's
     * region, the padding already there (the model's mean, which the input prep turns into 0: the
     * model sees nothing in it). The canvas is only refilled when the layout changes.
     */
    private fun place(bgr: Mat, lb: Letterbox): Mat {
        val last = lbLayout
        if (lbCanvas.empty() || last == null || !last.sameLayout(lb) || lbCanvas.type() != bgr.type()) {
            lbCanvas.create(lb.dstH, lb.dstW, bgr.type())
            lbCanvas.setTo(Scalar(104.0, 117.0, 123.0))
            lbLayout = lb
        }
        val roi = lbCanvas.submat(Rect(lb.padX, lb.padY, lb.contentW, lb.contentH))
        // Straight into the region (the same size and type: nothing is reallocated).
        Imgproc.resize(bgr, roi, Size(lb.contentW.toDouble(), lb.contentH.toDouble()), 0.0, 0.0, if (lb.scale < 1f) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR)
        roi.release()
        return lbCanvas
    }

    /** The model's anchor offsets and scores for [input] ([iw] x [ih]): on the GPU when it can, else OpenCV. */
    private fun forward(input: Mat, iw: Int, ih: Int, threshold: Float, minBox: Float, judge: Boolean = true): Pair<FloatArray, FloatArray> {
        val g = gpu
        // Not the default detection's (see [detectPlain]): the trusted way, else the CPU's fp32, nothing judged.
        if (!judge) {
            if (g != null && g.supports(iw, ih) && g.active && g.trusted) {
                val g0 = System.nanoTime()
                val r = g.run(input, iw, ih)
                lastGpuCallUs += (System.nanoTime() - g0) / 1000
                if (r != null) {
                    lastViaGpu = true
                    return r
                }
            }
            val h = half
            val n16 = net16
            return if (h != null && n16 != null && h.active && h.trusted) cpuForward(n16, input, iw, ih) else cpuForward(net, input, iw, ih)
        }
        if (g != null && g.supports(iw, ih)) {
            val g0 = System.nanoTime()
            val r = g.run(input, iw, ih)
            lastGpuCallUs += (System.nanoTime() - g0) / 1000
            if (r != null) {
                if (g.trusted) {
                    lastViaGpu = true
                    return r
                }
                // Not trusted yet: also on the CPU (fp32), and compare what each finds.
                val ref = cpuForward(net, input, iw, ih)
                val a = decode(r.first, r.second, iw, ih, threshold, minBox)
                val b = decode(ref.first, ref.second, iw, ih, threshold, minBox)
                if (agree(a, b) && scoresAgree(r.second, ref.second)) {
                    g.vouch()
                } else {
                    android.util.Log.w("ONIT", "GPU faces differ from the CPU's (${a.size} vs ${b.size})${if (g.precise) "" else " in half precision"}")
                    g.strike()
                }
                return ref
            }
        }
        val h = half
        val n16 = net16
        if (h != null && n16 != null && h.active) {
            if (h.trusted) return cpuForward(n16, input, iw, ih)
            // Not trusted yet: both ways, compared; fp32's answer is used meanwhile.
            val r = try {
                cpuForward(n16, input, iw, ih)
            } catch (t: Throwable) {
                android.util.Log.w("ONIT", "fp16 face detection failed: $t")
                h.disable()
                null
            }
            val ref = cpuForward(net, input, iw, ih)
            if (r != null) {
                val a = decode(r.first, r.second, iw, ih, threshold, minBox)
                val b = decode(ref.first, ref.second, iw, ih, threshold, minBox)
                if (agree(a, b) && scoresAgree(r.second, ref.second)) {
                    h.vouch()
                } else {
                    android.util.Log.w("ONIT", "fp16 faces differ from fp32's (${a.size} vs ${b.size})")
                    h.strike()
                }
            }
            return ref
        }
        return cpuForward(net, input, iw, ih)
    }

    private fun cpuForward(net: Net, input: Mat, iw: Int, ih: Int): Pair<FloatArray, FloatArray> {
        val blob = Dnn.blobFromImage(input, 1.0, Size(iw.toDouble(), ih.toDouble()), Scalar(104.0, 117.0, 123.0), false, false)
        net.setInput(blob)
        val outs = ArrayList<Mat>()
        net.forward(outs, outNames)
        blob.release()
        val loc = floats(outs[0])
        val conf = floats(outs[1])
        outs.forEach { it.release() }
        return loc to conf
    }

    /**
     * The two runs' face scores, anchor by anchor, are about the same: every anchor either run
     * gives some chance of a face, or all of them when neither does. Unlike the faces alone this
     * says something on every frame: a close-up whose one big face only the coarse pass finds
     * left the fine pass with no faces to compare, and the GPU (and fp16) never got trusted,
     * running the CPU's fp32 pass beside it to the end.
     */
    private fun scoresAgree(x: FloatArray, y: FloatArray): Boolean {
        val n = minOf(x.size, y.size) / 2
        if (n == 0) return false
        var count = 0
        var sum = 0f
        var worst = 0f
        var all = 0f
        for (i in 0 until n) {
            val a = x[2 * i + 1]
            val b = y[2 * i + 1]
            val d = kotlin.math.abs(a - b)
            all += d
            if (a >= 0.05f || b >= 0.05f) {
                count++
                sum += d
                if (d > worst) worst = d
            }
        }
        return if (count == 0) all / n < 0.01f else worst < 0.25f && sum / count < 0.06f
    }

    private fun floats(m: Mat): FloatArray {
        val total = m.total().toInt() * m.channels()
        val arr = FloatArray(total)
        val idx = IntArray(m.dims())
        m.get(idx, arr)
        return arr
    }

    override fun close() {
        resized.release()
        lbCanvas.release()
    }

    companion object {
        const val MODEL = "retinaface_mv2.onnx"
        // COARSE_SIDE, CPU_FINE_SIDE and COARSE_MIN_BOX are in shared/detect/detect.json, shared with the web app.
        private const val COARSE_SIDE = DetectConst.COARSE_SIDE
        /** The fine pass's long side on the CPU (the GPU runs it at the frame's 1280). */
        const val CPU_FINE_SIDE = DetectConst.CPU_SIDE
        /** Faces at least this sure are compared between GPU and CPU, fp16 and fp32. */
        private const val AGREE_CLEAR = 0.6f
        private const val COARSE_MIN_BOX = DetectConst.COARSE_MIN_BOX
        /**
         * The same clear faces (by place) with about the same scores. Faces near the threshold
         * aren't compared: in a crowd one of them is easily just over in one precision and just
         * under in the other, which says nothing about the GPU being wrong.
         */
        internal fun agree(a: List<Det>, b: List<Det>): Boolean {
            fun covered(clear: List<Det>, other: List<Det>) = clear.filter { it.score >= AGREE_CLEAR }.all { d ->
                other.any { Geometry.iou(it.box, d.box) > 0.6f && kotlin.math.abs(it.score - d.score) < 0.15f }
            }
            return covered(a, b) && covered(b, a)
        }

        /**
         * Boxes above [threshold] (and [minBox] px at the model's size, or in the frame's px with [lb]), after NMS.
         * With [lb] ([loc] and [conf] are the model's, [iw] x [ih] its input): a box mostly in the padding is dropped
         * before the NMS (it must not suppress a real face), and the others are mapped back to the frame.
         */
        internal fun decode(loc: FloatArray, conf: FloatArray, iw: Int, ih: Int, threshold: Float, minBox: Float, lb: Letterbox? = null): List<Det> {
            val pri = priors(ih, iw)
            val n = pri.size / 4
            if (loc.size < n * 4 || conf.size < n * 2) return emptyList()
            val raw = ArrayList<Det>()
            // Most of the ~38,000 anchors score far below the threshold: they cost one comparison
            // each, and only the few above it get a box (the landmarks aren't decoded at all).
            for (i in 0 until n) {
                val score = conf[i * 2 + 1]
                if (score < threshold) continue
                val o = i * 4
                val pw = pri[o + 2]; val ph = pri[o + 3]
                val bw = pw * exp(loc[o + 2] * 0.2f)
                val bh = ph * exp(loc[o + 3] * 0.2f)
                if ((if (lb == null) min(bw * iw, bh * ih) else lb.minSidePx(bw, bh)) < minBox) continue
                val cx = pri[o] + loc[o] * 0.1f * pw
                val cy = pri[o + 1] + loc[o + 1] * 0.1f * ph
                if (lb != null && lb.isPadding(cx, cy, bw, bh)) continue
                raw += Det(Box(cx, cy, bw, bh), score)
            }
            // (Scaling the axes separately keeps the IoU, so the NMS gives the same faces before and after the mapping.)
            val kept = Geometry.nmsIou(raw, 0.4f)
            return if (lb == null) kept else kept.map { Det(lb.mapBox(it.box), it.score, it.verify) }
        }

        /**
         * RetinaFace anchors (cx, cy, w, h each, normalized), order: level, row, column, size. Static
         * per input size, so computed once for all the workers' detectors.
         */
        private fun priors(h: Int, w: Int): FloatArray = PRIORS.getOrPut((h.toLong() shl 32) or w.toLong()) {
            var count = 0
            for (k in STEPS.indices) count += ceil(h / STEPS[k].toFloat()).toInt() * ceil(w / STEPS[k].toFloat()).toInt() * MIN_SIZES[k].size
            val out = FloatArray(count * 4)
            var o = 0
            for (k in STEPS.indices) {
                val step = STEPS[k]
                val fh = ceil(h / step.toFloat()).toInt()
                val fw = ceil(w / step.toFloat()).toInt()
                for (i in 0 until fh) for (j in 0 until fw) for (ms in MIN_SIZES[k]) {
                    out[o++] = (j + 0.5f) * step / w
                    out[o++] = (i + 0.5f) * step / h
                    out[o++] = ms.toFloat() / w
                    out[o++] = ms.toFloat() / h
                }
            }
            out
        }

        /** A face whose long side is over this many px in a 1280 px frame is "big": only the coarse pass fits it well. */
        private const val BIG_FACE_PX = 300f
        // Shared by every detector (the values never change once computed).
        private val PRIORS = java.util.concurrent.ConcurrentHashMap<Long, FloatArray>()

        /**
         * Whether the coarse pass runs after a fine pass. Below ~800 px the fine pass's biggest anchors (512 px) cover the biggest faces, so it
         * is judged by the side the result was really made at ([ranSide]: a letterbox's, or the CPU's own), and skipped only when [maySkip], the
         * result is the GPU's ([viaGpu]), a face was found and none is big ([isBig]). A frame the GPU's letterbox enlarged ([lbScale] over 1) always
         * gets it, with none of those conditions: its faces outgrow the anchors (512 model px = 512 / scale frame px).
         */
        internal fun coarseWanted(maySkip: Boolean, viaGpu: Boolean, lbScale: Float?, ranSide: Int, dets: List<Det>, w: Int, h: Int): Boolean {
            // Enlarged by the letterbox: always, whatever the sizes (the coarse run never enlarges, so it is cheap on a small frame).
            if (viaGpu && lbScale != null && lbScale > 1f) return true
            val skip = maySkip && viaGpu && dets.isNotEmpty() && dets.none { isBig(it.box, w, h) }
            return !skip && ranSide > 800 && max(w, h) > COARSE_SIDE * 1.3f
        }

        /** Whether [b], in a [w] x [h] frame, is a big face (see [BIG_FACE_PX]). */
        fun isBig(b: Box, w: Int, h: Int): Boolean = max(b.w * w, b.h * h) > BIG_FACE_PX * max(w, h) / 1280f
        private val STEPS = intArrayOf(8, 16, 32)
        private val MIN_SIZES = arrayOf(intArrayOf(16, 32), intArrayOf(64, 128), intArrayOf(256, 512))
    }
}

object Geometry {
    fun iou(a: Box, b: Box): Float {
        val iw = min(a.cx + a.w / 2, b.cx + b.w / 2) - max(a.cx - a.w / 2, b.cx - b.w / 2)
        val ih = min(a.cy + a.h / 2, b.cy + b.h / 2) - max(a.cy - a.h / 2, b.cy - b.h / 2)
        if (iw <= 0f || ih <= 0f) return 0f
        val inter = iw * ih
        return inter / (a.w * a.h + b.w * b.h - inter)
    }

    /** max(IoU, intersection / smaller area): also catches a box nested in another. */
    fun overlap(a: Box, b: Box): Float {
        val iw = min(a.cx + a.w / 2, b.cx + b.w / 2) - max(a.cx - a.w / 2, b.cx - b.w / 2)
        val ih = min(a.cy + a.h / 2, b.cy + b.h / 2) - max(a.cy - a.h / 2, b.cy - b.h / 2)
        if (iw <= 0f || ih <= 0f) return 0f
        val inter = iw * ih
        return max(inter / (a.w * a.h + b.w * b.h - inter), inter / min(a.w * a.h, b.w * b.h))
    }

    fun nmsIou(dets: List<Det>, thr: Float): List<Det> {
        val keep = ArrayList<Det>()
        for (d in dets.sortedByDescending { it.score }) {
            if (keep.all { iou(it.box, d.box) < thr }) keep += d
        }
        return keep
    }

    fun nms(dets: List<Det>, thr: Float): List<Det> {
        val keep = ArrayList<Det>()
        for (d in dets.sortedByDescending { it.score }) {
            if (keep.all { overlap(it.box, d.box) < thr }) keep += d
        }
        return keep
    }
}
