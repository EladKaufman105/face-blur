package com.elad.faceblur.subs

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.elad.faceblur.models.ModelStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * The subtitle run, owned by the app and not by the editor (docs/specs/long-video.md, section 4): the editor can be closed, rotated
 * or left and the run goes on, in the foreground service ([SubtitleService]) so the system keeps it alive with the screen off. The
 * editor only watches [current]: its stage, progress and chunk, and picks up the [Job.result] when it is open or when it opens again.
 * One run at a time. What a long run finishes is saved in the [SubtitleJournal], so a run the system killed can go on.
 */
object SubtitleJobs {
    enum class Status { RUNNING, DONE, FAILED, STOPPED }

    /** What to run. */
    class Request(
        val uri: Uri,
        val modelPath: String,
        val lang: String,
        val speed: Float,
        /** Go on from the video's journal (the chunks done are not run again). */
        val resume: Boolean = false,
        val onSpeed: (Float) -> Unit = {},
        /** The video's project, for the "Subtitles ready" notification to open (null: the app opens). */
        val projectId: String? = null,
        /** The plan of the chunks (tests make small ones). */
        val planner: ((PcmFile, Int) -> List<ChunkPlan.Chunk>)? = null,
        /** Called after each chunk that is done (tests stop a run with it). */
        val onChunkSaved: (Int) -> Unit = {},
        /** A run the user watches in the background: the service and its notification. A batch or template run is the batch's own (it has its notification) and sets false. */
        val background: Boolean = true,
    )

    private val ids = java.util.concurrent.atomic.AtomicLong()

    class Job internal constructor(val request: Request) {
        /** Tells this run from the next one: the notification's Stop names it, so a stale Stop never stops a later run. */
        val id: Long = ids.incrementAndGet()
        var status by mutableStateOf(Status.RUNNING)
            internal set
        var stage by mutableStateOf(SubtitleEngine.Stage.AUDIO)
            internal set
        /** 0..1 of the stage (of the whole sound in [SubtitleEngine.Stage.SPEECH]). */
        var progress by mutableFloatStateOf(0f)
            internal set
        /** Chunks done and chunks in all, once the speech stage has begun (0 before). */
        var chunk by mutableIntStateOf(0)
            internal set
        var chunks by mutableIntStateOf(0)
            internal set
        var result: SubResult? = null
            internal set
        /** Set when nobody owns the run any more (its project was deleted, or its editor closed with no project): when it ends it deletes its sound and its journal. */
        @Volatile var forget = false
            internal set
        var error: Throwable? = null
            internal set
        /** The key of the video's sound file and journal, once it is decoded. */
        @Volatile var key: String? = null
            internal set
        internal var coroutine: kotlinx.coroutines.Job? = null
        val startedAt = SystemClock.elapsedRealtime()
        val running get() = status == Status.RUNNING

        /** The share of the run done (0..1), the audio decode counted as the first few percent. */
        val overall: Float get() = when (stage) {
            SubtitleEngine.Stage.AUDIO -> progress * 0.05f
            SubtitleEngine.Stage.SPEECH -> 0.05f + progress * 0.95f
            else -> 1f
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Tests stand in the recognition (neither the audio decoder nor Whisper is on the JVM). */
    @androidx.annotation.VisibleForTesting
    internal var recognizer: (suspend (Request) -> SubResult)? = null

    /** The latest run (running, or finished and not yet picked up by an editor). */
    var current by mutableStateOf<Job?>(null)
        private set

    fun journal(context: Context) = SubtitleJournal(File(context.applicationContext.filesDir, "subs-jobs"))

    /**
     * Starts the run and the service that keeps it alive. A run of the same video that is already going is returned instead; a run
     * of another video is going: null (one at a time). The service is a help: if the system refuses it, the run goes on while the app is open.
     */
    fun start(context: Context, request: Request): Job? {
        val app = context.applicationContext
        val cur = current?.takeIf { it.running }
        // (a run that was told to stop is not returned: the new one waits for it below)
        if (cur != null && cur.request.uri == request.uri && cur.coroutine?.isCancelled != true) return cur
        // A run of another video that is going: one at a time. One that was told to stop is on its way out: the new run waits for it.
        if (cur != null && cur.coroutine?.isCancelled != true) return null
        val job = Job(request)
        current = job
        job.coroutine = scope.launch {
            try {
                cur?.coroutine?.join()
                run(app, job)
            } finally {
                // Stopped before it began (while waiting for the run it replaces): it is not running, and nobody is left to wait for it.
                if (job.status == Status.RUNNING) job.status = Status.STOPPED
                if (job.forget) cleanup(app, job)
            }
        }
        if (request.background) runCatching { SubtitleService.start(app) }.onFailure { android.util.Log.w("ONIT", "subtitle service not started", it) }
        return job
    }

    private suspend fun run(app: Context, job: Job) {
        val req = job.request
        val store = ModelStore.get(app)
        // A downloaded speech model is held while it runs (not deleted or switched under it).
        val pack = store.registry.packOf(File(req.modelPath).name)?.id?.takeIf { File(req.modelPath).parentFile?.canonicalPath == store.dir.canonicalPath }
        var held = false
        try {
            if (pack != null) {
                kotlinx.coroutines.withContext(Dispatchers.IO) { store.acquire(pack) }
                held = true
            }
            val journal = journal(app)
            val r = recognizer?.invoke(req) ?: SubtitleEngine.run(
                app, req.uri, req.modelPath, req.lang, translate = false, speed = req.speed, onSpeed = req.onSpeed,
                onSound = { job.key = it.file.nameWithoutExtension },
                journal = journal, resume = req.resume,
                onChunk = { done, total -> job.chunk = done; job.chunks = total },
                onChunkSaved = req.onChunkSaved,
                planner = req.planner ?: { s, c -> SubtitleEngine.defaultPlan(s, c) },
            ) { st, p -> job.stage = st; job.progress = p }
            job.result = r
            job.status = Status.DONE
        } catch (e: CancellationException) {
            job.status = Status.STOPPED
        } catch (e: Throwable) {
            android.util.Log.w("ONIT", "subtitle run failed", e)
            job.error = e
            job.status = Status.FAILED
        } finally {
            if (held && pack != null) store.release(pack)
        }
    }

    /** Deletes what a run of a video nobody owns any more left: its sound file and its journal (also any other journal of that video). */
    private fun cleanup(app: Context, job: Job) {
        runCatching {
            val dir = AudioDecoder.soundDir(app)
            job.key?.let { PcmFile.remove(dir, it); journal(app).delete(it) }
            // Any other journal of the video, and the sound of each (a project that never saved the sound's name).
            for (k in journal(app).deleteByUri(job.request.uri.toString())) PcmFile.remove(dir, k)
        }
    }

    /** Stops the run and has it delete its sound and journal when it ends (or deletes them now if it already ended). Safe from any thread. */
    fun stopAndForget(context: Context, job: Job) {
        job.forget = true
        if (current === job) { /* kept until it ends: the editor, if any, stops watching */ }
        if (job.running) job.coroutine?.cancel() else { consume(job); cleanup(context.applicationContext, job) }
    }

    /** Stops the run; what it finished stays in the journal, so it can be continued. */
    fun stop(job: Job) {
        job.coroutine?.cancel()
    }

    /** The result was applied (or is not wanted): the run is forgotten. The journal is deleted by whoever set the subtitles. */
    fun consume(job: Job) {
        if (current === job) current = null
    }

    /** A run on [uri] that is running or finished and not yet applied. */
    fun forVideo(uri: Uri): Job? = current?.takeIf { it.request.uri == uri }
}
