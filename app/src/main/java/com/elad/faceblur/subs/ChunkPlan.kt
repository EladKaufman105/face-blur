package com.elad.faceblur.subs

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * How a long sound is cut for Whisper (docs/specs/long-video.md, section 2). Whisper already works in independent 30 s windows
 * (`no_context`), so a chunk boundary is the same kind of boundary it has anyway: chunking changes the memory peak and nothing
 * else. Everything is in milliseconds (the sound is 16 samples a millisecond), so a word's time is exact across chunks.
 *
 * Chunk k reads [readStartMs, readEndMs): its own stretch plus [OVERLAP_SEC]/2 of context each side, and **owns** the words that
 * start in [ownStartMs, ownEndMs). The cuts are fixed by the plan before any Whisper call, so every word is owned by exactly one
 * chunk. The last chunk owns everything after its start. Pure, so it runs in the JVM unit tests.
 */
object ChunkPlan {
    /** Up to this long, one call, as before. */
    const val SINGLE_PASS_SEC = 360
    /** The chunk length: the peak is the model plus about 50 MB, and there is no gain beyond 5 minutes. */
    const val CHUNK_SEC = 300
    /** On a low-RAM device, or one whose heap is under [LOW_HEAP_MB]. */
    const val CHUNK_SEC_LOW = 120
    const val LOW_HEAP_MB = 256
    /** The context read around a chunk in all (4 s each side of a cut: at least 4 s of real context at every cut). */
    const val OVERLAP_SEC = 8
    /** A cut moves to the quietest 200 ms within this far of its nominal place. */
    const val SNAP_SEC = 3
    /** A shorter tail joins the previous chunk (Whisper makes up text on very short audio). */
    const val MIN_TAIL_SEC = 20
    /** After a memory failure a chunk is halved, down to this length. */
    const val MIN_CHUNK_SEC = 60
    /** The quietest 200 ms must be this far under the average of its neighbourhood to be a place to cut; else the cut stays nominal. */
    const val SNAP_MIN_DIP_DB = 6f
    /** Raised when the numbers above change: a journal made with another plan is not resumed. */
    const val VERSION = 1

    /** The plan's numbers as one string: a journal made with other numbers is not resumed (the plan it holds would not be the one this version makes). */
    val constants: String get() = "$VERSION|$SINGLE_PASS_SEC|$CHUNK_SEC|$OVERLAP_SEC|$SNAP_SEC|$MIN_TAIL_SEC|$MIN_CHUNK_SEC"

    private const val STEP_MS = PcmFile.STEP_MS
    private const val QUIET_STEPS = 10 // 200 ms

    /** One chunk of the plan (ms of the sound). */
    class Chunk(val ownStartMs: Long, val ownEndMs: Long, val readStartMs: Long, val readEndMs: Long) {
        val ownMs: Long get() = ownEndMs - ownStartMs
        override fun toString() = "own $ownStartMs..$ownEndMs read $readStartMs..$readEndMs"
        override fun equals(other: Any?) = other is Chunk && ownStartMs == other.ownStartMs && ownEndMs == other.ownEndMs &&
            readStartMs == other.readStartMs && readEndMs == other.readEndMs
        override fun hashCode() = ((ownStartMs * 31 + ownEndMs) * 31 + readStartMs).hashCode()
    }

    /** The chunk length for this device (seconds). */
    fun chunkSec(lowRam: Boolean, maxHeapMb: Long): Int = if (lowRam || maxHeapMb < LOW_HEAP_MB) CHUNK_SEC_LOW else CHUNK_SEC

    /**
     * The plan for a sound of [totalMs] with the 20 ms dB envelope [env] (null: cuts stay nominal).
     * Up to [SINGLE_PASS_SEC] it is one chunk reading all of it.
     */
    fun plan(totalMs: Long, env: FloatArray?, chunkSec: Int = CHUNK_SEC): List<Chunk> {
        if (totalMs <= SINGLE_PASS_SEC * 1000L) return listOf(Chunk(0, Long.MAX_VALUE, 0, totalMs))
        val len = chunkSec * 1000L
        val cuts = ArrayList<Long>()
        var k = 1
        while (k * len < totalMs) { cuts += snap(k * len, env, totalMs); k++ }
        // A tail under MIN_TAIL_SEC joins the chunk before it.
        while (cuts.isNotEmpty() && totalMs - cuts.last() < MIN_TAIL_SEC * 1000L) cuts.removeAt(cuts.size - 1)
        return fromCuts(cuts, totalMs)
    }

    /** The chunks that [cuts] (ms, ascending, inside the sound) make. */
    fun fromCuts(cuts: List<Long>, totalMs: Long): List<Chunk> {
        val ctx = OVERLAP_SEC * 500L
        val bounds = listOf(0L) + cuts
        return bounds.indices.map { i ->
            val a = bounds[i]
            val last = i == bounds.size - 1
            val b = if (last) Long.MAX_VALUE else bounds[i + 1]
            Chunk(a, b, max(0L, a - ctx), if (last) totalMs else min(totalMs, b + ctx))
        }
    }

    /**
     * [chunk] cut in two after a memory failure: the first part is half of it (at least [MIN_CHUNK_SEC]), cut at a quiet place.
     * Null when it can't be made shorter (the rest would be under [MIN_TAIL_SEC]).
     */
    fun split(chunk: Chunk, env: FloatArray?, totalMs: Long): List<Chunk>? {
        val end = if (chunk.ownEndMs == Long.MAX_VALUE) totalMs else chunk.ownEndMs
        val len = end - chunk.ownStartMs
        val half = max(MIN_CHUNK_SEC * 1000L, len / 2)
        if (len - half < MIN_TAIL_SEC * 1000L) return null
        val cut = snap(chunk.ownStartMs + half, env, totalMs).coerceIn(chunk.ownStartMs + MIN_CHUNK_SEC * 1000L / 2, end - MIN_TAIL_SEC * 1000L)
        val ctx = OVERLAP_SEC * 500L
        return listOf(
            Chunk(chunk.ownStartMs, cut, chunk.readStartMs, min(totalMs, cut + ctx)),
            Chunk(cut, chunk.ownEndMs, max(0L, cut - ctx), chunk.readEndMs),
        )
    }

    /**
     * The cut for a nominal place [nominalMs]: the middle of the quietest 200 ms within [SNAP_SEC] of it, if that is clearly quieter
     * than its surroundings, else [nominalMs]. Of equally quiet places the nearest wins.
     */
    fun snap(nominalMs: Long, env: FloatArray?, totalMs: Long): Long {
        if (env == null) return nominalMs
        val lo = max(0L, nominalMs - SNAP_SEC * 1000L) / STEP_MS
        val hi = (min(totalMs, nominalMs + SNAP_SEC * 1000L) / STEP_MS - QUIET_STEPS).coerceAtMost(env.size.toLong() - QUIET_STEPS)
        if (hi <= lo) return nominalMs
        val nomStep = nominalMs / STEP_MS - QUIET_STEPS / 2
        var best = -1L
        var bestDb = Double.MAX_VALUE
        var sumAll = 0.0
        var n = 0
        // A running sum over 10 steps.
        var run = 0.0
        for (j in 0 until QUIET_STEPS) run += env[(lo + j).toInt()]
        var i = lo
        while (i <= hi) {
            val m = run / QUIET_STEPS
            sumAll += m; n++
            if (m < bestDb - 1e-9 || (abs(m - bestDb) <= 1e-9 && abs(i - nomStep) < abs(best - nomStep))) { bestDb = m; best = i }
            if (i < hi) run += env[(i + QUIET_STEPS).toInt()] - env[i.toInt()]
            i++
        }
        if (best < 0 || sumAll / n - bestDb < SNAP_MIN_DIP_DB) return nominalMs
        return (best + QUIET_STEPS / 2) * STEP_MS
    }
}
