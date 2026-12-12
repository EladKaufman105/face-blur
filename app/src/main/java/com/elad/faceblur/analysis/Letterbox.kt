package com.elad.faceblur.analysis

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A [srcW] x [srcH] frame scaled to fit a [dstW] x [dstH] model input (one scale for both axes,
 * up or down), centered, the rest padding. This is how a frame of any size reaches one of the
 * GPU's fixed-size models ([GpuFaceNet]); the faces it finds are mapped back to the frame with
 * [mapBox] / [mapX] / [mapY]. Pure arithmetic (no OpenCV), so the math is unit tested.
 *
 * The content is a whole number of pixels, so the real scale of each axis ([sx], [sy]) differs
 * from [scale] by a rounding error; the mapping uses the real ones, so it is exact.
 */
class Letterbox(val srcW: Int, val srcH: Int, val dstW: Int, val dstH: Int) {
    /** The fitting scale (model px per frame px): above 1 enlarges the frame. */
    val scale: Float = min(dstW.toFloat() / srcW, dstH.toFloat() / srcH)
    val contentW = (srcW * scale).roundToInt().coerceIn(1, dstW)
    val contentH = (srcH * scale).roundToInt().coerceIn(1, dstH)
    val padX = (dstW - contentW) / 2
    val padY = (dstH - contentH) / 2
    val sx = contentW.toFloat() / srcW
    val sy = contentH.toFloat() / srcH

    /** A frame x (0..1 of its width) of a model x (0..1 of the model's width). */
    fun mapX(mx: Float): Float = (mx * dstW - padX) / sx / srcW

    /** As [mapX], for y. Landmarks (x, y) map with these two. */
    fun mapY(my: Float): Float = (my * dstH - padY) / sy / srcH

    /** A box in the model's input (fractions of it) as a box in the frame (fractions of it). */
    fun mapBox(b: Box): Box = Box(mapX(b.cx), mapY(b.cy), b.w * dstW / sx / srcW, b.h * dstH / sy / srcH, b.angle)

    /** How far, in model px, a box in the model's input (fractions of it) reaches over the frame's pixels: its overlap with the content's rectangle, width and height. */
    private fun overlapPx(cx: Float, cy: Float, w: Float, h: Float): Pair<Float, Float> {
        val ow = min((cx + w / 2) * dstW, (padX + contentW).toFloat()) - max((cx - w / 2) * dstW, padX.toFloat())
        val oh = min((cy + h / 2) * dstH, (padY + contentH).toFloat()) - max((cy - h / 2) * dstH, padY.toFloat())
        return ow to oh
    }

    /** A box's smaller side in the frame's own pixels, from its size in the model's input (fractions of it). */
    fun minSidePx(w: Float, h: Float): Float = min(w * dstW / sx, h * dstH / sy)

    /**
     * Whether a box (fractions of the model's input) is in the padding, where there is nothing to find: it doesn't reach over the frame
     * (by at least [MIN_OVERLAP_PX] on both axes). Only the padding counts: a face the frame's edge cuts has a box reaching out of the
     * frame, over the model's border or into the padding, and it is still a face (the CPU keeps it too): what is outside is not judged.
     */
    fun isPadding(cx: Float, cy: Float, w: Float, h: Float): Boolean {
        val (ow, oh) = overlapPx(cx, cy, w, h)
        return ow < MIN_OVERLAP_PX || oh < MIN_OVERLAP_PX
    }

    /** The same canvas layout (so a canvas already padded for [o] needs no refill). */
    fun sameLayout(o: Letterbox) = dstW == o.dstW && dstH == o.dstH && padX == o.padX && padY == o.padY && contentW == o.contentW && contentH == o.contentH

    companion object {
        /** A box must reach this many model px over the frame to be a face's (else it is the padding's). */
        const val MIN_OVERLAP_PX = 3f

        /** The frame must be at least this share of the model's area: a smaller one is cheaper on the CPU than the GPU's fixed cost. */
        const val MIN_FILL = 0.2f

        /**
         * How a [w] x [h] frame goes to one of the GPU's [sizes] (width, height): the model of its
         * orientation (portrait when taller than wide), or null when the CPU does better: the
         * frame is a small part of the model, or the GPU would see it at less resolution than the
         * CPU's pass (long side [cpuSide], never enlarged) does, which could lose small faces.
         */
        fun plan(w: Int, h: Int, sizes: Collection<Pair<Int, Int>>, cpuSide: Int): Letterbox? {
            if (w <= 0 || h <= 0) return null
            val portrait = h > w
            val (dw, dh) = sizes.firstOrNull { (mw, mh) -> (mh > mw) == portrait } ?: return null
            if (w.toLong() * h < MIN_FILL * dw * dh) return null
            val lb = Letterbox(w, h, dw, dh)
            // The CPU's pass runs at its long side rounded to 32 (as the model's input): the GPU must see the frame at least that large.
            val cpuLong = max(32, (min(max(w, h), cpuSide) / 32f).roundToInt() * 32)
            return if (max(w, h) * lb.scale >= cpuLong) lb else null
        }

        /**
         * The fine pass's long side for a [w] x [h] frame as the result is really made ([GpuFaceNet.fineSide]): [exact] (a model's own
         * shape) the frame's own side; else the letterbox's scaled side only when the GPU is [trusted] (its result alone is used); else the CPU's
         * own size, at most [cpuSide] (the GPU is still checked, declines the frame, or isn't there).
         */
        fun fineSide(w: Int, h: Int, exact: Boolean, trusted: Boolean, sizes: Collection<Pair<Int, Int>>, cpuSide: Int): Int {
            if (exact) return max(w, h)
            val cpu = min(max(w, h), cpuSide)
            if (!trusted) return cpu
            val lb = plan(w, h, sizes, cpuSide) ?: return cpu
            return (max(w, h) * lb.scale).roundToInt()
        }
    }
}
