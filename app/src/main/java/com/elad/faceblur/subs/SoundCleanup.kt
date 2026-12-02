package com.elad.faceblur.subs

import android.content.Context
import android.net.Uri

/**
 * Keeps the decoded sound and the subtitle journals from outliving what they are for. The sound file holds the video's original,
 * unbleeped voice, so it is deleted with its project (or with an editor session that never had one) and swept at app start, not
 * only inside the next decode. Call these off the main thread.
 */
object SoundCleanup {
    /** At app start, a sound not used for this long goes (the policy of the temp videos in `FaceBlurProcessor.cleanStaleTemp`). */
    const val START_AGE_MS = 6 * 3600_000L

    /** Deletes the decoded sound and the journal of [uri]'s video, unless a subtitle run of it is going. A video that can't be opened any more can't be found by key: the sweeps get it. */
    fun forget(context: Context, uri: Uri) {
        val app = context.applicationContext
        if (SubtitleJobs.forVideo(uri)?.running == true) return
        val key = runCatching { AudioDecoder.fileKey(app, uri) }.getOrNull() ?: return
        PcmFile.remove(AudioDecoder.soundDir(app), key)
        SubtitleJobs.journal(app).delete(key)
    }

    /** The sweeps that run when the app starts: old sounds (the one a running subtitle run uses is fresh), old or big journals, stale temporary files. */
    fun sweepAtStart(context: Context) {
        val app = context.applicationContext
        runCatching { PcmFile.sweep(AudioDecoder.soundDir(app), null, START_AGE_MS, AudioDecoder.SWEEP_BYTES) }
        runCatching { SubtitleJobs.journal(app).sweep() }
    }
}
