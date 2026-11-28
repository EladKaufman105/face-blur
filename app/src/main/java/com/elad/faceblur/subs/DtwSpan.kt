package com.elad.faceblur.subs

import com.elad.faceblur.gen.BleepConst
import kotlin.math.max
import kotlin.math.min

/**
 * The stretch a bleep covers over a word, from the token-level DTW times of whisper.cpp (cross-attention alignment): the web
 * app's `dtwSpans` in lib/subtitles.ts; vectors: shared/vectors/words/dtw.json.
 *
 * Measured against a clip with the speaker's word marks: the DTW time of a word's first letter is 70-250 ms late, the last letter's is within
 * about 50 ms of the end, a comma token marks the end of the word before it, and a . ? ! token is 0.4-0.6 s late (never used).
 * So a span starts [BleepConst.DTW_LEAD_MS] before the first letter and ends [BleepConst.DTW_TAIL_MS] after the last letter (or at
 * the comma, if later), but at least [BleepConst.DTW_NEXT_GAP_MS] before the next word's first letter (and never closer than
 * [BleepConst.DTW_MIN_TAIL_MS] to the last letter).
 */
object DtwSpan {
    /** One word's DTW times (ms): [first] of its first letter, [last] of its last letter, [comma] of the comma ending it (-1: none). */
    class Word(val first: Long, val last: Long, val comma: Long = -1)

    /**
     * (token text, DTW time in ms or -1 for a token without one, such as a special token) of one word's tokens, in order. A token that
     * is half of a letter's bytes (decoded as U+FFFD) counts as a letter.
     */
    fun word(tokens: List<Pair<String, Long>>): Word? {
        val timed = tokens.filter { it.second >= 0 }
        val letters = timed.filter { (t, _) -> t.any { it.isLetterOrDigit() || it == '\uFFFD' } }
        if (letters.isEmpty()) return null
        val comma = timed.last().takeIf { it.first.trim().let { t -> t == "," || t == "،" } }?.second ?: -1L
        return Word(letters.first().second, max(letters.last().second, letters.first().second), comma)
    }

    /**
     * Sanity check of a word's DTW span [dtw] against the recognizer's own (repaired) word span [whisper]: when they overlap by less than
     * [BleepConst.DTW_MIN_OVERLAP_PERCENT] of the shorter one, DTW failed for this word, and the span is the union of [dtw] and [old]
     * (the span a bleep covered before DTW, which holds [whisper]); else it is [dtw].
     */
    fun checked(dtw: Pair<Long, Long>, whisper: Pair<Long, Long>, old: Pair<Long, Long>): Checked {
        val overlap = max(0L, min(dtw.second, whisper.second) - max(dtw.first, whisper.first))
        val shorter = min(dtw.second - dtw.first, whisper.second - whisper.first)
        if (overlap * 100 >= BleepConst.DTW_MIN_OVERLAP_PERCENT * shorter) return Checked(dtw.first, dtw.second, true)
        return Checked(min(dtw.first, old.first), max(dtw.second, old.second), false)
    }

    /** A word's bleep span [start]..[end] and whether it is a [trusted] DTW span (else the union of DTW and the old span). */
    class Checked(val start: Long, val end: Long, val trusted: Boolean)

    /** The span (start, end ms, before the bleep's pad) of each of [words] (in time order); null for a word without DTW times. */
    fun spans(words: List<Word?>): List<Pair<Long, Long>?> = words.mapIndexed { k, w ->
        if (w == null) return@mapIndexed null
        val start = max(0L, w.first - BleepConst.DTW_LEAD_MS)
        var end = max(w.last + BleepConst.DTW_TAIL_MS, w.comma)
        val next = words.getOrNull(k + 1)
        if (next != null) end = min(end, max(next.first - BleepConst.DTW_NEXT_GAP_MS, w.last + BleepConst.DTW_MIN_TAIL_MS))
        start to max(end, start + 1)
    }
}
