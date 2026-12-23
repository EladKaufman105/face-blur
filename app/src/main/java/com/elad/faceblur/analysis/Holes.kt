package com.elad.faceblur.analysis

import com.elad.faceblur.gen.DetectConst
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max

/**
 * One blur as [suspectedHoles] reads it: a box for every frame from [first] on. [guess]: its guessed boxes (see [HoleCover]), run by
 * run, those it draws. [scale]: the blur's own size, on top of its boxes.
 */
class HoleTrack(val first: Int, val boxes: List<Box>, val manual: Boolean = false, val guess: List<HoleTrack> = emptyList(), val scale: Float = 1f)

/**
 * One suspected hole: its first frame, the face's place then (width units: x and w by the width, y and size by the aspect too) and
 * [key], which names this hole alone (its first frame and spot): what has been seen is kept by it.
 */
data class Hole(val frame: Int, val x: Float, val y: Float, val size: Float, val key: Int)

/** Holes told as one place: a frame to go to, and the keys that go with it (see [holePlaces] and [unseenHoles]). */
data class Place(val frame: Int, val keys: List<Int>)

/** The points of a box that are looked at, as fractions of its size from its centre. */
private val POINTS = floatArrayOf(-0.4f, -0.2f, 0f, 0.2f, 0.4f)

/**
 * Suspected holes: places where a face may have gone unblurred, told to the person after the detection. A face track stops inside
 * the picture and a like face starts near there a little later, in the same shot, with the way between not covered; or a stretch
 * is covered only by guessed boxes for long. In time order, each its own. A blur by hand covers, but never starts or ends a hole.
 * [tracks]: the blurs that are on. [cuts]: first frames of the shots (the hard cuts only). [aspect]: height / width. [padding]: the
 * area the blur is drawn over, around its box (the look's). As the web app's lib/holes.ts; both read
 * shared/vectors/tracker/holes.json.
 */
fun suspectedHoles(tracks: List<HoleTrack>, cuts: IntArray, fps: Float, aspect: Float, padding: Float = 1.6f): List<Hole> {
    // Width units (x and w by the width, y and h scaled by the aspect), so both axes share the unit.
    fun inside(b: Box): Boolean {
        val e = DetectConst.TRACK_BRIDGE_EDGE
        val y = b.cy * aspect
        val h = b.h * aspect
        return b.cx - b.w / 2 >= e && b.cx + b.w / 2 <= 1 - e && y - h / 2 >= e && y + h / 2 <= aspect - e
    }
    /**
     * Whether what is drawn on frame [f] covers most of the box [e]: the blurs' own ellipses (as the renderer draws them) and, with
     * [guessed], their guessed boxes' too.
     */
    fun covered(f: Int, e: Box, guessed: Boolean): Boolean {
        val ex = e.cx
        val ey = e.cy * aspect
        val eh = e.h * aspect
        val drawn = ArrayList<FloatArray>()
        for (o in tracks) {
            val s = padding * o.scale
            fun add(r: HoleTrack) {
                val d = r.boxes.getOrNull(f - r.first) ?: return
                val h = d.h * aspect
                val cy = d.cy * aspect - 0.06f * h
                val rx = d.w / 2 * s
                val ry = h / 2 * s * 1.18f
                if (abs(d.cx - ex) < rx + e.w / 2 && abs(cy - ey) < ry + eh / 2) drawn.add(floatArrayOf(d.cx, cy, rx, ry))
            }
            add(o)
            if (guessed) o.guess.forEach { add(it) }
        }
        var on = 0
        for (u in POINTS) {
            for (v in POINTS) {
                val x = ex + u * e.w
                val y = ey + v * eh
                if (drawn.any { (cx, cy, rx, ry) -> ((x - cx) / rx) * ((x - cx) / rx) + ((y - cy) / ry) * ((y - cy) / ry) <= 1 }) on++
            }
        }
        return on >= DetectConst.HOLE_COVERED * POINTS.size * POINTS.size
    }
    val found = ArrayList<Hole>()
    fun add(frame: Int, b: Box) {
        fun spot(v: Float) = floor(v.coerceIn(0f, 1f) * 63.999f).toInt()
        val key = frame * 4096 + spot(b.cx) * 64 + spot(b.cy)
        if (found.none { it.key == key }) found.add(Hole(frame, b.cx, b.cy * aspect, max(b.w, b.h * aspect), key))
    }
    val long = tracks.filter { !it.manual && it.boxes.size >= DetectConst.HOLE_MIN_TRACK_S * fps }
    for (a in long) {
        val end = a.first + a.boxes.size - 1
        val la = a.boxes.last()
        if (!inside(la)) continue
        val size = max(la.w, la.h * aspect)
        val back = long.any { b ->
            val gap = b.first - end - 1
            if (b === a || gap < DetectConst.HOLE_MIN_GAP_S * fps || gap > DetectConst.HOLE_MAX_GAP_S * fps) return@any false
            if (cuts.any { it > end && it <= b.first }) return@any false
            val fb = b.boxes.first()
            val r = fb.w / la.w
            // A face followed for long is one, however small: half the size is enough.
            val least = (if (max(a.boxes.size, b.boxes.size) >= DetectConst.HOLE_LONG_TRACK_S * fps) DetectConst.HOLE_MIN_SIZE / 2 else DetectConst.HOLE_MIN_SIZE) * max(1f, aspect)
            if (!inside(fb) || r <= 1 / DetectConst.HOLE_SIZE_RATIO || r >= DetectConst.HOLE_SIZE_RATIO || max(la.w, fb.w) < least) return@any false
            if (hypot(la.cx - fb.cx, (la.cy - fb.cy) * aspect) > size * DetectConst.HOLE_DIST) return@any false
            // Covered on the way for half of the time or more: where the face is expected, by other blurs or guessed boxes.
            var on = 0
            for (f in end + 1 until b.first) {
                val u = (f - end).toFloat() / (gap + 1)
                fun at(p: Float, q: Float) = p + (q - p) * u
                if (covered(f, Box(at(la.cx, fb.cx), at(la.cy, fb.cy), at(la.w, fb.w), at(la.h, fb.h)), true)) on++
            }
            on * 2 < gap
        }
        if (back) add(end + 1, la)
    }
    // Long stretches that only guessed boxes cover.
    for (t in tracks) for (g in t.guess) {
        var from = -1
        for (k in 0..g.boxes.size) {
            val f = g.first + k
            val d = g.boxes.getOrNull(k)
            val bare = d != null && !covered(f, d, false)
            if (bare && from < 0) from = f
            if (!bare && from >= 0) {
                if (f - from >= DetectConst.HOLE_GUESS_S * fps) add(from, g.boxes[from - g.first])
                from = -1
            }
        }
    }
    return found.sortedWith(compareBy({ it.frame }, { it.key }))
}

/**
 * [holes] (in time order) grouped into places: a hole joins a place when it starts almost together with the place's first hole, or
 * soon after it at the same spot. Measured from the first one only, so holes never chain into one place.
 */
private fun grouped(holes: List<Hole>, fps: Float): List<List<Hole>> {
    val out = ArrayList<ArrayList<Hole>>()
    for (h in holes) {
        val p = out.firstOrNull { p ->
            val first = p[0]
            val after = h.frame - first.frame
            after <= DetectConst.HOLE_TOGETHER_S * fps ||
                (after <= DetectConst.HOLE_MERGE_S * fps && hypot(h.x - first.x, h.y - first.y) < DetectConst.HOLE_SAME_SPOT * max(h.size, first.size))
        }
        if (p != null) p.add(h) else out.add(arrayListOf(h))
    }
    return out
}

/** The places of [holes]: each one's first frame and every hole in it. */
fun holePlaces(holes: List<Hole>, fps: Float): List<Place> = grouped(holes, fps).map { p -> Place(p[0].frame, p.map { it.key }) }

/*
 * What has been seen. One "check" goes to the first frame of a place where a hole is not seen yet, and marks only the holes that
 * start on that very frame: a place whose holes start at several frames takes several taps. What one tap marked is one group of
 * keys (closing the notice makes each hole there is a group of its own), and a group lasts while all its holes do: when one of
 * them is fixed, the others are said again.
 */

/**
 * The places with a hole not seen yet, in time order; each with where "check" goes now and the holes it marks there. As many as
 * [holePlaces] at most: marking a hole never splits a place.
 */
fun unseenHoles(holes: List<Hole>, seen: List<List<Int>>, fps: Float): List<Place> {
    val known = seen.flatten().toHashSet()
    return grouped(holes, fps).mapNotNull { p ->
        val open = p.filter { it.key !in known }
        open.firstOrNull()?.let { first -> Place(first.frame, open.filter { it.frame == first.frame }.map { it.key }) }
    }.sortedBy { it.frame }
}

/** [seen] without the groups of which a hole is no more. */
fun holesStillThere(seen: List<List<Int>>, holes: List<Hole>): List<List<Int>> {
    val there = holes.mapTo(HashSet()) { it.key }
    return seen.filter { g -> g.all { it in there } }
}

/** The place to go to next: the first of [open] after the frame [last] (the one gone to before), else the first. */
fun nextHolePlace(open: List<Place>, last: Int): Place? = open.firstOrNull { it.frame > last } ?: open.firstOrNull()
