package com.elad.faceblur.effects

import kotlin.math.max

/**
 * The maths of the soft cover (the preview of a frame whose faces are not found yet): the whole frame, blurred.
 *
 * Why 5.5% of the long side: a face blur's sigma is the face's size x (0.035 + 0.075 x strength), so this is the strongest face
 * blur for any face up to half the frame, and never below the weakest for a face as large as the frame.
 */
object CoverBlur {
    /** The least sigma, as a part of the frame's long side. */
    const val MIN_SIGMA = 0.055f
    /** What is drawn: a margin over [MIN_SIGMA] for the kernel being cut at three sigmas. */
    const val DRAWN_SIGMA = 0.06f
    /** The long side of the pyramid level that is blurred is at most this (it then fits the atlas, and the sigma the kernel). */
    const val MAX_SIDE = 128
    /** The longest sigma, in texels, the kernel reaches (its loop has 25 taps a side). */
    const val MAX_SIGMA = 8f

    /** Blur pyramid level [level] ([width] x [height] texels) with [sigmaX], [sigmaY] texels. */
    data class Plan(val level: Int, val width: Int, val height: Int, val sigmaX: Float, val sigmaY: Float)

    /** The size of pyramid level [k] for a side of [full] pixels: halved, rounded up, as [BlurEffect] makes them. */
    fun side(full: Int, k: Int): Int {
        var s = full
        repeat(k) { s = max(1, (s + 1) / 2) }
        return s
    }

    /**
     * The first level (down to [maxLevel]) that is small enough, with the sigma in its own texels: by the level's real size on
     * each axis, so a rounding up of it never makes the blur weaker. Null when no level does (no such video): cover it opaque.
     */
    fun plan(w: Int, h: Int, maxLevel: Int): Plan? {
        if (w < 1 || h < 1) return null
        val drawn = DRAWN_SIGMA * max(w, h)
        for (k in 0..maxLevel) {
            val lw = side(w, k)
            val lh = side(h, k)
            if (max(lw, lh) > MAX_SIDE) continue
            val sx = drawn * lw / w
            val sy = drawn * lh / h
            // (A side of one texel is one colour along it already: any sigma does.)
            if ((lw > 1 && sx > MAX_SIGMA) || (lh > 1 && sy > MAX_SIGMA)) continue
            return Plan(k, lw, lh, minOf(sx, MAX_SIGMA), minOf(sy, MAX_SIGMA))
        }
        return null
    }
}
