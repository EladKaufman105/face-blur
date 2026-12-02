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
    fun aWordStraddlingACutIsOwnedByTheChunkWhereItStarts() {
        val inA = listOf(w(299_800, 300_400, "straddle"))
        val inB = listOf(w(3_800, 4_400, "straddle"))
        val a = WordMerge.owned(inA, 0, 0, 300_000)
        val b = WordMerge.owned(inB, 296_000, 300_000, Long.MAX_VALUE)
        assertEquals(1, a.size)
        assertTrue(b.isEmpty())
    }

    @Test
    fun theChunksJoinInTimeOrder() {
        val m = WordMerge.merge(listOf(listOf(w(10, 20, "a"), w(30, 40, "b")), listOf(w(50, 60, "c")), listOf(w(70, 80, "d"))))
        assertEquals(listOf("a", "b", "c", "d"), m.map { it.text })
        // Given out of order they still come out in time order.
        assertEquals(listOf("c", "a"), WordMerge.merge(listOf(listOf(w(50, 60, "c")), listOf(w(10, 20, "a")))).map { it.text }.reversed())
    }

    @Test
    fun aDoubleAtACutIsDroppedButARealRepetitionIsKept() {
        val m = WordMerge.merge(listOf(listOf(w(1000, 1300, "שלום")), listOf(w(1200, 1500, "שלום"))))
        assertEquals(1, m.size)
        // The same word 700 ms later is a real repetition.
        assertEquals(2, WordMerge.merge(listOf(listOf(w(1000, 1300, "לא")), listOf(w(1700, 2000, "לא")))).size)
        // Different words close together stay.
        assertEquals(2, WordMerge.merge(listOf(listOf(w(1000, 1300, "a")), listOf(w(1100, 1500, "b")))).size)
    }
}
