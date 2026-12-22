package com.elad.faceblur.analysis

import com.elad.faceblur.gen.DetectConst
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A tile: its top left and size in the frame (px). [w] and [h] are multiples of 32 (the model's); a tile at an edge may reach past the frame (its canvas is black there). */
data class Tile(val x: Int, val y: Int, val w: Int, val h: Int)

/**
 * Extended detection's tiled fine pass, the plain parts (no Android, no OpenCV: tested on the JVM).
 *
 * Small, distant faces (15 to 30 px in a 1080 px wide frame) are lost when the frame is shrunk to the fine
 * pass's side (960 px on the CPU, 1280 on the GPU): a 24 px face of a 1080 x 1920 frame is 12 px at half
 * size, under RetinaFace's smallest anchor (16 px). The tiles are cut from the frame at its own size (never
 * shrunk), each at most [DetectConst.TILE_SIDE] (YuNet's input side: both detectors see every face at the
 * frame's own scale), with some overlap so that a face on a seam is whole in one of them. The tiles' faces
 * are only ever extra detections ([extras]): never a change to a default box. The same rules as the web's
 * `lib/tiles.ts` (the values are in `shared/detect/detect.json`).
 */
object Tiles {
    /** The overlap as the double the web computes with (0.15f as a double is 0.15000000596...). */
    private val OVERLAP: Double = DetectConst.TILE_OVERLAP.toString().toDouble()

    private fun up32(v: Int): Int = ceil(v / 32.0).toInt() * 32

    /** One axis [len] px long in tiles of at most [side] px: (from, size); one tile if the axis already fits. */
    private fun axis(len: Int, side: Int, overlap: Double): List<Pair<Int, Int>> {
        if (len <= side) return listOf(0 to len)
        var n = 2
        while (true) {
            val size = ceil(len / (n - (n - 1) * overlap)).toInt()
            if (up32(size) <= side || n >= 16) {
                val t = min(size, len)
                return List(n) { i -> Math.round(i.toDouble() * (len - t) / (n - 1)).toInt() to t }
            }
            n++
        }
    }

    /**
     * The tiles of a [w] x [h] frame for a fine pass of [fine] px, or none when the frame fits the fine pass
     * (it is run at its own size already: tiles would add nothing). Row by row.
     */
    fun plan(w: Int, h: Int, fine: Int, side: Int = DetectConst.TILE_SIDE, overlap: Double = OVERLAP): List<Tile> {
        if (max(w, h) <= fine * 1.05) return emptyList()
        val xs = axis(w, side, overlap)
        val ys = axis(h, side, overlap)
        val out = ArrayList<Tile>(xs.size * ys.size)
        for ((y, th) in ys) for ((x, tw) in xs) out += Tile(x, y, up32(tw), up32(th))
        return out
    }

    /** Whether a tile's luma [lo]..[hi] (0 to 255) says the tile is flat (over all its pixels): letterbox bars, padding, a plain wall. */
    fun isFlat(lo: Double, hi: Double): Boolean = hi - lo < DetectConst.FLAT_RANGE

    /**
     * A tile's faces ([dets], fractions of the tile's canvas) as fractions of the frame ([fw] x [fh] px). A box
     * that touches a seam (a tile side that isn't the frame's edge) is half a face, or a face the next tile
     * has whole: dropped. [realW] x [realH] is the tile's own size (the canvas may be bigger).
     */
    fun map(dets: List<Det>, t: Tile, realW: Int, realH: Int, fw: Int, fh: Int): List<Det> {
        val m = 3f // px
        val out = ArrayList<Det>(dets.size)
        for (d in dets) {
            val b = d.box
            val x0 = (b.cx - b.w / 2) * t.w
            val x1 = (b.cx + b.w / 2) * t.w
            val y0 = (b.cy - b.h / 2) * t.h
            val y1 = (b.cy + b.h / 2) * t.h
            val seam = (t.x > 0 && x0 < m) || (t.x + realW < fw && x1 > realW - m) ||
                (t.y > 0 && y0 < m) || (t.y + realH < fh && y1 > realH - m)
            if (seam) continue
            out += Det(
                Box((t.x + b.cx * t.w) / fw, (t.y + b.cy * t.h) / fh, b.w * t.w / fw, b.h * t.h / fh),
                d.score,
                d.verify,
            )
        }
        return out
    }

    /**
     * The tiles' faces [found] that are extra: from [cut] up, and not a face the default detection ([kept]) or
     * an earlier extra ([seen]) has that is as sure of it: an overlapping face (IoU over [same]) of a lower
     * score doesn't hide a tile's stronger one (a weak 12 px detection from the shrunk frame must not keep out
     * the same face found at its own size), which is added as an extra beside it. Tiles only add: [kept] and
     * [seen] are not changed, and no [Det] of them is touched.
     */
    fun extras(kept: List<Det>, seen: List<Det>, found: List<Det>, cut: Float, same: Float = DetectConst.SAME_FACE_IOU): List<Det> {
        val out = ArrayList<Det>()
        for (d in found.sortedByDescending { it.score }) {
            if (d.score < cut) continue
            if (kept.any { it.score >= d.score && Geometry.iou(it.box, d.box) > same }) continue
            if (seen.any { it.score >= d.score && Geometry.iou(it.box, d.box) > same }) continue
            if (out.any { Geometry.iou(it.box, d.box) > same }) continue
            out += d
        }
        return out
    }

    /** The extras that get the crop re-check: the likeliest [DetectConst.MAX_TILE_CHECKS]. */
    fun checks(extra: List<Det>): List<Det> = extra.sortedByDescending { it.score }.take(DetectConst.MAX_TILE_CHECKS)

    /** The frame's size the tiles are cut from: [w] x [h] at its own size, [DetectConst.TILE_DECODE_SIDE] on the long side at most. */
    fun nativeSize(w: Int, h: Int): Pair<Int, Int> {
        val s = min(1f, DetectConst.TILE_DECODE_SIDE.toFloat() / max(w, h))
        return max(16, (w * s).roundToInt()) to max(16, (h * s).roundToInt())
    }
}
