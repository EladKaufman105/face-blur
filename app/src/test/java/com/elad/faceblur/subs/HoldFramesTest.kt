package com.elad.faceblur.subs

import com.elad.faceblur.effects.HoldFrames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A frozen stretch (one long frame) is given again when a subtitle on it changes (the same cases as the web's tests/cuehold.cjs). */
class HoldFramesTest {
    private val cue = listOf(1_200_000L to 1_600_000L)

    @Test
    fun onlyLongFramesWhereASubtitleChanges() {
        assertEquals(0, HoldFrames.times(1_190_000, 1_230_000, cue, false).size)
        assertEquals(0, HoldFrames.times(3_000_000, 5_000_000, cue, false).size)
        assertEquals(listOf(1_200_000L, 1_600_000L), HoldFrames.times(1_000_000, 2_000_000, cue, false).toList())
        // One that is on all along changes nothing; with an effect it moves.
        assertEquals(0, HoldFrames.times(1_300_000, 1_500_000, cue, false).size)
        assertTrue(HoldFrames.times(1_300_000, 1_500_000, cue, true).size >= 5)
        // An hour of one picture with a short subtitle.
        assertTrue(HoldFrames.times(0, 3_600_000_000, cue, true).size < 20)
    }

    @Test
    fun theChangesAreKeptAndInOrder() {
        val two = listOf(1_200_000L to 1_600_000L, 1_603_000L to 1_900_000L)
        for (animated in listOf(false, true)) {
            val at = HoldFrames.times(1_000_000, 2_000_000, two, animated).toList()
            assertTrue(at.containsAll(listOf(1_200_000L, 1_600_000L, 1_603_000L, 1_900_000L)))
            assertTrue(at.zipWithNext().all { (a, b) -> b > a })
        }
    }

    /** A line appears inside a cut and is still on after it: it shows where the cut ends. */
    @Test
    fun aChangeInsideACutShowsAfterIt() {
        val cues = listOf(10_000_000L to 13_900_000L, 13_900_000L to 16_000_000L)
        val cuts = listOf(12_000_000L to 14_000_000L)
        assertEquals(listOf(13_900_000L, 14_000_000L, 16_000_000L), HoldFrames.times(10_000_000, 30_000_000, cues, false, cuts = cuts).toList())
        // Where the picture may stop, the last two are a step apart.
        val at = HoldFrames.plan(longArrayOf(10_000_000), 20_000_000, cues, false, cuts = cuts)[10_000_000L]!!.toList()
        for (stop in listOf(12_000_000L, 20_000_000L)) {
            val before = at.filter { it < stop }.takeLast(2)
            assertEquals(stop - HoldFrames.STEP_US, before[1])
            assertTrue(before[1] - before[0] <= HoldFrames.STEP_US)
        }
    }

    @Test
    fun thePlanNamesTheFrameAndCountsTheLastOne() {
        val times = longArrayOf(0, 40_000, 1_000_000, 2_000_000, 2_040_000)
        // The subtitle appears and leaves inside the frame of 1 s.
        assertEquals(setOf(1_000_000L), HoldFrames.plan(times, 2_080_000, cue, false).keys)
        assertEquals(listOf(3_000_000L, 5_000_000 - 2 * HoldFrames.STEP_US, 5_000_000 - HoldFrames.STEP_US), HoldFrames.plan(times, 5_000_000, listOf(2_030_000L to 3_000_000L), false)[2_040_000L]?.toList())
    }
}
