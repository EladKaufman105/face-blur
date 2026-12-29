package com.elad.faceblur.subs

import com.elad.faceblur.edit.SilenceFinder
import kotlin.math.max
import kotlin.math.min

/**
 * The word times of the small speech models ([EngineKind.looseTimes]). Measured against whisper.cpp's DTW times, their word starts
 * are off by a constant and their word ends are not reliable (more than a quarter of words come out under 60 ms). So the starts are
 * corrected by the constant, the ends come from the next word's start and the sound's envelope, and a bleep over such a word covers
 * from before its start to past the next word's start. Pure.
 */
object LooseTimes {
    /** What to add to a start: zipformer's come about 0.20 s late, tinyasr's about 0.18 s early. */
    fun startShiftMs(engine: EngineKind): Long = when (engine) {
        EngineKind.ZIPFORMER -> -200L
        EngineKind.TINYASR -> 180L
        EngineKind.WHISPER -> 0L
    }

    /** A bleep starts this long before the corrected start (90% of starts are within 0.14 s). */
    const val BLEEP_BEFORE_MS = 300L

    /** And ends this long past the next word's start, or past the end of the speech after it when no word follows. */
    const val BLEEP_AFTER_MS = 250L

    /** The least a bleep covers from the corrected start. */
    const val BLEEP_MIN_MS = 600L

    /** A word this close after another is not "the next word" (a doubled word at a chunk cut, two tokens on one frame). */
    private const val SAME_MS = 100L

    /** The longest the last word of the sound is taken to run when the sound never gets quiet. */
    private const val LAST_WORD_MS = 1500L
    private const val LAST_BLEEP_MS = 3000L

    /** This much quiet ends the speech of a word. */
    private const val QUIET_FRAMES = 10
    /** One step of the sound's envelope ([PcmFile.envelope]). */
    private const val STEP_MS = 20

    /** [words] with their starts corrected, never before 0, in time order. */
    fun correct(words: List<RawWord>, engine: EngineKind): List<RawWord> {
        val shift = startShiftMs(engine)
        return words.map { val s = max(0L, it.startMs + shift); RawWord(s, s, it.text) }.sortedBy { it.startMs }
    }

    /** Where the sound first stays quiet between [from] and [to] (ms), or null: it never does (or there is no envelope). */
    private fun quietFrom(envelope: FloatArray?, thr: Float, from: Long, to: Long): Long? {
        if (envelope == null || envelope.isEmpty()) return null
        var run = 0
        var i = (from / STEP_MS).toInt()
        val end = min(envelope.size.toLong(), to / STEP_MS + QUIET_FRAMES).toInt()
        while (i < end) {
            run = if (envelope[i] < thr) run + 1 else 0
            if (run >= QUIET_FRAMES) {
                val at = (i - QUIET_FRAMES + 1L) * STEP_MS
                return if (at < to) at else null
            }
            i++
        }
        return null
    }

    private fun threshold(envelope: FloatArray?) = if (envelope != null && envelope.isNotEmpty()) SilenceFinder.quietBelow(envelope) else 0f

    /** [words] (starts corrected, in order) with ends: the next word's start, or earlier where the sound goes quiet. */
    fun withEnds(words: List<RawWord>, envelope: FloatArray?, durationMs: Long): List<RawWord> {
        val thr = threshold(envelope)
        return words.mapIndexed { i, w ->
            val next = words.getOrNull(i + 1)?.startMs
            val limit = next ?: max(durationMs, w.startMs)
            val quiet = quietFrom(envelope, thr, w.startMs + SAME_MS, limit)
            val end = quiet ?: if (next != null) next else min(limit, w.startMs + LAST_WORD_MS)
            RawWord(w.startMs, max(w.startMs, end), w.text)
        }
    }

    /**
     * For each word of [starts] (ms, in order) the stretch a bleep over it covers: from [BLEEP_BEFORE_MS] before its start to
     * [BLEEP_AFTER_MS] past the next word's start; with no next word, past where the speech after it ends.
     */
    fun bleepSpans(starts: List<Long>, envelope: FloatArray?, durationMs: Long): List<Pair<Long, Long>> {
        val thr = threshold(envelope)
        var j = 0
        return starts.map { s ->
            while (j < starts.size && starts[j] <= s + SAME_MS) j++
            val next = starts.getOrNull(j)
            val to = next ?: max(
                quietFrom(envelope, thr, s + SAME_MS, s + LAST_BLEEP_MS) ?: min(max(durationMs, s), s + LAST_BLEEP_MS),
                starts.last(),
            )
            max(0L, s - BLEEP_BEFORE_MS) to max(to + BLEEP_AFTER_MS, s + BLEEP_MIN_MS)
        }
    }

    /**
     * Words from pieces of text with their start times (s), as the transducer gives them: a piece starting with "▁" or a space
     * starts a word.
     */
    fun groupTokens(tokens: Array<String>, seconds: FloatArray): List<RawWord> {
        val text = ArrayList<StringBuilder>()
        val at = ArrayList<Long>()
        var open = false
        for (i in tokens.indices) {
            val t = tokens[i]
            val starts = t.startsWith("▁") || t.startsWith(" ")
            val rest = t.trimStart(' ', '▁')
            if (starts) open = false
            if (rest.isEmpty()) continue
            if (!open) {
                text += StringBuilder()
                at += ((seconds.getOrElse(i) { seconds.lastOrNull() ?: 0f }) * 1000).toLong()
                open = true
            }
            text.last().append(rest)
        }
        return attachPunctuation(text.indices.map { RawWord(at[it], at[it], text[it].toString()) })
    }

    /** A "word" with no letter or digit goes onto the word before it; alone at the start it is dropped. */
    fun attachPunctuation(words: List<RawWord>): List<RawWord> {
        val out = ArrayList<RawWord>()
        for (w in words) {
            if (w.text.any { it.isLetterOrDigit() }) out += w
            else out.lastOrNull()?.let { p -> out[out.lastIndex] = RawWord(p.startMs, p.endMs, p.text + w.text) }
        }
        return out
    }
}
