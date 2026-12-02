package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun coreGroupsAreTheFastestCoresFirst() {
        // OnePlus CPH2747: 2 x 4.61 GHz, 6 x 3.63 GHz.
        val oneplus = List(2) { 4_610_000L } + List(6) { 3_630_000L }
        assertEquals(listOf(2, 8), SpeedVariant.coreGroups(oneplus))
        assertEquals(listOf(1, 6, 8), SpeedVariant.coreGroups(listOf(3_300_000L) + List(5) { 3_000_000L } + List(2) { 2_200_000L }))
        assertEquals(emptyList<Int>(), SpeedVariant.coreGroups(emptyList()))
    }

    @Test
    fun aFullRunComparesFourSixEightAndTheFastestCoresOnly() {
        val v = SpeedVariant.list(8, 6, quick = false, groups = listOf(2, 8))
        val threads = v.filter { it.windowSec == 60 && it.mode == 2 && it.beam == 3 && it.cpu == null }.map { it.threads }.toSet()
        assertEquals(setOf(2, 4, 6, 8), threads)
        assertTrue(v.any { it.threads == 2 && it.label.contains("the 2 fastest cores only") })
        // All eight is every core, not "the fastest cores only".
        assertTrue(v.none { it.label.contains("the 8 fastest") })
    }

    @Test
    fun theCpuKernelsAreRunWithTheSameSettings() {
        val kernels = listOf("android_armv8.6_1", SpeedVariant.CPU_BASELINE, "android_armv9.0_1")
        val full = SpeedVariant.list(8, 6, quick = false, cpuVariants = kernels)
        assertEquals(kernels.toSet(), full.mapNotNull { it.cpu }.toSet())
        assertTrue(full.filter { it.cpu != null }.all { it.mode == 2 && it.threads == 6 && it.beam == 3 && it.windowSec == 60 })
        assertNull("the first run is on the kernels the app chose", full[0].cpu)
        // A quick run compares only with what the app had before.
        assertEquals(listOf(SpeedVariant.CPU_BASELINE), SpeedVariant.list(8, 6, quick = true, cpuVariants = kernels).mapNotNull { it.cpu })
        // The kernels in use are the first run, not a row of their own.
        assertFalse(SpeedVariant.list(8, 6, quick = false, cpuVariants = kernels, inUse = "android_armv8.6_1").any { it.cpu == "android_armv8.6_1" })
        // No variants (x86_64): nothing added.
        assertTrue(SpeedVariant.list(8, 6, quick = false).none { it.cpu != null })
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
