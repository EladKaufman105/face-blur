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
 * Joining the chunks' words (docs/specs/long-video.md, section 2). The two chunks at a cut hear the same words with different
 * times (whisper's times drift by hundreds of ms and a cut sits in a pause), so ownership by start time alone could lose a word or
 * double it. Instead each chunk keeps ALL the words of its window from [LEAD_MS] before its own start to [TRAIL_MS] after its own
 * end (also in the journal), and the two lists are joined by aligning the words of the overlap by their text ([merge]). Inside one
 * chunk nothing is ever dropped, so a quick "לא לא" stays. Where nothing aligns both copies are kept: a doubled word is acceptable,
 * a lost one never is. The sentences are made from the joined list afterwards ([SubtitleEngine.sentences]).
 */
object WordMerge {
    /** The words kept before a chunk's own start and after its own end (the window reads 4 s of context each side). */
    const val LEAD_MS = 4000L
    const val TRAIL_MS = 4000L

    /** Two words of the overlap may match only if their starts are within this (a far pair of equal short words is not the same word). */
    const val MATCH_MS = 2500L

    /** One chunk's kept words: its own stretch [ownStartMs, ownEndMs) is the part the next chunks do not cover; the rest is overlap. */
    class Part(val ownStartMs: Long, val ownEndMs: Long, val words: List<RawWord>)

    /** The words of [window] (relative to it, shifted by [windowStartMs]) that a chunk keeps: from [LEAD_MS] before [ownStartMs] to [TRAIL_MS] after [ownEndMs]. */
    fun owned(window: List<RawWord>, windowStartMs: Long, ownStartMs: Long, ownEndMs: Long): List<RawWord> {
        val end = if (ownEndMs > Long.MAX_VALUE - TRAIL_MS) Long.MAX_VALUE else ownEndMs + TRAIL_MS
        return window.map { it.shifted(windowStartMs) }.sortedBy { it.startMs }.filter { it.startMs >= ownStartMs - LEAD_MS && it.startMs < end }
    }

    /** How many of [words] start inside the chunk's own stretch. */
    fun ownCount(words: List<RawWord>, ownStartMs: Long, ownEndMs: Long) = words.count { it.startMs >= ownStartMs && it.startMs < ownEndMs }

    /** Letters and digits only, lower case: "Hello," and "hello" are the same word. */
    fun norm(t: String) = t.filter { it.isLetterOrDigit() }.lowercase()

    private val PREFIXES = setOf('ו', 'ה', 'ב', 'כ', 'ל', 'מ', 'ש')

    /** The same word heard twice: equal text, or one has a Hebrew prefix letter or two more ("שלום" / "ושלום"). */
    fun sameWord(a: String, b: String): Boolean {
        val x = norm(a); val y = norm(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        val (long, short) = if (x.length >= y.length) x to y else y to x
        return short.length >= 2 && long.length - short.length in 1..2 && long.endsWith(short) && long.take(long.length - short.length).all { it in PREFIXES }
    }

    /** A pair whose time difference is further than this from the median difference of all pairs is not the same word: both copies stay. */
    const val DT_SPREAD_MS = 400L

    /**
     * The alignment of [a] and [b] by [sameWord] with starts within [MATCH_MS]: index pairs, in order. Of the longest alignments the one with the
     * smallest total time difference (so a repeated word pairs with its nearest copy), and then every pair whose time difference is more than
     * [DT_SPREAD_MS] from the median of all pairs is dropped: two different spoken words of a repeated word are not one word.
     */
    private fun align(a: List<RawWord>, b: List<RawWord>): List<Pair<Int, Int>> {
        val n = a.size; val m = b.size
        fun ok(i: Int, j: Int) = sameWord(a[i].text, b[j].text) && abs(a[i].startMs - b[j].startMs) <= MATCH_MS
        fun gain(i: Int, j: Int) = BIG - abs(a[i].startMs - b[j].startMs)
        val d = Array(n + 1) { LongArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            var best = maxOf(d[i + 1][j], d[i][j + 1])
            if (ok(i, j)) best = maxOf(best, d[i + 1][j + 1] + gain(i, j))
            d[i][j] = best
        }
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0; var j = 0
        while (i < n && j < m) {
            if (ok(i, j) && d[i][j] == d[i + 1][j + 1] + gain(i, j)) { out += i to j; i++; j++ } else if (d[i + 1][j] >= d[i][j + 1]) i++ else j++
        }
        if (out.isEmpty()) return out
        val dts = out.map { (x, y) -> b[y].startMs - a[x].startMs }.sorted()
        val med = if (dts.size % 2 == 1) dts[dts.size / 2] else (dts[dts.size / 2 - 1] + dts[dts.size / 2]) / 2
        return out.filter { (x, y) -> abs((b[y].startMs - a[x].startMs) - med) <= DT_SPREAD_MS }
    }

    /** Worth of one aligned pair: more than any total of time differences, so the number of pairs comes first. */
    private const val BIG = 10_000_000L

    private fun idSet() = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<RawWord, Boolean>())

    /**
     * The chunks' [Part]s in order, joined. The first gives the words that start in its own stretch. For each cut (the next part's own
     * start) the words of both parts within [LEAD_MS] before it and [TRAIL_MS] after it are aligned by text. The aligned pairs split the
     * overlap into gaps. Before the aligned pair nearest the cut the earlier part is the main source (its copy of a pair, unless that
     * starts at or after the cut: then the later part's, so the order stays right), from it on the later part is. A gap keeps ALL its main
     * source's words and the other part's words of the gap too: a word only one part heard is never lost, a word both heard in different
     * ways may be doubled.
     * Where nothing aligns, the earlier part's words after the cut and the later part's from [LEAD_MS] before it are all kept.
     */
    fun merge(rawParts: List<Part>): List<RawWord> {
        if (rawParts.isEmpty()) return emptyList()
        val parts = rawParts.map { Part(it.ownStartMs, it.ownEndMs, it.words.sortedBy { w -> w.startMs }) }
        var out = ArrayList<RawWord>()
        val first = parts[0]
        out += first.words.filter { it.startMs >= first.ownStartMs && it.startMs < first.ownEndMs }
        for (k in 1 until parts.size) {
            val a = parts[k - 1]; val b = parts[k]
            val cut = b.ownStartMs
            val ao = a.words.filter { it.startMs >= cut - LEAD_MS && it.startMs <= cut + TRAIL_MS }
            val bOwn = b.words.filter { it.startMs < b.ownEndMs }
            val bo = bOwn.filter { it.startMs >= cut - LEAD_MS && it.startMs <= cut + TRAIL_MS }
            val pairs = align(ao, bo)
            if (pairs.isEmpty()) {
                // Nothing to join on: keep both copies.
                out += ao.filter { it.startMs >= cut }
                out += bOwn.filter { it.startMs >= cut - LEAD_MS }
                continue
            }
            val jp = pairs.indices.minByOrNull { q -> minOf(abs(ao[pairs[q].first].startMs - cut), abs(bo[pairs[q].second].startMs - cut)) }!!
            // The earlier part's words of the overlap are replaced by the joined ones.
            val inA = idSet().also { s -> ao.forEach { s += it } }
            out = out.filterTo(ArrayList()) { it !in inA }
            var pa = -1; var pb = -1
            for (q in 0..pairs.size) {
                val na = if (q < pairs.size) pairs[q].first else ao.size
                val nb = if (q < pairs.size) pairs[q].second else bo.size
                val ag = ao.subList(pa + 1, na); val bg = bo.subList(pb + 1, nb)
                val (prim, sec) = if (q <= jp) ag to bg else bg to ag
                out += prim
                out += sec
                if (q < pairs.size) out += if (q < jp && ao[na].startMs < cut) ao[na] else bo[nb]
                pa = na; pb = nb
            }
            val inB = idSet().also { s -> bo.forEach { s += it } }
            out += bOwn.filter { it !in inB && it.startMs > cut + TRAIL_MS }
        }
        return out.sortedBy { it.startMs }
    }
}
