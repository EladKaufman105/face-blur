package com.elad.faceblur.subs

import com.elad.faceblur.effects.HoldFrames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A frozen stretch (one long frame) is given again while a subtitle is on it (the same cases as the web's tests/cuehold.cjs). */
class HoldFramesTest {
    private val cue = listOf(1_200_000L to 1_600_000L)

    @Test
    fun onlyLongFramesWithASubtitle() {
        assertEquals(0, HoldFrames.times(1_000_000, 1_040_000, cue).size)
        assertEquals(0, HoldFrames.times(3_000_000, 5_000_000, cue).size)
        val at = HoldFrames.times(1_000_000, 2_000_000, cue)
        assertEquals(29, at.size)
        assertEquals(1_033_333L, at.first())
        assertTrue(at.last() < 2_000_000)
        assertTrue(at.toList().zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun thePlanNamesTheFrame() {
        val plan = HoldFrames.plan(longArrayOf(0, 40_000, 1_000_000, 2_000_000, 2_040_000), cue)
        assertEquals(setOf(1_000_000L), plan.keys)
    }
}
