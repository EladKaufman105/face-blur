package com.elad.faceblur.subs

import com.elad.faceblur.gen.BleepConst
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
 * what it needs, but not into the next word. Same length and order.
 */
object WordTimes {
    private fun letters(text: String) = max(1, text.count { Character.isLetterOrDigit(it) })

    /** [words]: (start ms, end ms, text), in time order. */
    fun repair(words: List<Triple<Long, Long, String>>): List<Triple<Long, Long, String>> {
        val n = words.size
        val s = LongArray(n) { words[it].first }
        val e = LongArray(n) { words[it].second }
        val l = IntArray(n) { letters(words[it].third) }
        fun short(i: Int) = e[i] - s[i] < max(BleepConst.WORD_SHORT_FLOOR_MS, BleepConst.WORD_SHORT_MS_PER_LETTER * l[i])
        val out = words.toMutableList()
        var i = 0
        while (i < n) {
            if (!short(i)) { i++; continue }
            var j = i
            while (j + 1 < n && short(j + 1)) j++
            val a = s[i]
            var b = e[i]
            var lt = 0L
            for (m in i..j) { b = max(b, e[m]); lt += l[m] }
            var k = j
            if (b - a < BleepConst.WORD_NEED_MS_PER_LETTER * lt && k + 1 < n && s[k + 1] - b <= BleepConst.WORD_JOIN_GAP_MS) {
                k++; b = max(b, e[k]); lt += l[k]
            }
            if (b - a < BleepConst.WORD_NEED_MS_PER_LETTER * lt) b = max(b, min(a + BleepConst.WORD_NEED_MS_PER_LETTER * lt, if (k + 1 < n) s[k + 1] else Long.MAX_VALUE))
            var c = 0L
            var from = a
            for (m in i..k) {
                c += l[m]
                val to = a + (b - a) * c / lt
                out[m] = Triple(from, to, words[m].third)
                from = to
            }
            i = k + 1
        }
        return out
    }
}
