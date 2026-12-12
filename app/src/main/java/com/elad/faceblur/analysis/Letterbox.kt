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

    /** Which share of a box in the model's input (fractions of it) lies on the frame's pixels, not the padding (0 to 1). */
    fun visible(cx: Float, cy: Float, w: Float, h: Float): Float {
        val x0 = (cx - w / 2) * dstW
        val x1 = (cx + w / 2) * dstW
        val y0 = (cy - h / 2) * dstH
        val y1 = (cy + h / 2) * dstH
        val area = (x1 - x0) * (y1 - y0)
        if (area <= 0f) return 0f
        val iw = min(x1, (padX + contentW).toFloat()) - max(x0, padX.toFloat())
        val ih = min(y1, (padY + contentH).toFloat()) - max(y0, padY.toFloat())
        if (iw <= 0f || ih <= 0f) return 0f
        return iw * ih / area
    }

    /** A box's smaller side in the frame's own pixels, from its size in the model's input (fractions of it). */
    fun minSidePx(w: Float, h: Float): Float = min(w * dstW / sx, h * dstH / sy)

    /** Whether a box (fractions of the model's input) lies mostly in the padding, where there is nothing to find. */
    fun isPadding(cx: Float, cy: Float, w: Float, h: Float): Boolean = visible(cx, cy, w, h) < MIN_VISIBLE

    /** The same canvas layout (so a canvas already padded for [o] needs no refill). */
    fun sameLayout(o: Letterbox) = dstW == o.dstW && dstH == o.dstH && padX == o.padX && padY == o.padY && contentW == o.contentW && contentH == o.contentH

    companion object {
        /**
         * A box with less than this share on the frame is padding's (the model sees a flat
         * border: a face is never there). Low on purpose: a face the frame's edge cuts has a box
         * reaching out into the padding as much as into the frame, and it is still a face.
         */
        const val MIN_VISIBLE = 0.25f

        /** The frame must be at least this share of the model's area: a smaller one is cheaper on the CPU than the GPU's fixed cost. */
        const val MIN_FILL = 0.2f

        /** The GPU sees the frame at least this share of the resolution the CPU's pass would (the rest is rounding). */
        const val MIN_RESOLUTION = 0.95f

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
            val cpuScale = min(1f, cpuSide.toFloat() / max(w, h))
            return if (lb.scale >= cpuScale * MIN_RESOLUTION) lb else null
        }
    }
}
