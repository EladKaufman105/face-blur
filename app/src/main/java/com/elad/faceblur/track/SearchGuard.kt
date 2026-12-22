package com.elad.faceblur.track

import com.elad.faceblur.analysis.SearchFeed

/** A [FaceSource] that can also say a frame must not be shown: null from [guardedFacesAt] covers the whole of it. */
interface GuardedFaceSource : FaceSource {
    fun guardedFacesAt(tUs: Long): List<FaceShape>?
}

/**
 * Which video time each frame handed to the effects pipeline is of. The pipeline's timestamps are relative to where the player
 * started, so the video renderer notes both as it hands a frame over; a timestamp it never handed over (dropped, changed by a
 * decoder) is unknown, and an unknown frame is covered.
 */
class FrameClock {
    private val stamps = LongArray(SIZE) { Long.MIN_VALUE }
    private val media = LongArray(SIZE)
    private var next = 0

    /** Before the frame is released: the pipeline sees [stampUs] for the frame of [mediaUs]. */
    @Synchronized
    fun handed(stampUs: Long, mediaUs: Long) {
        stamps[next] = stampUs
        media[next] = mediaUs
        next = (next + 1) % SIZE
    }

    /** The video time of the frame the pipeline knows as [stampUs] (the newest hand-over first); null: not one of ours. */
    @Synchronized
    fun mediaOf(stampUs: Long): Long? {
        for (k in 1..SIZE) {
            val i = (next - k + SIZE) % SIZE
            if (stamps[i] == stampUs) return media[i]
        }
        return null
    }

    private companion object {
        const val SIZE = 256
    }
}

/**
 * The preview's rule while a first face detection runs. What may be on screen, and how:
 *
 * | the frame | drawn as |
 * |---|---|
 * | final (older than the search's open tail), known time | blurred by the search's cover ([SearchFeed]) and the blurs placed by hand |
 * | ahead of the search, in the open tail, after a seek ahead | dark blocks, nothing of the picture |
 * | a time the renderer never handed over, or one the search has no frame near | dark blocks |
 * | the player's own position past what is final (a stale or dropped timestamp) | dark blocks |
 * | the blur effect not running (unsupported, failed), the player in error, or before the first guarded frame | the screen's own cover over the video, Play locked |
 *
 * The blur view's off switch does not apply while it holds. It ends only once the finished blurs are in the preview.
 */
class SearchGuard(
    val feed: SearchFeed,
    /** The first frame's time as the editor's frame list has it (the container's). */
    private val firstUs: Long,
) {
    /**
     * [mediaUs]: the frame's video time, [positionUs]: the player's. The container may count its first frame as [firstUs] while
     * the player counts it as 0: both readings are taken (the later one must be final, both are blurred).
     */
    fun shapes(mediaUs: Long, positionUs: Long, padding: Float): List<FaceShape>? {
        val latest = maxOf(mediaUs, mediaUs - firstUs, positionUs)
        if (latest > feed.untilUs + SLACK_US) return null
        val here = feed.shapes(mediaUs, padding) ?: return null
        if (firstUs == 0L) return here
        val other = feed.shapes(mediaUs - firstUs, padding) ?: return null
        return other + here
    }

    private companion object {
        const val SLACK_US = 2_000L
    }
}
