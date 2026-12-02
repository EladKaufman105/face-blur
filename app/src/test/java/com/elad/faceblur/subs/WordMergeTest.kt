package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Joining the words of the chunks: nothing lost or doubled at a cut, times moved by the window's start. */
class WordMergeTest {
    private fun w(s: Long, e: Long, t: String, d: DtwSpan.Word? = null) = RawWord(s, e, t, d)

    @Test
    fun aWindowsWordsAreMovedByItsStartAndOnlyTheOwnedOnesStay() {
        // Window read from 296 s; own 300..600 s. Words at window times 1 s (297 s, context), 5 s (301 s), 307 s (603 s, context).
        val win = listOf(w(1000, 1400, "a"), w(5000, 5400, "b"), w(307_000, 307_400, "c"))
        val got = WordMerge.owned(win, 296_000, 300_000, 600_000)
        assertEquals(listOf("b"), got.map { it.text })
        assertEquals(301_000, got[0].startMs)
        assertEquals(301_400, got[0].endMs)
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
    fun aWordStartingExactlyAtACutIsOwnedByTheLaterChunkOnly() {
        // Window A reads 0..304 s and owns ..300 s; window B reads 296.. and owns 300 s..: both see the word at 300 s.
        val inA = listOf(w(300_000, 300_300, "cut"))
        val inB = listOf(w(4_000, 4_300, "cut"))
        val a = WordMerge.owned(inA, 0, 0, 300_000)
        val b = WordMerge.owned(inB, 296_000, 300_000, Long.MAX_VALUE)
        assertTrue(a.isEmpty())
        assertEquals(1, b.size)
        assertEquals(1, WordMerge.merge(listOf(a, b)).size)
    }

    @Test
    fun aWordStraddlingACutComesOutOnce() {
        val inA = listOf(w(299_800, 300_400, "straddle"))
        val inB = listOf(w(3_800, 4_400, "straddle"))
        val a = WordMerge.owned(inA, 0, 0, 300_000)
        val b = WordMerge.owned(inB, 296_000, 300_000, Long.MAX_VALUE)
        assertEquals(1, WordMerge.merge(listOf(a, b)).size)
    }

    @Test
    fun theTwoWindowsDisagreeLater_theWordIsInTheEarlierChunkOnly_andComesOutOnce() {
        // A hears "cut" at 299.9 s (owned by A); B hears the same word at 300.4 s (drifted 500 ms later): one word.
        val a = WordMerge.owned(listOf(w(299_900, 300_200, "cut")), 0, 0, 300_000)
        val b = WordMerge.owned(listOf(w(4_400, 4_700, "cut")), 296_000, 300_000, Long.MAX_VALUE)
        assertEquals(listOf(299_900L), WordMerge.merge(listOf(a, b)).map { it.startMs })
    }

    @Test
    fun theTwoWindowsDisagreeEarlier_theWordIsInTheLaterChunkOnly_andComesOutOnce() {
        // A hears the word at 300.2 s (not A's: starts at or after the cut), B hears it at 299.8 s (before the cut, so not B's by start):
        // by start alone nobody owns it. B's lead gives it, once.
        val a = WordMerge.owned(listOf(w(290_000, 290_300, "before"), w(300_200, 300_500, "cut")), 0, 0, 300_000)
        val b = WordMerge.owned(listOf(w(3_800, 4_100, "cut"), w(6_000, 6_300, "after")), 296_000, 300_000, Long.MAX_VALUE)
        assertEquals(listOf("before", "cut", "after"), WordMerge.merge(listOf(a, b)).map { it.text })
    }

    @Test
    fun aWordInOneWindowOnlyIsNotLost() {
        val a = WordMerge.owned(listOf(w(100_000, 100_300, "x")), 0, 0, 300_000)
        val b = WordMerge.owned(listOf(w(3_900, 4_200, "y")), 296_000, 300_000, Long.MAX_VALUE) // 299.9 s, before the cut
        assertEquals(listOf("x", "y"), WordMerge.merge(listOf(a, b)).map { it.text })
    }

    @Test
    fun aQuickRepeatInsideOneChunkOrASinglePassIsKept() {
        // "לא לא": two words 250 ms each, back to back.
        val one = listOf(w(1000, 1250, "לא"), w(1250, 1500, "לא"))
        assertEquals(2, WordMerge.merge(listOf(one)).size)
        assertEquals(2, WordMerge.owned(one, 0, 0, Long.MAX_VALUE).let { WordMerge.merge(listOf(it)) }.size)
        // And inside the second chunk, after the cut.
        val a = listOf(w(100, 400, "a"))
        val b = listOf(w(5000, 5250, "לא"), w(5250, 5500, "לא"))
        assertEquals(3, WordMerge.merge(listOf(a, b)).size)
    }

    @Test
    fun theChunksJoinInTimeOrder() {
        val m = WordMerge.merge(listOf(listOf(w(10, 20, "a"), w(30, 40, "b")), listOf(w(50, 60, "c")), listOf(w(70, 80, "d"))))
        assertEquals(listOf("a", "b", "c", "d"), m.map { it.text })
    }

    @Test
    fun aDoubleAtACutIsDroppedButARealRepetitionIsKept() {
        val m = WordMerge.merge(listOf(listOf(w(1000, 1300, "שלום")), listOf(w(1200, 1500, "שלום"))))
        assertEquals(1, m.size)
        // The same word 700 ms later is a real repetition.
        assertEquals(2, WordMerge.merge(listOf(listOf(w(1000, 1300, "לא")), listOf(w(1700, 2000, "לא")))).size)
        // Different words close together stay.
        assertEquals(2, WordMerge.merge(listOf(listOf(w(1000, 1300, "a")), listOf(w(1200, 1500, "b")))).size)
    }
}
