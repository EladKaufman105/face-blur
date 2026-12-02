package com.elad.faceblur.subs

import kotlin.math.abs

/** One recognized word with its time in ms of the whole sound, and its DTW times (also absolute) if the model has them. */
class RawWord(val startMs: Long, val endMs: Long, val text: String, val dtw: DtwSpan.Word? = null) {
    /** The same word [by] ms later (a chunk's words come back relative to its window). */
    fun shifted(by: Long): RawWord = if (by == 0L) this else RawWord(
        startMs + by, endMs + by, text,
        dtw?.let { DtwSpan.Word(it.first + by, it.last + by, if (it.comma >= 0) it.comma + by else -1) },
    )
}

/**
 * Joining the chunks' words (docs/specs/long-video.md, section 2). Each chunk gives the words it owns plus [LEAD_MS] of words
 * before its own start, in ms of the whole sound. The two chunks at a cut can time the same word differently (whisper's times
 * drift by hundreds of ms and cuts sit in pauses), so ownership by start alone could lose a word or double it: the lists are
 * reconciled at each cut instead (see [merge]). Inside one chunk nothing is ever dropped, so a quick "לא לא" stays. The sentences are
 * made from the joined list afterwards ([SubtitleEngine.sentences]), so one can span a cut by itself.
 */
object WordMerge {
    /** A word equal to one of the last words before the cut and starting within this of it is a double made at the cut. */
    const val DOUBLE_MS = 500L

    /** The next chunk's words count from this much before the end of the last word already kept. */
    const val CUT_BACK_MS = 150L

    /** Words this far before a chunk's own start are kept too, for the cut to be reconciled (the window reads 4 s of context). */
    const val LEAD_MS = 2000L

    /** How many of the last kept words a new chunk's first words are compared with. */
    private const val TAIL = 8

    /**
     * The words of [window] (relative to it, shifted by [windowStartMs]) that start in [ownStartMs - leadMs, ownEndMs): the chunk's own
     * words and the [leadMs] before them.
     */
    fun owned(window: List<RawWord>, windowStartMs: Long, ownStartMs: Long, ownEndMs: Long, leadMs: Long = LEAD_MS): List<RawWord> =
        window.map { it.shifted(windowStartMs) }.filter { it.startMs >= ownStartMs - leadMs && it.startMs < ownEndMs }

    /** Letters and digits only, lower case: "Hello," and "hello" are the same word. */
    fun norm(t: String) = t.filter { it.isLetterOrDigit() }.lowercase()

    /**
     * The chunks' [owned] lists in order, joined. Words of one chunk are all kept. A later chunk contributes only the words that start
     * after the end of the last kept word, minus [CUT_BACK_MS] (the chunk before already gave what came earlier), and not a word
     * equal (by [norm]) to one of the last kept words and starting within [DOUBLE_MS] of it (the same word timed differently).
     */
    fun merge(chunks: List<List<RawWord>>): List<RawWord> {
        val out = ArrayList<RawWord>()
        for (list in chunks) {
            val words = list.sortedBy { it.startMs }
            val from = out.lastOrNull()?.let { it.endMs - CUT_BACK_MS }
            val tail = out.takeLast(TAIL)
            for (w in words) {
                if (from != null && w.startMs < from) continue
                if (tail.isNotEmpty()) {
                    val n = norm(w.text)
                    if (n.isNotEmpty() && tail.any { norm(it.text) == n && abs(w.startMs - it.startMs) <= DOUBLE_MS }) continue
                }
                out += w
            }
        }
        return out
    }
}
