package com.elad.faceblur.analysis

import com.elad.faceblur.gen.DetectConst
import java.util.TreeMap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Extra coverage of the finished detection's tracks, made last, after the sensitivity steps and the tiles. It only ADDS: no box of
 * a track is moved, shortened or taken away, and no two tracks are joined into one, so nothing here can blur a face less, or make
 * two people one blur (turning one off never turns the other off). The web app's lib/cover.ts, with the camera's motion taken out
 * for the holes; both read shared/vectors/tracker/holes.json.
 *
 *  1. A soft cut (the frames changed, their shapes did not: stage lights, a zoom, or a real cut within one set) splits the tracks
 *     like any cut. What is found only when it is not a cut (`loose`) is added: a piece the cut made too short to count becomes a
 *     blur of its own, and the hold or the fill over the cut becomes guessed boxes.
 *  2. A hole: one blur ends and a like one starts near there within a few seconds, in the same shot (soft cuts do not end a shot
 *     here), with the way between clear. Both get guessed boxes over it: a slide from one
 *     to the other, larger than the face. With several that fit, each of the few most likely gets one.
 */
object HoleCover {
    /**
     * The tracks, and for each the runs of guessed boxes blurred with it (none for most). Those from [pieceFrom] on are the short
     * pieces the soft cuts had left out (the grouping into people takes them after the others, see [FaceReid.groupTracks]).
     */
    class Covered(val tracks: List<TreeMap<Int, Box>>, val guesses: List<List<TreeMap<Int, Box>>>, val pieceFrom: Int = tracks.size)

    /**
     * @param loose the tracks made with the [soft] cuts taken out (null when there are none).
     * @param cuts every cut, soft ones too (first frames of the shots).
     */
    fun cover(
        tracks: List<TreeMap<Int, Box>>,
        loose: List<TreeMap<Int, Box>>?,
        dets: Map<Int, List<Det>>,
        n: Int,
        motion: FloatArray,
        cuts: List<Int>,
        soft: Collection<Int>,
        fps: Float,
        aspect: Float,
    ): Covered {
        val out = ArrayList(tracks)
        val guesses = ArrayList<MutableList<TreeMap<Int, Box>>>(tracks.size)
        repeat(tracks.size) { guesses.add(ArrayList()) }
        if (loose != null) rescue(out, guesses, loose, dets, soft.sorted())
        val softSet = soft.toHashSet()
        bridge(out, guesses, n, motion, cuts.filter { it !in softSet }, fps, aspect)
        return Covered(out, guesses, tracks.size)
    }

    /** The same face on a frame: IoU over this. */
    private const val SAME = 0.3f

    private class Part(val from: Int, val to: Int, val owners: List<Int>, val seen: Boolean)

    /** Step 1: what [loose] covers that [out] does not. [soft]: the soft cuts' first frames, ascending. */
    private fun rescue(
        out: ArrayList<TreeMap<Int, Box>>,
        guesses: ArrayList<MutableList<TreeMap<Int, Box>>>,
        loose: List<TreeMap<Int, Box>>,
        dets: Map<Int, List<Det>>,
        soft: List<Int>,
    ) {
        val base = out.size
        for (l in loose) {
            val first = l.firstKey()
            val end = l.lastKey()
            val bounds = ArrayList<Int>().apply {
                add(first)
                soft.forEach { if (it > first && it <= end) add(it) }
                add(end + 1)
            }
            val parts = (0 until bounds.size - 1).map { k ->
                val from = bounds[k]
                val to = bounds[k + 1] - 1
                val owners = (0 until base).filter { t -> (from..to).any { i -> val a = out[t][i]; a != null && Geometry.iou(a, l[i]!!) > SAME } }
                var seen = 0
                var i = from
                while (i <= to && seen < 2) {
                    if (dets[i]?.any { Geometry.iou(it.box, l[i]!!) > SAME } == true) seen++
                    i++
                }
                Part(from, to, owners, seen >= 2)
            }
            parts.forEachIndexed { k, p ->
                // Seen there and no blur of it: the piece the cut made too short, a blur of its own.
                if (p.owners.isEmpty() && p.seen) {
                    out.add(TreeMap(l.subMap(p.from, true, p.to, true)))
                    guesses.add(ArrayList())
                    return@forEachIndexed
                }
                val owners = p.owners.ifEmpty { parts.getOrNull(k - 1)?.owners?.ifEmpty { null } ?: parts.getOrNull(k + 1)?.owners.orEmpty() }
                // The frames none of its blurs has.
                for (o in owners) {
                    var from = -1
                    for (i in p.from..p.to + 1) {
                        val bare = i <= p.to && owners.none { out[it].containsKey(i) }
                        if (bare && from < 0) from = i
                        if (!bare && from >= 0) {
                            guesses[o].add(TreeMap(l.subMap(from, true, i - 1, true)))
                            from = -1
                        }
                    }
                }
            }
        }
    }

    private class Pair2(val a: Int, val b: Int, val cost: Float, val grow: Float, val from: Int, val to: Int, val la: FloatArray, val fb: FloatArray)

    /** Step 2. [cuts]: the hard cuts' first frames. */
    private fun bridge(
        out: List<TreeMap<Int, Box>>,
        guesses: List<MutableList<TreeMap<Int, Box>>>,
        n: Int,
        motion: FloatArray,
        cuts: List<Int>,
        fps: Float,
        aspect: Float,
    ) {
        val gapMax = (DetectConst.TRACK_BRIDGE_S * fps).toInt()
        val ext = (DetectConst.TRACK_EXTEND_S * fps).roundToInt()
        val (offX, offY) = OfflineTracker.cameraOffsets(n, motion, cuts, aspect)
        fun ox(i: Int) = offX.getOrElse(i) { 0f }
        fun oy(i: Int) = offY.getOrElse(i) { 0f }
        // Boxes in width units, the camera's motion taken out: x, y, w, h.
        fun unit(b: Box, i: Int) = floatArrayOf(b.cx - ox(i), b.cy * aspect - oy(i), b.w, b.h * aspect)
        val edge = DetectConst.TRACK_BRIDGE_EDGE
        fun inside(v: FloatArray, i: Int): Boolean {
            val x = v[0] + ox(i)
            val y = v[1] + oy(i)
            return x - v[2] / 2 >= edge && x + v[2] / 2 <= 1 - edge && y - v[3] / 2 >= edge && y + v[3] / 2 <= aspect - edge
        }
        val found = ArrayList<Pair2>()
        for (a in out.indices) {
            val end = out[a].lastKey()
            // The last and the first box before the holds: where the face was last seen.
            val from = max(out[a].firstKey(), end - ext)
            val la = unit(out[a][from] ?: continue, from)
            for (b in out.indices) {
                val first = out[b].firstKey()
                val gap = first - end - 1
                if (b == a || gap < 0 || cuts.any { it > end && it <= first }) continue
                val to = min(out[b].lastKey(), first + ext)
                // The hole's length is between the two places the face was seen (the holds are not part of it).
                if (to - from > gapMax) continue
                val fb = unit(out[b][to] ?: continue, to)
                val size = max(la[2], la[3])
                val r = fb[2] / la[2]
                if (r <= 1f / DetectConst.TRACK_SIZE_RATIO || r >= DetectConst.TRACK_SIZE_RATIO) continue
                val gapS = (to - from) / fps
                val dist = hypot(la[0] - fb[0], la[1] - fb[1])
                if (dist >= size * min(DetectConst.TRACK_BRIDGE_DIST_MAX, DetectConst.TRACK_BRIDGE_DIST + DetectConst.TRACK_BRIDGE_DIST_PER_S * gapS)) continue
                if (!inside(la, from) || !inside(fb, to)) continue
                val explained = out.indices.any { o ->
                    o != a && o != b && (end + 1 until first).any { k ->
                        val box = out[o][k]
                        box != null && unit(box, k).let { d ->
                            val f = (k - from).toFloat() / (to - from)
                            hypot(d[0] - (la[0] + (fb[0] - la[0]) * f), d[1] - (la[1] + (fb[1] - la[1]) * f)) < size * DetectConst.TRACK_BRIDGE_NEAR
                        }
                    }
                }
                if (explained) continue
                val sizes = dist / max(size, 1e-6f)
                val grow = min(DetectConst.TRACK_BRIDGE_GROW_MAX, DetectConst.TRACK_BRIDGE_GROW_DIST * sizes + DetectConst.TRACK_BRIDGE_GROW_PER_S * gapS)
                found.add(Pair2(a, b, sizes + DetectConst.TRACK_BRIDGE_GAP_COST * gapS, grow, from, to, la, fb))
            }
        }
        // How many cheaper candidates an end (and a start) has: the likely ones are its few cheapest, for both.
        val tried = HashMap<Int, Int>()
        val starts = HashMap<Int, Int>()
        for (x in found.sortedBy { it.cost }) {
            val rankA = tried[x.a] ?: 0
            val rankB = starts[x.b] ?: 0
            tried[x.a] = rankA + 1
            starts[x.b] = rankB + 1
            if (rankA >= DetectConst.TRACK_BRIDGE_TRIES || rankB >= DetectConst.TRACK_BRIDGE_TRIES) continue
            if (x.to - x.from < 2) continue
            val run = TreeMap<Int, Box>()
            for (i in x.from + 1 until x.to) {
                val f = (i - x.from).toFloat() / (x.to - x.from)
                val k = 1 + x.grow * min(1f, min(i - x.from, x.to - i) / (DetectConst.TRACK_BRIDGE_RAMP_S * fps))
                fun v(c: Int) = x.la[c] + (x.fb[c] - x.la[c]) * f
                run[i] = Box(v(0) + ox(i), (v(1) + oy(i)) / aspect, v(2) * k, v(3) * k / aspect)
            }
            // To both: the stretch stays covered while either of the two is on.
            guesses[x.a].add(run)
            guesses[x.b].add(TreeMap(run))
        }
    }
}
