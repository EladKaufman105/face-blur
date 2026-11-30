package com.elad.faceblur.analysis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.elad.faceblur.edit.EditModel
import com.elad.faceblur.gen.DetectConst
import com.elad.faceblur.gen.ReidConst
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.objdetect.FaceDetectorYN
import java.io.Closeable
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Face re-identification's embedding step, on the device (docs/face-reid.md): a face crop -> YuNet's five landmarks in it -> the face
 * aligned on SFace's template -> SFace's 128 numbers (OpenCV's DNN, the same ONNX file as the web app's). Nothing leaves the device.
 * The grouping is [FaceReid].
 */
class FaceEmbedder(yunetPath: String, sfacePath: String) : Closeable {
    private val sface: Net = Dnn.readNetFromONNX(sfacePath)
    private val yunet: FaceDetectorYN = FaceDetectorYN.create(yunetPath, "", Size(CROP.toDouble(), CROP.toDouble()), ReidConst.REID_LANDMARK_SCORE, DetectConst.YUNET_NMS, 50)
    private val faces = Mat()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Crops tried and embedded, for the log. */
    var tried = 0
        private set
    var embedded = 0
        private set

    private class Landmarks(val kps: DoubleArray, val score: Float, val widthPx: Float)

    /** A bitmap's pixels as an 8-bit BGR Mat (what OpenCV's detectors take). */
    private fun bgr(bmp: Bitmap): Mat {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val bytes = ByteArray(w * h * 3)
        for (i in px.indices) {
            val p = px[i]
            bytes[3 * i] = (p and 0xff).toByte()
            bytes[3 * i + 1] = ((p shr 8) and 0xff).toByte()
            bytes[3 * i + 2] = ((p shr 16) and 0xff).toByte()
        }
        val m = Mat(h, w, CvType.CV_8UC3)
        m.put(0, 0, bytes)
        return m
    }

    /** The five landmarks of the face at [box] in [frame]'s pixels, from YuNet run on a padded crop; null when it finds no sure face there. */
    private fun landmarks(frame: Bitmap, box: Box): Landmarks? {
        val fw = frame.width
        val fh = frame.height
        val side = max(box.w * fw, box.h * fh) * (1 + 2 * ReidConst.REID_CROP_PAD)
        val x0 = box.cx * fw - side / 2
        val y0 = box.cy * fh - side / 2
        val k = side / CROP
        val crop = Bitmap.createBitmap(CROP, CROP, Bitmap.Config.ARGB_8888)
        val mx = Matrix()
        mx.postTranslate(-x0, -y0)
        mx.postScale(CROP / side, CROP / side)
        Canvas(crop).apply { drawColor(0xFF000000.toInt()); drawBitmap(frame, mx, paint) }
        val mat = bgr(crop)
        crop.recycle()
        val row = FloatArray(15)
        var best = -1
        var bd = Double.MAX_VALUE
        try {
            yunet.detect(mat, faces)
            val n = if (faces.empty()) 0 else faces.rows()
            for (r in 0 until n) {
                faces.get(r, 0, row)
                val d = hypot((row[0] + row[2] / 2) / CROP - 0.5, (row[1] + row[3] / 2) / CROP - 0.5)
                if (d < bd && d < 0.3) { bd = d; best = r }
            }
            if (best < 0) return null
            faces.get(best, 0, row)
        } finally {
            mat.release()
        }
        val kps = DoubleArray(10) { i -> (if (i % 2 == 0) x0 else y0) + row[4 + i].toDouble() * k }
        return Landmarks(kps, row[14], row[2] * k)
    }

    /** The embedding (unit length, [ReidConst.REID_DIM] numbers) of the face at [box] in [frame]; null when there is none to take (no sure face, turned away, too small). */
    fun embed(frame: Bitmap, box: Box): DoubleArray? {
        tried++
        val f = landmarks(frame, box) ?: return null
        if (!FaceReid.usable(f.score, f.widthPx, f.kps)) return null
        val m = FaceReid.alignTransform(f.kps)
        val size = ReidConst.REID_SIZE
        val aligned = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val mx = Matrix()
        mx.setValues(floatArrayOf(m[0].toFloat(), m[1].toFloat(), m[2].toFloat(), m[3].toFloat(), m[4].toFloat(), m[5].toFloat(), 0f, 0f, 1f))
        Canvas(aligned).apply { drawColor(0xFF000000.toInt()); drawBitmap(frame, mx, paint) }
        val img = bgr(aligned)
        aligned.recycle()
        // SFace takes RGB 0..255, no mean, no scale.
        val blob = Dnn.blobFromImage(img, 1.0, Size(size.toDouble(), size.toDouble()), org.opencv.core.Scalar(0.0, 0.0, 0.0), true, false)
        img.release()
        sface.setInput(blob)
        val out = sface.forward()
        blob.release()
        val v = FloatArray(ReidConst.REID_DIM)
        if (out.total() != ReidConst.REID_DIM.toLong()) { out.release(); return null }
        out.get(0, 0, v)
        out.release()
        var n = 0.0
        for (x in v) n += x.toDouble() * x
        n = sqrt(n)
        if (!(n > 0)) return null
        embedded++
        return DoubleArray(ReidConst.REID_DIM) { v[it] / n }
    }

    override fun close() {
        faces.release()
    }

    /** What the embedding step needs of the edit, read on the main thread: the crops to take and the blurs they are of. */
    class Plan(val items: List<FaceReid.Item>, val jobs: List<Job>, val times: LongArray) {
        /** One crop to take: blur [id], video frame [frame], the face at [box]. */
        class Job(val id: Int, val frame: Int, val box: Box)
    }

    companion object {
        /** The crop YuNet finds the landmarks in, in pixels (a multiple of 32). */
        const val CROP = 160

        /**
         * The crops to take for the longest [FaceReid.MAX_TRACKS] blurs of [model] ([frameW]: the upright video's width in pixels), in
         * time order so one pass over the video takes them all. Cheap; call it where the model may be read.
         */
        fun plan(model: EditModel, frameW: Int): Plan {
            val tracks = model.tracks.sortedByDescending { it.end - it.start }.take(FaceReid.MAX_TRACKS)
            val jobs = ArrayList<Plan.Job>()
            for (t in tracks) for (s in FaceReid.pickSamples(t.start, t.end, { f -> model.rawBox(t, f) }, model.dets, frameW)) jobs += Plan.Job(t.id, s.frame, s.box)
            jobs.sortBy { it.frame }
            val items = tracks.map { t -> FaceReid.Item(t.id, t.start, t.end, emptyList()) }
            return Plan(items, jobs, model.times.copyOf())
        }

        /**
         * Embeds the crops of [plan] (decoded from the video in one pass), then groups the blurs ([FaceReid.groupTracks]). Returns the
         * groups (blur ids, two or more each); changes nothing. [progress] gets 0..1; stops when [isActive] turns false (then returns nothing).
         */
        fun group(
            context: Context,
            uri: Uri,
            plan: Plan,
            yunetPath: String,
            sfacePath: String,
            isActive: () -> Boolean = { true },
            progress: (Float) -> Unit = {},
        ): List<List<Int>> {
            if (plan.items.size < 2) return emptyList()
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(context, uri)
                val byTrack = HashMap<Int, MutableList<DoubleArray>>()
                FaceEmbedder(yunetPath, sfacePath).use { emb ->
                    for ((i, job) in plan.jobs.withIndex()) {
                        if (!isActive()) return emptyList()
                        val us = plan.times.getOrNull(job.frame)?.coerceAtLeast(0L)
                        if (us != null) {
                            val bmp = mmr.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)
                            if (bmp != null) {
                                try {
                                    emb.embed(bmp, job.box)?.let { byTrack.getOrPut(job.id) { ArrayList() } += it }
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                        progress((i + 1f) / plan.jobs.size)
                    }
                    android.util.Log.i("ONIT", "reid ${plan.items.size} tracks, crops ${emb.embedded}/${emb.tried}")
                }
                return FaceReid.groupTracks(plan.items.map { FaceReid.Item(it.id, it.first, it.last, byTrack[it.id] ?: emptyList()) })
            } finally {
                runCatching { mmr.release() }
            }
        }
    }
}
