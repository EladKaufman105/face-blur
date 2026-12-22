package com.elad.faceblur.edit

import com.elad.faceblur.track.FaceShape
import com.elad.faceblur.track.FaceTimeline
import com.elad.faceblur.track.FrameClock
import com.elad.faceblur.track.GuardedFaceSource

/**
 * Feeds the editor player's live blur effect. A frame is found by its own video time ([clock]), and its blurs are looked up by
 * that time, exactly as the export does: nothing is counted from the list's first time or from the first frame drawn (a list may
 * open with frames that can't be decoded, and a new player may be moved before it draws). So the preview shows what will be
 * saved. A frame whose time is not known is covered while there are blurs. Read on the GL thread, written on the main thread.
 *
 * While a first face detection runs there is nothing of it here: the video plays as it was, with the blurs placed by hand, and
 * the screen says on the picture that the faces are not blurred yet.
 */
class PreviewSource : GuardedFaceSource {
    @Volatile var timeline: FaceTimeline? = null
    @Volatile var enabled = true

    /** Filled by the player's video renderer. */
    val clock = FrameClock()

    /** The shapes of the frame the pipeline knows as [tUs]; none where it would be covered (the effect asks [guardedFacesAt]). */
    override fun facesAt(tUs: Long): List<FaceShape> = guardedFacesAt(tUs).orEmpty()

    override fun guardedFacesAt(tUs: Long): List<FaceShape>? {
        val media = clock.mediaOf(tUs)
        val tl = timeline
        if (!enabled || tl == null) return emptyList()
        // (With no blur at all there is nothing a frame of unknown time could miss.)
        if (media == null) return if (tl.trackCount == 0) emptyList() else null
        return tl.facesAt(media)
    }
}
