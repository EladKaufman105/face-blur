package com.elad.faceblur.edit

import com.elad.faceblur.gen.CueConst
import kotlin.math.max
import kotlin.math.min

/**
 * When a subtitle made from recognized words appears and leaves (the web app's CUE TIMES section of lib/subtitles.ts; the constants are
 * [CueConst], from shared/subs/cues.json; both platforms run shared/vectors/subs/cues.json). It appears a little before the speech starts and
 * leaves a little before it ends. Where the speech starts and ends comes from the sound's 20 ms dB envelope (db; thr: the level under which a
 * step is quiet, [SilenceFinder.quietBelow]); the recognizer's word times are wrong both ways and only say where to look. A null or empty
 * envelope: the word times with fixed offsets.
 *
 * Display only. A cue's start and end are never read for a bleep: a bleep covers the words' own times ([Subtitles.bleepSpanMsOf]), which
 * this object never sees or changes. It is applied when the cues are made (and when a sentence is cut into pieces), not at render time, so a
 * cue the user moved keeps the time they gave it and a saved project is not rewritten.
 */
object CueHold {
    private const val STEP_MS = 20L

    /** Whether step [i] has speech in it: loud, or a quiet run too short to be a pause between loud steps (a stop consonant). */
    private fun voiced(db: FloatArray, thr: Float, i: Int): Boolean {
        if (i < 0 || i >= db.size) return false
        if (db[i] >= thr) return true
        var a = i
        var b = i
        while (a > 0 && db[a - 1] < thr && i - a < CueConst.CUE_PAUSE_STEPS) a--
        while (b < db.size - 1 && db[b + 1] < thr && b - i < CueConst.CUE_PAUSE_STEPS) b++
        return b - a + 1 < CueConst.CUE_PAUSE_STEPS && a > 0 && b < db.size - 1 && db[a - 1] >= thr && db[b + 1] >= thr
    }

    /**
     * When the speech of a word given at [start]..[end] really starts. Speech at [start]: back to the last pause, at most
     * [CueConst.CUE_BACK_MAX_MS] and not past [notBefore] (the words before ended there) unless the pause is found right there. Silence at
     * [start]: forward to the first speech, at most [CueConst.CUE_FORWARD_MAX_MS] and before [end]. The sound can't tell (no pause, nothing,
     * or no sound): [CueConst.CUE_UNSURE_LEAD_MS] before [start].
     */
    fun speechOnset(db: FloatArray?, thr: Float, start: Long, end: Long, notBefore: Long): Long {
        val unsure = start - CueConst.CUE_UNSURE_LEAD_MS
        if (db == null || db.isEmpty()) return unsure
        val k = (start / STEP_MS).toInt()
        if (voiced(db, thr, k)) {
            val low = max(max(notBefore, start - CueConst.CUE_BACK_MAX_MS), 0L)
            var j = k
            while (j > 0 && j * STEP_MS > low && voiced(db, thr, j - 1)) j--
            return if (j > 0 && !voiced(db, thr, j - 1)) j * STEP_MS else unsure
        }
        val limit = min(end, start + CueConst.CUE_FORWARD_MAX_MS)
        var j = k + 1
        while (j * STEP_MS < limit) {
            if (voiced(db, thr, j) && voiced(db, thr, j + 1)) return j * STEP_MS
            j++
        }
        return unsure
    }

    /**
     * When the speech of the last word ([lastStart]..[lastEnd]) really ends; [nextOnset]: where the next subtitle's speech starts. Speech at
     * [lastEnd]: on to the next pause, at most [CueConst.CUE_TAIL_MAX_MS]; no pause before the next speech: that is where it ends. Silence:
     * back to the last speech, at most [CueConst.CUE_BACK_MAX_MS] and after [lastStart]. The sound can't tell: [lastEnd].
     */
    fun speechEnd(db: FloatArray?, thr: Float, lastStart: Long, lastEnd: Long, nextOnset: Long?): Long {
        if (db == null || db.isEmpty()) return lastEnd + CueConst.CUE_NO_SOUND_TAIL_MS
        val low = thr - CueConst.CUE_END_DROP_DB
        if (nextOnset != null) {
            // A pause right before the next speech that began before the recognizer's end: the end is late, the speech stopped there.
            var p = Math.floorDiv(nextOnset, STEP_MS).toInt() - 1
            if (p >= 0 && !voiced(db, low, p)) {
                while (p > 0 && p * STEP_MS > lastStart && !voiced(db, low, p - 1)) p--
                if (p * STEP_MS > lastStart && p * STEP_MS < lastEnd && voiced(db, low, p - 1)) return p * STEP_MS
            }
        }
        val k = (max(0L, lastEnd - 1) / STEP_MS).toInt()
        if (voiced(db, low, k)) {
            val limit = min(lastEnd + CueConst.CUE_TAIL_MAX_MS, nextOnset ?: Long.MAX_VALUE)
            var j = k + 1
            while (j * STEP_MS < limit && voiced(db, low, j)) j++
            if (!voiced(db, low, j)) return j * STEP_MS
            // Speech all the way to the next subtitle's: one runs into the other.
            return if (nextOnset != null && j * STEP_MS >= nextOnset) nextOnset + CueConst.CUE_TRIM_MS else lastEnd
        }
        val floor = max(lastStart + CueConst.CUE_MIN_WORD_MS, lastEnd - CueConst.CUE_BACK_MAX_MS)
        var j = k - 1
        while (j >= 1 && (j + 1) * STEP_MS > floor) {
            if (voiced(db, low, j) && voiced(db, low, j - 1)) return (j + 1) * STEP_MS
            j--
        }
        return lastEnd
    }

    /** When a subtitle whose speech starts at [onset] appears; after the one that appeared at [prevStart], whose word started [wordGap] ms before its own. */
    fun appears(onset: Long, prevStart: Long? = null, wordGap: Long = 0): Long {
        val s = max(0L, onset - CueConst.CUE_LEAD_MS)
        return if (prevStart == null) s else max(s, prevStart + min(CueConst.CUE_STEP_APART_MS.toLong(), max(0L, wordGap)))
    }

    /**
     * When a subtitle that appeared at [start] and whose speech ends at [end] leaves; [nextStart]: when the next one appears (null: the
     * last). The cap comes last: it never passes the next one (cues are half-open, so touching ones do not overlap).
     */
    fun leaves(start: Long, end: Long, nextStart: Long?): Long {
        val e = max(end - CueConst.CUE_TRIM_MS, start + CueConst.CUE_MIN_SHOW_MS)
        if (nextStart == null) return max(e, start + CueConst.CUE_LAST_MIN_MS)
        return max(if (nextStart - e <= CueConst.CUE_JOIN_GAP_MS) nextStart else min(e, nextStart), start)
    }
}
