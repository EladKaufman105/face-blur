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
 * Where to seek a paused player so that it draws its frame again: Media3 does nothing for a seek to the millisecond it is at, so
 * one millisecond back and then forth again. It never drifts further.
 */
internal class Nudge {
    private var from = -1L
    private fun other(at: Long) = if (at > 0) at - 1 else 1L

    fun next(at: Long): Long {
        if (from >= 0 && at == other(from)) return from
        from = at
        return other(at)
    }
}
