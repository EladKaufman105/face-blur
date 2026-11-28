package com.elad.faceblur.subs

import com.elad.faceblur.audio.VoiceDsp
import com.elad.faceblur.audio.VoiceFx
import com.elad.faceblur.gen.BleepConst
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Collapsed word times (a word with no length, the next word with both) are mended, and a bleep reaches a little past its words.
 * The web app's tests/wordtimes.cjs checks the same vectors (shared/vectors/words/repair.json).
 */
class WordTimesTest {
    private fun vectors(): JSONObject {
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "shared/vectors/words/repair.json")
            if (f.exists()) return JSONObject(f.readText())
            d = d.parentFile
        }
        error("shared/vectors/words/repair.json not found")
    }

    private fun words(a: JSONArray) = (0 until a.length()).map { val w = a.getJSONArray(it); Triple(w.getLong(1), w.getLong(2), w.getString(0)) }

    @Test
    fun repairMatchesTheSharedVectors() {
        val cases = vectors().getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val got = WordTimes.repair(words(c.getJSONArray("in")))
            val want = words(c.getJSONArray("out"))
            check(got == want) { "${c.getString("why")}: $got, want $want" }
            check(WordTimes.repair(got) == got) { "${c.getString("why")}: not stable" }
        }
    }

    @Test
    fun theOwnersWordHasALength() {
        val real = words(vectors().getJSONArray("cases").getJSONObject(0).getJSONArray("in"))
        val k = real.indexOfFirst { it.third == "הגדוילים" }
        check(real[k].first == real[k].second) { "the vector no longer has the collapsed word" }
        val fixed = WordTimes.repair(real)[k]
        // 7.97-8.58 s by the sound's energy.
        check(fixed.second - fixed.first > 500 && fixed.first <= 7980 && fixed.second >= 8500) { "$fixed" }
    }

    @Test
    fun theBleepReachesPastTheWordAndReplacesTheSpeech() {
        val rate = 16_000
        val x = FloatArray(rate * 3)
        var seed = 1
        for (i in x.indices) { seed = (seed * 1103515245 + 12345) and 0x7fffffff; x[i] = (seed.toFloat() / 0x7fffffff - 0.5f) * 0.4f }
        val dsp = VoiceDsp(listOf(longArrayOf(1000, 1500)), VoiceFx.NONE, true)
        val out = FloatArray(x.size)
        var at = 0
        while (at < x.size) {
            val n = minOf(1024, x.size - at)
            val buf = ByteBuffer.allocate(n * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until n) buf.putFloat(x[at + i])
            buf.flip()
            dsp.process(buf, at * 1_000_000L / rate, rate, 1, true)
            for (i in 0 until n) out[at + i] = buf.getFloat(i * 4)
            at += n
        }
        fun same(a: Double, b: Double) = ((a * rate).toInt() until (b * rate).toInt()).all { abs(out[it] - x[it]) == 0f }
        val pad = BleepConst.BLEEP_PAD_S.toDouble()
        check(!same(1.02, 1.48)) { "the speech is still there inside the bleep" }
        check(!same(1.0 - pad + 0.015, 1.0)) { "no pad before the word" }
        check(!same(1.5, 1.5 + pad - 0.015)) { "no pad after the word" }
        check(same(1.0 - pad - 0.02, 1.0 - pad - 0.012)) { "the sound before the pad changed" }
        check(same(1.5 + pad + 0.012, 1.5 + pad + 0.02)) { "the sound after the pad changed" }
    }
}
