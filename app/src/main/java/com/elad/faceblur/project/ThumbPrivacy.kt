package com.elad.faceblur.project

import android.graphics.Bitmap
import com.elad.faceblur.edit.EditModel
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * What a project's picture may show in the list. A project with face blur (or with face blur asked
 * for and not finished) never shows an unblurred frame: the web's rule (`safeThumb`, lib/projects.ts).
 */

/**
 * The stamp a picture gets when it was drawn with the project's blurs over it, after the detection.
 * (1 was given by a rule that let a blur starting later vouch for the first frame: no longer trusted.)
 */
const val THUMB_STAMP = 2

/** Kept in place of a stamp: the file holds a coarse picture, or there is none. */
internal const val THUMB_COARSE = -1

/** How many of the video's first frames' blurs are covered on the picture, as extra cover around the first one. */
internal const val THUMB_FRAMES = 30

/** A blur that starts this soon after the picture's frame (time 0) still counts as covering it. */
private const val THUMB_LEAD_US = 150_000L

/** What a save does with thumb.jpg. */
enum class ThumbWrite {
    /** The frame with every blur on it: stamped. */
    COVERED,

    /** A picture too coarse to see a face in. */
    COARSE,

    /** The frame as it is: only without blurs and with no detection waiting. */
    REAL,

    /** No file. */
    NONE,

    /** The file as it is (no blurs, and no frame to draw). */
    KEEP,
}

/**
 * The picture file never holds a bare or partly covered frame once the project has a blur (on or
 * off) or a detection that has not finished. [complete]: see [ThumbCover]; null: no cover was made.
 */
fun thumbWrite(blurs: Int, pending: Boolean, hasFrame: Boolean, complete: Boolean?): ThumbWrite = when {
    pending -> if (hasFrame) ThumbWrite.COARSE else ThumbWrite.NONE
    blurs > 0 -> when {
        !hasFrame || complete == null -> ThumbWrite.NONE
        complete -> ThumbWrite.COVERED
        else -> ThumbWrite.COARSE
    }
    hasFrame && complete != null -> ThumbWrite.REAL
    else -> ThumbWrite.KEEP
}

enum class ThumbUse {
    /** The stored picture as it is. */
    PICTURE,

    /** The stored picture made so coarse that no face in it can be seen. */
    STAND_IN,

    /** No picture at all. */
    PLACEHOLDER,
}

fun thumbUse(blurs: Int, thumbStamp: Int, unfinished: Boolean): ThumbUse = when {
    unfinished -> ThumbUse.PLACEHOLDER
    blurs > 0 && thumbStamp != THUMB_STAMP -> ThumbUse.STAND_IN
    else -> ThumbUse.PICTURE
}

/** A blur on the picture: centre and radii, as parts of the upright frame's width and height. */
data class ThumbEllipse(val cx: Float, val cy: Float, val rx: Float, val ry: Float)

/**
 * The blurs to draw on the picture. [complete]: every blur that is turned on has a box on the
 * picture's own frame (or within [THUMB_LEAD_US] of it). Only such a picture may be stamped.
 */
class ThumbCover(val faces: List<ThumbEllipse>, val complete: Boolean)

/**
 * The blurs of the video's first frames. The picture is the frame at time 0, so it is not complete
 * when a blur that is on has no box there or right after (a face that comes in later, a trimmed
 * blur, one added by hand further on), or when the project has blurs and all are turned off. Boxes
 * later in the first [THUMB_FRAMES] frames are only extra cover.
 */
fun thumbCover(model: EditModel, padding: Float): ThumbCover {
    val on = model.tracks.filter { !it.off }
    val start = model.times.firstOrNull() ?: 0L
    val lead = (0 until model.frameCount).takeWhile { model.times[it] - start <= THUMB_LEAD_US }
    val complete = if (on.isEmpty()) model.tracks.isEmpty() else on.all { t -> lead.any { model.boxAt(t, it) != null } }
    val faces = (0 until THUMB_FRAMES).flatMap { model.shapesAt(it, padding) }.map { ThumbEllipse(it.cx, it.cy, it.rx, it.ry) }.distinct()
    return ThumbCover(faces, complete)
}

private const val CELLS = 4
private const val GROW = 1.15f
private const val STAND_IN_CELLS = 5
private const val STAND_IN_WIDTH = 96

/** The average color of the pixels of [src] in [x0, x1) x [y0, y1). */
private fun average(src: IntArray, w: Int, x0: Int, y0: Int, x1: Int, y1: Int): Int {
    var r = 0L
    var g = 0L
    var b = 0L
    var n = 0L
    for (y in y0 until y1) for (x in x0 until x1) {
        val c = src[y * w + x]
        r += c shr 16 and 0xff
        g += c shr 8 and 0xff
        b += c and 0xff
        n++
    }
    if (n == 0L) return 0xff000000.toInt()
    return 0xff000000.toInt() or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
}

/** Covers every ellipse of [faces] (a little larger than asked) with a mosaic of at most [CELLS] blocks across. */
internal fun coverFaces(pixels: IntArray, w: Int, h: Int, faces: List<ThumbEllipse>) {
    if (faces.isEmpty()) return
    val src = pixels.copyOf()
    for (f in faces) {
        val cx = f.cx * w
        val cy = f.cy * h
        val rx = max(1f, f.rx * w * GROW)
        val ry = max(1f, f.ry * h * GROW)
        val left = floor(cx - rx).toInt()
        val top = floor(cy - ry).toInt()
        val cell = max(1, ceil(2 * max(rx, ry) / CELLS).toInt())
        var by = top
        while (by < cy + ry) {
            var bx = left
            while (bx < cx + rx) {
                val x0 = max(0, bx)
                val y0 = max(0, by)
                val x1 = min(w, bx + cell)
                val y1 = min(h, by + cell)
                if (x0 < x1 && y0 < y1) {
                    val color = average(src, w, x0, y0, x1, y1)
                    for (y in y0 until y1) for (x in x0 until x1) {
                        val dx = (x + 0.5f - cx) / rx
                        val dy = (y + 0.5f - cy) / ry
                        if (dx * dx + dy * dy <= 1f) pixels[y * w + x] = color
                    }
                }
                bx += cell
            }
            by += cell
        }
    }
}

/** The picture from a grid [STAND_IN_CELLS] wide, enlarged smoothly: colors, and nothing to recognize. */
internal class Coarse(val pixels: IntArray, val width: Int, val height: Int)

internal fun coarse(src: IntArray, w: Int, h: Int): Coarse {
    val gw = min(STAND_IN_CELLS, w)
    val gh = (gw * h / w.toFloat()).roundToInt().coerceIn(1, h)
    val grid = IntArray(gw * gh) { i ->
        val x = i % gw
        val y = i / gw
        average(src, w, x * w / gw, y * h / gh, (x + 1) * w / gw, (y + 1) * h / gh)
    }
    val outW = STAND_IN_WIDTH
    val outH = (outW * h / w.toFloat()).roundToInt().coerceAtLeast(1)
    val out = IntArray(outW * outH)
    for (y in 0 until outH) {
        val gy = ((y + 0.5f) * gh / outH - 0.5f).coerceIn(0f, gh - 1f)
        val y0 = gy.toInt()
        val y1 = min(gh - 1, y0 + 1)
        for (x in 0 until outW) {
            val gx = ((x + 0.5f) * gw / outW - 0.5f).coerceIn(0f, gw - 1f)
            val x0 = gx.toInt()
            val x1 = min(gw - 1, x0 + 1)
            var c = 0xff000000.toInt()
            for (shift in intArrayOf(16, 8, 0)) {
                fun at(i: Int, j: Int) = (grid[j * gw + i] shr shift and 0xff).toFloat()
                val top = at(x0, y0) + (at(x1, y0) - at(x0, y0)) * (gx - x0)
                val bottom = at(x0, y1) + (at(x1, y1) - at(x0, y1)) * (gx - x0)
                c = c or ((top + (bottom - top) * (gy - y0)).roundToInt() shl shift)
            }
            out[y * outW + x] = c
        }
    }
    return Coarse(out, outW, outH)
}

private fun Bitmap.pixels(): IntArray = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

/** A copy of [picture] with the faces covered. */
internal fun coveredPicture(picture: Bitmap, faces: List<ThumbEllipse>): Bitmap {
    val px = picture.pixels()
    coverFaces(px, picture.width, picture.height, faces)
    return Bitmap.createBitmap(px, picture.width, picture.height, Bitmap.Config.ARGB_8888)
}

internal fun coarsePicture(picture: Bitmap): Bitmap {
    val c = coarse(picture.pixels(), picture.width, picture.height)
    return Bitmap.createBitmap(c.pixels, c.width, c.height, Bitmap.Config.ARGB_8888)
}
