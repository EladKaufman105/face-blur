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

    /**
     * Deletes the decoded sound and every journal of [uri]'s video (a project of it was deleted, or an editor with no project closed),
     * and stops a subtitle run of it: the run deletes its own sound and journal when it ends. [soundKey] is the sound's name that
     * the project saved, so this works when the video is gone from the gallery and can't be opened to compute it.
     */
    fun forget(context: Context, uri: Uri, soundKey: String? = null) {
        val app = context.applicationContext
        SubtitleJobs.forVideo(uri)?.let { SubtitleJobs.stopAndForget(app, it) }
        SubtitleJobs.journal(app).deleteByUri(uri.toString())
        val dir = AudioDecoder.soundDir(app)
        soundKey?.let { PcmFile.remove(dir, it) }
        // The video can still be opened: the same key by its size and time (a project made before the key was saved).
        runCatching { AudioDecoder.fileKey(app, uri) }.getOrNull()?.let { PcmFile.remove(dir, it); SubtitleJobs.journal(app).delete(it) }
    }

    /** The sweeps that run when the app starts: old sounds (the one a running subtitle run uses is fresh), old or big journals, stale temporary files. */
    fun sweepAtStart(context: Context) {
        val app = context.applicationContext
        runCatching { PcmFile.sweep(AudioDecoder.soundDir(app), null, START_AGE_MS, AudioDecoder.SWEEP_BYTES) }
        runCatching { SubtitleJobs.journal(app).sweep() }
    }
}
