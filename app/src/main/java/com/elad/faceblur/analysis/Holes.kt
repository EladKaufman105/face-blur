package com.elad.faceblur.analysis

import com.elad.faceblur.gen.DetectConst
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** One blur as [suspectedHoles] reads it: a box for every frame from [first] on. [guess]: its guessed boxes (see [HoleCover]), run by run. */
class HoleTrack(val first: Int, val boxes: List<Box>, val manual: Boolean = false, val guess: List<HoleTrack> = emptyList())

/**
 * Suspected holes: places where a face may have gone unblurred, told to the person after the detection. A face track stops inside
 * the picture and a like face starts near there a little later, in the same shot, with nothing covering the way between; or a stretch
 * is covered only by guessed boxes for long. The first frame of each, ascending. A blur by hand covers, but never starts or ends a
 * hole. [tracks]: the blurs that are on. [cuts]: first frames of the shots (the hard cuts only). [aspect]: height / width. As the web
 * app's lib/holes.ts; both read shared/vectors/tracker/holes.json.
 */
fun suspectedHoles(tracks: List<HoleTrack>, cuts: IntArray, fps: Float, aspect: Float): List<Int> {
    // Width units (x and w by the width, y and h scaled by the aspect), so both axes share the unit.
    fun inside(b: Box): Boolean {
        val e = DetectConst.TRACK_BRIDGE_EDGE
        val y = b.cy * aspect
        val h = b.h * aspect
        return b.cx - b.w / 2 >= e && b.cx + b.w / 2 <= 1 - e && y - h / 2 >= e && y + h / 2 <= aspect - e
    }
    /** Whether a blur's own box (or, with [guessed], a guessed one too) is on frame [f] within [reach] of ([x], [y]). */
    fun near(o: HoleTrack, f: Int, x: Float, y: Float, reach: Float, guessed: Boolean): Boolean {
        fun on(r: HoleTrack) = r.boxes.getOrNull(f - r.first)?.let { hypot(it.cx - x, it.cy * aspect - y) < reach } == true
        return on(o) || (guessed && o.guess.any { on(it) })
    }
    val long = tracks.filter { !it.manual && it.boxes.size >= DetectConst.HOLE_MIN_TRACK_S * fps }
    val found = ArrayList<Int>()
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
            // Covered on the way for half of the time or more: another blur (or a face), or guessed boxes.
            var on = 0
            for (f in end + 1 until b.first) {
                val u = (f - end).toFloat() / (gap + 1)
                val x = la.cx + (fb.cx - la.cx) * u
                val y = (la.cy + (fb.cy - la.cy) * u) * aspect
                if (tracks.any { o -> (o !== a && o !== b && near(o, f, x, y, size, true)) || o.guess.any { near(it, f, x, y, size, false) } }) on++
            }
            on * 2 < gap
        }
        if (back) found.add(end + 1)
    }
    // Long stretches that only guessed boxes cover.
    for (t in tracks) for (g in t.guess) {
        var from = -1
        for (k in 0..g.boxes.size) {
            val f = g.first + k
            val d = g.boxes.getOrNull(k)
            val bare = d != null && tracks.none { near(it, f, d.cx, d.cy * aspect, max(d.w, d.h * aspect), false) }
            if (bare && from < 0) from = f
            if (!bare && from >= 0) {
                if (f - from >= DetectConst.HOLE_GUESS_S * fps) found.add(from)
                from = -1
            }
        }
    }
    found.sort()
    return found.filterIndexed { i, f -> i == 0 || f - found[i - 1] > DetectConst.HOLE_MERGE_S * fps }
}

/*
 * The places the person has been to, or closed the notice on. A place is its first frame, give or take HOLE_MERGE_S: a fix or an
 * undo moves places about, so they are never counted by their number.
 */
private fun samePlace(a: Int, b: Int, fps: Float) = abs(a - b) <= DetectConst.HOLE_MERGE_S * fps

/** The [places] not seen yet. */
fun unseenHoles(places: List<Int>, seen: List<Int>, fps: Float): List<Int> = places.filter { p -> seen.none { samePlace(p, it, fps) } }

/** [seen] without the places that are no more: one that comes back (an undo, a blur deleted) is said again. */
fun holesStillThere(seen: List<Int>, places: List<Int>, fps: Float): List<Int> = seen.filter { s -> places.any { samePlace(s, it, fps) } }

/** The place to go to next: the first of [open] after [last] (the one gone to before), else the first. */
fun nextHolePlace(open: List<Int>, last: Int): Int? = open.firstOrNull { it > last } ?: open.firstOrNull()
