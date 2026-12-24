package com.elad.faceblur.ui

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The cover's asking for a redraw: never while the last one is still being decoded, and ever more patient. */
class RedrawTest {
    @Test
    fun itWaitsLongerEachTimeAndLeavesABufferingPlayerAlone() = runBlocking {
        val asked = ArrayList<Long>()
        var now = 0L
        askUntilDrawn(
            awaiting = { now < 100_000L },
            // Busy between 3 s and 15 s: nothing is asked then.
            buffering = { now in 3_000L..15_000L },
            ask = { asked += now },
            wait = { now += it },
        )
        assertEquals(listOf(0L, 18_000L, 24_000L, 36_000L, 60_000L, 108_000L).filter { it < 100_000L }, asked)
    }

    @Test
    fun theFirstAskIsAtOnceEvenWhileBuffering() = runBlocking {
        var asks = 0
        var waits = 0
        askUntilDrawn(awaiting = { waits < 1 }, buffering = { true }, ask = { asks++ }, wait = { waits++ })
        assertEquals(1, asks)
    }
}
