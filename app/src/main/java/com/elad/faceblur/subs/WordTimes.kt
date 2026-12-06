package com.elad.faceblur.subs

import com.elad.faceblur.edit.Cue
import com.elad.faceblur.edit.Subtitles
import com.elad.faceblur.edit.TimedWord
import com.elad.faceblur.gen.BleepConst
import java.util.TreeMap
import kotlin.math.max
import kotlin.math.min

/**
 * Recognized word times with the collapsed ones mended (the web app's `repairWordTimes` in lib/subtitles.ts; vectors:
 * shared/vectors/words/repair.json). whisper.cpp sometimes gives a word no length (start = end) and the next word the time of
 * both, so a bleep over the first would be empty and the speech would stay in the video.
 *
 * A word shorter than [BleepConst.WORD_SHORT_MS_PER_LETTER] per letter (and [BleepConst.WORD_SHORT_FLOOR_MS]) is collapsed; a run
 * of them and the word after (when it starts within [BleepConst.WORD_JOIN_GAP_MS] and the run has less than
 * [BleepConst.WORD_NEED_MS_PER_LETTER] per letter) share their time by letters. With no word after, the run's end is pushed out to
 * what it needs, but not into the next word. A word before them that is longer than [BleepConst.WORD_LONG_MS_PER_LETTER] per letter took their time: it
 * joins the sharing (backward). The passes repeat until nothing changes (a mended word can still be short for its
 * letters), so a mended list is mended as it is. Same length and order.
 *
 * Limit: a word that is short but not under the threshold (30 ms a letter) is not touched, so a bleep over it has only the pad
 * ([BleepConst.BLEEP_PAD_S]) to make up for times that are a little off.
 */
object WordTimes {
    /** The letters and digits of [text] by code point (a mark such as niqqud is none), at least 1; the web app's letterCount. */
    private fun letters(text: String) = max(1, text.codePoints().filter { Character.isLetterOrDigit(it) }.count().toInt())

    /** One pass over [s]/[e] (ms); whether anything changed. */
    private fun pass(s: LongArray, e: LongArray, l: IntArray, back: Boolean): Boolean {
        val n = s.size
        fun short(i: Int) = e[i] - s[i] < max(BleepConst.WORD_SHORT_FLOOR_MS, BleepConst.WORD_SHORT_MS_PER_LETTER * l[i])
        var changed = false
        var i = 0
        while (i < n) {
            if (!short(i)) { i++; continue }
            var j = i
            while (j + 1 < n && short(j + 1)) j++
            // The word before is long for its letters and ends where these start (or after): it took their time, so they share it backward too.
            val p = if (back && i > 0 && e[i - 1] - s[i - 1] > BleepConst.WORD_LONG_MS_PER_LETTER * l[i - 1] && s[i] - e[i - 1] <= BleepConst.WORD_JOIN_GAP_MS) i - 1 else i
            val a = s[p]
            var b = e[i]
            var lt = 0L
            for (m in p..j) { b = max(b, e[m]); lt += l[m] }
            var k = j
            if (b - a < BleepConst.WORD_NEED_MS_PER_LETTER * lt && k + 1 < n && s[k + 1] - b <= BleepConst.WORD_JOIN_GAP_MS) {
                k++; b = max(b, e[k]); lt += l[k]
            }
            if (b - a < BleepConst.WORD_NEED_MS_PER_LETTER * lt) b = max(b, min(a + BleepConst.WORD_NEED_MS_PER_LETTER * lt, if (k + 1 < n) s[k + 1] else Long.MAX_VALUE))
            var c = 0L
            var from = a
            for (m in p..k) {
                c += l[m]
                val to = a + (b - a) * c / lt
                if (s[m] != from || e[m] != to) changed = true
                s[m] = from
                e[m] = to
                from = to
            }
            i = k + 1
        }
        return changed
    }

    /**
     * [words]: (start ms, end ms, text), in time order. [back]: a long word before collapsed ones shares time with them (off: only the
     * word after does, the split a bleep must cover too, see [repairSaved]).
     */
    fun repair(words: List<Triple<Long, Long, String>>, back: Boolean = true): List<Triple<Long, Long, String>> {
        val s = LongArray(words.size) { words[it].first }
        val e = LongArray(words.size) { words[it].second }
        val l = IntArray(words.size) { letters(words[it].third) }
        var passes = 0
        while (passes++ < 32 && pass(s, e, l, back)) { /* until nothing changes */ }
        return words.mapIndexed { m, w -> if (s[m] == w.first && e[m] == w.second) w else Triple(s[m], e[m], w.third) }
    }

    /**
     * The words of [cues] (all of them together, in time order) mended in place, each moved word keeping what it was as its raw
     * time, and each stretch of [bleeps] (start, end ms) that mostly covered a word as it was (its old span) grown to cover the
     * word as mended as well. This is what a project saved before the repair gets when it is loaded. Returns the bleeps, sorted
     * and joined where they touch. A project already mended is not changed.
     */
    fun repairSaved(cues: List<Cue>, bleeps: List<LongArray>): List<LongArray> {
        val map = TreeMap<Long, Long>()
        for (b in bleeps) if (b.size == 2 && b[1] > b[0]) map[b[0]] = max(b[1], map[b[0]] ?: b[1])
        class Slot(val cue: Cue, val at: Int, val word: TimedWord, val text: String)
        val slots = ArrayList<Slot>()
        for (c in cues) {
            val w = c.words ?: continue
            val src = Subtitles.words(c.srcText)
            if (w.size == src.size) w.forEachIndexed { i, t -> slots += Slot(c, i, t, src[i]) }
        }
        slots.sortBy { it.word.startMs }
        val input = slots.map { Triple(it.word.startMs, it.word.endMs, it.text) }
        val fixed = repair(input)
        val fwd = repair(input, false)
        val grown = ArrayList<LongArray>()
        val newWords = HashMap<Cue, Array<TimedWord?>>()
        slots.forEachIndexed { k, sl ->
            val (s, e) = fixed[k].first to fixed[k].second
            val old = sl.word
            if (s == old.startMs && e == old.endMs && fwd[k].first == s && fwd[k].second == e) return@forEachIndexed
            val oldSpan = Subtitles.bleepSpanMsOf(old) // as the old app's bleep covered it (its time and, if kept, the raw one)
            val tw = TimedWord(
                s, e, min(old.rawStartMs, old.startMs), max(old.rawEndMs, old.endMs),
                min(old.fwdStartMs, fwd[k].first), max(old.fwdEndMs, fwd[k].second),
                old.dtwStartMs, old.dtwEndMs, old.dtwTrusted,
            )
            newWords.getOrPut(sl.cue) { arrayOfNulls(sl.cue.words!!.size) }[sl.at] = tw
            if (Subtitles.bleepCovers(map, oldSpan.first, oldSpan.second)) Subtitles.bleepSpanMsOf(tw).let { grown += longArrayOf(it.first, it.second) }
        }
        for ((c, repl) in newWords) c.words = c.words!!.mapIndexed { i, w -> repl[i] ?: w }
        val all = (map.entries.map { longArrayOf(it.key, it.value) } + grown).sortedBy { it[0] }
        val out = ArrayList<LongArray>()
        for (b in all) {
            val last = out.lastOrNull()
            if (last != null && b[0] <= last[1]) last[1] = max(last[1], b[1]) else out += longArrayOf(b[0], b[1])
        }
        return out
    }
}
