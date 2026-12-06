package com.elad.faceblur.subs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The plan that cuts a long sound for Whisper: ownership covers every instant once, the cuts go to quiet places, a short tail folds in. */
class ChunkPlanTest {
    private fun sec(s: Int) = s * 1000L

    /** An envelope of [totalMs] that is loud ([loud] dB) except at [quiet] stretches (ms range to dB). */
    private fun env(totalMs: Long, loud: Float = -20f, quiet: List<Pair<LongRange, Float>> = emptyList()): FloatArray =
        FloatArray((totalMs / 20).toInt()) { i ->
            val t = i * 20L
            quiet.firstOrNull { t in it.first }?.second ?: loud
        }

    @Test
    fun upToSixMinutesIsOneCallReadingAllOfIt() {
        val p = ChunkPlan.plan(sec(360), null)
        assertEquals(1, p.size)
        assertEquals(ChunkPlan.Chunk(0, Long.MAX_VALUE, 0, sec(360)), p[0])
        assertEquals(1, ChunkPlan.plan(sec(5), null).size)
        // One millisecond over: chunked.
        assertEquals(2, ChunkPlan.plan(sec(360) + 1, null).size)
    }

    @Test
    fun theSingleChunkOwnsEverythingWhateverTheLength() {
        val c = ChunkPlan.plan(sec(100), env(sec(100)))[0]
        assertEquals(0, c.ownStartMs)
        assertEquals(Long.MAX_VALUE, c.ownEndMs)
    }

    @Test
    fun everyInstantIsOwnedByExactlyOneChunk() {
        val r = Random(7)
        repeat(60) {
            val total = sec(361 + r.nextInt(20_000)) + r.nextInt(1000)
            val chunk = listOf(60, 120, 300)[r.nextInt(3)]
            val e = env(total, quiet = (1..40).map { k -> val a = r.nextLong(total - 1000); a..(a + 400) to -80f })
            val plan = ChunkPlan.plan(total, e, chunk)
            assertEquals(0, plan.first().ownStartMs)
            assertEquals(Long.MAX_VALUE, plan.last().ownEndMs)
            for (i in 0 until plan.size - 1) assertEquals("contiguous", plan[i].ownEndMs, plan[i + 1].ownStartMs)
            for (c in plan) {
                assertTrue(c.ownStartMs < (if (c.ownEndMs == Long.MAX_VALUE) total else c.ownEndMs))
                // 4 s of context each side, clamped to the sound.
                assertEquals(maxOf(0L, c.ownStartMs - 4000), c.readStartMs)
                assertEquals(if (c.ownEndMs == Long.MAX_VALUE) total else minOf(total, c.ownEndMs + 4000), c.readEndMs)
            }
            // Sampled: each millisecond has one owner.
            repeat(200) {
                val t = r.nextLong(total)
                assertEquals(1, plan.count { t >= it.ownStartMs && t < it.ownEndMs })
            }
            // No chunk much longer than asked: nominal plus the snap on both ends, a tail up to 20 s more.
            for (c in plan.dropLast(1)) assertTrue(c.ownMs <= sec(chunk + 2 * ChunkPlan.SNAP_SEC))
        }
    }

    @Test
    fun aTailUnderTwentySecondsJoinsThePreviousChunk() {
        val total = sec(300) * 2 + sec(10)
        val p = ChunkPlan.plan(total, null)
        assertEquals(2, p.size)
        assertEquals(sec(300), p[1].ownStartMs)
        assertEquals(total, p[1].readEnd())
        // Exactly twenty seconds stays a chunk.
        assertEquals(3, ChunkPlan.plan(sec(300) * 2 + sec(20), null).size)
    }

    private fun ChunkPlan.Chunk.readEnd() = readEndMs

    @Test
    fun aCutMovesToTheQuietestSpotWithinThreeSeconds() {
        val total = sec(700)
        // 300 s nominal; a 400 ms silence at 301.2..301.6 s.
        val e = env(total, quiet = listOf(301_200L..301_600L to -90f))
        val cut = ChunkPlan.plan(total, e)[1].ownStartMs
        assertTrue("cut $cut is in the silence", cut in 301_200L..301_600L)
        // The middle of the quietest 200 ms: a multiple of the envelope step.
        assertEquals(0, cut % 20)
    }

    @Test
    fun aQuietSpotBeyondThreeSecondsIsIgnored() {
        val total = sec(700)
        val e = env(total, quiet = listOf(304_000L..304_800L to -90f))
        assertEquals(sec(300), ChunkPlan.plan(total, e)[1].ownStartMs)
    }

    @Test
    fun withNothingQuietTheCutStaysWhereItWas() {
        val total = sec(700)
        assertEquals(sec(300), ChunkPlan.plan(total, env(total))[1].ownStartMs)
        // A dip of only 3 dB is not quiet.
        val dip = env(total, quiet = listOf(301_000L..301_600L to -23f))
        assertEquals(sec(300), ChunkPlan.plan(total, dip)[1].ownStartMs)
        assertEquals(sec(300), ChunkPlan.plan(total, null)[1].ownStartMs)
    }

    @Test
    fun ofTwoEquallyQuietSpotsTheNearerWins() {
        val total = sec(700)
        val e = env(total, quiet = listOf(298_000L..298_400L to -90f, 300_800L..301_200L to -90f))
        val cut = ChunkPlan.plan(total, e)[1].ownStartMs
        assertTrue("cut $cut", cut in 300_800L..301_200L)
    }

    @Test
    fun theLowRamRuleShortensTheChunk() {
        assertEquals(300, ChunkPlan.chunkSec(false, 512))
        assertEquals(120, ChunkPlan.chunkSec(true, 512))
        assertEquals(120, ChunkPlan.chunkSec(false, 128))
        val p = ChunkPlan.plan(sec(1000), null, ChunkPlan.CHUNK_SEC_LOW)
        assertEquals(9, p.size)
    }

    @Test
    fun aFailedChunkSplitsInHalvesDownToAMinute() {
        val total = sec(1000)
        val c = ChunkPlan.plan(total, null)[0] // 0..300 s
        val parts = ChunkPlan.split(c, env(total), total)!!
        assertEquals(2, parts.size)
        assertEquals(c.ownStartMs, parts[0].ownStartMs)
        assertEquals(parts[0].ownEndMs, parts[1].ownStartMs)
        assertEquals(c.ownEndMs, parts[1].ownEndMs)
        assertEquals(sec(150), parts[0].ownEndMs)
        // 120 s -> 60 + 60; 60 s -> can't.
        val c120 = ChunkPlan.Chunk(0, sec(120), 0, sec(124))
        val h = ChunkPlan.split(c120, null, total)!!
        assertEquals(sec(60), h[0].ownEndMs)
        assertNull(ChunkPlan.split(h[0], null, total))
        assertNull(ChunkPlan.split(ChunkPlan.Chunk(0, sec(75), 0, sec(79)), null, total))
        // The last chunk (open end) splits too.
        val last = ChunkPlan.plan(sec(700), null).last()
        val lp = ChunkPlan.split(last, null, sec(700))
        assertNotNull(lp)
        assertEquals(Long.MAX_VALUE, lp!![1].ownEndMs)
    }
}
