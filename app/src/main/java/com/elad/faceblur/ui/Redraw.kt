package com.elad.faceblur.ui

import kotlinx.coroutines.delay

/** How long the cover waits for the redrawn frame before it asks the player again; each time it waits twice as long, up to [REDRAW_WAIT_MAX_MS]. */
private const val REDRAW_WAIT_MS = 3000L
private const val REDRAW_WAIT_MAX_MS = 60_000L

/**
 * Asks the player to draw its frame again ([ask]) for as long as the cover [awaiting] one; the cover itself is never lifted by time.
 * A player that is still [buffering] the last request is left to it (another seek would start its decoding over from the keyframe,
 * on a slow phone for good), and each new request waits longer than the one before.
 */
internal suspend fun askUntilDrawn(
    awaiting: () -> Boolean,
    buffering: () -> Boolean,
    ask: () -> Unit,
    wait: suspend (Long) -> Unit = { delay(it) },
) {
    var next = REDRAW_WAIT_MS
    var first = true
    while (awaiting()) {
        if (first || !buffering()) {
            ask()
            first = false
            wait(next)
            next = (next * 2).coerceAtMost(REDRAW_WAIT_MAX_MS)
        } else {
            wait(REDRAW_WAIT_MS)
        }
    }
}

/**
 * The player position (ms) at which frame [f] is the one drawn: a player shows the first frame at or after where it is asked
 * to be, so the middle of the gap before the frame, with room on both sides. [biasUs]: what a player that landed beside was off by.
 */
internal fun seekMs(times: LongArray, f: Int, biasUs: Long = 0): Long {
    val before = if (f > 0) times[f - 1] else times[0] - (if (times.size > 1) times[1] - times[0] else 33_333L)
    return (((before + times[f]) / 2 + biasUs + 999) / 1000).coerceAtLeast(0)
}

/**
 * The seeks that make a paused player at [at] draw the frame at [aim] again (both ms): Media3 does nothing for a seek to the
 * millisecond it is at, so from there it goes by the one before (after, at 0) and back.
 */
internal fun redrawSeeks(at: Long, aim: Long): LongArray =
    if (at != aim) longArrayOf(aim) else longArrayOf(if (aim > 0) aim - 1 else 1L, aim)
