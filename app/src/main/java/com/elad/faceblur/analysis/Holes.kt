package com.elad.faceblur.analysis

import com.elad.faceblur.gen.DetectConst
import kotlin.math.hypot
import kotlin.math.max

/** One blur as [suspectedHoles] reads it: a box for every frame from [first] on. */
class HoleTrack(val first: Int, val boxes: List<Box>, val manual: Boolean = false)

/**
 * Suspected holes: places where a face may have gone unblurred, told to the person after the detection. A face track stops inside
 * the picture and a like face starts near there a little later, in the same shot, with nothing covering the way between. The first
 * unblurred frame of each, ascending. A blur by hand covers, but never starts or ends a hole. [cuts]: first frames of the shots.
 * [aspect]: height / width. As the web app's lib/holes.ts; both read shared/vectors/tracker/holes.json.
 */
fun suspectedHoles(tracks: List<HoleTrack>, cuts: IntArray, fps: Float, aspect: Float): List<Int> {
    // Width units (x and w by the width, y and h scaled by the aspect), so both axes share the unit.
    fun inside(b: Box): Boolean {
        val e = DetectConst.TRACK_BRIDGE_EDGE
        val y = b.cy * aspect
        val h = b.h * aspect
        return b.cx - b.w / 2 >= e && b.cx + b.w / 2 <= 1 - e && y - h / 2 >= e && y + h / 2 <= aspect - e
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
            if (!inside(fb) || r <= 1 / DetectConst.HOLE_SIZE_RATIO || r >= DetectConst.HOLE_SIZE_RATIO) return@any false
            if (max(la.w, fb.w) < DetectConst.HOLE_MIN_SIZE * max(1f, aspect)) return@any false
            if (hypot(la.cx - fb.cx, (la.cy - fb.cy) * aspect) > size * DetectConst.HOLE_DIST) return@any false
            // Another blur on the way for half of the time or more: the face is covered (or was another one).
            tracks.none { o ->
                if (o === a || o === b) return@none false
                var on = 0
                for (f in end + 1 until b.first) {
                    val d = o.boxes.getOrNull(f - o.first) ?: continue
                    val u = (f - end).toFloat() / (gap + 1)
                    if (hypot(d.cx - (la.cx + (fb.cx - la.cx) * u), (d.cy - (la.cy + (fb.cy - la.cy) * u)) * aspect) < size) on++
                }
                on * 2 >= gap
            }
        }
        if (back) found.add(end + 1)
    }
    found.sort()
    return found.filterIndexed { i, f -> i == 0 || f - found[i - 1] > DetectConst.HOLE_MERGE_S * fps }
}
