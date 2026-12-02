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
 * Joining the chunks' words (docs/specs/long-video.md, section 2): each chunk gives the words it owns, in ms of the whole sound,
 * and the lists are joined in order. The sentences are made from the joined list afterwards ([SubtitleEngine.sentences]), so one
 * can span a cut by itself.
 */
object WordMerge {
    /** A word equal to the one before it and starting within this is a double made at a cut, and is dropped. */
    const val DOUBLE_MS = 300L

    /** The words of [window] (relative to it, shifted by [windowStartMs]) that start in [ownStartMs, ownEndMs). */
    fun owned(window: List<RawWord>, windowStartMs: Long, ownStartMs: Long, ownEndMs: Long): List<RawWord> =
        window.map { it.shifted(windowStartMs) }.filter { it.startMs >= ownStartMs && it.startMs < ownEndMs }

    /** All the chunks' [owned] words in time order, with a double at a cut dropped. */
    fun merge(chunks: List<List<RawWord>>): List<RawWord> {
        val all = chunks.flatten().sortedBy { it.startMs }
        val out = ArrayList<RawWord>(all.size)
        for (w in all) {
            val prev = out.lastOrNull()
            if (prev != null && prev.text == w.text && abs(w.startMs - prev.startMs) <= DOUBLE_MS) continue
            out += w
        }
        return out
    }
}
