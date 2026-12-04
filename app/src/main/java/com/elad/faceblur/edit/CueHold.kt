package com.elad.faceblur.edit

import kotlin.math.max
import kotlin.math.min

/**
 * How long a subtitle stays on screen, for subtitles made from recognized words (the web app's `holdEnd` / `wordsToCues` in lib/subtitles.ts).
 *
 * Whisper's word ends come early and the first word of a phrase often starts late, so a cue that ends at its last word's end and starts at
 * its first word's start leaves the screen blank for 1.0 to 1.5 s where the speech pauses for 0.3 to 0.5 s (measured on a 71 s Hebrew voiceover).
 *
 * Display only. A cue's start and end are never read for a bleep: a bleep covers the words' own times ([Subtitles.bleepSpanMsOf]), which
 * this object never sees or changes. It is applied when the cues are made (and when a sentence is cut into pieces), not at render time, so a
 * cue the user moved keeps the time they gave it and a saved project is not rewritten.
 */
object CueHold {
    /** A gap to the next cue shorter than this is closed: the cue stays until the next one starts (pauses of 0.3 to 0.5 s are the speech's own; a gap of 1 s or more is a real pause). */
    const val JOIN_GAP_MS = 1000L

    /** After the last word, when there is no close next cue: how long the cue stays (the recognizer's word ends come early by about this much). */
    const val TAIL_MS = 500L

    /** At least this long on screen (as before). */
    const val MIN_SHOW_MS = 800L

    /** The most a cue is started before its first word: the real pauses are 0.3 to 0.5 s, the first word is late by up to this much. */
    const val LEAD_MAX_MS = 600L

    /** The most the sound's speech after the last word is followed (the recognizer's word ends come early, speech goes on under the cue): then [TAIL_MS] counts from where the speech ends. */
    const val TAIL_MAX_MS = 1000L

    /** A cue held to the next one ends this much before it starts (one envelope step): the two never overlap, and a word that starts at the next cue's start is not taken for the first cue's by [com.elad.faceblur.subs.Align.analyse] (it counts words up to 10 ms past a cue's end). */
    const val CUE_GAP_MS = 20L

    /** A lead shorter than this is not worth a change (two envelope steps are 40 ms). */
    const val LEAD_MIN_MS = 40L

    private const val STEP_MS = 20L

    /**
     * Where the speech that goes on after [lastWordEnd] ends ([db]: the 20 ms dB envelope, [thr] the level under which a step is quiet): the
     * end of the run of loud steps that starts at the word's end, at most [TAIL_MAX_MS] later and never past [limit] (the next cue's start).
     * [lastWordEnd] itself when the sound is quiet there or [db] is null. A single quiet step between loud ones is a dip.
     */
    fun speechEnd(db: FloatArray?, thr: Float, lastWordEnd: Long, limit: Long?): Long {
        if (db == null || db.isEmpty()) return lastWordEnd
        val upper = min(lastWordEnd + TAIL_MAX_MS, limit ?: Long.MAX_VALUE)
        fun loud(i: Int) = i in db.indices && db[i] >= thr
        var i = (lastWordEnd / STEP_MS).toInt()
        var end = lastWordEnd
        while (i < db.size && i * STEP_MS < upper) {
            if (!loud(i) && !(loud(i - 1) && loud(i + 1))) break
            end = (i + 1) * STEP_MS
            i++
        }
        return max(lastWordEnd, min(end, upper))
    }

    /** [end] counted from where the speech under the cue ends ([speechEnd]), so a cue never leaves before the speech under it has. */
    fun end(start: Long, lastWordEnd: Long, nextStart: Long?, db: FloatArray?, thr: Float): Long =
        end(start, speechEnd(db, thr, lastWordEnd, nextStart), nextStart)

    /**
     * When a cue that starts at [start] and whose last word ends at [lastWordEnd] leaves the screen; [nextStart]: when the next cue starts
     * (null: none). At least [MIN_SHOW_MS] (200 ms when there is no next cue to wait for); the cap comes last: never past [nextStart] less
     * [CUE_GAP_MS] (just before [nextStart] when the cue is shorter than that), whatever the cue's floor, so cues never overlap.
     */
    fun end(start: Long, lastWordEnd: Long, nextStart: Long?): Long {
        val held = if (nextStart != null && nextStart - lastWordEnd < JOIN_GAP_MS) nextStart else lastWordEnd + TAIL_MS
        val e = max(held, start + MIN_SHOW_MS)
        if (nextStart == null) return max(e, start + 200)
        val cap = if (nextStart - CUE_GAP_MS > start) nextStart - CUE_GAP_MS else nextStart
        return max(min(e, cap), start)
    }

    /**
     * When a cue whose first word starts at [firstWordStart] should start: that time, or earlier when the sound already speaks before it
     * ([db]: the 20 ms dB envelope, [thr] the level under which a step is quiet, see [SilenceFinder.quietBelow]). Only inside the pause: never
     * before [notBefore] (the previous cue's last word end) and never more than [LEAD_MAX_MS] before the word. A quiet step ends the run
     * (one single quiet step between two loud ones is a dip, not a pause).
     */
    fun start(db: FloatArray?, thr: Float, firstWordStart: Long, notBefore: Long): Long {
        if (db == null || db.isEmpty()) return firstWordStart
        val lowest = max(notBefore, firstWordStart - LEAD_MAX_MS).coerceAtLeast(0L)
        if (lowest >= firstWordStart) return firstWordStart
        fun loud(i: Int) = i in db.indices && db[i] >= thr
        // The step that ends at the word's start, then back.
        var i = (firstWordStart / STEP_MS).toInt() - 1
        var onset = firstWordStart
        while (i >= 0 && (i + 1) * STEP_MS > lowest) {
            if (!loud(i) && !(loud(i - 1) && loud(i + 1))) break
            onset = i * STEP_MS
            i--
        }
        val s = max(onset, lowest)
        return if (firstWordStart - s < LEAD_MIN_MS) firstWordStart else s
    }
}
