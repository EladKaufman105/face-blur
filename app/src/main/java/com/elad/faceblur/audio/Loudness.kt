package com.elad.faceblur.audio

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Loudness as streaming sites measure it (ITU-R BS.1770: K-weighting, 400 ms blocks, gated),
 * and the gain that brings a video to their level.
 */
object Loudness {
    /** What TikTok, Instagram and YouTube aim for (LUFS). */
    const val TARGET_LUFS = -14f

    /**
     * Integrated loudness (LUFS) of [x] (mono at [rate]). A stereo source mixed down to mono
     * measures ~3 dB lower than the stereo original: pass [channels] to make up for it.
     */
    fun measure(x: FloatArray, rate: Int, channels: Int = 1): Float? {
        val m = LoudnessMeter(rate)
        m.push(x, x.size)
        return m.result(channels)
    }

    /** The same for a sound in a file, read in blocks: nothing but one block and the meter's few thousand numbers is held. */
    fun measure(sound: com.elad.faceblur.subs.PcmFile, channels: Int = 1): Float? {
        val m = LoudnessMeter(sound.rate)
        sound.blocks(1 shl 16) { _, data, n -> m.push(data, n) }
        return m.result(channels)
    }

    /** Gain (dB) from [lufs] to the target, kept reasonable. */
    fun gainDb(lufs: Float): Float = (TARGET_LUFS - lufs).coerceIn(-12f, 20f)

    internal fun highShelf(rate: Int, f0: Double, gainDb: Double, q: Double): DoubleArray {
        val k = tan(PI * f0 / rate)
        val vh = 10.0.pow(gainDb / 20)
        val vb = vh.pow(0.4996667741545416)
        val a0 = 1 + k / q + k * k
        return doubleArrayOf(
            (vh + vb * k / q + k * k) / a0,
            2 * (k * k - vh) / a0,
            (vh - vb * k / q + k * k) / a0,
            2 * (k * k - 1) / a0,
            (1 - k / q + k * k) / a0,
        )
    }

    internal fun highPass(rate: Int, f0: Double, q: Double): DoubleArray {
        val k = tan(PI * f0 / rate)
        val a0 = 1 + k / q + k * k
        return doubleArrayOf(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
    }
}

/**
 * The loudness meter as a stream (ITU-R BS.1770, as [Loudness.measure] always measured): the K-weighting biquads carry their state
 * from one [push] to the next, and a power is taken for each 400 ms block every 100 ms. What is held is the biquads' state, the last
 * 400 ms of squared samples and one number per block (36 000 an hour), whatever the length.
 */
class LoudnessMeter(private val rate: Int) {
    private val shelf = Loudness.highShelf(rate, 1681.974450955533, 3.999843853973347, 0.7071752369554196)
    private val hp = Loudness.highPass(rate, 38.13547087602444, 0.5003270373238773)
    private val block = (0.4 * rate).toInt()
    private val step = (0.1 * rate).toInt()
    // The K-weighted samples' squares of the last [block] samples, in a ring; [head] is the oldest once it is full.
    private val ring = DoubleArray(block)
    private var head = 0
    private var count = 0L
    private var powers = DoubleArray(1024)
    private var nPowers = 0
    private var sx1 = 0.0; private var sx2 = 0.0; private var sy1 = 0.0; private var sy2 = 0.0
    private var hx1 = 0.0; private var hx2 = 0.0; private var hy1 = 0.0; private var hy2 = 0.0

    /** Feeds the first [n] samples of [x]. */
    fun push(x: FloatArray, n: Int) {
        val b0 = shelf[0]; val b1 = shelf[1]; val b2 = shelf[2]; val a1 = shelf[3]; val a2 = shelf[4]
        val c0 = hp[0]; val c1 = hp[1]; val c2 = hp[2]; val d1 = hp[3]; val d2 = hp[4]
        for (i in 0 until n) {
            val v = x[i].toDouble()
            val o = b0 * v + b1 * sx1 + b2 * sx2 - a1 * sy1 - a2 * sy2
            sx2 = sx1; sx1 = v; sy2 = sy1; sy1 = o
            // Each stage's output is held as a float, as the whole-array version did.
            val u = o.toFloat().toDouble()
            val k = c0 * u + c1 * hx1 + c2 * hx2 - d1 * hy1 - d2 * hy2
            hx2 = hx1; hx1 = u; hy2 = hy1; hy1 = k
            val kf = k.toFloat()
            ring[head] = kf.toDouble() * kf
            head = if (head + 1 == block) 0 else head + 1
            count++
            if (count >= block && (count - block) % step == 0L) {
                var s = 0.0
                // Oldest first: the same order of sum as over the array.
                var j = head
                for (m in 0 until block) { s += ring[j]; j = if (j + 1 == block) 0 else j + 1 }
                if (nPowers == powers.size) powers = powers.copyOf(powers.size * 2)
                powers[nPowers++] = s / block
            }
        }
    }

    /** The integrated loudness of what was pushed (LUFS), or null if it was under half a second, silent or empty. */
    fun result(channels: Int = 1): Float? {
        if (count < rate / 2 || nPowers == 0) return null
        val boost = if (channels >= 2) 2.0 else 1.0
        fun lufs(p: Double) = -0.691 + 10 * log10(max(p * boost, 1e-12))
        // Absolute gate at -70 LUFS, then relative gate 10 LU under the mean.
        var sum = 0.0; var na = 0
        for (i in 0 until nPowers) if (lufs(powers[i]) > -70) { sum += powers[i]; na++ }
        if (na == 0) return null
        val rel = lufs(sum / na) - 10
        var sumK = 0.0; var nk = 0
        for (i in 0 until nPowers) if (lufs(powers[i]) > -70 && lufs(powers[i]) > rel) { sumK += powers[i]; nk++ }
        if (nk == 0) return null
        return lufs(sumK / nk).toFloat()
    }
}

/**
 * Peak limiter for the louder sound: fast attack, smooth release, a ceiling just under full
 * scale. Linked across channels (one gain per frame).
 */
class Limiter(rate: Int, private val ceiling: Float = 0.94f) {
    private val attack = 1f - kotlin.math.exp(-1f / (0.0015f * rate))
    private val release = 1f - kotlin.math.exp(-1f / (0.12f * rate))
    private var g = 1f

    fun reset() { g = 1f }

    /** Gain for a frame whose loudest channel is [peak] (after the makeup gain). */
    fun gainFor(peak: Float): Float {
        val want = if (peak > ceiling) ceiling / peak else 1f
        g += (want - g) * (if (want < g) attack else release)
        return g
    }

    companion object {
        /** Soft ceiling for what the limiter's attack lets through. */
        fun soft(x: Float): Float {
            val a = kotlin.math.abs(x)
            if (a <= 0.9f) return x
            val over = a - 0.9f
            val y = 0.9f + 0.1f * (over / sqrt(over * over + 0.01f)) // never past 1.0
            return if (x < 0) -y else y
        }
    }
}
