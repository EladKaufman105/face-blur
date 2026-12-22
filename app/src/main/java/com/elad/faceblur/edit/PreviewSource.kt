package com.elad.faceblur.edit

import com.elad.faceblur.track.FaceShape
import com.elad.faceblur.track.FaceTimeline
import com.elad.faceblur.track.FrameClock
import com.elad.faceblur.track.GuardedFaceSource
import com.elad.faceblur.track.SearchGuard

/**
 * Feeds the editor player's live blur effect. The player's effect pipeline may stamp frames
 * on a different clock than the analysis pass, so the offset is learned from the first frame
 * it processes (always the first frame of the video: the player starts there).
 * Read on the GL thread, written on the main thread.
 *
 * With a [guard] (given when the source is made, never added or removed later: a source that has one never drew a bare frame) the
 * first face detection is still running: each frame is found by its own video time ([clock]) and is drawn as [SearchGuard] says.
 */
class PreviewSource(private val firstTimeUs: Long, val guard: SearchGuard? = null) : GuardedFaceSource {
    @Volatile var timeline: FaceTimeline? = null
    @Volatile var enabled = true
    @Volatile private var offsetUs: Long? = null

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

    override fun facesAt(tUs: Long): List<FaceShape> {
        val off = learn(tUs)
        val tl = timeline
        if (!enabled || tl == null) return emptyList()
        return tl.facesAt(tUs - off)
    }

    private fun learn(tUs: Long): Long = offsetUs ?: (tUs - firstTimeUs).also { offsetUs = it }

    override fun guardedFacesAt(tUs: Long): List<FaceShape>? {
        val g = guard ?: return facesAt(tUs)
        learn(tUs)
        val media = clock.mediaOf(tUs)
        val playerStart = clock.startUs ?: 0L
        val found = media?.let { g.shapes(it, positionUs, padding, playerStart) }
        covered = found == null
        guardedDraws++
        // The blurs placed by hand on top, whether or not the blur view is on (media is known: the cover was found).
        return found?.let { it + g.editorTimes(media!!, playerStart).flatMap { at -> timeline?.facesAt(at).orEmpty() } }
    }
}
