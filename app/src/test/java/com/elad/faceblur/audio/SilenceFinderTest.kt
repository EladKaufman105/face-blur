package com.elad.faceblur.audio

import com.elad.faceblur.edit.SilenceFinder
import com.elad.faceblur.subs.PcmFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Random
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The pause finder reads the sound's 20 ms envelope (from the sound file) and gives what it gave from the samples. */
class SilenceFinderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val rate = 16_000

    /** The finder as it was: from the samples (the oracle). */
    private fun oldFind(x: FloatArray, minPauseMs: Long, words: List<LongArray>): List<LongArray> {
        val step = rate * 20 / 1000
        val n = x.size / step
        if (n < 10) return emptyList()
        val db = FloatArray(n)
        for (i in 0 until n) {
            var s = 0.0
            for (j in i * step until (i + 1) * step) s += x[j].toDouble() * x[j]
            db[i] = (10 * log10(max(s / step, 1e-10))).toFloat()
        }
        return SilenceFinder.find(db, minPauseMs, words)
    }

    private fun quantize(x: FloatArray) = FloatArray(x.size) { Math.round(x[it] * 32768f).coerceIn(-32768, 32767) / 32768f }

    private fun viaFile(x: FloatArray, piece: Int = 4001): FloatArray {
        val w = PcmFile.create(tmp.newFolder(), "s")
        var at = 0
        while (at < x.size) { val n = min(piece, x.size - at); w.write(x.copyOfRange(at, at + n), n); at += n }
        return w.finish().envelope()
    }

    private fun same(a: List<LongArray>, b: List<LongArray>) {
        assertEquals(a.size, b.size)
        for (i in a.indices) assertEquals(a[i].toList(), b[i].toList())
    }

    private fun bursts(seconds: Int, gaps: List<Pair<Double, Double>>, noise: Double, seed: Long): FloatArray {
        val r = Random(seed)
        val x = FloatArray(rate * seconds)
        for (i in x.indices) {
            val t = i.toDouble() / rate
            val inGap = gaps.any { t in it.first..it.second }
            val voice = if (inGap) 0.0 else 0.3 * sin(2 * PI * 200 * t) * (0.6 + 0.4 * sin(2 * PI * 3.1 * t))
            x[i] = (voice + r.nextGaussian() * noise).toFloat()
        }
        return quantize(x)
    }

    @Test
    fun theEnvelopeVersionEqualsTheSamplesVersionOnTonesNoiseAndSpeechLikeBursts() {
        val cases = listOf(
            bursts(12, listOf(1.5 to 2.9, 5.0 to 5.5, 8.0 to 10.0), 0.002, 1),
            bursts(30, (1..9).map { it * 3.0 to it * 3.0 + 1.0 + it * 0.05 }, 0.01, 2),
            bursts(20, emptyList(), 0.05, 3),                       // nothing but noise and a voice
            FloatArray(rate * 8) { (0.2 * sin(2 * PI * 440 * it / rate)).toFloat() }.let { quantize(it) }, // a steady tone
            FloatArray(rate * 5),                                    // silence
        )
        for ((k, x) in cases.withIndex()) for (min in listOf(300L, 700L, 1500L)) {
            val words = if (k == 0) listOf(longArrayOf(2000, 2300), longArrayOf(5100, 5200)) else emptyList()
            same(oldFind(x, min, words), SilenceFinder.find(viaFile(x), min, words))
        }
    }

    @Test
    fun unquantizedSamplesGiveTheSamePausesInPractice() {
        val raw = bursts(15, listOf(2.0 to 3.5, 6.0 to 7.2, 11.0 to 12.5), 0.003, 9)
        // Add a sub-LSB wiggle so the samples are not on the 16-bit grid.
        val x = FloatArray(raw.size) { raw[it] + 0.4f / 32768f * sin(it * 0.1f) }
        same(oldFind(x, 700, emptyList()), SilenceFinder.find(viaFile(x), 700, emptyList()))
    }

    @Test
    fun aShortSoundGivesNoPause() {
        assertTrue(SilenceFinder.find(FloatArray(5) { -50f }, 700, emptyList()).isEmpty())
    }
}
