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
    private val buffers = LongArray(SIZE) { Long.MIN_VALUE }
    private var next = 0

    /** The video time of the first frame this player decoded to be shown (it starts at the video's start); null: none yet. */
    @Volatile var startUs: Long? = null
        private set

    /**
     * Before the frame is released: the pipeline sees [stampUs] for the frame of [mediaUs], the renderer calls it [bufferUs].
     * [shown] false: decoded only.
     */
    @Synchronized
    fun handed(stampUs: Long, mediaUs: Long, shown: Boolean = true, bufferUs: Long = mediaUs) {
        if (shown) startUs = minOf(startUs ?: mediaUs, mediaUs)
        // (The renderer offers the same frame again until it is taken.)
        val last = (next - 1 + SIZE) % SIZE
        if (stamps[last] == stampUs && media[last] == mediaUs && buffers[last] == bufferUs) return
        stamps[next] = stampUs
        media[next] = mediaUs
        buffers[next] = bufferUs
        next = (next + 1) % SIZE
    }

    /**
     * The video time of the frame a player's frame listener reported as [reportedUs]: with video effects that is the renderer's
     * own time of it, without them the video time itself. Null: not one of ours.
     */
    @Synchronized
    fun mediaOfReport(reportedUs: Long): Long? {
        for (k in 1..SIZE) {
            val i = (next - k + SIZE) % SIZE
            if (stamps[i] != Long.MIN_VALUE && (buffers[i] == reportedUs || media[i] == reportedUs)) return media[i]
        }
        return null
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
 * | ahead of the search, in the open tail, after a seek ahead | the whole frame strongly blurred and darkened (the soft cover) |
 * | a time the renderer never handed over, or one the search has no frame near | the soft cover |
 * | the player's own position past what is final (a stale or dropped timestamp) | the soft cover |
 * | the blur effect not running (unsupported, failed), the player in error, or before the first guarded frame | the screen's own cover over the video, Play locked |
 *
 * The blur view's off switch does not apply while it holds. It ends only once the finished blurs are in the preview.
 *
 * Clocks: the search ([SearchFeed]) and the player both count a video's time as Media3 reads the file, so a frame is looked up by
 * that time. The editor's own frame list is the container's (MediaExtractor's), which may start elsewhere: a video that starts
 * after its sound (an empty edit) is 0 there on some phones and not to the player. So every reading of a frame's time is taken
 * (as it is; counted from the player's first frame; counted from the container's), all of them must be final, and the blur of
 * each is drawn.
 */
class SearchGuard(
    val feed: SearchFeed,
    /** The first frame's time as the editor's frame list has it (the container's). */
    private val firstUs: Long,
) {
    /** [mediaUs]: the frame's video time, [positionUs]: the player's, [playerStartUs]: its first frame's ([FrameClock.startUs]). */
    fun shapes(mediaUs: Long, positionUs: Long, padding: Float, playerStartUs: Long = 0): List<FaceShape>? {
        val start = feed.firstUs ?: return null
        val latest = maxOf(mediaUs, mediaUs - firstUs, positionUs)
        if (latest > feed.untilUs + SLACK_US) return null
        val readings = longArrayOf(
            // On the search's own clock.
            mediaUs,
            // As far into the search's video as this frame is into the player's.
            start + mediaUs - playerStartUs,
            // The player counting from the container's first frame, or from its own zero, where the search does not.
            start + mediaUs - firstUs,
            start + mediaUs,
        )
        return feed.shapesAt(readings.distinct().toLongArray(), padding)
    }

    /**
     * The times, in the editor's frame list, a frame at [mediaUs] may be, for the blurs placed by hand: they are numbered by that
     * list, whose first frame is the player's first ([mediaUs] as it is, and counted from the player's and the search's first).
     */
    fun editorTimes(mediaUs: Long, playerStartUs: Long = 0): LongArray {
        val start = feed.firstUs ?: firstUs
        return longArrayOf(mediaUs, mediaUs - playerStartUs + firstUs, mediaUs - start + firstUs).distinct().toLongArray()
    }

    private companion object {
        const val SLACK_US = 2_000L
    }
}
