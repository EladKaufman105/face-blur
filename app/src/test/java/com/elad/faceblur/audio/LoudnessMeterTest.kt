package com.elad.faceblur.audio

import com.elad.faceblur.subs.PcmFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/** The streaming loudness meter equals the whole-array measurement within 0.001 LU, however the sound is cut into blocks. */
class LoudnessMeterTest {
    @get:Rule val tmp = TemporaryFolder()

    /** The measurement as it was (K-weighting of the whole array into new arrays, then the gated mean): the oracle. */
    private fun oldMeasure(x: FloatArray, rate: Int, channels: Int = 1): Float? {
        if (x.size < rate / 2) return null
        fun biquad(x: FloatArray, c: DoubleArray): FloatArray {
            val y = FloatArray(x.size)
            var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
            for (i in x.indices) {
                val v = x[i].toDouble()
                val o = c[0] * v + c[1] * x1 + c[2] * x2 - c[3] * y1 - c[4] * y2
                x2 = x1; x1 = v; y2 = y1; y1 = o
                y[i] = o.toFloat()
            }
            return y
        }
        val k = biquad(biquad(x, Loudness.highShelf(rate, 1681.974450955533, 3.999843853973347, 0.7071752369554196)), Loudness.highPass(rate, 38.13547087602444, 0.5003270373238773))
        val block = (0.4 * rate).toInt()
        val step = (0.1 * rate).toInt()
        val powers = ArrayList<Double>()
        var i = 0
        while (i + block <= k.size) {
            var s = 0.0
            for (j in i until i + block) s += k[j].toDouble() * k[j]
            powers += s / block
            i += step
        }
        if (powers.isEmpty()) return null
        val boost = if (channels >= 2) 2.0 else 1.0
        fun lufs(p: Double) = -0.691 + 10 * log10(max(p * boost, 1e-12))
        val abs = powers.filter { lufs(it) > -70 }
        if (abs.isEmpty()) return null
        val rel = lufs(abs.average()) - 10
        val kept = abs.filter { lufs(it) > rel }
        if (kept.isEmpty()) return null
        return lufs(kept.average()).toFloat()
    }

    private fun speechLike(rate: Int, seconds: Int, seed: Long): FloatArray {
        val r = Random(seed)
        return FloatArray(rate * seconds) {
            val t = it.toDouble() / rate
            val env = 0.5 + 0.5 * sin(2 * PI * 0.7 * t)
            (env * (0.2 * sin(2 * PI * 150 * t) + 0.1 * sin(2 * PI * 1200 * t) + 0.05 * r.nextGaussian() * 0.3)).toFloat().coerceIn(-1f, 1f)
        }
    }

    private fun streamed(x: FloatArray, rate: Int, piece: Int, channels: Int = 1): Float? {
        val m = LoudnessMeter(rate)
        var at = 0
        while (at < x.size) { val n = minOf(piece, x.size - at); m.push(x.copyOfRange(at, at + n), n); at += n }
        return m.result(channels)
    }

    @Test
    fun streamedEqualsWholeWithinOneThousandthOfALuAtAnyBlockSize() {
        for (rate in listOf(16_000, 22_050, 44_100)) {
            val x = speechLike(rate, 12, rate.toLong())
            val want = oldMeasure(x, rate)!!
            for (piece in listOf(1, 777, 4096, 65_536, x.size)) {
                if (piece == 1 && rate != 16_000) continue
                val got = streamed(if (piece == 1) x.copyOf(rate * 2) else x, rate, piece)
                val ref = if (piece == 1) oldMeasure(x.copyOf(rate * 2), rate)!! else want
                assertEquals("rate $rate piece $piece", ref, got!!, 0.001f)
            }
        }
    }

    @Test
    fun theStereoBoostAndTheGatesAreTheSame() {
        val r = 16_000
        val x = FloatArray(r * 20) { i -> if (i < r * 8) 0f else (0.25 * sin(2 * PI * 330 * i / r)).toFloat() } // 8 s of silence gated out
        assertEquals(oldMeasure(x, r, 2)!!, streamed(x, r, 5000, 2)!!, 0.001f)
        assertEquals(oldMeasure(x, r, 1)!!, streamed(x, r, 5000, 1)!!, 0.001f)
    }

    @Test
    fun aSoundFileGivesTheSameAsTheArrayItWasMadeFrom() {
        val r = 16_000
        val x = speechLike(r, 15, 3).let { a -> FloatArray(a.size) { Math.round(a[it] * 32768f).coerceIn(-32768, 32767) / 32768f } }
        val w = PcmFile.create(tmp.root, "l"); w.write(x, x.size)
        assertEquals(Loudness.measure(x, r)!!, Loudness.measure(w.finish())!!, 0.001f)
        assertEquals(oldMeasure(x, r)!!, Loudness.measure(x, r)!!, 0.001f)
    }

    @Test
    fun tooShortOrSilentGivesNull() {
        assertNull(streamed(FloatArray(100), 16_000, 50))
        assertNull(streamed(FloatArray(16_000 * 3), 16_000, 4000))
        assertNull(oldMeasure(FloatArray(100), 16_000))
    }

    @Test
    fun theKnownReferenceStillHolds() {
        // EBU Tech 3341: a 1 kHz sine peaking at -20 dBFS in both channels is -20 LUFS.
        val r = 16_000
        val s = FloatArray(r * 5) { 0.1f * sin(2 * PI * 1000 * it / r).toFloat() }
        assertEquals(-20f, streamed(s, r, 1234, 2)!!, 0.5f)
        assertEquals(abs(-20f), abs(Loudness.measure(s, r, 2)!!), 0.5f)
    }
}
