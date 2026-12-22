package com.elad.faceblur.track

/** A [FaceSource] that can also say a frame must not be shown: null from [guardedFacesAt] covers the whole of it (a frame whose time is not known, while there are blurs). */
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
