package com.elad.faceblur.effects

import android.content.Context
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.abs

/**
 * When a frame that stays on screen for long (a frozen stretch: the source has no frame there) is given again, so the subtitles
 * drawn on it can change in the middle. The same rule as the web's lib/holdframes.ts. Pure; times in microseconds.
 */
object HoldFrames {
    /** A frame that lasts this long or less is left alone. */
    const val LONG_US = 100_000L
    const val STEP_US = 33_333L

    /** The times (after [startUs]) at which a frame lasting until [endUs] is given again; none when no subtitle of [cues] (start, end) is in that time. */
    fun times(startUs: Long, endUs: Long, cues: List<Pair<Long, Long>>, stepUs: Long = STEP_US): LongArray {
        if (endUs - startUs <= LONG_US || cues.none { (a, b) -> a < endUs && b > startUs }) return LongArray(0)
        // (None right before the next frame.)
        return generateSequence(startUs + stepUs) { it + stepUs }.takeWhile { it <= endUs - stepUs / 2 }.toList().toLongArray()
    }

    /** For the video's frame [times]: each frame that is given again, with when. */
    fun plan(times: LongArray, cues: List<Pair<Long, Long>>, stepUs: Long = STEP_US): Map<Long, LongArray> {
        val out = HashMap<Long, LongArray>()
        for (i in 0 until times.size - 1) times(times[i], times[i + 1], cues, stepUs).let { if (it.isNotEmpty()) out[times[i]] = it }
        return out
    }
}

/** Gives the frames of [plan] ([HoldFrames.plan]) again at the times it says. Goes right before the subtitles. */
class HoldEffect(private val plan: Map<Long, LongArray>) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = HoldProgram(plan, useHdr)

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = plan.isEmpty()
}

/** The one output texture is handed on again, with a later time, each time the next effect gives it back; only then is a new frame asked for. */
private class HoldProgram(private val plan: Map<Long, LongArray>, useHdr: Boolean) : CopyProgram(useHdr) {
    private val starts = plan.keys.toLongArray().also { it.sort() }
    private val again = ArrayDeque<Long>()
    private var ended = false
    private var listener: GlShaderProgram.OutputListener? = null

    override fun setOutputListener(outputListener: GlShaderProgram.OutputListener) {
        listener = outputListener
        super.setOutputListener(outputListener)
    }

    /** The planned frame at [us] (a time may be off by a rounding). */
    private fun planned(us: Long): LongArray? {
        val k = starts.binarySearch(us)
        if (k >= 0) return plan[starts[k]]
        val at = -k - 1
        return listOfNotNull(starts.getOrNull(at - 1), starts.getOrNull(at)).firstOrNull { abs(it - us) <= 1000 }?.let { plan[it] }
    }

    override fun queueInputFrame(glObjectsProvider: GlObjectsProvider, inputTexture: GlTextureInfo, presentationTimeUs: Long) {
        again.clear()
        planned(presentationTimeUs)?.forEach { if (it > presentationTimeUs) again.addLast(it) }
        super.queueInputFrame(glObjectsProvider, inputTexture, presentationTimeUs)
    }

    override fun releaseOutputFrame(outputTexture: GlTextureInfo) {
        val next = again.removeFirstOrNull()
        if (next == null) {
            super.releaseOutputFrame(outputTexture)
            return
        }
        listener?.onOutputFrameAvailable(outputTexture, next)
        if (again.isEmpty() && ended) {
            ended = false
            super.signalEndOfCurrentInputStream()
        }
    }

    override fun signalEndOfCurrentInputStream() {
        // The end comes after the frames still to be given.
        if (again.isEmpty()) super.signalEndOfCurrentInputStream() else ended = true
    }

    override fun flush() {
        again.clear()
        ended = false
        super.flush()
    }
}
