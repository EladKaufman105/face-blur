package com.elad.faceblur.analysis

import com.elad.faceblur.gen.ReidConst
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Face re-identification, the pure parts (docs/face-reid.md): which blurs are one person.
 *  1. After tracking, a few face crops of each track are embedded ([FaceEmbedder]: SFace, on the device).
 *  2. Tracks are grouped by the cosine of their mean embeddings, never when they share a frame.
 *  3. A group is only a label on the tracks ([com.elad.faceblur.edit.EditTrack.person]): no track gains or loses a frame, so a
 *     person's blur covers exactly what its tracks covered before. Nothing is un-blurred by a grouping.
 * The same rules and numbers as the web app's lib/reid.ts (shared/detect/reid.json, shared/vectors/reid/ (cluster.json and align.json): the web's
 * tests/reid.cjs and this file's FaceReidTest read the same vectors). The arithmetic is in doubles, in the same order.
 */
object FaceReid {
    /** A Float constant as the decimal it was written as (0.60f is 0.6, not 0.6000000238): the same double as the web's literal. */
    private fun d(f: Float): Double = f.toString().toDouble()

    val MERGE get() = d(ReidConst.REID_MERGE)
    val LINK get() = d(ReidConst.REID_LINK)
    const val MIN_SAMPLES = ReidConst.REID_MIN_SAMPLES
    const val MAX_TRACKS = ReidConst.REID_MAX_TRACKS
    const val SAMPLES = ReidConst.REID_SAMPLES
    const val SIZE = ReidConst.REID_SIZE
    const val DIM = ReidConst.REID_DIM

    /** SFace's template: where the five landmarks (right eye, left eye, nose, right and left mouth corner) go in the 112 x 112 crop. */
    val TEMPLATE: DoubleArray get() = doubleArrayOf(
        d(ReidConst.REID_TPL_X0), d(ReidConst.REID_TPL_Y0), d(ReidConst.REID_TPL_X1), d(ReidConst.REID_TPL_Y1), d(ReidConst.REID_TPL_X2),
        d(ReidConst.REID_TPL_Y2), d(ReidConst.REID_TPL_X3), d(ReidConst.REID_TPL_Y3), d(ReidConst.REID_TPL_X4), d(ReidConst.REID_TPL_Y4),
    )

    /**
     * The similarity transform (scale, rotation, shift; no reflection) that takes [kps] (5 points, x y x y ...) onto [dst] (the template)
     * in the least-squares sense, as the 2 x 3 matrix [a, -b, tx, b, a, ty] row by row (what warpAffine takes: x' = a x - b y + tx,
     * y' = b x + a y + ty). Equal to OpenCV's FaceRecognizerSF.alignCrop.
     */
    fun alignTransform(kps: DoubleArray, dst: DoubleArray = TEMPLATE): DoubleArray {
        val n = 5
        var msx = 0.0; var msy = 0.0; var mdx = 0.0; var mdy = 0.0
        for (i in 0 until n) { msx += kps[2 * i]; msy += kps[2 * i + 1]; mdx += dst[2 * i]; mdy += dst[2 * i + 1] }
        msx /= n; msy /= n; mdx /= n; mdy /= n
        var re = 0.0; var im = 0.0; var norm = 0.0
        for (i in 0 until n) {
            val sx = kps[2 * i] - msx; val sy = kps[2 * i + 1] - msy; val dx = dst[2 * i] - mdx; val dy = dst[2 * i + 1] - mdy
            re += sx * dx + sy * dy
            im += sx * dy - sy * dx
            norm += sx * sx + sy * sy
        }
        val a = re / norm; val b = im / norm
        return doubleArrayOf(a, -b, mdx - (a * msx - b * msy), b, a, mdy - (b * msx + a * msy))
    }

    /** How far the nose is from the middle of the eyes, in eye distances: 0 facing the camera, from about 0.5 a profile. */
    fun yawOf(kps: DoubleArray): Double {
        val ied = hypot(kps[2] - kps[0], kps[3] - kps[1])
        return abs(kps[4] - (kps[0] + kps[2]) / 2) / max(ied, 1e-6)
    }

    /** A face the crops may come from: sure, big enough, facing the camera. */
    fun usable(score: Float, widthPx: Float, kps: DoubleArray?): Boolean =
        score >= ReidConst.REID_MIN_SCORE && widthPx >= ReidConst.REID_MIN_FACE_PX && (kps == null || yawOf(kps) <= d(ReidConst.REID_YAW_MAX))

    /** A frame to take a crop from and the face's box there (fractions of the frame). */
    class Sample(val frame: Int, val box: Box)

    /**
     * The frames to embed a track from: at most [max], spread evenly over the frames where a detection of the track's face (a box
     * overlapping the track's by more than half, [ReidConst.REID_MIN_SCORE] sure, [ReidConst.REID_MIN_FACE_PX] wide in a frame [frameW] px
     * wide) was made; the interpolated and held frames have no detection, so they are never sampled. [boxAt] is the track's box at a
     * frame (null outside it). Frames in time order.
     */
    fun pickSamples(first: Int, last: Int, boxAt: (Int) -> Box?, dets: Map<Int, List<Det>>, frameW: Int, max: Int = SAMPLES): List<Sample> {
        val found = ArrayList<Sample>()
        for (frame in dets.keys.sorted()) {
            if (frame < first || frame > last) continue
            val tb = boxAt(frame) ?: continue
            var best: Det? = null
            var bi = 0.5
            for (d in dets.getValue(frame)) {
                val v = iou(d.box, tb)
                if (v > bi) { bi = v; best = d }
            }
            if (best != null && best.score >= ReidConst.REID_MIN_SCORE && best.box.w * frameW >= ReidConst.REID_MIN_FACE_PX) found += Sample(frame, best.box)
        }
        if (found.size <= max) return found
        return List(max) { i -> found[((i * (found.size - 1).toDouble()) / (max - 1)).roundToInt()] }
    }

    private fun iou(a: Box, b: Box): Double {
        val iw = min(a.cx + a.w / 2.0, b.cx + b.w / 2.0) - max(a.cx - a.w / 2.0, b.cx - b.w / 2.0)
        val ih = min(a.cy + a.h / 2.0, b.cy + b.h / 2.0) - max(a.cy - a.h / 2.0, b.cy - b.h / 2.0)
        if (iw <= 0 || ih <= 0) return 0.0
        val inter = iw * ih
        return inter / (a.w.toDouble() * a.h + b.w.toDouble() * b.h - inter)
    }

    /** The track's embedding: the normalized mean of its normalized crop embeddings (null: fewer than [minSamples], or no direction). */
    fun trackEmbedding(samples: List<DoubleArray>, minSamples: Int = MIN_SAMPLES): DoubleArray? {
        if (samples.size < minSamples || samples.isEmpty()) return null
        val dim = samples[0].size
        val mean = DoubleArray(dim)
        for (s in samples) {
            var n = 0.0
            for (i in 0 until dim) n += s[i] * s[i]
            n = sqrt(n)
            if (!(n > 0)) continue
            for (i in 0 until dim) mean[i] += s[i] / n
        }
        var n = 0.0
        for (i in 0 until dim) n += mean[i] * mean[i]
        n = sqrt(n)
        if (!(n > 1e-9)) return null
        for (i in 0 until dim) mean[i] /= n
        return mean
    }

    fun cosine(a: DoubleArray, b: DoubleArray): Double {
        var s = 0.0
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    /** What the grouping needs of a track: its frames and the embeddings of its crops. */
    /** [piece]: a short piece the extra coverage added, grouped after the others so it never changes who they are. */
    class Item(val id: Int, val first: Int, val last: Int, val samples: List<DoubleArray>, val piece: Boolean = false)

    /** Two frame ranges (inclusive) share a frame: both faces are on screen together, so they are two people. */
    fun overlaps(a0: Int, a1: Int, b0: Int, b1: Int): Boolean = !(a1 < b0 || b1 < a0)

    /**
     * The tracks that are one person, as lists of track ids (only groups of two or more; each in time order, the groups in order of
     * their first track's start). Average-linkage clustering of the tracks' mean embeddings, joining the closest two groups while
     *  - their average cosine is at least [merge];
     *  - every pair of tracks across them is at least [link] alike (no chain of look-alikes);
     *  - no track of one shares a frame with a track of the other (two faces on screen together are never one person).
     * The pieces ([Item.piece]) come second, so that the others' groups are the ones there would be without them: each joins the
     * group (or the lone track) it is most like, by the same two thresholds against its tracks that are not pieces and sharing a
     * frame with none of it; the pieces that join none are grouped among themselves.
     * A track with fewer than [minSamples] crops is never grouped. Deterministic: the same embeddings give the same groups on every
     * platform (the arithmetic is double, in the same order as the web's groupTracks).
     */
    fun groupTracks(items: List<Item>, merge: Double = MERGE, link: Double = LINK, minSamples: Int = MIN_SAMPLES): List<List<Int>> {
        val (pieces, base) = items.partition { it.piece }
        val groups = cluster(base, merge, link, minSamples)
        if (pieces.isEmpty()) return groups
        val byTime = compareBy<Item> { it.first }.thenBy { it.id }
        val by = items.associateBy { it.id }
        val emb = items.associate { it.id to trackEmbedding(it.samples, minSamples) }
        val grouped = groups.flatten().toHashSet()
        // Every group and every lone track with an embedding, in time order: the tracks a piece is compared with, and all of it.
        class Cluster(val known: List<Int>) { val ids = known.toMutableList() }
        val sets = (groups + base.filter { it.id !in grouped && emb[it.id] != null }.map { listOf(it.id) })
            .map { Cluster(it) }
            .sortedWith { a, b -> byTime.compare(by.getValue(a.known[0]), by.getValue(b.known[0])) }
        val left = ArrayList<Item>()
        for (p in pieces.sortedWith(byTime)) {
            val e = emb[p.id]
            var best: Cluster? = null
            var bs = Double.NEGATIVE_INFINITY
            if (e != null) for (s in sets) {
                if (s.ids.any { overlaps(p.first, p.last, by.getValue(it).first, by.getValue(it).last) }) continue
                var sum = 0.0
                var ok = true
                for (id in s.known) {
                    val v = cosine(e, emb.getValue(id)!!)
                    if (v < link) { ok = false; break }
                    sum += v
                }
                val avg = sum / s.known.size
                if (ok && avg >= merge && avg > bs) { bs = avg; best = s }
            }
            if (best != null) best.ids.add(p.id) else left.add(p)
        }
        return (sets.filter { it.ids.size > 1 }.map { it.ids.toList() } + cluster(left, merge, link, minSamples))
            .sortedBy { it[0] }
    }

    private fun cluster(items: List<Item>, merge: Double, link: Double, minSamples: Int): List<List<Int>> {
        val order = items.sortedWith(compareBy<Item> { it.first }.thenBy { it.id })
        val emb = order.map { trackEmbedding(it.samples, minSamples) }
        val idx = emb.indices.filter { emb[it] != null }
        val sim = idx.map { i -> idx.map { j -> cosine(emb[i]!!, emb[j]!!) } }
        val clash = idx.map { i -> idx.map { j -> overlaps(order[i].first, order[i].last, order[j].first, order[j].last) } }
        var clusters: List<List<Int>> = idx.indices.map { listOf(it) }
        while (true) {
            var bi = -1; var bj = -1; var bs = Double.NEGATIVE_INFINITY
            for (x in clusters.indices) {
                for (y in x + 1 until clusters.size) {
                    var sum = 0.0
                    var ok = true
                    for (p in clusters[x]) {
                        for (q in clusters[y]) {
                            if (clash[p][q] || sim[p][q] < link) { ok = false; break }
                            sum += sim[p][q]
                        }
                        if (!ok) break
                    }
                    if (!ok) continue
                    val avg = sum / (clusters[x].size * clusters[y].size)
                    if (avg >= merge && avg > bs) { bs = avg; bi = x; bj = y }
                }
            }
            if (bi < 0) break
            val joined = (clusters[bi] + clusters[bj]).sorted()
            clusters = clusters.filterIndexed { k, _ -> k != bj }.mapIndexed { k, c -> if (k == bi) joined else c }
        }
        return clusters.filter { it.size > 1 }.map { c -> c.map { order[idx[it]].id } }.sortedBy { it[0] }
    }
}
