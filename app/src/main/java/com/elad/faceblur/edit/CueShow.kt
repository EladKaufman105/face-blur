package com.elad.faceblur.edit

import com.elad.faceblur.gen.CueConst
import kotlin.math.max
import kotlin.math.min

/** The project's two display settings for subtitles: everything moved by [shiftMs] (negative: earlier), and [noGaps] between them. */
data class SubTiming(val shiftMs: Int = 0, val noGaps: Boolean = false, /** A shift or "no gaps" was set at some time (it stays set): the masking then looks further for hand-made lines ([com.elad.faceblur.subs.Align.analyse]). */ val moved: Boolean = false) {
    val isDefault get() = shiftMs == 0 && !noGaps

    companion object {
        /** A shift in range and on the slider's steps. */
        fun snapShift(ms: Float): Int {
            val step = CueConst.CUE_SHIFT_STEP_MS
            return (Math.round(ms / step) * step).coerceIn(-CueConst.CUE_SHIFT_MAX_MS, CueConst.CUE_SHIFT_MAX_MS)
        }
    }
}

/** When a subtitle shows: [startMs]..[endMs]; [sayEndMs]: where it would leave without "no gaps" (the effects spread its words up to there). */
data class ShownCue(val startMs: Long, val endMs: Long, val sayEndMs: Long)

/**
 * Stored subtitle times -> shown ones (the web's `shownTimes` in lib/subtitles.ts; vectors: shared/vectors/subs/timing.json). Display only:
 * cues, words and bleeps keep the stored times, so nothing that decides what is bleeped, masked or cut reads anything made here. The shift
 * and the gaps are counted in the cut video's time (what the viewer watches), so a cut never eats a shift and a gap across a cut is as short
 * as it looks. With no shift and gaps allowed, everything is the stored time exactly.
 */
class CueShow(removed: List<LongArray>, private val timing: SubTiming, private val videoEndMs: Long) {
    private val cuts = removed.filter { it.size == 2 && it[1] > it[0] }.sortedBy { it[0] }

    /** [t] in the cut video (a time inside a cut: where the cut was). */
    private fun kept(t: Long): Long {
        var out = t
        for (c in cuts) {
            if (t <= c[0]) break
            out -= min(t, c[1]) - c[0]
        }
        return out
    }

    /** The source time of [k] in the cut video; at a cut's place: after it ([after]) or before it. */
    private fun source(k: Long, after: Boolean): Long {
        var t = k
        for (c in cuts) if (if (after) t >= c[0] else t > c[0]) t += c[1] - c[0] else break
        return t
    }

    /** Where the sound of stored time [t] shows. */
    fun point(t: Long): Long = if (timing.shiftMs == 0) t else source(max(0L, kept(t) + timing.shiftMs), true)

    /** The stored time that shows at [t] (a time the person chose on screen: the playhead, a dragged edge). [end]: it is an end. */
    fun stored(t: Long, end: Boolean = false): Long = if (timing.shiftMs == 0) t else source(max(0L, kept(t) - timing.shiftMs), !end)

    /**
     * The latest stored times a line made or retimed by hand may take, so that it is in the video at any shift (one stored past the end
     * would be gone once the shift is taken off): [latestStart] leaves [room] before the end, [latestEnd] is the stored time that shows there.
     */
    fun latestStart(room: Long): Long = source(max(0L, kept(videoEndMs) - room), true)

    fun latestEnd(): Long = if (timing.shiftMs == 0) videoEndMs else max(videoEndMs, source(max(0L, kept(videoEndMs) - timing.shiftMs), false))

    /**
     * The shown times of subtitles with the stored [times] (start to end, in order of start). One cut out of the video entirely stays as
     * stored (it shows nowhere). A shift never takes one before the video's start or past its end so far that it is gone, or over its
     * neighbor: those keep at least [CueConst.CUE_LAST_MIN_MS] and push each other.
     */
    fun times(times: List<Pair<Long, Long>>): List<ShownCue> {
        val out = times.map { ShownCue(it.first, it.second, it.second) }.toMutableList()
        if (timing.isDefault) return out
        val live = times.indices.filter { kept(times[it].second) > kept(times[it].first) }
        val n = live.size
        val a = LongArray(n) { kept(times[live[it]].first) }
        val b = LongArray(n) { kept(times[live[it]].second) }
        val shift = timing.shiftMs.toLong()
        val x = LongArray(n) { a[it] + shift }
        val y = LongArray(n) { b[it] + shift }
        val keep = LongArray(n) { min(b[it] - a[it], CueConst.CUE_LAST_MIN_MS.toLong()) }
        for (i in 0 until n) {
            if (x[i] < 0) x[i] = 0
            if (i > 0 && a[i] >= b[i - 1] && x[i] < y[i - 1]) x[i] = y[i - 1]
            y[i] = max(y[i], x[i] + keep[i])
        }
        if (shift > 0) {
            val last = max(kept(videoEndMs), b.maxOrNull() ?: 0L)
            // (One that ends past the video, a line made by hand near the end, still starts inside it.)
            val edge = if (videoEndMs > 0) kept(videoEndMs) else last
            for (i in n - 1 downTo 0) {
                x[i] = min(x[i], max(a[i], edge - keep[i]))
                y[i] = min(y[i], last)
                if (i + 1 < n && b[i] <= a[i + 1] && y[i] > x[i + 1]) {
                    y[i] = x[i + 1]
                    x[i] = max(0L, min(x[i], y[i] - keep[i]))
                }
            }
        }
        for (i in 0 until n) {
            var end = y[i]
            // No gaps: until the next one appears, unless there was a real silence between them.
            if (timing.noGaps && i + 1 < n && a[i + 1] - b[i] < CueConst.CUE_NO_GAP_MS) end = max(end, x[i + 1])
            val (s0, e0) = times[live[i]]
            out[live[i]] = ShownCue(
                if (x[i] == a[i]) s0 else source(x[i], true),
                if (end == b[i]) e0 else source(end, false),
                if (y[i] == b[i]) e0 else source(y[i], false),
            )
        }
        return out
    }

    /**
     * The shown word times of a subtitle shown as [s], from its words' stored reveal times [us] (µs, [CueHold.revealStarts]): moved with the
     * shift and kept inside the subtitle, in order; words pushed against its end still get a moment each.
     */
    fun words(us: LongArray, s: ShownCue): LongArray {
        if (timing.shiftMs == 0) return us
        val n = us.size
        val from = s.startMs * 1000
        val show = min(CueConst.CUE_MIN_WORD_MS * 1000L, max(0L, s.endMs * 1000 - from) / max(1, n))
        val out = LongArray(n) { max(from, point(us[it] / 1000) * 1000 + us[it] % 1000) }
        var top = s.sayEndMs * 1000 - show
        for (i in n - 1 downTo 1) {
            out[i] = max(from, min(out[i], top))
            top = out[i] - show
        }
        return out
    }
}
