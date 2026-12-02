package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Joining the words of the chunks: nothing lost at a cut, doubles only where nothing aligns, times moved by the window's start. */
class WordMergeTest {
    private fun w(s: Long, e: Long, t: String, d: DtwSpan.Word? = null) = RawWord(s, e, t, d)
    private val CUT = 300_000L

    /** Two chunks with a cut at [CUT]: each gives what [WordMerge.owned] keeps of its window (absolute times, windowStart 0). */
    private fun two(a: List<RawWord>, b: List<RawWord>): List<RawWord> = WordMerge.merge(
        listOf(
            WordMerge.Part(0, CUT, WordMerge.owned(a, 0, 0, CUT)),
            WordMerge.Part(CUT, Long.MAX_VALUE, WordMerge.owned(b, 0, CUT, Long.MAX_VALUE)),
        ),
    )

    private fun texts(l: List<RawWord>) = l.map { it.text }

    @Test
    fun aWindowsWordsAreMovedByItsStart() {
        // Window read from 296 s; own 300..600 s. Words at window times 1 s (297 s), 5 s (301 s), 307 s (603 s).
        val win = listOf(w(1000, 1400, "a"), w(5000, 5400, "b"), w(307_000, 307_400, "c"))
        val got = WordMerge.owned(win, 296_000, 300_000, 600_000)
        assertEquals(listOf("a", "b", "c"), texts(got)) // the lead and the trail are kept
        assertEquals(301_000, got[1].startMs)
        assertEquals(301_400, got[1].endMs)
        // Far outside the lead and the trail: dropped.
        assertEquals(0, WordMerge.owned(listOf(w(100_000, 100_300, "far")), 0, 300_000, 600_000).size)
    }

    @Test
    fun theDtwTimesMoveToo_andTheAbsentCommaStaysAbsent() {
        val d = w(0, 100, "x", DtwSpan.Word(500, 900, -1)).shifted(10_000)
        assertEquals(10_500, d.dtw!!.first)
        assertEquals(10_900, d.dtw!!.last)
        assertEquals(-1, d.dtw!!.comma)
        val c = w(0, 100, "x", DtwSpan.Word(500, 900, 950)).shifted(10_000)
        assertEquals(10_950, c.dtw!!.comma)
        assertNull(w(0, 1, "y").shifted(5).dtw)
    }

    @Test
    fun theSameWordAtTheCutInBothChunksComesOutOnce() {
        assertEquals(1, two(listOf(w(300_000, 300_300, "cut")), listOf(w(300_000, 300_300, "cut"))).size)
        // A straddling word, each chunk with its own times.
        assertEquals(1, two(listOf(w(299_800, 300_400, "straddle")), listOf(w(299_850, 300_450, "straddle"))).size)
    }

    @Test
    fun scenario1_aWordAAndBDisagreeAboutIsNotLost() {
        // A has P 299.5-300.0 and W 300.0-300.3 (W is not A's: it starts at the cut); B has W 299.8-300.1 (before the cut, so not B's by start).
        val r = two(listOf(w(299_500, 300_000, "P"), w(300_000, 300_300, "W")), listOf(w(299_800, 300_100, "W")))
        assertEquals(listOf("P", "W"), texts(r))
    }

    @Test
    fun scenario2_aQuickRepeatAcrossTheCutKeepsBothWords() {
        val r = two(listOf(w(299_700, 300_050, "לא"), w(300_050, 300_300, "לא")), listOf(w(299_700, 300_050, "לא"), w(300_050, 300_300, "לא")))
        assertEquals(listOf("לא", "לא"), texts(r))
    }

    @Test
    fun scenario3_aLongEndOnAsLastWordDoesNotSwallowTheNextChunksWords() {
        // A's last owned word has an end stretched to the end of its window; B's words right after the cut must stay.
        val a = listOf(w(299_000, 299_400, "x"), w(299_600, 304_000, "stretched"))
        val b = listOf(w(299_600, 300_100, "stretched"), w(300_300, 300_600, "after1"), w(301_000, 301_300, "after2"))
        assertEquals(listOf("x", "stretched", "after1", "after2"), texts(two(a, b)))
    }

    @Test
    fun scenario4_aWordHeardWithAPrefixInOneChunkIsNotDoubled() {
        val r = two(listOf(w(299_600, 300_100, "שלום")), listOf(w(299_600, 300_100, "ושלום")))
        assertEquals(1, r.size)
    }

    @Test
    fun scenario4b_aGapOverHalfASecondBetweenTheTimesDoesNotDoubleIt() {
        val r = two(listOf(w(299_600, 300_100, "hello")), listOf(w(300_900, 301_300, "hello")))
        assertEquals(1, r.size)
    }

    @Test
    fun whenNothingAlignsBothCopiesAreKeptAndNothingIsLost() {
        // The chunks heard different words at the cut: all of them stay.
        val r = two(listOf(w(100_000, 100_300, "early"), w(300_100, 300_400, "alpha")), listOf(w(299_900, 300_200, "beta"), w(305_000, 305_300, "late")))
        assertEquals(setOf("early", "alpha", "beta", "late"), texts(r).toSet())
        assertEquals(texts(r).sortedBy { 0 }.size, r.size)
        assertTrue(r.zipWithNext().all { (x, y) -> x.startMs <= y.startMs })
    }

    @Test
    fun aWordOnlyOneWindowHeardIsNotLost() {
        val a = listOf(w(100_000, 100_300, "x"))
        val b = listOf(w(299_900, 300_200, "y")) // before the cut, only B heard it
        assertEquals(listOf("x", "y"), texts(two(a, b)))
        // Heard only by A, after the cut.
        assertEquals(listOf("x", "z"), texts(two(listOf(w(100_000, 100_300, "x"), w(301_000, 301_300, "z")), emptyList())))
    }

    @Test
    fun aQuickRepeatInsideOneChunkOrASinglePassIsKept() {
        val one = listOf(w(1000, 1250, "לא"), w(1250, 1500, "לא"))
        assertEquals(2, WordMerge.merge(listOf(WordMerge.Part(0, Long.MAX_VALUE, WordMerge.owned(one, 0, 0, Long.MAX_VALUE)))).size)
        // Inside the second chunk, after the cut.
        val a = listOf(w(100, 400, "a"))
        val b = listOf(w(305_000, 305_250, "לא"), w(305_250, 305_500, "לא"))
        assertEquals(3, two(a, b).size)
    }

    @Test
    fun threeChunksJoinInOrderAndEveryWordIsThereOnce() {
        val words = (0 until 120).map { w(it * 15_000L, it * 15_000L + 300, "w$it") }
        fun win(from: Long, to: Long) = words.filter { it.startMs >= from - 4000 && it.startMs < to + 4000 }
        val parts = listOf(
            WordMerge.Part(0, 600_000, WordMerge.owned(win(0, 600_000), 0, 0, 600_000)),
            WordMerge.Part(600_000, 1_200_000, WordMerge.owned(win(600_000, 1_200_000), 0, 600_000, 1_200_000)),
            WordMerge.Part(1_200_000, Long.MAX_VALUE, WordMerge.owned(win(1_200_000, Long.MAX_VALUE - 5000), 0, 1_200_000, Long.MAX_VALUE)),
        )
        assertEquals(words.map { it.text }, texts(WordMerge.merge(parts)))
    }

    @Test
    fun sameWordKnowsHebrewPrefixes() {
        assertTrue(WordMerge.sameWord("ושלום", "שלום"))
        assertTrue(WordMerge.sameWord("Hello,", "hello"))
        assertTrue(!WordMerge.sameWord("a", "ba"))
        assertTrue(!WordMerge.sameWord("כלב", "חתול"))
    }
}
