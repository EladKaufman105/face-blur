package com.elad.faceblur.subs

import kotlin.math.roundToInt

/**
 * When a subtitle run is long enough to warn about, and when it is refused (docs/specs/long-video.md, section 5). Pure: the numbers
 * are in [Limits] (one object, easy to move after a run on a real phone) and the screens only turn a [Verdict] into words.
 */
object LongVideoPolicy {
    object Limits {
        /** Warn when the run is estimated at this many minutes or more (about a 15 minute video on a typical phone). */
        const val WARN_MIN = 10
        /** Refuse a sound longer than this many hours. */
        const val MAX_AUDIO_H = 4
        /** Refuse a run estimated at more than this many hours (under the system's 6 hour limit for the service). */
        const val MAX_ESTIMATE_H = 5
        /** Whisper's seconds-of-work factor for the chunk overlap and the joins (3%). */
        const val OVERHEAD = 1.03
        /** Seconds the decode takes per second of sound (a guess until the speed test has numbers from phones). */
        const val DECODE_PER_SEC = 0.02
    }

    sealed class Verdict {
        /** Short: start with no card. */
        object Go : Verdict()
        /** Long: ask first. [estimateSec] is the whole run, [audioSec] the sound. */
        class Warn(val audioSec: Long, val estimateSec: Long) : Verdict() {
            val estimateMin: Int get() = minutes(estimateSec)
        }
        /** Refused, with the numbers the message names. */
        class Block(val reason: Reason, val audioSec: Long, val estimateSec: Long, val limitSec: Long, val needBytes: Long = 0, val freeBytes: Long = 0) : Verdict()
    }

    enum class Reason { AUDIO_TOO_LONG, ESTIMATE_TOO_LONG, STORAGE }

    /** Seconds the whole run takes: the recognition at [speed] (work per second of sound, learned per model) plus the decode. */
    fun estimateSec(audioSec: Long, speed: Float): Long =
        (audioSec * speed * Limits.OVERHEAD + audioSec * Limits.DECODE_PER_SEC).roundToInt().toLong()

    /** Whole minutes of [sec], rounded, at least 1. */
    fun minutes(sec: Long): Int = ((sec + 30) / 60).toInt().coerceAtLeast(1)

    /** [sec] as whole hours and minutes (rounded to the minute). */
    fun hm(sec: Long): Pair<Int, Int> { val m = ((sec + 30) / 60).toInt(); return m / 60 to m % 60 }

    /**
     * What to do for a sound of [audioSec] seconds at [speed], with [freeBytes] free in the cache folder (pass [Long.MAX_VALUE] when
     * unknown). The checks go in the order of the spec: the sound's length, the estimate, the storage; then the warning.
     */
    fun check(audioSec: Long, speed: Float, freeBytes: Long = Long.MAX_VALUE): Verdict {
        val est = estimateSec(audioSec, speed)
        if (audioSec > Limits.MAX_AUDIO_H * 3600L) return Verdict.Block(Reason.AUDIO_TOO_LONG, audioSec, est, Limits.MAX_AUDIO_H * 3600L)
        if (est > Limits.MAX_ESTIMATE_H * 3600L) {
            // The longest sound this phone can do in the time: the estimate is linear in the length.
            val per = est.toDouble() / audioSec.coerceAtLeast(1)
            return Verdict.Block(Reason.ESTIMATE_TOO_LONG, audioSec, est, (Limits.MAX_ESTIMATE_H * 3600L / per).toLong())
        }
        val frames = audioSec * PcmFile.RATE
        if (!PcmFile.enoughSpace(freeBytes, frames)) {
            return Verdict.Block(Reason.STORAGE, audioSec, est, 0, PcmFile.bytesFor(frames) * 3 / 2, freeBytes)
        }
        return if (est >= Limits.WARN_MIN * 60L) Verdict.Warn(audioSec, est) else Verdict.Go
    }
}
