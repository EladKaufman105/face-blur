package com.elad.faceblur.effects

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The soft cover's maths: at every frame size the blur is at least 5.5% of the frame's long side, on both axes. */
class CoverBlurTest {
    /** The sigma the shader's loop really has for [s]: its kernel is cut at 3 sigmas and at 25 taps. */
    private fun kernelSigma(s: Float): Float {
        var total = 1.0
        var second = 0.0
        val reach = 3f * s + 0.5f
        for (i in 1..25) {
            if (i > reach) break
            val w = exp(-0.5 * i * i / (s * s))
            total += 2 * w
            second += 2 * w * i * i
        }
        return sqrt(second / total).toFloat()
    }

    private fun check(w: Int, h: Int) {
        val p = CoverBlur.plan(w, h, 7) ?: error("no plan for ${w}x$h")
        assertEquals("${w}x$h", CoverBlur.side(w, p.level), p.width)
        assertEquals("${w}x$h", CoverBlur.side(h, p.level), p.height)
        assertTrue("${w}x$h: level too big $p", max(p.width, p.height) <= CoverBlur.MAX_SIDE)
        val least = CoverBlur.MIN_SIGMA * max(w, h)
        // (An axis of one texel is one colour along it.)
        if (p.width > 1) assertTrue("${w}x$h x: $p", kernelSigma(p.sigmaX) * w / p.width >= least)
        if (p.height > 1) assertTrue("${w}x$h y: $p", kernelSigma(p.sigmaY) * h / p.height >= least)
        assertTrue("${w}x$h: kernel too short $p", p.sigmaX <= CoverBlur.MAX_SIGMA && p.sigmaY <= CoverBlur.MAX_SIGMA)
    }

    @Test
    fun theBlurIsNeverWeakerThanItsMinimumAtAnySizeOrShape() {
        val sides = (16..300) + listOf(359, 360, 479, 480, 540, 607, 640, 719, 720, 853, 1079, 1080, 1081, 1279, 1280, 1919, 1920, 2159, 2160, 2560, 3839, 3840, 4096, 7680, 8192)
        for (long in sides) {
            for (shape in listOf(1.0, 0.8, 0.75, 9.0 / 16, 9.0 / 19.5, 1.0 / 3)) {
                val short = max(2, floor(long * shape).toInt())
                check(long, min(long, short))
                check(min(long, short), long)
            }
        }
    }

    @Test
    fun aSizeNoLevelCanCoverHasNoPlan() {
        assertNull(CoverBlur.plan(0, 100, 7))
        assertNull(CoverBlur.plan(100_000, 100_000, 7))
    }
}
