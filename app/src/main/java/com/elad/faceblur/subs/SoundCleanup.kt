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

    private val open = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** An editor holds the sound [key]: the sweeps leave it alone until [release]. */
    fun hold(key: String) { open += key }
    fun release(key: String) { open -= key }

    /** The sounds and journals in use right now: the keys the open editors hold and the one of the subtitle run that is going. */
    fun inUse(): Set<String> = HashSet(open).also { s -> SubtitleJobs.current?.takeIf { it.running }?.key?.let { s += it } }

    /**
     * A project of [uri]'s video was deleted (or an editor with no project closed): stops its subtitle run, and deletes the decoded sound and
     * every journal of the video unless another project still uses the video (they are shared by the video: then only the run of
     * [projectId] is stopped, and what it finished stays in the journal). [soundKey] is the sound's name that the project saved, so this works
     * when the video is gone from the gallery and can't be opened to compute it.
     */
    fun forget(context: Context, uri: Uri, soundKey: String? = null, projectId: String? = null) {
        val app = context.applicationContext
        val others = runCatching { com.elad.faceblur.project.ProjectStore.list(app).any { it.uri == uri && it.id != projectId } }.getOrDefault(true)
        val run = SubtitleJobs.forVideo(uri)
        if (others) {
            run?.takeIf { it.request.projectId == projectId }?.let { SubtitleJobs.stop(it) }
            return
        }
        run?.let { SubtitleJobs.stopAndForget(app, it) }
        val dir = AudioDecoder.soundDir(app)
        // Every journal of the video, and the sound of each (its name is the journal's key).
        for (k in SubtitleJobs.journal(app).deleteByUri(uri.toString())) PcmFile.remove(dir, k)
        soundKey?.let { PcmFile.remove(dir, it) }
        // The video can still be opened: the same key by its size and time (a project made before the key was saved).
        runCatching { AudioDecoder.fileKey(app, uri) }.getOrNull()?.let { PcmFile.remove(dir, it); SubtitleJobs.journal(app).delete(it) }
    }

    /** The sweeps that run when the app starts: old sounds (the one a running subtitle run uses is fresh), old or big journals, stale temporary files. */
    fun sweepAtStart(context: Context) {
        val app = context.applicationContext
        // The app may start again while a run goes on (the activity is opened from the notification): what is in use stays.
        val keep = inUse()
        runCatching { PcmFile.sweepKeeping(AudioDecoder.soundDir(app), keep, START_AGE_MS, AudioDecoder.SWEEP_BYTES) }
        runCatching { SubtitleJobs.journal(app).sweep(keep = keep) }
    }
}
