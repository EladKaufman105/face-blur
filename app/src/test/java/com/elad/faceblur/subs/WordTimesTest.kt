package com.elad.faceblur.subs

import com.elad.faceblur.audio.VoiceDsp
import com.elad.faceblur.edit.Subtitles
import com.elad.faceblur.edit.TimedWord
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
            val wantFwd = words(c.getJSONArray("fwd"))
            check(WordTimes.repair(words(c.getJSONArray("in")), false) == wantFwd) { "${c.getString("why")} (forward only): want $wantFwd" }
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

/** Projects saved before the repair (the owner's video): a zero-length bleeped word is mended on load, and the beep covers it. */
class SavedProjectBleepTest {
    @get:org.junit.Rule val tmp = org.junit.rules.TemporaryFolder()

    private fun model() = com.elad.faceblur.edit.EditModel(LongArray(10) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())

    private fun cue() = com.elad.faceblur.edit.Cue(1, 7980, 8980, "הגדוילים לוחצים.", "", src = "he", words = listOf(
        com.elad.faceblur.edit.TimedWord(7980, 7980), com.elad.faceblur.edit.TimedWord(7980, 8980)))

    private fun heard(bleeps: Collection<LongArray>, rate: Int = 16_000): Pair<FloatArray, FloatArray> {
        val x = FloatArray(rate * 10)
        var seed = 7
        for (i in x.indices) { seed = (seed * 1103515245 + 12345) and 0x7fffffff; x[i] = (seed.toFloat() / 0x7fffffff - 0.5f) * 0.4f }
        val dsp = VoiceDsp(bleeps.toList(), VoiceFx.NONE, true)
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
        return x to out
    }

    @Test
    fun aSavedZeroLengthBleepedWordGetsABeepOverTheRepairedSpanAndPad() {
        // As the old app saved it: the bleep of the first word had the 80 ms the span was forced to.
        val f = File(tmp.root, "edits.bin")
        com.elad.faceblur.project.ProjectStore.writeEdits(f, com.elad.faceblur.edit.EditState(emptyList(), listOf(cue()), listOf(longArrayOf(7980, 8060)), 1, 2, emptyList(), emptyList()))
        val m = model()
        m.restore(com.elad.faceblur.project.ProjectStore.readEdits(f))
        val w = m.cues[0].words!!
        check(w[0].endMs - w[0].startMs > 500 && w[0].startMs == 7980L && w[1].startMs == w[0].endMs) { "words ${w.map { it.startMs to it.endMs }}" }
        check(w[1].rawStartMs == 7980L && w[1].rawEndMs == 8980L) { "the recognizer's times are kept" }
        check(m.bleeps.size == 1 && m.bleeps.firstKey() == 7980L && m.bleeps.firstEntry().value == w[0].endMs) { "bleeps ${m.bleeps}" }
        check(m.bleepedWords(m.cues[0]) == setOf(0)) { "only the first word is bleeped: ${m.bleepedWords(m.cues[0])}" }
        // Saved and loaded again: nothing changes, the recognizer's times survive.
        com.elad.faceblur.project.ProjectStore.writeEdits(f, m.exportState())
        val m2 = model()
        m2.restore(com.elad.faceblur.project.ProjectStore.readEdits(f))
        check(m2.bleeps == m.bleeps) { "${m2.bleeps} vs ${m.bleeps}" }
        check(m2.cues[0].words!![1].rawStartMs == 7980L && m2.cues[0].words!![1].startMs == w[1].startMs)
        // The sound: noise over the word is gone from the repaired span and the pad, and is there outside them.
        val (x, out) = heard(m2.bleeps.map { (a, b) -> longArrayOf(a, b) })
        val rate = 16_000
        fun same(a: Double, b: Double) = ((a * rate).toInt() until (b * rate).toInt()).all { out[it] == x[it] }
        val pad = BleepConst.BLEEP_PAD_S.toDouble()
        val end = w[0].endMs / 1000.0
        for (t in listOf(7.98 - pad + 0.01, 8.0, 8.2, 8.4, end - 0.02, end + pad - 0.02)) check(!same(t, t + 0.005)) { "speech at $t" }
        check(same(7.98 - pad - 0.03, 7.98 - pad - 0.015)) { "sound before changed" }
        check(same(end + pad + 0.015, end + pad + 0.03)) { "sound after changed" }
    }

    @Test
    fun aMovedWordIsBleepedOverItsRecognizedTimeToo() {
        // הולך is given 5910-6270 and mended to start later: bleeping it covers both, as develop's 5910-6270 did.
        val c = com.elad.faceblur.edit.Cue(1, 5820, 6940, "אז למה אתה הולך לשם?", "", src = "he", words = listOf(
            com.elad.faceblur.edit.TimedWord(5820, 5820), com.elad.faceblur.edit.TimedWord(5820, 5860), com.elad.faceblur.edit.TimedWord(5860, 5910),
            com.elad.faceblur.edit.TimedWord(5910, 6270), com.elad.faceblur.edit.TimedWord(6270, 6940)))
        val m = model()
        m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(c), emptyList(), 1, 2, emptyList(), emptyList()))
        val h = m.cues[0].words!![3]
        check(h.startMs > 6000 && h.rawStartMs == 5910L && h.rawEndMs == 6270L) { "${h.startMs}-${h.endMs} raw ${h.rawStartMs}-${h.rawEndMs}" }
        check(m.toggleBleep(1, 3))
        check(m.bleeps.firstKey() <= 5910L && m.bleeps.firstEntry().value >= 6270L) { "${m.bleeps}" }
    }
}

/** Un-bleeping a word never un-bleeps another: a bleep covers a word's recognized time too, which can reach into a neighbour. */
class UnbleepNeighbourTest {
    private fun model() = com.elad.faceblur.edit.EditModel(LongArray(10) { it * 33_333L }, IntArray(0), FloatArray(20), 16f / 9f, emptyMap(), 30f, emptyList())

    private fun loaded(): com.elad.faceblur.edit.EditModel {
        val c = com.elad.faceblur.edit.Cue(1, 7980, 8980, "הגדוילים לוחצים.", "", src = "he", words = listOf(
            com.elad.faceblur.edit.TimedWord(7980, 7980), com.elad.faceblur.edit.TimedWord(7980, 8980)))
        val m = model()
        m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(c), emptyList(), 1, 2, emptyList(), emptyList()))
        return m
    }

    @Test
    fun unbleepingTheSecondWordLeavesTheFirstBleeped() {
        val m = loaded()
        val w = m.cues[0].words!!
        check(w[0].endMs == w[1].startMs && w[0].endMs in 8500..8600) { "${w.map { it.startMs to it.endMs }}" }
        check(m.toggleBleep(1, 0))
        check(m.toggleBleep(1, 1))
        check(!m.toggleBleep(1, 1))
        check(m.bleepedWords(m.cues[0]) == setOf(0)) { "${m.bleepedWords(m.cues[0])} ${m.bleeps}" }
        check(m.bleeps.size == 1 && m.bleeps.firstKey() == 7980L && m.bleeps.firstEntry().value == w[0].endMs) { "${m.bleeps}" }
    }

    @Test
    fun aWordCoveredByANeighboursBleepStaysBleepedWhenTappedOff() {
        val m = loaded()
        check(m.toggleBleep(1, 0))
        check(m.toggleBleep(1, 1))
        // Its own tap changes nothing: the second word's bleep covers its recognized time, which was the first's too.
        check(m.toggleBleep(1, 0)) { "still bleeped" }
        check(m.bleepedWords(m.cues[0]) == setOf(0, 1)) { "${m.bleepedWords(m.cues[0])} ${m.bleeps}" }
        check(m.bleeps.firstKey() == 7980L && m.bleeps.lastEntry().value >= 8980L) { "${m.bleeps}" }
        // The second word comes off, and the first keeps all of its own bleep.
        check(!m.toggleBleep(1, 1))
        check(m.bleepedWords(m.cues[0]) == setOf(0)) { "${m.bleepedWords(m.cues[0])} ${m.bleeps}" }
    }

    private fun probe(): com.elad.faceblur.edit.EditModel {
        val c = com.elad.faceblur.edit.Cue(1, 6880, 8980, "לשם? הגדוילים לוחצים.", "", src = "he", words = listOf(
            com.elad.faceblur.edit.TimedWord(6880, 7980), com.elad.faceblur.edit.TimedWord(7980, 7980), com.elad.faceblur.edit.TimedWord(7980, 8980)))
        val m = model()
        m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(c), emptyList(), 1, 2, emptyList(), emptyList()))
        return m
    }

    @Test
    fun tappingAWordTwiceLeavesNothingBleepedAndNeverAddsSound() {
        val m = probe()
        check(m.toggleBleep(1, 0))
        val once = m.bleeps.map { (a, b) -> a to b }
        check(!m.toggleBleep(1, 0))
        check(m.bleeps.isEmpty() && m.bleepedWords(m.cues[0]).isEmpty()) { "${m.bleeps} ${m.bleepedWords(m.cues[0])}" }
        // The collapsed word, on and off: nothing is left over.
        check(m.toggleBleep(1, 1))
        check(!m.toggleBleep(1, 1))
        check(m.bleeps.isEmpty()) { "${m.bleeps}" }
        // Un-bleeping a neighbour never adds sound: what is left lies inside what was bleeped before.
        check(m.toggleBleep(1, 0) && m.toggleBleep(1, 2))
        val both = m.bleeps.map { (a, b) -> a to b }
        m.toggleBleep(1, 2)
        check(m.bleeps.all { (a, b) -> both.any { (x, y) -> a >= x && b <= y } }) { "${m.bleeps} not inside $both" }
        check(once.isNotEmpty())
    }

    @Test
    fun theSecondWordOnAndOffNeverAddsSound() {
        val m = loaded()
        check(m.toggleBleep(1, 1))
        val on = m.bleeps.map { (a, b) -> a to b }
        m.toggleBleep(1, 1)
        // The first word was covered by that bleep, so it may stay (the stretches cannot say who asked for it): never more than before.
        check(m.bleeps.all { (a, b) -> on.any { (x, y) -> a >= x && b <= y } }) { "${m.bleeps} not inside $on" }
        check(m.bleepedWords(m.cues[0]).none { it == 1 }) { "the second word is off: ${m.bleepedWords(m.cues[0])}" }
    }

    @Test
    fun theProbeKeepsTheForwardShareOfACollapsedWord() {
        // A long word, a collapsed one (its audio is 7.97-8.58 s) and a long one: shared backward, the bleep still covers the forward share.
        val c = com.elad.faceblur.edit.Cue(1, 6880, 8980, "לשם? הגדוילים לוחצים.", "", src = "he", words = listOf(
            com.elad.faceblur.edit.TimedWord(6880, 7980), com.elad.faceblur.edit.TimedWord(7980, 7980), com.elad.faceblur.edit.TimedWord(7980, 8980)))
        val m = model()
        m.restore(com.elad.faceblur.edit.EditState(emptyList(), listOf(c), emptyList(), 1, 2, emptyList(), emptyList()))
        check(m.toggleBleep(1, 1))
        check(m.bleeps.firstKey() <= 7180L && m.bleeps.lastEntry().value >= 8550L) { "${m.bleeps}" }
        // Cuts go by the recognizer's times, not the mended ones.
        val (ra, rb) = Subtitles.rawSpanMs(m.cues[0], 0)
        check(ra == 6880L && rb == 7980L) { "$ra-$rb" }
    }
}

/** The mended list is mended as it is, whatever the words: random lists (many collapsed, one-letter, digits, niqqud). */
class WordTimesFuzzTest {
    @Test
    fun repairingTwiceIsRepairingOnce() {
        var seed = 7
        fun rnd(): Double { seed = (seed * 1103515245 + 12345) and 0x7fffffff; return seed.toDouble() / 0x7fffffff }
        val texts = listOf("א", "כן", "למה", "שלום", "הגדולים", "לוחצים", ",", "x", "12", "הַגְּדוֹלִים")
        repeat(30_000) {
            val n = 1 + (rnd() * 7).toInt()
            var t = (rnd() * 1000).toLong()
            val ws = ArrayList<Triple<Long, Long, String>>()
            repeat(n) {
                val len = if (rnd() < 0.4) (rnd() * 3).toInt() * 20L else (rnd() * 600).toLong()
                ws += Triple(t, t + len, texts[(rnd() * texts.size).toInt()])
                t += len + if (rnd() < 0.5) 0 else (rnd() * 400).toLong()
            }
            val r1 = WordTimes.repair(ws)
            check(r1.size == n && WordTimes.repair(r1) == r1) { "not stable: $ws -> $r1" }
            check(r1.all { it.second >= it.first }) { "negative length: $ws" }
            // the bleep span of every word (its time, the recognizer's, the forward-only split) holds all three
            val f = WordTimes.repair(ws, false)
            r1.indices.forEach { i ->
                val tw = TimedWord(r1[i].first, r1[i].second, ws[i].first, ws[i].second, f[i].first, f[i].second)
                val (a, b) = Subtitles.bleepSpanMsOf(tw)
                check(a <= f[i].first && b >= f[i].second && a <= ws[i].first && b >= ws[i].second && a <= r1[i].first && b >= r1[i].second) { "the bleep span misses a split: $ws word $i" }
            }
        }
    }
}
