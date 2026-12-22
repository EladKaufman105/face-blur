package com.elad.faceblur.edit

import com.elad.faceblur.track.FaceShape
import com.elad.faceblur.track.FaceTimeline
import com.elad.faceblur.track.FrameClock
import com.elad.faceblur.track.GuardedFaceSource
import com.elad.faceblur.track.SearchGuard

/**
 * Feeds the editor player's live blur effect. A frame is found by its own video time ([clock]), and its blurs are looked up by
 * that time, exactly as the export does: nothing is counted from the list's first time or from the first frame drawn (a list may
 * open with frames that can't be decoded, and a new player may be moved before it draws). So the preview shows what will be
 * saved. A frame whose time is not known is covered. Read on the GL thread, written on the main thread.
 *
 * With a [guard] (given when the source is made, never added or removed later: a source that has one never drew a bare frame) the
 * first face detection is still running, and a frame is drawn as [SearchGuard] says.
 */
class PreviewSource(val guard: SearchGuard? = null) : GuardedFaceSource {
    @Volatile var timeline: FaceTimeline? = null
    @Volatile var enabled = true

    /** Filled by the player's video renderer. */
    val clock = FrameClock()
    /** Where the player is, and how far around a face its blur goes (both for [guard]). */
    @Volatile var positionUs = 0L
    @Volatile var padding = 1.6f
    /** Frames drawn through the guard so far, and whether the last one was covered whole. */
    @Volatile var guardedDraws = 0
        private set
    @Volatile var covered = false
        private set
    @Volatile private var coveredMediaUs: Long? = null
    private var askedUntilUs = Long.MIN_VALUE

    /** The shapes of the frame the pipeline knows as [tUs]; none where it would be covered (the effect asks [guardedFacesAt]). */
    override fun facesAt(tUs: Long): List<FaceShape> = guardedFacesAt(tUs).orEmpty()

    override fun guardedFacesAt(tUs: Long): List<FaceShape>? {
        val g = guard
        val media = clock.mediaOf(tUs)
        val start = clock.startUs
        if (g == null) {
            val tl = timeline
            if (!enabled || tl == null) return emptyList()
            // (With no blur at all there is nothing a frame of unknown time could miss.)
            if (media == null) return if (tl.trackCount == 0) emptyList() else null
            return tl.facesAt(media)
        }
        val found = if (media == null || start == null) null else g.shapes(media, positionUs, padding, start)
        covered = found == null
        coveredMediaUs = if (found == null) media else null
        guardedDraws++
        // The blurs placed by hand on top, whether or not the blur view is on.
        return found?.let { it + g.editorTimes(media!!, start!!).flatMap { at -> timeline?.facesAt(at).orEmpty() } }
    }

    /**
     * True when the covered frame on screen could be drawn now: at most once for each step of what the search has finished, so
     * a player asked to draw it again is never asked in a loop.
     */
    fun redrawWanted(): Boolean {
        val g = guard ?: return false
        val media = coveredMediaUs ?: return false
        val start = clock.startUs ?: return false
        val until = g.feed.untilUs
        if (!covered || until == askedUntilUs || g.shapes(media, positionUs, padding, start) == null) return false
        askedUntilUs = until
        return true
    }
}
