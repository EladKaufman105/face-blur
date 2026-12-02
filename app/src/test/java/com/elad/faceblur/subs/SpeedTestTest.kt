package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestTest {
    private fun w(s: Long, t: String) = RawWord(s, s + 200, t)

    @Test
    fun agreementCountsEqualWordsNearInTimeAndTheirTimeDifferences() {
        val ref = listOf(w(1000, "a"), w(2000, "b"), w(3000, "c"), w(4000, "d"))
        val other = listOf(w(1100, "A,"), w(2300, "b"), w(3000, "x"), w(9000, "d"))
        val r = SpeedAgreement.compare(ref, other)
        // a and b match (case and punctuation ignored); c differs; d is 5 s away.
        assertEquals(50.0, r.equalPct, 1e-9)
        assertEquals(100L, r.medianMs)
        assertEquals(4, r.refWords)
    }

    @Test
    fun aRepeatedWordIsMatchedOnceByTime() {
        val ref = listOf(w(1000, "no"), w(1300, "no"))
        val other = listOf(w(1010, "no"))
        assertEquals(50.0, SpeedAgreement.compare(ref, other).equalPct, 1e-9)
    }

    @Test
    fun theVariantsStartWithWhatARunDoesToday() {
        val v = SpeedVariant.list(8, 6, quick = false)
        assertEquals(2, v[0].mode); assertEquals(6, v[0].threads); assertEquals(3, v[0].beam)
        assertTrue(v.any { it.mode == 1 && it.beam == 3 })
        assertTrue(v.any { it.beam == 1 && it.mode == 2 })
        assertTrue(v.any { it.windowSec == 10 && it.audioCtx > 0 })
        assertEquals(setOf(6, 4, 8), v.filter { it.windowSec == 60 && it.mode == 2 && it.beam == 3 }.map { it.threads }.toSet())
        assertTrue("quick is shorter", SpeedVariant.list(8, 6, quick = true).size < v.size)
        // Never more threads than cores.
        assertTrue(SpeedVariant.list(4, 2, false).all { it.threads <= 4 })
    }

    @Test
    fun theReportHasTheNumbersAndNoTranscript() {
        val rows = listOf(
            SpeedRow("m.bin", "today", 1500, 20_000, 15_000, 500, 35_500, 0.59, 900, 120, null),
            SpeedRow("m.bin", "beam 1", 1400, 20_000, 9_000, 500, 29_500, 0.49, 910, 118, SpeedAgreement.Result(97.5, 20, 80, 118, 120)),
            SpeedRow("m.bin", "bad", 0, 0, 0, 0, 0, 0.0, 0, 0, null, "OutOfMemoryError"),
        )
        val text = SpeedReport.format(listOf("Phone" to "Test Phone", "RAM" to "8000 MB"), rows)
        assertTrue(text.contains("Phone: Test Phone"))
        assertTrue(text.contains("== m.bin"))
        assertTrue(text.contains("speed 0.59"))
        assertTrue(text.contains("same as reference 97.5%"))
        assertTrue(text.contains("bad: failed: OutOfMemoryError"))
        assertFalse(text.contains("content://"))
    }
}
