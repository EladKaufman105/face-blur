package com.elad.faceblur.audio

import com.elad.faceblur.gen.BleepConst
import com.elad.faceblur.subs.PcmFile
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How loud each bleep's beep is: as loud as the speech it replaces (RMS over the bleep and a short
 * window either side, times [BleepConst.BLEEP_SPEECH_GAIN], kept between [BleepConst.BLEEP_MIN_LEVEL]
 * and [BleepConst.BLEEP_MAX_LEVEL]), so a beep never jumps out of a quiet video. The web app's
 * `lib/voice.ts` (`bleepLevel`, `speechRms`) is the same formula; shared/vectors/bleep/level.json checks both.
 */
object BleepLevel {
    /** The beep's peak for speech of RMS [rms]. */
    fun level(rms: Float): Float {
        val v = rms * BleepConst.BLEEP_SPEECH_GAIN
        return if (v.isNaN() || v.isInfinite()) BleepConst.BLEEP_MIN_LEVEL
        else min(BleepConst.BLEEP_MAX_LEVEL, max(BleepConst.BLEEP_MIN_LEVEL, v))
    }

    /** The samples [from, to) of the window around a bleep ([startMs]..[endMs] and [BleepConst.BLEEP_WINDOW_S] either side) in a sound of [total] samples; null for none. */
    private fun window(rate: Int, total: Long, startMs: Long, endMs: Long): LongArray? {
        val w = BleepConst.BLEEP_WINDOW_S.toDouble()
        val i0 = max(0L, floor((startMs / 1000.0 - w) * rate).toLong())
        val i1 = min(total, ceil((endMs / 1000.0 + w) * rate).toLong())
        return if (i1 <= i0) null else longArrayOf(i0, i1)
    }

    /** The RMS of [x] (mono at [rate]) over [startMs]..[endMs] and the window either side (0 for no samples). */
    fun speechRms(x: FloatArray, rate: Int, startMs: Long, endMs: Long): Float {
        val r = window(rate, x.size.toLong(), startMs, endMs) ?: return 0f
        var e = 0.0
        for (i in r[0].toInt() until r[1].toInt()) e += x[i].toDouble() * x[i]
        return sqrt(e / (r[1] - r[0])).toFloat()
    }

    /** The same from a sound in a file: only the window is read (a bleep and 0.2 s either side), whatever the length of the sound. */
    fun speechRms(sound: PcmFile, startMs: Long, endMs: Long): Float {
        val r = window(sound.rate, sound.frames, startMs, endMs) ?: return 0f
        val x = sound.read(r[0], Math.toIntExact(r[1] - r[0]))
        var e = 0.0
        for (v in x) e += v.toDouble() * v
        return sqrt(e / x.size).toFloat()
    }

    /**
     * The level of each of [bleeps] (start and end in ms) from [x], the speech as it came, scaled by
     * [gain] (the makeup gain the sound gets before the bleep, 1 for none).
     */
    fun levels(x: FloatArray, rate: Int, bleeps: List<LongArray>, gain: Float = 1f): FloatArray =
        FloatArray(bleeps.size) { level(speechRms(x, rate, bleeps[it][0], bleeps[it][1]) * gain) }

    /** The same from a sound in a file (what the editor and the export hold). */
    fun levels(sound: PcmFile, bleeps: List<LongArray>, gain: Float = 1f): FloatArray =
        FloatArray(bleeps.size) { level(speechRms(sound, bleeps[it][0], bleeps[it][1]) * gain) }
}
