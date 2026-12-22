package com.elad.faceblur.analysis

import com.elad.faceblur.gen.DetectConst
import com.elad.faceblur.track.FaceShape
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A circle to blur: center as fractions of the upright frame's WIDTH (both axes), radius too, before the person's padding. */
class CoverCircle(val x: Float, val y: Float, val r: Float)

/**
 * The faces found so far by a first detection that is still running, for the preview that plays meanwhile (the app's twin of
 * the web's lib/partial.ts). One rule: a frame is shown only with AT LEAST the blur the finished detection will give it.
 *
 *  1. The finished blurs come from detections joined by [OfflineTracker]: held at a track's ends, interpolated between two of
 *     them at most a link gap apart (in camera-stabilized coordinates, no cut between), then smoothed. So the cover of a frame
 *     is: every detection of any score within the hold, and for EVERY pair of detections before and after it within the link
 *     gap, the circle between them, whatever their distance, speed or size. Each circle is big ([GROW]) and grows by the
 *     camera's motion around the frame (what the smoothing can move a box by).
 *  2. Only frames older than the open tail ([tailFrames]) are given: a detection not in yet can still change a later one.
 *  3. A frame is as old as the oldest detection still on its way (the workers answer in any order).
 *  4. Anything else (ahead of the search, an unknown time) is null: the caller covers the whole frame.
 *
 * Fed by [FaceAnalyzer] on its threads, [advance]d by the editor a few times a second, read by the preview on its GL thread.
 */
class SearchFeed(
    /** The video's frame rate as the finished detection will measure it: the median of the container's frame gaps. */
    fps: Float,
    /** The lowest score of any detection the result can use. */
    private val floor: Float,
) {
    private val rate = fps.coerceIn(5f, 240f) * MARGIN_FPS
    private val gap = max(
        max((DetectConst.TRACK_LINK_GAP_S * rate).toInt(), (DetectConst.TRACK_MAX_GAP_S * rate).roundToInt()),
        (DetectConst.TRACK_ABSORB_GAP_S * rate).toInt(),
    ) + 1
    /** A track's ends are held, then fade out ([com.elad.faceblur.track.FaceTimeline]). */
    private val hold = ((DetectConst.TRACK_EXTEND_S + FADE_S) * rate).roundToInt() + 3
    private val posReach = ceil(3 * DetectConst.TRACK_SIGMA_POS_S * rate + 0.5f).toInt() + 1
    /** How far behind the newest detection a frame can still change (the web's openTailFrames). */
    val tailFrames: Int = gap + ceil(max(2 * DetectConst.TRACK_SIGMA_SIZE_S, 2 * DetectConst.TRACK_SIGMA_POS_S) * rate + 0.5f).toInt() + 2

    /** A detection ready for the cover: shifted to the forehead as the blur is, y in width units, camera offset taken out. */
    private class P(val x: Float, val y: Float, val r: Float)

    /** For tests: each frame takes this much longer, as on a slow phone. */
    @Volatile var slowMs = 0L

    private var times = LongArray(1024)
    private var offX = FloatArray(1024)
    private var offY = FloatArray(1024)
    private var shot = IntArray(1024)
    private var n = 0
    private var aspect = 0f
    private var uprightW = 0
    private var uprightH = 0
    private var rotation = 0
    private val pts = HashMap<Int, List<P>>()
    private val raw = HashMap<Int, List<Det>>()
    private val pending = java.util.TreeSet<Int>()
    /** How many frames, from the first, are final: what was found near them can't change any more. */
    private var finals = 0
    /**
     * The circles of the final frames asked for lately (frame k's: x, y as width units with the camera in, r; 3 floats each). Made
     * when asked: kept for every frame of a long video they would take far too much memory.
     */
    private val made = object : LinkedHashMap<Int, FloatArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, FloatArray>) = size > KEPT_COVERS
    }
    private var generation = 0

    /** The turn given to [size]. */
    val turn: Int @Synchronized get() = rotation

    /** Frames handed in so far. */
    val frameCount: Int @Synchronized get() = n

    /** The pass starts over (another decoding attempt): nothing found before counts. */
    @Synchronized
    fun reset() {
        generation++
        n = 0
        aspect = 0f
        pts.clear()
        raw.clear()
        pending.clear()
        finals = 0
        made.clear()
    }

    /** The upright size of the frames detections are fractions of, and the turn that made them upright. */
    @Synchronized
    fun size(w: Int, h: Int, turn: Int) {
        if (w <= 0 || h <= 0) return
        uprightW = w
        uprightH = h
        rotation = turn
        aspect = h.toFloat() / w
    }

    /** The next frame: its time, the camera's motion since the one before (fractions of width and height), and whether a new shot starts. */
    @Synchronized
    fun frame(timeUs: Long, dx: Float, dy: Float, cut: Boolean) {
        if (n == times.size) {
            times = times.copyOf(2 * n)
            offX = offX.copyOf(2 * n)
            offY = offY.copyOf(2 * n)
            shot = shot.copyOf(2 * n)
        }
        val fresh = n == 0 || cut
        times[n] = timeUs
        offX[n] = if (fresh) 0f else offX[n - 1] + dx
        offY[n] = if (fresh) 0f else offY[n - 1] + dy
        shot[n] = if (fresh) n else shot[n - 1]
        n++
    }

    /** A detection of frame [idx] is on its way: nothing from it on is final until [found]. */
    @Synchronized
    fun expect(idx: Int) {
        pending.add(idx)
    }

    @Synchronized
    fun found(idx: Int, dets: List<Det>, extras: List<Det> = emptyList()) {
        pending.remove(idx)
        val all = (dets + extras).filter { it.score >= floor }
        if (all.isNotEmpty()) raw[idx] = (raw[idx] ?: emptyList()) + all
    }

    /** Frame [idx]'s detections in cover coordinates (made once its offsets are known; [aspect] too). */
    private fun at(idx: Int): List<P> {
        pts[idx]?.let { return it }
        val d = raw[idx] ?: return emptyList()
        val out = d.map {
            val b = it.box
            P(b.cx - offX[idx], (b.cy - 0.06f * b.h - offY[idx]) * aspect, max(b.w, b.h * aspect * 1.18f) / 2)
        }
        pts[idx] = out
        return out
    }

    /** Takes in the frames that became final; true when there are new ones. Cheap: the covers are made as they are asked for. */
    @Synchronized
    fun advance(): Boolean {
        if (aspect <= 0f) return false
        val last = (pending.firstOrNull() ?: n) - 1 - tailFrames
        if (last < finals) return false
        finals = last + 1
        return true
    }

    /** The cover of final frame [f] (the same whenever it is made: all it is made from is in). */
    private fun coverOf(f: Int): FloatArray = made[f] ?: make(f).also { made[f] = it }

    /** A place detections keep to: its first one, how far the others are from it, their size and frames. */
    private class Spot(val x: Float, val y: Float, var err: Float, var r: Float, var first: Int, var last: Int)

    private fun gather(into: ArrayList<Spot>, idx: Int) {
        for (p in at(idx)) {
            val s = into.firstOrNull { hypot(p.x - it.x, p.y - it.y) < NEAR * it.r && max(p.r, it.r) / max(1e-6f, min(p.r, it.r)) < 1.15f }
            if (s == null) {
                into.add(Spot(p.x, p.y, 0f, p.r, idx, idx))
            } else {
                s.err = max(s.err, hypot(p.x - s.x, p.y - s.y))
                s.r = max(s.r, p.r)
                s.first = min(s.first, idx)
                s.last = max(s.last, idx)
            }
        }
    }

    /** The cover of frame [f]: needs every detection up to f + [gap], and the camera's motion up to f + [posReach]. */
    private fun make(f: Int): FloatArray {
        val s = shot[f]
        val from = max(s, f - gap)
        var to = f
        while (to + 1 < n && to + 1 <= f + gap && shot[to + 1] == s) to++
        val out = ArrayList<CoverCircle>()
        // Detections close enough in time to hold their place.
        val held = ArrayList<Spot>()
        for (j in max(s, f - hold)..min(to, f + hold)) gather(held, j)
        for (p in held) out.add(CoverCircle(p.x, p.y, p.r * GROW + p.err))
        val a = ArrayList<Spot>()
        val b = ArrayList<Spot>()
        for (j in from..f) gather(a, j)
        for (j in f + 1..to) gather(b, j)
        if (a.size.toLong() * b.size > MAX_PAIRS) {
            // A crowd: one circle around all of them.
            out.add((a + b).map { CoverCircle(it.x, it.y, it.r * GROW + it.err) }.reduce { x, y -> join(x, y) })
        } else {
            for (p in a) {
                for (q in b) {
                    if (q.first - p.last > gap) continue
                    // The part of the way from p to q this frame can be at, over all their frames.
                    val hi = ((f - p.first).toFloat() / max(1, q.first - p.first)).coerceIn(0f, 1f)
                    val lo = ((f - p.last).toFloat() / max(1, q.last - p.last)).coerceIn(0f, hi)
                    val dx = q.x - p.x
                    val dy = q.y - p.y
                    val r = max(p.r, q.r) * GROW + max(p.err, q.err)
                    val length = hypot(dx, dy) * (hi - lo)
                    var steps = max(1, ceil(length / max(1e-6f, max(p.r, q.r))).toInt())
                    if (steps > MAX_STEPS) steps = 1
                    val half = length / (2 * steps)
                    for (k in 0 until steps) {
                        val t = lo + (hi - lo) * (k + 0.5f) / steps
                        out.add(CoverCircle(p.x + dx * t, p.y + dy * t, r + half))
                    }
                }
            }
        }
        // The camera's motion around this frame: the smoothing averages boxes of frames it had moved.
        var mx = 0f
        var my = 0f
        var j = max(s, f - posReach)
        while (j <= min(n - 1, f + posReach) && shot[j] == s) {
            mx = max(mx, abs(offX[j] - offX[f]))
            my = max(my, abs(offY[j] - offY[f]))
            j++
        }
        val shake = hypot(mx, my * aspect)
        // The biggest first; one inside a kept one is not needed.
        out.sortByDescending { it.r }
        val kept = ArrayList<CoverCircle>()
        for (c in out) if (kept.none { hypot(c.x - it.x, c.y - it.y) + c.r <= it.r }) kept.add(c)
        val flat = FloatArray(kept.size * 3)
        kept.forEachIndexed { i, c ->
            flat[3 * i] = c.x + offX[f]
            flat[3 * i + 1] = c.y + offY[f] * aspect
            flat[3 * i + 2] = c.r + shake
        }
        return flat
    }

    /** The first frame's time on the analyzer's clock (the player's own: both are Media3's); null before any frame. */
    val firstUs: Long? @Synchronized get() = if (n == 0) null else times[0]

    /** The newest time (µs from the first frame) whose frames are final; MIN_VALUE: none yet. */
    val untilUs: Long @Synchronized get() = if (finals < 2) Long.MIN_VALUE else times[finals - 2] - times[0]

    /**
     * The shapes to blur, in the video pipeline's own orientation, on the frame [relUs] µs after the first one, grown by the
     * person's [padding]; null when that frame is not final: cover all of it.
     */
    @Synchronized
    fun shapes(relUs: Long, padding: Float): List<FaceShape>? = if (n == 0) null else shapesAt(longArrayOf(times[0] + relUs), padding)

    /**
     * As [shapes], for a frame that may be any of the times [atUs] (µs on the analyzer's clock; one before the first frame is the
     * first): null unless every one of them is final, else what covers all of them, the biggest circle last.
     */
    @Synchronized
    fun shapesAt(atUs: LongArray, padding: Float): List<FaceShape>? {
        if (finals < 2 || atUs.isEmpty()) return null
        val frameUs = if (n > 1) (times[n - 1] - times[0]) / (n - 1) else 33_333L
        val frames = java.util.TreeSet<Int>()
        for (at in atUs) {
            if (at > times[finals - 2] + SLACK_US) return null
            val target = max(times[0], at)
            var lo = 0
            var hi = n - 1
            while (hi - lo > 1) {
                val m = (lo + hi) ushr 1
                if (times[m] <= target) lo = m else hi = m
            }
            val i = if (abs(times[hi] - target) < abs(times[lo] - target)) hi else lo
            // No analyzed frame near this time, or one that is not final yet.
            if (abs(times[i] - target) > 2 * frameUs + SLACK_US || i + 1 >= finals) return null
            // The frames around it too: a time between two, or rounded, is covered for both.
            for (k in max(0, i - 1)..i + 1) frames.add(k)
        }
        val circles = ArrayList<CoverCircle>()
        for (k in frames) {
            val c = coverOf(k)
            for (j in 0 until c.size / 3) circles.add(CoverCircle(c[3 * j], c[3 * j + 1], c[3 * j + 2] * padding))
        }
        val pipelineW = if (rotation == 90 || rotation == 270) uprightH else uprightW
        return merge(circles, MAX_SHAPES).map {
            val u = it.x
            val v = it.y / aspect
            val (px, py) = when (rotation) {
                90 -> v to (1f - u)
                180 -> (1f - u) to (1f - v)
                270 -> (1f - v) to u
                else -> u to v
            }
            val r = it.r * uprightW / pipelineW
            FaceShape(px, py, r, r, 0f, 1f, hard = true)
        }
    }

    companion object {
        /** How much bigger than the face a covering circle is. */
        const val GROW = 2.0f
        private const val MARGIN_FPS = 1.15f
        private const val FADE_S = 0.15f
        private const val NEAR = 0.3f
        private const val MAX_PAIRS = 400L
        private const val MAX_STEPS = 8
        private const val KEPT_COVERS = 128
        private const val SLACK_US = 2_000L
        /** The most circles drawn on a frame (one pass of the blur effect, with room for blurs placed by hand). */
        const val MAX_SHAPES = 14

        /** A circle within this much of a kept one's size is taken into it. */
        private const val NEARLY = 1.2f

        /** The smallest circle that holds both. */
        private fun join(a: CoverCircle, b: CoverCircle): CoverCircle {
            val d = hypot(b.x - a.x, b.y - a.y)
            if (d + b.r <= a.r) return a
            if (d + a.r <= b.r) return b
            val r = (d + a.r + b.r) / 2
            val t = (r - a.r) / d
            return CoverCircle(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, r)
        }

        /**
         * At most [max] circles that hold every circle of [list] (they are drawn with no soft rim, so nothing loses blur), the
         * biggest (strongest) last: it is drawn over the others.
         */
        fun merge(list: List<CoverCircle>, max: Int): List<CoverCircle> {
            // Nearly the same circles first, each against the size it started with (so one does not grow and grow).
            val seeds = ArrayList<CoverCircle>()
            val grown = ArrayList<CoverCircle>()
            for (c in list.sortedByDescending { it.r }) {
                val i = seeds.indices.firstOrNull { hypot(c.x - seeds[it].x, c.y - seeds[it].y) + c.r <= NEARLY * seeds[it].r }
                if (i == null) {
                    seeds.add(c)
                    grown.add(c)
                } else {
                    val k = seeds[i]
                    val need = hypot(c.x - k.x, c.y - k.y) + c.r
                    if (need > grown[i].r) grown[i] = CoverCircle(k.x, k.y, need)
                }
            }
            var out: MutableList<CoverCircle> = grown
            if (out.size > 4 * max) {
                // Many apart (a wide crowd): left to right in [max] runs of about the same count, each one circle.
                out.sortBy { it.x }
                val per = (out.size + max - 1) / max
                out = out.chunked(per).map { run -> run.reduce { a, b -> join(a, b) } }.toMutableList()
            }
            while (out.size > max) {
                var bi = 0
                var bj = 1
                var best = Float.MAX_VALUE
                for (i in out.indices) for (j in i + 1 until out.size) {
                    val grow = join(out[i], out[j]).r - max(out[i].r, out[j].r)
                    if (grow < best) { best = grow; bi = i; bj = j }
                }
                val joined = join(out[bi], out[bj])
                out.removeAt(bj)
                out[bi] = joined
            }
            out.sortBy { it.r }
            return out
        }
    }
}
